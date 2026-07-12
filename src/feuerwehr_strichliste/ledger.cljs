(ns feuerwehr-strichliste.ledger)

;; A ledger entry is a read-time, presentation-level projection of a :user/history entry.
;; Never persisted. It resolves item ids to names, encodes the sign convention (checkouts
;; are negative, top-ups positive), and precomputes the status flags each page branches on.
;; See CLAUDE.md "Read models — persist facts, derive presentation".

(defn- order-total
  "Sum of an order's line totals, in cents (always non-negative)."
  [entries]
  (reduce (fn [s {:keys [quantity unit-price]}] (+ s (* quantity unit-price))) 0 entries))

(defn- line [item-names {:keys [item-id quantity unit-price]}]
  {:item-id    item-id
   :name       (get item-names item-id item-id)
   :quantity   quantity
   :unit-price unit-price
   :total      (* quantity unit-price)})

(defn history-entry->ledger
  "Project a :user/history entry into a ledger view model. `item-names` maps item-id → name and
   `user-names` maps user-id → name; the entry stores only ids, names are resolved here at read
   time. Pass {} {} when names aren't needed (e.g. computing a net amount)."
  [item-names user-names {:keys [history/type history/id history/timestamp history/actor
                                 history/status guest/reference]
                          :as   entry}]
  (case type
    :checkout
    (let [entries (:checkout/entries entry)]
      {:ledger/id               id
       :ledger/kind             :checkout
       :ledger/timestamp        timestamp
       :ledger/actor-id         actor
       :ledger/actor-name       (get user-names actor)
       :ledger/status           status
       :ledger/reference        reference
       :ledger/lines            (mapv #(line item-names %) entries)
       :ledger/amount           (- (order-total entries)) ; negative
       :ledger/reversed?        (= :voided status)
       :ledger/awaiting-review? false
       :ledger/confirmed?       false
       :ledger/reviewer         (get user-names (:void/reviewed-by entry))})
    :top-up
    {:ledger/id               id
     :ledger/kind             :top-up
     :ledger/timestamp        timestamp
     :ledger/actor-id         actor
     :ledger/actor-name       (get user-names actor)
     :ledger/status           status
     :ledger/reference        reference
     :ledger/lines            []
     :ledger/amount           (:top-up/amount entry)                ; positive
     :ledger/reversed?        (= :cancelled status)
     :ledger/awaiting-review? (= :active status)
     :ledger/confirmed?       (= :confirmed status)
     :ledger/reviewer         (get user-names (:top-up/reviewed-by entry))}))

(defn creator-of
  "Name of who performed the entry, when that wasn't the account owner (an admin acting on their
   behalf); nil for a user's own actions."
  [owner-id {:ledger/keys [actor-id actor-name]}]
  (when (and (not= actor-id owner-id) actor-name)
    actor-name))

(defn net-amount
  "Balance impact of a ledger entry: reversed entries (voided/cancelled) had their effect
   undone, so they count as 0."
  [{:ledger/keys [reversed? amount]}]
  (if reversed? 0 amount))
