(ns feuerwehr-strichliste.auth.subs
  (:require [re-frame.core :as re-frame]
            [feuerwehr-strichliste.subs :as app-subs]
            [feuerwehr-strichliste.auth.db :as auth-db]
            [feuerwehr-strichliste.user.subs :as user-subs]))

(re-frame/reg-sub
 ::pin-state
 (fn [db _]
   (get-in db [:ui :pin])))

(re-frame/reg-sub
 ::pin-setup-digits
 (fn [db _]
   (get-in db [:ui :pin-setup :digits])))

(re-frame/reg-sub
 ::pin-setup-user
 :<- [::app-subs/current-user]
 (fn [user _]
   (when (auth-db/pin-setup-required? user) user)))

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

(re-frame/reg-sub
 ::rfid-capture
 (fn [db _]
   (get-in db [:ui :rfid-capture])))
