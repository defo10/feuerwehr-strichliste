(ns feuerwehr-strichliste.auth.chip-sign-in-test
  (:require [cljs.test :refer-macros [deftest testing is use-fixtures]]
            [malli.core :as m]
            [re-frame.core :as re-frame]
            [re-frame.db :as rf-db]
            [feuerwehr-strichliste.events :as events]
            [feuerwehr-strichliste.schema.domain :as schema]
            [feuerwehr-strichliste.auth.events :as auth-events]
            [feuerwehr-strichliste.user.events :as user-events]))

(def ^:private pin-hash "$2b$10$fSviXQEHvZ/dHtwvKUREbOFZcc9Recla6YM4vFMmgbLb9hyNLpij.")

;; digests as auth.chip-digest produces them, under this tablet's key "0a1b2c3d"
(def ^:private alex-chip-digest  (str "0a1b2c3d:" (apply str (repeat 64 "a"))))
(def ^:private other-chip-digest (str "0a1b2c3d:" (apply str (repeat 64 "b"))))
;; the same chip as alex-chip-digest, digested by the tablet the backup came from
(def ^:private old-tablet-digest (str "99999999:" (apply str (repeat 64 "c"))))

(def ^:private persisted (atom []))

(use-fixtures :each
  {:before (fn []
             (reset! persisted [])
             (re-frame/reg-fx :persist! (fn [{:keys [events]}] (swap! persisted into events)))
             (re-frame/reg-fx :navigate (fn [_] nil))
             (re-frame/reg-fx :dispatch-after (fn [_] nil))
             (re-frame/dispatch-sync [::events/initialize-empty-db]))})

(defn- alex []
  (first (filter #(= "Alex" (:user/name %)) (vals (get-in @rf-db/app-db [:snapshot :users])))))

(defn- alex-links-chip!
  "Creates Alex and links chip 0012345678 from the overview, with `digest` (nil: no chip key)."
  [digest]
  (swap! rf-db/app-db assoc-in [:ui :current-user-id] "system")
  (re-frame/dispatch-sync [:command/create-user {:name "Alex" :role :member :pin-hash pin-hash}])
  (swap! rf-db/app-db assoc-in [:ui :current-user-id] (:user/id (alex)))
  (re-frame/dispatch-sync [::user-events/user-link-rfid {:chip "0012345678" :digest digest}])
  (swap! rf-db/app-db #(-> %
                           (assoc-in [:ui :current-user-id] nil)
                           (assoc :active-panel :home-panel)))
  (reset! persisted []))

(defn- signed-in-user-id [] (get-in @rf-db/app-db [:ui :current-user-id]))
(defn- toast [] (get-in @rf-db/app-db [:ui :rfid-toast :message]))
(defn- persisted-types [] (mapv :event/type @persisted))

(deftest a-chip-with-a-current-digest-signs-in-by-lookup
  (alex-links-chip! alex-chip-digest)
  (re-frame/dispatch-sync [::auth-events/rfid-input "0012345678" alex-chip-digest])
  (is (= (:user/id (alex)) (signed-in-user-id)))
  (is (= [:auth/sign-in-attempted] (persisted-types))))

(deftest a-chip-linked-before-digests-is-checked-by-bcrypt-once
  (alex-links-chip! nil)
  (is (nil? (:user/rfid-digest (alex))))

  (testing "the scan shows a toast first, so the screen is not frozen without a word"
    (re-frame/dispatch-sync [::auth-events/rfid-input "0012345678" alex-chip-digest])
    (is (= "Chip wird geprüft…" (toast)))
    (is (nil? (signed-in-user-id))))

  (testing "bcrypt finds Alex, signs them in and records the digest"
    (re-frame/dispatch-sync [::auth-events/rfid-check-by-bcrypt "0012345678" alex-chip-digest])
    (is (= (:user/id (alex)) (signed-in-user-id)))
    (is (nil? (toast)))
    (is (= [:auth/sign-in-attempted :user/rfid-digest-recorded] (persisted-types)))
    (is (= alex-chip-digest (:user/rfid-digest (alex))))
    (is (every? #(m/validate schema/DomainEvent %) @persisted))))

(deftest a-digest-from-another-tablet-falls-back-to-bcrypt
  (alex-links-chip! old-tablet-digest)
  (re-frame/dispatch-sync [::auth-events/rfid-input "0012345678" alex-chip-digest])
  (is (= "Chip wird geprüft…" (toast)))
  (re-frame/dispatch-sync [::auth-events/rfid-check-by-bcrypt "0012345678" alex-chip-digest])
  (is (= (:user/id (alex)) (signed-in-user-id)))
  (is (= alex-chip-digest (:user/rfid-digest (alex)))))

(deftest an-unknown-chip-is-rejected-at-once-when-every-digest-is-current
  (alex-links-chip! alex-chip-digest)
  (re-frame/dispatch-sync [::auth-events/rfid-input "0099999999" other-chip-digest])
  (is (= "Chip nicht erkannt" (toast)))
  (is (nil? (signed-in-user-id))))

(deftest an-unknown-chip-is-rejected-after-the-bcrypt-check
  (alex-links-chip! nil)
  (re-frame/dispatch-sync [::auth-events/rfid-input "0099999999" other-chip-digest])
  (re-frame/dispatch-sync [::auth-events/rfid-check-by-bcrypt "0099999999" other-chip-digest])
  (is (= "Chip nicht erkannt" (toast)))
  (is (empty? @persisted)))

(deftest a-new-chip-linked-without-a-digest-retires-the-old-digest
  (alex-links-chip! alex-chip-digest)
  (swap! rf-db/app-db assoc-in [:ui :current-user-id] (:user/id (alex)))
  (re-frame/dispatch-sync [::user-events/user-link-rfid {:chip "0055555555" :digest nil}])
  (is (nil? (:user/rfid-digest (alex))))

  (testing "the old chip no longer signs in through its digest"
    (swap! rf-db/app-db #(-> %
                             (assoc-in [:ui :current-user-id] nil)
                             (assoc :active-panel :home-panel)))
    (re-frame/dispatch-sync [::auth-events/rfid-input "0012345678" alex-chip-digest])
    (re-frame/dispatch-sync [::auth-events/rfid-check-by-bcrypt "0012345678" alex-chip-digest])
    (is (nil? (signed-in-user-id)))))

(deftest an-inactive-users-chip-is-not-recognised
  (alex-links-chip! alex-chip-digest)
  (swap! rf-db/app-db assoc-in [:snapshot :users (:user/id (alex)) :user/status] :inactive)
  (re-frame/dispatch-sync [::auth-events/rfid-input "0012345678" alex-chip-digest])
  (is (= "Chip nicht erkannt" (toast)))
  (is (nil? (signed-in-user-id))))

(deftest a-scan-of-ones-own-chip-on-the-overview-is-recognised-by-digest
  (alex-links-chip! alex-chip-digest)
  (swap! rf-db/app-db #(-> %
                           (assoc-in [:ui :current-user-id] (:user/id (alex)))
                           (assoc :active-panel :overview-panel)))
  (re-frame/dispatch-sync [::auth-events/rfid-input "0012345678" alex-chip-digest])
  (is (nil? (get-in @rf-db/app-db [:ui :pending-rfid]))))
