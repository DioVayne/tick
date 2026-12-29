# How the screenshots are made

The images in `docs/screenshots/` are made from a local Tick filled with demo data. Nothing here is real data.

Two folders are involved: **the repo** (a copy outside any synced drive, for example `C:\dev\tick-readme`, where Tick runs) and **a scripts folder** with `playwright@1.56` and `sharp@0.34` in its `node_modules`, where you copy the `.mjs` files from here and run them (`import 'playwright'` is resolved from the script's own folder).

1. **A local Tick** (in the repo): `npm ci`, put `DEV_AUTH_BYPASS=1` in `.dev.vars`, and turn on `r2_buckets` in `wrangler.jsonc` (the demo task has a photo; local R2 needs no bucket and no payment method).
2. **A fresh database** (in the repo, Tick stopped): `bash docs/screenshots/src/reset.sh <state-dir>`. It loads `demo-users.sql`: Robin, Sanne and Alex with their demo keys. **Local only.**
3. **Demo tasks.** Start Tick with the login bypass *off*, so Sanne and Alex act as themselves (in the repo):
   `npx wrangler dev --port 8801 --persist-to <state-dir> --var DEV_AUTH_BYPASS:0`.
   Run `node seed.mjs` in the scripts folder. Then, in the repo, make the Tickmanager tasks old and fix the times things were ticked off:
   `npx wrangler d1 execute DB --local --persist-to <state-dir> --file docs/screenshots/src/seed-old.sql`.
   The dates in `seed.mjs` fit a clock of 3 November 2026; seeding on another day can leave "ticked off" times in the future.
4. **Raw screens.** Restart Tick with the bypass on (without `--var`), so the browser is Robin. In the scripts folder: `node shots.mjs <repo>/docs/screenshots/src/raw [scene ...]` takes the scenes listed in `shots.mjs` (phone 390×844 and desktop 1280×800, both at 2×, clock fixed at 3 November 2026, 16:20, Europe/Amsterdam).
5. **Framing.** In the scripts folder: `node compose.mjs <repo>/docs/screenshots [name ...]` renders `compose.html` (phone frames, close-ups, tiles) to the transparent PNGs in `docs/screenshots/`, compressed to palette PNGs with `sharp`.

On a machine without the Playwright browsers, set `TICK_CHANNEL=chrome` to use the installed Chrome for `seed.mjs`, `shots.mjs` and `compose.mjs`. After a change to the app, look at every raw screen before framing: the crops in `compose.mjs` are in CSS pixels of the screen and move when the layout does (for example the bar at the bottom, or a block above the list).

The Android widget is not in the images: the app only talks to Tick over HTTPS, and the local Tick is HTTP.

## The pictures for Google Play
`store/google-play/nl/` and `en/` show the **native app**, taken on an emulator. The files are `play-seed.mjs` (the invented people and tasks, the same scenes in Dutch and English), `play.html` and `play-compose.mjs` (the frame, the headings and the feature graphic). The clock of the pictures is Tuesday 12 January 2027; for another day change the dates in `play-seed.mjs`.

1. **A local Tick** with its own empty state (`--persist-to <state>`), `r2_buckets` on, `TIMEZONE` Europe/Amsterdam and `DEV_AUTH_BYPASS:0`. After the migrations: `PLAY_PW=<password> node play-seed.mjs users > users.sql` and load it with `wrangler d1 execute tick --local --file users.sql`; start Tick and run `PLAY_PW=<password> node play-seed.mjs seed http://localhost:8790`; then load the output of `node play-seed.mjs after` the same way.
2. **The app**: a debug build of the Play variant (`-PtickPreset=play :tick:assembleDebug`) in which, in a throwaway checkout only, `https://app.ticktodo.nl` in `android/tick/build.gradle` is the local address, and `whoAndWhere` in `OwnSettings.kt` shows `app.ticktodo.nl` for it (the first row of Settings). Never a release build: that one talks to the real Tick.
3. **An emulator** (Android 16, `-d pixel_6`; see "Trying the app on an emulator" in `ARCHITECTURE.md`) with `wm size 1080x2466`, `cmd uimode night yes`, all permissions of the app granted (also `SCHEDULE_EXACT_ALARM` and the battery exception), `adb reverse tcp:8790 tcp:8790`, `settings put global auto_time 0` and `cmd alarm set-time <ms>`. Set the clock once, right after the start: moving it back later made Android hang. Language: `cmd locale set-app-locales <app> --locales nl-NL` or `en-GB`.
4. **The screens**: log in as `sam-nl@example.test` or `sam-en@example.test`, open What's new once (its dot goes), hide the calendar tip, and save each screen with `screencap` as `<nl|en>-<name>.png` (the names are in `play-compose.mjs`). Driving mode comes on by itself after half a minute of `adb emu geo fix <lng> <lat> 5 8 20` with moving coordinates; do that one last.
5. **Framing** on a Windows 11 computer (the headings are in Segoe UI Variable Display, which only Windows has; the script stops without it): in the scripts folder, `node play-compose.mjs <repo> <folder with the screens> <out>`, with Playwright's own Chromium (`npx playwright install chromium`; the installed Edge refused to start this way). Copy the pictures to `store/google-play/`.
