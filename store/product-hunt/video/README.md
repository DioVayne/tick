# "See it in action" (Product Hunt)

`tick-in-action.gif` (1270×760, 22 s, for the gallery) and `tick-in-action.mp4` (the same, for YouTube) show the real app in the live demo on app.ticktodo.nl (no account, no personal data): add "Buy groceries", give it a place and save it as the favourite "Supermarket", then *Take it* on a task in the shared list. The notification at the end is an **illustration** of the Android notification (the demo runs in a browser, which can't do place reminders) and says so on screen. The demo banner and the browser-only "Location not available" toast are hidden during recording.

How it was made (in a folder with Playwright):
1. `node rec.js` records `raw/*.webm` (390×844, dark, en-US, Europe/Amsterdam) and writes `tstart`/`t0` (ms) so the loading screen can be cut.
2. Render `bg.html` at 1270×760 to `bg.png`; make the green screen transparent → `hole.png` (screen 316×684 at 800,38).
3. `ffmpeg -ss <t0-tstart> -i raw/….webm -loop 1 -i hole.png -filter_complex "color=c=#111827:s=1270x760:r=30[c];[0:v]scale=316:684[v];[c][v]overlay=800:38:shortest=1[a];[a][1:v]overlay=0:0:shortest=1,format=yuv420p" tick-in-action.mp4`, then to GIF at 12 fps with `palettegen=max_colors=160:stats_mode=diff` / `paletteuse=dither=bayer:diff_mode=rectangle`.

Each recording makes a temporary demo account on app.ticktodo.nl; Tick deletes it within 3 hours.
