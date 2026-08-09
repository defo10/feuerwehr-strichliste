(ns feuerwehr-strichliste.device.events
  (:require
   [re-frame.core :as re-frame]
   [konserve.core :as k]
   [cljs.core.async :refer [go <!]]
   [feuerwehr-strichliste.domain.storage :as storage]
   [feuerwehr-strichliste.device.db :as device-db]
   [day8.re-frame.tracing :refer-macros [fn-traced]]))

(defonce ^:private save-timer (atom nil))

;; The value reaches the layout as a custom property rather than as inline styles, so a rule opts
;; in by mentioning var(--right-inset) — see .page and .alphabet-bar--inset. Nothing has to
;; subscribe, and extending the inset to another page is a change to that page's rule alone.
(re-frame/reg-fx
 :device/apply-inset!
 (fn [px]
   (.setProperty (.-style (.-documentElement js/document)) "--right-inset" (str px "px"))))

(re-frame/reg-fx
 :device/load!
 (fn [_]
   (go
     (let [cfg (<! (k/get-in @storage/store device-db/store-key))]
       (re-frame/dispatch [::loaded (device-db/clamp-inset (:right-inset cfg))])))))

;; dragging a slider produces a write per pixel; the layout follows every one of them, storage
;; only the last
(re-frame/reg-fx
 :device/save-debounced!
 (fn [cfg]
   (some-> @save-timer js/clearTimeout)
   (reset! save-timer
           (js/setTimeout
            (fn []
              (go (<! (k/assoc-in @storage/store device-db/store-key cfg))))
            500))))

(re-frame/reg-event-fx
 ::init
 (fn-traced [_ _]
            {:device/load! nil}))

(re-frame/reg-event-fx
 ::loaded
 (fn-traced [{:keys [db]} [_ right-inset]]
            {:db                  (assoc-in db [:ui :device :right-inset] right-inset)
             :device/apply-inset! right-inset}))

(re-frame/reg-event-fx
 ::set-right-inset
 (fn-traced [{:keys [db]} [_ value]]
            (let [px (device-db/clamp-inset value)]
              {:db                     (assoc-in db [:ui :device :right-inset] px)
               :device/apply-inset!    px
               :device/save-debounced! {:right-inset px}})))
