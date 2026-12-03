"""Cuts the TikTok (also fine for Reels and Shorts) described in promo/TIKTOK.md from tools/tiktok.sh's recordings of the
real app: five fast clips with captions inside TikTok's safe zone, the game's own taps, bombs and win sound at their
logged moments over its music, and an end card.

Usage: python3 tools/tiktok.py <recordings folder> <output file> <repo root> [--no-music]
With --no-music only the sound effects play, so you can lay a trending sound on top in TikTok's editor.
"""
import os, random, subprocess, sys, tempfile
from PIL import Image, ImageDraw, ImageFont

SP, OUT, REPO = sys.argv[1], sys.argv[2], sys.argv[3]
MUSIC = "--no-music" not in sys.argv[4:]
FONT = f"{REPO}/app/src/main/assets/fonts/BarlowCondensed-Bold.ttf"
FONT2 = f"{REPO}/app/src/main/assets/fonts/Barlow-Medium.ttf"
RAW = f"{REPO}/app/src/main/res/raw"
W, H, FPS = 1080, 1920, 30
NAVY, YELLOW, PINK, WHITE, MUTED = (14, 27, 61), (255, 199, 44), (255, 61, 127), (244, 246, 251), (174, 184, 208)
# TikTok draws its own UI over the video: the tabs at the top, the buttons down the right and the caption at the
# bottom. Captions stay between y 250 and 1450 and clear of the right-hand 150 px.
CAP_Y, SAFE_R = 250, 150
TMP = tempfile.mkdtemp(prefix="tiktok-")
rnd = random.Random(7)

def font(sz, f=FONT): return ImageFont.truetype(f, sz)

