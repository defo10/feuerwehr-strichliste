(ns feuerwehr-strichliste.auth.pin-setup-test
  (:require [cljs.test :refer-macros [deftest testing is use-fixtures]]
            [malli.core :as m]
            [re-frame.core :as re-frame]
            [re-frame.db :as rf-db]
            ["bcryptjs" :as bcrypt]
            [feuerwehr-strichliste.events :as events]
            [feuerwehr-strichliste.schema.domain :as schema]
            [feuerwehr-strichliste.auth.db :as auth-db]
            [feuerwehr-strichliste.auth.events :as auth-events]
            [feuerwehr-strichliste.user.events :as user-events]))

(def ^:private pin-hash "$2b$10$fSviXQEHvZ/dHtwvKUREbOFZcc9Recla6YM4vFMmgbLb9hyNLpij.")

(use-fixtures :each
  {:before (fn []
             (re-frame/reg-fx :persist! (fn [_] nil))
             (re-frame/reg-fx :navigate (fn [_] nil))
             (re-frame/dispatch-sync [::events/initialize-empty-db]))})

(defn- users []
  (vals (get-in @rf-db/app-db [:snapshot :users])))

(defn- user-named [name]
  (first (filter #(= name (:user/name %)) (users))))

(defn- create-pinless!
  "Creates a pinless user of `role` via the admin path, then leaves nobody signed in."
  [name role]
  (swap! rf-db/app-db assoc-in [:ui :current-user-id] "system")
  (re-frame/dispatch-sync [:command/create-user {:name "Admin" :role :admin :pin-hash pin-hash}])
  (let [admin (user-named "Admin")]
    (swap! rf-db/app-db assoc-in [:ui :current-user-id] (:user/id admin))
    (re-frame/dispatch-sync [::user-events/user-create {:name name :role role :pin ""}])
    (swap! rf-db/app-db assoc-in [:ui :current-user-id] nil)
    (user-named name)))

(defn- enter-setup-pin! [digits]
  (doseq [d digits]
    (re-frame/dispatch-sync [::auth-events/pin-setup-digit (str d)])))

(deftest create-pinless-user
  (testing "a user created without a PIN has no :user/pin-hash key at all — not a nil value"
    (let [user (create-pinless! "Alex" :member)]
      (is (not (contains? user :user/pin-hash)))
      (is (m/validate schema/User user))
      (is (auth-db/pin-setup-required? user)))))

(deftest select-pinless-member-forces-setup
  (testing "tapping a pinless member signs them in and leaves PIN setup pending"
    (let [user (create-pinless! "Alex" :member)]
      (re-frame/dispatch-sync [::auth-events/select-user user])
      (is (= (:user/id user) (get-in @rf-db/app-db [:ui :current-user-id])))
      (is (auth-db/pin-setup-required? (user-named "Alex"))))))

(deftest select-pinless-guest-skips-setup
  (testing "a pinless guest signs in with one tap and is never asked for a PIN"
    (let [guest (create-pinless! "Gast" :guest)]
      (re-frame/dispatch-sync [::auth-events/select-user guest])
      (is (= (:user/id guest) (get-in @rf-db/app-db [:ui :current-user-id])))
      (is (not (auth-db/pin-setup-required? (user-named "Gast")))))))

(deftest select-user-with-pin-opens-keypad
  (testing "a user with a PIN still has to verify it — no session until bcrypt says so"
    (create-pinless! "Alex" :member)
    (let [admin (user-named "Admin")]
      (re-frame/dispatch-sync [::auth-events/select-user admin])
      (is (nil? (get-in @rf-db/app-db [:ui :current-user-id])))
      (is (= (:user/id admin) (get-in @rf-db/app-db [:ui :pin :user-id]))))))

(deftest pin-setup-commits-on-fourth-digit
  (testing "four digits set the PIN, clear the dialog and end the forced setup"
    (let [user (create-pinless! "Alex" :member)]
      (re-frame/dispatch-sync [::auth-events/select-user user])
      (enter-setup-pin! "1234")
      (let [user' (user-named "Alex")]
        (is (bcrypt/compareSync "1234" (:user/pin-hash user')))
        (is (not (auth-db/pin-setup-required? user')))
        (is (= "" (get-in @rf-db/app-db [:ui :pin-setup :digits])))
        (is (= (:user/id user) (get-in @rf-db/app-db [:ui :current-user-id]))
            "the user stays signed in")

        (testing "a further digit cannot overwrite the PIN it just set"
          (re-frame/dispatch-sync [::auth-events/pin-setup-digit "9"])
          (is (= (:user/pin-hash user') (:user/pin-hash (user-named "Alex"))))
          (is (= "" (get-in @rf-db/app-db [:ui :pin-setup :digits]))))))))

(deftest abort-signs-out-and-leaves-user-pinless
  (testing "Abbrechen ends the session; the user is prompted again on the next tap"
    (let [user (create-pinless! "Alex" :member)]
      (re-frame/dispatch-sync [::auth-events/select-user user])
      (enter-setup-pin! "12")
      (re-frame/dispatch-sync [::auth-events/sign-out])
      (is (nil? (get-in @rf-db/app-db [:ui :current-user-id])))
      (is (= "" (get-in @rf-db/app-db [:ui :pin-setup :digits])))
      (is (auth-db/pin-setup-required? (user-named "Alex"))))))

(deftest rfid-suppressed-during-setup
  (testing "a chip scan while setup is pending must not stack a link dialog on the modal"
    (let [user (create-pinless! "Alex" :member)]
      (re-frame/dispatch-sync [::auth-events/select-user user])
      (swap! rf-db/app-db assoc :active-panel :overview-panel)
      (re-frame/dispatch-sync [::auth-events/rfid-input "0123456789"])
      (is (nil? (get-in @rf-db/app-db [:ui :pending-rfid])))

      (testing "and works again once the PIN is set"
        (enter-setup-pin! "1234")
        (re-frame/dispatch-sync [::auth-events/rfid-input "0123456789"])
        (is (= {:chip "0123456789" :digest nil} (get-in @rf-db/app-db [:ui :pending-rfid])))))))

(deftest pin-set-event-validates
  (testing ":auth/pin-set round-trips through the DomainEvent multi-schema"
    (is (m/validate schema/DomainEvent
                    {:event/type      :auth/pin-set
                     :event/id        "01234567-89ab-7def-8000-000000000000"
                     :event/timestamp "2026-07-13T10:00:00.000Z"
                     :event/actor     "user-1"
                     :user/pin-hash   pin-hash}))))
