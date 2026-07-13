(ns feuerwehr-strichliste.auth.views
  (:require [re-frame.core :as re-frame]
            [feuerwehr-strichliste.auth.events :as events]
            [feuerwehr-strichliste.auth.subs :as subs]))

(defn- pin-dots [digits error]
  [:div.pin-dots {:class (when error "shaking")}
   (for [i (range 4)]
     ^{:key i} [:div.pin-dot {:class (when (< i (count digits)) "filled")}])])

(defn- keypad [on-digit on-backspace]
  [:div.pin-keypad
   (for [n (range 1 10)]
     ^{:key n} [:button.pin-key {:on-click #(on-digit (str n))} n])
   [:div.pin-key-spacer]
   [:button.pin-key {:on-click #(on-digit "0")} "0"]
   [:button.pin-key {:on-click on-backspace}
    [:span.icon [:i.fas.fa-delete-left]]]])

(defn pin-modal [{:keys [digits error]}]
  (let [user @(re-frame/subscribe [::subs/pin-user])]
    [:div.pin-modal-overlay
     {:on-click #(re-frame/dispatch [::events/close-pin-modal])}
     [:div.pin-modal
      {:on-click #(.stopPropagation %)}
      [:button.pin-modal-close {:on-click #(re-frame/dispatch [::events/close-pin-modal])}
       [:span.icon [:i.fas.fa-xmark]]]
      [:h2.pin-modal-title (:user/name user)]
      [pin-dots digits error]
      [:p.pin-error (or error " ")]
      [keypad #(re-frame/dispatch [::events/pin-digit %])
       #(re-frame/dispatch [::events/pin-backspace])]]]))

(defn pin-setup-modal
  "Blocking first-login PIN setup. No ✕ and an inert overlay: the only way out is Abbrechen,
  which signs the user out again, so a stray tap cannot discard a half-entered PIN."
  []
  (let [user   @(re-frame/subscribe [::subs/pin-setup-user])
        digits @(re-frame/subscribe [::subs/pin-setup-digits])]
    (when user
      [:div.pin-modal-overlay
       [:div.pin-modal {:style {:padding-top "1.5rem"}}
        [:h2.pin-modal-title "PIN festlegen"]
        [:p.pin-modal-subtitle (:user/name user)]
        [pin-dots digits nil]
        [keypad #(re-frame/dispatch [::events/pin-setup-digit %])
         #(re-frame/dispatch [::events/pin-setup-backspace])]
        [:div.pin-modal-actions
         [:button.button.is-fullwidth
          {:on-click #(re-frame/dispatch [::events/sign-out])}
          "Abbrechen"]]]])))
