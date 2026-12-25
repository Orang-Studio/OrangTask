<div align="center">

### OrangTask
A self-hosted task manager with web, Android, Wear OS and real-time sync<br>
Lists, smart views, sharing, natural language quick-add, offline queue and push<br>

[task.oranges.lt](https://task.oranges.lt)

</div>

---

### What's in here

| Folder      |                    What it is                          |
| ----------- | ------------------------------------------------------ |
| `backend/`  | Bun + Hono + Postgres API, WebSocket sync, web push |
| `frontend/` | React + Vite + Tailwind PWA |
| `android/`  | Native phone and Wear OS apps (Jetpack Compose, Room, Hilt) |
| `desktop/`  | Native Linux app (Qt 6 + QML, C++), tray popup and KRunner search |
| `mcp/`      | Local MCP server so Claude Code can read and edit your tasks |

### Features

- Lists with icons and colors, plus smart views (today, week, overdue, assigned, all)
- Share a list with anyone, roles for owner, editor and viewer
- Quick-add that parses text like `report friday 5pm high priority`, in English and Spanish
- Recurring tasks via RRULE
- Exact reminders that ring and vibrate on Android at the minute you set, also while locked
- Claude and ChatGPT connectors to list, create, edit, complete and delete tasks
- One-click demo account on every sign-in screen, deleted after 7 days
- English, Chinese (Simplified), Italian, Latvian, Lithuanian, Polish, Russian, Spanish and Ukrainian
- Real-time sync over WebSocket, offline queue that flushes on reconnect
- Web push and native Android push (FCM)
- Command palette, keyboard shortcuts, light and dark themes
- Personal API keys and outgoing webhooks for n8n, Zapier or your own scripts
- Full JSON export and import, plus import from Google Keep (Google Takeout export)
- GitHub trackers for issues, pull requests and security alerts, synced into a GitHub list
- Scratchpads for plain notes with basic formatting

### Hosted version

[task.oranges.lt](https://task.oranges.lt) is the hosted version. It is free and needs no server or PC.

### Self-hosting

```bash
git clone https://github.com/Orang-Studio/OrangTask
cd OrangTask
cp backend/.env.example backend/.env
```

Fill in `backend/.env`, at minimum `DATABASE_URL`, `REDIS_URL` and `SESSION_SECRET`.
OAuth, email and push are all optional, the app runs without them.

```bash
docker compose up -d
```

Or run it directly:

```bash
cd backend  && bun install && bun run src/index.ts
cd frontend && bun install && bun run dev
```

`nginx.example.conf` has a reverse proxy config that handles the `/ws` upgrade.

### Android

Open `android/` in Android Studio and run. Android builds include the OrangTask
Firebase configuration and apply the Google Services plugin. All build types
use the `lt.oranges.orangtask` package. The backend needs matching
`FCM_PROJECT_ID`, `FCM_CLIENT_EMAIL` and `FCM_PRIVATE_KEY` credentials to send
native push.

The `android/wear/` module is the Wear OS companion version, with a watch
interface that accounts for round screens and crown scrolling. Install the
updated phone and watch apps with matching package names and signing keys,
then sign in and unlock OrangTask on the phone. The watch signs in
automatically in the background; the phone app does not need to remain open
or be reopened for each watch launch. Login and PIN management stay on the
phone. The watch keeps its own encrypted session, offline cache and server
sync; phone logout revokes its linked watch session.

Deploy the current backend with
[`012_companion_sessions.sql`](backend/src/db/migrations/012_companion_sessions.sql) and
`/api/auth/companion-session` before using watch authentication.
Build both clients with `cd android && ./gradlew :app:assembleFullDebug :wear:assembleDebug`,
then install each APK on its device. See
[`android/README.md`](android/README.md#wear-os) for installation and release
details.

### Desktop (Linux)

`desktop/` is a native Qt 6 client made for KDE Plasma on Wayland. It is not a
web wrapper. It keeps the web app's look and adds the things a browser can't do:

- A tray icon with a live badge. Click it for a small task list:
  - Clicking a task completes it.
  - Hovering a list chip switches lists.
  - A field at the bottom adds a task.
- Middle-click the tray icon, or run `orangtask --quick-add`, to add a task from anywhere.
- Native reminder notifications with Complete and Snooze buttons.
- Search your tasks from KRunner.
- An offline cache and queue.
- Drag and drop capture.
- A scratchpad sticky note.

| Tray popup | Main window |
| --- | --- |
| <img src="desktop/screenshots/popup-today.png" width="260"> | <img src="desktop/screenshots/main-task-detail.png" width="520"> |

More in [`desktop/screenshots/`](desktop/screenshots/). They are rendered by
`orangtask --screenshots <dir>` from a throwaway demo profile.

```bash
cd desktop
cmake -B build -G Ninja -DCMAKE_INSTALL_PREFIX=/usr
cmake --build build && ctest --test-dir build
sudo cmake --install build
```

Arch users can build `desktop/packaging/arch/PKGBUILD` with `makepkg -si`.
`ORANGTASK_URL` points the app at a self-hosted server (default `https://task.oranges.lt`).

### Translations

Community translations are managed in [Weblate](https://oranges.lt/translate/projects/orangtask/).
English is the source locale for both clients. To pull a published locale into
the web and Android trees:

```bash
cd frontend
WEBLATE_LOCALES=lt npm run i18n:pull
```

### Import and export

[docs/json-format.md](docs/json-format.md) describes the JSON file, with a sample you can import.

### Claude and ChatGPT

The server has a remote MCP endpoint at `/mcp` with OAuth sign-in, so no API key is needed.
On the hosted version the URL is `https://task.oranges.lt/mcp`.

- **Claude**: Settings → Connectors → Add custom connector, then paste the URL.
- **ChatGPT**: open [chatgpt.com/plugins](https://chatgpt.com/plugins), press plus, choose Add custom MCP server, then paste the URL.

Sign in to OrangTask when asked and press Allow. Connected apps are listed under
Settings → Integrations, where you can remove them. If you self-host, set `API_URL` to the
public HTTPS address and let `/mcp`, `/oauth/` and `/.well-known/` through any bot protection.

### Claude Code integration

`mcp/` is an MCP server that exposes your tasks over the personal API key. See
[mcp/README.md](mcp/README.md) for setup.

### Requirements

- Bun 1.1+ (or Node 18+)
- PostgreSQL 14+
- Redis 6+
- JDK 17 and Android SDK 36 for the Android and Wear OS apps
- Qt 6.4+ (Base, Declarative, SVG, WebSockets), CMake 3.21+ and QtKeychain for the desktop app; LayerShellQt optional

<div align="center">

GPL-3.0 licensed<br>
Made with Love ❤️

</div>
