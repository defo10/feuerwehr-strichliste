(ns feuerwehr-strichliste.schema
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

(defn- void-review-consistent?
  "A checkout's void review fields (who/when it was voided) are present exactly when the
  entry is voided: all three are set iff :history/status is :voided."
  [{:keys [history/status] :as entry}]
  (let [present (remove nil? ((juxt :void/reviewed-at :void/reviewed-by :void/reviewed-by-name) entry))]
    (if (= :voided status)
      (= 3 (count present))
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
    ;; set together, exactly when the checkout is voided
    [:void/reviewed-at      {:optional true} string?]
    [:void/reviewed-by      {:optional true} string?]
    [:void/reviewed-by-name {:optional true} string?]
    ;; only set when actor has :guest role
    [:checkout/reference {:optional true} string?]]
   [:fn {:error/message "void review fields must be present exactly when the checkout is voided"}
    void-review-consistent?]])

(defn- top-up-review-consistent?
  "A top-up's review fields (who/when it was confirmed or cancelled) are present exactly when
  the request has been reviewed: all three are set iff :history/status is not :active."
  [{:keys [history/status] :as entry}]
  (let [present (remove nil? ((juxt :top-up/reviewed-at :top-up/reviewed-by :top-up/reviewed-by-name) entry))]
    (if (= :active status)
      (empty? present)
      (= 3 (count present)))))

(def TopUpHistoryEntry
  [:and
   [:map
    [:history/id           string?]
    [:history/type         [:= :top-up]]
    [:history/timestamp    string?]
    [:history/actor        string?]
    [:history/status       [:enum :active :confirmed :cancelled]]
    [:top-up/amount        pos-int?]
    ;; set together, exactly once the request has been reviewed (confirmed or cancelled)
    [:top-up/reviewed-at        {:optional true} string?]
    [:top-up/reviewed-by        {:optional true} string?]
    [:top-up/reviewed-by-name   {:optional true} string?]
    ;; only set when actor has :guest role
    [:checkout/reference        {:optional true} string?]]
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
      (not-any? :checkout/reference history)))

(def User
  [:and
   [:map
    [:user/id        string?]
    [:user/name      [:string {:gen/gen (gen/elements german-names)}]]
    [:user/role      [:enum :member :kitchen :admin :guest]]
    [:user/pin-hash  [:string {:gen/gen (gen/return "$2b$10$fSviXQEHvZ/dHtwvKUREbOFZcc9Recla6YM4vFMmgbLb9hyNLpij.")}]]
    [:user/rfid-hash {:optional true} string?]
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
    [:item/id        string?]
    [:item/type      [:enum :drink :food]]
    [:item/name      string?]
    [:item/price     pos-int?]
    [:item/stock     {:optional true} int?]
    [:item/status    [:enum :active :inactive]]
    [:item/image-key {:optional true} string?]]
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
   [:user/pin-hash   string?]])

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
    [:item/image-key  {:optional true} string?]]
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

(def CartCheckedOutEvent
  [:map
   [:event/id         string?]
   [:event/timestamp  string?]
   [:event/actor      string?]
   [:event/type       [:= :cart/checked-out]]
   [:event/subject    {:optional true} string?]
   [:checkout/entries CheckoutEntries]
   ;; only set when actor has :guest role
   [:checkout/reference {:optional true} string?]])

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
   [:item/image-key  {:optional true} string?]])

(def ItemRestockedEvent
  [:map
   [:event/id        string?]
   [:event/timestamp string?]
   [:event/actor     string?]
   [:event/type      [:= :item/restocked]]
   [:item/id         string?]
   [:item/stock      nat-int?]])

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
   [:user/rfid-hash  {:optional true} string?]])

(def TopUpRequestedEvent
  [:map
   [:event/id        string?]
   [:event/timestamp string?]
   [:event/actor     string?]
   [:event/type      [:= :balance/top-up-requested]]
   [:event/subject   string?]
   [:top-up/amount   pos-int?]
   ;; only set when actor has :guest role
   [:checkout/reference {:optional true} string?]])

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
   [:top-up/amount      pos-int?]])

(def TopUp
  [:map
   [:top-up/id           string?]
   [:top-up/user-id      string?]
   [:top-up/amount       pos-int?]
   [:top-up/requested-at string?]
   [:top-up/requested-by string?]
   [:top-up/status       [:enum :pending :confirmed :cancelled]]
   [:top-up/reviewed-at  {:optional true} string?]
   [:top-up/reviewed-by  {:optional true} string?]])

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
    [:users    [:map-of string? User]]
    [:items    [:map-of string? Item]]]
   [:fn {:error/message "each user must be stored under its own :user/id"}
    (fn [{:keys [users]}] (keyed-by-id? :user/id users))]
   [:fn {:error/message "each item must be stored under its own :item/id"}
    (fn [{:keys [items]}] (keyed-by-id? :item/id items))]])

(def Ui
  [:map
   ;; auth
   [:current-user-id [:maybe string?]]
   [:pin [:map
          [:user    [:maybe User]]
          [:digits  string?]
          [:error   [:maybe string?]]
          [:success boolean?]]]
   ;; user
   [:search-query  string?]
   [:editing-user  [:maybe User]]
   [:profile-open? boolean?]
   ;; item
   [:cart         [:map-of string? nat-int?]]
   [:active-tab   [:enum :drink :food]]
   [:receipt      [:maybe map?]]
   [:item-images  [:map-of string? string?]]
   [:editing-item [:maybe Item]]
   ;; top-up (lazily set, not in default-ui)
   [:pending-top-up  {:optional true} [:maybe [:map [:user-id string?] [:amount pos-int?]]]]
   [:top-up-editing? {:optional true} [:maybe boolean?]]
   ;; general (lazily set, not in default-ui)
   [:error        {:optional true} [:maybe [:map [:type keyword?] [:message string?]]]]
   [:activity-log {:optional true} [:maybe [:sequential map?]]]
   ;; rfid (lazily set, not in default-ui)
   [:pending-rfid {:optional true} [:maybe string?]]
   [:rfid-toast   {:optional true} [:maybe [:map [:message string?] [:type keyword?]]]]])

(def AppDb
  [:map
   [:snapshot     Snapshot]
   [:ui           Ui]
   [:active-panel {:optional true} keyword?]])

(def DomainEvent
  [:multi {:dispatch :event/type}
   [:user/created              UserCreatedEvent]
   [:user/updated              UserUpdatedEvent]
   [:item/created              ItemCreatedEvent]
   [:item/edited               ItemEditedEvent]
   [:item/restocked            ItemRestockedEvent]
   [:item/stock-corrected      ItemStockCorrectedEvent]
   [:item/deactivated          ItemDeactivatedEvent]
   [:item/reactivated          ItemReactivatedEvent]
   [:cart/checked-out          CartCheckedOutEvent]
   [:auth/sign-in-attempted    AuthSignInAttemptedEvent]
   [:auth/signed-out           AuthSignedOutEvent]
   [:balance/top-up-requested  TopUpRequestedEvent]
   [:balance/top-up-confirmed  TopUpConfirmedEvent]
   [:balance/top-up-cancelled  TopUpCancelledEvent]
   [:transaction/voided        TransactionVoidedEvent]])

(comment
  (generate-users 1))
