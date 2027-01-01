# Changelog

## 1.18.0 (2027-01-01)

- **Race a friend's speedrun**: Share on a finished speedrun sends a link with your three cubes and your times. Your friend gets the same cubes and sees your clock to beat on each one, how far ahead or behind they are after it, and who won. Sharing theirs sends the race back.
- If the link is from today's three, the race counts as today's run too, board included. Times on any other friend's cubes stay out of your own best.
- On Google Play, Cubit may ask for a rating after a win: at most once in 60 days, and never again after "Don't ask again". You → About has a link for it too.

## 1.17.1 (2027-01-01)

- **Google Play gets new versions by itself**: each release now goes to Play as soon as it's out. The game is the same as in 1.17.0.

## 1.17.0 (2027-01-01)

- **A board for the daily speedrun**: with global rankings on, your time on today's three cubes goes on the day's board. The fastest ten show on the Speedrun page (Explore → Speedrun), and the result tells you your rank. Your best time of the day counts, so run them as often as you like.
- The server replays your taps and works out the time itself, five seconds per bump included. A run that looks off waits for a check and shows as HELD until then.

## 1.16.0 (2027-01-01)

Another idea from a player.

- **Speedrun, three cubes on one clock**: three 10×10 cubes in a row (Explore → Speedrun). Today's three are the same for everyone, or play three random ones. No lives and no hints: a bump adds five seconds instead. Leaving Cubit ends the run. Your best times stay on your phone; there's no board for them yet.
- **A new badge** for finishing your first speedrun.
- If the cube on the opening screen can't be built, which may be why Cubit didn't start on one older phone, the app now opens without it.

## 1.15.0 (2026-12-31)

Two ideas from a player, and a few more that grew out of them.

- **Hydra, a mode of two-headed arrows**: a striped arrow only leaves when both its ways out are clear, then splits in the middle. Hold one to see both ways. Three lives, a relaxed timer, ranked like the other modes. <!-- cube:HYDRA -->
- **Hold a bomb to see its blast**: every arrow it would take along lights up orange, chain reactions included, with the count over it. <!-- cube:BOMBS -->
- **Three new shapes**: a star, a rocket and a duck (Explore → Shapes). <!-- cube:duck -->
- **The first levels teach one arrow at a time**, each on a short practice cube: bombs before level 2, two-way arrows before level 3, wormholes before level 4, hydras before level 5. Already past that? Only what's new to you comes up, before your next level.
- What's new fits on one screen now: headlines and little cubes, with the details a tap away.
- Hydras have a practice cube under Explore → How to play. Your first win on it earns a hint.
- Two new badges to win on Hydra.

## 1.14.0 (2026-12-30)

Cubit gets a sense of humor. All of it can be switched off, piece by piece or in one go, under You → Fun.

- **A story in the campaign**: why the pink arrow never gets to leave, told a page at a time before a level. Already further along? Read it from the start under You → Fun.
- **Boss cubes**: every 25th campaign level someone meddles with the cube. Beating one earns two hints. Rules, times and rankings stay as they are.
- **Shapes** (Explore → Shapes): towers, tiles, bricks and planks, and cubes with a heart, a cat, a ghost, a smile or a tree on every side. Just for fun, not ranked.
- **Loading screens and a line under the name**: a different one each time. Even runs on an Echo Show!
- **Announcements** from the stationmaster after a level, arrows that take it personally when you keep tapping them, four silly badges, and a surprise on a few days of the year.
- **New ways for arrows to leave**: as a train, a paper plane or in sparks, opened with gold medals.
- **What gets switched off is counted**, to learn what people like: about once a week, with no name or code, and only while global rankings are on. The switch is under You → Rankings and privacy.

## 1.13.0 (2026-12-30)

- **Send feedback** (You → Send feedback): a bug, an idea or a question goes straight to the person who makes Cubit. Leave an email or Discord name if you want a reply. Your name, friend code and progress are not sent, and the page says what is.
- **A question now and then**: how you like Cubit, once, after ten wins, and sometimes how hard one of the first twelve levels felt. One tap answers, one question at most on a result, and only with global rankings on.
- **Your vote**: when there's a poll about what comes next, it's in What's new and under Send feedback.
- **Support Cubit** has its own page under You: what the server costs, Ko-fi and Sponsors, and the supporters who agreed to be named. Cubit may mention a coffee after a big moment (every 100 wins, a finished series, a star), at most once in 60 days and never after a loss. "Don't ask again" and "I've chipped in" end that for good. The Google Play version has none of this.

