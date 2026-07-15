(ns feuerwehr-strichliste.sync.subs
  (:require
   [re-frame.core :as re-frame]
   [feuerwehr-strichliste.sync.flush :as flush]))

(re-frame/reg-sub
 ::sync
 (fn [db _]
   (get-in db [:ui :sync])))

;; nil when there is nothing an admin needs to act on. Recomputes whenever [:ui :sync] changes,
;; which every flush guarantees via :measured-at.
(re-frame/reg-sub
 ::staleness
 :<- [::sync]
 (fn [{:keys [state backlog oldest-unsynced] :as sync} _]
   (let [now (js/Date.now)]
     (when (flush/stale? sync now)
       {:blocked? (= state :blocked)
        :backlog  backlog
        :days     (when oldest-unsynced (flush/days-since oldest-unsynced now))}))))
