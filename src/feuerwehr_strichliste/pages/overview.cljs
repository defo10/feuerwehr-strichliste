(ns feuerwehr-strichliste.pages.overview
  (:require
   [reagent.core :as r]
   [re-frame.core :as re-frame]
   [feuerwehr-strichliste.subs :as app-subs]
   [feuerwehr-strichliste.events :as events]
   [feuerwehr-strichliste.auth.events :as auth-events]
   [feuerwehr-strichliste.auth.subs :as auth-subs]
   [feuerwehr-strichliste.item.subs :as item-subs]
   [feuerwehr-strichliste.item.events :as item-events]
   [feuerwehr-strichliste.user.subs :as user-subs]
   [feuerwehr-strichliste.user.events :as user-events]
   [feuerwehr-strichliste.top-up.subs :as top-up-subs]
   [feuerwehr-strichliste.top-up.events :as top-up-events]
   [feuerwehr-strichliste.sync.subs :as sync-subs]
   [feuerwehr-strichliste.components.drawer :refer [drawer]]
   [feuerwehr-strichliste.components.modal :refer [modal]]
   [feuerwehr-strichliste.item.views :refer [new-item-form edit-item-form item-card format-price]]
   [feuerwehr-strichliste.user.views :refer [edit-user-form]]
   [feuerwehr-strichliste.top-up.views :refer [top-up-form payment-instructions]]))

(defn- format-balance [cents]
  (if (neg? cents)
    (str "-" (format-price (- cents)))
    (format-price cents)))

(defn- balance-class [cents]
  (cond (pos? cents) "positive" (neg? cents) "negative" :else "zero"))