## 1.12.3 (2026-12-30)

- Fixed a freeze after replaying a level: with the Levels page scrolled down, the Levels button on the win screen could leave the game stuck. It now takes you back to where you were on the page. The advent calendar, the monthly series and community cubes could freeze the same way.
- New here if you come from 1.12.1: a backup can be restored right from the first setup, and a friend link asks before it adds someone (both from 1.12.2).

## 1.12.2 (2026-12-25)

- Restore a backup right from the first setup: a new phone gets your progress and your place on the board without joining the rankings as a new player first.
- A friend link asks before it adds someone.

## 1.12.1 (2026-12-24)

- Long endless runs keep counting. If one cube's result never reached the board (no connection for a moment, a cube put down for hours, a server restart), every cube after it was refused too: the run went on in the app, but nothing more was counted. Now only that one cube is missed and the run carries on. The fix is on the server, so it also helps older versions of the app; this version adds to it by telling the server which cube it is on.
- A cube you put down and pick up the next day still counts; before, its result was refused after three hours.
- An endless run now stays open for 30 days without a cube, not two.
- "Endless over" shows runs of 1,000 cubes and more in full.

## 1.12.0 (2026-12-24)

Cubit had grown a lot of corners. This release puts everything in one of four places, takes out what almost nobody used, and adds a few reasons to come back.

