(ns feuerwehr-strichliste.schema.domain
  (:require
   ["bcryptjs" :as bcrypt]
   [clojure.test.check.generators :as gen]
   [malli.generator :as mg]))

(comment
  (.hashSync bcrypt "1234" 10))

(def ^:private german-names
  ["Alexander Bauer" "Maria Hoffmann" "Thomas Fischer" "Lena Wagner"
   "Klaus Müller" "Anna Schmidt" "Stefan Schneider" "Julia Weber"
   "Markus Meyer" "Sarah Schulz" "Michael Koch" "Laura Richter"
   "Andreas Wolf" "Katharina Braun" "Christian Zimmermann" "Sabine Krause"
   "Thomas Hartmann" "Nina Lehmann" "Florian Neumann" "Monika Schwarz"
   "Hans Bergmann" "Petra Lange" "Jürgen Kremer" "Birgit Schäfer"
   "Wolfgang Engel" "Christine Vogt" "Rainer Beckmann" "Ursula Pohl"
   "Dieter Franke" "Ingrid Albrecht" "Günter Sommer" "Renate Haase"
   "Herbert Brandt" "Hildegard Seifert" "Manfred Böhm" "Gertrude Winter"
   "Horst Schumacher" "Elfriede Gruber" "Egon Pfeiffer" "Waltraud Stein"])

(def CheckoutEntry
  [:map
   [:item-id    string?]
   [:quantity   pos-int?]
   [:unit-price pos-int?]])

;; a checkout always concerns at least one item — an empty checkout is meaningless
(def CheckoutEntries
  [:and
   [:sequential CheckoutEntry]
   [:fn {:error/message "a checkout must have at least one entry"} seq]])

;; a top-up amount is a signed number of cents: admins may enter a negative amount to
;; correct a balance down; a zero amount is a no-op and never valid.
(def TopUpAmount
  [:and int? [:fn {:error/message "top-up amount must not be zero"} (complement zero?)]])

(defn- void-review-consistent?
  "A checkout's void review fields (who/when it was voided) are present exactly when the
  entry is voided: both are set iff :history/status is :voided."
  [{:keys [history/status] :as entry}]
  (let [present (remove nil? ((juxt :void/reviewed-at :void/reviewed-by) entry))]
    (if (= :voided status)
      (= 2 (count present))
      (empty? present))))

(def CheckoutHistoryEntry
  [:and
   [:map
    [:history/id        string?]
    [:history/type      [:= :checkout]]
    [:history/timestamp string?]
    [:history/actor     string?]
    [:history/status    [:enum :active :voided]]
    [:checkout/entries  CheckoutEntries]
    ;; set together, exactly when the checkout is voided (reviewer id — name resolved at read time)
    [:void/reviewed-at {:optional true} string?]
    [:void/reviewed-by {:optional true} string?]
    ;; only set when actor has :guest role
    [:guest/reference {:optional true} string?]]
   [:fn {:error/message "void review fields must be present exactly when the checkout is voided"}
    void-review-consistent?]])

(defn- top-up-review-consistent?
  "A top-up's review fields (who/when it was confirmed or cancelled) are present exactly when
  the request has been reviewed: both are set iff :history/status is not :active."
  [{:keys [history/status] :as entry}]
  (let [present (remove nil? ((juxt :top-up/reviewed-at :top-up/reviewed-by) entry))]
    (if (= :active status)
      (empty? present)
      (= 2 (count present)))))

(def TopUpHistoryEntry
  [:and
   [:map
    [:history/id           string?]
    [:history/type         [:= :top-up]]
    [:history/timestamp    string?]
    [:history/actor        string?]
    [:history/status       [:enum :active :confirmed :cancelled]]
    [:top-up/amount        TopUpAmount]
    ;; set together, once reviewed (confirmed or cancelled) — reviewer id, name resolved at read time
    [:top-up/reviewed-at {:optional true} string?]
    [:top-up/reviewed-by {:optional true} string?]
    ;; only set when actor has :guest role
    [:guest/reference    {:optional true} string?]]
   [:fn {:error/message "review fields must be present exactly when the top-up is confirmed or cancelled"}
    top-up-review-consistent?]])

