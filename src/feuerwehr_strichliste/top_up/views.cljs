(ns feuerwehr-strichliste.top-up.views
  (:require [reagent.core :as r]
            [re-frame.core :as re-frame]
            [feuerwehr-strichliste.top-up.events :as events]))

(defn payment-instructions
  "Renders the admin-configured payment instructions (free text, newlines preserved). `class` is the
  wrapping paragraph's class so the same content fits both the inline hint and the disclaimer modal."
  [text class]
  [:p {:class class :style {:white-space "pre-line"}}
   (if (seq text) text "Keine Zahlungsinformationen hinterlegt.")])

(defn- format-cents [cents]
  (str (quot cents 100) "," (let [r (mod cents 100)] (if (< r 10) (str "0" r) r))))

;; signed euro string for an input value, e.g. -250 → "-2,50", 300 → "3,00"
(defn- cents->str [cents]
  (str (when (neg? cents) "-") (format-cents (abs cents))))

;; the tablet numeric keypad has no decimal separator, so an amount is built digit by digit as
;; cents (typing "50" → 0,50 €), the same convention as the price inputs. Sign is preserved so
;; the ± button (which negates the diff) lets an admin reduce a balance.
(defn- append-digit [signed d]
  (let [mag (+ (* (abs signed) 10) d)]
    (if (< mag 1000000)
      (if (neg? signed) (- mag) mag)
      signed)))

(defn- drop-digit [signed]
  (let [mag (quot (abs signed) 10)]
    (if (neg? signed) (- mag) mag)))

(defn- amount-input [cur on-set]
  [:div.price-wrapper
   [:input.price-input
    {:type            "text"
     :input-mode      "numeric"
     :value           (cents->str cur)
     :on-change       identity
     :on-before-input (fn [e]
                        (.preventDefault e)
                        (when-let [ch (.-data e)]
                          (when (re-matches #"\d" ch)
                            (on-set (append-digit cur (js/parseInt ch 10))))))
     :on-key-down     (fn [e]
                        (when (= "Backspace" (.-key e))
                          (.preventDefault e)
                          (on-set (drop-digit cur))))}]
   [:span.price-currency "€"]])

;; Two dependent inputs over one canonical value — the diff in cents (may be negative):
;;   Einzahlung = cents            Guthaben neu = balance + cents
;; Editing either recomputes the other.
(defn admin-top-up-form [{:keys [user on-close]}]
  (let [cents (r/atom 0)]
    (fn [{:keys [user on-close]}]
      (let [balance (:user/balance user)
            c       @cents]
        [:form.drawer-form {:on-submit #(.preventDefault %)}
         [:div.form-field
          [:label (str "Einzahlung für " (:user/name user))]
          [:div {:style {:display "flex" :gap "0.5rem" :align-items "center"}}
           [amount-input c #(reset! cents %)]
           [:button.button.is-light
            {:type "button" :on-click #(swap! cents -)}
            "±"]]]
         [:div.form-field
          [:label "Guthaben neu"]
          [amount-input (+ balance c) #(reset! cents (- % balance))]]
         [:div.form-actions
          [:button.button.is-primary.is-fullwidth
           {:type     "submit"
            :disabled (zero? c)
            :on-click (fn [e]
                        (.preventDefault e)
                        (re-frame/dispatch [::events/admin-top-up
                                            {:user-id (:user/id user)
                                             :amount  c}])
                        (on-close))}
           "Einzahlen"]
          [:button.button.is-light.is-fullwidth
           {:type     "button"
            :on-click on-close}
           "Abbrechen"]]]))))

(defn top-up-form [{:keys [current-user on-close on-staged initial-amount]}]
  (let [form (r/atom {:user-id (:user/id current-user) :amount (or initial-amount 0)})]
    (fn [{:keys [on-close on-staged]}]
      (let [f @form]
        [:form.drawer-form {:on-submit #(.preventDefault %)}

         [:div.form-field
          [:label "Betrag"]
          [:div.price-wrapper
           [:input.price-input
            {:type            "text"
             :input-mode      "numeric"
             :value           (format-cents (:amount f))
             :on-change       identity
             :on-before-input (fn [e]
                                (.preventDefault e)
                                (when-let [d (.-data e)]
                                  (when (re-matches #"\d" d)
                                    (swap! form update :amount
                                           (fn [c]
                                             (let [n (+ (* c 10) (js/parseInt d))]
                                               (if (< n 1000000) n c)))))))
             :on-key-down     (fn [e]
                                (when (= "Backspace" (.-key e))
                                  (.preventDefault e)
                                  (swap! form update :amount #(quot % 10))))}]
           [:span.price-currency "€"]]]

         [:div.form-actions
          [:button.button.is-primary.is-fullwidth
           {:type     "submit"
            :disabled (zero? (:amount f))
            :on-click (fn [e]
                        (.preventDefault e)
                        (re-frame/dispatch [::events/stage-top-up
                                            {:user-id (:user-id f)
                                             :amount  (:amount f)}])
                        (on-close)
                        (when on-staged (on-staged)))}
           "Einzahlung vormerken"]
          [:button.button.is-light.is-fullwidth
           {:type     "button"
            :on-click on-close}
           "Abbrechen"]]]))))
