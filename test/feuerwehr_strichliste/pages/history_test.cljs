(ns feuerwehr-strichliste.pages.history-test
  (:require [cljs.test :refer-macros [deftest testing is]]
            [feuerwehr-strichliste.ledger :as ledger]
            [feuerwehr-strichliste.pages.history :as history]))

(def ^:private entries
  [{:item-id "i1" :quantity 2 :unit-price 1000}])

;; reviewer/actor names are resolved in the projection from a user-id → name map.
(def ^:private user-names {"admin" "Daniel"})

;; session-net/session-card take already-projected ledger entries; project the raw fixtures.
(defn- ->ledger [entry]
  (ledger/history-entry->ledger {} user-names entry))

(defn- checkout [status extra]
  (merge {:history/type      :checkout
          :history/id        "h1"
          :history/timestamp "2026-01-01T00:00:00Z"
          :history/actor     "u1"
          :history/status    status
          :checkout/entries  entries}
         extra))

(def ^:private active-order  (->ledger (checkout :active {})))
(def ^:private voided-order  (->ledger (checkout :voided {:void/reviewed-at "2026-01-02T00:00:00Z"
                                                          :void/reviewed-by "admin"})))

;;
;; net calculation — the core bug: a voided order was still subtracted
;;

(deftest session-net-counts-active-order
  (testing "an active order subtracts its total from the net"
    (is (= -2000 (history/session-net [active-order])))))

(deftest session-net-ignores-voided-order
  (testing "a voided order is refunded, so it must not affect the net"
    ;; before the fix this returned -2000
    (is (= 0 (history/session-net [voided-order])))))

(deftest session-net-voided-order-with-active-top-up
  (testing "only the active top-up counts when the order is voided"
    (let [top-up (->ledger {:history/type :top-up :history/id "t1"
                            :history/timestamp "2026-01-01T00:00:00Z" :history/actor "u1"
                            :history/status :active :top-up/amount 500})]
      (is (= 500 (history/session-net [voided-order top-up]))))))

;;
;; visual indication — voided orders must not look identical to active ones
;;

(defn- all-strings [form]
  (->> (tree-seq coll? seq form)
       (filter string?)))

(deftest active-order-has-no-void-marker
  (testing "an active order renders no 'storniert' marker and no strikethrough"
    (let [strings (all-strings (history/session-card "u1" [active-order]))]
      (is (not-any? #(re-find #"storniert" %) strings))
      (is (not-any? #{"line-through"} strings)))))

(deftest voided-order-is-visually-marked
  (testing "a voided order renders a 'storniert von X' marker and strikethrough"
    (let [strings (all-strings (history/session-card "u1" [voided-order]))]
      (is (some #(re-find #"storniert von Daniel" %) strings))
      (is (some #{"line-through"} strings)))))
