(ns feuerwehr-strichliste.pages.settings
  (:require
   [reagent.core :as r]
   [re-frame.core :as re-frame]
   [feuerwehr-strichliste.events :as events]
   [feuerwehr-strichliste.settings.events :as settings-events]
   [feuerwehr-strichliste.settings.subs :as settings-subs]
   [feuerwehr-strichliste.sync.subs :as sync-subs]
   [feuerwehr-strichliste.device.db :as device-db]
   [feuerwehr-strichliste.device.events :as device-events]
   [feuerwehr-strichliste.device.subs :as device-subs]
   [feuerwehr-strichliste.top-up.subs :as top-up-subs]
   [feuerwehr-strichliste.util :as util]
   [feuerwehr-strichliste.item.views :refer [format-price]]))

(defn- error-list [filename errors]
  [:div
   [:p.import-status.import-status--error
    (str filename " · " (count errors) " Fehler · nichts importiert")]
   [:table.table.is-fullwidth
    [:tbody
     (for [{:keys [line message]} errors]
       ^{:key line}
       [:tr
        [:td.has-text-grey {:style {:width "6rem"}} (str "Zeile " line)]
        [:td message]])]]])

(defn- preview-table [rows]
  [:table.table.is-fullwidth
   [:tbody
    (for [[idx {:keys [name amount]}] (map-indexed vector rows)]
      ^{:key idx}
      [:tr
       [:td name]
       [:td.has-text-right (format-price amount)]])]])

(def ^:private state-labels
  {:idle    "Verbunden"
   :syncing "Sichert…"
   :error   "Verbindungsfehler — nächster Versuch läuft"
   :blocked "Sicherung angehalten"})

