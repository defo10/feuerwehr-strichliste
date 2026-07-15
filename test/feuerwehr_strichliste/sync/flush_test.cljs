(ns feuerwehr-strichliste.sync.flush-test
  (:require [cljs.test :refer-macros [deftest testing is async]]
            [cljs.core.async :refer [go <! chan put!]]
            [feuerwehr-strichliste.sync.flush :as flush]))

(defn- event [id] {:event/id id :event/type :cart/checked-out :event/timestamp "2026-07-13T20:00:00.000Z"})

(def ^:private log (mapv event ["a" "b" "c" "d"]))

;;; ─── what needs pushing ─────────────────────────────────────────────────────────────────

(deftest pending-after-a-nil-watermark-is-everything
  (testing "a fresh connection backfills the whole history — a backup that starts at the moment
            of connection silently produces wrong balances on restore"
    (is (= log (flush/pending-after log nil)))))

(deftest pending-after-a-known-watermark
  (is (= [(event "c") (event "d")] (flush/pending-after log "b")))
  (is (= [] (flush/pending-after log "d"))
      "watermark at the head of the log means nothing is pending"))

(deftest pending-after-an-unknown-watermark-is-everything
  (testing "a watermark not in the log means we cannot know what was replicated, so we re-push
            everything: the primary key makes duplicates free, and a gap is not recoverable"
    (is (= log (flush/pending-after log "does-not-exist")))))

;;; ─── what a failure means ───────────────────────────────────────────────────────────────

(deftest retryable-failures-fix-themselves
  (is (= :retryable (flush/error-class {:status nil})) "offline: no response at all")
  (is (= :retryable (flush/error-class {:status 0})))
  (is (= :retryable (flush/error-class {:status 503})))
  (is (= :retryable (flush/error-class {:status 401})) "expired JWT: the refresh makes the retry land"))

(deftest permanent-failures-do-not
  (is (= :permanent (flush/error-class {:status 400})) "the server understood us and said no")
  (is (= :permanent (flush/error-class {:status 403})) "RLS refusal: a misconfiguration, not a blip")
  (is (= :permanent (flush/error-class {:status 422}))))

(deftest backoff-grows-then-caps
  (is (= 60000 (flush/backoff-for 0)))
  (is (= 300000 (flush/backoff-for 1)))
  (is (= 3600000 (flush/backoff-for 3)))
  (is (= 3600000 (flush/backoff-for 99)) "capped, not unbounded"))

;;; ─── staleness ──────────────────────────────────────────────────────────────────────────

(def ^:private now (.getTime (js/Date. "2026-07-13T12:00:00.000Z")))

(defn- hours-ago [h]
  (.toISOString (js/Date. (- now (* h 60 60 1000)))))

(deftest an-idle-tablet-is-never-stale
  (testing "a tablet can sit untouched all summer. A rule based on time-since-last-sync would nag
            the whole time and train admins to ignore the banner"
    (is (false? (flush/stale? {:connected? true :state :idle :backlog 0
                               :oldest-unsynced nil :last-success (hours-ago 5000)}
                              now)))))

(deftest a-stuck-backlog-goes-stale-after-48h
  (is (false? (flush/stale? {:connected? true :state :error :backlog 47
                             :oldest-unsynced (hours-ago 47)}
                            now))
      "a bad evening's wifi is not yet an emergency")
  (is (true? (flush/stale? {:connected? true :state :error :backlog 47
                            :oldest-unsynced (hours-ago 49)}
                           now))
      "an evening's takings unreplicated for two days is"))

(deftest blocked-is-stale-immediately
  (testing "a halted queue never resolves itself, so there is nothing to wait for"
    (is (true? (flush/stale? {:connected? true :state :blocked :backlog 1
                              :oldest-unsynced (hours-ago 1)}
                             now)))))

(deftest a-disconnected-tablet-never-nags
  (is (false? (flush/stale? {:connected? false :state :blocked :backlog 900
                             :oldest-unsynced (hours-ago 500)}
                            now))))

;;; ─── the chunk loop, against fakes ──────────────────────────────────────────────────────

(defn- fake-store
  "Records what was pushed and what watermarks were saved. `fail-on` is a predicate on the chunk;
  when it matches, the push fails with the given error instead."
  [& {:keys [fail-on error]}]
  (let [pushed     (atom [])
        watermarks (atom [])]
    {:pushed     pushed
     :watermarks watermarks
     :push!      (fn [chunk]
                   (let [c (chan 1)]
                     (if (and fail-on (fail-on chunk))
                       (put! c {:error error})
                       (do (swap! pushed into chunk)
                           (put! c {:ok true})))
                     c))
     :save-watermark! (fn [id]
                        (let [c (chan 1)]
                          (swap! watermarks conj id)
                          (put! c {:ok true})
                          c))}))

(deftest pushes-everything-in-order-and-advances-the-watermark
  (async done
         (let [{:keys [pushed watermarks] :as store} (fake-store)]
           (go
             (let [res (<! (flush/run-flush! (assoc store :pending log)))]
               (is (= {:ok true} res))
               (is (= log @pushed) "in log order")
               (is (= ["d"] @watermarks) "one chunk, so one watermark write")
               (done))))))

(deftest chunks-a-backfill-and-advances-per-chunk
  (async done
         (let [big   (mapv (comp event str) (range 1200))
               {:keys [pushed watermarks] :as store} (fake-store)]
           (go
             (let [res (<! (flush/run-flush! (assoc store :pending big)))]
               (is (= {:ok true} res))
               (is (= 1200 (count @pushed)))
               (is (= ["499" "999" "1199"] @watermarks)
                   "the watermark advances after each chunk that lands, so a crash mid-backfill
                    resumes rather than starting over")
               (done))))))

(deftest a-failed-chunk-halts-and-keeps-the-earlier-watermark
  (async done
         (let [big   (mapv (comp event str) (range 1200))
               ;; the second chunk fails
               {:keys [pushed watermarks] :as store}
               (fake-store :fail-on #(= "500" (:event/id (first %)))
                           :error {:status 503 :message "down"})]
           (go
             (let [res (<! (flush/run-flush! (assoc store :pending big)))]
               (is (= {:error {:status 503 :message "down"}} res))
               (is (= 500 (count @pushed)) "nothing past the failure is pushed")
               (is (= ["499"] @watermarks)
                   "chunk 1's watermark survives, so the retry resumes at 500")
               (done))))))

(deftest an-empty-backlog-is-a-no-op
  (async done
         (let [{:keys [pushed watermarks] :as store} (fake-store)]
           (go
             (let [res (<! (flush/run-flush! (assoc store :pending [])))]
               (is (= {:ok true} res))
               (is (empty? @pushed))
               (is (empty? @watermarks) "no pending events means no watermark write")
               (done))))))
