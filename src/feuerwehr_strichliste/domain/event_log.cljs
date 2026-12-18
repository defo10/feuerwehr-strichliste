(ns feuerwehr-strichliste.domain.event-log
  "An in-memory mirror of konserve's :event-log.

  konserve keeps the log as a linked list with one IndexedDB read per event, so reading it whole
  takes seconds at a few thousand events, and it can only be read from the oldest event forward.
  The mirror reads it once, on the first request, and afterwards `append!` adds each event
  :persist! has written. konserve stays the system of record: the mirror lives only in memory and
  is read again on every launch."
  (:require [cljs.core.async :refer [go <! promise-chan put!]]
            [konserve.core :as k]))

;; :events  — the whole log, oldest first; nil until the first read has finished
;; :loading — a promise-chan for the read in progress, delivered when it ends
;; :pending — events appended before the read finished, folded in once it has
(defonce ^:private state (atom {:events nil :loading nil :pending []}))

(defn merge-pending
  "Appends `pending` to `loaded`, skipping events the read already returned. An event written
  while the read was underway is in `pending` and may or may not be in `loaded`, depending on
  whether it landed in konserve before or after the read looked up the end of the log."
  [loaded pending]
  (let [ids (into #{} (map :event/id) loaded)]
    (into loaded (remove #(contains? ids (:event/id %))) pending)))

(defn- start-read! [store]
  (let [done (promise-chan)]
    (swap! state assoc :loading done)
    (go
      (let [loaded (<! (k/reduce-log store :event-log conj []))]
        (if (instance? js/Error loaded)
          ;; nothing is cached, so the next request tries again
          (swap! state assoc :loading nil)
          (swap! state (fn [{:keys [pending]}]
                         {:events (merge-pending loaded pending) :loading nil :pending []})))
        (put! done (if (instance? js/Error loaded) loaded true))))
    done))

(defn events
  "A channel yielding the whole log as a vector, oldest first — or the js/Error the read from
  konserve failed with. Fast once the first read has finished."
  [store]
  (if-let [log (:events @state)]
    (go log)
    (let [done (or (:loading @state) (start-read! store))]
      (go
        (let [result (<! done)]
          (if (instance? js/Error result)
            result
            (:events @state)))))))

(defn append!
  "Records events that have just been written to konserve's :event-log."
  [new-events]
  (swap! state (fn [{:keys [events] :as s}]
                 (if events
                   (update s :events into new-events)
                   (update s :pending into new-events)))))

(defn forget!
  "Drops the mirror, so the next request reads konserve again. For tests."
  []
  (reset! state {:events nil :loading nil :pending []}))
