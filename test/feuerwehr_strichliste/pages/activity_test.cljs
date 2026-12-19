(ns feuerwehr-strichliste.pages.activity-test
  (:require [cljs.test :refer-macros [deftest testing is]]
            [malli.core :as m]
            [feuerwehr-strichliste.schema.domain :as domain]
            [feuerwehr-strichliste.subs :as subs]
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

(deftest the-log-shows-one-page-until-more-is-asked-for
  (let [filters-a [#{} nil "2026-01-01" "2026-12-19" {:col :time :dir :desc}]
        filters-b [#{:cart/checked-out} nil "2026-01-01" "2026-12-19" {:col :time :dir :desc}]]
    (testing "a fresh page shows one page of rows"
      (is (= activity/page-size (activity/visible-count nil filters-a))))
    (testing "Mehr anzeigen extends the page for the same filters"
      (is (= 400 (activity/visible-count {:view-key filters-a :count 400} filters-a))))
    (testing "changing a filter or the sort goes back to one page"
      (is (= activity/page-size (activity/visible-count {:view-key filters-a :count 400} filters-b))))))

(deftest a-confirmation-finds-its-request-by-id
  (let [request {:event/type :balance/top-up-requested :event/id "r1" :top-up/amount 2000}
        other   {:event/type :auth/signed-out :event/id "x1"}]
    (is (= {"r1" request} (subs/top-up-requests-by-id [request other])))
    (is (= {} (subs/top-up-requests-by-id nil)))))
