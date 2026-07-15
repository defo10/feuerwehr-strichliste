(ns feuerwehr-strichliste.components.drawer
  (:require [reagent.core :as r]))

;; Ref-count open drawers so the background scroll-lock survives one drawer
;; closing while another opens (users page mounts several drawers at once).
(defonce ^:private lock-count (atom 0))

(defn- apply-lock! [delta]
  (let [n (swap! lock-count #(max 0 (+ % delta)))]
    (.toggle (.-classList js/document.body) "scroll-locked" (pos? n))))

(defn drawer [_ _]
  (let [touch-start (r/atom nil)
        held?       (atom false)
        reconcile!  (fn [open?]
                      (cond
                        (and open? (not @held?)) (do (reset! held? true)  (apply-lock! 1))
                        (and (not open?) @held?) (do (reset! held? false) (apply-lock! -1))))]
    (r/create-class
     {:component-did-mount    (fn [this] (reconcile! (:open? (r/props this))))
      :component-did-update   (fn [this _] (reconcile! (:open? (r/props this))))
      :component-will-unmount (fn [_] (when @held? (reset! held? false) (apply-lock! -1)))

      :reagent-render
      (fn [{:keys [open? on-close title]} child]
        [:div.drawer-overlay
         {:class    (when open? "open")
          :on-click on-close}
         [:div.drawer
          {:class          (when open? "open")
           :on-click       #(.stopPropagation %)
           :on-touch-start #(reset! touch-start (.. % -touches (item 0) -clientX))
           :on-touch-end   (fn [e]
                             (when-let [start @touch-start]
                               (let [dx (- (.. e -changedTouches (item 0) -clientX) start)]
                                 (when (> dx 80) (on-close))))
                             (reset! touch-start nil))}
          [:div.drawer-header
           [:h2.drawer-title title]
           [:button.drawer-close {:on-click on-close}
            [:span.icon [:i.fas.fa-xmark]]]]
          [:div.drawer-body child]]])})))
