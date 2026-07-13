(ns feuerwehr-strichliste.domain.permissions)

(def ^:private capabilities
  {:kitchen #{:restock :manage-items}
   :admin   #{:manage-users :view-all-profiles :void-transaction :manage-items :confirm-top-ups}})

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
