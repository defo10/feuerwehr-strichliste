(ns feuerwehr-strichliste.domain.effects-test
  (:require [cljs.test :refer-macros [deftest testing is async use-fixtures]]
            [cljs.core.async :refer [go <! timeout]]
            [konserve.core :as k]
            [konserve.memory :as memory]
            [re-frame.core :as re-frame]
            [re-frame.db :as rf-db]
            [feuerwehr-strichliste.events :as events]
            [feuerwehr-strichliste.domain.storage :as storage]
            [feuerwehr-strichliste.domain.event-log :as event-log]
            [feuerwehr-strichliste.domain.effects :as effects]))

(defn- persist! [events]
  (effects/persist! {:events events :snapshot {:users {} :items {}}}))

(defn- ev [id] {:event/id id :event/type :auth/signed-out})

(defn- stored-log [store]
  (k/reduce-log store :event-log conj []))

(use-fixtures :each
  {:before (fn []
             (event-log/forget!)
             (reset! @#'effects/halted? false)
             (re-frame/dispatch-sync [::events/initialize-empty-db]))})

(deftest a-failed-write-blocks-the-app-and-halts-all-further-writes
  (async done
    (go
      (let [store (<! (memory/new-mem-store))]
        (reset! storage/store store)
        (persist! [(ev "1")])
        (<! (timeout 50))
        (is (nil? (get-in @rf-db/app-db [:ui :persist-failure])))

        (testing "a write that fails puts up the blocking warning"
          (reset! storage/store :not-a-store)
          (persist! [(ev "2")])
          (<! (timeout 50))
          (is (string? (get-in @rf-db/app-db [:ui :persist-failure]))))

        (testing "once storage works again, nothing more is written until a reload"
          (reset! storage/store store)
          (persist! [(ev "3")])
          (<! (timeout 50))
          (is (= [(ev "1")] (<! (stored-log store))))
          (is (= [(ev "1")] (<! (event-log/events store)))))
        (done)))))

(deftest writes-land-in-the-order-their-commands-ran
  (async done
    (go
      (let [store (<! (memory/new-mem-store))
            batch (mapv #(ev (str "a" %)) (range 20))]
        (reset! storage/store store)
        ;; a long checkout and then a quick tap: unserialized, "b" lands in the middle of the batch
        (persist! batch)
        (persist! [(ev "b")])
        (<! (timeout 200))
        (is (= (conj batch (ev "b")) (<! (stored-log store))))
        (done)))))
