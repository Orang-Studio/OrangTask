# OrangTask for Android

Native Kotlin/Jetpack Compose phone and Wear OS clients for OrangTask. Talk to the same backend
as the web app (REST + WebSocket), point it at your instance and go.

## Status

The phases below describe the phone client. The Wear OS companion uses
phone-only automatic authentication, described in the Wear OS section.

- **Phase 0 (done)**: auth: email/password sign-in & registration, magic link
  (request + paste-link completion), forgot/reset password, PIN unlock with
  forgot-PIN recovery, silent access-token refresh, encrypted token storage.
- **Phase 1 (done)**: tasks & lists: smart views (Today/Upcoming/Overdue/
  Assigned/All), list index + create/rename/icon/color/delete, task rows with
  swipe-to-complete/delete, quick add, full task editor (due date/time,
  priority, assignee, tags, notes, recurrence rule, subtasks), Room cache as
  the UI's source of truth, WebSocket realtime sync with reconnect, minimal
  settings (theme + sign out).
- **Phase 2 (done)**: offline mutations: a durable `pending_ops` queue
  (Room + WorkManager) replays task creates/edits/completes/deletes in order
  when connectivity returns, with tasks created offline shown immediately as
  local drafts. Search tab hitting `/api/search` (the web's ⌘K palette), with
  results deep-linking into the task sheet. Natural-language quick add
  ("report friday 5pm !high", "pay rent every month") with live parse-preview
  chips.
- **Phase 3 (this)**: list sharing (invite by email, editor/viewer roles,
  leave list) from the list menu; full settings (profile editing, PIN
  setup/removal, per-type push/email notification preferences, theme);
  webhooks manager (outgoing with event selection + test + delivery log,
  incoming with copyable URL); an Integrations section for personal API keys
  (create/revoke, shown once) that authenticate direct REST calls alongside
  the incoming webhook; notifications screen with unread bell on the smart
  views (60s poll, like the web); data tools, JSON export via the share
  sheet, JSON import, automatic backups to a folder, Google Keep import (pick the Takeout .zip, parsed on-device), and
  account deletion.
- **Phase 4 (in progress)**: GitHub/Google OAuth sign-in via a Chrome Custom
  Tab: the backend carries a `platform=android` flag through the OAuth `state`
  and, on success, redirects to the `orangtask://auth-callback` deep link with
  the token pair (handled by `MainActivity`) instead of the web app. Login
  buttons appear only for providers the backend has configured (`/auth/providers`).
  Phone and Wear release builds include Firebase configuration for native FCM
  push; the backend needs service-account credentials from the same project.
  All build types use the registered `lt.oranges.orangtask` package.

## Building

Requirements: Android Studio with JDK 17 and Android SDK 36. Use the included
Gradle 8.11.1 wrapper; dependencies are fetched automatically on first sync.

```bash
# Open the android/ folder in Android Studio and press Run, or:
cd android
./gradlew :app:assembleFullDebug     # → app/build/outputs/apk/full/debug/app-full-debug.apk
./gradlew :app:assembleFullRelease # → app/build/outputs/apk/full/release/app-full-release.apk
```

Debug APKs can be sideloaded right away. Release builds stay unsigned unless you
create `android/keystore.properties`:

```properties
storeFile=orangtask.jks
storePassword=...
keyAlias=orangtask
keyPassword=...
```

## Wear OS

`wear/` builds a separate Wear OS companion app. It requires a paired Android
phone with the updated OrangTask phone app installed. Complete sign-in and
any PIN unlock on the phone once; the watch signs in automatically through
the Data Layer background service. The phone app does not need to stay open
or be reopened for each watch launch. The watch offers automatic pairing,
retry and an explicit action to open the phone app. Password, email-code,
magic-link and PIN entry, sign-out and PIN management are handled on the phone.

The backend issues a dedicated watch session linked to the phone session.
Each device keeps its tokens encrypted locally, and the watch refreshes its
own session independently. Phone logout or revocation invalidates the linked
watch session; account changes clear the previous watch account and cache.
Temporary phone disconnection, network errors and server failures preserve a
valid saved watch session and its offline cache. Cached task views and queued
mutations remain available; server synchronization resumes when connectivity
returns. Initial pairing still requires the phone and server to be reachable.

The watch interface uses Wear Compose controls, vertically scrolling lists,
large touch targets and native watch text input. Round-screen padding and
scaling keep content clear of the curved edges; crown or rotating-bezel input
scrolls the lists. The phone activity is excluded from this module and replaced
by `WearMainActivity.kt`.

The watch client includes smart task views and lists, natural-language quick
add, completion and task editing (title, notes, priority, due date, recurrence,
assignee, tags and subtasks), list management/sharing, search, scratchpads,
notifications, profile settings, notification preferences and languages.
Integration and account administration screens can be opened on the paired
phone from Settings, alongside login and PIN management.

```bash
cd android
./gradlew :app:assembleFullDebug :wear:assembleDebug
# Pair the Wear OS watch/emulator with the phone, then connect both to adb.
adb devices
adb -s PHONE_SERIAL install -r app/build/outputs/apk/full/debug/app-full-debug.apk
adb -s WATCH_SERIAL install -r wear/build/outputs/apk/debug/wear-debug.apk
```

Select the `wear` run configuration in Android Studio when deploying directly
to a watch. The debug package is `lt.oranges.orangtask.debug`; the release
package is `lt.oranges.orangtask`, matching the phone client. Both installations
must also use the same signing certificate: pair debug with debug, or matching
signed release builds. An older phone app without the companion service cannot
approve watch sign-in. The watch manifest requires `android.hardware.type.watch`
and declares `com.google.android.wearable.standalone=false`.

For background-delivery tests, close the phone Activity or kill its background
process normally. Android Force Stop places the package in a stopped state,
which can prevent background delivery until the user interacts with the phone
app again. This OS restriction differs from simply closing the app.

```bash
./gradlew :wear:assembleRelease   # → wear/build/outputs/apk/release/wear-release.apk
./gradlew :wear:bundleRelease     # → wear/build/outputs/bundle/release/wear-release.aab
```

Watch releases use the same `keystore.properties` as the phone. Their version
codes are the configured phone code plus `10_000_000`, so the two form factors
have distinct codes. In Play Console, opt the existing application into the
Wear OS form factor and upload the watch bundle to its Wear OS release track;
the phone and watch artifacts are released separately. See Google's
[Wear OS packaging guidance](https://developer.android.com/training/wearables/packaging).

When testing layouts, include both a small round Wear OS emulator and a larger
round or square one, check the first/last scroll items, long translated labels,
larger text, swipe-back and text input with the keyboard visible.

```bash
./gradlew :wear:testDebugUnitTest :app:testFullDebugUnitTest :app:testFossDebugUnitTest :wear:lintDebug
```

The [visual verification captures](wear/screenshots/README.md) cover circular
192 dp and 228 dp layouts, font scale 1.3, rotary scrolling and task-row completion.
The phone-only pairing screen and signed release startup are also checked.
Authenticated companion delivery, server synchronization and notification
delivery require a paired phone and a test account. The watch module's
lint baseline records existing missing translations and plural-format issues
in the shared phone resources; new watch issues are checked normally. Built-in
language resources remain bundled for the watch's language switcher.

## Server

The app targets `https://task.oranges.lt` by default, change `API_BASE_URL`
in `app/build.gradle.kts` and `wear/build.gradle.kts` to point at your own instance.

The backend must include the native-client auth support from this repo
(`backend/src/routes/auth.ts`): the `X-Platform` header makes auth endpoints
return tokens in the JSON body, and `/api/auth/refresh` accepts the refresh
token as a bearer header. Watch authentication additionally requires
[`012_companion_sessions.sql`](../backend/src/db/migrations/012_companion_sessions.sql)
for linked device sessions and the `POST /api/auth/companion-session`
endpoint from the current backend. Deploy the migration and endpoint before
using automatic watch sign-in; installing APKs alone does not add server support.

Debug builds allow cleartext HTTP so you can develop against a local backend
(`http://10.0.2.2:3001` from the emulator).

## Architecture

Two application modules, with shared sources organized by feature:

- `app`: the phone application and the shared feature/domain sources.
- `wear`: a watch entry point and Wear Compose interface. It compiles the
  existing sources (excluding the phone `MainActivity.kt`) and resources so
  repositories, Room schemas, auth and replay behavior stay identical.

- `core/network`: Retrofit/OkHttp + kotlinx.serialization; `AuthInterceptor`
  adds `X-Platform: android` and the bearer token; `TokenAuthenticator`
  silently refreshes on 401 and retries (mirrors the web's `auth:expired`
  flow). Tokens live in `EncryptedSharedPreferences` (`TokenStore`).
- `core/db`: Room cache of the server data. Task rows are denormalized the
  way the API returns them (tag names/ids, assignee, subtask count on the
  row); smart views run as local queries over it, so screens render instantly
  and offline from the last sync.
- `core/ws` + `core/sync`: OkHttp WebSocket to `/ws?token=…` with exponential
  backoff; `SyncCoordinator` full-refreshes on every (re)connect, applies
  complete event payloads directly and debounces a refetch behind every event
  (the web's invalidate-on-event, made durable).
- `auth`: shared session repository and phone login/PIN screens. The phone PIN
  gate mirrors the server's 7-day `pin_ok` cookie with `pinVerifiedUntil`.
- `companion`: persisted Data Layer authentication requests/state, a manifest
  `WearableListenerService` and WorkManager retries. The phone approves a
  dedicated watch session; trusted watch sessions have no local PIN form.
- `tasks` / `lists`: repositories with optimistic mutations (apply to Room,
  call the API, roll back on failure) and the task/list screens; one
  parameterized `TaskListScreen` serves the smart views and list detail.
- `home`: `MainScaffold`: bottom tab bar (Today / Lists / + / Search /
  Settings) and the signed-in NavHost; sync runs only while it is started.
- `ui/theme`: design tokens ported from `frontend/tailwind.config.js`
  (orange/ink scales, DM Sans, sharp corners), dark by default.
- `navigation`: the session state (`Loading / LoggedOut / RequiresPin /
  Active`) picks the visible surface, like the web `AuthGate`.

## Flavors and F-Droid

| Flavor | Push | Watch pairing | Ships to |
| --- | --- | --- | --- |
| `full` | Firebase Cloud Messaging | yes | GitHub releases, Google Play |
| `foss` | none, changes are fetched about every 15 minutes | no | GitHub releases (`-foss.apk`), F-Droid |

`foss` has no proprietary libraries. Google code lives only in `app/src/full`, and the
`foss` versions of the same classes are in `app/src/foss`. CI builds both and fails if a
Google class ends up in the `foss` APK.

F-Droid rebuilds the tagged commit and ships our signed `-foss.apk` only if its own build
is identical. Before a release:

- set the version name and code in `app/build.gradle.kts` and `wear/build.gradle.kts`,
  F-Droid reads them from there and CI fails if the tag does not match
- add `fastlane/metadata/android/<language>/changelogs/<versionCode>.txt`, 500 characters
  at most
- do not move a tag or replace the APK after the release

Store texts and screenshots are in `fastlane/metadata/android/`. The build recipe lives in
[fdroiddata](https://gitlab.com/fdroid/fdroiddata) as `metadata/lt.oranges.orangtask.yml`.
