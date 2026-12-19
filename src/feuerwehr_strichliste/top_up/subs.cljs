(ns feuerwehr-strichliste.top-up.subs
  (:require [re-frame.core :as re-frame]
            [feuerwehr-strichliste.subs :as app-subs]
            [feuerwehr-strichliste.user.subs :as user-subs]
            [feuerwehr-strichliste.domain.permissions :as permissions]
            [feuerwehr-strichliste.auth.db :as auth-db]))

(re-frame/reg-sub
 ::top-ups-map
 :<- [::user-subs/users-map]
 (fn [users-map _]
   (into {}
         (for [[uid user] users-map
               entry      (:user/history user)
               :when      (= :top-up (:history/type entry))]
           [(:history/id entry)
            {:top-up/id           (:history/id entry)
             :top-up/user-id      uid
             :top-up/amount       (:top-up/amount entry)
             :top-up/requested-at (:history/timestamp entry)
             :top-up/requested-by (:history/actor entry)
             :top-up/status       (:history/status entry)
             :top-up/reviewed-at  (:top-up/reviewed-at entry)
             :top-up/reviewed-by  (:top-up/reviewed-by entry)
             :guest/reference     (:guest/reference entry)}]))))

(re-frame/reg-sub
 ::top-ups-sorted
 :<- [::top-ups-map]
 (fn [top-ups-map _]
   (sort-by (juxt #(if (= :active (:top-up/status %)) 0 1)
                  #(- (.getTime (js/Date. (:top-up/requested-at %)))))
            (vals top-ups-map))))

(re-frame/reg-sub
 ::can-confirm-top-ups?
 :<- [::app-subs/current-user]
 (fn [user _]
   (permissions/can? (:user/role user) :confirm-top-ups)))

(re-frame/reg-sub
 ::pending-top-up
 (fn [db _] (get-in db [:ui :pending-top-up])))

(re-frame/reg-sub
 ::top-up-editing?
 (fn [db _] (get-in db [:ui :top-up-editing?])))

;; admin-configured payment instructions shown to members on top-up (free text, may be nil/empty)
(re-frame/reg-sub
 ::payment-instructions
 (fn [db _] (get-in db [:snapshot :payment-instructions])))

(defn balance-reminder
  "The negative balance to remind `user` of, or nil. Shown once per sign-in (`armed?`), never to
  guests, and not while first-time PIN setup is open, which blocks the screen and must not get a
  dialog on top."
  [armed? user]
  (let [balance (:user/balance user 0)]
    (when (and armed?
               (neg? balance)
               (not= :guest (:user/role user))
               (not (auth-db/pin-setup-required? user)))
      balance)))

(re-frame/reg-sub
 ::balance-reminder-armed?
 (fn [db _]
   (get-in db [:ui :balance-reminder?])))

(re-frame/reg-sub
 ::balance-reminder
 :<- [::balance-reminder-armed?]
 :<- [::app-subs/current-user]
 (fn [[armed? user] _]
   (balance-reminder armed? user)))
