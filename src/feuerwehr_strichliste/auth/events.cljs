(ns feuerwehr-strichliste.auth.events
  (:require
   [re-frame.core :as re-frame]
   [feuerwehr-strichliste.auth.db :as auth-db]
   [feuerwehr-strichliste.domain.reducer :as reducer]
   ["bcryptjs" :as bcrypt]
   [day8.re-frame.tracing :refer-macros [fn-traced]]))

(defn- sign-in
  "Signs `user` in and navigates to the overview. A pinless user reaches this without
  presenting a credential; the log records the sign-in the same way either way."
  [db user]
  (let [{:keys [snapshot event]} (reducer/apply-event
                                  (:snapshot db)
                                  (fn [id]
                                    {:event/type      :auth/sign-in-attempted
                                     :event/id        id
                                     :event/timestamp (.toISOString (js/Date.))
                                     :event/actor     (:user/id user)
                                     :auth/success    true}))]
    {:db       (-> db
                   (assoc :snapshot snapshot)
                   (assoc-in [:ui :current-user-id] (:user/id user)))
     :persist! {:events [event] :snapshot snapshot}
     :navigate :overview}))

(re-frame/reg-event-db
 ::open-pin-modal
 (fn-traced [db [_ user]]
            (assoc-in db [:ui :pin] {:user-id (:user/id user) :digits "" :error nil :success false})))

(re-frame/reg-event-fx
 ::select-user
 (fn-traced [{:keys [db]} [_ user]]
            (if (:user/pin-hash user)
              {:db (assoc-in db [:ui :pin] {:user-id (:user/id user) :digits "" :error nil :success false})}
              ;; pinless: sign in straight away. Whether they are then forced to choose a PIN
              ;; is derived from the user (guests are exempt), not decided here.
              (sign-in db user))))

(re-frame/reg-event-db
 ::close-pin-modal
 (fn-traced [db _]
            (assoc-in db [:ui :pin :user-id] nil)))

