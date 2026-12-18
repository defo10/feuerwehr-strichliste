(ns feuerwehr-strichliste.domain.effects
  (:require [re-frame.core :as re-frame]
            [konserve.core :as k]
            [cljs.core.async :refer [go <!]]
            [feuerwehr-strichliste.domain.storage :as storage]
            [feuerwehr-strichliste.domain.event-log :as event-log]
            [feuerwehr-strichliste.domain.snapshot-tail :as snapshot-tail]))

(defn- written!
  "Throws unless `result` confirms a konserve write. konserve reports a failure by returning the
  error rather than throwing it. Every successful write returns a non-nil value, so a nil — a
  channel closed without an answer — is treated as a failure too."
  [result]
  (cond
    (instance? js/Error result) (throw result)
    (nil? result)               (throw (js/Error. "write not confirmed by storage"))
    :else                       result))

;; Writes run one after another, in the order their commands ran, and the first failure halts all
;; writing until the app is reloaded. A later event may depend on the lost one — a void of it, a
;; checkout against its balance — and must not reach the log without it. Reloading starts again
;; from what konserve actually holds.
(defonce ^:private previous-write (atom (go nil)))
(defonce ^:private halted? (atom false))

;; The snapshot after the last persisted events, and the id of the last of them, until the next
;; checkpoint writes it. Writing the whole snapshot — every user's full history — on every tap
;; froze the UI for longer the older the log grew; the tail keeps each tap's write small.
(defonce ^:private unwritten-snapshot (atom nil))

(defn- enqueue-write!
  "Runs `write` after every write queued before it, unless writing has halted. `write` returns a
  channel that must yield :written — an exception thrown inside its go block cannot reach this
  one, so anything else, an error or the nil of a go block that died, counts as a failure. A
  failure halts writing and blocks the app with the persist-failure warning."
  [write]
  (let [previous @previous-write]
    (reset! previous-write
            (go
              (<! previous)
              (when-not @halted?
                (let [outcome (<! (write))]
                  (when-not (= :written outcome)
                    (reset! halted? true)
                    (re-frame/dispatch [:persist/failed (if (instance? js/Error outcome)
                                                          (.-message outcome)
                                                          "write did not complete")])
                    (js/console.error outcome))))))))

(defn persist!
  "The :persist! effect: appends `events` to the log and to the snapshot tail. `snapshot` — the
  state after them — is kept in memory and written at the next checkpoint."
  [{:keys [events snapshot]}]
  (enqueue-write!
   (fn []
     (go
       (try
         (doseq [event events]
           (written! (<! (k/append @storage/store :event-log event)))
           ;; only after konserve has it: the mirror holds nothing konserve lacks
           (event-log/append! [event]))
         (written! (<! (k/update-in @storage/store [:snapshot-tail] #(into (or % []) events))))
         (when (seq events)
           (reset! unwritten-snapshot {:snapshot   snapshot
                                       :through-id (:event/id (peek (vec events)))}))
         ;; the log grew, so the replica is behind. Scheduled, not performed: sync is downstream
         ;; of persistence and must never be able to fail a domain command.
         (re-frame/dispatch [:sync/schedule-flush])
         :written
         (catch :default e e))))))

(defn checkpoint!
  "The :checkpoint-snapshot! effect: writes the snapshot kept by persist!, then trims the tail to
  the events after it. Runs between users — on the way back to the home screen — so the pause of
  a large write does not land in the middle of anyone's tap."
  []
  (enqueue-write!
   (fn []
     (go
       (try
         (when-let [{:keys [snapshot through-id]} @unwritten-snapshot]
           (written! (<! (k/assoc-in @storage/store [:snapshot]
                                     (snapshot-tail/stored-form snapshot through-id))))
           (written! (<! (k/update-in @storage/store [:snapshot-tail]
                                      #(snapshot-tail/events-after % through-id))))
           ;; a persist! queued behind this one replaces it, so this cannot drop a newer snapshot
           (reset! unwritten-snapshot nil))
         :written
         (catch :default e e))))))

(re-frame/reg-fx :persist! persist!)
(re-frame/reg-fx :checkpoint-snapshot! (fn [_] (checkpoint!)))

(re-frame/reg-fx
 :load-activity-log!
 (fn [_]
   (go
     (try
       (let [log (<! (event-log/events @storage/store))]
         (when (instance? js/Error log)
           (throw log))
         (re-frame/dispatch [:activity-log/loaded log]))
       (catch :default e
         (re-frame/dispatch [:error :errors/load-failed (.-message e)]))))))

(re-frame/reg-fx
 :dispatch-after
 (fn [{:keys [ms dispatch]}]
   (js/setTimeout #(re-frame/dispatch dispatch) ms)))

(re-frame/reg-fx
 :persist-image!
 (fn [{:keys [item-id blob]}]
   (go
     (try
       (<! (k/assoc-in @storage/store [:item-images item-id] blob))
       (catch :default e
         (re-frame/dispatch [:error :errors/persist-failed (.-message e)]))))))
