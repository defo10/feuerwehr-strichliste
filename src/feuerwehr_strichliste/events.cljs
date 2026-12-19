(ns feuerwehr-strichliste.events
  (:require
   [re-frame.core :as re-frame]
   [feuerwehr-strichliste.db :as db]
   [feuerwehr-strichliste.domain.permissions :as permissions]
   [feuerwehr-strichliste.domain.snapshot-tail :as snapshot-tail]
   [day8.re-frame.tracing :refer-macros [fn-traced]]))

(re-frame/reg-event-db
 ::initialize-empty-db
 (fn-traced [_ _]
            db/empty-db))

(re-frame/reg-event-db
 ::initialize-from-storage
 (fn-traced [_ [_ {:keys [snapshot tail]}]]
            (assoc db/empty-db :snapshot (snapshot-tail/restore snapshot tail))))

(re-frame/reg-event-fx
 ::load-activity-log
 (fn-traced [_ _]
            {:load-activity-log! nil}))

(re-frame/reg-event-db
 :activity-log/loaded
 (fn-traced [db [_ event-log]]
            (assoc-in db [:ui :activity-log] event-log)))

(re-frame/reg-event-fx
 ::navigate
 (fn-traced [_ [_ handler]]
            {:navigate handler}))

(re-frame/reg-event-fx
 ::set-active-panel
 (fn-traced [{:keys [db]} [_ active-panel]]
            ;; a typed URL must not open an admin page. The command handlers behind those pages
            ;; check permissions themselves — this only keeps the UI from ever rendering.
            (let [role (get-in db [:snapshot :users (get-in db [:ui :current-user-id]) :user/role])]
              (if (permissions/can-view-panel? role active-panel)
                (cond-> {:db (assoc db :active-panel active-panel)}
                  ;; between two users: the one moment a large write disturbs nobody
                  (= :home-panel active-panel) (assoc :checkpoint-snapshot! nil))
                {:navigate :home}))))

(re-frame/reg-event-db
 :error
 (fn-traced [db [_ type message]]
            (assoc-in db [:ui :error] {:type type :message message})))

;; Not an :error: an error can be dismissed and overwritten by the next one, and this must stay on
;; screen until someone who can fix the tablet has seen it.
(re-frame/reg-event-db
 :persist/failed
 (fn-traced [db [_ message]]
            (assoc-in db [:ui :persist-failure] (or message "unbekannter Fehler"))))

(re-frame/reg-event-db
 :error/dismiss
 (fn-traced [db _]
            (assoc-in db [:ui :error] nil)))

