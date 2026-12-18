(ns feuerwehr-strichliste.subs
  (:require
   [re-frame.core :as re-frame]
   [feuerwehr-strichliste.ledger :as ledger]))

;; thin extractors: id → name only. Balance/stock changes rewrite [:snapshot :items]/[:users]
;; constantly, but leave these maps =-equal, so downstream ledger projections are not recomputed.
(re-frame/reg-sub
 ::item-names
 (fn [db _]
   (update-vals (get-in db [:snapshot :items]) :item/name)))

(re-frame/reg-sub
 ::user-names
 (fn [db _]
   (update-vals (get-in db [:snapshot :users]) :user/name)))

(re-frame/reg-sub
 ::active-panel
 (fn [db _]
   (:active-panel db)))

(re-frame/reg-sub
 ::error
 (fn [db _]
   (get-in db [:ui :error])))

(re-frame/reg-sub
 ::current-user
 (fn [db _]
   (get-in db [:snapshot :users (get-in db [:ui :current-user-id])])))

(re-frame/reg-sub
 ::current-user-balance
 :<- [::current-user]
 (fn [user _]
   (get user :user/balance 0)))

(re-frame/reg-sub
 ::persist-failure
 (fn [db _]
   (get-in db [:ui :persist-failure])))

(re-frame/reg-sub
 ::activity-log
 (fn [db _]
   (get-in db [:ui :activity-log])))

(defn top-up-requests-by-id
  "The :balance/top-up-requested events of `event-log`, by :event/id — what a confirmation's
  :top-up/request-id points at."
  [event-log]
  (into {}
        (comp (filter #(= :balance/top-up-requested (:event/type %)))
              (map (juxt :event/id identity)))
        event-log))

(re-frame/reg-sub
 ::top-up-requests-by-id
 :<- [::activity-log]
 (fn [event-log _]
   (top-up-requests-by-id event-log)))

(re-frame/reg-sub
 ::user-events-for
 (fn [db [_ user-id]]
   (rseq (get-in db [:snapshot :users user-id :user/history] []))))

;; a user's history projected into ledger view models, newest first
(re-frame/reg-sub
 ::user-ledger-for
 (fn [[_ user-id] _]
   [(re-frame/subscribe [::item-names])
    (re-frame/subscribe [::user-names])
    (re-frame/subscribe [::user-events-for user-id])])
 (fn [[item-names user-names events] _]
   (mapv #(ledger/history-entry->ledger item-names user-names %) events)))

;; the current user's history projected into ledger view models and grouped into sessions
;; (entries sharing a timestamp — a checkout and its top-up), newest session first
(re-frame/reg-sub
 ::current-user-ledger
 (fn [_ _]
   [(re-frame/subscribe [::item-names])
    (re-frame/subscribe [::user-names])
    (re-frame/subscribe [::current-user])])
 (fn [[item-names user-names user] _]
   (when user
     (->> (:user/history user)
          (map #(ledger/history-entry->ledger item-names user-names %))
          (group-by :ledger/timestamp)
          (sort-by key)
          reverse
          (map val)))))
