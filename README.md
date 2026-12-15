<p align="center">
  <img src="docs/logo.svg" width="104" alt="The Tick icon: a yellow map pin with a check mark on slate blue">
</p>

<h1 align="center">Tick</h1>

<p align="center">
  <b>Your own free to-do app, for the web and Android.</b><br>
  With reminders that know where you are.
</p>

> [!NOTE]
> **What you're getting**
> - 💸 **Free:** no subscription, no ads, no company that can switch it off.
> - 🤖 **Android:** an app with a home-screen widget and reminders by place. 🍎 **iPhone and iPad:** the [web app](docs/iphone.md), with reminders by time but **no reminders by place**. 🌐 Any browser works too, also offline.
> - 🛠️ **Someone sets it up once** on a computer, in [about 15 minutes](#get-your-own-in-about-15-minutes): Claude Code does the work, on a free Cloudflare account. After that, everyone just uses the app. Not technical? Ask whoever helps you with computers to do this step.
> - 📲 **Already have a Tick address?** [Download the Android app](https://github.com/DioVayne/tick/releases/latest/download/Tick.apk), open it and type that address.

<p align="center">
  <img src="docs/screenshots/hero.png" width="880" alt="Three phones with Tick in dark mode on a slate blue card: the Home list, the task Buy groceries with a reminder at 17:30, a place reminder at the supermarket and shared with Sanne, and the shared list Weekend in the Ardennes with who is on what"><br>
  <sub>Your lists, a task with a time <i>and</i> a place, and a list you share with friends.</sub>
</p>

## 📍 Reminders by place

<img src="docs/screenshots/feature-places.png" width="880" alt="On a green card: the place picker on a phone, with a ring around the circle on the map and that circle magnified beside it: the pin at the supermarket and the area that counts as arriving. A label says Android app.">

Your shopping list pops up as you walk into the supermarket. The screws, the moment you park at the hardware store. The parcel, as you step out the door.

Pin a place on the map, set the radius and choose **on arrival** or **on leaving**. Favorite places are one tap away, and a task can have a time *and* a place. Driving or cycling? Turn on *On time on the road* in the Android app and Tick makes the circle bigger, so the reminder is not late. Your phone watches the places itself and only tells Tick that a reminder went off: there is no log of where you have been.

<sup>Remember <a href="https://www.howtogeek.com/google-killed-an-essential-keep-notes-feature-but-its-part-of-a-bigger-problem/">Google Keep</a> had this, until they took it away? Reminders by place need the Android app. More in [Places](docs/places.md).</sup>

## 👥 Share with the people you live with

<img src="docs/screenshots/feature-sharing.png" width="880" alt="On a blue card: the shared list Weekend in the Ardennes on a phone, with a ring around Board games and that task magnified beside it: Sanne is on it, and above it Groceries for Friday with a Take it button. A label says Web and Android.">

Your partner, friends or family each get their own account on your Tick. **Share a whole list**, like the groceries for the house or the packing list for a weekend away: everyone adds and ticks off. Tap **Take it** and the others see *Sanne is on it*, so nobody buys the board games twice. Ticked-off tasks show who did it and when.

**Or share one task**: as one task (done is done for everyone), or as a copy for each person so you see how far the others are. A reminder on a shared task reaches everyone on it. More in [Sharing](docs/sharing.md).

## ⚡ Old tasks get a second chance

<img src="docs/screenshots/feature-tickmanager.png" width="880" alt="On an amber card: the Tickmanager on a phone, with a ring around the task Clean out the shed and that part magnified beside it: in the list Home, not looked at for 4 months, with the buttons Schedule, Move to top, Leave it and Delete. A label says Web and Android.">

Every list has them: tasks that sank to the bottom months ago. The **Tickmanager** brings them back one at a time, oldest first, and you decide in one tap: **schedule** it, **move it to the top**, **leave it** or **delete** it.

A button shows how many are waiting (**Tidy up** at the bottom of your phone). Pinned, repeating and planned tasks stay out of it, and you choose which lists take part. More in [Tickmanager](docs/tickmanager.md).

## Also in the box

<table>
  <tr>
    <td width="33%" valign="top"><img src="docs/screenshots/tile-calendar.png" width="260" alt="The calendar: a month grid of November 2026 with bars on the days that have reminders"><br><b>📅 <a href="docs/reminders.md">Calendar</a></b><br>A month grid with your reminders.</td>
    <td width="33%" valign="top"><img src="docs/screenshots/tile-agenda.png" width="260" alt="The agenda: an overdue task, then today with times"><br><b>🗓️ <a href="docs/reminders.md">Agenda</a></b><br>Everything ahead, day by day.</td>
    <td width="33%" valign="top"><img src="docs/screenshots/tile-reminders.png" width="260" alt="Remind me: your days side by side in half hours, with your appointments, a suggestion with a star and Set for tomorrow 10:00 at the top"><br><b>🔔 <a href="docs/reminders.md">Reminders</a></b><br>Your week in half hours: tap one and it's set.</td>
  </tr>
  <tr>
    <td valign="top"><img src="docs/screenshots/tile-repeat.png" width="260" alt="The repeat picker with Every week on Wednesday selected"><br><b>🔁 <a href="docs/reminders.md">Repeating</a></b><br>Every week on Wednesday, until a date if you like.</td>
    <td valign="top"><img src="docs/screenshots/tile-subtasks.png" width="260" alt="Paint the bathroom with 2/4 and its two open subtasks"><br><b>☑️ <a href="docs/tasks-and-lists.md">Subtasks</a></b><br>2/4 done, right in the list.</td>
    <td valign="top"><img src="docs/screenshots/tile-attachments.png" width="260" alt="A task with a photo of three paint colours as an attachment"><br><b>📎 <a href="docs/tasks-and-lists.md">Photos and files</a></b><br>Add them to any task.</td>
  </tr>
  <tr>
    <td valign="top"><img src="docs/screenshots/tile-swipe.png" width="260" alt="A task being swiped to the right, with a folder behind it to move it to another list"><br><b>👆 <a href="docs/tasks-and-lists.md">Swipe</a></b><br>Right to move it to another list, left to delete.</td>
    <td valign="top"><img src="docs/screenshots/tile-drag.png" width="260" alt="A task being dragged to another place in the list"><br><b>↕️ <a href="docs/tasks-and-lists.md">Drag and drop</a></b><br>Put your tasks in the order you want.</td>
    <td valign="top"><img src="docs/screenshots/tile-group-tasks.png" width="260" alt="Copies of a task for Alex, Sanne and you, with Sanne done"><br><b>👪 <a href="docs/sharing.md">Group tasks</a></b><br>Everyone their own copy; see who is done.</td>
  </tr>
  <tr>
    <td valign="top"><img src="docs/screenshots/tile-driving.png" width="260" alt="Driving mode detected, with Not now and Never"><br><b>🚗 <a href="docs/driving-mode.md">Driving mode</a></b><br>Big and simple while you drive, nearby tasks first.</td>
    <td valign="top"><img src="docs/screenshots/tile-offline.png" width="260" alt="Not saved yet, no connection, above the list"><br><b>✈️ <a href="docs/tasks-and-lists.md">Works offline</a></b><br>Changes are sent when you are back online.</td>
    <td valign="top"><img src="docs/screenshots/tile-light-mode.png" width="260" alt="The Home list in light mode"><br><b>☀️ <a href="docs/settings.md">Light or dark</a></b><br>And colour themes, such as <i>Retro 70s</i>.</td>
  </tr>
</table>

And: a [home-screen widget](docs/android.md) on Android, pinning, search, notes in markdown with checklists, a trash that keeps tasks for 30 days, a daily nudge for overdue tasks, [import from TickTick and Todoist](docs/importing.md), English and Dutch, and an [MCP server](docs/integrations.md) so Claude can manage your tasks.

<sub>The screenshots use made-up demo tasks. How they are made: [docs/screenshots/src](docs/screenshots/src/README.md).</sub>

## Get your own in about 15 minutes

You don't need to be a developer. Open [Claude Code](https://claude.com/claude-code) in an empty folder and paste:

> Clone https://github.com/DioVayne/tick into this folder and set up Tick for me.

Claude asks a few questions (language, time zone, Android app or not), sets everything up on your free Cloudflare account and gives you your own link. Prefer doing it by hand? Follow [SETUP.md](SETUP.md). The details are under [How to install](#how-to-install-short-version) below.

> [!TIP]
> On Android, [download the app](https://github.com/DioVayne/tick/releases/latest/download/Tick.apk), open it and type the address of your Tick. The app tells you when there is an update. On an iPhone, put Tick on your home screen from Safari: see [iPhone and iPad](docs/iphone.md).

<details>
<summary><b>All features</b>, with a page in the <a href="docs/README.md">user guide</a> for each topic</summary>

- **[Places](docs/places.md):** a notification when you arrive at or leave a place, set on a map, with favorite places; *Notify again* when you want it once more, and *On time on the road*, which makes circles bigger while you drive or cycle so the notification is not late (with the Android app).
- **[Tasks and lists](docs/tasks-and-lists.md):** lists, one level of subtasks with a counter (2/4), drag to sort (on a phone: hold and drag), swipe on a phone, search, pinning, notes in markdown with clickable checklists, optional photos and files (stored in Cloudflare R2, photos lose their EXIF data), and a trash that keeps deleted tasks for 30 days. Works offline as an installable web app; changes sync when you are back online.
- **[Reminders](docs/reminders.md):** web push at a time, repeating (daily, weekly, monthly, yearly, custom rules, until an end date if you like), a daily notification for overdue tasks with *Done* and *Tomorrow*, a calendar with a month grid and agenda, and a counter on the app icon.
- **[Sharing](docs/sharing.md):** several accounts on one Tick; share a whole list (everyone adds and ticks off, *Take it* puts a task on your name, ticked-off tasks show who did it), or share one task as a shared task (done is done for everyone) or as linked copies where you see how far the others are.
- **[Tickmanager](docs/tickmanager.md):** tasks you have not looked at in a while come back one by one (after 14 days, or 30 after a tidy-up), oldest first; schedule, move to the top, leave or delete; skip lists you do not want in it.
- **[Driving mode](docs/driving-mode.md):** when Tick notices you are driving, a bigger, simpler view with nearby tasks first; *Not now* or *Never*.
- **[Android app](docs/android.md):** place reminders (on time on the road too), a resizable home-screen widget (tick off with 6 seconds to undo, quick add, a list or *Today* per widget), notifications as Tick instead of Chrome, and an update check. [Download it](https://github.com/DioVayne/tick/releases/latest/download/Tick.apk).
- **[iPhone and iPad](docs/iphone.md):** Tick on your home screen from Safari, with notifications (iOS 16.4 or newer); no reminders by place.
- **[Settings](docs/settings.md):** theme, colour theme (such as *Retro 70s*) and your own background photo, text size, language per device, time zone, password, keys, your devices, backup and restore, and importing from TickTick or Todoist. After the install you rarely need the config again.
- **[Integrations](docs/integrations.md):** an MCP server so Claude can manage your tasks, an inbox API for automations, a Home Assistant package, and a fallback webhook.
- Desktop layout with a sidebar and a detail panel; a full-screen task view on mobile. Confetti when you tick off a task (not when your device asks for reduced motion).
- English and Dutch; your own time zone.

</details>

## For the person setting it up

### What you need
1. [Claude Code](https://claude.com/claude-code) (or do it by hand with [SETUP.md](SETUP.md)).
2. A free [Cloudflare](https://dash.cloudflare.com/sign-up) account. No credit card needed. Only if you turn on photos and files on tasks (optional) does Cloudflare ask for a payment method on file (Cloudflare R2, see step 11 of [SETUP.md](SETUP.md)).
3. [Node.js](https://nodejs.org) 22 or newer and [git](https://git-scm.com). Claude Code checks this and tells you if something is missing.

### How to install (short version)
1. Make a free Cloudflare account and open **Workers & Pages** once in the dashboard, so your account gets its `workers.dev` address.
2. Open Claude Code in an empty folder that is **not** inside Google Drive, OneDrive or Dropbox (npm does not work well there).
3. Paste this:
   > Clone https://github.com/DioVayne/tick into this folder and set up Tick for me.
4. Answer Claude's questions: language, time zone, contact email, and whether you want the Android app and attachments.
5. When Claude asks, log in to Cloudflare in the browser window that opens, and type your own password in the terminal (`npx wrangler secret put LOGIN_PASSWORD`). Claude never sees it.
6. Open the URL Claude gives you, log in with an empty email address and that password, and turn on notifications under **⚙ Settings**.

Updating later: open the folder in Claude Code and say *"update Tick"*.

<details>
<summary><b>For developers</b>: how it is built, commands, tests, the database and security</summary>

### Built with
A Cloudflare Worker ([Hono](https://hono.dev)) with D1, static assets and a cron trigger. The web app is vanilla JavaScript without a build step. Push through [@pushforge/builder](https://www.npmjs.com/package/@pushforge/builder), maps through [Leaflet](https://leafletjs.com) and OpenStreetMap.

### Commands
| | |
|---|---|
| `npm run dev` | Run locally on `http://127.0.0.1:8787` (copy `.dev.vars.example` to `.dev.vars`; `DEV_AUTH_BYPASS=1` skips the login, but only on `localhost` and `127.0.0.1`) |
| `npm run db:migrate:local` | Apply migrations to the local D1 (do this before `npm run dev`) |
| `npm run db:migrate` | Apply migrations to your production D1 |
| `npm run typecheck` | Check TypeScript (`src` and `test`) |
| `npm test` | Tests in the Workers runtime with a local D1 |
| `npm run deploy` | Deploy (run `npm run db:migrate` first) |
| `npm run vendor` | Copy `sortable.min.js`, `leaflet.js` and `leaflet.css` from `node_modules` to `public/` |
| `node scripts/gen-vapid.mjs` | New key pair for web push |
| `node scripts/import-ticktick.mjs <csv>` | Turn a TickTick backup into `import.sql` (the app can also import it: Settings → Data) |

### Tests
- Vitest stays on 4.1: with Vitest 5, `@cloudflare/vitest-plugin` 1.4 crashes on Windows ("File path must be a file: URL").
- The tests use your `wrangler.jsonc` when it exists and `wrangler.example.jsonc` otherwise (as in CI).

### Database and migrations
The schema lives in `migrations/` and is applied with `wrangler d1 migrations apply` (`npm run db:migrate`). A schema change is always a new file (`0006_….sql`); existing migrations are never edited.

### Security
- Your own login, no Cloudflare Access: email address and password on `/login`, then an HttpOnly cookie for 30 days, renewed automatically when you use Tick in the second half of that period.
- At most 5 login attempts per minute per IP (Workers Rate Limiting), then a 429.
- Android: `Authorization: Bearer <key>` with a key you make in the app (or the old `API_TOKEN`): full access to the tasks, but not to settings, keys or your password.
- Automations: an inbox key (or the old `INBOX_TOKEN`), only `POST /api/inbox`; everything else gives a 403.
- Keys are stored as a SHA-256 hash only and shown once; you can revoke them in the app. The password you set in the app is stored as a PBKDF2 hash.
- A strict Content-Security-Policy (no inline code), plus `X-Content-Type-Options`, `Referrer-Policy` and `Permissions-Policy` on every response.
- Without `SESSION_SECRET`, or without any password (none set in the app and no `LOGIN_PASSWORD`), nobody can log in (fail closed).
- **Log out on other devices:** Settings → Account. **Forgot your password:** see "Good to know" in [SETUP.md](SETUP.md).

### Contributing
Issues and pull requests are welcome. Every visible text goes into `public/i18n.js` in both `en` and `nl`; run `npm run typecheck` and `npm test` before you open a pull request.

</details>

## License
[MIT](LICENSE)
