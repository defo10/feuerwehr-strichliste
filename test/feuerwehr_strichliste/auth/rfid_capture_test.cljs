(ns feuerwehr-strichliste.auth.rfid-capture-test
  (:require [cljs.test :refer-macros [deftest testing is use-fixtures]]
            [re-frame.core :as re-frame]
            [re-frame.db :as rf-db]
            ["bcryptjs" :as bcrypt]
            [feuerwehr-strichliste.events :as events]
            [feuerwehr-strichliste.auth.events :as auth-events]
            [feuerwehr-strichliste.user.events :as user-events]))

(def ^:private pin-hash "$2b$10$fSviXQEHvZ/dHtwvKUREbOFZcc9Recla6YM4vFMmgbLb9hyNLpij.")

(use-fixtures :each
  {:before (fn []
             (re-frame/reg-fx :persist! (fn [_] nil))
             (re-frame/reg-fx :navigate (fn [_] nil))
             (re-frame/dispatch-sync [::events/initialize-empty-db]))})

(defn- sign-in-alex-on-overview!
  "Creates Alex with a PIN, signs them in and puts them on the overview, where scans are handled."
  []
  (swap! rf-db/app-db assoc-in [:ui :current-user-id] "system")
  (re-frame/dispatch-sync [:command/create-user {:name "Alex" :role :member :pin-hash pin-hash}])
  (let [alex (first (vals (get-in @rf-db/app-db [:snapshot :users])))]
    (swap! rf-db/app-db #(-> %
                             (assoc-in [:ui :current-user-id] (:user/id alex))
                             (assoc :active-panel :overview-panel)))
    alex))

(defn- ui [k] (get-in @rf-db/app-db [:ui k]))

(deftest scanning-a-new-chip-after-asking-for-one
  (sign-in-alex-on-overview!)
  (re-frame/dispatch-sync [::auth-events/start-rfid-capture])
  (is (= :waiting (ui :rfid-capture)))

  (testing "the scan replaces the waiting dialog with the link confirmation"
    (re-frame/dispatch-sync [::auth-events/rfid-input "0012345678"])
    (is (nil? (ui :rfid-capture)))
    (is (= {:chip "0012345678" :digest nil} (ui :pending-rfid))))

  (testing "confirming links the chip to the signed-in user"
    (re-frame/dispatch-sync [::user-events/user-link-rfid {:chip "0012345678" :digest nil}])
    (let [alex (first (vals (get-in @rf-db/app-db [:snapshot :users])))]
      (is (bcrypt/compareSync "0012345678" (:user/rfid-hash alex))))
    (is (nil? (ui :pending-rfid)))))

(deftest scanning-ones-own-chip-after-asking-for-one
  (sign-in-alex-on-overview!)
  (re-frame/dispatch-sync [::auth-events/rfid-input "0012345678"])
  (re-frame/dispatch-sync [::user-events/user-link-rfid {:chip "0012345678" :digest nil}])

  (re-frame/dispatch-sync [::auth-events/start-rfid-capture])
  (re-frame/dispatch-sync [::auth-events/rfid-input "0012345678"])
  (testing "the waiting dialog says so instead of waiting forever"
    (is (= :already-linked (ui :rfid-capture)))
    (is (nil? (ui :pending-rfid)))))

(deftest scanning-ones-own-chip-without-asking-stays-silent
  (sign-in-alex-on-overview!)
  (re-frame/dispatch-sync [::auth-events/rfid-input "0012345678"])
  (re-frame/dispatch-sync [::user-events/user-link-rfid {:chip "0012345678" :digest nil}])

  (re-frame/dispatch-sync [::auth-events/rfid-input "0012345678"])
  (is (nil? (ui :rfid-capture)))
  (is (nil? (ui :pending-rfid))))

(deftest cancelling-and-signing-out-end-the-capture
  (sign-in-alex-on-overview!)
  (testing "Abbrechen closes the waiting dialog"
    (re-frame/dispatch-sync [::auth-events/start-rfid-capture])
    (re-frame/dispatch-sync [::auth-events/cancel-rfid-capture])
    (is (nil? (ui :rfid-capture))))

  (testing "signing out does not leave the dialog behind for the next user"
    (re-frame/dispatch-sync [::auth-events/start-rfid-capture])
    (re-frame/dispatch-sync [::auth-events/sign-out])
    (is (nil? (ui :rfid-capture)))))
