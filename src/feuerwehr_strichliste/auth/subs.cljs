(ns feuerwehr-strichliste.auth.subs
  (:require [re-frame.core :as re-frame]
            [feuerwehr-strichliste.user.subs :as user-subs]))

(re-frame/reg-sub
 ::pin-state
 (fn [db _]
   (get-in db [:ui :pin])))

(re-frame/reg-sub
 ::pin-user
 :<- [::pin-state]
 :<- [::user-subs/users-map]
 (fn [[pin users-map] _]
   (get users-map (:user-id pin))))

(re-frame/reg-sub
 ::rfid-toast
 (fn [db _]
   (get-in db [:ui :rfid-toast])))

(re-frame/reg-sub
 ::pending-rfid
 (fn [db _]
   (get-in db [:ui :pending-rfid])))
