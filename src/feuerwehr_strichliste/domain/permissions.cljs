(ns feuerwehr-strichliste.domain.permissions)

(def ^:private capabilities
  {:kitchen #{:restock :manage-items}
   ;; :configure-sync is deliberately its own capability rather than folded into :manage-users —
   ;; "may add members" and "may point the Kasse's backup at a server I control" are not the
   ;; same claim, and :kitchen should hold neither.
   :admin   #{:manage-users :view-all-profiles :void-transaction :manage-items :confirm-top-ups
              :configure-sync}})

(defn- restricted? [capability]
  (some #(contains? % capability) (vals capabilities)))

(defn can? [role capability]
  (or (not (restricted? capability))
      (contains? (get capabilities role) capability)))

(def panel-capability
  "Panels that may only be activated by a role holding the given capability. Gate on the
  capability, not on (= :admin role) — the role→capability map above is where that question
  is already answered."
  {:users-panel    :manage-users
   :top-ups-panel  :confirm-top-ups
   :activity-panel :view-all-profiles
   :settings-panel :manage-users})

(defn can-view-panel? [role panel]
  (if-let [capability (panel-capability panel)]
    (can? role capability)
    true))
