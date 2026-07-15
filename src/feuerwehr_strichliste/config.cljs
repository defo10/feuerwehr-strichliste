(ns feuerwehr-strichliste.config)

(def debug?
  ^boolean goog.DEBUG)

;; Public Supabase project coordinates, baked into the build. The anon key grants nothing on its
;; own — RLS denies anon everything and a real sign-in is still required — so shipping it is safe,
;; and it spares an admin typing a ~200-char JWT on a tablet keyboard. The credentials that do
;; authorize appending (email/password) are never baked in; the admin still types those.
;;
;; Defaults are the local stack's well-known values, so `npm run watch` works against Docker with
;; no config. The release build overrides both in shadow-cljs.edn's :closure-defines.
(goog-define supabase-url "http://127.0.0.1:54321")
(goog-define supabase-anon-key "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZS1kZW1vIiwicm9sZSI6ImFub24iLCJleHAiOjE5ODM4MTI5OTZ9.CRXP1A7WOeoJeXxjNni43kdQwgnWNReilDMblYTn_I0")
