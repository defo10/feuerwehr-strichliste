(ns feuerwehr-strichliste.domain.reducer
  (:require
   ["uuid" :refer [v7]]
   [feuerwehr-strichliste.schema :as schema]
   [malli.core :as m]
   [malli.error :as me]))

(defn- append-history-entry! [history entry]
  (m/assert schema/UserHistory (conj history entry)))

(defn- update-history-entry! [history entry-id updates]
  (m/assert schema/UserHistory
            (mapv #(if (= entry-id (:history/id %))
                     (merge % updates)
                     %)
                  history)))

(def empty-snapshot
  {:users {}
   :items {}})

(defn merge-non-nil [target updates]
  (reduce-kv (fn [m k v] (if (nil? v) m (assoc m k v))) target updates))

(defmulti reduce-event (fn [_snapshot event] (:event/type event)))

(defmethod reduce-event :user/updated
  [snapshot {:keys [user/id user/name user/role user/status user/pin-hash user/rfid-hash]}]
  (cond-> (update-in snapshot [:users id] merge {:user/name   name
                                                 :user/role   role
                                                 :user/status status})
    pin-hash  (assoc-in [:users id :user/pin-hash] pin-hash)
    rfid-hash (assoc-in [:users id :user/rfid-hash] rfid-hash)))

(defmethod reduce-event :user/created
  [snapshot {:keys [event/id user/name user/role user/pin-hash]}]
  (assoc-in snapshot [:users id]
            {:user/id       id
             :user/name     name
             :user/role     role
             :user/pin-hash pin-hash
             :user/status   :active
             :user/balance  0
             :user/history  []}))

(defmethod reduce-event :item/edited
  [snapshot {:keys [item/id item/type item/name item/price item/image-key]}]
  (update-in snapshot [:items id]
             (fn [item]
               (let [merged (merge-non-nil item {:item/type      type
                                                 :item/name      name
                                                 :item/price     price
                                                 :item/image-key image-key})]
                 ;; keep the stock key consistent with the (possibly changed) type:
                 ;; drinks carry stock, food never does. A food→drink conversion seeds
                 ;; stock to 0; a following :item/stock-corrected sets the real value.
                 (cond
                   (= type :food)                (dissoc merged :item/stock)
                   (contains? merged :item/stock) merged
                   :else                         (assoc merged :item/stock 0))))))

(defmethod reduce-event :item/restocked
  [snapshot {:keys [item/id item/stock]}]
  (assoc-in snapshot [:items id :item/stock] stock))

(defmethod reduce-event :item/stock-corrected
  [snapshot {:keys [item/id item/stock]}]
  (assoc-in snapshot [:items id :item/stock] stock))

(defmethod reduce-event :item/deactivated
  [snapshot {:keys [item/id]}]
  (assoc-in snapshot [:items id :item/status] :inactive))

(defmethod reduce-event :item/reactivated
  [snapshot {:keys [item/id]}]
  (assoc-in snapshot [:items id :item/status] :active))

(defmethod reduce-event :item/created
  [snapshot {:keys [event/id
                    item/type
                    item/name
                    item/price
                    item/stock
                    item/image-key]}]
  (assoc-in snapshot [:items id]
            (cond-> {:item/id     id
                     :item/type   type
                     :item/name   name
                     :item/price  price
                     :item/status :active}
              (= type :drink) (assoc :item/stock stock)
              image-key       (assoc :item/image-key image-key))))

(defmethod reduce-event :cart/checked-out
  [snapshot {:keys [event/id event/actor event/subject event/timestamp checkout/entries checkout/reference]}]
  (let [uid (or subject actor)]
    (-> (reduce (fn [snap {:keys [item-id quantity unit-price]}]
                  (cond-> snap
                    true
                    (update-in [:users uid :user/balance] - (* quantity unit-price))
                    ;; stock is drink-only; food items have no stock key to update
                    (get-in snap [:items item-id :item/stock])
                    (update-in [:items item-id :item/stock] - quantity)))
                snapshot
                entries)
        (update-in [:users uid :user/history] append-history-entry!
                   (merge-non-nil
                    {:history/id        id
                     :history/type      :checkout
                     :history/timestamp timestamp
                     :history/actor     actor
                     :history/status    :active
                     :checkout/entries  entries}
                    {:checkout/reference reference})))))

(defmethod reduce-event :balance/top-up-requested
  [snapshot {:keys [event/id event/actor event/subject event/timestamp top-up/amount checkout/reference] :as event}]
  (let [uid (or subject (:top-up/user-id event))]
    (-> snapshot
        (update-in [:users uid :user/balance] + amount)
        (update-in [:users uid :user/history] append-history-entry!
                   (merge-non-nil
                    {:history/id        id
                     :history/type      :top-up
                     :history/timestamp timestamp
                     :history/actor     actor
                     :history/status    :active
                     :top-up/amount     amount}
                    {:checkout/reference reference})))))

(defmethod reduce-event :balance/top-up-confirmed
  [snapshot {:keys [event/subject event/actor event/timestamp top-up/request-id]}]
  (update-in snapshot [:users subject :user/history]
             update-history-entry! request-id
             {:history/status          :confirmed
              :top-up/reviewed-at      timestamp
              :top-up/reviewed-by      actor
              :top-up/reviewed-by-name (get-in snapshot [:users actor :user/name])}))

(defmethod reduce-event :balance/top-up-cancelled
  [snapshot {:keys [event/subject event/actor event/timestamp top-up/request-id top-up/amount] :as event}]
  (let [uid (or subject (:top-up/user-id event))]
    (-> snapshot
        (update-in [:users uid :user/balance] - amount)
        (update-in [:users uid :user/history]
                   update-history-entry! request-id
                   {:history/status          :cancelled
                    :top-up/reviewed-at      timestamp
                    :top-up/reviewed-by      actor
                    :top-up/reviewed-by-name (get-in snapshot [:users actor :user/name])}))))

(defmethod reduce-event :transaction/voided
  [snapshot {:keys [event/actor event/subject event/timestamp void/original-id checkout/entries]}]
  (-> (reduce (fn [snap {:keys [item-id quantity unit-price]}]
                (cond-> snap
                  true
                  (update-in [:users subject :user/balance] + (* quantity unit-price))
                  ;; stock is drink-only; food items have no stock key to restore
                  (get-in snap [:items item-id :item/stock])
                  (update-in [:items item-id :item/stock] + quantity)))
              snapshot
              entries)
      (update-in [:users subject :user/history]
                 update-history-entry! original-id
                 {:history/status         :voided
                  :void/reviewed-at       timestamp
                  :void/reviewed-by       actor
                  :void/reviewed-by-name  (get-in snapshot [:users actor :user/name])})))

(defmethod reduce-event :auth/sign-in-attempted
  [snapshot _event]
  snapshot)

(defmethod reduce-event :auth/signed-out
  [snapshot _event]
  snapshot)

(defn- validateAndExplain [return-map]
  (let [event (:event return-map)]
    (if (m/validate schema/DomainEvent event)
      true
      (do
        (js/console.error (ex-info (str "post condition violated: "
                                        (me/humanize (m/explain schema/DomainEvent event)))
                                   {}))
        false))))

; build-event receives the assigned UUIDv7 id and must return a complete event — see schema/DomainEvent.
(defn apply-event [snapshot build-event]
  {:post [(validateAndExplain %)]}
  (let [id        (v7)
        event     (build-event id)
        snapshot' (reduce-event snapshot event)]
    {:snapshot snapshot' :event event}))
