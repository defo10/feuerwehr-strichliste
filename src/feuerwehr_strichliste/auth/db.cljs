(ns feuerwehr-strichliste.auth.db)

(def default-ui
  {:current-user-id nil
   :pin             {:user-id nil :digits "" :error nil :success false}
   :pin-setup       {:digits ""}})

(defn pin-setup-required?
  "A signed-in user without a PIN must choose one before doing anything else. Guests are
  exempt: a pinless guest account is a shared one-tap account and stays pinless."
  [user]
  (and (some? user)
       (nil? (:user/pin-hash user))
       (not= :guest (:user/role user))))
