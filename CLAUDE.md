# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Commands

```sh
# Install dependencies
npm install

# Start dev server with hot reload (app available at http://localhost:8280/)
npm run watch

# Run tests (headless Chrome, single run)
npm run ci

# Production build
npm run release

# Lint (requires clj-kondo installed)
clj-kondo --lint src
```

Local Supabase stack for the backup feature (Docker must be running):

```sh
supabase start     # Postgres + Auth + Studio; API on :54321, Studio on :54323
supabase db reset  # applies supabase/migrations/*.sql
supabase stop
```

The dev build points at this stack by default (see `config.cljs`), so no configuration is needed.

The nREPL server runs on port 8777. Connect with your editor or:

```sh
lein repl :connect localhost:8777
# then: (shadow.cljs.devtools.api/nrepl-select :app)
```

## In production: every change must be backwards compatible

**This app is deployed and in use.** The tablet holds live data written by earlier versions of the
code — an IndexedDB event log going back to first install, a persisted snapshot, item images, sync
config — and the Supabase replica holds rows that can never be amended from the tablet at all.

The code is replaced on every release. **The data is not.** That is the entire rule: new code must
read old data, and old data must never need rewriting. There is **no migration mechanism** and
adding one is a design decision to raise before writing code, not an implementation detail to slip
into a feature.

The test question for any change under `domain/`, `schema/`, or `supabase/`: _what happens when a
log written six months ago hits this code?_

**Never:**

| Change                                                | What breaks                                                                                                                                                             |
| ----------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Delete or rename an event type                        | `reduce-event` has no `:default` method — the old events are still in the log, and the next replay throws on them.                                                      |
| Rename or repurpose a field on an existing event      | Old events keep the old key. A repurposed key means one thing before release N and another after, and the log contains both — Curly's Law, with no way to fix it later. |
| Make an existing event field required                 | Retroactively invalidates every event already written without it.                                                                                                       |
| Add a required key to `Snapshot`                      | `::initialize-from-storage` loads the persisted snapshot **verbatim** (plus the tail replayed on top), with no migration step, so the stored shape must satisfy the current schema on the next launch. |
| Rename a konserve key                                 | Orphans the data behind it. The layout is permanent: `:event-log`, `[:snapshot]`, `[:item-images …]`, `[:sync :config]`, `[:sync :last-event-id]`, `[:auth :chip-key]`, `[:snapshot-tail]`. |
| Rename or drop a `:user/role` or `:user/status` value | Both are persisted in the snapshot _and_ in historical events.                                                                                                          |
| Edit an applied Supabase migration                    | The hosted project has already run it. Migrations are forward-only — add a new file.                                                                                    |
| Rewrite or drop events to fix a mistake               | The log is append-only by design. Correct with a **compensating event**.                                                                                                |

**Instead:**

- **Add a new event type.** This is the compatible way to change behaviour, and it is cheap: schema,
  `reduce-event` method, activity label, and `codec/keyword-valued` keys if it carries keyword
  values. Old events keep their old meaning; new ones carry the new one.
- **Add new event fields as `{:optional true}`**, and have reducers and projections handle their
  absence (`fnil`, `or`, an explicit default) rather than assuming every event in the log has them.
