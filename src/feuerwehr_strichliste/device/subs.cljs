(ns feuerwehr-strichliste.device.subs
  (:require
   [re-frame.core :as re-frame]))

(re-frame/reg-sub
 ::right-inset
 (fn [db _]
   (get-in db [:ui :device :right-inset])))
