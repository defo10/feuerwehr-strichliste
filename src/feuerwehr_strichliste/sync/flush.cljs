(ns feuerwehr-strichliste.sync.flush
  "The pure half of sync: what to push, how to shape it, what a failure means, and when a
  backlog has gone stale. No IO — `run-flush!` takes its effects as arguments, so the whole
  state machine is exercisable against fakes."
  (:require
   [cljs.core.async :refer [go <!]]
   [feuerwehr-strichliste.sync.codec :as codec]))

(def chunk-size 500)

(def stale-after-ms (* 48 60 60 1000))

(defn pending-after
  "The events still needing replication: everything in the log after the watermark.

  A watermark that is not in the log at all (cleared storage, a store rebuilt from an export)
  means we cannot know what has been replicated, so we push everything. The primary key on the
  Supabase side makes that safe — duplicates are ignored — and re-pushing is a great deal
  better than a silent gap."
  [log watermark]
  (if (nil? watermark)
    (vec log)
    (let [tail (drop-while #(not= watermark (:event/id %)) log)]
      (if (seq tail)
        (vec (rest tail))
        (vec log)))))

(defn event->row
  "device-id/device-name are transport metadata — which tablet sent this — and so are columns, not
  payload. The payload is the domain event and nothing else.

  No tenant_id: append_events stamps it from the JWT, so the client never gets to assert who it is."
  [{:keys [device-id device-name]} event]
  {"device_id"   device-id
   "device_name" device-name
   "payload"     (codec/event->json event)})

(defn error-class
  "Retryable: the network, the server, or an expired session — all of which fix themselves.
  Permanent: the server understood us and said no (a violated constraint, a payload we mangled).
  That never fixes itself.

  We halt on permanent rather than skipping past it, because a gap in an archive is worse than a
  stalled archive: a stalled one is visible."
  [{:keys [status]}]
  (cond
    (nil? status)   :retryable                    ;; no response at all — offline
    (zero? status)  :retryable
    (>= status 500) :retryable
    (= status 401)  :retryable                    ;; JWT expired; supabase-js refreshes, retry lands
    (>= status 400) :permanent
    :else           :retryable))

(def ^:private backoff-schedule [60000 300000 900000 3600000])

(defn backoff-for [attempt]
  (nth backoff-schedule (min attempt (dec (count backoff-schedule)))))

(defn stale?
  "Is the backup in a state an admin needs to know about?

  Note what this does *not* fire on: an idle tablet. A Feuerwehr tablet can sit untouched all
  summer, and a rule based on 'time since last sync' would nag the whole time and train admins to
  ignore the banner. A tablet with nothing to say is healthy. What is unhealthy is an evening's
  takings sitting unreplicated for two days."
  [{:keys [connected? state backlog oldest-unsynced]} now-ms]
  (boolean
   (and connected?
        (or (= state :blocked)
            (and (pos? backlog)
                 oldest-unsynced
                 (>= (- now-ms (.getTime (js/Date. oldest-unsynced))) stale-after-ms))))))

(defn days-since [timestamp now-ms]
  (js/Math.floor (/ (- now-ms (.getTime (js/Date. timestamp)))
                    (* 24 60 60 1000))))

(defn run-flush!
  "Pushes pending events in order, in chunks, persisting the watermark after each chunk that
  lands. A failure or a crash mid-backfill therefore resumes where it stopped rather than
  starting over.

  `push!` and `save-watermark!` return channels. Yields {:ok true} or {:error e}."
  [{:keys [pending push! save-watermark!]}]
  (go
    (loop [chunks (partition-all chunk-size pending)]
      (if-let [chunk (first chunks)]
        (let [{:keys [error]} (<! (push! chunk))]
          (if error
            {:error error}
            (do
              (<! (save-watermark! (:event/id (last chunk))))
              (recur (next chunks)))))
        {:ok true}))))
