# Cubit leaderboard

Zero-dependency Go API behind `https://cubit-lb-api.taymaerz.de`.

Ranked runs are **verified, not trusted**:
1. The app opens a run with `POST /v1/runs`.
2. It records every tap.
3. It sends them to `POST /v1/runs/{id}/finish`.
4. The server regenerates the exact cube (`puzzle.go` is a bit-identical port of the app's generator, pinned by fingerprint tests on both sides), replays the taps under the game rules, and computes score and XP itself.
   Powerups are recorded as negative arrow indices (-1 shield, -2 freeze +15 s, -3 spare life), each allowed once per run and only where the difficulty has lives or a timer. `Clean` is Zen rules with a tag: the board shows it and counts each player's `cleanRuns`. `Nightmare` runs are generated and replayed on a lap cube (`LevelSpec.Lap`): an arrow only leaves if its whole lap round the cube is clear. It has one life, a timer and no powerups.

**Rejected outright:** impossible runs, such as a tap on a blocked or missing arrow, running out of lives, a backwards clock, or a pink arrow that never gets out.

**Held for review:** runs that look automated: superhuman or metronomic tapping, a clock that doesn't match the server's, or exactly the taps and times of another player's run. At most 10 of one player's runs wait at a time (a newer one replaces the oldest), and banning a player clears theirs.

## Admin
The token is in `admin.token`, created with 0600 permissions on first start. Send it as a bearer token. A second one, in `stats.token`, only reads `GET /v1/admin/analytics`: it is for a script or a scheduled check that should see the anonymous totals and nothing about players.

| Endpoint | Purpose |
|---|---|
| `GET /v1/admin/held` | List held runs with their reasons |
| `POST /v1/admin/held/{run}` | `{"action":"approve"}` or `{"action":"reject"}` |
| `GET /v1/admin/stats` | Player counts: `registered` (turned rankings on), `ranked` (has a verified run), `banned`, `newLast7Days`, `heldRuns` |
| `GET /v1/admin/analytics?days=30` | Anonymous totals for the admin page's Analytics tab (7, 30 or 90 days): players and runs per day, campaign levels started and won, runs by mode, difficulty and app build, sign-up weeks and how many came back. See `analytics.go` |
| `GET /v1/admin/feedback` | Messages from the app, answers to its questions, polls and the Support page. See `feedback.go` |
| `DELETE /v1/admin/feedback/{id}` | Delete a message that's dealt with (they go by themselves after a year) |
| `POST /v1/admin/poll` | `{"question":"…","options":["…","…"]}` opens a poll and ends the open one; an empty question only ends it |
| `POST /v1/admin/support` | `{"cost":"12 €","coffees":4,"supporters":["…"]}` for the app's Support page |
| `GET /v1/admin/devices` | List all players |
| `POST /v1/admin/devices/{id}` | `{"banned":true}` and/or `{"name":"New name"}` |

`GET /v1/leaderboard` lists the top 50 and gives the number of ranked players as `total`.

Public, read-only and open to other sites (CORS), for the website:

| Endpoint | |
|---|---|
| `GET /v1/stats` | `players` (has a verified run) and `registered` |
| `GET /v1/profile/{code}` | An opt-in public profile by friend code; 404 unless the player switched it on |
| `GET /v1/endless`, `GET /v1/endless/{day}` | Best endless runs, and one day's daily endless runs |
| `GET /v1/speedrun/{day}` | One day's fastest speedruns (`ms`, bumps included), and how many players have a time |
| `GET /v1/world` | The World Cube: id, recipe, arrows left, players; `?id=&since=<v>` gives only what was cleared since |

Feedback, all without a token: `POST /v1/feedback` (a message), `/v1/mood`, `/v1/levelvote`, `/v1/poll` and `/v1/habits`
(one more on a count), and `GET /v1/news` (the open poll and what the Support page says).

Endless runs: `POST /v1/endless` (`{"daily":true}` for the day's shared seed) returns an id and seed; each cube is then a
ranked run with `"mode":"endless"`, and the server counts a cube only once it verifies. `POST /v1/me/profile` turns the
caller's public page on or off.

Speedruns (`speedrun.go`): a ranked run with `"mode":"speedrun"`, `"day"` and `"difficulty":"Zen"`. It is finished with
`{"cubes":[[[arrow,ms],…],…]}`, the taps of all three cubes on one running clock without the seconds for bumps. The server
works out the time, so the phone never sends one.

The World Cube is one shared 24×24 cube: `POST /v1/world/tap` (`{"id":…,"arrow":…}`) checks the tap against the
shared board and clears it (and anything a bomb takes) for everyone. Freeing the pink arrow wins the cube and starts the next.

Friends (signed in): `POST /v1/friends/{code}` adds a friend and leaves them a request to add you back, or accepts the
one they left you (404 for a code nobody has); `DELETE /v1/friends/{code}` removes a friend, ignores their request, or
takes back yours; `GET /v1/me/friends` gives your friends as the server has them and the requests waiting for you.

Social (signed in, `social.go`): `POST /v1/me/bio` (`{"bio":…}`, 140 characters, no links, handles or numbers);
`POST /v1/report/{code}` reports a bio (three reporters hide it until an admin decides; a report counts only from a
player with a verified run who joined at least an hour ago, here and for cubes); `POST /v1/friends/{code}/note`
(`{"msg":n}` for one of the app's fixed messages, or `{"challenge":payload}`, only between friends who added each other)
and `DELETE /v1/me/inbox/{id}`; notes and friends' feed come with `GET /v1/me/friends`. `GET /v1/me/league` is the
caller's league week. `POST /v1/me/invited-by/{code}` (new players only) and `POST /v1/me/rewards` handle invites;
`GET /v1/stats` gives the `goal` for Road to 1,000.

Moderation: `GET /v1/admin/reports` lists reported bios; `POST /v1/admin/reports/{code}` with `{"action":"keep"}`,
`"remove"` or `"lock"` (removed, and no new bio). Set `NTFY_URL` (and `NTFY_TOKEN` if the topic needs one) to get a
push for each report; otherwise they're logged.

Clubs (signed in, `clubs.go`): `POST /v1/clubs` (`{"name":…}`, filtered like player names) starts one;
`POST /v1/clubs/{code}/join`, `POST /v1/me/club/leave`, and `DELETE /v1/me/club/members/{code}` (owner only, by friend
code). `GET /v1/me/club` gives your club, its members' XP this week, and the top 20 clubs (without join codes). Joining, leaving and starting
have a 10-minute cooldown. Admin: `GET /v1/admin/clubs` lists every club; `POST /v1/admin/clubs/{code}`
`{"action":"remove"}` disbands one.

Community cubes (`community.go`): `POST /v1/cubes` (`{"title","n","maxLen","seed","special"}`, signed in, 5 a day
counting removed ones, 50 kept) publishes a cube from the app's cube maker. It starts in `"state":"testing"`: only its author sees it until they
clear it in a verified run (the playtest; their best time is `authorMs`). Then it's live, or, with review switched on,
`"review"` until an admin approves it. Untested cubes are dropped after 7 days. `GET /v1/cubes?sort=top|new&page=`
lists live cubes, admin picks first on top (`&mine=1` your own, any state); `POST`/`DELETE /v1/cubes/{id}/like`,
`POST /v1/cubes/{id}/rate` (`{"rating":1|2|3}` easy/just right/hard, only once you've cleared it),
`POST /v1/cubes/{id}/report` (three reporters hide it), `DELETE /v1/cubes/{id}` (author). A verified free run on a
live community cube counts as a win on it, once per player. Admin: `GET /v1/admin/cubes?view=review|reported|all|testing`;
`POST /v1/admin/cubes/{id}` `{"action": "approve"|"keep"|"feature"|"unfeature"|"remove"}`;
`GET`/`POST /v1/admin/settings` `{"reviewCubes": true}`.

## Admin panel

`GET /admin` is a small web page (embedded in the binary, `admin.html`) over the admin API: stats, the community cube
review queue and reports, reported bios, held runs, clubs and players (rename, ban, and the Developer flag:
`POST /v1/admin/devices/{id}` `{"dev": true}` puts a DEV tag on that player everywhere and a Developer badge on their
profile; players can't send it themselves). Open `https://cubit-lb-api.taymaerz.de/admin` and paste the admin token.

Twist mode (`"difficulty":"Twist"`) records each face twist as move `-10 - face`; the replay turns that face's arrowheads.

## Names
Names with slurs or the worst abuse are refused (`names.go`): a new player registers as "Player", a rename is ignored, and names already in the database are reset to "Player" when the server starts. The list is short on purpose. For anything it misses, rename or ban the player with the endpoint above, and add the word to the list.

## Deploy
```
CGO_ENABLED=0 go build -trimpath -ldflags="-s -w" -o cubit-leaderboard .
```
Upload the binary to the Pelican server and restart it. Data lives in `cubit-db.json`, with a `.bak` copy of the previous save. Requests that bypass the HTTPS proxy are refused. Set `CUBIT_ALLOW_DIRECT=1` only for local testing. Any loopback or private address counts as the proxy; set `CUBIT_PROXY_IP` to the proxy's address to accept only that one.

GitHub Actions does this automatically on a push to `main` that changes `server/**` (or from a manual **Server CI and deploy** run). It builds the Linux binary with the commit in `main.buildID`, creates and waits for a **Pelican backup**, uploads the binary as `cubit-leaderboard.new` **while the old process is still serving**, chmods it, then atomically swaps it in and sends one restart. The old binary is kept as `cubit-leaderboard.previous` until the new build answers `https://cubit-lb-api.taymaerz.de/healthz` with the expected build ID, the admin page matches the build's `admin.html` SHA-256, and `/v1/stats` returns a player count. If any check fails, the deployer restores the previous binary and restarts that. Upload time is therefore outside the downtime window; a normal restart is the only interruption. A failed backup aborts before the binary is touched.

The deploy job uses the protected GitHub environment **`pelican`**. Put `PELICAN_TOKEN` in that environment's secrets (Settings → Environments → pelican → Environment secrets), with a required reviewer, not in a repository secret available to every branch workflow. Use a Pelican **Client API key** for the account that can access server `ca71183a`, with file write/update/delete and power permissions, and backup create/read/delete. The workflow sets `CUBIT_BACKUP=required` and keeps the newest seven `cubit-deploy-*` snapshots (`CUBIT_BACKUP_KEEP`), so a key or panel without backup capacity fails safely before deployment. The repository still has a legacy repository-level `PELICAN_TOKEN`; move the value to the environment and delete the repository copy, then rotate the key. Until that is done, the environment approval gates the deploy job but does not scope the secret. Optional repository variables are `PELICAN_URL` (https only), `PELICAN_SERVER` and `CUBIT_HEALTH_URL`. To test the deployer without a token:
```
cd server && go run ./cmd/pelican-deploy --dry-run
```

The deployer no longer consumes upload time after stopping the server, and it treats the health endpoint — not Pelican's lagging `current_state` — as authoritative. A server that is `starting` but serving the new build is a success.

The pre-deploy snapshot is stored by Pelican's backup storage. If that storage is on the same host, it protects against a bad binary but not host loss; configure the panel to store backups in S3 (or another off-host target) for disaster recovery. The server's own daily `backups/cubit-db-*.json` files are a second local copy, not an off-site one. The deployer sorts the panel's list itself and deletes only old unlocked `cubit-deploy-*` snapshots beyond the newest seven; it never touches a user-created or locked backup. If the panel is already at its backup limit, the deployer deletes the oldest finished, unlocked `cubit-deploy-*` snapshot to make room and retries once; it never deletes a user-created or locked backup, so a panel filled only with those still blocks the deploy safely before the binary is touched. To drill a restore, download a completed Pelican backup, stop the server, replace `cubit-db.json` with the archive's copy (keep the current file as `cubit-db.json.pre-restore`), start it, then confirm `/healthz` and `/v1/stats` answer. Do this on a staging Pelican server first if possible.
