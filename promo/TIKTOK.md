# The Cubit TikTok

One 23-second video of the real app, for TikTok (and as-is for Instagram Reels and YouTube Shorts).
`tools/tiktok.sh` films it and cuts it for you. This page is the plan it follows, so you can also make it by hand.

## Make it

On your PC, with an Android emulator running (a Pixel 7 image is ideal) or a phone plugged in with USB debugging:

```bash
pip install pillow          # once; ffmpeg and a JDK 17+ are needed too
tools/tiktok.sh             # → promo/cubit-tiktok.mp4
tools/tiktok.sh promo/cubit-tiktok-silent.mp4 --no-music   # for laying a trending sound on in TikTok
```

It installs the debug build, lets the app play itself in its demo mode (each scene is a fresh, real game, never
posted to the boards), records the screen and cuts the video. It takes about two minutes. If a take looks off, run it
again: every run plays out a little differently. To recut without re-recording:
`python3 tools/tiktok.py build/tiktok-rec promo/cubit-tiktok.mp4 .`

On Windows, run it from Git Bash or WSL, with `ADB=/c/Users/<you>/AppData/Local/Android/Sdk/platform-tools/adb.exe`
if adb isn't on the PATH. Record between 1 and 24 December so the home screen shows the advent calendar.

## The storyboard

The rules it follows: movement in the first frame and no logo intro, a new shot every 3 to 5 seconds, captions big and
short, and the payoff (the pink arrow flying out) at the end, so people watch to the end and it loops.

| Time | Shot (the real app) | Caption | Sound |
|---|---|---|---|
| 0.0–2.3 | Level 14 already spinning in, first taps | **100+ ARROWS. / ONLY ONE MATTERS.** (the second line pink) | game music starts; slide on each tap |
| 2.3–5.4 | Same cube, arrows sliding off | **TAP ONE. IT SLIDES OFF / IF NOTHING'S IN THE WAY** | slides |
| 5.4–9.0 | A 14×14 cube with bombs, chain reactions, at 1.25× | **SOME ARROWS / ARE BOMBS** | booms |
| 9.0–12.2 | Clean mode: the see-through glass cube | **OR TURN IT ALL OFF. / JUST THE CUBE.** | slides |
| 12.2–15.0 | The home screen: today's cube and the advent door | **A NEW CUBE EVERY DAY / + AN ADVENT CALENDAR** | music |
| 15.0–18.4 | Back to the first cube, the last few taps | **DIG OUT / THE PINK ONE...** | slides |
| 18.4–20.0 | The pink arrow flies out | **FREED.** (pink) | win fanfare |
| 20.0–22.8 | End card: icon, CUBIT, "Free the pink arrow", **PLAY IN YOUR BROWSER**, "Link in bio" | – | menu music fades out |

Captions are Barlow Condensed on a navy panel with a yellow bar (pink for the hook and the payoff), the app's own
look. They sit between y 250 and 1450 and clear of the right-hand 150 px, where TikTok's buttons and caption don't
cover them.

## Posting it

- **Bio link:** `https://taynotfound.github.io/cubit/play.html`. TikTok doesn't link URLs in captions, so the video
  says "link in bio".
- **Caption:**
  > The pink arrow has to get out. Everything else is in the way 🟪 New cube every day + an advent calendar till
  > Christmas. Free, no ads. #puzzle #puzzlegame #brainteaser #indiegame #satisfying #adventcalendar #fdroid
- **Cover:** the frame at about 0.5 s (the cube with the hook caption), picked in TikTok's cover tool.
- **Sound:** the game's music is fine. A trending sound reaches more people: post the `--no-music` version, add the
  sound in TikTok's editor at about 15% volume, and keep the original sound on so the taps and booms come through.
- **When:** evenings, 18:00–21:00 in your timezone, and answer every comment in the first hour. Comments asking
  "what game is this" are the best ones to answer, with the bio link.
- **Next videos**, same pipeline: give `tools/tiktok.py`'s storyboard new captions. Ideas that suit TikTok: "Can you
  beat par?" (a daily cube, stop before the last tap), "Nightmare mode: one life", "Free the pink arrow in under 10
  seconds", and a Road to 1,000 one with the player count.
