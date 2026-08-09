(ns feuerwehr-strichliste.user.subs
  (:require [re-frame.core :as re-frame]
            [feuerwehr-strichliste.subs :as app-subs]
            [feuerwehr-strichliste.domain.permissions :as permissions]))

(re-frame/reg-sub
 ::users-map
 (fn [db _]
   (get-in db [:snapshot :users])))

(re-frame/reg-sub
 ::editing-user-id
 (fn [db _]
   (get-in db [:ui :editing-user-id])))

(re-frame/reg-sub
 ::editing-user
 :<- [::editing-user-id]
 :<- [::users-map]
 (fn [[id users-map] _]
   (get users-map id)))

(re-frame/reg-sub
 ::profile-open?
 (fn [db _]
   (get-in db [:ui :profile-open?])))

(re-frame/reg-sub
 ::can-manage-users?
 :<- [::app-subs/current-user]
 (fn [user _]
   (permissions/can? (:user/role user) :manage-users)))

(re-frame/reg-sub
 ::all-users
 :<- [::users-map]
 (fn [users-map _]
   (->> users-map vals (sort-by :user/name))))

(defn totals
  "Headcount and the two sides of the ledger, deliberately not netted: they point in opposite
  directions, and a single figure would let a growing pile of debt hide behind other members'
  credit.

  Counts every user, whatever their role or status. The table's search and Inaktive-zeigen
  filters narrow what is listed, not what is owed — an archived member's debt is the easiest
  money to forget."
  [users-map]
  (reduce (fn [acc user]
            (let [balance (:user/balance user 0)]
              (cond-> (update acc :count inc)
                (pos? balance) (update :credits + balance)
                (neg? balance) (update :debts + balance))))
          {:count 0 :credits 0 :debts 0}
          (vals users-map)))

(re-frame/reg-sub
 ::totals
 :<- [::users-map]
 (fn [users-map _]
   (totals users-map)))
