(ns feuerwehr-strichliste.sync.events
  "Sync is strictly downstream of local persistence and never in the write path: a bad network
  must mean 'the backup is stale', never 'Alex cannot have a beer'. Nothing here can fail a
  domain command.

  Effects live beside their events (as in item/events.cljs) so that :persist! can kick a flush
  with a plain dispatch and no namespace cycle."
  (:require
   [re-frame.core :as re-frame]
   [konserve.core :as k]
   [cljs.core.async :refer [go <!]]
   [feuerwehr-strichliste.config :as app-config]
   [feuerwehr-strichliste.domain.storage :as storage]
   [feuerwehr-strichliste.domain.event-log :as event-log]
   [feuerwehr-strichliste.domain.reducer :as reducer]
   [feuerwehr-strichliste.domain.permissions :as permissions]
   [feuerwehr-strichliste.sync.db :as sync-db]
   [feuerwehr-strichliste.sync.flush :as flush]
   [feuerwehr-strichliste.sync.transport :as transport]
   [day8.re-frame.tracing :refer-macros [fn-traced]]))

;; IO-layer state, not app state: the live client and the row metadata every push needs.
;; Public so tests can inject a fake transport.
(defonce client (atom nil))
(defonce config (atom nil))

(defonce ^:private debounce-timer (atom nil))

(defn- actor-role [db]
  (get-in db [:snapshot :users (get-in db [:ui :current-user-id]) :user/role]))

;;; ─── effects ────────────────────────────────────────────────────────────────────────────

(re-frame/reg-fx
 :sync/load-config!
 (fn [_]
   (go
     (try
       (when-let [cfg (<! (k/get-in @storage/store [:sync :config]))]
         (reset! config cfg)
         (reset! client (transport/create app-config/supabase-url app-config/supabase-anon-key))
         (re-frame/dispatch [:sync/config-loaded cfg]))
       (catch :default e
         (re-frame/dispatch [:sync/flush-failed {:status nil :message (.-message e)}]))))))

(re-frame/reg-fx
 :sync/connect!
 (fn [{:keys [email password device-name]}]
   (go
     (try
       (let [t   (transport/create app-config/supabase-url app-config/supabase-anon-key)
             res (<! (transport/sign-in! t email password))]
         (if-let [err (:error res)]
           (re-frame/dispatch [:sync/connect-failed (:message err)])
           (let [existing  (<! (k/get-in @storage/store [:sync :config]))
                 cfg       {:email       email
                            :device-id   (or (:device-id existing) (str (random-uuid)))
                            :device-name device-name
                            :tenant-id   (get-in res [:ok :tenant-id])}]
             (<! (k/assoc-in @storage/store [:sync :config] cfg))
             ;; A new connection may point at a different project, so whatever the old watermark
             ;; claims was replicated means nothing here. Clearing it re-backfills the whole log;
             ;; the primary key makes that harmless, and the alternative is an archive with a
             ;; hole in it that nobody finds until a restore.
             (<! (k/assoc-in @storage/store [:sync :last-event-id] nil))
             (reset! client t)
             (reset! config cfg)
             (re-frame/dispatch [:sync/connected cfg]))))
       (catch :default e
         (re-frame/dispatch [:sync/connect-failed (.-message e)]))))))

