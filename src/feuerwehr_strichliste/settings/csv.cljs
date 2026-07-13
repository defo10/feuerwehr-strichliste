(ns feuerwehr-strichliste.settings.csv
  "Pure CSV parsing for the user import. No re-frame, no IO.

  The dialect is deliberately strict: comma-delimited, a required `name,guthaben` header, and
  an amount that is a plain integer number of cents (1250 = 12,50 €). Nothing is guessed — a
  file that does not match is reported line by line and imported not at all."
  (:require [clojure.string :as str]))

(def ^:private bom "﻿")

(defn normalize-name
  "The key names are compared by. Trims, case-folds and collapses internal whitespace, so
  \"alex  bauer \" and \"Alex Bauer\" are the same person."
  [name]
  (-> name str/trim str/lower-case (str/replace #"\s+" " ")))

(defn- parse-amount [field]
  (when (re-matches #"-?\d+" field)
    (js/parseInt field 10)))

(defn- header? [line]
  (= ["name" "guthaben"]
     (mapv #(-> % str/trim str/lower-case) (str/split line #"," -1))))

(defn- parse-line
  "line → {:name s :amount cents} or {:error msg}. `seen` is the set of normalized names already
  taken, by an existing user or by an earlier row of this same file."
  [line seen]
  (let [fields (mapv str/trim (str/split line #"," -1))]
    (cond
      (not= 2 (count fields))
      {:error (str "Zeile muss genau zwei Spalten haben, hat " (count fields))}

      :else
      (let [[name amount-field] fields
            amount              (parse-amount amount-field)]
        (cond
          (str/blank? name)
          {:error "Name fehlt"}

          (nil? amount)
          {:error (str "Betrag ungültig: „" amount-field "“ (Cent als ganze Zahl, z.B. 1250)")}

          (contains? seen (normalize-name name))
          {:error (str "Name „" name "“ existiert bereits")}

          :else
          {:name name :amount amount})))))

(defn parse
  "csv-text + the set of normalized names already in use → {:rows [...] :errors [...]}.

  All-or-nothing: :rows is empty whenever :errors is non-empty, so a caller cannot accidentally
  import the good half of a broken file."
  [text existing-names]
  (let [lines (-> (or text "")
                  (str/replace (re-pattern (str "^" bom)) "")
                  ;; a single trailing newline is an artifact of every editor, not a row
                  (str/replace #"\n$" "")
                  (str/split #"\r?\n" -1))]
    (if-not (header? (first lines))
      {:rows [] :errors [{:line 1 :message "Kopfzeile „name,guthaben“ fehlt"}]}
      (let [{:keys [rows errors]}
            (reduce
             (fn [acc [idx line]]
               (let [result (parse-line line (:seen acc))]
                 (if-let [error (:error result)]
                   (update acc :errors conj {:line idx :message error})
                   (-> acc
                       (update :rows conj result)
                       (update :seen conj (normalize-name (:name result)))))))
             {:rows [] :errors [] :seen (set existing-names)}
             ;; 1-based line numbers as the admin sees them in their editor; the header is line 1
             (map-indexed (fn [i line] [(+ i 2) line]) (rest lines)))]
        {:rows   (if (seq errors) [] rows)
         :errors errors}))))