- **Four tabs: Play, Explore, Ranks, You.** Play is the campaign and today's cubes. Explore holds every other way to play: the World Cube, community cubes, endless runs, puzzle packs, past dailies and custom cubes. Ranks is the boards, your league and your friends. You is your profile, stats, badges and every setting.
- **Pages instead of pop-ups**: packs, past dailies, the cube maker, stats, badges and each group of settings now open as a page with a back arrow, and Back takes you to where you came from.
- **Buttons you can read**: a card with a Play button starts that cube; a card with a chevron opens a page. Rows on the boards only react when they open something.
- **Cube sizes as chapters**: the cube has always grown as you win, from 10×10 to 18×18. Now the Play screen shows how many levels are left until the next size, and reaching it earns a hint (14×14 and 18×18: two hints and a streak freeze). At full size, every five levels earn a star. Tap it to see every size and where you are.
- **Three goals a day**, in the Today section, the same for everyone: one for playing, one for playing well and one somewhere else in the game. Each is worth 50 XP, and all three earn a hint.
- **A gentler start**: new players begin on Easy, with five lives and no timer. A few levels in, a win offers the step up to Normal. If you already play, your mode stays as it is.
- **Medals, and every level again**: each campaign level now keeps a medal for your best win: bronze for a win, silver for one without a bump, gold for one without a bump or a hint in par taps. The new Levels page (Play → the cube size line → Levels and medals) shows them all, size by size, and a tap plays any level again for a better one. Levels you won before this version start on bronze. A win short of gold offers the level again right away. Ten golds earn the First class badge, which opens the new Velvet colourway; a finished monthly series opens Ticket.
- **A lesson for each special arrow** (Explore → How to play): bombs, two-way arrows and wormholes each get a small practice cube to themselves, with a line of coaching and no lives to lose. Until now all three turned up at once on the first 11×11. A first pass through a lesson earns a hint.
- **A monthly series**: ten cubes a month with one idea behind them (short hops, long lines, pocket cubes, giants, or every special arrow at once), the same for everyone. One opens every three days from the 1st, and finishing all ten earns the month's stamp, two hints and a streak freeze. December keeps the advent calendar instead.
- **Share a solve as a clip**: a win, and every replay, can go out as a short looping GIF: the arrows leave in the order you tapped them, seen through your own camera as you turned the cube. It's made on the phone and only goes where you share it.
- **In eleven languages**: Cubit now speaks German, Spanish, French, Brazilian Portuguese, Russian, Turkish, Japanese, Korean and Chinese (Simplified and Traditional) as well as English. It follows your phone: the first of its languages that Cubit speaks, or the one you set for Cubit in Android's own app settings (Android 13 and later). You → Language picks one by hand. Names and cubes made by other players, and these notes, stay as they were written.
- **A second Cubit next to the first**: every release on GitHub now also has `Cubit-clone.apk`, the same app under its own package name (`de.taymaerz.cubit.clone`, shown as "Cubit Clone"). It installs next to a Cubit from Google Play or F-Droid, keeps its own progress and updates itself from GitHub.
- **A look of your own**: You → Look → Build my own look. Pick every colour yourself (background, cube, arrows, accent, text, panels) on a colour square or as a hex value; Cubit only nudges a colour when it would make something unreadable. Corners can be sharp, standard or round and the lettering Cubit's own, the phone's, typewriter or serif, with any colourway. A look is a short code: share it, and anyone with Cubit can wear it from the link or by pasting it.
- **Shortcuts on the icon**: press and hold Cubit's icon on the home screen for today's cube or your next level (or the one you left half done).
- **Careful taps** (You → Accessibility): the first tap on an arrow only shows its way out, and a second tap sends it, so a slip of the finger never costs a life.
- **Room to breathe**: every screen has more space between its parts, and one spacing rule instead of many. The places in Explore, the settings in You and the links in About are now tidy lists on one plate instead of stacks of boxes. Descriptions are shorter and break into even lines. The five tabs in Ranks no longer touch each other, and the win sheet lists what you earned as short lines instead of a paragraph.
- **Update notices in every build**: the F-Droid and Google Play versions now show the same small card as the GitHub one when a newer version is out. Each asks only the store it came from: GitHub, f-droid.org, or the Play Store app. The Play version does it through Google's in-app update library, the only Google code in Cubit and only in that build. The check runs once a day and can be switched off in You → About.
- **One number more to the board**: with global rankings on, a ranked run now says which app version it came from. The server only counts it in anonymous totals (runs per version) and doesn't keep it with your profile. The privacy policy says so.
- **Today on the Play screen**: the daily cube, the weekly challenge, this week's days and your streak sit right under Play.
- **A win tells you more**: the XP you earned and how far the next level is, the things that changed (a badge, a level, your streak), and a button for today's cube if it's still waiting. After your first daily cube it offers a reminder for tomorrow.
- **Ranks opens on Today**, then League, Friends, Players and Best. If you haven't played today's cube yet, it's one tap from there.
- **One sheet for the mode**: Zen to Expert, Twist, Clean and the Full clear switch. After a loss, Change mode is on the sheet.
- **Nightmare is earned**: it opens with a win on Expert. If you already play it, nothing changes.
- **Hints by the clock**: one lamp button with your hint count, instead of a tray. Zen keeps Undo next to the camera button.
- **A shorter start**: the tutorial cube first, then one step for your name and whether to join the rankings.
- **Saved levels are safe**: starting another cube while a level is saved asks first.
- **Rankings and privacy** is one page under You: global rankings, public profile, crash reports, the privacy policy and how to have your data removed from the board.
- **Removed**: powerups (Scan, Shield, Freeze, Spare life, Undo), clubs, friend messages and profile bios. Each was used by fewer than 3 in 100 players. Hints and the hold-to-see-the-way-out gesture stay, and a level saved with a powerup running still finishes with it.

## 1.11.2 (2026-12-20)

- **Runs survive the app closing**: the level you're playing is now saved within a quarter of a second of every move, so an update, a crash, swiping the app away or a flat battery costs a tap or two at most. Endless runs are saved between cubes too, from the "Cube cleared" screen through the pick for the next cube. Continue on the Play screen picks the run up where it was.
- Leaving with X at the start of an endless cube after the first now asks first (Save and leave, or Quit level) instead of ending the run.

## 1.11.1 (2026-12-20)

- **Smoother on older phones**: a new Lighter effects setting (Settings → Look) drops arrow shadows, keeps the pink arrow's glow still instead of beating, and uses fewer sparks and less confetti, so the cube only redraws while something moves. It's on by default for phones with little memory, four cores or fewer, or system animations turned off.

## 1.11.0 (2026-12-17)

