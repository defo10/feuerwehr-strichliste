# feuerwehr-strichliste

A [re-frame](https://github.com/day8/re-frame) application designed to ... well, that part is up to
you.

## Getting Started

### Project Overview

* Architecture:
[Single Page Application (SPA)](https://en.wikipedia.org/wiki/Single-page_application)
* Languages
  - Front end is [ClojureScript](https://clojurescript.org/) with ([re-frame](https://github.com/day8/re-frame))
* Dependencies
  - UI framework: [re-frame](https://github.com/day8/re-frame)
  ([docs](https://github.com/day8/re-frame/blob/master/docs/README.md),
  [FAQs](https://github.com/day8/re-frame/blob/master/docs/FAQs/README.md)) ->
  [Reagent](https://github.com/reagent-project/reagent) ->
  [React](https://github.com/facebook/react)
  - Client-side routing: [bidi](https://github.com/juxt/bidi) and [pushy](https://github.com/clj-commons/pushy)
  - Local persistence: [konserve](https://github.com/replikativ/konserve) on IndexedDB — the system
  of record
  - Off-device backup: [Supabase](https://supabase.com/) Postgres via
  [`@supabase/supabase-js`](https://github.com/supabase/supabase-js), fed an append-only replica of
  the domain event log (see [Backup](#backup-supabase))
* Build tools
  - CLJS compilation, dependency management, REPL, & hot reload: [`shadow-cljs`](https://github.com/thheller/shadow-cljs)
  - Test framework: [cljs.test](https://clojurescript.org/tools/testing)
  - Test runner: [Karma](https://github.com/karma-runner/karma)
* Development tools
  - Debugging: [CLJS DevTools](https://github.com/binaryage/cljs-devtools),
  [`re-frame-10x`](https://github.com/day8/re-frame-10x)
  - Linter: [clj-kondo](https://github.com/borkdude/clj-kondo)

#### Directory structure

* [`/`](/../../): project config files
* [`.clj-kondo/`](.clj-kondo/): lint config and cache files (cache files are not tracked; see
[`.gitignore`](.gitignore))
* [`dev/`](dev/): source files compiled only with the [dev](#running-the-app) profile
  - [`user.cljs`](dev/cljs/user.cljs): symbols for use during development in the
[ClojureScript REPL](#connecting-to-the-browser-repl-from-a-terminal)
* [`resources/public/`](resources/public/): SPA root directory;
[dev](#running-the-app) / [prod](#production) profile depends on the most recent build
  - [`index.html`](resources/public/index.html): SPA home page
    - Dynamic SPA content rendered in the following `div`:
        ```html
        <div id="app"></div>
        ```
    - Customizable; add headers, footers, links to other scripts and styles, etc.
  - Generated directories and files
    - Created on build with either the [dev](#running-the-app) or [prod](#production) profile
    - `js/compiled/`: compiled CLJS (`shadow-cljs`)
      - Not tracked in source control; see [`.gitignore`](.gitignore)
* [`src/feuerwehr_strichliste/`](src/feuerwehr_strichliste/): SPA source files (ClojureScript,
[re-frame](https://github.com/Day8/re-frame))
  - [`core.cljs`](src/feuerwehr_strichliste/core.cljs): contains the SPA entry point, `init`
  - [`sync/`](src/feuerwehr_strichliste/sync/): replication of the event log to Supabase
* [`supabase/`](supabase/): Supabase project — [`config.toml`](supabase/config.toml) for the local
stack and [`migrations/`](supabase/migrations/) for the `events` table and its `append_events`
function
* [`test/feuerwehr_strichliste/`](test/feuerwehr_strichliste/): test files (ClojureScript,
[cljs.test](https://clojurescript.org/tools/testing))
  - Only namespaces ending in `-test` (files `*_test.cljs`) are compiled and sent to the test runner
* [`.github/workflows/`](.github/workflows/): contains the
[github actions](https://github.com/features/actions) pipelines.
  - [`test.yaml`](.github/workflows/test.yaml): Pipeline for testing.


### Editor/IDE

Use your preferred editor or IDE that supports Clojure/ClojureScript development. See
[Clojure tools](https://clojure.org/community/resources#_clojure_tools) for some popular options.

### Environment Setup

1. Install [JDK 8 or later](https://openjdk.java.net/install/) (Java Development Kit)
2. Install [Node.js](https://nodejs.org/) (JavaScript runtime environment) which should include
   [NPM](https://docs.npmjs.com/cli/npm) or if your Node.js installation does not include NPM also install it.
3. Install [Chrome](https://www.google.com/chrome/) or
[Chromium](https://www.chromium.org/getting-involved/download-chromium) version 59 or later
(headless test environment)
    * For Chromium, set the `CHROME_BIN` environment variable in your shell to the command that
    launches Chromium. For example, in Ubuntu, add the following line to your `.bashrc`:
        ```bash
        export CHROME_BIN=chromium-browser
       ```
4. Install [clj-kondo](https://github.com/borkdude/clj-kondo/blob/master/doc/install.md) (linter)
5. (Only if you work on [backup](#backup-supabase)) Install
[Docker](https://docs.docker.com/get-docker/) and the
[Supabase CLI](https://supabase.com/docs/guides/local-development), which run the local Postgres +
Auth stack
6. Clone this repo and open a terminal in the `feuerwehr-strichliste` project root directory
7. (Optional) Setup [lint cache](https://github.com/borkdude/clj-kondo#project-setup):
    ```sh
    clj-kondo --lint "$(npx shadow-cljs classpath)"
    ```
8. Setup
[linting in your editor](https://github.com/borkdude/clj-kondo/blob/master/doc/editor-integration.md)

### Browser Setup

Browser caching should be disabled when developer tools are open to prevent interference with
[`shadow-cljs`](https://github.com/thheller/shadow-cljs) hot reloading.

Custom formatters must be enabled in the browser before
[CLJS DevTools](https://github.com/binaryage/cljs-devtools) can display ClojureScript data in the
console in a more readable way.

#### Chrome/Chromium

1. Open [DevTools](https://developers.google.com/web/tools/chrome-devtools/) (Linux/Windows: `F12`
or `Ctrl-Shift-I`; macOS: `⌘-Option-I`)
2. Open DevTools Settings (Linux/Windows: `?` or `F1`; macOS: `?` or `Fn+F1`)
3. Select `Preferences` in the navigation menu on the left, if it is not already selected
4. Under the `Network` heading, enable the `Disable cache (while DevTools is open)` option
5. Under the `Console` heading, enable the `Enable custom formatters` option

#### Firefox

1. Open [Developer Tools](https://developer.mozilla.org/en-US/docs/Tools) (Linux/Windows: `F12` or
`Ctrl-Shift-I`; macOS: `⌘-Option-I`)
2. Open [Developer Tools Settings](https://developer.mozilla.org/en-US/docs/Tools/Settings)
(Linux/macOS/Windows: `F1`)
3. Under the `Advanced settings` heading, enable the `Disable HTTP Cache (when toolbox is open)`
option

Unfortunately, Firefox does not yet support custom formatters in their devtools. For updates, follow
the enhancement request in their bug tracker:
[1262914 - Add support for Custom Formatters in devtools](https://bugzilla.mozilla.org/show_bug.cgi?id=1262914).

## Development

### Running the App

Start a temporary local web server, build the app with the `dev` profile, and serve the app,
browser test runner and karma test runner with hot reload:

```sh
npm install
npx shadow-cljs watch app
```

Please be patient; it may take over 20 seconds to see any output, and over 40 seconds to complete.

When `[:app] Build completed` appears in the output, browse to
[http://localhost:8280/](http://localhost:8280/).

[`shadow-cljs`](https://github.com/thheller/shadow-cljs) will automatically push ClojureScript code
changes to your browser on save. To prevent a few common issues, see
[Hot Reload in ClojureScript: Things to avoid](https://code.thheller.com/blog/shadow-cljs/2019/08/25/hot-reload-in-clojurescript.html#things-to-avoid).

Opening the app in your browser starts a
[ClojureScript browser REPL](https://clojurescript.org/reference/repl#using-the-browser-as-an-evaluation-environment),
to which you may now connect.

#### Connecting to the browser REPL from your editor

See
[Shadow CLJS User's Guide: Editor Integration](https://shadow-cljs.github.io/docs/UsersGuide.html#_editor_integration).
Note that `npm run watch` runs `npx shadow-cljs watch` for you, and that this project's running build ids is
`app`, `browser-test`, `karma-test`, or the keywords `:app`, `:browser-test`, `:karma-test` in a Clojure context.

Alternatively, search the web for info on connecting to a `shadow-cljs` ClojureScript browser REPL
from your editor and configuration.

For example, in Vim / Neovim with `fireplace.vim`
1. Open a `.cljs` file in the project to activate `fireplace.vim`
2. In normal mode, execute the `Piggieback` command with this project's running build id, `:app`:
    ```vim
    :Piggieback :app
    ```

#### Connecting to the browser REPL from a terminal

1. Connect to the `shadow-cljs` nREPL:
    ```sh
    lein repl :connect localhost:8777
    ```
    The REPL prompt, `shadow.user=>`, indicates that is a Clojure REPL, not ClojureScript.

2. In the REPL, switch the session to this project's running build id, `:app`:
    ```clj
    (shadow.cljs.devtools.api/nrepl-select :app)
    ```
    The REPL prompt changes to `cljs.user=>`, indicating that this is now a ClojureScript REPL.
3. See [`user.cljs`](dev/cljs/user.cljs) for symbols that are immediately accessible in the REPL
without needing to `require`.

### Running Tests

Build the app with the `prod` profile, start a temporary local web server, launch headless
Chrome/Chromium, run tests, and stop the web server:

```sh
npm install
npm run ci
```

Please be patient; it may take over 15 seconds to see any output, and over 25 seconds to complete.

Or, for auto-reload:
```sh
npm install
npm run watch
```

Then in another terminal:
```sh
karma start
```

### Backup (Supabase)

The app keeps an **off-tablet, append-only replica of the domain event log** in Supabase Postgres, so
a dead tablet is an inconvenience rather than the loss of the Kasse. It is backup, not multi-device
sync: nothing is ever read back at runtime, and konserve/IndexedDB remains the system of record. If
the tablet is offline the events simply queue — a bad network can never block a purchase.

The architecture (why the domain layer rather than a konserve backend, the flush state machine, the
write-only privilege model) is documented in [`CLAUDE.md`](CLAUDE.md#supabase-backup).

#### Running the local stack

Docker must be running:

```sh
supabase start     # Postgres + Auth + Studio; API on :54321, Studio on :54323
supabase db reset  # applies supabase/migrations/*.sql
supabase stop
```

Dev builds point at this stack by default — the URL and anon key are `goog-define`s in
[`config.cljs`](src/feuerwehr_strichliste/config.cljs) whose defaults are the local stack's
well-known values — so `npm run watch` needs no configuration.

The tablet signs in with an ordinary Supabase Auth user, so create one in Studio
(Authentication → Users → Add user, with the email marked confirmed). On a hosted project, also
**disable public sign-ups**: the only accounts that should exist are the ones you create by hand.

#### Connecting the app

As an admin, go to *Einstellungen* → *Sicherung* and enter the email, password and a device name.
The button attempts a real sign-in **before** persisting anything, so a wrong password or an
unreachable project fails at the button rather than mysteriously forever after. On success the app
records a `:sync/configured` event and backfills the entire history — a backup that started at the
moment of connection would silently produce wrong balances on restore.

Once connected, the card shows the last successful backup and the number of pending events; a
banner appears on the overview page (admins only) if the backup is halted or a backlog is older than
48 hours.

`npm run ci` never touches the network: the flush logic is tested against a fake transport.

#### Ops

Everything below runs as an admin against the database directly (`psql`, Studio, or the
`service_role` key) — the tablet's own role can only append.

```sql
-- how much has been replicated, and by which device. More than one row means two devices have
-- been writing, and the ledger is suspect: the design assumes a single writer.
select device_id, device_name, count(*), max(occurred_at)
from events where tenant_id = :'tenant' group by 1, 2;
```

Dumping the log as a development fixture, redacted in the query rather than in a view, because
redaction is a property of the dump and not of the store:

```sql
\copy (
  select jsonb_agg(
    (payload - 'user/pin-hash' - 'user/rfid-hash')
    || case when payload ? 'user/name'
            then jsonb_build_object('user/name', 'Nutzer ' || left(payload ->> 'event/id', 4))
            else '{}'::jsonb end
    order by event_id)
  from events where tenant_id = :'tenant'
) to 'dev-fixture.json'
```

The fixture is JSON rather than EDN so that a seed can reuse `sync/codec/json->event`, which is
already property-tested — a second decoder would be a second thing that can be wrong. Note that
replaying a log must use `reducer/reduce-event`, **not** `apply-event`: the latter mints fresh event
ids, and since `:user/created` uses `:event/id` as the user id, replaying through it would invent
new user ids and orphan every reference to them.

There is no in-app restore yet, and item images are not backed up (they are konserve blobs outside
the event log). A restored tablet has correct balances and complete history, with placeholder images
for an admin to re-upload.

### Running `shadow-cljs` Actions

See a list of [`shadow-cljs CLI`](https://shadow-cljs.github.io/docs/UsersGuide.html#_command_line)
actions:
```sh
npx shadow-cljs --help
```

Please be patient; it may take over 10 seconds to see any output. Also note that some actions shown
may not actually be supported, outputting "Unknown action." when run.

Run a shadow-cljs action on this project's build id (without the colon, just `app`):
```sh
npx shadow-cljs <action> app
```
### Debug Logging

The `debug?` variable in [`config.cljs`](src/cljs/feuerwehr_strichliste/config.cljs) defaults to `true` in
[`dev`](#running-the-app) builds, and `false` in [`prod`](#production) builds.

Use `debug?` for logging or other tasks that should run only on `dev` builds:

```clj
(ns feuerwehr-strichliste.example
  (:require [feuerwehr-strichliste.config :as config])

(when config/debug?
  (println "This message will appear in the browser console only on dev builds."))
```

## Production

### Changes must be backwards compatible

**The app is deployed and in use.** The tablet carries live data written by earlier versions — an
event log going back to first install, a persisted snapshot, item images — and the Supabase replica
carries rows that can never be amended. A release replaces the code; it does not replace the data,
and there is no migration mechanism.

So: new code must read old data. In practice that means never renaming or removing an event type or
one of its fields, never making an existing field required, adding new event and snapshot keys as
optional with readers that tolerate their absence, correcting mistakes with compensating events
rather than by rewriting the log, and treating `supabase/migrations/` as forward-only — a migration
that has been applied to the hosted project is never edited, only followed by a new one.

The full rule, with the reason behind each item, is in
[`CLAUDE.md`](CLAUDE.md#in-production-every-change-must-be-backwards-compatible). If a change really
does need a migration, that is a design discussion before it is a code change.

### Building a release

Before releasing, check that the release build points at the right Supabase project. The hosted
project's **public** coordinates are `:closure-defines` in
[`shadow-cljs.edn`](shadow-cljs.edn) under `:app → :release`:

```clojure
{feuerwehr-strichliste.config/supabase-url      "https://<project-ref>.supabase.co"
 feuerwehr-strichliste.config/supabase-anon-key "<anon/publishable key>"}
```

Both come from the Supabase dashboard (Settings → API). Baking them in is safe — the anon key grants
nothing on its own, since RLS denies `anon` everything and a real sign-in is still required — and it
spares an admin typing a 200-character key on a tablet keyboard. The credentials that *do* authorize
appending (the email and password) are never baked in; the admin types those in *Einstellungen*.
Apply the migrations to the hosted project (`supabase db push`) before a tablet connects to it.

Build the app with the `prod` profile:

```sh
npm install
npm run release
```

Please be patient; it may take over 15 seconds to see any output, and over 30 seconds to complete.

The `resources/public/js/compiled` directory is created, containing the compiled `app.js` and
`manifest.edn` files.
