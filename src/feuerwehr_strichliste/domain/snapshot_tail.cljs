(ns feuerwehr-strichliste.domain.snapshot-tail
  "The stored snapshot is written only at checkpoints, not after every event; the events since the
  last checkpoint are kept in konserve's [:snapshot-tail] and replayed on top of it at launch.

  The stored snapshot carries the id of the last event it includes, written in the same konserve
  write as the snapshot itself, so a crash between writing a snapshot and trimming the tail
  cannot make an event count twice. Pure: the IO is in domain.effects and domain.storage."
  (:require [feuerwehr-strichliste.domain.reducer :as reducer]))

(def through-key
  "The key, inside the stored snapshot, of the id of the last event it includes. Absent from
  snapshots written before checkpoints existed — those were written after every event."
  :snapshot/through-event-id)

(defn events-after
  "The events of `tail` that come after `through-id`, as a plain vector. A tail is only ever
  trimmed up to a written snapshot, so if `through-id` is not in it at all, every event in it is
  newer.

  The result is written back to konserve, whose IndexedDB serializer (fressian) only knows the
  standard collection types: a `subvec` here failed every checkpoint with 'no handler for tag'."
  [tail through-id]
  (let [tail (vec tail)
        idx  (when through-id
               (first (keep-indexed #(when (= through-id (:event/id %2)) %1) tail)))]
    (if idx
      (into [] (drop (inc idx)) tail)
      tail)))

(defn stored-form
  "The snapshot as written at a checkpoint: `snapshot` marked with the last event it includes."
  [snapshot through-id]
  (assoc snapshot through-key through-id))

(defn restore
  "The current snapshot from what konserve holds: the stored snapshot (nil on a tablet that has
  not reached its first checkpoint) with the tail events it lacks replayed on top. Replays with
  reduce-event, never apply-event, which would mint new ids."
  [stored-snapshot tail]
  (reduce reducer/reduce-event
          (or (some-> stored-snapshot (dissoc through-key)) reducer/empty-snapshot)
          (events-after tail (get stored-snapshot through-key))))
