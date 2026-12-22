import numpy as np, struct, sys, os, math
rng = np.random.default_rng(7)
W, H = 1200, 900
N = int(sys.argv[2]) if len(sys.argv) > 2 else 24
BE_SAMPLES = (sys.argv[3] if len(sys.argv) > 3 else "be") == "be"
MODE = sys.argv[4] if len(sys.argv) > 4 else "light"
outdir = sys.argv[1]; os.makedirs(outdir, exist_ok=True)
BLACK, WHITE = 64, 1023
pat = [1, 2, 0, 1]  # GBRG

nstars = 160
sx = rng.uniform(80, W - 80, nstars); sy = rng.uniform(80, H - 80, nstars)
flux = 10 ** rng.uniform(2.0, 3.3, nstars)       # DN total
col = rng.uniform(0.6, 1.4, (nstars, 3)); col /= col[:, 1:2]
hot = [(int(rng.integers(10, W - 10)), int(rng.integers(10, H - 10))) for _ in range(40)]
truth = []

def render(i):
    th = math.radians(0.04 * i)
    dx, dy = 0.9 * i + rng.normal(0, 0.15), 0.5 * i + rng.normal(0, 0.15)
    cx, cy = W / 2, H / 2
    c, s = math.cos(th), math.sin(th)
    px = c * (sx - cx) - s * (sy - cy) + cx + dx
    py = s * (sx - cx) + c * (sy - cy) + cy + dy
    truth.append((c, s, dx - (c * 0 - s * 0), dy, cx, cy))
    img = np.zeros((H, W), np.float64)
    yy, xx = np.mgrid[0:H, 0:W]
    bg = 80 + 40 * (xx / W) + 25 * (yy / H)
    img += bg if MODE == 'light' else 0
    f = flux * (0.12 if i == 7 else 1.0)
    for k in range(nstars if MODE == 'light' else 0):
        x0, y0 = px[k], py[k]
        if x0 < 6 or x0 > W - 7 or y0 < 6 or y0 > H - 7: continue
        ix, iy = int(x0), int(y0)
        ys, xs = np.mgrid[iy - 6:iy + 7, ix - 6:ix + 7]
        g = np.exp(-((xs - x0) ** 2 + (ys - y0) ** 2) / (2 * 1.5 ** 2))
        g /= g.sum()
        for j in range(4):  # colour per CFA site
            ch = pat[j]
            m = ((ys & 1) * 2 + (xs & 1)) == j
            img[iy - 6:iy + 7, ix - 6:ix + 7][m] += (f[k] * col[k][ch] * g * 1.0)[m]
    if MODE == 'flat':
        r2 = ((xx - W/2) ** 2 + (yy - H/2) ** 2) / (W/2) ** 2
        img = 500 * (1 - 0.35 * r2)
    img += rng.normal(0, 4.0, img.shape) + rng.normal(0, 1, img.shape) * np.sqrt(np.maximum(img, 0)) * 0.25
    for (hx, hy) in hot: img[hy, hx] += 400 if MODE != 'flat' else 0
    return np.clip(img + BLACK, 0, WHITE).astype(np.uint16)

def write_dng(path, raw):
    be = True
    E = ">" if be else "<"
    rps = 64
    nstrips = (H + rps - 1) // rps
    # layout: header(8) | IFD0 | thumb data | subifd | strip data
    thumb = np.zeros((12, 16, 3), np.uint8).tobytes()
    def ifd(entries, next_off=0):
        entries = sorted(entries)
        return len(entries) * 12 + 2 + 4
    # compute positions
    ifd0_entries = 8
    ifd0_off = 8
    ifd0_size = 2 + ifd0_entries * 12 + 4
    ifd0_extra = 6 + 8  # bits array (3 shorts) + padding
    thumb_off = ifd0_off + ifd0_size + ifd0_extra
    sub_off = thumb_off + len(thumb) + (len(thumb) & 1)
    sub_entries = 14
    sub_size = 2 + sub_entries * 12 + 4
    # extra arrays for SubIFD: strip offsets (nstrips*4), strip counts (nstrips*4), black(4 shorts=8), cfa pattern inline (4 bytes), dims inline
    arr_off = sub_off + sub_size
    so_off = arr_off; sc_off = so_off + nstrips * 4; bl_off = sc_off + nstrips * 4
    data_off = bl_off + 8
    data_off += data_off & 1
    offs = []; cnts = []
    pos = data_off
    for s in range(nstrips):
        rows = min(rps, H - s * rps); offs.append(pos); cnts.append(rows * W * 2); pos += rows * W * 2
    out = bytearray()
    out += b"MM" + struct.pack(">HI", 42, ifd0_off)
    def ent(tag, typ, cnt, val):
        if typ == 3 and cnt == 1: v = struct.pack(E + "HH", val, 0)
        elif typ == 3 and cnt == 2: v = struct.pack(E + "HH", *val)
        elif typ == 1 and cnt == 4: v = bytes(val)
        else: v = struct.pack(E + "I", val)
        return struct.pack(E + "HHI", tag, typ, cnt) + v
    e0 = [ent(254, 4, 1, 1), ent(256, 4, 1, 16), ent(257, 4, 1, 12), ent(258, 3, 3, ifd0_off + ifd0_size),
          ent(259, 3, 1, 1), ent(262, 3, 1, 2), ent(273, 4, 1, thumb_off), ent(330, 4, 1, sub_off)]
    out += struct.pack(E + "H", len(e0)) + b"".join(e0) + struct.pack(E + "I", 0)
    out += struct.pack(E + "HHH", 8, 8, 8) + b"\0" * 8
    assert len(out) == thumb_off, (len(out), thumb_off)
    out += thumb + (b"\0" if len(thumb) & 1 else b"")
    assert len(out) == sub_off
    e1 = [ent(254, 4, 1, 0), ent(256, 4, 1, W), ent(257, 4, 1, H), ent(258, 3, 1, 16), ent(259, 3, 1, 1), ent(262, 3, 1, 32803),
          ent(273, 4, nstrips, so_off), ent(277, 3, 1, 1), ent(278, 4, 1, rps), ent(279, 4, nstrips, sc_off),
          ent(33422, 1, 4, pat), ent(50714, 3, 4, bl_off), ent(50717, 3, 1, WHITE), ent(284, 3, 1, 1)]
    out += struct.pack(E + "H", len(e1)) + b"".join(e1) + struct.pack(E + "I", 0)
    out += struct.pack(E + "%dI" % nstrips, *offs) + struct.pack(E + "%dI" % nstrips, *cnts) + struct.pack(E + "4H", *([BLACK] * 4))
    while len(out) < data_off: out += b"\0"
    dt = ">u2" if BE_SAMPLES else "<u2"
    out += raw.astype(dt).tobytes()
    open(path, "wb").write(out)

for i in range(N):
    write_dng(os.path.join(outdir, "L_%04d.dng" % i), render(i))
np.save(os.path.join(outdir, "truth.npy"), np.array(truth))
np.save(os.path.join(outdir, "stars.npy"), np.stack([sx, sy, flux], 1))
np.save(os.path.join(outdir, "hot.npy"), np.array(hot))
print("generated", N, "frames", "samples", "BE" if BE_SAMPLES else "LE")
