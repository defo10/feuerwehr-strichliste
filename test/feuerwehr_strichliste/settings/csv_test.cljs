(ns feuerwehr-strichliste.settings.csv-test
  (:require [cljs.test :refer-macros [deftest testing is]]
            [feuerwehr-strichliste.settings.csv :as csv]))

(defn- parse
  ([text] (parse text #{}))
  ([text existing] (csv/parse text existing)))

(deftest happy-path
  (testing "header plus rows, negative amounts allowed"
    (let [{:keys [rows errors]} (parse "name,guthaben\nAlex Bauer,1250\nBerta Klein,0\nCarl Meier,-320\n")]
      (is (empty? errors))
      (is (= [{:name "Alex Bauer" :amount 1250}
              {:name "Berta Klein" :amount 0}
              {:name "Carl Meier" :amount -320}]
             rows)))))

(deftest tolerates-bom-and-trailing-newline
  (testing "Excel's BOM and a trailing newline are artifacts, not data"
    (let [{:keys [rows errors]} (parse "﻿name,guthaben\nAlex,1250\n")]
      (is (empty? errors))
      (is (= 1 (count rows))))))

(deftest quoted-fields
  (testing "a quoted field may contain the delimiter; the name is imported verbatim"
    (let [{:keys [rows errors]} (parse (str "name,guthaben\n"
                                            "\"Bauer, Alex\",0\n"
                                            "\"Klein, Berta\",1250\n"))]
      (is (empty? errors))
      (is (= [{:name "Bauer, Alex" :amount 0}
              {:name "Klein, Berta" :amount 1250}]
             rows))))
  (testing "a doubled quote inside a quoted field is one literal quote"
    (let [{:keys [rows errors]} (parse "name,guthaben\n\"Alex \"\"Ali\"\" Bauer\",0\n")]
      (is (empty? errors))
      (is (= [{:name "Alex \"Ali\" Bauer" :amount 0}] rows))))
  (testing "quoting is optional, and a quoted header is still the header"
    (let [{:keys [rows errors]} (parse "\"name\",\"guthaben\"\n\"Alex\",1250\nBerta,0\n")]
      (is (empty? errors))
      (is (= [{:name "Alex" :amount 1250}
              {:name "Berta" :amount 0}]
             rows))))
  (testing "names in a quoted field are still compared normalized"
    (let [{:keys [errors]} (parse "name,guthaben\n\"Bauer, Alex\",0\n\"bauer,   alex\",0\n")]
      (is (= [3] (map :line errors)))
      (is (re-find #"existiert bereits" (:message (first errors))))))
  (testing "an unterminated quote is reported, not guessed at"
    (let [{:keys [rows errors]} (parse "name,guthaben\n\"Bauer, Alex,0\n")]
      (is (empty? rows))
      (is (= [2] (map :line errors))))))

(deftest header-required
  (testing "a missing header is a single error and imports nothing"
    (let [{:keys [rows errors]} (parse "Alex,1250\nBerta,0\n")]
      (is (empty? rows))
      (is (= 1 (count errors)))
      (is (= 1 (:line (first errors)))))))

(deftest strict-rejections
  (testing "each malformed row is reported on its own 1-based line"
    (let [{:keys [errors]} (parse (str "name,guthaben\n"
                                       "Alex,\n"          ; 2 empty amount
                                       "Berta,12,50\n"    ; 3 decimal → three columns
                                       "Carl,abc\n"       ; 4 not an integer
                                       ",500\n"           ; 5 blank name
                                       "\n"               ; 6 blank line mid-file
                                       "Dora,1250\n"))]
      (is (= [2 3 4 5 6] (map :line errors)))
      (is (re-find #"Betrag ungültig" (:message (first errors))))
      (is (re-find #"zwei Spalten" (:message (second errors))))
      (is (re-find #"Name fehlt" (:message (nth errors 3)))))))

(deftest collision-with-existing-user
  (testing "names are compared normalized: trimmed, case-folded, whitespace-collapsed"
    (let [{:keys [rows errors]} (parse "name,guthaben\n  alex   bauer ,1250\n"
                                       #{(csv/normalize-name "Alex Bauer")})]
      (is (empty? rows))
      (is (= 1 (count errors)))
      (is (re-find #"existiert bereits" (:message (first errors)))))))

(deftest duplicate-within-file
  (testing "the second occurrence is the error, not the first"
    (let [{:keys [errors]} (parse "name,guthaben\nAlex,1250\nAlex,0\n")]
      (is (= [3] (map :line errors))))))

(deftest all-or-nothing
  (testing "one bad row discards every good row"
    (let [{:keys [rows errors]} (parse "name,guthaben\nAlex,1250\nBerta,abc\nCarl,10\n")]
      (is (= 1 (count errors)))
      (is (empty? rows) "the good rows must not be importable"))))
