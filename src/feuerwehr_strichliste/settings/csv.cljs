(ns feuerwehr-strichliste.settings.csv
  "Pure CSV parsing for the user import. No re-frame, no IO.

  The dialect is deliberately strict: comma-delimited, a required `name,guthaben` header, and
  an amount that is a plain integer number of cents (1250 = 12,50 €). Nothing is guessed — a
  file that does not match is reported line by line and imported not at all.

  Fields may be double-quoted per RFC4180, so a name may contain the delimiter (`\"Bauer, Alex\"`).
  Quoted names are imported verbatim; the quoting is how the file escapes a comma, not part of
  the name, and no attempt is made to reorder `Lastname, Firstname` into anything else."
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

(defn- unquote-field
  "A raw field → its value. A field wrapped in double quotes yields its contents verbatim, with
  a doubled quote standing for one literal quote; anything else is taken as-is, trimmed."
  [raw]
  (let [field (str/trim raw)]
    (if (and (<= 2 (count field))
             (str/starts-with? field "\"")
             (str/ends-with? field "\""))
      (-> field (subs 1 (dec (count field))) (str/replace "\"\"" "\""))
      field)))

(defn- split-fields
  "line → vector of fields, splitting on commas that are outside double quotes, so a quoted name
  may itself contain the delimiter. An unterminated quote swallows the rest of the line — it
  surfaces as the wrong column count rather than as a guess at what was meant."
  [line]
  (loop [i 0, start 0, quoted? false, fields []]
    (if (= i (count line))
      (conj fields (unquote-field (subs line start)))
      (let [c (nth line i)]
        (cond
          ;; a doubled quote toggles twice, so it nets out to still-inside — which is what it means
          (= c \") (recur (inc i) start (not quoted?) fields)
          (and (= c \,) (not quoted?)) (recur (inc i) (inc i) false
                                              (conj fields (unquote-field (subs line start i))))
          :else (recur (inc i) start quoted? fields))))))

(defn- header? [line]
  (= ["name" "guthaben"]
     (mapv str/lower-case (split-fields line))))

(defn- parse-line
  "line → {:name s :amount cents} or {:error msg}. `seen` is the set of normalized names already
  taken, by an existing user or by an earlier row of this same file."
  [line seen]
  (let [fields (split-fields line)]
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