(def HistoryEntry
  [:or CheckoutHistoryEntry TopUpHistoryEntry])

(def UserHistory
  [:and
   [:vector HistoryEntry]
   [:fn {:error/message "history entries must be in chronological order"}
    (fn [entries]
      (let [ts (map :history/timestamp entries)]
        (every? true? (map #(<= (compare %1 %2) 0) ts (rest ts)))))]])

(defn- reference-only-for-guests?
  "A checkout/top-up reference is only ever attached by a guest to their own action, so any
  history entry carrying a reference implies the owning user has the :guest role."
  [{:keys [user/role user/history]}]
  (or (= :guest role)
      (not-any? :guest/reference history)))

(def RfidDigest
  "An HMAC of a chip number under one tablet's key: `<key-id>:<hex>` (see auth.chip-digest)."
  [:and {:gen/gen (gen/return (str "0a1b2c3d:" (apply str (repeat 64 "f"))))}
   string?
   [:re #"^[0-9a-f]{8}:[0-9a-f]{64}$"]])

(def User
  [:and
   [:map
    [:user/id        string?]
    [:user/name      [:string {:gen/gen (gen/elements german-names)}]]
    [:user/role      [:enum :member :kitchen :admin :guest]]
    ;; absent until the user sets a PIN on first sign-in; :guest accounts may stay pinless
    [:user/pin-hash  {:optional true} [:string {:gen/gen (gen/return "$2b$10$fSviXQEHvZ/dHtwvKUREbOFZcc9Recla6YM4vFMmgbLb9hyNLpij.")}]]
    [:user/rfid-hash {:optional true} string?]
    ;; absent for chips linked before digests existed, until their first chip sign-in
    [:user/rfid-digest {:optional true} RfidDigest]
    [:user/status    [:enum :active :inactive]]
    ;; signed balance in cents; may go negative
    [:user/balance   {:gen/gen (gen/return 0)} int?]
    [:user/history   {:gen/gen (gen/return [])} UserHistory]]
   [:fn {:error/message "only guests may have history entries with a reference"}
    reference-only-for-guests?]])

(defn generate-users [n]
  (into {}
        (map-indexed
         (fn [_ user]
           (let [id (str (random-uuid))]
             [id (assoc user :user/id id :user/role :admin)]))
         (mg/sample User {:size n}))))

(defn- stock-matches-type?
  "Stock is a drink-only concept: present iff the item is a drink, absent for food."
  [{:item/keys [type stock]}]
  (= (some? stock) (= type :drink)))

(def Item
  [:and
   [:map
    [:item/id         string?]
    [:item/type       [:enum :drink :food]]
    [:item/name       string?]
    [:item/price      pos-int?]
    [:item/stock      {:optional true} int?]
    [:item/status     [:enum :active :inactive]]
    [:item/has-image? boolean?]]
   [:fn {:error/message "stock must be set for drinks and must not be set for food"}
    stock-matches-type?]])

(def UserCreatedEvent
  [:map
   [:event/id        string?]
   [:event/timestamp string?]
   [:event/actor     string?]
   [:event/type      [:= :user/created]]
   [:user/name       string?]
   [:user/role       [:enum :member :kitchen :admin :guest]]
   [:user/pin-hash   {:optional true} string?]])

(def ItemCreatedEvent
  [:and
   [:map
    [:event/id        string?]
    [:event/timestamp string?]
    [:event/actor     string?]
    [:event/type      [:= :item/created]]
    [:item/type       [:enum :drink :food]]
    [:item/name       string?]
    [:item/price      pos-int?]
    [:item/stock      {:optional true} int?]
    [:item/has-image? {:optional true} boolean?]]
   [:fn {:error/message "stock must be set for drinks and must not be set for food"}
    stock-matches-type?]])

(def AuthSignInAttemptedEvent
  [:map
   [:event/id        string?]
   [:event/timestamp string?]
   [:event/actor     string?]
   [:event/type      [:= :auth/sign-in-attempted]]
   [:auth/success    boolean?]])

(def AuthSignedOutEvent
  [:map
   [:event/id        string?]
   [:event/timestamp string?]
   [:event/actor     string?]
   [:event/type      [:= :auth/signed-out]]])

;; A chip sign-in that had to fall back to bcrypt records the chip's current digest, so the next
;; sign-in is a lookup. The actor records it for themselves, like :auth/pin-set.
(def UserRfidDigestRecordedEvent
  [:map
   [:event/id         string?]
   [:event/timestamp  string?]
   [:event/actor      string?]
   [:event/type       [:= :user/rfid-digest-recorded]]
   [:user/rfid-digest RfidDigest]])

(def AuthPinSetEvent
  [:map
   [:event/id        string?]
   [:event/timestamp string?]
   ;; the actor sets their own PIN — an admin changing someone's PIN emits :user/updated
   [:event/actor     string?]
   [:event/type      [:= :auth/pin-set]]
   [:user/pin-hash   string?]])

;; Wiring the tablet to a backup server is an admin action, and this app logs admin actions.
;; No secrets in the payload: not the password, and not the anon key (which is public anyway,
;; but has no business in the ledger). The URL is recorded because "who pointed the Kasse at
;; which server" is the audit question worth being able to answer.
(def SyncConfiguredEvent
  [:map
   [:event/id         string?]
   [:event/timestamp  string?]
   [:event/actor      string?]
   [:event/type       [:= :sync/configured]]
   [:sync/url         string?]
   [:sync/device-name string?]])

(def SyncDisconnectedEvent
  [:map
   [:event/id        string?]
   [:event/timestamp string?]
   [:event/actor     string?]
   [:event/type      [:= :sync/disconnected]]])

;; Free-text payment instructions shown to members when they top up (IBAN, PayPal, whatever the
;; Feuerwehr uses — newlines preserved). Unlike sync config this is the Feuerwehr's business, not
;; device plumbing, so it lives in the snapshot and is replayed/backed up. May be empty (cleared).
(def PaymentUpdatedEvent
  [:map
   [:event/id            string?]
   [:event/timestamp     string?]
   [:event/actor         string?]
   [:event/type          [:= :payment/updated]]
   [:payment/instructions string?]])

(def CartCheckedOutEvent
  [:map
   [:event/id         string?]
   [:event/timestamp  string?]
   [:event/actor      string?]
   [:event/type       [:= :cart/checked-out]]
   [:event/subject    {:optional true} string?]
   [:checkout/entries CheckoutEntries]
   ;; only set when actor has :guest role
   [:guest/reference {:optional true} string?]])

(def ItemEditedEvent
  [:map
   [:event/id        string?]
   [:event/timestamp string?]
   [:event/actor     string?]
   [:event/type      [:= :item/edited]]
   [:item/id         string?]
   [:item/type       [:enum :drink :food]]
   [:item/name       string?]
   [:item/price      pos-int?]
   [:item/has-image? {:optional true} boolean?]])

(def ItemStockCorrectedEvent
  [:map
   [:event/id          string?]
   [:event/timestamp   string?]
   [:event/actor       string?]
   [:event/type        [:= :item/stock-corrected]]
   [:item/id           string?]
   [:item/stock-before int?]
   [:item/stock        int?]])

(def ItemDeactivatedEvent
  [:map
   [:event/id        string?]
   [:event/timestamp string?]
   [:event/actor     string?]
   [:event/type      [:= :item/deactivated]]
   [:item/id         string?]])

(def ItemReactivatedEvent
  [:map
   [:event/id        string?]
   [:event/timestamp string?]
   [:event/actor     string?]
   [:event/type      [:= :item/reactivated]]
   [:item/id         string?]])

(def UserUpdatedEvent
  [:map
   [:event/id        string?]
   [:event/timestamp string?]
   [:event/actor     string?]
   [:event/type      [:= :user/updated]]
   [:user/id         string?]
   [:user/name       string?]
   [:user/role       [:enum :member :kitchen :admin :guest]]
   [:user/status     [:enum :active :inactive]]
   [:user/pin-hash   {:optional true} string?]
   [:user/rfid-hash  {:optional true} string?]
   ;; Only ever alongside :user/rfid-hash. An event that links a chip without a digest clears the
   ;; old one, so the previous chip cannot keep signing in through it.
   [:user/rfid-digest {:optional true} RfidDigest]
   ;; Audit only — the reducer ignores it. Present exactly when this event renamed the user, so
   ;; its presence is what marks an update as a rename; every other :user/updated omits it.
   ;; Optional, and it must stay that way: events written before this field existed are already
   ;; in the log and in the backup, and they can never gain it.
   [:user/name-before {:optional true} string?]])

(def TopUpRequestedEvent
  [:map
   [:event/id        string?]
   [:event/timestamp string?]
   [:event/actor     string?]
   [:event/type      [:= :balance/top-up-requested]]
   [:event/subject   string?]
   [:top-up/amount   TopUpAmount]
   ;; only set when actor has :guest role
   [:guest/reference {:optional true} string?]])

(def TopUpConfirmedEvent
  [:map
   [:event/id           string?]
   [:event/timestamp    string?]
   [:event/actor        string?]
   [:event/type         [:= :balance/top-up-confirmed]]
   [:event/subject      string?]
   [:top-up/request-id  string?]])

(def TopUpCancelledEvent
  [:map
   [:event/id           string?]
   [:event/timestamp    string?]
   [:event/actor        string?]
   [:event/type         [:= :balance/top-up-cancelled]]
   [:event/subject      string?]
   [:top-up/request-id  string?]
   [:top-up/amount      TopUpAmount]])

(def TransactionVoidedEvent
  [:map
   [:event/id          string?]
   [:event/timestamp   string?]
   [:event/actor       string?]
   [:event/type        [:= :transaction/voided]]
   [:event/subject     string?]
   [:void/original-id  string?]
   [:void/reason       {:optional true} string?]
   [:checkout/entries  CheckoutEntries]])

(defn- keyed-by-id?
  "Every entry in an entity map is stored under its own id (the value's id-key)."
  [id-key m]
  (every? (fn [[k v]] (= k (id-key v))) m))

(def Snapshot
  [:and
   [:map
    [:users                [:map-of string? User]]
    [:items                [:map-of string? Item]]
    [:payment-instructions {:optional true} string?]]
   [:fn {:error/message "each user must be stored under its own :user/id"}
    (fn [{:keys [users]}] (keyed-by-id? :user/id users))]
   [:fn {:error/message "each item must be stored under its own :item/id"}
    (fn [{:keys [items]}] (keyed-by-id? :item/id items))]])

(def DomainEvent
  [:multi {:dispatch :event/type}
   [:user/created              UserCreatedEvent]
   [:user/updated              UserUpdatedEvent]
   [:user/rfid-digest-recorded UserRfidDigestRecordedEvent]
   [:item/created              ItemCreatedEvent]
   [:item/edited               ItemEditedEvent]
   [:item/stock-corrected      ItemStockCorrectedEvent]
   [:item/deactivated          ItemDeactivatedEvent]
   [:item/reactivated          ItemReactivatedEvent]
   [:cart/checked-out          CartCheckedOutEvent]
   [:auth/sign-in-attempted    AuthSignInAttemptedEvent]
   [:auth/signed-out           AuthSignedOutEvent]
   [:auth/pin-set              AuthPinSetEvent]
   [:balance/top-up-requested  TopUpRequestedEvent]
   [:balance/top-up-confirmed  TopUpConfirmedEvent]
   [:balance/top-up-cancelled  TopUpCancelledEvent]
   [:transaction/voided        TransactionVoidedEvent]
   [:sync/configured           SyncConfiguredEvent]
   [:sync/disconnected         SyncDisconnectedEvent]
   [:payment/updated           PaymentUpdatedEvent]])

(comment
  (generate-users 1))
