#!/usr/bin/env python3
"""Checks Cubit's anonymous analytics totals and prints a short report.

It reads GET /v1/admin/analytics (see server/analytics.go) with the read-only stats key, checks that the numbers
agree with each other, and flags what looks off: a drop in players or runs, a level few people win, runs that
don't verify, fewer players coming back. It only reads. Lines start with OK, INFO or FLAG.

The key is the content of stats.token beside the server binary. Pass it in CUBIT_STATS_TOKEN, or leave it out
where a proxy adds it to the request.
"""
import json, os, sys, time, urllib.request

BASE = os.environ.get("CUBIT_API", "https://cubit-lb-api.taymaerz.de")
flags = []


def get(path):
    req = urllib.request.Request(BASE + path, headers={"Accept": "application/json", "User-Agent": "cubit-analytics-check"})
    if os.environ.get("CUBIT_STATS_TOKEN"):
        req.add_header("Authorization", "Bearer " + os.environ["CUBIT_STATS_TOKEN"])
    with urllib.request.urlopen(req, timeout=30) as r:
        return json.load(r)


def say(kind, text):
    if kind == "FLAG":
        flags.append(text)
    print(f"{kind}: {text}")


def pct(a, b):
    return round(100 * a / b) if b else 0


def mean(xs):
    return sum(xs) / len(xs) if xs else 0


