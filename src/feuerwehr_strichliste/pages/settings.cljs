(ns feuerwehr-strichliste.pages.settings
  (:require
   [re-frame.core :as re-frame]
   [feuerwehr-strichliste.events :as events]
   [feuerwehr-strichliste.settings.events :as settings-events]
   [feuerwehr-strichliste.settings.subs :as settings-subs]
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

(defn settings-page []
  (let [import-state  (re-frame/subscribe [::settings-subs/import-state])
        summary       (re-frame/subscribe [::settings-subs/import-summary])
        import-result (re-frame/subscribe [::settings-subs/import-result])]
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
               "Abbrechen"]]])]]))))
