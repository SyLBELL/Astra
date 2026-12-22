import math, random, statistics as st
# lux vs sun altitude (deg), log-linear interpolation
PTS = [(-18, 0.0008), (-12, 0.01), (-6, 3.4), (-3, 40), (0, 400), (5, 5000), (10, 20000), (20, 50000), (40, 100000)]
def lux(alt):
    if alt <= PTS[0][0]: return PTS[0][1]
    if alt >= PTS[-1][0]: return PTS[-1][1]
    for (a0, l0), (a1, l1) in zip(PTS, PTS[1:]):
        if a0 <= alt <= a1:
            f = (alt - a0) / (a1 - a0); return 10 ** (math.log10(l0) + f * (math.log10(l1) - math.log10(l0)))
def sun_alt(tmin):   # sunset at t=0 min, descending ~0.25 deg/min near the horizon (tropical-ish fast), -18 at ~72 min
    return -0.25 * tmin
class Ctl:
    def __init__(s, tmin_s, tmax_s, isomin, isomax, evcomp=0.0, maxstep=0.33):
        s.tmin, s.tmax, s.isomin, s.isomax, s.evc, s.maxstep = tmin_s, tmax_s, isomin, isomax, evcomp, maxstep
        s.logE = None; s.ef = 0.0
    def target(s, lx):     # desired log2 linear median luma
        a = max(min(math.log10(max(lx, 1e-6)), 1.0), -1.0)   # lux 0.1 .. 10
        return -4.5 + (a + 1) / 2 * 2.0 + s.evc
    def next(s, m_meas, clip, lux_now, lux_next):
        ff = -(math.log2(lux_next) - math.log2(lux_now))
        e = s.target(lux_next) - m_meas if m_meas is not None else 0.0
        s.ef = 0.5 * s.ef + 0.5 * e                # smoothed error
        fb = 0.0 if abs(s.ef) < 0.15 else 0.5 * s.ef
        if clip > 0.01: fb = min(fb, -0.5)
        step = max(-s.maxstep, min(s.maxstep, ff + fb))
        s.logE += step
        P = 2 ** s.logE                              # t * iso / 100 (relative units)
        t = max(s.tmin, min(s.tmax, P * 100 / s.isomin)); iso = max(s.isomin, min(s.isomax, P * 100 / t))
        s.logE = math.log2(t * iso / 100)          # state = what was actually delivered (no wind-up at the limits)
        return t, iso
def run(interval=10.0, clouds=True, seed=1, label=""):
    random.seed(seed)
    c = Ctl(1/8000, 8.0, 100, 3200)
    K = 0.18 / (100000 * (1/250) * 1.0)     # calibrate: lux 1e5 @ 1/250 s ISO100 -> 0.18 linear
    t, iso = 1/500.0, 100
    c.logE = math.log2(t * iso / 100)
    cloud = 0.0
    ms, errs, evs, clips = [], [], [], []
    n = int(150 * 60 / interval)
    prev_ev = None; maxjump = 0
    for i in range(n):
        tm = i * interval / 60.0 - 30       # start 30 min before sunset
        cloud = 0.97 * cloud + random.gauss(0, 0.06) if clouds else 0
        sc = 2 ** max(-2.0, min(0.5, cloud)) # up to -2 EV of cloud
        lx = lux(sun_alt(tm)) * sc
        lin = min(1.0, K * lx * t * iso / 100)         # measured median linear (clipped at 1)
        m = math.log2(max(lin, 1e-4))
        clip = 0.03 if lin > 0.8 else 0.0
        ev_now = math.log2(t * iso / 100)
        if prev_ev is not None: maxjump = max(maxjump, abs(ev_now - prev_ev))
        prev_ev = ev_now
        lx_now = lux(sun_alt(tm)); lx_next = lux(sun_alt(tm + interval / 60))
        t, iso = c.next(m, clip, lx_now, lx_next)
        ms.append(m); errs.append(m - c.target(lx_now)); evs.append(ev_now)
    # flicker = frame-to-frame change of the *delivered brightness* in EV
    lum = []
    for i in range(n):
        tm = i * interval / 60.0 - 30
    print(f"{label:28s} frames {n}  rms brightness error {math.sqrt(sum(e*e for e in errs)/n):.2f} EV  max |exposure step| {maxjump:.2f} EV  "
          f"min/max t {min(evs):.1f}/{max(evs):.1f} EV")
    return ms
run(10, False, label="clear sky, 10 s")
run(10, True, label="clouds, 10 s")
run(20, True, label="clouds, 20 s")
run(5, True, label="clouds, 5 s")