(re-frame/reg-fx
 :sync/flush!
 (fn [_]
   (go
     (try
       (let [log       (<! (event-log/events @storage/store))
             _         (when (instance? js/Error log)
                         (throw log))
             watermark (<! (k/get-in @storage/store [:sync :last-event-id]))
             pending   (flush/pending-after log watermark)
             cfg       @config]
         (re-frame/dispatch [:sync/backlog-measured
                             (count pending)
                             (:event/timestamp (first pending))])
         (let [res (<! (flush/run-flush!
                        {:pending         pending
                         :push!           (fn [chunk]
                                            (transport/push-events!
                                             @client
                                             (mapv #(flush/event->row cfg %) chunk)))
                         :save-watermark! (fn [event-id]
                                            (k/assoc-in @storage/store
                                                        [:sync :last-event-id] event-id))}))]
           (if-let [err (:error res)]
             (re-frame/dispatch [:sync/flush-failed err])
             (re-frame/dispatch [:sync/flush-succeeded]))))
       (catch :default e
         (re-frame/dispatch [:sync/flush-failed {:status nil :message (.-message e)}]))))))

(re-frame/reg-fx
 :sync/disconnect!
 (fn [_]
   (go
     (try
       (when-let [t @client]
         (<! (transport/sign-out! t)))
       (<! (k/assoc-in @storage/store [:sync :config] nil))
       (reset! client nil)
       (reset! config nil)
       (re-frame/dispatch [:sync/disconnect-done])
       (catch :default e
         (re-frame/dispatch [:error :errors/persist-failed (.-message e)]))))))

;; coalescing: a checkout of six items is one flush, not six
(re-frame/reg-fx
 :sync/debounce-flush!
 (fn [_]
   (some-> @debounce-timer js/clearTimeout)
   (reset! debounce-timer (js/setTimeout #(re-frame/dispatch [:sync/flush]) 5000))))

(re-frame/reg-fx
 :sync/retry!
 (fn [ms]
   (js/setTimeout #(re-frame/dispatch [:sync/flush]) ms)))

;;; ─── events ─────────────────────────────────────────────────────────────────────────────

(re-frame/reg-event-fx
 :sync/init
 (fn-traced [_ _]
            {:sync/load-config! nil}))

(re-frame/reg-event-fx
 :sync/config-loaded
 (fn-traced [{:keys [db]} [_ {:keys [email device-name]}]]
            {:db       (update-in db [:ui :sync] merge
                                  {:connected?  true
                                   :url         app-config/supabase-url
                                   :email       email
                                   :device-name device-name})
             :dispatch [:sync/flush]}))

(re-frame/reg-event-fx
 :sync/connect
 (fn-traced [{:keys [db]} [_ form]]
            (if-not (permissions/can? (actor-role db) :configure-sync)
              {:db (assoc-in db [:ui :error] {:type :errors/not-allowed :message "Not allowed"})}
              {:db            (update-in db [:ui :sync] merge {:connecting? true :message nil})
               :sync/connect! form})))

(re-frame/reg-event-db
 :sync/connect-failed
 (fn-traced [db [_ message]]
            (update-in db [:ui :sync] merge {:connecting? false :message message})))

(re-frame/reg-event-fx
 :sync/connected
 (fn-traced [{:keys [db]} [_ {:keys [email device-name]}]]
            (let [actor-id (get-in db [:ui :current-user-id])
                  {:keys [snapshot event]}
                  (reducer/apply-event
                   (:snapshot db)
                   (fn [id]
                     {:event/type       :sync/configured
                      :event/id         id
                      :event/timestamp  (.toISOString (js/Date.))
                      :event/actor      actor-id
                      :sync/url         app-config/supabase-url
                      :sync/device-name device-name}))]
              {:db       (-> db
                             (assoc :snapshot snapshot)
                             (update-in [:ui :sync] merge
                                        {:connected?  true
                                         :url         app-config/supabase-url
                                         :email       email
                                         :device-name device-name
                                         :connecting? false
                                         :state       :idle
                                         :message     nil
                                         :attempt     0}))
               :persist! {:events [event] :snapshot snapshot}
               :dispatch [:sync/flush]})))

(re-frame/reg-event-fx
 :sync/disconnect
 (fn-traced [{:keys [db]} _]
            (if-not (permissions/can? (actor-role db) :configure-sync)
              {:db (assoc-in db [:ui :error] {:type :errors/not-allowed :message "Not allowed"})}
              (let [actor-id (get-in db [:ui :current-user-id])
                    {:keys [snapshot event]}
                    (reducer/apply-event
                     (:snapshot db)
                     (fn [id]
                       {:event/type      :sync/disconnected
                        :event/id        id
                        :event/timestamp (.toISOString (js/Date.))
                        :event/actor     actor-id}))]
                {:db               (assoc db :snapshot snapshot)
                 :persist!         {:events [event] :snapshot snapshot}
                 :sync/disconnect! nil}))))

(re-frame/reg-event-db
 :sync/disconnect-done
 (fn-traced [db _]
            (assoc-in db [:ui :sync] (:sync sync-db/default-ui))))

;; dispatched by the :persist! effect after every successful local write — so every domain
;; mutation schedules a flush for free, because every mutation is already paired with :persist!.
;; No command handler ever learns that sync exists.
(re-frame/reg-event-fx
 :sync/schedule-flush
 (fn-traced [{:keys [db]} _]
            (if (get-in db [:ui :sync :connected?])
              {:sync/debounce-flush! nil}
              {})))

(re-frame/reg-event-fx
 :sync/flush
 (fn-traced [{:keys [db]} _]
            (let [{:keys [connected? state]} (get-in db [:ui :sync])]
              ;; :syncing guards re-entry (the interval firing mid-push); :blocked is a halt that
              ;; only an admin clears, by fixing whatever the server refused
              (if (and connected? (not (#{:syncing :blocked} state)))
                {:db          (assoc-in db [:ui :sync :state] :syncing)
                 :sync/flush! nil}
                {}))))

(re-frame/reg-event-db
 :sync/backlog-measured
 (fn-traced [db [_ backlog oldest-unsynced]]
            (update-in db [:ui :sync] merge
                       {:backlog         backlog
                        :oldest-unsynced oldest-unsynced
                        :measured-at     (.toISOString (js/Date.))})))

(re-frame/reg-event-db
 :sync/flush-succeeded
 (fn-traced [db _]
            (update-in db [:ui :sync] merge
                       {:state           :idle
                        :last-success    (.toISOString (js/Date.))
                        :backlog         0
                        :oldest-unsynced nil
                        :attempt         0
                        :message         nil})))

(re-frame/reg-event-fx
 :sync/flush-failed
 (fn-traced [{:keys [db]} [_ error]]
            (let [attempt (get-in db [:ui :sync :attempt] 0)]
              (if (= :permanent (flush/error-class error))
                ;; halt. The watermark stays where it is, so nothing is skipped, and no further
                ;; flush pushes anything until an admin intervenes.
                {:db (update-in db [:ui :sync] merge
                                {:state :blocked :message (:message error)})}
                {:db          (update-in db [:ui :sync] merge
                                         {:state   :error
                                          :message (:message error)
                                          :attempt (inc attempt)})
                 :sync/retry! (flush/backoff-for attempt)}))))

(defn mount!
  "Periodic sweep plus a nudge when the tablet comes back onto the wifi."
  []
  (js/setInterval #(re-frame/dispatch [:sync/flush]) (* 5 60 1000))
  (.addEventListener js/window "online" #(re-frame/dispatch [:sync/flush])))
