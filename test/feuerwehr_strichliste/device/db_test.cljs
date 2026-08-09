(ns feuerwehr-strichliste.device.db-test
  (:require [cljs.test :refer-macros [deftest testing is]]
            [feuerwehr-strichliste.device.db :as device-db]))

(deftest slider-values-arrive-as-strings
  (testing "an <input type=range> reports its value as text"
    (is (= 50 (device-db/clamp-inset "50")))
    (is (= 0 (device-db/clamp-inset "0")))))

(deftest values-outside-the-range-are-pulled-back-in
  (is (= device-db/max-inset (device-db/clamp-inset 400)))
  (is (= 0 (device-db/clamp-inset -20))))

(deftest anything-unusable-becomes-zero
  (testing "a missing or corrupted stored value must not push the alphabet bar off-screen, since
            the settings page that would fix it is reached past that bar"
    (is (= 0 (device-db/clamp-inset nil)))
    (is (= 0 (device-db/clamp-inset "")))
    (is (= 0 (device-db/clamp-inset "abc")))))
