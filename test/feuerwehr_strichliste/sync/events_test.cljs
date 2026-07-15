(ns feuerwehr-strichliste.sync.events-test
  (:require [cljs.test :refer-macros [deftest testing is use-fixtures]]
            [re-frame.core :as re-frame]
            [re-frame.db :as rf-db]
            [feuerwehr-strichliste.events :as events]
            [feuerwehr-strichliste.config :as config]
            [feuerwehr-strichliste.sync.events]))

(def ^:private pin-hash "$2b$10$fSviXQEHvZ/dHtwvKUREbOFZcc9Recla6YM4vFMmgbLb9hyNLpij.")

(def ^:private flushes  (atom 0))
(def ^:private retries  (atom []))
(def ^:private persisted (atom nil))

(use-fixtures :each
  {:before (fn []
             (reset! flushes 0)
             (reset! retries [])
             (reset! persisted nil)
             ;; the effects are the IO; the state machine around them is what is under test
             (re-frame/reg-fx :sync/flush! (fn [_] (swap! flushes inc)))
             (re-frame/reg-fx :sync/retry! (fn [ms] (swap! retries conj ms)))
             (re-frame/reg-fx :sync/debounce-flush! (fn [_] nil))
             (re-frame/reg-fx :sync/connect! (fn [_] nil))
             (re-frame/reg-fx :sync/disconnect! (fn [_] nil))
             (re-frame/reg-fx :persist! (fn [p] (reset! persisted p)))
             (re-frame/reg-fx :navigate (fn [_] nil))
             (re-frame/dispatch-sync [::events/initialize-empty-db]))})

(defn- sync-state []
  (get-in @rf-db/app-db [:ui :sync]))