def main():
    try:
        health = get("/healthz")
    except Exception as e:
        say("FLAG", f"the server did not answer /healthz: {e}")
        return
    say("OK" if health.get("ok") else "FLAG", f"server health: {health}")
    try:
        a = get("/v1/admin/analytics?days=30")
    except Exception as e:
        say("FLAG", f"could not read the analytics: {e}")
        return

    today, since, days = a["today"], a["since"], a["byDay"]
    now_day = int(time.time() // 86400)
    if today != now_day:
        say("FLAG", f"the server thinks today is day {today}, the clock here says {now_day}")
    if not since:
        say("FLAG", "the server has no run counts at all")
        return

    # ---- do the numbers agree with each other?
    bad = []
    for d in days:
        if d["wins"] > d["starts"]: bad.append(f"day {d['day']}: more wins ({d['wins']}) than starts ({d['starts']})")
        if d["firstWins"] > d["wins"]: bad.append(f"day {d['day']}: more first wins than wins")
        if d["fresh"] > d["active"]: bad.append(f"day {d['day']}: more newcomers than players")
        if d["active"] > d["starts"]: bad.append(f"day {d['day']}: more players ({d['active']}) than started runs ({d['starts']})")
    starts, wins = sum(d["starts"] for d in days), sum(d["wins"] for d in days)
    for name in ("modes", "diffs", "apps"):
        s, w = sum(t["starts"] for t in a[name]), sum(t["wins"] for t in a[name])
        if (s, w) != (starts, wins): bad.append(f"{name} add up to {s} starts and {w} wins, the days to {starts} and {wins}")
    if sum(a["hours"]) != starts: bad.append(f"hours add up to {sum(a['hours'])} starts, the days to {starts}")
    campaign = next((t for t in a["modes"] if t["name"] == "campaign"), {"starts": 0, "wins": 0})
    levels = a["levels"].get("all", [])
    if sum(l["starts"] for l in levels) != campaign["starts"]: bad.append("campaign levels don't add up to the campaign's starts")
    if sum(l["wins"] for l in levels) != campaign["wins"]: bad.append("campaign levels don't add up to the campaign's wins")
    al = a["atLeast"]
    if any(al[i] < al[i + 1] for i in range(len(al) - 1)) or (al and al[0] > a["registered"]): bad.append(f"the runs-per-player steps are out of order: {al}")
    if not a["wonToday"] <= a["won7"] <= a["won30"] <= a["registered"]: bad.append("won today / 7 days / 30 days are out of order")
    for c in a["cohorts"]:
        if any(n > m for n, m in c["back"]): bad.append(f"week {c['day']}: more players came back than signed up")
        k = c.get("kept")
        if k and (k[0] > c["size"] or any(k[i] < k[i + 1] for i in range(len(k) - 1))): bad.append(f"week {c['day']}: 'still winning' numbers out of order {k}")
    for b in bad:
        say("FLAG", "numbers disagree: " + b)
    if not bad:
        say("OK", "the numbers agree with each other (days, modes, difficulties, app versions, hours, levels, sign-up weeks)")

    # ---- how is the game doing? Only whole days count: not today, and not the day counting began.
    whole = [d for d in days if since < d["day"] < today]
    t = days[-1]
    say("INFO", f"today so far (day {today}, UTC): {t['active']} played, {t['signups']} new, {t['starts']} runs started, {t['wins']} won")
    say("INFO", f"players with a verified run: {a['wonToday']} today, {a['won7']} in 7 days, {a['won30']} in 30 days, of {a['registered']} signed up")
    hour = int(time.time() % 86400 // 3600)
    if t["starts"] == 0 and hour >= 8 and today > since:
        say("FLAG", f"no run has been counted today and it is {hour}:00 UTC: the server may have stopped counting")

    sign = [d["signups"] for d in days[:-1]]  # sign-ups come from the profiles, so every day counts
    if len(sign) >= 8:
        y, before = sign[-1], mean(sign[-8:-1])
        say("FLAG" if before >= 5 and y < 0.5 * before else "INFO", f"new players yesterday: {y} (the 7 days before averaged {before:.1f})")

    if len(whole) < 3:
        say("INFO", f"run counts began on day {since}; only {len(whole)} whole day(s) so far, so no trend checks yet")
    else:
        y, prior = whole[-1], whole[-8:-1]
        for key, label in (("active", "players"), ("starts", "runs started")):
            before = mean([d[key] for d in prior])
            kind = "FLAG" if before >= 10 and y[key] < 0.6 * before else "INFO"
            say(kind, f"{label} yesterday: {y[key]} (the {len(prior)} days before averaged {before:.1f})")
        rate, before = pct(y["wins"], y["starts"]), pct(sum(d["wins"] for d in prior), sum(d["starts"] for d in prior))
        say("FLAG" if y["starts"] >= 50 and rate < before - 10 else "INFO", f"runs won yesterday: {rate}% (before: {before}%)")
        fresh, first = sum(d["fresh"] for d in whole), sum(d["firstWins"] for d in whole)
        if fresh:
            say("INFO", f"newcomers: {first} first wins for {fresh} newcomer-days ({pct(first, fresh)}%)")

    rejected = sum(d["rejected"] for d in days)
    if wins >= 40 and rejected > 0.05 * wins:
        say("FLAG", f"{rejected} submitted runs did not verify, against {wins} that did: a bug in an app version, or cheating")
    elif starts:
        say("INFO", f"in the period: {starts} runs started, {wins} won ({pct(wins, starts)}%), {rejected} did not verify")

    early = [l for l in levels if l["level"] <= 12 and l["starts"] >= 30]
    for l in early:
        if pct(l["wins"], l["starts"]) < 50:
            say("FLAG", f"campaign level {l['level']}: only {pct(l['wins'], l['starts'])}% of {l['starts']} started runs were won")
    if early:
        say("INFO", "campaign levels (started, won): " + ", ".join(f"L{l['level']} {l['starts']}/{pct(l['wins'], l['starts'])}%" for l in early))
    else:
        say("INFO", "no early campaign level has 30 started runs yet")

    builds = {k: v for k, v in a["levels"].items() if k != "all"}
    if len(builds) > 1:
        parts = []
        for k, ls in sorted(builds.items()):
            s, w = sum(l["starts"] for l in ls if l["level"] <= 3), sum(l["wins"] for l in ls if l["level"] <= 3)
            if s >= 30: parts.append(f"{'before 1.12' if k == 'old' else 'build ' + k}: {pct(w, s)}% of {s}")
        if len(parts) > 1:
            say("INFO", "levels 1 to 3 won, by app version: " + "; ".join(parts))

    day1 = [(c["day"], c["back"][0]) for c in a["cohorts"] if c["back"][0][1] >= 20]
    if len(day1) >= 2:
        (w1, (n1, m1)), (w0, (n0, m0)) = day1[0], day1[1]
        kind = "FLAG" if pct(n1, m1) < pct(n0, m0) - 10 else "INFO"
        say(kind, f"came back the day after signing up: {pct(n1, m1)}% of {m1} (week before: {pct(n0, m0)}% of {m0})")
    kept = [(c["size"], c["kept"]) for c in a["cohorts"] if c.get("kept") and c["size"] >= 20 and c["day"] + 13 <= today]
    if kept:
        size, k = kept[0]
        say("INFO", f"newest sign-up week old enough to judge: {pct(k[0], size)}% won a run a day or more later, {pct(k[1], size)}% a week or more later ({size} players)")

    print()
    print(f"RESULT: {len(flags)} flag(s)" + ("" if not flags else ": " + " | ".join(flags)))


if __name__ == "__main__":
    main()
    sys.exit(0)
