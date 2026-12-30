# Security

## Reporting a problem

Found a way to post a score the server shouldn't accept, to crash or slow down the leaderboard, or to read data you shouldn't? Please report it privately through [GitHub's private vulnerability reporting](https://github.com/taynotfound/cubit/security/advisories/new) instead of opening a public issue. I'll reply as soon as I can.

## What the leaderboard stores

- Per install: a display name, a hash of the device's secret token, XP and run counts.
- Social (1.8): a bio if the player writes one (and reports of it, by who reported it), quick messages and challenges from friends until they're cleared (at most 50), the last 8 verified runs and level-ups for friends' feed, the current and last league week, and who invited the player.
- Friends: the friend codes a player added, and the codes of players who added them and are waiting to be added back. A request shows the receiver only the sender's name, level and friend code.
- Per ranked run: score, the level, mode, time, arrows cleared, mistakes, powerups used, and the taps (so the run can be verified and watched back).
- Crash reports (1.10.3), only while rankings and "Send crash reports" are on: app version, Android version, phone make and model and the stack trace, with no token, code or name. The newest 200 distinct crashes are kept.

There are no accounts, emails or third-party analytics, and nothing at all is sent unless global rankings are turned on in the app. Cheating isn't a security issue, but if you find a cheat the server doesn't catch, a report through the link above is welcome too.

## Deployment and admin credentials

- `PELICAN_TOKEN` belongs in the protected **pelican** GitHub environment, not in repository secrets available to branch workflows. Deployments wait for a maintainer review before the value is released. A legacy repository-level copy still exists and must be deleted after the environment copy is installed.
- If the token may have been exposed, rotate it in Pelican immediately and replace the environment secret. Secret masking only hides logs; it cannot rescue a value someone already copied.
- The admin token is created by the server as `admin.token` with mode `0600`, or supplied as `ADMIN_TOKEN` by the host. Never commit it. The admin page keeps it in the browser's local storage and sends it only to this origin; the page is served with a restrictive CSP and no external scripts.
- Backups in `server/backups/` are local to the host. Copy them off the host as well (for example, a Pelican backup target backed by S3) before relying on them for disaster recovery. The deployer requires a successful Pelican snapshot before each swap and verifies the admin page and stats API after it; it deletes only old unlocked `cubit-deploy-*` snapshots beyond its retention count.