def caption(path, lines, accent):
    """A transparent frame with big captions: white text on a navy panel with an accent bar, Cubit's look."""
    im = Image.new("RGBA", (W, H), (0, 0, 0, 0)); d = ImageDraw.Draw(im)
    f = font(104 if max(len(l) for l in lines) <= 16 else 84)
    boxes = [d.textbbox((0, 0), l, font=f) for l in lines]
    lh = max(b[3] - b[1] for b in boxes) + 18
    bw, bh = max(b[2] - b[0] for b in boxes) + 96, lh * len(lines) + 52
    cx = (W - SAFE_R) // 2 + 30  # centred in the part TikTok leaves free
    x0, y0 = cx - bw // 2, CAP_Y
    d.rounded_rectangle([x0, y0, x0 + bw, y0 + bh], 22, fill=NAVY + (238,))
    d.rectangle([x0, y0 + 20, x0 + 12, y0 + bh - 20], fill=accent)
    for i, (l, b) in enumerate(zip(lines, boxes)):
        fill = PINK if accent == PINK and i == len(lines) - 1 else WHITE
        d.text((cx - (b[2] - b[0]) // 2 - b[0], y0 + 26 + i * lh - b[1]), l, font=f, fill=fill)
    im.save(path)

def endcard(path):
    im = Image.new("RGB", (W, H), NAVY); d = ImageDraw.Draw(im)
    icon = Image.open(f"{REPO}/docs/img/icon-512.png").convert("RGBA").resize((330, 330), Image.LANCZOS)
    im.paste(icon, ((W - 330) // 2, 380), icon)
    def center(t, y, f, c):
        b = d.textbbox((0, 0), t, font=f); d.text(((W - (b[2] - b[0])) // 2 - b[0], y), t, font=f, fill=c)
    center("CUBIT", 760, font(200), WHITE)
    center("FREE THE PINK ARROW", 985, font(84), PINK)
    center("Free · No ads · No account · Open source", 1105, font(46, FONT2), WHITE)
    d.rounded_rectangle([150, 1210, W - 150, 1340], 12, fill=YELLOW)
    center("PLAY IN YOUR BROWSER", 1233, font(76), NAVY)
    center("Link in bio · Android app on F-Droid", 1375, font(44, FONT2), MUTED)
    im.save(path)

def events(name):
    """(seconds into the recording, "tap" | "bomb" | "win") from the demo's log lines."""
    start = float(open(f"{SP}/start_{name}.txt").read())
    out = []
    for line in open(f"{SP}/log_{name}.txt"):
        p = line.split()
        if len(p) > 5 and "CubitDemo" in line: out.append((float(p[0]) - start, p[-1]))
    return out

def first_tap(name):
    ev = events(name)
    return ev[0][0] if ev else 2.0

def win(name):
    return next((t for t, k in events(name) if k == "win"), None)

def clip(i, src, t0, dur, caps, speed=1.0, fit=False):
    """Clip i: dur seconds of the video (after speeding up) from recording src at t0. caps: [(from, to, lines, accent)]
    in clip time. fit shows the whole screen (for the home screen); otherwise the game is cropped to fill the frame."""
    t0 = max(0.0, t0)
    inputs = ["-ss", f"{t0:.3f}", "-t", f"{dur * speed + 0.2:.3f}", "-i", f"{SP}/raw_{src}.mp4"]
    if fit:  # 720×1600 → the whole screen, with navy either side
        geo = f"scale=-2:{H}:flags=lanczos,pad={W}:{H}:(ow-iw)/2:0:color=0x0E1B3D"
    else:    # drop the status and navigation bars and fill 9:16
        geo = f"crop=686:1220:17:210,scale={W}:{H}:flags=lanczos"
    vf = [f"[0:v]setpts=(PTS-STARTPTS)/{speed},{geo},fps={FPS},format=yuv420p,trim=0:{dur}[g0]"]
    last = "g0"
    for k, (a, b, lines, accent) in enumerate(caps):
        p = f"{TMP}/cap{i}_{k}.png"; caption(p, lines, accent)
        inputs += ["-loop", "1", "-t", f"{dur}", "-i", p]
        b = min(b, dur)
        # A quick pop-in: TikTok captions that appear with the beat hold attention better than ones that sit there.
        vf.append(f"[{k+1}:v]format=rgba,fade=in:st={a}:d=0.12:alpha=1[c{k}]")
        vf.append(f"[{last}][c{k}]overlay=0:0:enable='between(t,{a},{b})'[g{k+1}]"); last = f"g{k+1}"
    vf.append(f"[{last}]null[v]")
    j = len(caps) + 1
    inputs += ["-f", "lavfi", "-t", f"{dur}", "-i", "anullsrc=r=44100:cl=stereo"]
    mix, af = [f"[{j}:a]"], []; j += 1
    for t, kind in (events(src) if os.path.exists(f"{SP}/log_{src}.txt") else []):
        rt = (t - t0) / speed
        if rt < 0 or rt > dur - 0.1: continue
        files = {"tap": [f"sfx_slide_{rnd.randint(1, 3)}.ogg"], "bomb": ["sfx_boom.ogg"], "win": ["sfx_win.ogg"]}.get(kind, [])
        for f in files:
            inputs += ["-i", f"{RAW}/{f}"]
            af.append(f"[{j}:a]volume={1.0 if kind != 'tap' else 0.8},adelay={int(rt * 1000)}:all=1[s{j}]"); mix.append(f"[s{j}]"); j += 1
    af.append(f"{''.join(mix)}amix=inputs={len(mix)}:normalize=0:dropout_transition=0,atrim=0:{dur}[a]")
    out = f"{TMP}/clip{i}"
    subprocess.run(["ffmpeg", "-v", "error", "-y", *inputs, "-filter_complex", ";".join(vf + af), "-map", "[v]", "-map", "[a]",
                    "-c:v", "libx264", "-preset", "medium", "-crf", "16", "-pix_fmt", "yuv420p", "-r", str(FPS),
                    "-c:a", "pcm_s16le", "-t", f"{dur}", f"{out}.mkv"], check=True)
    return f"{out}.mkv", dur

# ---------- the storyboard (promo/TIKTOK.md) ----------
Y, P = YELLOW, PINK
lv, bm, cl = first_tap("level"), first_tap("bombs"), first_tap("clean")
w = win("level") or (lv + 20)
clips = [
    # 1. Hook. The cube is already moving: no logo, no intro.
    clip(1, "level", lv - 0.4, 5.4, [(0.0, 2.3, ["100+ ARROWS.", "ONLY ONE MATTERS."], P),
                                     (2.4, 5.4, ["TAP ONE. IT SLIDES OFF", "IF NOTHING'S IN THE WAY"], Y)]),
    # 2. Bombs: the loudest moment, early.
    clip(2, "bombs", bm + 2.0, 3.6, [(0.0, 3.6, ["SOME ARROWS", "ARE BOMBS"], Y)], speed=1.25),
    # 3. Clean mode: a breath.
    clip(3, "clean", cl + 3.0, 3.2, [(0.0, 3.2, ["OR TURN IT ALL OFF.", "JUST THE CUBE."], Y)]),
    # 4. Home screen: the daily cube and the advent calendar.
    clip(4, "home", 3.0, 2.8, [(0.0, 2.8, ["A NEW CUBE EVERY DAY", "+ AN ADVENT CALENDAR"], Y)], fit=True),
    # 5. Payoff: back to the first cube as the pink arrow flies.
    clip(5, "level", w - 3.4, 5.0, [(0.0, 3.3, ["DIG OUT", "THE PINK ONE..."], Y), (3.4, 5.0, ["FREED."], P)]),
]
END = 2.8
ec = f"{TMP}/endcard.png"; endcard(ec)
body = sum(d for _, d in clips)
total = body + END

inputs, vf = [], []
for k, (f, _) in enumerate(clips): inputs += ["-i", f]
n = len(clips)
inputs += ["-loop", "1", "-t", f"{END}", "-i", ec]
vf.append("".join(f"[{k}:v][{k}:a]" for k in range(n)) + f"concat=n={n}:v=1:a=1[body][sfx]")
vf.append(f"[{n}:v]fps={FPS},format=yuv420p,setsar=1,settb=1/{FPS}[e]")
vf.append(f"[body]fps={FPS},setsar=1,settb=1/{FPS}[b];[b][e]xfade=transition=fade:duration=0.35:offset={body - 0.35}[v]")
mix = ["[sfx]"]
j = n + 1
if MUSIC:
    inputs += ["-stream_loop", "-1", "-i", f"{RAW}/music_play.ogg", "-i", f"{RAW}/music_menu.ogg"]
    vf.append(f"[{j}:a]atrim=0:{body},volume=0.5,afade=out:st={body - 0.5}:d=0.5[m]")
    vf.append(f"[{j+1}:a]atrim=0:{END},volume=0.6,afade=out:st={END - 0.6}:d=0.6,adelay={int((body - 0.2) * 1000)}:all=1[mm]")
    mix += ["[m]", "[mm]"]
vf.append(f"{''.join(mix)}amix=inputs={len(mix)}:normalize=0:dropout_transition=0,alimiter=limit=0.9,apad,atrim=0:{total}[a]")
subprocess.run(["ffmpeg", "-v", "error", "-y", *inputs, "-filter_complex", ";".join(vf), "-map", "[v]", "-map", "[a]",
                "-c:v", "libx264", "-preset", "slow", "-crf", "18", "-profile:v", "high", "-pix_fmt", "yuv420p", "-r", str(FPS),
                "-c:a", "aac", "-b:a", "192k", "-movflags", "+faststart", "-t", f"{total}", OUT], check=True)
print(OUT, f"{total:.1f} s")
