(ns feuerwehr-strichliste.user.subs-test
  (:require [cljs.test :refer-macros [deftest testing is]]
            [feuerwehr-strichliste.user.subs :as user-subs]
            [feuerwehr-strichliste.item.views :refer [format-price-grouped]]))

(defn- user [id balance extra]
  (merge {:user/id      id
          :user/name    (str "Nutzer " id)
          :user/role    :member
          :user/status  :active
          :user/balance balance}
         extra))

(defn- users-map [& users]
  (into {} (map (juxt :user/id identity) users)))

(deftest credits-and-debts-are-summed-apart
  (testing "netting them would report 300,00 € and hide the 200,00 € owed"
    (let [totals (user-subs/totals (users-map (user "a" 50000 {})
                                              (user "b" -20000 {})
                                              (user "c" 0 {})))]
      (is (= 3 (:count totals)))
      (is (= 50000 (:credits totals)))
      (is (= -20000 (:debts totals)))
      (is (zero? (:credits (user-subs/totals (users-map (user "b" -20000 {})))))
          "a balance only ever lands on one side"))))

(deftest debts-keep-their-sign
  (testing "the figure is displayed as −320,00 €, matching how a negative balance reads in its row"
    (is (= -4000 (:debts (user-subs/totals (users-map (user "a" 1000 {})
                                                      (user "b" -4000 {}))))))))

(deftest every-role-and-status-counts
  (testing "the table's filters narrow what is listed, not what is owed"
    (let [totals (user-subs/totals (users-map (user "a" 1000 {})
                                              (user "b" -800 {:user/status :inactive})
                                              (user "c" -200 {:user/role :guest})
                                              (user "d" 500 {:user/role :admin})))]
      (is (= 4 (:count totals)))
      (is (= 1500 (:credits totals)))
      (is (= -1000 (:debts totals))))))

(deftest an-empty-list-totals-zero
  (is (= {:count 0 :credits 0 :debts 0} (user-subs/totals {}))))

(deftest sums-group-thousands
  (testing "four-digit figures only appear once balances are added together"
    (is (= "1.234,56 €" (format-price-grouped 123456)))
    (is (= "−1.234,56 €" (format-price-grouped -123456)))
    (is (= "999,05 €" (format-price-grouped 99905)))
    (is (= "1.234.567,00 €" (format-price-grouped 123456700)))
    (is (= "0,00 €" (format-price-grouped 0)))))
