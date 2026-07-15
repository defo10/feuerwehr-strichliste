(ns feuerwehr-strichliste.sync.transport
  "The IO boundary. A protocol so the flush state machine can be driven against a fake in tests,
  which is where the retry/halt logic actually gets exercised — Karma never touches a network."
  (:require
   ["@supabase/supabase-js" :refer [createClient]]
   [cljs.core.async :refer [chan put!]]))

(defprotocol PSyncTransport
  (sign-in!     [this email password] "→ chan of {:ok {:tenant-id id}} | {:error {:status s :message m}}")
  (push-events! [this rows]            "→ chan of {:ok true} | {:error {:status s :message m}}")
  (sign-out!    [this]                 "→ chan of {:ok true}"))

(defn- promise->chan [p ->result]
  (let [c (chan 1)]
    (.then p
           #(put! c (->result %))
           ;; a rejected promise is the network failing, not the server answering: no status,
           ;; which error-class reads as retryable
           #(put! c {:error {:status nil :message (.-message %)}}))
    c))

(defrecord SupabaseTransport [client]
  PSyncTransport
  ;; ^js is load-bearing, not decoration: without it Closure cannot infer the type under
  ;; :advanced and renames signInWithPassword to something the SDK has never heard of.
  (sign-in! [_ email password]
    (let [^js auth (.-auth client)]
      (promise->chan
       (.signInWithPassword auth #js {:email email :password password})
       (fn [res]
         (if-let [err (.-error res)]
           {:error {:status (.-status err) :message (.-message err)}}
           {:ok {:tenant-id (.. res -data -user -id)}})))))

  ;; An RPC and not .from("events").upsert(...): PostgREST's upsert requires the SELECT privilege,
  ;; and SELECT is precisely what a write-only tablet must not have. append_events is a security
  ;; definer function that does the ON CONFLICT DO NOTHING on our behalf and stamps tenant_id from
  ;; the JWT, so this client holds no table privileges at all.
  (push-events! [_ rows]
    (let [^js c client]
      (promise->chan
       (.rpc c "append_events" #js {:events (clj->js rows)})
       (fn [res]
         (if-let [err (.-error res)]
           {:error {:status (.-status res) :message (.-message err)}}
           {:ok true})))))

  (sign-out! [_]
    (let [^js auth (.-auth client)]
      (promise->chan (.signOut auth) (fn [_] {:ok true})))))

(defn create [url anon-key]
  (->SupabaseTransport (createClient url anon-key)))
