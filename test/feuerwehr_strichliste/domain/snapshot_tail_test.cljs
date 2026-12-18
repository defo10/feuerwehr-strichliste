(ns feuerwehr-strichliste.domain.snapshot-tail-test
  (:require [cljs.test :refer-macros [deftest testing is]]
            [feuerwehr-strichliste.domain.reducer :as reducer]
            [feuerwehr-strichliste.domain.snapshot-tail :as snapshot-tail]))

(defn- created [id name]
  {:event/type      :user/created
   :event/id        id
   :event/timestamp "2026-12-19T18:00:00.000Z"
   :event/actor     "system"
   :user/name       name
   :user/role       :member})

(def ^:private anna  (created "e1" "Anna"))
(def ^:private ben   (created "e2" "Ben"))
(def ^:private clara (created "e3" "Clara"))

(defn- names [snapshot]
  (set (map :user/name (vals (:users snapshot)))))

(def ^:private snapshot-with-anna (reducer/reduce-event reducer/empty-snapshot anna))

(deftest events-after-the-checkpoint
  (is (= [ben clara] (snapshot-tail/events-after [anna ben clara] "e1")))
  (is (= [] (snapshot-tail/events-after [anna ben clara] "e3")))
  (testing "an id not in the tail means the tail was trimmed past it: everything in it is newer"
    (is (= [ben clara] (snapshot-tail/events-after [ben clara] "e1"))))
  (is (= [anna] (snapshot-tail/events-after [anna] nil)))
  (is (= [] (snapshot-tail/events-after nil "e1"))))

(deftest restoring-what-konserve-holds
  (testing "the tail since the checkpoint is replayed on top of the stored snapshot"
    (is (= #{"Anna" "Ben" "Clara"}
           (names (snapshot-tail/restore (snapshot-tail/stored-form snapshot-with-anna "e1")
                                         [ben clara])))))

  (testing "a crash after the snapshot write but before the trim counts nothing twice"
    (let [restored (snapshot-tail/restore (snapshot-tail/stored-form snapshot-with-anna "e1")
                                          [anna ben])]
      (is (= #{"Anna" "Ben"} (names restored)))
      (is (= 2 (count (:users restored))))))

  (testing "the through-id is storage bookkeeping and does not reach the app"
    (is (not (contains? (snapshot-tail/restore (snapshot-tail/stored-form snapshot-with-anna "e1") [])
                        snapshot-tail/through-key))))

  (testing "a snapshot from before checkpoints existed is current as it stands"
    (is (= snapshot-with-anna (snapshot-tail/restore snapshot-with-anna []))))

  (testing "the first launch after the release: the old snapshot plus everything in the tail"
    (is (= #{"Anna" "Ben"} (names (snapshot-tail/restore snapshot-with-anna [ben])))))

  (testing "a tablet that never reached a checkpoint replays the tail onto an empty snapshot"
    (is (= #{"Anna" "Ben"} (names (snapshot-tail/restore nil [anna ben]))))))
