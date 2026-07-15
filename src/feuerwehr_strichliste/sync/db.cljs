(ns feuerwehr-strichliste.sync.db)

(def default-ui
  {:sync {:connected?      false
          :url             nil
          :email           nil
          :device-name     nil
          :state           :idle    ;; :idle | :syncing | :error | :blocked
          :last-success    nil
          :backlog         0
          :oldest-unsynced nil
          ;; bumped on every measurement, so the staleness sub recomputes even when the backlog
          ;; itself has not moved — otherwise a stuck queue would cross the 48h threshold with
          ;; no db change to wake the subscription
          :measured-at     nil
          :message         nil
          :connecting?     false
          :attempt         0}})
