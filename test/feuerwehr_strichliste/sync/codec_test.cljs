(ns feuerwehr-strichliste.sync.codec-test
  (:require [cljs.test :refer-macros [deftest testing is]]
            [malli.generator :as mg]
            [feuerwehr-strichliste.schema.domain :as domain]
            [feuerwehr-strichliste.sync.codec :as codec]))

(defn- through-the-wire
  "The real path: encode, serialize as JSON, parse it back, decode. Anything that survives this
  survives Postgres."
  [event]
  (-> (codec/event->json event)
      clj->js
      (->> (.stringify js/JSON))
      (->> (.parse js/JSON))
      js->clj
      codec/json->event))

(deftest every-event-type-round-trips
  (testing "every generated domain event survives encode → JSON → decode unchanged"
    (doseq [event (mg/sample domain/DomainEvent {:size 300})]
      (is (= event (through-the-wire event))
          (str "did not round-trip: " (pr-str event))))))

(deftest keyword-namespaces-survive
  (testing "the clj->js trap: :user/created must not degrade to \"created\""
    (let [json (codec/event->json {:event/type      :user/created
                                   :event/id        "0197-a"
                                   :event/timestamp "2026-07-13T20:00:00.000Z"
                                   :event/actor     "admin-1"
                                   :user/name       "Alex"
                                   :user/role       :member})]
      (is (= "user/created" (get json "event/type")))
      (is (= "member" (get json "user/role")))
      (is (contains? json "event/timestamp")
          "namespaced *keys* must keep their namespace too"))))

(deftest checkout-entries-round-trip
  (testing "nested entries keep their unqualified keys and int values"
    (let [event {:event/type       :cart/checked-out
                 :event/id         "0197-b"
                 :event/timestamp  "2026-07-13T20:00:00.000Z"
                 :event/actor      "user-1"
                 :checkout/entries [{:item-id "i1" :quantity 2 :unit-price 150}
                                    {:item-id "i2" :quantity 1 :unit-price 80}]}]
      (is (= event (through-the-wire event)))
      (is (= [{"item-id" "i1" "quantity" 2 "unit-price" 150}
              {"item-id" "i2" "quantity" 1 "unit-price" 80}]
             (get (codec/event->json event) "checkout/entries"))))))
