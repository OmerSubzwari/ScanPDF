"""Prototype of the "Magic" document filter (tuning tool for the Kotlin port).

Usage: python -I tools/magic_prototype.py <samples_dir>
Writes <samples_dir>/out/page2_magic.png and out/side_by_side.png and prints stats.
Plain numpy only, so every step maps 1:1 to Kotlin loops.
"""
import sys
import time
from collections import deque
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw

# ---- Tuned constants (ported verbatim to Kotlin) ----
WHITE_POINT = 235            # luminance at or above this becomes pure white (255)
GREY_LIFT_START = 218        # L below this is ink/ruled line (darkened, speck-tested); START..WHITE_POINT is smoothstepped from INK_LEVEL up to 255
INK_LEVEL = 190              # output L of a pixel at GREY_LIFT_START (the ruled-line level); extra constant needed by the curve form
INK_GAMMA = 0.33             # ink L -> INK_LEVEL*(L/START)^(1/INK_GAMMA); gamma < 1 gives exponent > 1: dark ink stays dark, pale lines come up toward INK_LEVEL
INK_CHROMA_BOOST = 8.0       # >= 0: ink RGB is pushed away from its own grey by this fraction, faded to 0 for vivid ink (chroma GUARD/2..GUARD*5/6)
CHROMA_GUARD = 60            # pixels with max(RGB)-min(RGB) >= this (and not ink) are left untouched
SPECK_MAX_AREA_FRACTION = 0.00001  # dark blob area limit as a fraction of width*height
SPECK_INK_DISTANCE = 8       # px at REFERENCE_SIDE; a blob with other ink within this distance of its bounding box is kept
REFERENCE_SIDE = 1600.0      # long side (px) of the page the constants were tuned on (page2_b.png); the speck area limit scales with the page, so the distance does too
SHARPEN_AMOUNT = 0.5         # unsharp-mask strength on luminance
SHARPEN_RADIUS = 1           # box-blur radius (px) of the unsharp mask

# ---- ShadowRemover.kt constants ----
GRID, ERASE_RADIUS, BLUR_RADIUS, MIN_PAPER = 200, 1, 1, 40


def lum_int(rgb):
    r, g, b = (rgb[..., i].astype(np.int64) for i in range(3))
    return (r * 299 + g * 587 + b * 114) // 1000


def _neigh(grid, radius, op):
    h, w = grid.shape
    out = np.empty_like(grid)
    for y in range(h):
        for x in range(w):
            blk = grid[max(0, y - radius):y + radius + 1, max(0, x - radius):x + radius + 1]
            out[y, x] = op(blk)
    return out


def _neigh_fast(grid, radius, mode):
    h, w = grid.shape
    p = np.pad(grid, radius, mode='constant', constant_values=(-1 if mode == 'max' else 0))
    stack = [p[dy:dy + h, dx:dx + w] for dy in range(2 * radius + 1) for dx in range(2 * radius + 1)]
    if mode == 'max':
        return np.max(stack, axis=0)
    cnt = np.pad(np.ones_like(grid), radius)
    cstack = [cnt[dy:dy + h, dx:dx + w] for dy in range(2 * radius + 1) for dx in range(2 * radius + 1)]
    s = np.sum(stack, axis=0)
    c = np.sum(cstack, axis=0)
    return np.floor(s / c + 0.5).astype(np.int64)  # Kotlin average().roundToInt()


