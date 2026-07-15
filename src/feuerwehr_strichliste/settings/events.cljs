(ns feuerwehr-strichliste.settings.events
  (:require
   [re-frame.core :as re-frame]
   [feuerwehr-strichliste.settings.csv :as csv]
   [feuerwehr-strichliste.domain.reducer :as reducer]
   [feuerwehr-strichliste.domain.permissions :as permissions]
   [day8.re-frame.tracing :refer-macros [fn-traced]]))

(re-frame/reg-fx
 :read-text-file!
 (fn [{:keys [file]}]
   (let [reader (js/FileReader.)]
     (set! (.-onload reader)
           #(re-frame/dispatch [::file-loaded (.. % -target -result) (.-name file)]))
     (.readAsText reader file))))

(re-frame/reg-event-fx
 ::file-selected
 (fn-traced [_ [_ file]]
            {:read-text-file! {:file file}}))

(re-frame/reg-event-db
 ::file-loaded
 (fn-traced [db [_ text filename]]
            (let [existing (->> (get-in db [:snapshot :users])
                                vals
                                (map (comp csv/normalize-name :user/name))
                                set)
                  {:keys [rows errors]} (csv/parse text existing)]
              (-> db
                  (assoc-in [:ui :import] {:filename filename :rows rows :errors errors})
                  (assoc-in [:ui :import-result] nil)))))

(re-frame/reg-event-db
 ::clear-import
 (fn-traced [db _]
            (-> db
                (assoc-in [:ui :import] nil)
                (assoc-in [:ui :import-result] nil))))

(re-frame/reg-event-fx
 ::set-payment
 (fn-traced [{:keys [db]} [_ {:keys [instructions]}]]
            (let [actor-id   (get-in db [:ui :current-user-id])
                  actor-role (get-in db [:snapshot :users actor-id :user/role])]
              (if (permissions/can? actor-role :manage-users)
                (let [{:keys [snapshot event]}
                      (reducer/apply-event
                       (:snapshot db)
                       (fn [id]
                         {:event/type           :payment/updated
                          :event/id             id
                          :event/timestamp      (.toISOString (js/Date.))
                          :event/actor          actor-id
                          :payment/instructions (or instructions "")}))]
                  {:db       (assoc db :snapshot snapshot)
                   :persist! {:events [event] :snapshot snapshot}})
                {:db (assoc-in db [:ui :error] {:type :errors/not-allowed :message "Not allowed"})}))))

(defn- import-row
  "Appends the events for one CSV row: the user, plus — when they carry an opening balance — the
  confirmed top-up pair that puts it there. Threads the snapshot so each event sees the last."
  [{:keys [snapshot events]} {:keys [name amount]} actor-id ts]
  (let [{snapshot1 :snapshot user-event :event}
        (reducer/apply-event
         snapshot
         (fn [id]
           ;; no :user/pin-hash — imported users choose their own PIN on first sign-in
           {:event/type      :user/created
            :event/id        id
            :event/timestamp ts
            :event/actor     actor-id
            :user/name       name
            :user/role       :member}))
        user-id (:event/id user-event)]
    (if (zero? amount)
      ;; a top-up of 0 is not a fact — TopUpAmount forbids it, and a user starting at 0 has
      ;; nothing to record
      {:snapshot snapshot1 :events (conj events user-event)}
      (let [{snapshot2 :snapshot request-event :event}
            (reducer/apply-event
             snapshot1
             (fn [id]
               {:event/type      :balance/top-up-requested
                :event/id        id
                :event/timestamp ts
                :event/actor     actor-id
                :event/subject   user-id
                :top-up/amount   amount}))
            {snapshot3 :snapshot confirm-event :event}
            (reducer/apply-event
             snapshot2
             (fn [id]
               {:event/type        :balance/top-up-confirmed
                :event/id          id
                :event/timestamp   ts
                :event/actor       actor-id
                :event/subject     user-id
                :top-up/request-id (:event/id request-event)}))]
        {:snapshot snapshot3
         :events   (conj events user-event request-event confirm-event)}))))

(re-frame/reg-event-fx
 ::import-users
 (fn-traced [{:keys [db]} _]
            (let [actor-id   (get-in db [:ui :current-user-id])
                  actor-role (get-in db [:snapshot :users actor-id :user/role])
                  {:keys [rows errors]} (get-in db [:ui :import])]
              (cond
                (not (permissions/can? actor-role :manage-users))
                {:db (assoc-in db [:ui :error] {:type :errors/not-allowed :message "Not allowed"})}

                (or (empty? rows) (seq errors))
                {:db db}

                :else
                (let [ts (.toISOString (js/Date.))
                      {:keys [snapshot events]}
                      (reduce #(import-row %1 %2 actor-id ts)
                              {:snapshot (:snapshot db) :events []}
                              rows)]
                  {:db       (-> db
                                 (assoc :snapshot snapshot)
                                 (assoc-in [:ui :import] nil)
                                 (assoc-in [:ui :import-result] {:count (count rows)}))
                   ;; one batch: an import is a single storage transaction, not 3N of them
                   :persist! {:events events :snapshot snapshot}})))))
