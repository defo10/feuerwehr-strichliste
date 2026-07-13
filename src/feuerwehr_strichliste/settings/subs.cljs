(ns feuerwehr-strichliste.settings.subs
  (:require [re-frame.core :as re-frame]))

(re-frame/reg-sub
 ::import-state
 (fn [db _]
   (get-in db [:ui :import])))

(re-frame/reg-sub
 ::import-result
 (fn [db _]
   (get-in db [:ui :import-result])))

(re-frame/reg-sub
 ::import-summary
 :<- [::import-state]
 (fn [{:keys [rows]} _]
   (when (seq rows)
     {:count (count rows)
      :total (reduce + 0 (map :amount rows))})))