(defn- connect-form []
  (let [form (r/atom {:email "" :password "" :device-name ""})]
    (fn [{:keys [connecting? message]}]
      (let [{:keys [email password device-name]} @form
            complete? (every? seq [email password device-name])
            field     (fn [k label type]
                        [:div.field
                         [:label.label.is-small label]
                         [:input.input
                          {:type      type
                           :value     (get @form k)
                           :on-change #(swap! form assoc k (.. % -target -value))}]])]
        [:div
         [:p.has-text-grey
          "Nicht verbunden. Ereignisse werden nur auf diesem Gerät gespeichert."]
         [:div {:style {:max-width "28rem" :margin "1rem 0"}}
          (field :email "E-Mail" "email")
          (field :password "Passwort" "password")
          (field :device-name "Gerätename" "text")]
         (when message
           [:p.import-status.import-status--error message])
         [:button.button.is-primary
          {:disabled (or connecting? (not complete?))
           :on-click #(re-frame/dispatch [:sync/connect @form])}
          (if connecting? "Verbinde…" "Verbinden")]]))))

(defn- connection-status [{:keys [state device-name email last-success backlog message]}]
  [:div
   [:p {:style {:margin-bottom "0.75rem"}}
    [:span.has-text-weight-semibold (state-labels state)]
    (str " · " device-name " · " email)]
   [:table.table.is-fullwidth
    [:tbody
     [:tr
      [:td.has-text-grey {:style {:width "12rem"}} "Letzte Sicherung"]
      [:td (if last-success (util/format-date last-success) "—")]]
     [:tr
      [:td.has-text-grey "Ausstehend"]
      [:td (str backlog " Ereignisse")]]]]
   (when (and message (#{:error :blocked} state))
     [:p.import-status.import-status--error message])
   [:div.form-actions
    [:button.button.is-primary
     {:disabled (= state :syncing)
      :on-click #(re-frame/dispatch [:sync/flush])}
     "Jetzt sichern"]
    [:button.button.is-light
     {:style    {:margin-left "0.5rem"}
      :on-click #(when (js/confirm
                        "Verbindung trennen? Ereignisse werden dann nicht mehr gesichert.")
                   (re-frame/dispatch [:sync/disconnect]))}
     "Verbindung trennen"]]])

(defn- payment-card [instructions]
  ;; `text` seeds from the persisted value at mount; `saved?` shows a one-shot confirmation that
  ;; clears the moment the admin edits again. The parent passes the latest persisted `instructions`
  ;; on every render, so `changed?` (and thus the save button) tracks it without a remount.
  (let [text   (r/atom (or instructions ""))
        saved? (r/atom false)]
    (fn [instructions]
      (let [changed? (not= @text (or instructions ""))]
        [:div {:style {:margin-top "2.5rem"}}
         [:h2.page-title "Zahlungsdaten"]
         [:p.has-text-grey
          "Wird Mitgliedern beim Aufladen angezeigt (z.B. IBAN, PayPal). Zeilenumbrüche bleiben erhalten."]
         [:div {:style {:max-width "28rem" :margin "1rem 0"}}
          [:textarea.textarea
           {:rows        5
            :value       @text
            :placeholder "Bitte den Betrag überweisen auf:\nDE.. .... .... ....\noder per PayPal an: kasse@example.com"
            :on-change   #(do (reset! text (.. % -target -value))
                              (reset! saved? false))}]]
         [:button.button.is-primary
          {:disabled (not changed?)
           :on-click #(do (re-frame/dispatch [::settings-events/set-payment {:instructions @text}])
                          (reset! saved? true))}
          "Speichern"]
         (when @saved?
           [:p.import-status.import-status--success {:style {:margin-top "0.5rem"}} "Gespeichert"])]))))

(defn- display-card [_inset]
  ;; `visible?` and `fading?` are two flags rather than one so the band can animate out after the
  ;; drag instead of vanishing: fading? starts the transition, visible? removes the element once
  ;; it has finished.
  (let [visible? (r/atom false)
        fading?  (r/atom false)
        timer    (atom nil)
        show!    (fn []
                   (some-> @timer js/clearTimeout)
                   (reset! fading? false)
                   (reset! visible? true))
        hide!    (fn []
                   (reset! fading? true)
                   (reset! timer (js/setTimeout #(reset! visible? false) 400)))]
    (fn [inset]
      [:div {:style {:margin-top "2.5rem"}}
       [:h2.page-title "Anzeige"]
       [:p.has-text-grey
        "Rand rechts freihalten, wenn Rahmen oder Halterung den Bildschirm verdecken. "
        "Verschiebt zurzeit die Startseite und die Buchstabenleiste."]
       [:div {:style {:max-width "28rem" :margin "1rem 0"}}
        [:div.form-field
         [:label (str "Rechter Rand · " inset " px")]
         [:input.slider
          {:type            "range"
           :min             0
           :max             device-db/max-inset
           :value           inset
           :on-change       #(re-frame/dispatch [::device-events/set-right-inset
                                                 (.. % -target -value)])
           :on-pointer-down show!
           :on-pointer-up   hide!
           :on-focus        show!
           :on-blur         hide!}]]
        [:button.button.is-light.is-small
         {:disabled (zero? inset)
          :on-click #(re-frame/dispatch [::device-events/set-right-inset 0])}
         "Zurücksetzen"]]
       (when @visible?
         [:div.edge-ruler {:class (when @fading? "fading")}])])))

(defn- backup-card [sync]
  [:div {:style {:margin-top "2.5rem"}}
   [:h2.page-title "Sicherung"]
   (if (:connected? sync)
     [connection-status sync]
     [connect-form sync])])

(defn settings-page []
  (let [sync          (re-frame/subscribe [::sync-subs/sync])
        import-state  (re-frame/subscribe [::settings-subs/import-state])
        summary       (re-frame/subscribe [::settings-subs/import-summary])
        import-result (re-frame/subscribe [::settings-subs/import-result])
        payment       (re-frame/subscribe [::top-up-subs/payment-instructions])
        right-inset   (re-frame/subscribe [::device-subs/right-inset])]
    (fn []
      (let [{:keys [filename rows errors]} @import-state
            {:keys [total]
             n     :count}                 @summary
            result                         @import-result]
        [:div
         [:nav.top-nav
          [:button.button.is-ghost
           {:on-click #(re-frame/dispatch [::events/navigate :overview])}
           [:span.icon [:i.fas.fa-arrow-left]]
           [:span "Zurück"]]
          [:span.top-nav-name "Einstellungen"]]

         [:div {:style {:padding "1.5rem"}}
          [:h2.page-title "Nutzer importieren"]
          [:p.has-text-grey
           "CSV mit den Spalten " [:code "name,guthaben"] ". Guthaben in Cent als ganze Zahl "
           "(1250 = 12,50 €), negativ für Schulden. Importierte Nutzer legen ihre PIN beim "
           "ersten Anmelden selbst fest."]

          [:div {:style {:margin "1rem 0"}}
           [:input {:type      "file"
                    :accept    ".csv,text/csv"
                    :on-change (fn [e]
                                 (when-let [file (.. e -target -files (item 0))]
                                   (re-frame/dispatch [::settings-events/file-selected file]))
                                 ;; reset the input so picking the same file again re-parses it
                                 (set! (.. e -target -value) ""))}]]

          (when result
            [:p.import-status.import-status--success
             (str (:count result) " Nutzer angelegt")])

          (cond
            (seq errors)
            [error-list filename errors]

            (seq rows)
            [:div
             [:p.import-status
              (str n " Nutzer · Gesamtguthaben " (format-price total))]
             [preview-table rows]
             [:div.form-actions
              [:button.button.is-primary
               {:on-click #(re-frame/dispatch [::settings-events/import-users])}
               (str n " Nutzer anlegen")]
              [:button.button.is-light
               {:style    {:margin-left "0.5rem"}
                :on-click #(re-frame/dispatch [::settings-events/clear-import])}
               "Abbrechen"]]])

          [payment-card @payment]

          [display-card @right-inset]

          [backup-card @sync]]]))))
