import json, numpy as np, tifffile, math
tr = np.load('/tmp/astra-tests/dng_be/truth.npy'); stars = np.load('/tmp/astra-tests/dng_be/stars.npy'); hot = np.load('/tmp/astra-tests/dng_be/hot.npy')
W, H = 1200, 900; sw, sh = 600, 450
js = json.load(open('/tmp/astra-tests/out_m0.json')); ref = js['ref']
# truth mapping raw: p_i = R(th_i)(s - c) + c + t_i  -> cur->ref in superpixel coords
def raw_map(i):
    c, s, dx, dy, cx, cy = tr[i]
    return lambda p: np.array([c*(p[0]-cx) - s*(p[1]-cy) + cx + dx, s*(p[0]-cx) + c*(p[1]-cy) + cy + dy])
errs = []
for r in js['perFrame']:
    i = r['i']
    if not r['reg']: continue
    # estimated transform parameters need a,b: recompute from dx,dy only for the translation part
    pass
# compare image-level: star centroid positions in stacked vs ref position
def load(p): return tifffile.imread(p).astype(np.float64) / 65535.0
def centroid(img, x, y, r=4):
    x0, y0 = int(round(x)), int(round(y))
    sub = img[y0-r:y0+r+1, x0-r:x0+r+1]; sub = sub - np.median(img[max(0,y0-12):y0+13, max(0,x0-12):x0+13])
    sub = np.clip(sub, 0, None); yy, xx = np.mgrid[-r:r+1, -r:r+1]
    s = sub.sum(); return (x0 + (sub*xx).sum()/s, y0 + (sub*yy).sum()/s) if s > 0 else (x, y)
fx = raw_map(ref)
# expected star position in the reference frame, superpixel coords (raw/2 - 0.5 offset: superpixel centre = raw coord 2sx+0.5 -> sx = (raw-0.5)/2)
def sp(p): return ((p[0]-0.5)/2.0, (p[1]-0.5)/2.0)
for m, name in enumerate(["average", "median", "sigma", "weighted", "max"]):
    img = load(f'/tmp/astra-tests/out_m{m}.tif'); g = img[:, :, 1]
    dev = []
    sel = np.argsort(-stars[:, 2])[:40]
    for k in sel:
        e = fx(stars[k, :2]); ex, ey = sp(e)
        if 12 < ex < sw-12 and 12 < ey < sh-12:
            cxy = centroid(g, ex, ey); dev.append(math.hypot(cxy[0]-ex, cxy[1]-ey))
    bgreg = g[20:120, 20:120]
    hotvals = []
    for (hx, hy) in hot:
        sx_, sy_ = int(hx//2), int(hy//2)
        if 3 < sx_ < sw-3 and 3 < sy_ < sh-3: hotvals.append(g[sy_, sx_] - np.median(g[sy_-3:sy_+4, sx_-3:sx_+4]))
    if not dev or not hotvals or not np.isfinite(dev).all() or not np.isfinite(hotvals).all() or not np.isfinite(g).all():
        raise ValueError(f"Invalid stacking output for {name}")
    print(f"{name:9s} star position error (median) {np.median(dev):.2f} px, n={len(dev)}; bg noise std {bgreg.std():.5f}; hot-pixel excess mean {np.mean(hotvals):+.5f} max {np.max(hotvals):+.5f}")
# single-frame reference noise for comparison
import subprocess
