# December campaign: Advent + Road to 1,000

Written 3 December 2026. Runs 4 to 31 December. The drafts are meant to be pasted and edited. For how to post in each
place, see LAUNCH.md.

## Where things stand

| | |
|---|---|
| Registered players | 701, and 697 of them arrived in the last 30 days |
| Ranked players (the Road to 1,000 counter) | 546 of 1,000 |
| New players a day | peaks of ~75 (7 Nov) and ~53 (15 Nov), now ~10–28, about **15 a day** |
| Community cubes made | 5, from about 700 players |
| GitHub APK downloads | ~650 in total; F-Droid publishes no counts |
| @cubitgame on Mastodon | 1 follower; the daily posts get no boosts or likes |
| GitHub referrers | nothing from Reddit, HN or Lemmy |

**What the graph says:** this is a launch wave settling into a steady trickle, not a curve that's still rising. Both
spikes came about two days after a release (1.6.1 on 5 Nov, 1.7.0 on 13 Nov), which fits F-Droid's index picking up
the new version. That's my guess; F-Droid gives no referrer data to check it against. Even so, ~15 organic players a day
with almost no promotion is a good base. Almost none of LAUNCH.md has been used yet, so most of the channels are still
fresh.

**At 15 a day, Road to 1,000 lands in mid-January. The aim of this campaign is to get there by Christmas.**

## Step 0: fix the daily cube before promoting it

**Fixed in 1.10.1.** **The daily cube had been repeating.** Every daily from 19 to 29 November was the same cube (11 days), 30 November to
2 December were another one, and 3 and 4 December share a third. The Mastodon bot's posts show it too: three days of
"124 arrows, par 12".

Cause: `generate` rerolls a shallow cube with `seed + k × 1000003` (k = 1..10), and `dailySpec` uses
`day × 1000003 + 77`. So day D's k-th reroll is exactly day D+k's first try, and neighbouring days settle on the same
deepest candidate. The rerolls came in with 1.7.0. Weekly cubes don't do this (their stride is 7000003), and neither do
advent doors.

Every promotion below leads with "a new cube every day", so fix this first. The fix has to land in all three generators
(Kotlin, Go, JS) and needs a cutover day, so cubes before it still regenerate the same and past runs keep verifying.

## The hooks

1. **The advent calendar** (1.8.0). There's a new door every day until the 24th and nobody else has one. That makes
   it timely and a reason to come back every day, and a reason to post every day without repeating yourself.
2. **Road to 1,000.** At 1,000 ranked players, everyone unlocks Gold. Players have a shared goal and a reason to
   invite friends, and the invite reward (2 hints and a streak freeze each) already exists.
3. **Plays in the browser.** Every link goes to play.html, so there's nothing to install before someone's hooked.
4. **No ads, no tracking, open source.** This is what FOSS communities care about.
5. **Wrapped** at the end of December: personal recap cards are made to be shared.

## Calendar

