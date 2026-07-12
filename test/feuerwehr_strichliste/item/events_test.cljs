(ns feuerwehr-strichliste.item.events-test
  (:require [cljs.test :refer-macros [deftest testing is use-fixtures]]
            [re-frame.core :as re-frame]
            [re-frame.db :as rf-db]
            [feuerwehr-strichliste.events :as events]
            [feuerwehr-strichliste.user.events]
            [feuerwehr-strichliste.item.events :as item-events]))

(use-fixtures :each
  {:before (fn []
             (re-frame/reg-fx :persist! (fn [_] nil))
             (re-frame/reg-fx :persist-image! (fn [_] nil))
             (re-frame/dispatch-sync [::events/initialize-empty-db]))})

(defn- create-user! [role]
  (swap! rf-db/app-db assoc-in [:ui :current-user-id] "system")
  (re-frame/dispatch-sync [:command/create-user {:name "Test" :role role :pin-hash "hash"}])
  (let [user-id (-> @rf-db/app-db (get-in [:snapshot :users]) keys first)]
    (swap! rf-db/app-db assoc-in [:ui :current-user-id] user-id)
    user-id))

(def ^:private test-item
  {:item/type :drink :item/name "Test Cola" :item/price 150 :item/stock 10})

(deftest admin-can-create-item
  (testing "admin can add a new item"
    (create-user! :admin)
    (re-frame/dispatch-sync [::item-events/item-create test-item])
    (is (some #(= "Test Cola" (:item/name %))
              (vals (get-in @rf-db/app-db [:snapshot :items]))))))

(deftest member-cannot-create-item
  (testing "member is rejected and no item is added"
    (create-user! :member)
    (re-frame/dispatch-sync [::item-events/item-create test-item])
    (is (empty? (get-in @rf-db/app-db [:snapshot :items])))))

(deftest checkout-deducts-balance-and-stock
  (testing "selecting an item and confirming receipt deducts balance and stock"
    (let [user-id (create-user! :admin)]
      (re-frame/dispatch-sync [::item-events/item-create
                               {:item/type :drink :item/name "Cola" :item/price 150 :item/stock 10}])
      (let [item-id (-> @rf-db/app-db (get-in [:snapshot :items]) keys first)]
        (re-frame/dispatch-sync [::item-events/increment item-id])
        (re-frame/dispatch-sync [::item-events/show-receipt])
        (re-frame/dispatch-sync [::item-events/confirm-checkout])
        (let [db @rf-db/app-db]
          (is (= -150 (get-in db [:snapshot :users user-id :user/balance])))
          (is (= 9 (get-in db [:snapshot :items item-id :item/stock]))))))))

(deftest food-item-created-without-stock
  (testing "food items carry no stock key"
    (create-user! :admin)
    (re-frame/dispatch-sync [::item-events/item-create
                             {:item/type :food :item/name "Brötchen" :item/price 80}])
    (let [item (->> (get-in @rf-db/app-db [:snapshot :items]) vals first)]
      (is (= :food (:item/type item)))
      (is (not (contains? item :item/stock))))))

(deftest food-checkout-deducts-balance-only
  (testing "checking out food deducts balance and never touches stock"
    (let [user-id (create-user! :admin)]
      (re-frame/dispatch-sync [::item-events/item-create
                               {:item/type :food :item/name "Brötchen" :item/price 80}])
      (let [item-id (-> @rf-db/app-db (get-in [:snapshot :items]) keys first)]
        (re-frame/dispatch-sync [::item-events/increment item-id])
        (re-frame/dispatch-sync [::item-events/show-receipt])
        (re-frame/dispatch-sync [::item-events/confirm-checkout])
        (let [db @rf-db/app-db]
          (is (= -80 (get-in db [:snapshot :users user-id :user/balance])))
          (is (not (contains? (get-in db [:snapshot :items item-id]) :item/stock))))))))

(deftest voiding-a-checkout-records-the-reviewer
  (testing "voiding restores balance and records who voided it on the history entry"
    (let [user-id (create-user! :admin)]
      (re-frame/dispatch-sync [::item-events/item-create
                               {:item/type :drink :item/name "Cola" :item/price 150 :item/stock 10}])
      (let [item-id (-> @rf-db/app-db (get-in [:snapshot :items]) keys first)]
        (re-frame/dispatch-sync [::item-events/increment item-id])
        (re-frame/dispatch-sync [::item-events/confirm-checkout])
        (let [checkout-id (->> (get-in @rf-db/app-db [:snapshot :users user-id :user/history])
                               (some #(when (= :checkout (:history/type %)) (:history/id %))))]
          (re-frame/dispatch-sync [::item-events/void-checkout checkout-id])
          (let [entry (->> (get-in @rf-db/app-db [:snapshot :users user-id :user/history])
                           (some #(when (= :checkout (:history/type %)) %)))]
            (is (= :voided (:history/status entry)))
            (is (= "Test" (:void/reviewed-by-name entry)))
            (is (= 0 (get-in @rf-db/app-db [:snapshot :users user-id :user/balance])))))))))

(deftest converting-drink-to-food-drops-stock
  (testing "editing a drink to type food removes its stock key"
    (create-user! :admin)
    (re-frame/dispatch-sync [::item-events/item-create
                             {:item/type :drink :item/name "Cola" :item/price 150 :item/stock 10}])
    (let [item-id (-> @rf-db/app-db (get-in [:snapshot :items]) keys first)]
      (re-frame/dispatch-sync [::item-events/item-update
                               {:item/id item-id :item/type :food
                                :item/name "Cola" :item/price 150}])
      (let [item (get-in @rf-db/app-db [:snapshot :items item-id])]
        (is (= :food (:item/type item)))
        (is (not (contains? item :item/stock)))))))

(deftest converting-food-to-drink-adds-stock
  (testing "editing food to type drink adds stock from the Vorrat field"
    (create-user! :admin)
    (re-frame/dispatch-sync [::item-events/item-create
                             {:item/type :food :item/name "Brötchen" :item/price 80}])
    (let [item-id (-> @rf-db/app-db (get-in [:snapshot :items]) keys first)]
      (re-frame/dispatch-sync [::item-events/item-update
                               {:item/id item-id :item/type :drink
                                :item/name "Brötchen" :item/price 80 :item/stock 25}])
      (let [item (get-in @rf-db/app-db [:snapshot :items item-id])]
        (is (= :drink (:item/type item)))
        (is (= 25 (:item/stock item)))))))

(deftest drink-stock-goes-negative
  (testing "consumption is no longer capped by stock; drink stock may go negative"
    (create-user! :admin)
    (re-frame/dispatch-sync [::item-events/item-create
                             {:item/type :drink :item/name "Cola" :item/price 150 :item/stock 1}])
    (let [item-id (-> @rf-db/app-db (get-in [:snapshot :items]) keys first)]
      (dotimes [_ 3] (re-frame/dispatch-sync [::item-events/increment item-id]))
      (re-frame/dispatch-sync [::item-events/show-receipt])
      (re-frame/dispatch-sync [::item-events/confirm-checkout])
      (is (= -2 (get-in @rf-db/app-db [:snapshot :items item-id :item/stock]))))))