(defn- session-pane [_balance _cart-entries _pending-top-up _top-up-editing? _user]
  (let [show-ref-dialog?  (r/atom false)
        ref-input         (r/atom "")
        show-disclaimer?  (r/atom false)
        payment           (re-frame/subscribe [::top-up-subs/payment-instructions])]
    (fn [balance cart-entries pending-top-up top-up-editing? user]
      (let [pay-info  @payment
            cart-sum  (reduce (fn [s {:keys [item quantity]}] (+ s (* quantity (:item/price item)))) 0 cart-entries)
            tu-sum    (or (:amount pending-top-up) 0)
            projected (- (+ balance tu-sum) cart-sum)
            guest?    (= :guest (:user/role user))
            finish!   #(do (re-frame/dispatch [::item-events/confirm-checkout %])
                           (re-frame/dispatch [::auth-events/sign-out]))]
        [:<>
         [:div.session-pane
          [:div.session-pane-balance
           [:div.session-pane-balance-label "Guthaben"]
           [:span.session-pane-balance-amount {:class (balance-class projected)}
            (format-balance projected)]
           (if top-up-editing?
             [:<>
              [top-up-form {:current-user   user
                            :initial-amount (:amount pending-top-up)
                            :on-close       #(re-frame/dispatch [::top-up-events/close-top-up-form])
                            :on-staged      #(reset! show-disclaimer? true)}]
              [payment-instructions pay-info "top-up-info"]]
             [:button.button.is-light.is-fullwidth
              {:on-click #(re-frame/dispatch [::top-up-events/open-top-up-form])}
              [:span.icon.is-small [:i.fas.fa-coins]]
              [:span "Einzahlen"]])]
          [:div.session-pane-entries
           (if (and (empty? cart-entries) (nil? pending-top-up))
             [:div.session-pane-empty "Noch nichts ausgewählt"]
             [:<>
              (for [{:keys [item quantity]} cart-entries]
                ^{:key (:item/id item)}
                [:div.session-entry
                 [:span.session-entry-name (:item/name item)]
                 [:span.session-entry-qty (str "× " quantity)]
                 [:span.session-entry-price (format-price (* quantity (:item/price item)))]
                 [:button.session-entry-action
                  {:on-click #(re-frame/dispatch [::item-events/decrement (:item/id item)])}
                  [:span.icon.is-small [:i.fas.fa-minus]]]])
              (when pending-top-up
                [:div.session-entry
                 [:span.session-entry-name "Einzahlung"]
                 [:span.session-entry-qty ""]
                 [:span.session-entry-price {:style {:color "green"}}
                  (str "+ " (format-price (:amount pending-top-up)))]
                 [:button.session-entry-action
                  {:on-click #(re-frame/dispatch [::top-up-events/open-top-up-form])}
                  [:span.icon.is-small [:i.fas.fa-pen]]]
                 [:button.session-entry-action
                  {:on-click #(re-frame/dispatch [::top-up-events/clear-staged-top-up])}
                  [:span.icon.is-small [:i.fas.fa-times]]]])])]
          [:div.session-pane-footer
           [:button.button.is-primary.is-fullwidth
            {:on-click #(if (and guest? (or (seq cart-entries) pending-top-up))
                          (reset! show-ref-dialog? true)
                          (finish! {}))}
            "Fertig"]]]
         (when @show-ref-dialog?
           [modal {:on-close #(reset! show-ref-dialog? false)}
            [:p.confirm-message "Referenz eingeben (optional)"]
            [:input.input {:value       @ref-input
                           :auto-focus  true
                           :on-change   #(reset! ref-input (.. % -target -value))}]
            [:div.confirm-actions
             [:button.button.is-primary
              {:on-click #(do (finish! {:reference (when (seq @ref-input) @ref-input)})
                              (reset! show-ref-dialog? false)
                              (reset! ref-input ""))}
              "Fertig"]]])
         (when @show-disclaimer?
           [modal {:on-close #(reset! show-disclaimer? false)}
            [payment-instructions pay-info "confirm-message"]
            [:div.confirm-actions
             [:button.button.is-primary
              {:on-click #(reset! show-disclaimer? false)}
              "Verstanden"]]])]))))

(defn- staleness-banner
  "Members never see this: they cannot fix a backup, so it would be noise to almost everyone who
  saw it. An admin signs in most Dienstabende, which is soon enough."
  [{:keys [blocked? backlog days]}]
  [:div.sync-banner
   [:span.icon [:i.fas.fa-triangle-exclamation]]
   [:span
    (if blocked?
      "Sicherung angehalten — der Server hat ein Ereignis abgelehnt."
      (str "Sicherung seit " days " Tagen nicht möglich."))
    (str " " backlog " Ereignisse ausstehend.")]
   [:button.button.is-small
    {:on-click #(re-frame/dispatch [::events/navigate :settings])}
    "Einstellungen"]])

(defn overview-page []
  (let [staleness       (re-frame/subscribe [::sync-subs/staleness])
        current-user    (re-frame/subscribe [::app-subs/current-user])
        balance         (re-frame/subscribe [::app-subs/current-user-balance])
        active-tab      (re-frame/subscribe [::item-subs/active-tab])
        items-by-type         (re-frame/subscribe [::item-subs/items-by-type])
        inactive-items-by-type (re-frame/subscribe [::item-subs/inactive-items-by-type])
        cart-entries    (re-frame/subscribe [::item-subs/cart-entries])
        editing-item    (re-frame/subscribe [::item-subs/editing-item])
        can-manage?     (re-frame/subscribe [::item-subs/can-manage-items?])
        profile-open?   (re-frame/subscribe [::user-subs/profile-open?])
        pending-top-up  (re-frame/subscribe [::top-up-subs/pending-top-up])
        top-up-editing? (re-frame/subscribe [::top-up-subs/top-up-editing?])
        pending-rfid    (re-frame/subscribe [::auth-subs/pending-rfid])
        rfid-capture    (re-frame/subscribe [::auth-subs/rfid-capture])
        reminder        (re-frame/subscribe [::top-up-subs/balance-reminder])
        payment         (re-frame/subscribe [::top-up-subs/payment-instructions])
        drawer-open?    (r/atom false)]
    (fn []
      (let [user        @current-user
            bal         @balance
            tab         @active-tab
            admin?      (= :admin (:user/role user))
            stale       @staleness
            pending     @pending-rfid
            capture     @rfid-capture
            debt        @reminder]
        [:div.overview-layout
         [:div.main-content
          (when (and admin? stale)
            [staleness-banner stale])
          [:nav.top-nav
           [:div.top-nav-left
            [:div.top-nav-identity
             [:span.top-nav-name (:user/name user)]
             [:button.button.is-ghost.is-small
              {:on-click #(re-frame/dispatch [::user-events/open-profile])}
              [:span.icon.is-small [:i.fas.fa-pen]]]]
            [:button.button.is-light.is-small
             {:on-click #(re-frame/dispatch [::events/navigate :history])}
             [:span.icon.is-small [:i.fas.fa-history]]
             [:span "Verlauf"]]
            (when admin?
              [:div.top-nav-admin-actions
               [:button.button.is-light.is-small
                {:on-click #(re-frame/dispatch [::events/navigate :users])}
                [:span.icon.is-small [:i.fas.fa-users]]
                [:span "Nutzer"]]
               [:button.button.is-light.is-small
                {:on-click #(re-frame/dispatch [::events/navigate :top-ups])}
                [:span.icon.is-small [:i.fas.fa-coins]]
                [:span "Einzahlungen"]]
               [:button.button.is-light.is-small
                {:on-click #(re-frame/dispatch [::events/navigate :activity])}
                [:span.icon.is-small [:i.fas.fa-list]]
                [:span "Aktivität"]]
               [:button.button.is-light.is-small
                {:on-click #(re-frame/dispatch [::events/navigate :settings])}
                [:span.icon.is-small [:i.fas.fa-gear]]
                [:span "Einstellungen"]]])]]
          [:div.tab-bar
           [:button.tab
            {:class    (when (= tab :drink) "tab--active")
             :on-click #(re-frame/dispatch [::item-events/set-active-tab :drink])}
            "Getränke"]
           [:button.tab
            {:class    (when (= tab :food) "tab--active")
             :on-click #(re-frame/dispatch [::item-events/set-active-tab :food])}
            "Essen"]]
          [:div.item-grid
           (let [inactive (get @inactive-items-by-type tab [])]
             (concat
              (when @can-manage?
                [^{:key "new-item"}
                 [:button.item-card
                  {:on-click #(reset! drawer-open? true)
                   :style    {:background      "#4CAF50"
                              :border-color    "#4CAF50"
                              :color           "#fff"
                              :cursor          "pointer"
                              :justify-content "center"
                              :align-items     "center"}}
                  [:span.icon.is-large [:i.fas.fa-plus]]
                  [:span {:style {:font-size "0.9rem" :font-weight 600}} "Neu"]]])
              (for [item (get @items-by-type tab [])]
                ^{:key (:item/id item)} [item-card item])
              (when (and @can-manage? (seq inactive))
                (cons ^{:key "inactive-separator"}
                 [:div.item-grid-separator "Inaktiv"]
                      (for [item inactive]
                        ^{:key (:item/id item)} [item-card item])))))]]
         [session-pane bal @cart-entries @pending-top-up @top-up-editing? user]
         [drawer {:open?    @drawer-open?
                  :on-close #(reset! drawer-open? false)
                  :title    "Neues Essen/Trinken"}
          ;; mount fresh on open so the type seeds from the tab that was active when clicked
          (when @drawer-open?
            ^{:key tab} [new-item-form tab #(reset! drawer-open? false)])]
         [drawer {:open?    (some? @editing-item)
                  :on-close #(re-frame/dispatch [::item-events/close-edit])
                  :title    "Essen/Trinken bearbeiten"}
          (when @editing-item
            [edit-item-form @editing-item
             #(re-frame/dispatch [::item-events/close-edit])])]
         [drawer {:open?    @profile-open?
                  :on-close #(re-frame/dispatch [::user-events/close-profile])
                  :title    "Mein Profil"}
          (when @profile-open?
            [edit-user-form user :self
             #(re-frame/dispatch [::user-events/close-profile])])]
         (when debt
           [modal {:on-close #(re-frame/dispatch [::top-up-events/dismiss-balance-reminder])}
            [:p.confirm-message
             "Dein Guthaben ist im Minus: "
             [:strong {:style {:color "var(--color-primary)"}} (format-balance debt)]]
            [:p.confirm-message "Bitte überweise den offenen Betrag:"]
            [payment-instructions @payment "confirm-message"]
            [:div.confirm-actions
             [:button.button.is-primary
              {:on-click #(do (re-frame/dispatch [::top-up-events/dismiss-balance-reminder])
                              (re-frame/dispatch [::top-up-events/open-top-up-form]))}
              "Einzahlen"]
             [:button.button.is-light
              {:on-click #(re-frame/dispatch [::top-up-events/dismiss-balance-reminder])}
              "Später"]]])
         (when capture
           [modal {:on-close #(re-frame/dispatch [::auth-events/cancel-rfid-capture])}
            [:p.confirm-message
             (case capture
               :waiting        "Jetzt Chip an den Chip-Leser halten."
               :already-linked "Dieser Chip ist bereits mit deinem Konto verknüpft.")]
            [:div.confirm-actions
             [:button.button.is-light
              {:on-click #(re-frame/dispatch [::auth-events/cancel-rfid-capture])}
              (case capture
                :waiting        "Abbrechen"
                :already-linked "OK")]]])
         (when pending
           [modal {:on-close #(re-frame/dispatch [::auth-events/clear-pending-rfid])}
            [:p.confirm-message "Chip erkannt. Diesen Chip mit deinem Konto verknüpfen?"]
            [:div.confirm-actions
             [:button.button.is-primary
              {:on-click #(re-frame/dispatch [::user-events/user-link-rfid pending])}
              "Ja, verknüpfen"]
             [:button.button.is-light
              {:on-click #(re-frame/dispatch [::auth-events/clear-pending-rfid])}
              "Nein"]]])]))))