- **See an arrow's whole way out**: hold an arrow and its way lights up, green when it's clear and red when something is in the way. It now shows through the cube as well, follows a wormhole to the ring on the far side and carries on from there. It stays up while you turn the cube; tap anywhere to put it away.
- **Wormholes you can read**: an arrow that goes into a ring now visibly comes out of its twin on the opposite face, heading the same way as before. Hold a ring to see which one it leads to, with a line through the cube between the two.
- **Flip the cube**: double-tap beside the cube and it turns to show the far side.
- **Grid**: Settings → Look → Grid puts a faint dot on every empty cell, so a way to the edge is easy to follow.
- **Controls**: Modes → Controls lists every tap, hold and swipe on one page, and the tutorial now teaches holding an arrow.
- **Next daily cube**: once today's cube is done, its card counts down to the next one.
- **Signed up to test on Google Play?** The link to join comes by email from tay@taymaerz.de and often lands in spam. Cubit and the website now say so.
- **A win is a win**: pressing Back or X while the pink arrow was still flying out threw the win away. It now counts.
- **Turning the phone** no longer closes the World Cube, a replay or a setup page.
- **Hints**: tapping Hint while one is still lit turns the cube to it instead of spending another.
- **Challenges** keep their special arrows when Plain cubes is on, and a shared Clear all run stays Clear all.
- **Streak freezes** earned after a streak had lapsed no longer bring the old streak back.
- Also fixed: a past daily cube played after an endless run was sent to the board as that run's next cube; the "pink arrow is free" chime after a twist; the weekly cube's label; cube maker links with a space in the title; the reminder still showing after you'd played; music starting behind another app; the screen staying on after a round.
- **Browser player**: builds the same wormholes as the app on every cube (a few differed), fits the screen again after the address bar moves, counts a rival's taps the way the app does, and opens challenge links from names with a % in them.
- **Rankings server**: endless runs keep the extra life from a powerup, very long Zen and Twist runs verify, and a run held for review no longer stops the endless run it belongs to.

## 1.10.4 (2026-12-12)

- **Bars that match the screen**: the status and navigation bars now take the colour of the screen they touch, and darken with it when a sheet or a result card opens. On Android 15 and newer they had stopped following the screen at all.
- **Tidier sheets and pages**: long sheets keep their rounded corners while you scroll them, pages fade out at the edges instead of cutting off, and the Powerups intro in Settings has room to breathe.
- **Social, explained**: with global rankings off, the Social tab now says what you get by turning them on (friends and their ghosts, the daily and weekly boards, the World Cube) and what goes to the board.
- **Testers wanted**: Cubit needs 15 people to keep the Google Play test installed for 14 days. Sign up on the website.

## 1.10.3 (2026-12-11)

- **Cubit is coming to Google Play**: a Play build joins the GitHub and F-Droid ones. Same game, same key, so you can switch between them without losing anything.
- **Ready for Android 16**: Cubit now draws edge to edge, around the status bar, the navigation bar and any camera cutout, and the back gesture works the new way.
- **Crash reports** (optional): if Cubit crashes, it can send what went wrong to Cubit's own server next time it starts: the app and Android version, the phone model and the error, nothing that identifies you. Only while global rankings are on, and you can switch it off in Settings.
- **Privacy policy**: Settings → About now links to it, and there's a page that explains how to have your rankings data deleted.

## 1.10.2 (2026-12-11)

- **Long backups restore**: on Android 14 and newer the restore box stopped at 5,000 characters, and a backup with a full board of saved runs is far longer, so it could never be restored. The box now takes a code of any length, and if a code is cut short Cubit says so, with how much of it came through.
- **Backup files**: Settings → Progress → **Save a backup file** saves everything to a file (Downloads, a cloud drive, or mail it to yourself). On the new phone, Restore a backup → **Open a backup file**. No copying and pasting a very long code.
- **Taps near an edge stay on your face**: a thin, almost edge-on strip of the next face could catch a tap meant for an arrow near the edge. A tap now stays on the face under your finger, and an edge-on face only takes a tap that lands right on it, none at all while it's too thin to aim at. Arrows that cross the edge still work. The browser player has the same fix.

## 1.10.1 (2026-12-03)

- **A new daily cube every day**: since 1.7 the daily cube could stay the same for several days in a row (19 to 29 November were all one cube). When a cube's pink arrow wasn't buried deep enough, Cubit tried again with the next day's seed, so neighbouring days ended up on the same cube. From 4 December every day is its own cube. Past dailies in the archive stay exactly as they were, and older versions of the app still get their daily runs ranked. The browser player has the fix already.

