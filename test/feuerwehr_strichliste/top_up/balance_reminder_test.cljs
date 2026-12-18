(ns feuerwehr-strichliste.top-up.balance-reminder-test
  (:require [cljs.test :refer-macros [deftest testing is use-fixtures]]
            [re-frame.core :as re-frame]
            [re-frame.db :as rf-db]
            [feuerwehr-strichliste.events :as events]
            [feuerwehr-strichliste.auth.events :as auth-events]
            [feuerwehr-strichliste.top-up.events :as top-up-events]
            [feuerwehr-strichliste.top-up.subs :as top-up-subs]))

;; bcrypt hash of "1234"
(def ^:private pin-hash "$2b$10$fSviXQEHvZ/dHtwvKUREbOFZcc9Recla6YM4vFMmgbLb9hyNLpij.")

(use-fixtures :each
  {:before (fn []
             (re-frame/reg-fx :persist! (fn [_] nil))
             (re-frame/reg-fx :navigate (fn [_] nil))
             (re-frame/dispatch-sync [::events/initialize-empty-db]))})

(defn- member [balance]
  {:user/id "alex" :user/name "Alex" :user/role :member :user/status :active
   :user/pin-hash pin-hash :user/balance balance :user/history []})

(deftest who-is-reminded
  (testing "a negative balance is reminded of once the sign-in armed it"
    (is (= -1250 (top-up-subs/balance-reminder true (member -1250)))))
  (testing "nothing to remind of at zero or above"
    (is (nil? (top-up-subs/balance-reminder true (member 0))))
    (is (nil? (top-up-subs/balance-reminder true (member 500)))))
  (testing "dismissed for this sign-in"
    (is (nil? (top-up-subs/balance-reminder false (member -1250)))))
  (testing "guests are never reminded"
    (is (nil? (top-up-subs/balance-reminder true (assoc (member -1250) :user/role :guest)))))
  (testing "kitchen staff and admins are members too"
    (is (= -1250 (top-up-subs/balance-reminder true (assoc (member -1250) :user/role :kitchen))))
    (is (= -1250 (top-up-subs/balance-reminder true (assoc (member -1250) :user/role :admin)))))
  (testing "not on top of the first-time PIN setup"
    (is (nil? (top-up-subs/balance-reminder true (dissoc (member -1250) :user/pin-hash))))))

(defn- sign-in-by-pin! []
  (re-frame/dispatch-sync [::auth-events/select-user (member -1250)])
  (doseq [d "1234"] (re-frame/dispatch-sync [::auth-events/pin-digit (str d)])))

(deftest every-sign-in-re-arms-the-reminder
  (swap! rf-db/app-db assoc-in [:snapshot :users "alex"] (member -1250))
  (sign-in-by-pin!)
  (is (= "alex" (get-in @rf-db/app-db [:ui :current-user-id])))
  (is (true? (get-in @rf-db/app-db [:ui :balance-reminder?])))

  (testing "Später dismisses it for this sign-in"
    (re-frame/dispatch-sync [::top-up-events/dismiss-balance-reminder])
    (is (false? (get-in @rf-db/app-db [:ui :balance-reminder?]))))

  (testing "signing out and in again shows it again"
    (re-frame/dispatch-sync [::auth-events/sign-out])
    (is (false? (get-in @rf-db/app-db [:ui :balance-reminder?])))
    (sign-in-by-pin!)
    (is (true? (get-in @rf-db/app-db [:ui :balance-reminder?])))))
