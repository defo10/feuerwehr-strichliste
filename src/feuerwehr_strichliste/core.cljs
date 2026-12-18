(ns feuerwehr-strichliste.core
  (:require
   [reagent.dom :as rdom]
   [re-frame.core :as re-frame]
   [bidi.bidi :as bidi]
   [pushy.core :as pushy]
   [feuerwehr-strichliste.db :as db]
   [feuerwehr-strichliste.events :as events]
   [feuerwehr-strichliste.subs :as subs]
   [feuerwehr-strichliste.config :as config]
   [feuerwehr-strichliste.styles :as styles]
   [feuerwehr-strichliste.domain.storage :as storage]
   [feuerwehr-strichliste.domain.event-log :as event-log]
   [feuerwehr-strichliste.domain.effects]
   [feuerwehr-strichliste.item.events :as item-events]
   [feuerwehr-strichliste.components.error-overlay :refer [error-overlay persist-failure-overlay]]
   [feuerwehr-strichliste.auth.views :refer [pin-setup-modal]]
   [feuerwehr-strichliste.pages.home :refer [home-page]]
   [feuerwehr-strichliste.pages.overview :refer [overview-page]]
   [feuerwehr-strichliste.pages.users :refer [users-page]]
   [feuerwehr-strichliste.pages.top-ups :refer [top-ups-page]]
   [feuerwehr-strichliste.pages.history :refer [history-page]]
   [feuerwehr-strichliste.pages.activity :refer [activity-page]]
   [feuerwehr-strichliste.pages.settings :refer [settings-page]]
   [feuerwehr-strichliste.settings.events]
   [feuerwehr-strichliste.settings.subs]
   [feuerwehr-strichliste.sync.events :as sync-events]
   [feuerwehr-strichliste.sync.subs]
   [feuerwehr-strichliste.device.events :as device-events]
   [feuerwehr-strichliste.device.subs]
   [feuerwehr-strichliste.top-up.events]
   [feuerwehr-strichliste.top-up.subs]
   [feuerwehr-strichliste.auth.rfid-listener :as rfid-listener]
   [feuerwehr-strichliste.auth.chip-digest :as chip-digest]))

(defmulti panels identity)
(defmethod panels :default [] [:div "No panel found for this route."])
(defmethod panels :home-panel [] [home-page])
(defmethod panels :overview-panel [] [overview-page])
(defmethod panels :users-panel [] [users-page])
(defmethod panels :top-ups-panel [] [top-ups-page])
(defmethod panels :history-panel [] [history-page])
(defmethod panels :activity-panel [] [activity-page])
(defmethod panels :settings-panel [] [settings-page])

(def routes ["/" {""         :home
                  "overview" :overview
                  "users"    :users
                  "top-ups"  :top-ups
                  "history"  :history
                  "activity" :activity
                  "settings" :settings}])

(defn- parse [url]
  (bidi/match-route routes url))

(defn- dispatch-route [route]
  (re-frame/dispatch [::events/set-active-panel
                      (keyword (str (name (:handler route)) "-panel"))]))

(defonce history
  (pushy/pushy dispatch-route parse))

(re-frame/reg-fx
 :navigate
 (fn [handler]
   (pushy/set-token! history (bidi/path-for routes handler))))

(defn main-panel []
  (let [active-panel (re-frame/subscribe [::subs/active-panel])]
    [:<>
     (panels @active-panel)
     ;; rendered above every panel, not inside one: the user is signed in, so routing is live
     ;; and a panel-owned modal would be escapable by navigating away
     [pin-setup-modal]
     [error-overlay]
     ;; last, so it sits above everything else, the error overlay included
     [persist-failure-overlay]]))

(defn dev-setup []
  (when config/debug?
    (println "dev mode")
    (re-frame/reg-global-interceptor db/check-schema-interceptor)))

(defn ^:dev/after-load mount-root []
  (styles/inject!)
  (re-frame/clear-subscription-cache!)
  (let [root-el (.getElementById js/document "app")]
    (rdom/unmount-component-at-node root-el)
    (rdom/render [main-panel] root-el)))

(defn init []
  ;; dev-setup and initialize-empty-db must run before pushy/start! so the schema
  ;; interceptor always sees a valid db shape when the first route event fires.
  (dev-setup)
  (re-frame/dispatch-sync [::events/initialize-empty-db])
  (pushy/start! history)
  (rfid-listener/mount!)
  (storage/init!
   (fn [stored]
     (re-frame/dispatch-sync (if stored
                               [::events/initialize-from-storage stored]
                               [::events/initialize-empty-db]))
     (re-frame/dispatch [::events/navigate :home])
     (re-frame/dispatch [::item-events/load-images])
     ;; read the log into memory now, in the background, so the first flush and the first visit
     ;; to the activity page find it ready
     (event-log/events @storage/store)
     (chip-digest/init! @storage/store)
     ;; after storage is ready — sync and the display settings read their config out of konserve
     (re-frame/dispatch [:sync/init])
     (re-frame/dispatch [::device-events/init])
     (sync-events/mount!)
     (mount-root))))