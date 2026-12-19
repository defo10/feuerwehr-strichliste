(ns feuerwehr-strichliste.auth.chip-digest
  "Turns a scanned chip number into a value that can be looked up directly.

  Chips are also stored as bcrypt hashes, which can only be compared one by one, at ~70–300 ms a
  comparison: a scan used to take seconds once enough members had chips. A digest is an
  HMAC-SHA256 of the chip number, computed with a key that is generated on this tablet and never
  leaves it — it is not in any event, so not in the backup. A leaked backup therefore cannot be
  used to recover chip numbers; the price is that a restored tablet has a new key, and each member
  falls back to the bcrypt check once (see `auth.chip`).

  A digest reads `<key-id>:<64 hex digits>`, so a digest from another key is recognisable."
  (:require [cljs.core.async :refer [go <!]]
            [cljs.core.async.interop :refer-macros [<p!]]
            [clojure.string :as str]
            [konserve.core :as k]))

;; {:key-id "8 hex digits" :crypto-key CryptoKey}, nil until init! has finished
(defonce ^:private loaded-key (atom nil))

(defn- subtle []
  ;; absent outside a secure context (plain http on the LAN); callers then fall back to bcrypt
  (some-> js/globalThis .-crypto .-subtle))

(defn- random-hex [n-bytes]
  (->> (js/crypto.getRandomValues (js/Uint8Array. n-bytes))
       (map #(.padStart (.toString % 16) 2 "0"))
       str/join))

(defn- hex->bytes [hex]
  (js/Uint8Array. (map #(js/parseInt (str/join %) 16) (partition 2 hex))))

(defn- bytes->hex [buffer]
  (->> (js/Uint8Array. buffer)
       (map #(.padStart (.toString % 16) 2 "0"))
       str/join))

(defn init!
  "Loads this tablet's key from konserve, creating it on first launch."
  [store]
  (go
    (try
      (when (subtle)
        (let [stored (<! (k/get-in store [:auth :chip-key]))
              {:keys [key-id key]} (if (and (map? stored) (:key stored))
                                     stored
                                     (let [fresh {:key-id (random-hex 4) :key (random-hex 32)}]
                                       (<! (k/assoc-in store [:auth :chip-key] fresh))
                                       fresh))
              crypto-key (<p! (.importKey (subtle) "raw" (hex->bytes key)
                                          #js {:name "HMAC" :hash "SHA-256"} false #js ["sign"]))]
          (reset! loaded-key {:key-id key-id :crypto-key crypto-key})))
      (catch :default e
        ;; without a key every scan takes the bcrypt path: slow, but correct
        (js/console.error "chip key unavailable" e)))))

(defn digest
  "A promise of the chip's digest, or of nil if the key is not available (yet)."
  [chip]
  (if-let [{:keys [key-id crypto-key]} @loaded-key]
    (-> (.sign (subtle) "HMAC" crypto-key (.encode (js/TextEncoder.) chip))
        (.then #(str key-id ":" (bytes->hex %)))
        (.catch (constantly nil)))
    (js/Promise.resolve nil)))

(defn forget!
  "Drops the loaded key. For tests."
  []
  (reset! loaded-key nil))
