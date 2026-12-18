(ns feuerwehr-strichliste.auth.chip-digest-test
  (:require [cljs.test :refer-macros [deftest is async use-fixtures]]
            [cljs.core.async :refer [go <!]]
            [cljs.core.async.interop :refer-macros [<p!]]
            [konserve.core :as k]
            [konserve.memory :as memory]
            [malli.core :as m]
            [feuerwehr-strichliste.schema.domain :as schema]
            [feuerwehr-strichliste.auth.chip-digest :as chip-digest]))

(use-fixtures :each {:before chip-digest/forget!})

(deftest without-a-key-there-is-no-digest
  (async done
         (go
           (is (nil? (<p! (chip-digest/digest "0012345678"))))
           (done))))

(deftest the-key-is-created-once-and-digests-are-stable
  (async done
         (go
           (let [store (<! (memory/new-mem-store))]
             (<! (chip-digest/init! store))
             (let [key-in-store (<! (k/get-in store [:auth :chip-key]))
                   first-digest (<p! (chip-digest/digest "0012345678"))]
               (is (m/validate schema/RfidDigest first-digest))
               (is (= (:key-id key-in-store) (subs first-digest 0 8)))
               (is (not= first-digest (<p! (chip-digest/digest "0012345679"))))

          ;; the next launch loads the same key, so yesterday's digests still match
               (chip-digest/forget!)
               (<! (chip-digest/init! store))
               (is (= key-in-store (<! (k/get-in store [:auth :chip-key]))))
               (is (= first-digest (<p! (chip-digest/digest "0012345678")))))
             (done)))))

(deftest another-tablet-digests-the-same-chip-differently
  (async done
         (go
           (<! (chip-digest/init! (<! (memory/new-mem-store))))
           (let [here (<p! (chip-digest/digest "0012345678"))]
             (chip-digest/forget!)
             (<! (chip-digest/init! (<! (memory/new-mem-store))))
             (is (not= here (<p! (chip-digest/digest "0012345678")))))
           (done))))
