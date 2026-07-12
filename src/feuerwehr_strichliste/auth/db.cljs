(ns feuerwehr-strichliste.auth.db)

(def default-ui
  {:current-user-id nil
   :pin             {:user-id nil :digits "" :error nil :success false}})