| When | Where | What |
|---|---|---|
| Thu 4 Dec | the repo | Done: 1.10.1 fixes the daily repeat (approve the server deploy first) |
| Fri 5 Dec | Mastodon (as a person) | Post A. Reply to everyone, follow #indiedev and #FDroid people, and boost the bot |
| Sat 6 Dec | r/AndroidGaming | Post B, with `reel-bombs.mp4` uploaded natively |
| Mon 8 Dec | Email | This Week in F-Droid (Post F). Not IzzyOnDroid: its maintainer doesn't want AI-built apps |
| Tue 9 Dec, 15:00 UTC | Hacker News | Post C (Show HN) |
| Wed 10 Dec | r/fossdroid, Lemmy !opensource@lemmy.ml | The r/fossdroid text in LAUNCH.md plus one line about the advent calendar |
| Thu 11 Dec | itch.io | A free web page that embeds play.html, tagged puzzle, daily, browser |
| Sat 13 Dec | r/puzzles or r/puzzlevideogames | Post D (check the sub's self-promotion day first) |
| Mon 15 Dec | Puzzle lists | Ask the daily-puzzle collections ("Wordle-likes" lists) to add Cubit |
| Thu 18 Dec | Mastodon + Reddit comments | Post E, the countdown, if the counter is past ~850 |
| 24 Dec | Mastodon | Door 24, the 16×16 finale: "who can clear it?" |
| 26–31 Dec | Everywhere | Wrapped: ask players to share their cards and boost the best ones |

Don't post more than one big thing a day, and stay in each thread for the first few hours. Replies matter more than the
post.

**Optional, about $140:** the Reddit test in ADS.md, run 10 to 23 December so it overlaps the advent calendar.

## Drafts

### A. Mastodon (from a personal account)

> Cubit has an advent calendar 🎄
>
> Every day until the 24th, a new door opens: a cube of arrows, and you dig out the pink one. Each door is the same for
> everyone and a bit bigger than the last, up to a 16×16 finale.
>
> We're also at 546 of 1,000 players. At 1,000, everyone unlocks the Gold colourway. Bring a friend and you both get
> hints.
>
> Today's cube plays in your browser: https://taynotfound.github.io/cubit/play.html
> Free, no ads, open source, on F-Droid.
> #adventcalendar #puzzle #indiedev #FOSS #FDroid

Attach `docs/img/reel-hook.mp4`.

### B. r/AndroidGaming

**Title:** [DEV] I made a free puzzle game with an advent calendar: 24 cubes of arrows, no ads, no IAP

> Cubit is a 3D puzzle: every face of a cube is covered in arrows, and an arrow slides off when you tap it, if nothing's
> in the way. Your job is to free the pink one.
>
> This month there's an advent calendar. A door opens every day until the 24th, each door is the same cube for
> everyone, and they grow from 7×7 to a 16×16 finale. Open all 24 for a badge and a Holly colourway.
>
> There's also a community goal: when 1,000 people have played a ranked run, everyone unlocks Gold. We're at about 550.
>
> No ads, no purchases, no account, under 1 MB. It's on F-Droid and GitHub, not the Play Store. You can try today's
> cube in your browser first: https://taynotfound.github.io/cubit/play.html
>
> I read every comment, and I'd love to hear whether the difficulty feels right.

### C. Show HN

**Title:** Show HN: Cubit – a daily arrow-puzzle cube that plays in the browser

**URL:** https://taynotfound.github.io/cubit/play.html

**First comment:** use the one in LAUNCH.md and add this to the end (HN likes an honest bug story):

> One recent bug: my "new cube every day" served the same cube for 11 days. The generator rerolls shallow cubes with
> seed + k·1000003, and the daily seed was day·1000003, so day D's reroll k was day D+k's first try and neighbouring days
> converged on the same winner. The fix needed a cutover day, because the server re-verifies old runs by regenerating
> their cubes.

(Only use this once the fix has shipped.)

### D. r/puzzles

**Title:** A puzzle advent calendar: free the pink arrow from a cube, one door a day (plays in the browser)

> Each day until Christmas, a new cube: every face covered in winding arrows, and an arrow only slides off if nothing
> blocks it. Arrows wrap over the edges, so you have to turn the cube and plan ahead. Each cube has a par, the fewest
> taps that can win.
>
> Today's: https://taynotfound.github.io/cubit/play.html
>
> Post your tap count. I'm curious how close people get to par.

### E. The countdown (only when it's close)

> We're at [N] of 1,000 Cubit players 🟨 At 1,000, everyone gets the Gold colourway, even the people who've already
> unlocked everything else. One ranked run counts. Invite someone and you both get 2 hints and a streak freeze.
> https://taynotfound.github.io/cubit/play.html

Take the real number from https://cubit-lb-api.taymaerz.de/v1/stats (`players`).

### F. Email to This Week in F-Droid

> Subject: Cubit, a FOSS puzzle game with an advent calendar this month
>
> Hi! Cubit (de.taymaerz.cubit) is an MIT-licensed puzzle game on F-Droid with no dependencies beyond the Android SDK
> and a reproducible build. The current release adds a December advent calendar (24 cubes, the same for everyone)
> and community cubes, and there's a browser player for people who want to try it before installing:
> https://taynotfound.github.io/cubit/play.html
>
> If it fits a TWIF issue, I'd be glad. Happy to answer anything.

## Making the growth stick

More arrivals only help if people stay. These are cheap to do:

- **Make inviting visible in December.** Put the Road to 1,000 progress, with an "Invite a friend" button, on the Play
  screen next to the advent door. The reward already exists, but few people will find it in a menu.
- **Community cubes: 5 from 700 players.** Either a prompt after someone's 10th win ("Make a cube for others?") or a
  "Cube of the week" pick that the Mastodon bot posts. Players' own cubes are things they'll share.
- **The bot's posts get no engagement.** A picture of the cube with a question ("par is 12, can you do 11?") will do
  better than a stat line. The real lift is a person replying under the posts.

## How to tell if it worked

There's no analytics, by design. Write these down every morning:

- `players` and `registered` from https://cubit-lb-api.taymaerz.de/v1/stats
- the admin Overview graph (new players a day)
- GitHub release downloads (see ADS.md)
- upvotes and comments on each post

Then compare the days after each post with the ~15-a-day baseline. A post that doesn't move it is a channel to drop.
