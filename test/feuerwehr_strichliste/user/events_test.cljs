(ns feuerwehr-strichliste.user.events-test
  "Who may change a user's name. Everyone may update themselves — that is how a PIN gets changed —
  but the name is how everyone else identifies them in the user list, the history and the audit
  log, so renaming is restricted to :manage-users, one's own name included."
  (:require [cljs.test :refer-macros [deftest testing is use-fixtures]]
            [re-frame.core :as re-frame]
            [re-frame.db :as rf-db]
            [feuerwehr-strichliste.events :as events]
            [feuerwehr-strichliste.user.events :as user-events]))

(def ^:private pin-hash "$2b$10$fSviXQEHvZ/dHtwvKUREbOFZcc9Recla6YM4vFMmgbLb9hyNLpij.")

(def ^:private persisted (atom nil))

(use-fixtures :each
  {:before (fn []
             (reset! persisted nil)
             (re-frame/reg-fx :persist! (fn [payload] (reset! persisted payload)))
             (re-frame/dispatch-sync [::events/initialize-empty-db]))})

(defn- users []
  (vals (get-in @rf-db/app-db [:snapshot :users])))

(defn- user-named [name]
  (first (filter #(= name (:user/name %)) (users))))

(defn- stored [user]
  (get-in @rf-db/app-db [:snapshot :users (:user/id user)]))

(defn- create! [name role]
  (re-frame/dispatch-sync [:command/create-user {:name name :role role :pin-hash pin-hash}])
  (user-named name))

(defn- sign-in-as! [user]
  (swap! rf-db/app-db assoc-in [:ui :current-user-id] (:user/id user))
  ;; the setup persists too — only the update under test should be visible afterwards
  (reset! persisted nil)
  user)

(defn- update! [m]
  (re-frame/dispatch-sync [::user-events/user-update m]))

(defn- written []
  (first (:events @persisted)))

(deftest a-member-cannot-rename-themselves
  (testing "a name that arrives without :manage-users fails the whole command rather than being
            quietly swapped for the stored one — a caller that asked for a rename and got a
            silent no-op would be a bug that hides itself"
    (let [member (sign-in-as! (create! "Alex" :member))]
      (update! {:id (:user/id member) :name "Alexandra"})
      (is (= :errors/not-allowed (get-in @rf-db/app-db [:ui :error :type])))
      (is (nil? @persisted) "nothing was written")
      (is (= "Alex" (:user/name (stored member)))))))

(deftest a-member-cannot-rename-anyone-else
  (let [other  (create! "Berta" :member)
        member (sign-in-as! (create! "Alex" :member))]
    (update! {:id (:user/id other) :name "Bertha"})
    (is (= :errors/not-allowed (get-in @rf-db/app-db [:ui :error :type])))
    (is (= "Berta" (:user/name (stored other))))
    (is (= "Alex" (:user/name (stored member))))))

(deftest a-member-can-still-change-their-own-pin
  (testing "the self form sends no name at all, and a nil name leaves the stored one alone"
    (let [member (sign-in-as! (create! "Alex" :member))]
      (update! {:id (:user/id member) :pin "9999"})
      (let [event (written)]
        (is (= :user/updated (:event/type event)))
        (is (= "Alex" (:user/name event)))
        (is (= :member (:user/role event)) "an unsent role keeps its stored value")
        (is (= :active (:user/status event)) "an unsent status keeps its stored value")
        (is (not (contains? event :user/name-before)) "a PIN change is not a rename")
        (is (not= pin-hash (:user/pin-hash (stored member))) "the PIN did change")))))

(deftest an-admin-renames-a-member
  (let [member (create! "Alex" :member)
        admin  (sign-in-as! (create! "Chef" :admin))]
    (update! {:id (:user/id member) :name "Alexandra"})
    (let [event (written)]
      (is (= "Alexandra" (:user/name (stored member))))
      (is (= "Alex" (:user/name-before event)) "the rename is auditable as a rename")
      (is (= (:user/id admin) (:event/actor event))))))

(deftest an-admin-renames-themselves
  (testing "the capability is what decides, not who the subject is — the self form simply never
            offers the field, so this arrives from the users page"
    (let [admin (sign-in-as! (create! "Chef" :admin))]
      (update! {:id (:user/id admin) :name "Chefin"})
      (is (= "Chefin" (:user/name (stored admin))))
      (is (= "Chef" (:user/name-before (written)))))))

(deftest an-update-that-keeps-the-name-records-no-name-before
  (testing "its presence is what marks an update as a rename, so a status change must not carry it"
    (let [member (create! "Alex" :member)]
      (sign-in-as! (create! "Chef" :admin))
      (update! {:id (:user/id member) :name "Alex" :status :inactive})
      (let [event (written)]
        (is (= :inactive (:user/status (stored member))))
        (is (not (contains? event :user/name-before)))))))

(deftest kitchen-may-not-rename
  (testing ":kitchen holds :restock and :manage-items, but not :manage-users"
    (let [member (create! "Alex" :member)]
      (sign-in-as! (create! "Koch" :kitchen))
      (update! {:id (:user/id member) :name "Alexandra"})
      (is (= :errors/not-allowed (get-in @rf-db/app-db [:ui :error :type])))
      (is (= "Alex" (:user/name (stored member)))))))
