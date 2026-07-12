(ns feuerwehr-strichliste.schema.app
  (:require
   [feuerwehr-strichliste.schema.domain :as domain]
   [feuerwehr-strichliste.schema.ui :as ui]))

(def AppDb
  [:map
   [:snapshot     domain/Snapshot]
   [:ui           ui/Ui]
   [:active-panel {:optional true} keyword?]])
