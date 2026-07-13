(ns feuerwehr-strichliste.settings.events-test
  (:require [cljs.test :refer-macros [deftest testing is use-fixtures]]
            [re-frame.core :as re-frame]
            [re-frame.db :as rf-db]
            [feuerwehr-strichliste.events :as events]
            [feuerwehr-strichliste.settings.events :as settings-events]))

(def ^:private pin-hash "$2b$10$fSviXQEHvZ/dHtwvKUREbOFZcc9Recla6YM4vFMmgbLb9hyNLpij.")

(def ^:private persisted (atom nil))

(use-fixtures :each
  {:before (fn []
             (reset! persisted nil)
             (re-frame/reg-fx :persist! (fn [payload] (reset! persisted payload)))
             (re-frame/reg-fx :navigate (fn [_] nil))
             (re-frame/dispatch-sync [::events/initialize-empty-db]))})

(defn- users []
  (vals (get-in @rf-db/app-db [:snapshot :users])))

(defn- user-named [name]
  (first (filter #(= name (:user/name %)) (users))))

(defn- sign-in-as! [role]
  (swap! rf-db/app-db assoc-in [:ui :current-user-id] "system")
  (re-frame/dispatch-sync [:command/create-user {:name "Chef" :role role :pin-hash pin-hash}])
  (let [actor (user-named "Chef")]
    (swap! rf-db/app-db assoc-in [:ui :current-user-id] (:user/id actor))
    ;; the bootstrap itself persists — only the import's own write is under test
    (reset! persisted nil)
    actor))

(defn- stage-csv! [text]
  (re-frame/dispatch-sync [::settings-events/file-loaded text "roster.csv"]))

(deftest import-creates-users-with-balances
  (testing "an import creates pinless members and seeds balances via confirmed top-ups"
    (sign-in-as! :admin)
    (stage-csv! "name,guthaben\nAlex,1250\nBerta,0\nCarl,-320\n")
    (is (empty? (get-in @rf-db/app-db [:ui :import :errors])))
    (re-frame/dispatch-sync [::settings-events/import-users])

    (let [alex  (user-named "Alex")
          berta (user-named "Berta")
          carl  (user-named "Carl")]
      (is (= 1250 (:user/balance alex)))
      (is (= 0 (:user/balance berta)))
      (is (= -320 (:user/balance carl)))

      (testing "imported users are plain members, active and pinless"
        (doseq [u [alex berta carl]]
          (is (= :member (:user/role u)))
          (is (= :active (:user/status u)))
          (is (not (contains? u :user/pin-hash)))))

      (testing "a zero balance writes no balance event, a non-zero one lands confirmed"
        (is (empty? (:user/history berta)))
        (is (= :confirmed (:history/status (first (:user/history alex)))))
        (is (= 1250 (:top-up/amount (first (:user/history alex)))))
        (is (= -320 (:top-up/amount (first (:user/history carl)))))))

    (testing "the preview is cleared and the result reported"
      (is (nil? (get-in @rf-db/app-db [:ui :import])))
      (is (= 3 (get-in @rf-db/app-db [:ui :import-result :count]))))))

(deftest import-persists-one-batch
  (testing "all events go out in a single :persist! — user before its own top-up pair"
    (sign-in-as! :admin)
    (stage-csv! "name,guthaben\nAlex,1250\nBerta,0\n")
    (re-frame/dispatch-sync [::settings-events/import-users])
    (let [types (map :event/type (:events @persisted))]
      ;; Alex: created + requested + confirmed. Berta: created only.
      (is (= [:user/created :balance/top-up-requested :balance/top-up-confirmed :user/created]
             types))
      (is (= (:snapshot @persisted) (:snapshot @rf-db/app-db))))))

(deftest import-requires-manage-users
  (testing "a member cannot import, even with a valid preview staged"
    (sign-in-as! :member)
    (stage-csv! "name,guthaben\nAlex,1250\n")
    (re-frame/dispatch-sync [::settings-events/import-users])
    (is (nil? (user-named "Alex")))
    (is (= :errors/not-allowed (get-in @rf-db/app-db [:ui :error :type])))))

(deftest import-refuses-a-file-with-errors
  (testing "a staged file with errors has no rows and writes nothing"
    (sign-in-as! :admin)
    (stage-csv! "name,guthaben\nAlex,1250\nBerta,abc\n")
    (re-frame/dispatch-sync [::settings-events/import-users])
    (is (nil? (user-named "Alex")))
    (is (nil? @persisted))))

(deftest re-import-of-the-same-file-collides
  (testing "every row of an already-imported file reports a collision"
    (sign-in-as! :admin)
    (stage-csv! "name,guthaben\nAlex,1250\n")
    (re-frame/dispatch-sync [::settings-events/import-users])
    (stage-csv! "name,guthaben\nAlex,1250\n")
    (is (empty? (get-in @rf-db/app-db [:ui :import :rows])))
    (is (= 1 (count (get-in @rf-db/app-db [:ui :import :errors]))))))

(deftest admin-panels-guarded-against-non-admins
  (testing "a member is bounced home instead of rendering an admin panel"
    (sign-in-as! :member)
    (re-frame/dispatch-sync [::events/set-active-panel :settings-panel])
    (is (not= :settings-panel (:active-panel @rf-db/app-db)))
    (re-frame/dispatch-sync [::events/set-active-panel :users-panel])
    (is (not= :users-panel (:active-panel @rf-db/app-db)))

    (testing "and an ordinary panel still activates"
      (re-frame/dispatch-sync [::events/set-active-panel :overview-panel])
      (is (= :overview-panel (:active-panel @rf-db/app-db))))))

(deftest admin-reaches-settings-panel
  (sign-in-as! :admin)
  (re-frame/dispatch-sync [::events/set-active-panel :settings-panel])
  (is (= :settings-panel (:active-panel @rf-db/app-db))))