def shadow_remove(rgb):
    """Exact port of ShadowRemover.clean(blackAndWhite=false). rgb: HxWx3 uint8."""
    h, w, _ = rgb.shape
    lum = lum_int(rgb)
    cell = max(1, (max(w, h) + GRID - 1) // GRID)
    gw, gh = (w + cell - 1) // cell, (h + cell - 1) // cell
    pad = np.zeros((gh * cell, gw * cell), np.int64)
    pad[:h, :w] = lum
    grid = pad.reshape(gh, cell, gw, cell).max(axis=(1, 3))  # padding zeros never exceed lum
    grid = _neigh_fast(grid, ERASE_RADIUS, 'max')
    grid = _neigh_fast(grid, BLUR_RADIUS, 'avg')
    # bilinear stretch
    ys = np.clip((np.arange(h) + 0.5) / cell - 0.5, 0, gh - 1).astype(np.float32)
    xs = np.clip((np.arange(w) + 0.5) / cell - 0.5, 0, gw - 1).astype(np.float32)
    y0 = ys.astype(int); y1 = np.minimum(y0 + 1, gh - 1); fy = (ys - y0)[:, None]
    x0 = xs.astype(int); x1 = np.minimum(x0 + 1, gw - 1); fx = (xs - x0)[None, :]
    g = grid.astype(np.float32)
    top = g[y0][:, x0] * (1 - fx) + g[y0][:, x1] * fx
    bot = g[y1][:, x0] * (1 - fx) + g[y1][:, x1] * fx
    paper = np.floor(top * (1 - fy) + bot * fy + 0.5).astype(np.int64)
    bg = np.maximum(paper, MIN_PAPER)[..., None]
    out = np.minimum(rgb.astype(np.int64) * 255 // bg, 255)
    return out.astype(np.uint8)


def label_dark(dark):
    """4-connected components of a bool mask. Returns (labels int32, list of (area,y0,y1,x0,x1))."""
    h, w = dark.shape
    labels = np.zeros((h, w), np.int32)
    comps = []
    ys, xs = np.nonzero(dark)
    flat = dark.ravel().tolist()
    lab = labels.ravel()
    n = 0
    for y, x in zip(ys.tolist(), xs.tolist()):
        i = y * w + x
        if lab[i]:
            continue
        n += 1
        lab[i] = n
        q = deque([i])
        area = 0
        by0 = by1 = y; bx0 = bx1 = x
        while q:
            j = q.popleft()
            area += 1
            cy, cx = divmod(j, w)
            if cy < by0: by0 = cy
            if cy > by1: by1 = cy
            if cx < bx0: bx0 = cx
            if cx > bx1: bx1 = cx
            for k, ok in ((j - 1, cx > 0), (j + 1, cx < w - 1), (j - w, cy > 0), (j + w, cy < h - 1)):
                if ok and flat[k] and not lab[k]:
                    lab[k] = n
                    q.append(k)
        comps.append((area, by0, by1, bx0, bx1))
    return lab.reshape(h, w), comps


def find_specks(lum, thresh, max_area, dist):
    """Returns list of speck components (area, bbox) plus the label map."""
    labels, comps = label_dark(lum < thresh)
    h, w = lum.shape
    specks = []
    for idx, (area, y0, y1, x0, x1) in enumerate(comps, 1):
        if area > max_area:
            continue
        wy0, wy1 = max(0, y0 - dist), min(h, y1 + dist + 1)
        wx0, wx1 = max(0, x0 - dist), min(w, x1 + dist + 1)
        win = labels[wy0:wy1, wx0:wx1]
        if np.any((win != 0) & (win != idx)):
            continue
        specks.append(idx)
    return labels, specks


def box_blur(a, r):
    h, w = a.shape
    p = np.pad(a, r, mode='edge')
    c = np.cumsum(np.cumsum(p, 0), 1)
    c = np.pad(c, ((1, 0), (1, 0)))
    k = 2 * r + 1
    s = c[k:k + h, k:k + w] - c[:h, k:k + w] - c[k:k + h, :w] + c[:h, :w]
    return s / (k * k)


def smoothstep(t):
    t = np.clip(t, 0.0, 1.0)
    return t * t * (3 - 2 * t)


def magic(rgb):
    """rgb: HxWx3 uint8 straight from camera/Original filter. Returns uint8."""
    h, w, _ = rgb.shape
    src = shadow_remove(rgb).astype(np.float64)
    L = (src[..., 0] * 299 + src[..., 1] * 587 + src[..., 2] * 114) / 1000.0
    ink = L < GREY_LIFT_START
    rawc = src.max(-1) - src.min(-1)
    guard = (rawc >= CHROMA_GUARD) & ~ink

    # vivid ink (high chroma) keeps its colour and weight: fade the darkening and the boost out
    vivid = 1.0 - smoothstep((rawc - CHROMA_GUARD / 2) / (CHROMA_GUARD / 3))

    # neutral greys (ruled lines, paper cast, chroma <= 12) are not boosted: a boost would amplify the paper's warm tint; full boost from chroma 24
    grey_gate = smoothstep((rawc - 12) / 12)

    # 1. tone curve on luminance, applied as scale factor (RGB ratios, i.e. hue, are kept).
    #    Darkening is defined for every pixel (L above START is pulled down to INK_LEVEL first), weighted by `vivid`,
    #    then faint greys are eased toward 255 by t. At L = START t = 0 and both sides agree, so there is no step.
    Lt = INK_LEVEL * (np.minimum(L, GREY_LIFT_START) / GREY_LIFT_START) ** (1.0 / INK_GAMMA)
    Lt = np.where(L > GREY_LIFT_START, INK_LEVEL, Lt)
    scale = np.where(L > 0, Lt / np.maximum(L, 1e-6), 1.0)
    scale = 1.0 + (scale - 1.0) * vivid
    dark = src * scale[..., None]
    t = np.where(L >= WHITE_POINT, 1.0, smoothstep((L - GREY_LIFT_START) / (WHITE_POINT - GREY_LIFT_START)))
    t = t * vivid  # tinted pixels (chroma GUARD/2..GUARD*5/6) are lifted less and less; at CHROMA_GUARD not at all (soft guard)
    out = dark + (255 - dark) * t[..., None]

    # 2. ink chroma boost (push away from own grey), fading out for vivid ink and across START..WHITE_POINT (weight 1 - t)
    Lo = (out[..., 0] * 299 + out[..., 1] * 587 + out[..., 2] * 114) / 1000.0
    k = INK_CHROMA_BOOST * vivid * grey_gate * (1.0 - t)
    d = out - Lo[..., None]  # offset from own grey; boost without clipping any channel (keeps the hue)
    room = np.where(d > 0, (255 - Lo[..., None]) / np.maximum(d, 1e-6), np.where(d < 0, Lo[..., None] / np.maximum(-d, 1e-6), 1e9))
    factor = np.minimum(1 + k, room.min(-1))
    factor = np.maximum(factor, 1.0)
    out = np.clip(Lo[..., None] + (out - Lo[..., None]) * factor[..., None], 0, 255)

    # 3. speck removal
    Lq = (out[..., 0] * 299 + out[..., 1] * 587 + out[..., 2] * 114) / 1000.0
    dist = max(2, int(np.floor(SPECK_INK_DISTANCE * max(w, h) / REFERENCE_SIDE + 0.5)))  # exactly 8 at 1600 px
    labels, specks = find_specks(L, GREY_LIFT_START, SPECK_MAX_AREA_FRACTION * w * h, dist)
    if specks:
        m = np.isin(labels, specks)
        # grow each speck by 1 px (8 neighbours) so its soft edge (L 218..235, not "dark") is whitened too;
        # never into pixels of kept ink (labelled, not a speck)
        p = np.pad(m, 1)
        grown = np.zeros_like(m)
        for dy in range(3):
            for dx in range(3):
                grown |= p[dy:dy + h, dx:dx + w]
        m = grown & ~((labels != 0) & ~m)
        out[m] = 255
        Lq[m] = 255

    # 4. unsharp mask on luminance, as scale factor
    blur = box_blur(Lq, SHARPEN_RADIUS)
    Ls = np.clip(Lq + SHARPEN_AMOUNT * (Lq - blur), 0, 255)
    sc = np.where(Lq > 1, Ls / np.maximum(Lq, 1), 1.0)
    out = np.where((Lq > 1)[..., None], out * sc[..., None], out)
    out = np.clip(out, 0, 255)

    # guarded (strongly coloured, non-ink) pixels keep their input value
    out = np.where(guard[..., None], src, out)
    return (out + 0.5).astype(np.uint8)


def stats(rgb, name):
    rgb = rgb[..., :3]
    L = lum_int(rgb)
    ink = L < 160
    ch = rgb.max(-1).astype(int) - rgb.min(-1).astype(int)
    non = ~ink
    ln = L[non]
    mean = rgb[ink].mean(0)
    h, w = L.shape
    _, specks = find_specks(L, 160, 0.00004 * w * h, 6)
    return dict(name=name, ink_rgb=mean, ink_chroma=ch[ink].mean(),
                p230=100 * np.mean((ln >= 230) & (ln < 252)), p252=100 * np.mean(ln >= 252),
                specks=len(specks), ink_pct=100 * ink.mean())


def print_stats(rows):
    print(f"{'image':18s} {'ink mean RGB':>16s} {'chroma':>7s} {'230-252%':>9s} {'>=252%':>7s} {'specks':>7s} {'ink%':>5s}")
    for s in rows:
        r = s['ink_rgb']
        print(f"{s['name']:18s} {r[0]:5.0f}/{r[1]:3.0f}/{r[2]:3.0f}    {s['ink_chroma']:7.1f} {s['p230']:9.1f} {s['p252']:7.1f} {s['specks']:7d} {s['ink_pct']:5.1f}")


def label_img(img, text):
    d = ImageDraw.Draw(img)
    d.rectangle([0, 0, 8 * len(text) + 12, 18], fill=(255, 255, 160))
    d.text((6, 3), text, fill=(0, 0, 0))
    return img


def main(samples):
    samples = Path(samples)
    out = samples / 'out'
    out.mkdir(exist_ok=True)
    raw = np.array(Image.open(samples / 'page2_b.png').convert('RGB'))
    t = time.time()
    m = magic(raw)
    print(f"magic runtime {time.time() - t:.2f}s for {raw.shape[1]}x{raw.shape[0]}")
    Image.fromarray(m).save(out / 'page2_magic.png')

    cur = np.array(Image.open(samples / 'page2_a.png').convert('RGB'))
    cs = np.array(Image.open(samples / 'page1_camscanner.png').convert('RGB'))
    print_stats([stats(cs, 'CamScanner'), stats(cur, 'current Enhanced'), stats(m, 'Magic')])

    # side-by-side (stacked, same text width): current Enhanced, Magic, then CamScanner of the same page as target
    cs2 = np.array(Image.open(samples / 'page2_camscanner.png').convert('RGB'))
    print_stats([stats(cs2, 'CamScanner p2')])
    tw = 1089
    ca = Image.fromarray(cur).crop((0, 15, 1108, 300)).resize((tw, int(285 * tw / 1108)))
    cm = Image.fromarray(m).crop((0, 100, 1089, 385))
    cc = Image.fromarray(cs2).crop((50, 55, 1190, 340)).resize((tw, int(285 * tw / 1140)))
    canvas = Image.new('RGB', (tw, ca.height + cm.height + cc.height + 20), (120, 120, 120))
    y = 0
    for im, name in ((ca, 'current Enhanced (page2_a)'), (cm, 'Magic'), (cc, 'target: CamScanner (same page)')):
        canvas.paste(label_img(im.copy(), name), (0, y))
        y += im.height + 10
    canvas.save(out / 'side_by_side.png')

    # highlighter + ruled-line probes (on 255 paper, and the 200-on-240 line on 240 paper)
    hl = np.full((1000, 1000, 3), 255, np.uint8); hl[500:508, 100:400] = (250, 240, 120)  # thin band, like a real highlighter line
    ph = magic(hl)
    px = (504, 250)
    print("highlighter (250,240,120) ->", tuple(ph[px]), "unchanged" if tuple(ph[px]) == (250, 240, 120) else "CHANGED")
    pg = np.full((60, 60, 3), 240, np.uint8); pg[30:32, :] = 200
    pm = magic(pg)
    print("2px line L=200 on 240 paper ->", tuple(pm[30, 30]), tuple(pm[31, 30]), "paper ->", tuple(pm[5, 5]))
    # coloured-pen halo probe: red and blue strokes with 2-px anti-aliased edges on 240 paper
    # (page-sized so ShadowRemover's cell grid does not mistake the stroke for paper; strokes are 4 px core + 2 px edges each side)
    pen = np.full((1000, 1000, 3), 240.0)
    for x0, col in ((100, (200, 30, 30)), (300, (30, 40, 200))):
        for dx, al in ((0, .25), (1, .6), (2, .85), (3, 1), (4, 1), (5, 1), (6, 1), (7, .85), (8, .6), (9, .25)):
            pen[400:500, x0 + dx] = 240 * (1 - al) + np.array(col) * al
    pen = (pen + .5).astype(np.uint8)
    pin = shadow_remove(pen)
    po = magic(pen)
    Image.fromarray(np.concatenate([pin[440:480, 90:330], po[440:480, 90:330]], 0)).resize((960, 320), Image.NEAREST).save(out / 'probe_pens.png')
    print("pen (shadow-removed -> magic) red:", [(tuple(pin[450, 100 + i].tolist()), tuple(po[450, 100 + i].tolist())) for i in range(10)])
    print("pen (shadow-removed -> magic) blue:", [(tuple(pin[450, 300 + i].tolist()), tuple(po[450, 300 + i].tolist())) for i in range(10)])
    # continuity probe: pale-orange tint (chroma 44..55), L from ~200 to ~240 across 800 columns, through ShadowRemover + Magic
    gr = np.full((1000, 1000, 3), 255.0)
    f = np.linspace(0.83, 1.0, 800)
    gr[300:700, 100:900] = f[None, :, None] * np.array([255, 240, 200.0])
    gr = (gr + .5).astype(np.uint8)
    gs, gm = shadow_remove(gr), magic(gr)
    def lc(a):
        a = a[500, 100:900].astype(float)
        return a @ [.299, .587, .114], a.max(1) - a.min(1)
    Ls, Cs = lc(gs); Lm, Cm = lc(gm)
    Image.fromarray(np.repeat(np.concatenate([gs[500:501, 100:900], gm[500:501, 100:900]], 0), 40, 0)).save(out / 'probe_gradient.png')
    print("gradient L in %.0f..%.0f -> out %.0f..%.0f; max adjacent-column jump: L %.1f (in %.1f), chroma %.1f (in %.1f)" % (
        Ls.min(), Ls.max(), Lm.min(), Lm.max(), np.abs(np.diff(Lm)).max(), np.abs(np.diff(Ls)).max(), np.abs(np.diff(Cm)).max(), np.abs(np.diff(Cs)).max()))
    dot = np.full((60, 60, 3), 255, np.uint8); dot[20:40, 10:14] = 40; dot[28:31, 17:20] = 40
    print("3x3 dot 3px from stroke survives:", magic(dot)[29, 18].tolist())


if __name__ == '__main__':
    main(sys.argv[1])
