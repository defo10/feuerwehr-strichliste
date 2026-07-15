(ns feuerwehr-strichliste.sync.codec
  "Domain event ⇄ JSON-ready data, for the Supabase replica.

  Deliberately *not* clj->js. Its keyword handling turns :user/created into \"created\" — the
  namespace is dropped silently, no exception, and every event in the archive is quietly wrong.
  The whole backup rests on this pair of functions, so they are explicit and property-tested.

  The output is a plain CLJS map with string keys and JSON-safe values; the JS boundary is
  crossed in the transport, where no keyword can survive to be mangled.")

;; the only fields whose *values* are keywords. Everything else is a string, an int, a boolean,
;; or (for :checkout/entries) a vector of maps with unqualified keys.
(def ^:private keyword-valued
  #{:event/type :user/role :user/status :item/type :history/status :history/type})

(defn- key->str [k]
  (if-let [ns (namespace k)]
    (str ns "/" (name k))
    (name k)))

(defn event->json [event]
  (reduce-kv
   (fn [m k v]
     (assoc m (key->str k)
            (cond
              (keyword? v)    (key->str v)
              (sequential? v) (mapv #(update-keys % key->str) v)
              :else           v)))
   {}
   event))

(defn json->event [json]
  (reduce-kv
   (fn [m ks v]
     (let [k (keyword ks)]
       (assoc m k
              (cond
                (contains? keyword-valued k) (keyword v)
                (sequential? v)              (mapv #(update-keys % keyword) v)
                :else                        v))))
   {}
   json))
