# Product Hunt launch kit

Everything needed to put Tick on [Product Hunt](https://www.producthunt.com). Product Hunt is English-only, so the copy below is English. Facts come from the website copy (`docs/superpowers/specs/2026-11-09-website-copy.md`); don't promise more than the app does.

Limits (Product Hunt help, checked 2026-11-19): name ≤ 40 characters, tagline ≤ 60, description ≤ 500 (live form, 2026-12-08), up to 3 launch tags, thumbnail 240×240, gallery images 1270×760 and under 3 MB, at least 2 gallery images.

## Positioning

Changed on launch day (2026-12-08). Sharing alone is a weak opener: someone on Product Hunt tries Tick on their own, and sharing only pays off once a partner uses it too. "A to-do app with extras" doesn't stand out either. So:

1. **Lead with the right moment** (what someone notices on their own): reminders at a time, at a place (Android app, named honestly as Android-only) or when something happens at home (Home Assistant).
2. **Sharing second:** one task together, or a copy for each; shared lists with *Take it*.
3. **Made for the two of us**, and glad if it helps others; open source for the tech crowd.

## 1. Before launch day

1. Create a **personal** Product Hunt account (real name, photo) at least a week ahead: new accounts usually have to wait about a week before they can post.
2. Comment on and upvote a few other launches in the weeks before, so the account isn't empty.
3. Check that signup on https://app.ticktodo.nl/signup works, that the Play link opens, and that the website says the same sharing limit as the app (3 people).
4. Create the post (*Submit* → *Launch a product*), choose **I made this**, fill in everything from sections 2–4, and **schedule** it. Don't launch on the spot.

Launches go live at 00:01 Pacific time = **09:01 in the Netherlands**. Tuesday–Thursday are busiest; a weekend day is quieter and easier to stand out on.

**Planned: Tuesday 8 December 2026, 09:01 NL** (the day's ranking runs until 09:00 NL the next morning). Don't schedule it later in the day for the US: every launch of that day competes on the same 24-hour leaderboard, so a later start only means fewer hours. Europe gives the first votes in the morning; the US joins from about 15:00 NL.

Plan:
- **This week:** account + profile (photo, short bio, link to ticktodo.nl).
- **Until 1 December:** a few times a week, real comments on 2–3 other launches.
- **Around 1 December:** create the post and schedule it for 8 December.
- **Before launch:** test password reset and an email invite on app.ticktodo.nl; check the Resend (100 mails/day) and Cloudflare Workers (100,000 requests/day on the free plan) limits against the plan for many signups.
- **8 December:** maker comment at 09:01; share in the morning (NL network), again around 15:00–17:00 (US, in English); answer every comment within an hour or two, until the evening.

## 2. Product page

**Name:** Tick (if the form allows a longer name: "Tick To-Do", to avoid confusion with TickTick and Tick time tracking)

**Website:** https://ticktodo.nl/en/ (it opens with a demo you can try without an account)

**Tagline** (50): `The to-do app that reminds you at the right moment`

**Description** (260 characters; the live form allows 500):

> Most to-do apps remind you at a time. Tick reminds you at the right moment: at a time, when you reach the shop (Android app), or when something happens at home (Home Assistant). Share tasks with the people you live with. Free, no ads, no tracking, open source.

**Launch tags:** Productivity · Task Management · Android (the form takes at most 3)

**Links** (extra links field):
- Web app: https://app.ticktodo.nl/signup
- Android (Google Play): https://play.google.com/store/apps/details?id=nl.ticktodo.app
- Source code: https://github.com/DioVayne/tick

**Pricing:** Free

## 3. Maker comment (saved in the launch; Product Hunt posts and pins it when the launch goes live)

Problem first, short pieces, key words in bold so it scans.

> Hi Product Hunt 👋 I'm Dio.
>
> **I built Tick for two people: me and my girlfriend.** She's an ADD-powergirl, and a reminder at 17:30 is no use when she's at the shop at 18:10. She needs it **at the right moment**, not just at the right time. And I wanted an app that **just does what I want**, and doesn't disappear or start costing money one day.
>
> Here's what it fixes for us:
> - 🛒 **"I was at the shop and forgot the milk."** In the Android app, a task reminds you **when you arrive at or leave a place**. (On iPhone you get reminders at a time: Apple doesn't let a home-screen app do place reminders.)
> - 🏠 **"Remind me when I'm home, not at 18:00."** Run **Home Assistant**? Install Tick from HACS and a task reminds you when someone comes home or the bathroom light turns on.
> - 💬 **"I thought you were doing that."** **Send a task** to someone: one task for both of you (done is done), or **a copy each**, so you see how far the other is. In a shared list, **Take it** shows who's on what.
> - 🗂️ **"My list is full of things from three months ago."** The **Tickmanager** brings old tasks back one at a time: schedule, move up, leave it or delete. **Link your calendar** and Tick suggests a free moment.
> - ☀️ **"What do I actually have to do today?"** The **Today** screen shows just that.
>
> **Free, no ads, no tracking.** Share with up to 3 people, as many tasks and lists as you like. To be honest about money: I don't want to make a business of it, but it shouldn't cost me money either. If hosting and mail get too expensive, I'll add paid extras. **Nothing that's free when you sign up becomes paid without notice.**
>
> **Or never pay me at all:** Tick is **open source (MIT)**. Put your own Tick on Cloudflare's free plan in about 15 minutes with Claude Code. Mail is optional, through Resend's free plan. The built-in **MCP server** lets Claude manage your tasks too.
>
> We use it every day, and **it would honestly make my day if it's useful to you too.** How do you make sure you remember things at the right moment? And what would you miss in Tick?

Ask for feedback, never for upvotes (that's against Product Hunt's rules), also not in messages to friends: share the link and say "I launched today, curious what you think".

## 4. Images

Ready to upload, in this folder:
- **Thumbnail:** `thumbnail-240.png` (the app icon).
- **Gallery** (1270×760, in this order; the first is also the preview when the link is shared):
  1. `gallery-1.png` — "Reminds you at the right moment": the place reminder in front (the main feature), the Home Assistant trigger list on the left and a time reminder on the right; badges At a time · At a place · Android · At any Home Assistant trigger. The Home Assistant screen is the website's light `site/public/img/app/en-ha.webp`, shown dark with a CSS filter (there is no dark raw screen of it yet).
  2. `video/tick-in-action.gif` — "See it in action": a 22 s recording of the live demo, ending with an illustrated Android notification (see `video/README.md`)
  3. `gallery-2.png` — "Finds a free moment in your calendar" (task with *Pick in your calendar* and suggestions in front, the week picker behind; website demo screens shown dark with the same filter)
  4. `gallery-3.png` — "One task together, or a copy for each" (all tasks, share dialog in front, shared list with *Take it*)
  5. `gallery-4.png` — "Reminds you when you reach the shop", badge "In the Android app", with the iPhone note
  6. `gallery-5.png` — "On your phone and in your browser" (desktop web app)
  7. `gallery-6.png` — "Old tasks get a second chance" (Tickmanager)
  8. `gallery-7.png` — "Open source. Host your own." (Cloudflare, Claude Code, MCP, MIT)
  9. `gallery-8.png` — "How Tick compares": the website's comparison table without Microsoft To Do (its apps retire on 30 June 2027). Checked online on 2026-12-08: Todoist place reminders Pro only, Tasks.org place reminders free, TickTick free lists 2 members. TickTick "place reminders Premium only": not on TickTick's pricing page, but the owner used the free plan and never found it there.
- `video/tick-in-action.mp4` is the same recording, for a YouTube link if wanted.

To change them: edit `gallery.html` (it uses the raw app screens in `docs/screenshots/src/raw/`) and render each slide with headless Chrome, e.g. `chrome --headless=new --hide-scrollbars --force-device-scale-factor=1 --allow-file-access-from-files --virtual-time-budget=6000 --window-size=1270,760 --screenshot=gallery-1.png "file:///…/store/product-hunt/gallery.html#1"` (`#1` to `#8`).

## 5. On launch day

1. Post the maker comment as soon as the launch is live.
2. Share the link (LinkedIn, friends, the people already using Tick). Reply to every comment the same day.
3. Expect "how is this different from Apple Reminders / Todoist?": answer with the right moment (place on Android, Home Assistant) and with shared vs copy and *Take it*; point to the comparison image.
4. Expect "is self-hosting really free forever?". Answer:
   > It runs on Cloudflare's free plan (Workers + D1), and a household stays far below its limits. Mail is optional: without it, you invite people with a link; with it, Resend is free up to 100 mails a day. I can't promise what Cloudflare or Resend do in ten years, but the code is MIT and yours: nothing in it depends on my servers or needs a licence.
5. After launch: a Product Hunt badge on ticktodo.nl (NL + EN) is optional; it goes through the normal website rules in `CLAUDE.md`.
