(ns feuerwehr-strichliste.user.views
  (:require [reagent.core :as r]
            [re-frame.core :as re-frame]
            [clojure.string :as str]
            [feuerwehr-strichliste.user.events :as events]
            [feuerwehr-strichliste.auth.events :as auth-events]))

(def role-labels
  {:member "Mitglied" :kitchen "Küche" :admin "Admin" :guest "Gast"})

(def status-labels
  {:active "Aktiv" :inactive "Inaktiv"})

(defn user-card [user]
  [:div.user-list-item
   {:on-click #(re-frame/dispatch [::auth-events/select-user user])}
   (:user/name user)])

;;
;; Shared form
;;

(defn- valid-pin? [pin]
  ;; blank is legal wherever the PIN is not the only field: on create it means the user picks
  ;; their own PIN on first sign-in, on an admin edit it means "leave the existing PIN alone"
  (or (str/blank? pin) (re-matches #"\d{4}" pin)))

(defn- valid?
  "In :self the PIN is the only editable field, so a blank one means there is nothing to save.
  Requiring it keeps the member from submitting an update that changes nothing yet still lands
  in the event log and, from there, in the backup."
  [{:keys [name pin]} fields]
  (if (= fields :self)
    (some? (re-matches #"\d{4}" (or pin "")))
    (and (not (str/blank? name))
         (valid-pin? pin))))

(defn- user-form [{:keys [initial fields mode submit-label on-submit]}]
  (let [form (r/atom (merge {:name "" :role :member :status :active :pin ""}
                            initial))]
    (fn [{:keys [fields mode submit-label on-submit]}]
      (let [f @form]
        [:form.drawer-form {:on-submit #(.preventDefault %)}

         ;; Renaming needs :manage-users, so in :self the name is shown and not edited. The
         ;; hint is there because a field that silently turns into text reads as a bug; it also
         ;; tells the member who to ask.
         (if (= fields :self)
           [:div.form-field
            [:label "Name"]
            [:span.form-static (:name f)]
            [:span.optional-hint "Kann nur von einem Admin geändert werden."]]
           [:div.form-field
            [:label "Name"]
            [:input.input {:type        "text"
                           :placeholder "z.B. Alex Bauer"
                           :value       (:name f)
                           :on-change   #(swap! form assoc :name (.. % -target -value))}]])

         (when (= fields :admin)
           [:div.form-field
            [:label "Rolle"]
            [:div.select.is-fullwidth
             [:select {:value     (name (:role f))
                       :on-change #(swap! form assoc :role (keyword (.. % -target -value)))}
              (for [[k label] role-labels]
                ^{:key k} [:option {:value (name k)} label])]]])

         (when (= fields :admin)
           [:div.form-field
            [:label "Status"]
            [:div.select.is-fullwidth
             [:select {:value     (name (:status f))
                       :on-change #(swap! form assoc :status (keyword (.. % -target -value)))}
              (for [[k label] status-labels]
                ^{:key k} [:option {:value (name k)} label])]]])

         [:div.form-field
          [:label (cond
                    (= mode :create)
                    [:<> "PIN" [:span.optional-hint " (4 Ziffern, leer lassen = beim ersten Anmelden setzen)"]]

                    ;; in :self the PIN is the only editable field, so blank is not "unchanged",
                    ;; it is "nothing to save" — and the submit button stays disabled
                    (= fields :self)
                    [:<> "Neuer PIN" [:span.optional-hint " (4 Ziffern)"]]

                    :else
                    [:<> "Neuer PIN" [:span.optional-hint " (4 Ziffern, leer lassen = unverändert)"]])]
          [:input.input {:type        "password"
                         :input-mode  "numeric"
                         :placeholder "••••"
                         :max-length  4
                         :value       (:pin f)
                         :on-change   (fn [e]
                                        (let [v (str/replace (.. e -target -value) #"\D" "")]
                                          (when (<= (count v) 4)
                                            (swap! form assoc :pin v))))}]]

         [:div.form-actions
          [:button.button.is-primary.is-fullwidth
           {:type     "submit"
            :disabled (not (valid? f fields))
            :on-click (fn [e]
                        (.preventDefault e)
                        (on-submit f))}
           submit-label]]]))))

(defn new-user-form [on-close]
  [user-form {:mode         :create
              :fields       :admin
              :submit-label "Hinzufügen"
              :on-submit    (fn [{:keys [name role pin]}]
                              (re-frame/dispatch [::events/user-create {:name name :role role :pin pin}])
                              (on-close))}])

(defn edit-user-form
  "`fields` is :admin (name, role and status editable) or :self (PIN only).

  In :self only the PIN is sent. The name, role and status are displayed but never submitted, so
  the handler keeps the stored values — and a form left open while an admin edits the same user
  cannot write stale ones back."
  [user fields on-close]
  [:<>
   [user-form {:initial      {:name   (:user/name user)
                             :role   (:user/role user)
                             :status (:user/status user)}
              :mode         :edit
              :fields       fields
              :submit-label "Speichern"
              :on-submit    (fn [{:keys [name role status pin]}]
                              (re-frame/dispatch
                               [::events/user-update
                                (if (= fields :self)
                                  {:id (:user/id user) :pin pin}
                                  {:id     (:user/id user)
                                   :name   name
                                   :role   role
                                   :status status
                                   :pin    pin})])
                              (on-close))}]
   ;; a chip reader types like a keyboard, so a scan while the PIN field has focus lands in it;
   ;; this button closes the drawer before asking for the chip, leaving no field to type into
   (when (= fields :self)
     [:div.form-field
      [:label "Chip"]
      [:button.button.is-light.is-fullwidth
       {:type     "button"
        :on-click (fn []
                    (on-close)
                    (re-frame/dispatch [::auth-events/start-rfid-capture]))}
       [:span.icon.is-small [:i.fas.fa-id-card]]
       [:span "Neuen Chip einlesen"]]])])