## 1.10.0 (2026-12-02)

- **Cubit's character is back**: the Play screen's split-flap level sign, square enamel controls and the Wayfinding look return, without losing the 1.8 bottom navigation or its new sections.
- **Taps go where you meant**: if a tap lands between arrows, Cubit now finds the nearest visible one; edge-on slivers no longer steal the tap unless you hit them deliberately. The browser player uses the same rule.
- **Admin on the move**: the admin dashboard now works on phones and tablets, with player cards, full-width filters, 44px controls and level bands that split the 60+ crowd.

## 1.9.1 (2026-11-27)

- **Ranked runs count again**: since 1.8 a lot of honest runs were held for review or never got a rank. Starting a ranked run had to wait behind the app's other requests (friends, league, boards), so the board's clock started late and the run looked tampered with. Ranked runs now have their own connection.
- **Everyone gets a rank**: the board keeps every player's best runs, so a slower player's run is no longer pushed off by people who play a lot. (The board's side of both fixes is already live.)

## 1.9.0 (2026-11-27)

- **Playtested community cubes**: when you publish a cube from the Cube maker, you play it first. It goes live once you've cleared it yourself, and your time shows on its card as the maker's time to beat. Until then it waits under Community cubes → Mine.
- **How hard was it?** Once you've cleared a community cube, rate it Easy, Just right or Hard. Every card shows how it feels to the players who cleared it.
- **Picks**: the best community cubes get a ★ Pick and sit at the top of the list. New cubes may be looked over by a moderator before they go live.
- Community cubes keep their special arrows even with Plain cubes on, so everyone plays the same cube. Finishing one takes you back to the list.
- **Add the developer**: I'm Tay and I made Cubit. Add me in Social, or in Settings → About (friend code 18B7-2243), and race my runs. I'd love to see you there!
- The developer has a pink DEV tag on boards, friend lists, leagues, clubs and community cubes, so you know it's really them.

## 1.8.1 (2026-11-27)

- **The new layout, finished**: 1.8.0 brought the bottom bar, but a lot of the redesign was still missing. This is the rest of it.
- **Play** is the cube and one big Play button again, with your level and XP in the top corner and today's cubes (daily, weekly, and in December the advent calendar) right below.
- **Modes**: the mode pills wrap instead of running off the screen, and every way to play has its own tile.
- **Settings**: groups stay open instead of folding away, with shorter descriptions.
- **Bio in Settings**: write or edit it under Profile, as well as from your card in Social.
- **Social**: your friend code shows once, on your card (tap it to copy), your friends come first, and the Road to 1,000 card takes less room.
- Cards, buttons and tabs are rounder and roomier everywhere.

## 1.8.0 (2026-11-27)

- **Advent calendar**: from 1 December a door opens every day until the 24th, each a cube Cubit picks for that day: it builds 8 and keeps the one with the pink arrow buried deepest, the same for everyone. They grow from 7×7 to a 16×16 finale. Missed doors stay open until 6 January; open all 24 for the Advent calendar badge and the new Holly colourway.
- **Community cubes**: build a cube in the new **Cube maker** (size, arrow length, special arrows, reroll until it looks right), give it a title and publish it. Everyone can browse the top and newest cubes in Modes, play them, and like them; each card counts who cleared it. Titles are filtered like names and can be reported.
- **Clubs**: start a club or join one with its 6-letter code (up to 20 players). Everyone's XP this week adds up, and clubs get their own weekly board, under your league in Social → Weekly.
- **Cubit Wrapped**: from 10 December, your year in numbers on the Play tab, with a picture to share.
- **Home-screen widget**: your streak and whether today's cube is done; tap it to play.
- **Daily reminder**: pick the time (8 am to 9 pm), and it now reminds you about today's cube even without a streak. In December it mentions the advent door too.
- Shared results now carry your friend code, on the picture and in the text, so anyone who sees them can add you.
- **A new layout**: a bar at the bottom with Play, Modes, Social and Settings, so nothing hides behind a More sheet any more. Play has today's daily and weekly cubes right under the level; Modes lists every way to play, with how you play (Zen to Twist) on top; Social has your profile card, friends and every board; Badges moved into Stats.
- **Leagues**: each week, play ranked runs to climb a group of up to 20 players in your league. The top three move up (Bronze, Silver, Gold, Platinum, Diamond), the bottom three move down.
- **Quick messages and challenges**: send a friend "GG!", "Rematch?" and other set lines, or your last win as a challenge they race as a ghost. They only reach friends who added you back.
- **What your friends did this week**: their runs and level-ups, under your friends in Social.
- **Bio**: one line about you on your profile and in your friends' lists. No links, handles or numbers, and anyone can report one.
- **Road to 1,000**: when Cubit reaches 1,000 ranked players, everyone unlocks the Gold colourway. Invite a friend: once they finish a ranked run, you both get 2 hints and a streak freeze.
- **Friend requests**: adding someone's friend code now tells them. They see "added you as a friend" on the home screen and at the top of Social → Friends, and can add you back in one tap or ignore it. Friends you added before this update get your request too.
- A friend code nobody has is no longer added; Cubit says so instead.
- Tap your friend code in Social → Friends to copy it.
- **Under par**: a bomb can take an arrow in the pink one's way along, so a cube with bombs can be won in fewer taps than par. The win sheet and shared results now say "under par" instead of claiming nobody can do better.

## 1.7.6 (2026-11-20)

- **Try today's again** on the Endless over sheet starts the new run again instead of only showing "Starting your endless run…" (#7).

## 1.7.5 (2026-11-20)

- **Every cube can be finished**: a wormhole could send an arrow's way out into the pink arrow, which Clear all keeps for last, so the last two arrows were stuck for good (#7). Wormholes now always leave a cube clearable with pink last.
- Switching dark mode or the font size on your phone no longer drops you out of a level onto the home screen.
- In landscape the cube fits between the top and bottom bars instead of running under the top one.

## 1.7.4 (2026-11-19)

- **No more locked arrows**: an arrow whose way out is clear always leaves. Locked arrows were easy to miss (their dashed core barely showed on light arrows) and bumped for no visible reason (#6). Every cube keeps its arrows, bombs, two-way arrows and wormholes; levels saved before the update, and replays of older runs, play as they were.
- The new arrows sheet now explains wormholes too.
- **See what's in the way**: when an arrow bumps, the arrow that stopped it glows red for a moment. Holding an arrow whose way is blocked outlines the blocker too.
- **Best streak**: your longest daily streak shows in Stats and on your profile.
- The last ten seconds on the clock count down with a soft clack and a tick you can feel.
- The clock no longer runs behind the new arrows sheet after you leave the app and come back.
- Replays of Twist runs now turn the faces as they were turned, and no longer change the cube for the rest of the session.
- A daily cube saved to My pack (and the pack shared from it) stays that cube instead of gaining bombs and two-way arrows.
- A highlighted two-way arrow lights up both heads.
- Fixed: starting a new level within two seconds of a win could show the old level's win sheet over it; a challenge link with no taps in it didn't open.

## 1.7.3 (2026-11-18)

- **New arrows tip stays put**: the explanation of bombs, locked and two-way arrows is now a sheet you close yourself instead of a toast that got cut off, and the clock waits while it's open.
- Changing a colourway or arrow colour in Settings no longer jumps the page to the top.

## 1.7.2 (2026-11-13)

- **World Cubes on profiles**: public profiles now show how many World Cubes a player helped clear and how many they won by freeing the pink arrow themselves. Winners of World Cubes freed before this update are counted too.

## 1.7.1 (2026-11-13)

- **Plain cubes** (Settings → Look): just the arrows and the cube, with no bombs, locked or two-way arrows, and no wormholes. A level you saved before switching resumes as it was, and the World Cube stays the same for everyone.
- What's new after an update now covers every version since the one you last opened, not just the newest.

## 1.7.0 (2026-11-13)

![Cubit 1.7.0: bombs, Twist mode, the World Cube and Endless](https://raw.githubusercontent.com/taynotfound/cubit/main/docs/img/whats-new-1.7.0.gif)

- **World Cube** (More): one giant cube every Cubit player clears together, live. Each arrow you clear is gone for everyone, and other players' clears fly off your screen as they happen. Whoever frees the pink arrow wins the cube, puts their name on it and starts the next one.
- **Twist mode** (Mode): twist a face and every arrowhead on it turns a quarter turn. Twists are unlimited, so a cube can never get stuck, but each one counts against par.
- **Special arrows** on cubes from 11×11 up: **bombs** (orange core) take every arrow touching them along and set off the bombs they catch in a chain reaction; **locked arrows** (dashed core) wait until their key arrow has gone, and tapping one early points out its key; **two-way arrows** (a head at each end) leave tail first when the head's way is blocked. Daily, weekly and Nightmare cubes stay as they were.
- **Wormholes**: pairs of portals straight through the cube from each other. A way out that reaches one carries on from the other side.
- **Endless** (More): cube after cube, each a little bigger, with your lives carrying over. Between cubes, pick a life, 15 seconds or a hint. **Today's endless** is the same run of cubes for everyone, and Rankings has an Endless tab for today's and all-time best runs, each cube checked by the server.
- **Past daily cubes** (More): a calendar of every daily cube since the first. Play any you missed (it doesn't touch your streak) and race that day's leader as a ghost.
- **Name cubes** (More): any name makes a cube, the same for everyone who types it. Share it to dare a friend.
- **Public profile** (Settings, off by default): a page you can share with your level, badges, streak and best runs. There's no account behind it: it hangs off your friend code, and switching it off takes it down.
- **Combos and arrow preview**: quick clears with no bump count up a combo over the cube, and holding an arrow shows its way out, green when clear and red when blocked. The pink arrow glows once its way out is clear.
- **Backup code** (Settings → Progress): copy one code to move your progress, settings and place on the board to a new phone.
- **A new More and Rankings**: More is three tabs of cards (Today, Together, Your way) that fit without scrolling. Rankings has five tabs, a podium for the top three, roomier rows with your own lit up, and anyone with a public profile opens it with a tap.
- New badges: Demolition, Chain reaction, End of the line and Every day this month.
- A music volume slider, and the music now loops without a gap.
- The screen turns with your phone, and menus keep a readable width on tablets.
- The screen stays on during a level.
- Rankings shows how many players are on the board.
- Turning the cube follows your finger the same on every screen size and when zoomed in.
- Names with slurs are kept off the board.
- After an update, Cubit shows what's new (this list), once. Settings → About → What's new brings it back. Players from before 1.7 are asked once whether to switch on the online features; "Not now" is final.
- Fixed: settings that redraw the page (colourway, arrow colour, high contrast) jumped back to the top.

## 1.6.1 (2026-11-05)

- Cubit is by Tay März ([taymaerz.de](https://taymaerz.de)): the credit in Settings now says so and opens the site, and About has a "Made by Tay März" link.

## 1.6.0 (2026-11-05)

- **Friends** (Rankings → Friends): swap 8-character friend codes and see each other's level, XP and best run side by side.
- **Challenge a friend**: the share text after a win carries a link that opens the same cube with your run as a ghost to race.
- **My pack**: save cubes you've won from the win sheet, and share the pack as a link. Shared packs land in More → Puzzle packs.
- **Replay controls**: pause, 2× speed and a scrub bar.
- **Stats** (tap your name on Play): wins, losses, best and average times per mode, and a five-week calendar of daily solves.
- **Streak freezes**: finishing a weekly challenge earns one (hold up to two), and each covers one missed daily cube.
- **Race your best**: replay a cube you've won before and your best run on it comes along as a ghost.
- Your best daily score shows under More → Daily cube.
- **High contrast** (Settings → Accessibility): a black-and-white colourway with line colours that stay distinct for colour-blind players.
- Fixed: replaying a solved daily cube gave a bonus hint every time; Zen and Clean replays ignored take-backs; a saved pack level didn't count towards its pack; the streak reminder stopped after a reboot; "See badges" opened the Daily tab; big cubes could freeze the screen while building; one-letter names couldn't join the rankings; full-clear replays let the pink arrow out early; leaving a level before clearing anything kept an empty saved level.
- New permission, "run at startup": used only to set the streak reminder again after a reboot.

## 1.5.0 (2026-11-04)

- **Nightmare mode** (Mode on the Play tab): arrows run a full lap round the cube before they leave, so you have to check every face they pass, back faces included. One life, a tight timer, no hints, no powerups, ×3.5 XP. A new badge, Night shift, for your first win.
- Rankings say "Player LV" for the level from XP, and each tab keeps its own subtitle.
- After a run, Global rank shows where you stand on the board even when it wasn't your best run.

## 1.4.1.1 (2026-11-03)

- Fixed the cube sometimes zooming when you tapped and then dragged to turn it. Only a two-finger pinch zooms now.
- Lifting one finger after a pinch no longer jerks the cube round.
- Flicking the cube spins the same on every phone, and it no longer flings if your finger stopped before lifting.
- Tapping to stop a spinning cube no longer removes an arrow by accident.
- Find next resets zoom and pan, so the face it turns to stays on screen.

## 1.4.1 (2026-11-03)

- Support links (Ko-fi and GitHub Sponsors) in Settings, About, and on the website.

## 1.4.0 (2026-11-02)

- **New app ID: `de.taymaerz.cubit`** (it was `com.cubit.game`). Android treats this as a new app, so it installs next to the old one rather than over it. Install 1.4.0, then uninstall the old Cubit. Progress on the old install doesn't carry over, and with rankings on you'll join the board as a new player.

## 1.3.1 (2026-11-02)

- A separate F-Droid build without the GitHub update check. Builds are now reproducible, and releases carry both `Cubit.apk` and `Cubit-fdroid.apk`.
- Get automatic updates from GitHub with Obtainium (links on the website and in the README).

## 1.3.0 (2026-11-02)

- **Weekly challenge:** one 16×16 cube for everyone, Monday to Sunday, with its own board (Rankings → Week).
- **Puzzle packs:** Pocket, Needlework, Long lines and Monster, with ten cubes each, picked for how deep the pink arrow sits.
- **Par:** every cube has a fewest-taps-to-win number. Matching it counts as on par, and there's a badge for it.
- **Ghost race:** on the daily and weekly cubes, the leader's recorded run plays on your cube by the same clock, and its cleared arrows fade.
- **Colourways you earn:** six of the twelve open with badges. There are three new badges: On par, Weekender and Collector.
- **Streak reminder (opt-in):** one notification around 7 pm if your daily streak would end tonight.
- **Share links** to the daily or weekly cube open that cube in Cubit, or the download page if the friend doesn't have it.
- **Update notices:** a small card on the Play screen when a new version is out. It can be switched off in About.
- **Yesterday's cube:** a one-time card with how you placed.

## 1.2.0 (2026-11-02)

- Settings has an About section with the version, an update check against GitHub releases, and links to the website, source and changelog. The version also sits at the bottom of Settings.
- The website shows the current version, read live from the latest release.

## 1.1.1 (2026-11-02)

- Proper adaptive app icon: the navy ground fills whatever shape your launcher uses, with no more small square on a white circle. Android 13+ themed icons get a line-art version of the cube.
- The launch screens use the same cube.

## 1.1.0 (2026-11-02)

- Opening screen: a small cube spins in, CUBIT clatters onto the split-flap board, and the tagline fades up. A tap skips it, and it's skipped when animations are turned off.
- Launch screen: the app opens on its navy ground with the icon, using Android 12's own splash screen where available, so there's no white flash.
- Loading board: if a big cube takes more than a moment to build, a LOADING board covers the wait.

## 1.0.0 (2026-11-02)

The first release.

- An endless campaign. Cubes start at 10×10 per side with about 100 winding arrows and grow to 18×18, and the pink arrow is buried deeper as levels go on.
- Clean mode, one tap from the home screen: a see-through glass cube in your colourway, with no HUD. Two-finger tap takes back a move.
- Modes Zen, Easy, Normal, Hard and Expert, plus an optional Full clear goal (every arrow off, pink last).
- A daily cube with its own board and a streak, free roam (2×2 to 18×18) and level replays.
- Powerups Scan, Shield, Freeze, Spare life and Undo, each switchable. Hints are earned for levelling up, perfect runs and daily cubes.
- Leaving a level saves it, and the save survives the app closing.
- A first-launch tutorial and setup.
- Optional global rankings: players, best runs and today's daily cube. Every ranked run is replayed and verified by the server, and runs can be watched back.
- Badges, XP, a share card, 12 colourways, haptics, sound effects and a synthesized soundtrack.
- Accessibility: a striped target, a left-handed layout, heavier arrows, and support for the system's Remove animations setting.
- Signed with the release key. Earlier test builds must be uninstalled once.
