(ns feuerwehr-strichliste.domain.effects
  (:require [re-frame.core :as re-frame]
            [konserve.core :as k]
            [cljs.core.async :refer [go <!]]
            [feuerwehr-strichliste.domain.storage :as storage]
            [feuerwehr-strichliste.domain.event-log :as event-log]))

(defn- written!
  "konserve reports a failed write by returning the error, not by throwing it."
  [result]
  (when (instance? js/Error result)
    (throw result))
  result)

;; Writes run one after another, in the order their commands ran, and the first failure halts all
;; writing until the app is reloaded. A later event may depend on the lost one — a void of it, a
;; checkout against its balance — and must not reach the log without it. Reloading starts again
;; from what konserve actually holds.
(defonce ^:private previous-write (atom (go nil)))
(defonce ^:private halted? (atom false))

(defn persist!
  "The :persist! effect: appends `events` to the log, then writes `snapshot`."
  [{:keys [events snapshot]}]
  (let [previous @previous-write]
    (reset! previous-write
            (go
              (<! previous)
              (when-not @halted?
                (try
                  (doseq [event events]
                    (written! (<! (k/append @storage/store :event-log event)))
                    ;; only after konserve has it: the mirror holds nothing konserve lacks
                    (event-log/append! [event]))
                  (written! (<! (k/assoc-in @storage/store [:snapshot] snapshot)))
                  ;; the log grew, so the replica is behind. Scheduled, not performed: sync is
                  ;; downstream of persistence and must never be able to fail a domain command.
                  (re-frame/dispatch [:sync/schedule-flush])
                  (catch :default e
                    (reset! halted? true)
                    (re-frame/dispatch [:persist/failed (.-message e)])
                    (js/console.error e))))))))

(re-frame/reg-fx :persist! persist!)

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
