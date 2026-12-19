(ns feuerwehr-strichliste.domain.storage
  (:require [konserve.core :as k]
            [konserve.indexeddb]
            [cljs.core.async :refer [go <!]]))

(def ^:private idb-config
  {:backend :indexeddb
   :id      #uuid "b2c3d4e5-f6a7-8901-bcde-f12345678901"
   :name    "feuerwehr-strichliste"})

(defonce store (atom nil))

(defn- read! [store path]
  (let [ch (k/get-in store path)]
    (go
      (let [value (<! ch)]
        ;; a failed read must not pass for "nothing stored": starting from an empty state would
        ;; hide every member and balance, and the next write would build on it
        (when (instance? js/Error value)
          (throw value))
        value))))

(defn init!
  "Initializes the store and calls on-ready with what is persisted, or nil on a fresh tablet.
   on-ready receives {:snapshot ... :tail [...]}: the snapshot as of the last checkpoint (nil
   before the first one) and the events written since (see domain.snapshot-tail)."
  [on-ready]
  (go
    (if (<! (k/store-exists? idb-config {:sync? false}))
      (do
        (reset! store (<! (k/connect-store idb-config {:sync? false})))
        (let [snapshot (<! (read! @store [:snapshot]))
              tail     (<! (read! @store [:snapshot-tail]))]
          (on-ready (when (or snapshot (seq tail))
                      {:snapshot snapshot :tail (vec tail)}))))
      (do
        (reset! store (<! (k/create-store idb-config {:sync? false})))
        (on-ready nil)))))

(defn clear-store! [on-done]
  (go
    (<! (k/release-store idb-config @store {:sync? false}))
    (<! (k/delete-store idb-config {:sync? false}))
    (on-done)))
