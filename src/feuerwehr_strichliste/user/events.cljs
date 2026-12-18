(ns feuerwehr-strichliste.user.events
  (:require
   [re-frame.core :as re-frame]
   [clojure.string :as str]
   ["bcryptjs" :as bcrypt]
   [feuerwehr-strichliste.domain.reducer :as reducer]
   [feuerwehr-strichliste.domain.permissions :as permissions]
   [day8.re-frame.tracing :refer-macros [fn-traced]]))

(re-frame/reg-event-db
 ::edit-user
 (fn-traced [db [_ user]]
            (assoc-in db [:ui :editing-user-id] (:user/id user))))

(re-frame/reg-event-db
 ::close-edit
 (fn-traced [db _]
            (assoc-in db [:ui :editing-user-id] nil)))

(re-frame/reg-event-db
 ::open-profile
 (fn-traced [db _]
            (assoc-in db [:ui :profile-open?] true)))

(re-frame/reg-event-db
 ::close-profile
 (fn-traced [db _]
            (assoc-in db [:ui :profile-open?] false)))

(re-frame/reg-event-fx
 ::user-create
 (fn-traced [{:keys [db]} [_ {:keys [name role pin]}]]
            (let [actor-id   (get-in db [:ui :current-user-id])
                  actor-role (get-in db [:snapshot :users actor-id :user/role])]
              (if (permissions/can? actor-role :manage-users)
                (let [{:keys [snapshot event]}
                      (reducer/apply-event
                       (:snapshot db)
                       (fn [id]
                         (cond-> {:event/type      :user/created
                                  :event/id        id
                                  :event/timestamp (.toISOString (js/Date.))
                                  :event/actor     actor-id
                                  :user/name       name
                                  :user/role       role}
                           ;; no PIN given: the user is created pinless and chooses one
                           ;; themselves the first time they sign in
                           (not (str/blank? pin))
                           (assoc :user/pin-hash (.hashSync bcrypt pin 10)))))]
                  {:db       (assoc db :snapshot snapshot)
                   :persist! {:events [event] :snapshot snapshot}})
                {:db (assoc-in db [:ui :error] {:type :errors/not-allowed :message "Not allowed"})}))))

;; Anyone may update themselves — that is how a member changes their own PIN — but *renaming* is
;; restricted to :manage-users, for oneself as much as for anyone else. A member who mistypes their
;; name asks an admin, which is the point: the name is how everyone else identifies them in the
;; list, the history and the audit log, so it is not theirs alone to change.
;;
;; nil :name means "leave it alone", exactly like nil :role and :status. The self form relies on
;; that and sends no name at all, so the rejection below is reachable only from a caller that
;; explicitly asks for a different name (the REPL, a stale form, some later code). It refuses the
;; whole command rather than quietly substituting the stored name: a caller that asked for a rename
;; and got a silent no-op would be a bug that hides itself.
(re-frame/reg-event-fx
 ::user-update
 (fn-traced [{:keys [db]} [_ {:keys [id name role status pin]}]]
            (let [actor-id   (get-in db [:ui :current-user-id])
                  actor-role (get-in db [:snapshot :users actor-id :user/role])
                  self?      (= actor-id id)
                  manage?    (permissions/can? actor-role :manage-users)
                  current    (get-in db [:snapshot :users id])
                  rename?    (and (some? name) (not= name (:user/name current)))]
              (if (and (or self? manage?)
                       (or (not rename?) manage?))
                (let [{:keys [snapshot event]}
                      (reducer/apply-event
                       (:snapshot db)
                       (fn [ev-id]
                         (cond-> {:event/type      :user/updated
                                  :event/id        ev-id
                                  :event/timestamp (.toISOString (js/Date.))
                                  :event/actor     actor-id
                                  :user/id         id
                                  :user/name       (or name (:user/name current))
                                  :user/role       (or role (:user/role current))
                                  :user/status     (or status (:user/status current))}
                           ;; recorded only on a rename, so the activity log can show
                           ;; "alt → neu" and a PIN change stays a PIN change
                           rename?
                           (assoc :user/name-before (:user/name current))

                           (not (str/blank? pin))
                           (assoc :user/pin-hash (.hashSync bcrypt pin 10)))))]
                  {:db       (assoc db :snapshot snapshot)
                   :persist! {:events [event] :snapshot snapshot}})
                {:db (assoc-in db [:ui :error] {:type :errors/not-allowed :message "Not allowed"})}))))

(re-frame/reg-event-fx
 ::user-link-rfid
 (fn-traced [{:keys [db]} [_ {:keys [chip digest]}]]
            (let [user-id (get-in db [:ui :current-user-id])
                  current (get-in db [:snapshot :users user-id])
                  {:keys [snapshot event]}
                  (reducer/apply-event
                   (:snapshot db)
                   (fn [ev-id]
                     (cond-> {:event/type      :user/updated
                              :event/id        ev-id
                              :event/timestamp (.toISOString (js/Date.))
                              :event/actor     user-id
                              :user/id         user-id
                              :user/name       (:user/name current)
                              :user/role       (:user/role current)
                              :user/status     (:user/status current)
                              :user/rfid-hash  (.hashSync bcrypt chip 10)}
                       digest (assoc :user/rfid-digest digest))))]
              {:db       (-> db
                             (assoc :snapshot snapshot)
                             (assoc-in [:ui :pending-rfid] nil))
               :persist! {:events [event] :snapshot snapshot}})))

(defn hash-pin [pin]
  (.hashSync bcrypt pin 10))

;; Legacy event kept for compatibility
(re-frame/reg-event-fx
 :command/create-user
 (fn-traced [{:keys [db]} [_ {:keys [name role pin-hash]}]]
            (let [{:keys [snapshot event]} (reducer/apply-event
                                            (:snapshot db)
                                            (fn [id]
                                              {:event/type      :user/created
                                               :event/id        id
                                               :event/timestamp (.toISOString (js/Date.))
                                               :event/actor     (or (get-in db [:ui :current-user-id]) "system")
                                               :user/name       name
                                               :user/role       role
                                               :user/pin-hash   pin-hash}))]
              {:db       (assoc db :snapshot snapshot)
               :persist! {:events [event] :snapshot snapshot}})))