(re-frame/reg-event-db
 ::pin-backspace
 (fn-traced [db _]
            (update-in db [:ui :pin :digits]
                       #(subs % 0 (max 0 (dec (count %)))))))

(re-frame/reg-event-fx
 ::pin-digit
 (fn-traced [{:keys [db]} [_ digit]]
            (let [current   (get-in db [:ui :pin :digits])
                  new-pin   (if (< (count current) 4) (str current digit) current)
                  complete? (= 4 (count new-pin))
                  db'       (-> db
                                (assoc-in [:ui :pin :digits] new-pin)
                                (assoc-in [:ui :pin :error] nil))]
              (if-not complete?
                {:db db'}
                (let [user-id                    (get-in db [:ui :pin :user-id])
                      user                       (get-in db [:snapshot :users user-id])
                      valid?                     (bcrypt/compareSync new-pin (:user/pin-hash user))
                      {:keys [snapshot event]}   (reducer/apply-event
                                                  (:snapshot db)
                                                  (fn [id]
                                                    {:event/type      :auth/sign-in-attempted
                                                     :event/id        id
                                                     :event/timestamp (.toISOString (js/Date.))
                                                     :event/actor     (:user/id user)
                                                     :auth/success    valid?}))]
                  (if valid?
                    {:db       (-> db'
                                   (assoc :snapshot snapshot)
                                   (assoc-in [:ui :current-user-id] (:user/id user)))
                     :persist! {:events [event] :snapshot snapshot}
                     :navigate :overview}
                    {:db       (-> db'
                                   (assoc :snapshot snapshot)
                                   (assoc-in [:ui :pin :digits] "")
                                   (assoc-in [:ui :pin :error] "Falsche PIN"))
                     :persist! {:events [event] :snapshot snapshot}}))))))

(re-frame/reg-event-db
 ::pin-setup-backspace
 (fn-traced [db _]
            (update-in db [:ui :pin-setup :digits]
                       #(subs % 0 (max 0 (dec (count %)))))))

(re-frame/reg-event-fx
 ::pin-setup-digit
 (fn-traced [{:keys [db]} [_ digit]]
            (let [user-id   (get-in db [:ui :current-user-id])
                  user      (get-in db [:snapshot :users user-id])
                  current   (get-in db [:ui :pin-setup :digits])
                  new-pin   (if (< (count current) 4) (str current digit) current)
                  complete? (= 4 (count new-pin))]
              (cond
                ;; the user already has a PIN — a stray dispatch racing the closing modal
                (not (auth-db/pin-setup-required? user))
                {:db db}

                (not complete?)
                {:db (assoc-in db [:ui :pin-setup :digits] new-pin)}

                :else
                (let [{:keys [snapshot event]}
                      (reducer/apply-event
                       (:snapshot db)
                       (fn [id]
                         {:event/type      :auth/pin-set
                          :event/id        id
                          :event/timestamp (.toISOString (js/Date.))
                          :event/actor     user-id
                          :user/pin-hash   (.hashSync bcrypt new-pin 10)}))]
                  {:db       (-> db
                                 (assoc :snapshot snapshot)
                                 (assoc-in [:ui :pin-setup :digits] ""))
                   :persist! {:events [event] :snapshot snapshot}})))))

(re-frame/reg-event-fx
 ::sign-out
 (fn-traced [{:keys [db]} _]
            (let [{:keys [snapshot event]} (reducer/apply-event
                                            (:snapshot db)
                                            (fn [id]
                                              {:event/type      :auth/signed-out
                                               :event/id        id
                                               :event/timestamp (.toISOString (js/Date.))
                                               :event/actor     (get-in db [:ui :current-user-id])}))]
              {:db       (-> db
                             (assoc :snapshot snapshot)
                             (assoc-in [:ui :current-user-id] nil)
                             (assoc-in [:ui :pin] {:user-id nil :digits "" :error nil :success false})
                             (assoc-in [:ui :pin-setup] {:digits ""})
                             (assoc-in [:ui :rfid-capture] nil)
                             (assoc-in [:ui :cart] {})
                             (assoc-in [:ui :active-tab] :drink))
               :persist! {:events [event] :snapshot snapshot}
               :navigate :home})))

(re-frame/reg-event-db
 ::clear-rfid-toast
 (fn-traced [db _]
            (assoc-in db [:ui :rfid-toast] nil)))

(re-frame/reg-event-db
 ::clear-pending-rfid
 (fn-traced [db _]
            (assoc-in db [:ui :pending-rfid] nil)))

(re-frame/reg-event-db
 ::start-rfid-capture
 (fn-traced [db _]
            (assoc-in db [:ui :rfid-capture] :waiting)))

(re-frame/reg-event-db
 ::cancel-rfid-capture
 (fn-traced [db _]
            (assoc-in db [:ui :rfid-capture] nil)))

(re-frame/reg-event-fx
 ::rfid-input
 (fn-traced [{:keys [db]} [_ rfid-string]]
            (case (:active-panel db)
              :home-panel
              (let [users  (vals (get-in db [:snapshot :users]))
                    user   (first (filter (fn [u]
                                            (when-let [h (:user/rfid-hash u)]
                                              (bcrypt/compareSync rfid-string h)))
                                          users))]
                (if (and user (= :active (:user/status user)))
                  (let [{:keys [snapshot event]} (reducer/apply-event
                                                  (:snapshot db)
                                                  (fn [id]
                                                    {:event/type      :auth/sign-in-attempted
                                                     :event/id        id
                                                     :event/timestamp (.toISOString (js/Date.))
                                                     :event/actor     (:user/id user)
                                                     :auth/success    true}))]
                    {:db       (-> db
                                   (assoc :snapshot snapshot)
                                   (assoc-in [:ui :current-user-id] (:user/id user)))
                     :persist! {:events [event] :snapshot snapshot}
                     :navigate :overview})
                  {:db             (assoc-in db [:ui :rfid-toast] {:message "Chip nicht erkannt" :type :error})
                   :dispatch-after {:ms 3000 :dispatch [::clear-rfid-toast]}}))

              :overview-panel
              (let [current-user-id (get-in db [:ui :current-user-id])
                    current-user    (get-in db [:snapshot :users current-user-id])
                    current-hash    (:user/rfid-hash current-user)
                    already-linked? (and current-hash (bcrypt/compareSync rfid-string current-hash))]
                ;; while PIN setup is pending, chip linking is suppressed: a pinless user cannot
                ;; own a chip yet, and a link dialog must not stack on the blocking setup modal
                (cond
                  (auth-db/pin-setup-required? current-user)
                  {:db db}

                  ;; a stray scan of one's own chip is ignored, but a member who asked to read
                  ;; in a chip is waiting for an answer
                  already-linked?
                  (if (get-in db [:ui :rfid-capture])
                    {:db (assoc-in db [:ui :rfid-capture] :already-linked)}
                    {:db db})

                  :else
                  {:db (-> db
                           (assoc-in [:ui :rfid-capture] nil)
                           (assoc-in [:ui :pending-rfid] rfid-string))}))

              {:db db})))
