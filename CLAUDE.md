# Tick

A self-hosted to-do app on Cloudflare (Worker + D1 + a PWA in `public/`). How it works: [ARCHITECTURE.md](ARCHITECTURE.md).

## Setting up or updating an instance
Use the skill `setup-tick` (`.claude/skills/setup-tick/SKILL.md`); it follows [SETUP.md](SETUP.md).

## Rules for changes
- **Config is local.** `wrangler.jsonc` belongs to the person running Tick and is not in git; `wrangler.example.jsonc` is the template. A new setting goes into both (the example with a safe default and a comment) and into the `Env` type in `src/index.ts`.
- **Texts:** every visible text goes through `public/i18n.js`, with an `en` and an `nl` value (`test/i18n.test.ts` checks that both have the same keys). Server errors throw `HttpError(status, key, vars)`, never a sentence.
- **Migrations:** a schema change is a new file in `migrations/` (`0006_….sql` and up); never edit an existing migration.
- **PWA:** no build step and no inline scripts or styles (CSP). When you add a module to the app, add it to `SHELL` in `public/sw.js` and bump `CACHE` (`test/offline.test.ts` checks the list).
- **Time:** store UTC; times without a zone and repeat rules use `TIMEZONE` (`setTimeZone` in `public/repeat.js`).
- **What's new:** a change people can see also gets a short sentence in `public/news.js` (in today's version, or a new version on top, named after the day it goes live; at most four per version), with an `en` and `nl` key in `public/i18n.js`. Plain words for users; nothing that only the administrator sees.
- **Docs:** a new or changed feature also updates its page in the user guide in `docs/` (index: `docs/README.md`, in English, for people using Tick) and, when it changes how Tick is built, `ARCHITECTURE.md`. A new topic gets its own page and a row in the index.
- **Website:** a new or changed feature people can see also goes on the website in `site/public/` (served on ticktodo.nl; see the Website section of `ARCHITECTURE.md`), in **both** `index.html` (NL) and `en/index.html` (EN):
  - a tile with emoji and an expandable story with a screenshot, in "Alle functies";
  - a row in the "Wat werkt waar" table when it differs between web, Android, iPhone and self-hosted;
  - an FAQ entry if it raises an obvious question.
  - **Screenshots:** a change that alters what a screen looks like also gets new screenshots in `site/public/img/app/` for every tile or story that shows that screen (NL `nl-*.webp` and EN `en-*.webp`), with an updated `alt` in both pages. Check each one: it shows the feature, matches the current app, is readable on a phone, has no personal data, and the EN one is in English. How to make them: "Screenshots" in the Website section of `ARCHITECTURE.md`. If you can't make a good one (e.g. Android-only), say so to the owner.
  Same CSP rules as the PWA. `test/site.test.ts` checks that NL and EN match; a new section anchor goes into its NL→EN map. The copy lives in `docs/superpowers/specs/2026-11-09-website-copy.md`. Never promise what the app doesn't do.
  - **The site texts are edited live** by the owner via `/beheer` (mini-CMS, see `ARCHITECTURE.md`). An edit in KV wins over the HTML, so git can lag behind what is live. Before changing site texts, write the live edits back into the HTML with `site/cms-sync.mjs` (`--site-dir <deploy folder>`): first a dry run, then `--write`; commit, deploy the site, and only then `--clear` (removes from KV exactly the keys that now equal the HTML). Then make your change in the HTML. Report the script's "let op: alleen NL/EN aangepast" lines to the owner with a proposal for the other language; don't translate on your own.
  - A new text block gets `data-edit="key"` + `data-edit-label="Dutch name"`; the EN page uses the same key with `en-` in front. Never nest them, and don't put them on text a script fills in. Renaming or removing a key orphans its saved edit (the page falls back to the HTML).
  - NL and EN can drift apart through the CMS (an edit to one language only); the tests can't see that.
- **Owner's dashboard (only on the owner's server `think`):** when a change alters the explanation, steps or tasks of a feature, update `/srv/dev/think/tick-dashboard/inhoud.json`, set `bijgewerkt` to today, then commit and push in `/srv/dev/think`. A builder (task with a `Q-n`) doesn't do this itself but names it in its `ready --note`; the Manager does it after landing.
- **Google Play:** after every change, say which Play step it needs (no release / Play Console only / new build / build + Play Console), using [store/google-play/README.md](store/google-play/README.md). A new Android permission or a new kind of data always means Play Console work: tell the owner the exact steps.
- **Verify:** `npm run typecheck` and `npm test` must pass. For UI changes also check the app in the browser with `npm run dev`.
- **GitHub:** the repo is public. Never commit `wrangler.jsonc`, secrets, keys or personal data.
  0. **Builder for the Manager** (your task has a `Q-n`, you work in a worktree under `/srv/dev/wt/`): commit on your own branch, run `node tools/ideas.mjs ready --title "…" --note "…"` in your worktree, end with `READY Q-n` and stop. Never merge, push or land yourself; the Manager does that.
  1. Otherwise, when a change is finished and verified, commit it on `main` and push to `origin`.
- **Deploy:** `npm run db:migrate`, then `npm run deploy`, then check with `npx wrangler deployments list`.

## Manager
New ideas go to the **Manager** (a chat started with the skill `manager`, `.claude/skills/manager/SKILL.md`): it keeps the queue (`tools/ideas.mjs`), starts builders and is the only one that lands work on `main`, with `tools/land.mjs` (rebase, the checks the change needs, fast-forward `main`, push; the Stop-hook then deploys). Builders build in their own worktree under `/srv/dev/wt/` (started with `tools/bouwer.sh`) on `feature/…` or `fix/…`, commit, report `READY Q-n` and stop; they never land. `land.mjs` refuses a branch that is in the queue unless the Manager runs it. How it works: "Manager" in `ARCHITECTURE.md`.

## Test features
The owner can ask for a feature to be a **test feature** first: it only runs on Ticks that list its name in `TEST_FEATURES` (`wrangler.jsonc`), so on their own Tick and not for everyone. How it works and which ones exist: "Test features" in `ARCHITECTURE.md`. For a test feature:
- Code in its own files; in shared files only the switch check, with a comment naming the feature. No migration: settings as prefixed rows in `user_settings`.
- Add its row to the table in `ARCHITECTURE.md` (files, marked places, settings rows), add the name to `TEST_FEATURES` in `src/features.ts`, and turn it on in the owner's own `wrangler.jsonc` (not in git).
- No user-guide page, no website, no Play work until the owner makes it a normal feature; then remove the switch checks and do the checklist below.
- Removing it: delete its files and marked lines, its row in the table, and clean up its settings rows with a new migration.

## Checklist for a new feature
1. Code + `public/i18n.js` (en + nl) + a migration if needed.
2. Tests; `npm run typecheck` and `npm test`.
3. User guide page in `docs/` (+ row in `docs/README.md`); `ARCHITECTURE.md` if the build changes.
4. Website: tile, story, table, FAQ, screenshots (NL + EN); also renew screenshots of screens the change altered.
5. Commit and push to GitHub; deploy the app and the website.
6. Play line: what (if anything) has to happen in Google Play.

If `CLAUDE.local.md` exists, it holds the owner's own setup (where to run commands, which servers to deploy to). Follow it.
