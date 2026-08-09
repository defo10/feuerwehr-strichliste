(ns feuerwehr-strichliste.item.views
  (:require [reagent.core :as r]
            [re-frame.core :as re-frame]
            [feuerwehr-strichliste.item.events :as events]
            [feuerwehr-strichliste.item.subs :as subs]
            [feuerwehr-strichliste.components.modal :refer [modal]]
            [clojure.string :as str]))

(defn format-price [cents]
  (let [c (abs cents)]
    (str (when (neg? cents) "-")
         (quot c 100) "," (let [r (mod c 100)] (if (< r 10) (str "0" r) r)) " €")))

(defn format-price-grouped
  "format-price with thousands separators, for sums. Individual prices stay ungrouped: four-digit
  figures only turn up once balances are added together."
  [cents]
  (let [c     (abs cents)
        euros (str/replace (str (quot c 100)) #"\B(?=(\d{3})+$)" ".")
        rest  (mod c 100)]
    (str (when (neg? cents) "−")
         euros "," (if (< rest 10) (str "0" rest) rest) " €")))

;;
;; Item card
;;

(defn item-card [{:item/keys [id] :as item}]
  (let [qty-sub     (re-frame/subscribe [::subs/cart-qty id])
        image-sub   (re-frame/subscribe [::subs/item-image-url id])
        can-manage? (re-frame/subscribe [::subs/can-manage-items?])]
    (fn [{:item/keys [id name price stock status] :as item}]
      (let [qty        @qty-sub
            image-url  @image-sub
            manage?    @can-manage?
            inactive?  (= :inactive status)
            selected?  (pos? qty)
            ;; stock is drink-only and visible only to kitchen/admin; it no longer gates ordering
            show-stock? (and manage? (some? stock))]
        [:div.item-card {:class (str (when selected? "item-card--selected ")
                                     (when inactive? "item-card--inactive "))}
         (when manage?
           [:div.item-card-actions
            [:button.item-card-edit
             {:on-click #(re-frame/dispatch [::events/edit-item item])}
             [:span.icon.is-small [:i.fas.fa-pencil]]]])
         (when inactive?
           [:span.item-card-badge "Inaktiv"])
         (when image-url
           [:img.item-card-image {:src image-url :alt name}])
         [:div.item-card-header
          [:span.item-card-name name]
          [:span.item-card-meta
           (if show-stock?
             (str (format-price price) " / " stock " übrig")
             (format-price price))]]
         [:div.item-card-controls
          [:button.item-card-btn
           {:disabled (or inactive? (zero? qty))
            :on-click #(re-frame/dispatch [::events/decrement id])}
           "−"]
          [:span.item-card-qty (str qty)]
          [:button.item-card-btn
           {:disabled inactive?
            :on-click #(re-frame/dispatch [::events/increment id])}
           "+"]]]))))

;;
;; Item form (shared between new and edit)
;;

(defn- format-cents [cents]
  (str (quot cents 100) "," (let [r (mod cents 100)] (if (< r 10) (str "0" r) r))))

(defn- valid? [{:item/keys [name price]}]
  (and (not (str/blank? name))
       (pos? price)))

;; the Vorrat input holds a raw string mid-edit ("", "-") to allow typing negatives;
;; coerce back to an int on submit.
(defn- coerce-stock [v]
  (if (int? v)
    v
    (let [n (js/parseInt v 10)]
      (if (js/isNaN n) 0 n))))

(defn- compress-image! [file form]
  (let [tmp-url (js/URL.createObjectURL file)
        img     (js/Image.)]
    (set! (.-onload img)
          (fn []
            (let [max-size 800
                  w        (.-naturalWidth img)
                  h        (.-naturalHeight img)
                  scale    (min 1 (/ max-size (max w h)))
                  tw       (js/Math.round (* w scale))
                  th       (js/Math.round (* h scale))
                  canvas   (.createElement js/document "canvas")]
              (set! (.-width canvas) tw)
              (set! (.-height canvas) th)
              (.drawImage (.getContext canvas "2d") img 0 0 tw th)
              (js/URL.revokeObjectURL tmp-url)
              (.toBlob canvas
                       (fn [blob]
                         (when-let [old (:image-preview @form)]
                           (js/URL.revokeObjectURL old))
                         (swap! form assoc
                                :image         blob
                                :image-preview (js/URL.createObjectURL blob)))
                       "image/jpeg"
                       0.85))))
    (set! (.-src img) tmp-url)))

(defn- item-form [{:keys [initial existing-image-url submit-label on-submit]}]
  (let [form (r/atom (merge {:item/type :drink :item/name "" :item/price 0 :item/stock 0}
                            ;; new-item seeds :item/type from the active tab; edit seeds from the item
                            (select-keys initial [:item/type :item/name :item/price :item/stock])))]
    (fn [{:keys [existing-image-url submit-label on-submit]}]
      (let [f @form]
        [:form.drawer-form {:on-submit #(.preventDefault %)}

         [:div.form-field
          [:label "Typ"]
          [:div.type-picker
           (for [[value label] [[:drink "Trinken"] [:food "Essen"]]]
             ^{:key value}
             [:label.type-option {:class (when (= (:item/type f) value) "selected")}
              [:input {:type      "radio"
                       :name      "type"
                       :value     value
                       :checked   (= (:item/type f) value)
                       :on-change #(swap! form assoc :item/type (keyword value))}]
              label])]]

         [:div.form-field
          [:label "Name"]
          [:input.input {:type        "text"
                         :placeholder "z.B. Apfelsaft"
                         :value       (:item/name f)
                         :on-change   #(swap! form assoc :item/name (.. % -target -value))}]]

         [:div.form-field
          [:label
           "Bild "
           [:span.optional-hint "(optional)"]]
          [:input.optional-input {:type      "file"
                                  :accept    "image/*"
                                  :capture   "environment"
                                  :on-change #(when-let [file (-> % .-target .-files (aget 0))]
                                                (compress-image! file form))}]
          (when-let [url (or (:image-preview f) existing-image-url)]
            [:img.image-preview {:src url :alt "Vorschau"}])]

         [:div.form-field
          [:label "Preis pro Einheit"]
          [:div.price-wrapper
           [:input.price-input
            {:type            "text"
             :input-mode      "numeric"
             :value           (format-cents (:item/price f))
             :on-change       identity
             :on-before-input (fn [e]
                                (.preventDefault e)
                                (when-let [d (.-data e)]
                                  (when (re-matches #"\d" d)
                                    (swap! form update :item/price
                                           (fn [c]
                                             (let [n (+ (* c 10) (js/parseInt d))]
                                               (if (< n 1000000) n c)))))))
             :on-key-down     (fn [e]
                                (when (= "Backspace" (.-key e))
                                  (.preventDefault e)
                                  (swap! form update :item/price #(quot % 10))))}]
           [:span.price-currency "€"]]]

         ;; stock is drink-only
         (when (= (:item/type f) :drink)
           [:div.form-field
            [:label "Vorrat"]
            [:input.input
             {:type       "number"
              :input-mode  "numeric"
              :value      (str (:item/stock f))
              :on-change  #(swap! form assoc :item/stock (.. % -target -value))}]])

         [:div.form-actions
          [:button.button.is-primary.is-fullwidth
           {:type     "submit"
            :disabled (not (valid? f))
            :on-click (fn [e]
                        (.preventDefault e)
                        (on-submit (merge {:item/type  (:item/type f)
                                           :item/name  (:item/name f)
                                           :item/price (:item/price f)
                                           :image      (:image f)}
                                          (when (= (:item/type f) :drink)
                                            {:item/stock (coerce-stock (:item/stock f))}))))}
           submit-label]]]))))

(defn checkout-form [{:keys [user items on-close]}]
  (let [qtys (r/atom {})]
    (fn [{:keys [user items on-close]}]
      (let [qs      @qtys
            entries (->> items
                         (keep (fn [{:item/keys [id price]}]
                                 (when (pos? (get qs id 0))
                                   {:item-id    id
                                    :quantity   (get qs id)
                                    :unit-price price})))
                         vec)
            total   (reduce (fn [s {:keys [quantity unit-price]}] (+ s (* quantity unit-price)))
                            0 entries)]
        [:form.drawer-form {:on-submit #(.preventDefault %)}
         [:p.is-size-7.has-text-grey {:style {:margin-bottom "0.75rem"}}
          (str "Einkauf für " (:user/name user))]
         (for [{:item/keys [id name price]} items]
           ^{:key id}
           [:div {:style {:display "flex" :flex-direction "row" :align-items "center" :gap "0.5rem"
                          :padding "0.375rem 0" :border-bottom "1px solid var(--color-outline)"}}
            [:span {:style {:flex 1}} name]
            [:span.is-size-7.has-text-grey (format-price price)]
            [:div.buttons.has-addons {:style {:margin 0}}
             [:button.button.is-small
              {:type     "button"
               :disabled (zero? (get qs id 0))
               :on-click #(swap! qtys update id (fn [q] (max 0 (dec (or q 0)))))}
              "−"]
             [:span.button.is-small.is-static
              {:style {:min-width "2.5rem" :justify-content "center"}}
              (str (get qs id 0))]
             [:button.button.is-small
              {:type     "button"
               :on-click #(swap! qtys update id (fn [q] (inc (or q 0))))}
              "+"]]])
         [:div {:style {:display "flex" :justify-content "space-between" :align-items "center"
                        :padding-top "0.5rem" :font-weight 700}}
          [:span "Summe"]
          [:span (format-price total)]]
         [:div.form-actions
          [:button.button.is-primary.is-fullwidth
           {:type     "submit"
            :disabled (empty? entries)
            :on-click (fn [e]
                        (.preventDefault e)
                        (re-frame/dispatch [::events/admin-checkout
                                            {:user-id (:user/id user)
                                             :entries entries}])
                        (on-close))}
           "Buchen"]
          [:button.button.is-light.is-fullwidth
           {:type     "button"
            :on-click on-close}
           "Abbrechen"]]]))))

(defn new-item-form [default-type on-close]
  [item-form {:initial      {:item/type default-type}
              :submit-label "Hinzufügen"
              :on-submit    (fn [data]
                              (re-frame/dispatch [::events/item-create data])
                              (on-close))}])

(defn edit-item-form [item on-close]
  (let [image-sub     (re-frame/subscribe [::subs/item-image-url (:item/id item)])
        show-confirm? (r/atom false)]
    (fn [item on-close]
      (let [inactive? (= :inactive (:item/status item))]
        [:<>
         [item-form {:initial            (select-keys item [:item/type :item/name :item/price :item/stock])
                     :existing-image-url @image-sub
                     :submit-label       "Speichern"
                     :on-submit          (fn [data]
                                           (re-frame/dispatch [::events/item-update
                                                               (assoc data :item/id (:item/id item))])
                                           (on-close))}]
         [:div {:style {:padding "0 1.5rem 1.5rem"}}
          (if inactive?
            [:button.button.is-success.is-fullwidth
             {:type     "button"
              :on-click #(reset! show-confirm? true)}
             "Reaktivieren"]
            [:button.button.is-danger.is-light.is-fullwidth
             {:type     "button"
              :on-click #(reset! show-confirm? true)}
             "Löschen"])]
         (when @show-confirm?
           [modal {:on-close #(reset! show-confirm? false)}
            [:p.confirm-message
             (if inactive? "Artikel reaktivieren?" "Artikel wirklich löschen?")]
            [:div.confirm-actions
             [:button.button
              {:class    (if inactive? "is-success" "is-danger")
               :on-click #(do (if inactive?
                                (re-frame/dispatch [::events/item-reactivate (:item/id item)])
                                (re-frame/dispatch [::events/item-delete (:item/id item)]))
                              (reset! show-confirm? false)
                              (on-close))}
              (if inactive? "Reaktivieren" "Löschen")]
             [:button.button.is-light
              {:on-click #(reset! show-confirm? false)}
              "Abbrechen"]]])]))))
