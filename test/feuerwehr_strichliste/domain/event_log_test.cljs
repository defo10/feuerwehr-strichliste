(ns feuerwehr-strichliste.domain.event-log-test
  (:require [cljs.test :refer-macros [deftest testing is async use-fixtures]]
            [cljs.core.async :refer [go <!]]
            [konserve.core :as k]
            [konserve.memory :as memory]
            [feuerwehr-strichliste.domain.event-log :as event-log]))

(use-fixtures :each {:before event-log/forget!})

(defn- ev [id] {:event/id id :event/type :auth/signed-out})

(deftest merge-pending-skips-events-the-read-already-returned
  (is (= [(ev "1") (ev "2") (ev "3")]
         (event-log/merge-pending [(ev "1") (ev "2")] [(ev "2") (ev "3")])))
  (is (= [(ev "1")]
         (event-log/merge-pending [(ev "1")] []))))

(deftest the-log-is-read-from-konserve-once
  (async done
         (go
           (let [store (<! (memory/new-mem-store))]
             (<! (k/append store :event-log (ev "1")))
             (<! (k/append store :event-log (ev "2")))
             (testing "the first request reads the whole log, oldest first"
               (is (= [(ev "1") (ev "2")] (<! (event-log/events store)))))

             (testing "later requests come from memory: an event written past the mirror stays unseen"
               (<! (k/append store :event-log (ev "3")))
               (is (= [(ev "1") (ev "2")] (<! (event-log/events store)))))

             (testing "events reported with append! show up"
               (event-log/append! [(ev "4")])
               (is (= [(ev "1") (ev "2") (ev "4")] (<! (event-log/events store)))))
             (done)))))

(deftest events-appended-before-the-read-finishes-are-kept-once
  (async done
         (go
           (let [store (<! (memory/new-mem-store))]
             (<! (k/append store :event-log (ev "1")))
             (let [reading (event-log/events store)]
          ;; written to konserve and reported while the read is underway
               (<! (k/append store :event-log (ev "2")))
               (event-log/append! [(ev "2")])
               (is (= [(ev "1") (ev "2")] (<! reading))))
             (done)))))

(deftest an-empty-store-yields-an-empty-log
  (async done
         (go
           (let [store (<! (memory/new-mem-store))]
             (is (= [] (<! (event-log/events store))))
             (event-log/append! [(ev "1")])
             (is (= [(ev "1")] (<! (event-log/events store))))
             (done)))))
