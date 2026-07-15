(ns feuerwehr-strichliste.pages.activity-test
  (:require [cljs.test :refer-macros [deftest testing is]]
            [malli.core :as m]
            [feuerwehr-strichliste.schema.domain :as domain]
            [feuerwehr-strichliste.pages.activity :as activity]))

;; DomainEvent is the source of truth for every event type the app can emit; its
;; dispatch keys are the multi-schema's children keys.
(def ^:private domain-event-types
  (set (map first (m/children (m/schema domain/DomainEvent)))))

(def ^:private labeled-types
  (set (map first activity/event-type-options)))

;; Guards the activity log against the recurring bug where a new event type ships
;; without a German label and renders as its raw keyword name (e.g. "voided").
(deftest event-type-labels-cover-every-domain-event
  (testing "every DomainEvent type has a label in event-type-options"
    (let [missing (remove labeled-types domain-event-types)]
      (is (empty? missing)
          (str "event types missing a label: " (pr-str missing)))))

  (testing "no label refers to an event type DomainEvent can't emit"
    (let [stale (remove domain-event-types labeled-types)]
      (is (empty? stale)
          (str "labels for unknown event types: " (pr-str stale))))))
