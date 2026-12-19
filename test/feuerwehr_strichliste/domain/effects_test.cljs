(ns feuerwehr-strichliste.domain.effects-test
  (:require [cljs.test :refer-macros [deftest testing is async use-fixtures]]
            [cljs.core.async :refer [go <! timeout]]
            [konserve.core :as k]
            [konserve.memory :as memory]
            [konserve.protocols :as kp]
            [re-frame.core :as re-frame]
            [re-frame.db :as rf-db]
            [feuerwehr-strichliste.events :as events]
            [feuerwehr-strichliste.domain.reducer :as reducer]
            [feuerwehr-strichliste.domain.storage :as storage]
            [feuerwehr-strichliste.domain.event-log :as event-log]
            [feuerwehr-strichliste.domain.snapshot-tail :as snapshot-tail]
            [feuerwehr-strichliste.domain.effects :as effects]))

(defn- persist! [events]
  (effects/persist! {:events events :snapshot {:users {} :items {}}}))

(defrecord FullStore []
  ;; every write fails the way a full or broken IndexedDB reports it to konserve: as an error
  ;; delivered on the write's channel
  kp/PEDNKeyValueStore
  (-exists? [_ _ _] (go false))
  (-get-meta [_ _ _] (go nil))
  (-get-in [_ _ not-found _] (go not-found))
  (-update-in [_ _ _ _ _] (go (js/Error. "QuotaExceededError")))
  (-assoc-in [_ _ _ _ _] (go (js/Error. "QuotaExceededError")))
  (-dissoc [_ _ _] (go (js/Error. "QuotaExceededError")))
  kp/PLockFreeStore
  (-lock-free? [_] true))

(defn- ev [id] {:event/id id :event/type :auth/signed-out})

(defn- stored-log [store]
  (k/reduce-log store :event-log conj []))

(use-fixtures :each
  {:before (fn []
             (event-log/forget!)
             (reset! @#'effects/halted? false)
             (reset! @#'effects/unwritten-snapshot nil)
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
          (reset! storage/store (->FullStore))
          (persist! [(ev "2")])
          (<! (timeout 50))
          (is (= "QuotaExceededError" (get-in @rf-db/app-db [:ui :persist-failure]))))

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

(defn- created [id name]
  {:event/type :user/created :event/id id :event/timestamp "2026-12-19T18:00:00.000Z"
   :event/actor "system" :user/name name :user/role :member})

(defn- names [snapshot]
  (set (map :user/name (vals (:users snapshot)))))

(deftest a-tap-writes-the-event-and-the-tail-but-not-the-snapshot
  (async done
    (go
      (let [store (<! (memory/new-mem-store))]
        (reset! storage/store store)
        (effects/persist! {:events [(created "e1" "Anna")] :snapshot {:users {"e1" {}} :items {}}})
        (<! (timeout 50))
        (is (= [(created "e1" "Anna")] (<! (stored-log store))))
        (is (= [(created "e1" "Anna")] (<! (k/get-in store [:snapshot-tail]))))
        (is (nil? (<! (k/get-in store [:snapshot]))))
        (done)))))

(deftest a-checkpoint-writes-the-snapshot-and-trims-the-tail
  (async done
    (go
      (let [store (<! (memory/new-mem-store))
            anna  (created "e1" "Anna")
            ben   (created "e2" "Ben")
            clara (created "e3" "Clara")
            after (fn [& events] (reduce reducer/reduce-event reducer/empty-snapshot events))]
        (reset! storage/store store)
        (effects/persist! {:events [anna] :snapshot (after anna)})
        (effects/persist! {:events [ben] :snapshot (after anna ben)})
        (effects/checkpoint!)
        (<! (timeout 50))
        (is (= "e2" (get (<! (k/get-in store [:snapshot])) snapshot-tail/through-key)))
        (is (= [] (<! (k/get-in store [:snapshot-tail]))))

        (testing "a tap after the checkpoint lands in the tail, and a restart restores all three"
          (effects/persist! {:events [clara] :snapshot (after anna ben clara)})
          (<! (timeout 50))
          (is (= #{"Anna" "Ben" "Clara"}
                 (names (snapshot-tail/restore (<! (k/get-in store [:snapshot]))
                                               (<! (k/get-in store [:snapshot-tail])))))))

        (testing "a checkpoint with nothing new writes nothing"
          (effects/checkpoint!)
          (effects/checkpoint!)
          (<! (timeout 50))
          (is (= "e3" (get (<! (k/get-in store [:snapshot])) snapshot-tail/through-key))))
        (done)))))

;; The in-memory store never serializes, so it cannot catch a value the real backend rejects —
;; a subvec in the trimmed tail locked the app on the first checkpoint in production.
(deftest a-checkpoint-round-trips-through-indexeddb
  (async done
    (go
      (let [cfg   {:backend :indexeddb
                   :id      (random-uuid)
                   ;; karma's browser profile is thrown away after the run, so nothing to clean up
                   :name    (str "effects-test-" (random-uuid))}
            store (<! (k/create-store cfg {:sync? false}))
            anna  (created "e1" "Anna")
            ben   (created "e2" "Ben")
            after (fn [& events] (reduce reducer/reduce-event reducer/empty-snapshot events))]
        (reset! storage/store store)
        (effects/persist! {:events [anna] :snapshot (after anna)})
        (effects/checkpoint!)
        (effects/persist! {:events [ben] :snapshot (after anna ben)})
        (<! (timeout 300))
        (is (nil? (get-in @rf-db/app-db [:ui :persist-failure])))
        (is (= #{"Anna" "Ben"}
               (names (snapshot-tail/restore (<! (k/get-in store [:snapshot]))
                                             (<! (k/get-in store [:snapshot-tail]))))))
        (done)))))
