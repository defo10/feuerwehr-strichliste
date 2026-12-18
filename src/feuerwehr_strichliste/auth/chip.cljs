(ns feuerwehr-strichliste.auth.chip
  "Which user a scanned chip belongs to. Pure: the scan arrives with its digest already computed
  (`auth.chip-digest`), or with nil when no key was available.

  The digest is the fast path, one map lookup. bcrypt is the fallback for users whose digest is
  missing or was made with another tablet's key — before their first chip sign-in after the
  digest was introduced, or after a restore. Each fallback match records a current digest, so the
  set of fallback candidates only shrinks."
  (:require ["bcryptjs" :as bcrypt]))

(defn digest-key-id [digest]
  (some-> digest (subs 0 (.indexOf digest ":"))))

(defn- current-digest?
  "Whether the user's stored digest was made with the same key as `digest`."
  [user digest]
  (and digest
       (:user/rfid-digest user)
       (= (digest-key-id digest) (digest-key-id (:user/rfid-digest user)))))

(defn find-by-digest [users digest]
  (when digest
    (first (filter #(= digest (:user/rfid-digest %)) users))))

(defn fallback-candidates
  "Users with a chip whose digest cannot answer for it, so only bcrypt can."
  [users digest]
  (filterv #(and (:user/rfid-hash %) (not (current-digest? % digest))) users))

(defn find-by-bcrypt [candidates chip]
  (first (filter #(bcrypt/compareSync chip (:user/rfid-hash %)) candidates)))

(defn owns-chip?
  "Whether `chip` is the user's linked chip — by digest where it can answer, by bcrypt otherwise."
  [user chip digest]
  (cond
    (not (:user/rfid-hash user)) false
    (current-digest? user digest) (= digest (:user/rfid-digest user))
    :else (bcrypt/compareSync chip (:user/rfid-hash user))))
