(ns feuerwehr-strichliste.components.error-overlay
  (:require [re-frame.core :as re-frame]
            [feuerwehr-strichliste.subs :as subs]))

(defn error-overlay []
  (let [error (re-frame/subscribe [::subs/error])]
    (when @error
      [:div.modal.is-active
       [:div.modal-background]
       [:div.modal-card
        [:header.modal-card-head
         [:p.modal-card-title "Fehler"]]
        [:section.modal-card-body
         [:p (:message @error)]]
        [:footer.modal-card-foot
         [:div.buttons
          [:button.button.is-danger
           {:on-click #(.reload js/location)}
           "Neu laden"]
          [:button.button
           {:on-click #(re-frame/dispatch [:error/dismiss])}
           "Schließen"]]]]])))

(defn persist-failure-overlay
  "Blocks the whole app once a write to the tablet's storage has failed. There is no way to close
  it: everything entered from here on would be lost too. Reloading starts again from what was
  saved, so the hint tells members to fetch someone rather than reload it themselves."
  []
  (let [failure (re-frame/subscribe [::subs/persist-failure])]
    (fn []
      (when-let [message @failure]
        [:div.modal.is-active
         [:div.modal-background]
         [:div.modal-card
          [:header.modal-card-head.has-background-danger
           [:p.modal-card-title.has-text-white "Speichern nicht möglich"]]
          [:section.modal-card-body
           [:p.has-text-weight-bold
            "Die letzte Eingabe konnte nicht gespeichert werden. Bitte die Strichliste nicht "
            "weiter benutzen und Maik oder Daniel informieren."]
           [:p.optional-hint {:style {:margin-top "1rem"}} (str "Technische Details: " message)]]
          [:footer.modal-card-foot
           [:button.button
            {:on-click #(.reload js/location)}
            "Neu laden (nur Maik oder Daniel)"]]]]))))