(defn- sign-in-as! [role]
  (swap! rf-db/app-db assoc-in [:ui :current-user-id] "system")
  (re-frame/dispatch-sync [:command/create-user {:name "Chef" :role role :pin-hash pin-hash}])
  (let [actor (->> (get-in @rf-db/app-db [:snapshot :users]) vals
                   (filter #(= "Chef" (:user/name %))) first)]
    (swap! rf-db/app-db assoc-in [:ui :current-user-id] (:user/id actor))
    (reset! persisted nil)
    actor))

(defn- connected! []
  (swap! rf-db/app-db update-in [:ui :sync] merge {:connected? true :state :idle}))

;;; ─── the flush guard ────────────────────────────────────────────────────────────────────

(deftest an-unconnected-tablet-never-flushes
  (re-frame/dispatch-sync [:sync/flush])
  (is (zero? @flushes))
  (is (= :idle (:state (sync-state)))))

(deftest a-flush-marks-syncing-and-runs
  (connected!)
  (re-frame/dispatch-sync [:sync/flush])
  (is (= 1 @flushes))
  (is (= :syncing (:state (sync-state)))))

(deftest concurrent-flushes-collapse-to-one
  (testing "the 5-minute sweep firing mid-push must not double-push"
    (connected!)
    (re-frame/dispatch-sync [:sync/flush])
    (re-frame/dispatch-sync [:sync/flush])
    (re-frame/dispatch-sync [:sync/flush])
    (is (= 1 @flushes) "the second and third are no-ops while :syncing")))

(deftest a-blocked-queue-stays-blocked
  (testing "nothing is skipped: no flush pushes anything until an admin intervenes"
    (connected!)
    (swap! rf-db/app-db assoc-in [:ui :sync :state] :blocked)
    (re-frame/dispatch-sync [:sync/flush])
    (is (zero? @flushes))
    (is (= :blocked (:state (sync-state))))))

;;; ─── failure handling ───────────────────────────────────────────────────────────────────

(deftest a-retryable-failure-backs-off-and-retries
  (connected!)
  (re-frame/dispatch-sync [:sync/flush])
  (re-frame/dispatch-sync [:sync/flush-failed {:status 503 :message "down"}])
  (let [{:keys [state attempt message]} (sync-state)]
    (is (= :error state))
    (is (= 1 attempt))
    (is (= "down" message)))
  (is (= [60000] @retries))

  (testing "a second failure backs off further"
    (re-frame/dispatch-sync [:sync/flush])
    (re-frame/dispatch-sync [:sync/flush-failed {:status 503 :message "down"}])
    (is (= [60000 300000] @retries))
    (is (= 2 (:attempt (sync-state))))))

(deftest a-permanent-failure-halts-the-queue
  (testing "a gap in an archive is worse than a stalled archive, because a stalled one is visible"
    (connected!)
    (re-frame/dispatch-sync [:sync/flush])
    (re-frame/dispatch-sync [:sync/flush-failed {:status 400 :message "constraint violated"}])
    (is (= :blocked (:state (sync-state))))
    (is (= "constraint violated" (:message (sync-state))))
    (is (empty? @retries) "no retry is scheduled — this never fixes itself")

    (reset! flushes 0)
    (re-frame/dispatch-sync [:sync/flush])
    (is (zero? @flushes) "and no later flush pushes anything")))

(deftest success-clears-the-backlog-and-the-error
  (connected!)
  (re-frame/dispatch-sync [:sync/flush])
  (re-frame/dispatch-sync [:sync/flush-failed {:status 503 :message "down"}])
  (re-frame/dispatch-sync [:sync/flush])
  (re-frame/dispatch-sync [:sync/flush-succeeded])
  (let [{:keys [state backlog attempt message last-success]} (sync-state)]
    (is (= :idle state))
    (is (zero? backlog))
    (is (zero? attempt))
    (is (nil? message))
    (is (some? last-success))))

;;; ─── permissions ────────────────────────────────────────────────────────────────────────

(deftest only-admins-may-wire-up-a-backup
  (testing "\"may point the Kasse's backup at a server I control\" is not a member's call"
    (sign-in-as! :member)
    (re-frame/dispatch-sync [:sync/connect {:url "https://x" :anon-key "k" :email "e"
                                            :password "p" :device-name "Tablet"}])
    (is (= :errors/not-allowed (get-in @rf-db/app-db [:ui :error :type])))
    (is (false? (:connected? (sync-state))))
    (is (nil? @persisted) "no event, no config")))

(deftest a-member-cannot-disconnect-either
  (sign-in-as! :member)
  (connected!)
  (re-frame/dispatch-sync [:sync/disconnect])
  (is (= :errors/not-allowed (get-in @rf-db/app-db [:ui :error :type])))
  (is (true? (:connected? (sync-state))))
  (is (nil? @persisted)))

;;; ─── connect / disconnect emit audit facts ──────────────────────────────────────────────

(deftest connecting-logs-who-pointed-the-tablet-where
  (let [admin (sign-in-as! :admin)]
    (re-frame/dispatch-sync [:sync/connected {:email       "tablet@example.org"
                                              :device-name "Tablet Küche"}])
    (let [event (first (:events @persisted))]
      (is (= :sync/configured (:event/type event)))
      (is (= (:user/id admin) (:event/actor event)))
      (is (= config/supabase-url (:sync/url event))
          "the URL is a build constant now, not a connect parameter")
      (is (= "Tablet Küche" (:sync/device-name event)))
      (is (not-any? #{:sync/anon-key :sync/password} (keys event))
          "no secrets in the ledger"))
    (is (true? (:connected? (sync-state))))))

(deftest disconnecting-logs-it-too-and-resets-the-connection
  (sign-in-as! :admin)
  (connected!)
  (re-frame/dispatch-sync [:sync/disconnect])
  (is (= :sync/disconnected (:event/type (first (:events @persisted)))))
  (re-frame/dispatch-sync [:sync/disconnect-done])
  (is (false? (:connected? (sync-state))))
  (is (= :idle (:state (sync-state)))))

;;; ─── the persist! → flush link ──────────────────────────────────────────────────────────

(deftest a-domain-write-schedules-a-flush-only-when-connected
  (let [debounced (atom 0)]
    (re-frame/reg-fx :sync/debounce-flush! (fn [_] (swap! debounced inc)))
    (re-frame/dispatch-sync [:sync/schedule-flush])
    (is (zero? @debounced) "an unconfigured tablet does not queue work it can never do")
    (connected!)
    (re-frame/dispatch-sync [:sync/schedule-flush])
    (is (= 1 @debounced))))
