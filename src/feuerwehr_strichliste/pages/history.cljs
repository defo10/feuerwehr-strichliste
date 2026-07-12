(ns feuerwehr-strichliste.pages.history
  (:require
   [re-frame.core :as re-frame]
   [feuerwehr-strichliste.events :as events]
   [feuerwehr-strichliste.subs :as app-subs]
   [feuerwehr-strichliste.ledger :as ledger]
   [feuerwehr-strichliste.item.views :refer [format-price]]))

(defn- format-timestamp [ts]
  (.toLocaleString (js/Date. ts) "de-DE"
                   #js {:weekday "long"
                        :day     "numeric"
                        :month   "long"
                        :year    "numeric"
                        :hour    "2-digit"
                        :minute  "2-digit"}))

(def ^:private th-style {:font-weight 500
                         :color       "var(--color-on-surface-muted)"
                         :font-size   "0.75rem"
                         :padding     "0 0 0.3rem 0"
                         :white-space "nowrap"})

(defn- format-net [cents]
  (cond
    (pos? cents) (str "+ " (format-price cents))
    (neg? cents) (str "- " (format-price (- cents)))
    :else        (format-price cents)))

(defn- net-color [cents]
  (cond
    (pos? cents) "#22863a"
    (neg? cents) "var(--color-on-surface)"
    :else        "var(--color-on-surface-muted)"))

;; net balance impact of a session group of ledger entries: top-ups add, orders subtract.
;; cancelled top-ups and voided checkouts had their balance effect reversed, so they count as 0.
(defn session-net [ledgers]
  (reduce + 0 (map ledger/net-amount ledgers)))

(defn- top-up-row [top-up]
  (let [cancelled? (:ledger/reversed? top-up)
        reviewer   (:ledger/reviewer top-up)
        amount     (:ledger/amount top-up)]
    [:tr {:style {:border-top "1px solid var(--color-outline)"
                  :color      (if cancelled? "var(--color-on-surface-muted)" (net-color amount))}}
     [:td {:colSpan 3 :style {:padding "0.3rem 0"}}
      [:span {:style (when cancelled? {:text-decoration "line-through"})} "Einzahlung"]
      (when cancelled?
        [:span {:style {:margin-left "0.5rem" :font-size "0.75rem"}}
         (str "storniert" (when reviewer (str " von " reviewer)))])]
     [:td {:style {:text-align "right" :padding "0.3rem 0 0.3rem 1rem"
                   :text-decoration (when cancelled? "line-through")}}
      (format-net amount)]]))

(defn session-card [owner-id ledgers]
  (let [checkout    (some #(when (= :checkout (:ledger/kind %)) %) ledgers)
        top-up      (some #(when (= :top-up (:ledger/kind %)) %) ledgers)
        ts          (:ledger/timestamp (first ledgers))
        creator     (some #(ledger/creator-of owner-id %) ledgers)
        entries     (:ledger/lines checkout)
        voided?     (:ledger/reversed? checkout)
        voided-by   (:ledger/reviewer checkout)
        net         (session-net ledgers)]
    [:div {:style {:background    "var(--color-surface)"
                   :border        "1px solid var(--color-outline)"
                   :border-radius "var(--radius)"
                   :box-shadow    "var(--shadow)"
                   :margin-bottom "1rem"
                   :padding       "1.25rem"}}
     [:div {:style {:display         "flex"
                    :justify-content "space-between"
                    :align-items     "baseline"
                    :margin-bottom   "0.75rem"
                    :padding-bottom  "0.5rem"
                    :border-bottom   "1px solid var(--color-outline)"}}
      [:span {:style {:font-size "0.875rem" :color "var(--color-on-surface-muted)"}}
       (format-timestamp ts)
       (when creator [:span {:style {:margin-left "0.4rem"}} (str "· via " creator)])]
      [:strong {:style {:color (net-color net)}} (format-net net)]]
     (if checkout
       [:table {:style {:width "100%" :border-collapse "collapse" :font-size "0.875rem"
                        :color (when voided? "var(--color-on-surface-muted)")}}
        (when voided?
          [:caption {:style {:text-align "left" :font-size "0.75rem"
                             :padding "0 0 0.3rem 0" :color "var(--color-on-surface-muted)"}}
           (str "storniert" (when voided-by (str " von " voided-by)))])
        [:thead
         [:tr
          [:th {:style (assoc th-style :text-align "left")} "Artikel"]
          [:th {:style (assoc th-style :text-align "right" :padding-left "1rem")} "Menge"]
          [:th {:style (assoc th-style :text-align "right" :padding-left "1rem")} "Preis/Stk."]
          [:th {:style (assoc th-style :text-align "right" :padding-left "1rem")} "Gesamt"]]]
        [:tbody
         (let [strike (when voided? "line-through")]
           (for [{:keys [item-id name quantity unit-price total]} entries]
             ^{:key item-id}
             [:tr
              [:td {:style {:padding "0.2rem 0" :text-decoration strike}} name]
              [:td {:style {:text-align "right" :padding "0.2rem 0 0.2rem 1rem" :text-decoration strike}} quantity]
              [:td {:style {:text-align "right" :padding "0.2rem 0 0.2rem 1rem" :text-decoration strike}} (format-price unit-price)]
              [:td {:style {:text-align "right" :padding "0.2rem 0 0.2rem 1rem" :text-decoration strike}}
               (format-price total)]]))
         (when top-up [top-up-row top-up])]]
       (let [cancelled? (:ledger/reversed? top-up)
             reviewer   (:ledger/reviewer top-up)
             amount     (:ledger/amount top-up)]
         [:div {:style {:display "flex" :justify-content "space-between" :font-size "0.875rem"}}
          [:span
           [:span {:style (when cancelled? {:text-decoration "line-through"})} "Einzahlung"]
           (when cancelled?
             [:span {:style {:margin-left "0.5rem" :font-size "0.75rem" :color "var(--color-on-surface-muted)"}}
              (str "storniert" (when reviewer (str " von " reviewer)))])]
          [:strong {:style {:color (if cancelled? "var(--color-on-surface-muted)" (net-color amount))
                            :text-decoration (when cancelled? "line-through")}}
           (format-net amount)]]))]))

(defn history-page []
  (let [sessions     (re-frame/subscribe [::app-subs/current-user-ledger])
        current-user (re-frame/subscribe [::app-subs/current-user])]
    (fn []
      (let [owner-id (:user/id @current-user)]
        [:<>
         [:nav.top-nav
          [:button.button.is-ghost
           {:on-click #(re-frame/dispatch [::events/navigate :overview])}
           [:span.icon [:i.fas.fa-arrow-left]]
           [:span "Zurück"]]
          [:span.top-nav-name {:style {:position  "absolute"
                                       :left      "50%"
                                       :transform "translateX(-50%)"}} "Verlauf"]]
         [:div {:style {:padding "1.5rem"}}
          (if (empty? @sessions)
            [:p {:style {:color "var(--color-on-surface-muted)"}} "Noch keine Aktivität"]
            (doall
             (for [group @sessions]
               ^{:key (:ledger/timestamp (first group))}
               [session-card owner-id group])))]]))))
