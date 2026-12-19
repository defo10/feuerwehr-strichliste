(ns feuerwehr-strichliste.schema.ui
  (:require
   [feuerwehr-strichliste.schema.domain :as domain]))

(def Ui
  [:map
   ;; auth
   [:current-user-id [:maybe string?]]
   [:pin [:map
          [:user-id [:maybe string?]]
          [:digits  string?]
          [:error   [:maybe string?]]
          [:success boolean?]]]
   ;; first-login PIN setup — the subject is always :current-user-id, and a first PIN
   ;; cannot be wrong, so there is neither a user-id nor an error here
   [:pin-setup [:map
                [:digits string?]]]
   ;; user
   [:search-query    string?]
   [:editing-user-id [:maybe string?]]
   [:profile-open?   boolean?]
   ;; item
   [:cart            [:map-of string? nat-int?]]
   [:active-tab      [:enum :drink :food]]
   [:item-images     [:map-of string? string?]]
   [:editing-item-id [:maybe string?]]
   ;; top-up (lazily set, not in default-ui)
   [:pending-top-up  {:optional true} [:maybe [:map [:user-id string?] [:amount pos-int?]]]]
   [:top-up-editing? {:optional true} [:maybe boolean?]]
   ;; set by every sign-in, cleared by dismissing the reminder or signing out; the reminder shows
   ;; only while the signed-in user's balance is negative
   [:balance-reminder? {:optional true} [:maybe boolean?]]
   ;; general (lazily set, not in default-ui)
   [:error        {:optional true} [:maybe [:map [:type keyword?] [:message string?]]]]
   ;; a failed :persist! — the technical message, kept on screen until the app is reloaded
   [:persist-failure {:optional true} [:maybe string?]]
   [:activity-log {:optional true} [:maybe [:sequential domain/DomainEvent]]]
   ;; settings / csv import (lazily set, not in default-ui)
   ;; :rows is empty whenever :errors is non-empty — the import is all-or-nothing
   [:import {:optional true}
    [:maybe [:map
             [:filename string?]
             [:rows   [:sequential [:map [:name string?] [:amount int?]]]]
             [:errors [:sequential [:map [:line pos-int?] [:message string?]]]]]]]
   [:import-result {:optional true} [:maybe [:map [:count nat-int?]]]]
   ;; sync — backup connection and replication state. Device plumbing, never domain state, so it
   ;; lives here and not in the snapshot: replaying one tablet's log onto another must not drag
   ;; its backup config along.
   [:sync [:map
           [:connected?      boolean?]
           [:url             [:maybe string?]]
           [:email           [:maybe string?]]
           [:device-name     [:maybe string?]]
           [:state           [:enum :idle :syncing :error :blocked]]
           [:last-success    [:maybe string?]]
           [:backlog         nat-int?]
           [:oldest-unsynced [:maybe string?]]
           [:measured-at     [:maybe string?]]
           [:message         [:maybe string?]]
           [:connecting?     boolean?]
           [:attempt         nat-int?]]]
   ;; device — how this tablet's hardware differs from the screen the layout assumes. Like :sync,
   ;; it describes one device and never becomes domain state.
   [:device [:map
             [:right-inset nat-int?]]]
   ;; rfid (lazily set, not in default-ui)
   ;; a scanned chip awaiting "verknüpfen?"; :digest is nil when the tablet has no chip key
   [:pending-rfid {:optional true} [:maybe [:map [:chip string?] [:digest [:maybe domain/RfidDigest]]]]]
   [:rfid-toast   {:optional true} [:maybe [:map [:message string?] [:type keyword?]]]]
   ;; "Neuen Chip einlesen": :waiting until a scan arrives; a new chip moves on to :pending-rfid,
   ;; the member's own chip to :already-linked
   [:rfid-capture {:optional true} [:maybe [:enum :waiting :already-linked]]]])