- **Add new snapshot keys as `{:optional true}`**, and make every reader tolerate the key being
  missing — a snapshot that predates the fold is the normal case on the first launch after a
  release, not an edge case. Better still, if the value is derivable, derive it at read time (see
  [Read models](#read-models--persist-facts-derive-presentation)) so there is nothing to migrate.
- **Keep the codec able to decode old payloads.** `json->event` is the restore path for JSON written
  by earlier versions; removing a key from `keyword-valued` silently changes how old rows decode.
- **Keep new SQL constraints satisfiable by historical payloads.** A tablet that loses its watermark
  re-pushes the _entire_ log, and a constraint violation is classified `:permanent`, which halts the
  queue until an admin intervenes.

Removing dead code is still fine when it is genuinely dead — a UI component, a sub, a helper. What
may not be removed is anything that a historical event or a stored value still needs in order to be
read.

## Architecture

This is a ClojureScript SPA using the **re-frame** pattern (unidirectional data flow):

**Panel routing pattern**: `routes/panels` is a multimethod. Add a new route by:

1. Adding a path in `routes/routes` atom
2. Defining a component and `(defmethod routes/panels :your-panel-name [] [your-component])`

**Current routes** (defined in `core.cljs`):

- `/` — `:home` — user selection screen
- `/overview` — `:overview` — main consumption UI (item grid + session pane)
- `/users` — `:users` — sortable user table (admin nav)
- `/top-ups` — `:top-ups` — top-up confirmation table (admin nav)
- `/history` — `:history` — personal event history for the current user
- `/activity` — `:activity` — full audit log of all events, most recent first (admin nav)
- `/settings` — `:settings` — CSV user import, payment details, and the Supabase backup card (admin nav)

The `::events/navigate` event triggers the `:navigate` effect which calls `pushy/set-token!`, causing pushy to dispatch `::events/set-active-panel` with the matched panel keyword.

**Build targets** (defined in `shadow-cljs.edn`):

- `:app` — main browser build, dev server at port 8280
- `:browser-test` — browser test runner at port 8290
- `:karma-test` — headless Karma test runner, output to `target/karma-test.js`

Test namespaces must end in `-test` (files `*_test.cljs`).

### Overview

A local-only PWA for managing communal food and drink consumption. Runs on a single shared tablet. Users track what they consume, manage their balance, and the system maintains a full audit trail via event sourcing.

The app trusts its users but logs everything.

Written in ClojureScript using re-frame. Persisted with konserve.

As ClojureScript is a dynamic programming language, we must be very disciplined about introducing different data shapes. As such we want to define core data models consciously. We must be particulary careful about introducing semenatically similar but slightly different models, as this will introduce complexity down the line.

Note that malli allows specifiying dynamic invariants using :and and :fn predicates. We
want to make use of this wherever possible in order to make the spec more descriptive.

Data shapes must be communicated through the parameter names. Respect Curly's Law: A variable should mean one thing, and one thing only. It should not mean one thing in one circumstance, and carry a different value from a different domain some other time. It should not mean two things at once. It must not be both a floor polish and a dessert topping. It should mean One Thing, and should mean it all of the time.

Use a layered framework design, where each layer addresses a
narrowly scoped problem and is then used by the next layer to solve
a bigger problem. This is true both at a high level, and at the level of individual
classes and methods. Convenience APIs belong at the layer above the one they are simplifying.
Methods. Sibling layers should not communicate directly with each other. Outer layers may faciliate communication.
Adhere to the Single-Abstraction-Principles. Be mindful and conscious about the layers of the system.
Each API should be self-contained and should not know about other features.
Interleaving concepts leads to _complexity_.

Consciously consider what modules you touch and create, and how that will affect coupling of code.

"The best modules are deep. They allow a lot of functionality to be accessed through a simple interface."

### Testing

Keep tests DAMP (Descriptive and Meaningful Phrases). Tests should be as self-contained as possible, so that readers don't
need to understand a lot of helpers and setup functions first.

### Comments

- Use comments sparingly
- Use comments to explain the effect of difficult code
- Use comments to briefly explain why non-obvious decisions were made
- Use comments to provide an overview of classes, and APIs
- Do not use comments explaining methods calls.

### Glossary

These five terms carry specific meaning throughout the codebase.

**Domain Event** — An immutable fact that happened. Append-only. Once in the log, it stays. Has a client-generated UUIDv7 id (time-ordered, so the log sorts by id).

**Snapshot** — The current state of the world, derived by applying all events in order. A cache — rebuildable by replaying the log.

**Reducer** — A pure function `(snapshot, event) → snapshot'`. The only place where domain state transitions are defined.

**Compensating Event** — How you reverse something in an append-only log. The original event stays; a new event (e.g., `:transaction/voided`) cancels its effect.

---

### Roles & Capabilities

Every user can consume, view their own balance, top up, and change their own pin Capabilities only name the things that are _restricted_:

```clojure
(def capabilities
  {:kitchen #{:restock :manage-items}
   :admin   #{:manage-users :view-all-profiles :void-transaction :manage-items
              :confirm-top-ups :configure-sync}})
```

`:configure-sync` is deliberately separate from `:manage-users`: "may add members" and "may point
the Kasse's backup at a server I control" are not the same claim, and `:kitchen` holds neither.

Checking permission:

```clojure
(defn can? [role capability]
  (or (not (restricted? capability))
      (contains? (get capabilities role) capability)))
```

If it's not in any role's set, anyone can do it. If it is, your role must include it.

**Renaming a user needs `:manage-users`, including renaming yourself.** Everyone may update their
own record — that is how a member changes their PIN — but the name is how everyone else identifies
them in the user list, the history and the audit log, so it is not theirs alone to change. The rule
lives in `::user-update`; the self form (`edit-user-form … :self`) shows the name as read-only text
and submits no name at all, so the only rename path in the app is the users page. Do not
"helpfully" restore that input. A rename records `:user/name-before` so the activity log can show
`alt → neu`; nothing else carries it.

---

### User Model

```clojure
{:user/id       1
 :user/name     "Alex"
 :user/role     :member     ;; :member, :kitchen, or :admin
 :user/pin-hash "bcrypt-hashed-pin"
 :user/status   :active}    ;; :active, :inactive, or :suspended
```

Pins are hashed with bcrypt — not encrypted. No key to manage, no way to recover the pin, only to verify it.

Authentication: user selects name → enters pin → app hashes input → compares to stored hash.

---

### Domain Events

Every domain state change is a self-contained fact with a UUIDv7 id:

```clojure
{:event/type       :consumption/recorded
 :event/id         "0197c3a1-...-7b21"
 :event/timestamp  "2026-04-18T14:30:00Z"
 :event/actor      "user-id"
 :consumption/item-id    "item-id"
 :consumption/quantity   2
 :consumption/unit-price 1.50}

{:event/type       :balance/topped-up
 :event/id         "0197c3a1-...-7b22"
 :event/timestamp  "2026-04-18T14:31:00Z"
 :event/actor      "user-id"
 :top-up/amount    20.00}

{:event/type            :transaction/voided
 :event/id              "0197c3a1-...-7b23"
 :event/timestamp       "2026-04-18T15:00:00Z"
 :event/actor           "admin-id"
 :void/original-event   "0197c3a1-...-7b21"
 :void/reason           "Accidental double entry"}
```

Ids are minted client-side by `apply-event` (`uuid/v7`) rather than being assigned by the log, which
is what lets an event be replicated to Supabase and de-duplicated there by primary key without a
central sequence. `:event/id` is stored inside the event so that exported events are self-describing
and cross-references (like `:void/original-event`) are just ids. Some ids are also domain
identities: `:user/created` uses its own `:event/id` as the user id — see the warning in
[Supabase backup](#supabase-backup) about replaying with `apply-event`.

---

### The One Rule

**Every domain mutation must be paired with a `:persist!` effect.** Handlers may freely write to `[:ui ...]`.

Command handlers apply the event to the domain snapshot using `apply-event`, then return both the updated db and the persist effect together — ensuring the two are never decoupled:

```clojure
{:db       (assoc db :snapshot domain')
 :persist! {:events [event'] :snapshot domain'}}
```

`:events` is a vector because one command may mint several events (a checkout, for instance). The
`:persist!` handler is also where Supabase replication is kicked off — see
[Supabase backup](#supabase-backup) — so no command handler ever learns that sync exists.

This separates the app-db into two regions:

```clojure
{:snapshot { ... }    ;; snapshot — materialized view, updated by command handlers
 :ui     { ... }}   ;; modals, loading states, selections — freely written
```

---

### Reagent: No reactive derefs inside lazy seqs

Never deref a ratom or re-frame subscription inside a lazy sequence (`for`, `map`, `filter`, `->>` chains). Reagent tracks reactive deps during the render call; lazy evaluation happens later, outside that context, so the deref is silently untracked and triggers a console warning.

**Wrong:**

```clojure
(for [x items] [:div {:class (when @selected? "active")} x])

(->> events (filter #(contains? @type-filter (:type %))) ...)
```

**Right — deref before the lazy form:**

```clojure
(let [sel? @selected?]
  (for [x items] [:div {:class (when sel? "active")} x]))

(let [tf @type-filter]
  (->> events (filter #(contains? tf (:type %))) ...))
```

`doall` alone does **not** fix this — the deref must happen outside the lazy seq constructor, not just be forced later. Also add `vec` or `doall` at the end of filter chains before passing results to child components, so the lazy seq is fully realized within the current render context.

---

### Subscriptions

Subscriptions are layered. Never do computation in an extractor.

**Layer 2 — extractor**: reads a raw slice of `db`. Runs on every event, so must be a plain `get`/`get-in`. No filtering, sorting, or transformation.

```clojure
(re-frame/reg-sub
 ::items-map
 (fn [db _] (get-in db [:snapshot :items])))
```

**Layer 3+ — materializer**: depends on a layer-2 sub via `:<-`. Does all filtering, sorting, and derivation. Only re-runs when its inputs change.

```clojure
(re-frame/reg-sub
 ::items
 :<- [::items-map]
 (fn [items-map _]
   (->> items-map vals (filter active?) (sort-by :item/name))))
```

---

### Read models — persist facts, derive presentation

The snapshot holds **domain current-state** — folds like `:user/balance` and `:item/stock`. It must
not hold **presentation-shaped** data: signed amounts, resolved names, UI status flags. Those are
_derived at read time_ by a pure projection called from a memoized materializer sub, never stored.

**The test question for any field:** _if the UI changed, would this field change?_

- No → it's domain state; folding it into the snapshot is fine (`:user/balance`, `:item/stock`).
- Yes → it's a view model; keep it out of the snapshot and project it in a sub (`:ledger/amount`, a
  resolved item name, `:ledger/reversed?`).

Why derive rather than persist: a projection stores **ids** and resolves them to names at read time.
Persisting the resolved names instead would make an `:item/edited` rename rewrite every historical
entry that mentions it — write-time cache invalidation you must never forget. Read-time resolution is
a bounded, always-correct join, and it is **memoized**: the sub recomputes only when its inputs change
by value, not on every render.

Keep the projection a **pure fn** (`entry → ledger`), not logic inlined in one sub — several consumers
share it and it is trivially unit-testable. The sub is _where it runs_ (cached, reactive); the fn is
_what runs_ (shared, testable).

**Guard the projection against churn with sub granularity.** A ledger projection needs item _names_,
but `[:snapshot :items]` changes on every stock decrement. Depend on a thin extractor that projects out
only what you need, so the `=`-check firewalls the expensive projection from unrelated change:

```clojure
(re-frame/reg-sub ::item-names            ; cheap, ~30 entries
  (fn [db _] (update-vals (get-in db [:snapshot :items]) :item/name)))

(re-frame/reg-sub ::user-ledger-for       ; expensive projection
  ;; depends on names, not whole items — a stock change yields an =-equal names
  ;; map, so reagent stops propagation and the projection is skipped
  ...)
```

**Keep affordances out of the model.** "Can I void this here" is page context, not a property of the
fact — pass actions as props; never bake permissions into a ledger entry.

---

### Event Flow

```
User taps a button
    ↓
re-frame command handler
    ├── validates (permissions, business rules)
    ├── rejected → {:db (assoc-in db [:ui :error] ...)}
    └── accepted → apply-event(snapshot, build-event) → {domain', event'}
                        ↓
                   {:db       (assoc db :snapshot domain')   ← sync, UI updates immediately
                    :persist! {:events [event'] :snapshot domain'}}
                        ↓
               persist! effect handler (async)
                 1. append event' to konserve log
                 2. append event' to [:snapshot-tail]; keep domain' in memory
                 3. dispatch [:sync/schedule-flush]  → Supabase replication, debounced
               (back on the home screen: :checkpoint-snapshot! writes domain', trims the tail)
                        ↓
               on error → halt all writing, dispatch [:persist/failed message]
```

Steps 1 and 2 are sequential: log before tail. The full snapshot is **not** written per event —
it holds every user's history, and writing it on every tap froze the UI for longer the older the
log grew. It is written at a checkpoint, when the app returns to the home screen (between users),
marked with `:snapshot/through-event-id`; the tail is then trimmed to the events after that id. At
launch `snapshot-tail/restore` replays the tail events after that id on top of the stored
snapshot, so a crash at any point loses nothing that reached the tail and counts nothing twice.
Replaying the log still reproduces the snapshot. Step 3 runs only after the local write succeeded — replication is strictly downstream of persistence and can never fail a domain command.

The UI updates via `:db` before konserve writes complete. On a local-only app, storage writes are near-certain to succeed. The worst case — tablet dies mid-write — loses the last action.

**A failed write is never silent.** konserve reports failure by _returning_ an error, so every
write result is checked (`written!`). Writes are serialized in command order, and the first
failure halts all further writing — a later event may depend on the lost one — and puts up
`persist-failure-overlay`: a blocking, non-dismissable warning to stop using the tablet and inform
Maik or Daniel. `[:ui :persist-failure]` is deliberately separate from `[:ui :error]`, which any
later error would overwrite and which can be closed. Only a reload clears it, starting again from
what konserve holds.

---

### Wiring

A command handler:

```clojure
(re-frame/reg-event-fx
 :command/record-consumption
 (fn [{:keys [db]} [_ {:keys [user-id item-id quantity]}]]
   (let [user  (get-in db [:snapshot :users user-id])
         price (get-in db [:snapshot :items item-id :item/price])]
     (if (and (= :active (:user/status user)) price)
       (let [{:keys [snapshot event]} (reducer/apply-event
                                      (:snapshot db)
                                      (fn [id]
                                        {:event/type             :consumption/recorded
                                         :event/id               id
                                         :event/timestamp        (.toISOString (js/Date.))
                                         :event/actor            user-id
                                         :consumption/item-id    item-id
                                         :consumption/quantity   quantity
                                         :consumption/unit-price price}))]
         {:db       (assoc db :snapshot snapshot)
          :persist! {:events [event] :snapshot snapshot}})
       {:db (assoc-in db [:ui :error] {:type :errors/not-allowed :message "Not allowed"})}))))
```

The persist effect (pure async IO — no db access) is `domain.effects/persist!`: it appends each
event (and adds it to the in-memory `event-log` mirror only once konserve has it), appends the
events to `[:snapshot-tail]`, keeps the snapshot for the next checkpoint, then schedules a sync
flush. Every write — persist and checkpoint — goes through one queue (`enqueue-write!`) and must
yield `:written`; see the failure rules above. Command handlers still pass `:snapshot` to
`:persist!` as before.

---

### The Reducer

Pure function. No side effects, no IO. No `:default` method — unhandled event types throw explicitly.
That is also why a `defmethod` may never be deleted once its event type has shipped: the events are
still in the production log (see
[backwards compatibility](#in-production-every-change-must-be-backwards-compatible)).

```clojure
(defmulti reduce-event (fn [_snapshot event] (:event/type event)))

(defmethod reduce-event :consumption/recorded
  [snapshot {:keys [event/actor consumption/item-id
                    consumption/quantity consumption/unit-price]}]
  (let [cost (* quantity unit-price)]
    (-> snapshot
        (update-in [:balances actor] - cost)
        (update-in [:items item-id :item/stock] - quantity))))
```

`apply-event` wraps `reduce-event` — it mints the UUIDv7 id and hands it to a `build-event` fn, so
that an event which uses its own id as a domain identity (`:user/created`) gets it before reducing:

```clojure
(defn apply-event [snapshot build-event]
  (let [id        (v7)
        event     (build-event id)
        snapshot' (reduce-event snapshot event)]
    {:snapshot snapshot' :event event}))
```

Command handlers call `apply-event`, never `reduce-event` directly. **Replaying an existing log is
the one exception**: replay must call `reduce-event`, because `apply-event` would mint fresh ids and
orphan every `:event/actor` reference. Because both are pure, testing is trivial: pass a snapshot and
an event, assert the output.

The snapshot shape:

```clojure
{:users {}   ;; map of user-id → user
 :items {}}  ;; map of item-id → item
```

The event log lives in konserve only — not in the snapshot.

---

### Persistence with Konserve

Konserve stores three things:

1. **Event log** — ordered list of all domain events, append-only (`k/append store :event-log event`)
2. **Snapshot** — materialized state as of the last checkpoint, a cache (`[:snapshot]`, carrying
   `:snapshot/through-event-id`, which `restore` strips)
3. **Snapshot tail** — the events since that checkpoint (`[:snapshot-tail]`), replayed at launch

**Never read the log with `k/reduce-log` directly — use `event-log/events`.** konserve keeps the
log as a linked list, one IndexedDB read per event, so a full read takes seconds at a few thousand
events. `domain/event_log.cljs` mirrors it in memory: read once (started at launch), then extended
by `:persist!` via `event-log/append!` after each successful `k/append`. The sync flush and the
activity page both read the mirror.

The backend is IndexedDB in both dev and prod (`storage/init!`), so local data survives a reload.
To start from scratch in the REPL: `(storage/clear-store! #(.reload js/location))` — see the
`comment` block in `db.cljs`.

Konserve also holds two things outside the domain: `[:item-images ...]` and the sync keys below.
Neither is domain state and neither enters `:snapshot`.

If the snapshot is lost or corrupted, rebuild by replaying the log with **`reduce-event`, not
`apply-event`** — `apply-event` mints a fresh id per event, and since `:user/created` uses
`:event/id` as the user id, replaying through it would invent new user ids and orphan every
`:event/actor` in the log:

```clojure
(defn rebuild-snapshot [event-log]
  (reduce reducer/reduce-event reducer/empty-snapshot event-log))
```

---

### Chip sign-in

A scan arrives as the chip number plus its digest (`auth/chip_digest.cljs`: HMAC-SHA256 under the
tablet-only key, `<key-id>:<hex>`; nil if the key is unavailable). `auth/chip.cljs` looks the
digest up directly; only users whose digest is missing or from another key are checked by bcrypt
(~70–300 ms each), behind a "Chip wird geprüft…" toast, and a bcrypt match records the current
digest. Linking a chip writes hash and digest together, and a link without a digest **clears** the
old digest — otherwise a replaced chip would keep signing in.

---

### Supabase backup

An **off-tablet, append-only replica of the event log** in Supabase Postgres, so that a dead tablet
is an inconvenience rather than the loss of the Kasse. It is **backup, not multi-device sync**:
nothing is ever read back into the tablet at runtime, and konserve/IndexedDB stays the system of
record. Replication is strictly downstream of local persistence and **never in the write path** — a
bad network means "the backup is stale", never "Alex cannot have a beer".

**Why the domain layer and not a konserve backend**: konserve's external backends are JVM-only, and
a browser cannot speak the Postgres wire protocol at all. A custom REST backend would implement
opaque-blob semantics on top of Postgres, leaving a table full of base64 that cannot be queried or
audited — which destroys the reason for choosing Supabase. So the **event log** is what gets
replicated, not the store. That is cheap because events are immutable, uniquely identified, and
produced by a single writer, so replication is an append and nothing more. The snapshot is never
replicated; it is a cache.

#### Namespaces (`src/feuerwehr_strichliste/sync/`)

| ns               | role                                                                                                                                                                                                     |
| ---------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `codec.cljs`     | `event->json` / `json->event`. **Never `clj->js`** — it drops keyword namespaces silently (`:user/created` → `"created"`), corrupting the archive without an error. Property-tested round-trip.          |
| `flush.cljs`     | The pure half: `pending-after`, `event->row`, `error-class`, `backoff-for`, `stale?`, `run-flush!`. No IO — `run-flush!` takes `push!`/`save-watermark!` as arguments, so the state machine is testable. |
| `transport.cljs` | The IO boundary: `PSyncTransport` (`sign-in!`, `push-events!`, `sign-out!`) and its supabase-js implementation. Tests drive a fake; Karma never touches the network.                                     |
| `events.cljs`    | Effects and events, plus the `client`/`config` atoms (IO-layer state, public so tests can inject a fake).                                                                                                |
| `subs.cljs`      | `::sync` (the `[:ui :sync]` slice) and `::staleness`.                                                                                                                                                    |
| `db.cljs`        | `[:ui :sync]` defaults.                                                                                                                                                                                  |

UI lives in `pages/settings.cljs` (the "Sicherung" card) and `pages/overview.cljs` (the staleness
banner). Commands are guarded by the `:configure-sync` capability.

#### Configuration

The project's **public** coordinates are baked into the build as `goog-define`s in `config.cljs`:
`supabase-url` and `supabase-anon-key`. Defaults are the local stack's well-known values, so
`npm run watch` works against Docker with no setup; the release build overrides both in
`shadow-cljs.edn`'s `:closure-defines`. Shipping the anon key is safe — RLS grants `anon` nothing —
and it spares an admin typing a 200-char JWT on a tablet keyboard. The credentials that do authorize
appending (email/password) are typed by the admin and never baked in.

Per-device state lives in konserve, outside the snapshot, because it is device plumbing rather than
domain state:

```clojure
[:sync :config]         ;; {:email :device-id :device-name :tenant-id}
[:sync :last-event-id]  ;; the watermark — nil before the first successful push
```

The session (refresh token) is left to supabase-js, which persists it in localStorage and
auto-refreshes it.

#### The flush

Triggered by a **5s debounce after any `:persist!`**, a **5-minute interval**, the browser
**`online`** event, connecting, and the manual "Jetzt sichern" button. `mount!` installs the
interval and the listener.

1. Guard: connected, not already `:syncing`, not `:blocked`.
2. Take the whole log from the in-memory mirror (`event-log/events`); drop everything up to and
   including `[:sync :last-event-id]`. A watermark not present in the log means push everything —
   the primary key makes that safe.
3. Chunk the remainder into batches of 500 and push them **in order**, one `append_events` RPC each.
4. Persist the watermark after each chunk that lands, so a crash mid-backfill resumes rather than
   restarting.

On first connect the watermark is `nil`, so the first flush **backfills the entire history**. A
backup that began at the moment of connection would silently produce wrong balances on restore.
Connecting also clears any existing watermark, since a new connection may point at a different
project.

Failure handling (`flush/error-class`):

| Class     | Examples                                              | Behaviour                                                     |
| --------- | ----------------------------------------------------- | ------------------------------------------------------------- |
| Retryable | offline, 5xx, 401 (supabase-js refreshes the session) | state `:error`, back off 1m → 5m → 15m → 60m, retry           |
| Permanent | any other 4xx: constraint violation, mangled payload  | state `:blocked` — **halt**, freeze the watermark, admin only |

Nothing is ever skipped: a gap in an archive is worse than a stalled archive, because a stalled one
is visible and a gap is not.

The overview banner (`::sync-subs/staleness`) fires when `:blocked`, or when the oldest unsynced
event is older than 48 hours. It deliberately does **not** fire on "time since last sync": an idle
tablet has nothing to say, and a banner that nags all summer trains admins to ignore it.

#### The server side (`supabase/migrations/`)

One table, `public.events`. `payload` is the domain event verbatim and is the only thing a replay
reads; `event_id`, `type`, `actor`, `subject` and `occurred_at` are **generated** projections of it,
so the two cannot drift while SQL can still index and audit the log. `device_id`/`device_name` are
transport metadata (which tablet sent this) and therefore columns, not payload — they make a second
writer _detectable_, which matters because the design assumes a single writer. The primary key
`(tenant_id, event_id)` is what makes the push idempotent.

**The tablet is write-only and its only door is a function.** RLS is on with no policies, all
privileges are revoked from `anon` and `authenticated`, and the client can only
`execute append_events(jsonb)` — a `security definer` function that does the `on conflict do nothing`
and stamps `tenant_id` from the JWT, so a client cannot assert who it is even in principle. Two
consequences worth knowing before changing anything here:

- **Do not switch the transport to `.from("events").upsert(...)`.** PostgREST's upsert requires the
  SELECT privilege, which is exactly what a write-only tablet must not have; without upsert there is
  no `on conflict do nothing`, and a re-pushed batch would wedge the queue on a duplicate key.
- **`:event/timestamp` must keep its trailing `Z`.** `occurred_at` is a generated column, so its
  cast must be immutable; `text::timestamptz` is only _stable_ in general. A check constraint
  requires the explicit `Z` (which `.toISOString()` always emits), which is what makes the immutable
  wrapper honest rather than a lie told to the planner.

#### Two audit events

`:sync/configured` (carries `:sync/url` and `:sync/device-name`, **never** the password or key) and
`:sync/disconnected`. Both reduce to the snapshot unchanged — they are audit facts, not state
transitions, exactly like `:auth/signed-out`. Note the recursion: `:sync/configured` is itself an
event, so it is the first thing the backfill pushes.

#### Accepted consequences

- **PIN and RFID hashes leave the tablet**, pushed as-is so a restore is transparent. A 4-digit PIN
  behind a leaked bcrypt hash is brute-forced in seconds; what protects it is that the database is
  yours alone — RLS blocks all reads and the `service_role` key never leaves your machine.
- **Chip digests leave the tablet too, the key does not.** `:user/rfid-digest` is an HMAC of the
  chip number under `[:auth :chip-key]`, a key generated on the tablet and never put in an event —
  so the backup alone cannot be used to recover chip numbers. A restored tablet has a new key: each
  member's first chip sign-in falls back to bcrypt and records a fresh digest
  (`:user/rfid-digest-recorded`). See `auth/chip.cljs`.
- **Item images are not backed up** — they are konserve blobs outside the event log, so a restored
  tablet has correct balances and complete history but placeholder images.
- **No in-app restore.** The tablet is write-only by design, so restoring means an admin dump plus an
  out-of-band seed.
- **The whole log is read from IndexedDB once per launch** into memory (`event-log`) — a few
  seconds in the background at ~6000 events, growing with the log. Every flush after that is an
  in-memory scan.
- **Tablet clock skew lands in `occurred_at`**; `synced_at` is server-side and authoritative for
  "when we got it".

#### When adding a new domain event type

1. Add it to the `DomainEvent` multi-schema (`schema/domain.cljs`) and give `reduce-event` a method.
2. If it carries **keyword-valued** fields, add those keys to `codec/keyword-valued`, or they come
   back from JSON as strings.
3. Give it a label in `pages/activity.cljs`.
4. The codec round-trip property test covers it automatically via the schema.

Adding a type is always safe; changing or removing one is not, and neither is tightening the SQL
side against payloads already in the log — see
[backwards compatibility](#in-production-every-change-must-be-backwards-compatible). Migrations in
`supabase/migrations/` have been applied to the hosted project, so they are forward-only: add a new
file, never edit an existing one.

---

### Export

The event log exports as EDN or JSON. Events are self-contained and time-ordered by their UUIDv7 ids, so the export is a complete, human-readable audit trail. No snapshot needed — any consumer rebuilds state by replaying.
