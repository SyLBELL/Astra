import ephem, subprocess, math, sys
from datetime import datetime, timezone
def jd_to_dt(jd): return ephem.Date(jd - 2415020.0 + 0.5 - 0.5)  # ephem date = JD - 2415020
cases = [(2461388.5, -7.80, 110.37, "Yogyakarta 2026-12-13 (UTC midnight)"), (2460388.5, 51.5, -0.1, "London 2024-03-20"), (2460388.5, -33.9, 151.2, "Sydney 2024-03-20")]
for jd0, lat, lon, name in cases:
    out = subprocess.check_output([__import__("os").environ.get("TEST_ASTRO","./test_astro"), str(jd0), str(lat), str(lon)]).decode().split("\n")
    obs = ephem.Observer(); obs.lat = str(lat); obs.lon = str(lon); obs.pressure = 0; obs.elevation = 0
    print("==", name)
    maxsun = 0; 
    for line in out:
        p = line.split()
        if not p: continue
        if p[0] == "SUN":
            h = float(p[1]); jd = float(p[2])
            obs.horizon = str(h) if h != -0.833 else "-0.833"
            obs.date = ephem.Date(jd0 - 2415020.0 - 0.01)
            sun = ephem.Sun()
            try:
                ref = obs.next_setting(sun, use_center=True) if p[3] == "-1" else obs.next_rising(sun, use_center=True)
                d = (jd - 2415020.0 - ref) * 1440
                print(f"  sun h={h:6.1f} dir={p[3]:>2} mine-ephem = {d:6.2f} min")
                maxsun = max(maxsun, abs(d))
            except Exception as e: print("  ephem fail", e)
        if p[0] == "SUNPOS":
            jd = float(p[1]); obs.horizon = "0"; obs.date = jd - 2415020.0; s = ephem.Sun(obs)
            print(f"  sunpos alt diff {float(p[2]) - math.degrees(s.alt):+.3f} az diff {((float(p[3]) - math.degrees(s.az)+180)%360)-180:+.3f}")
        if p[0] == "MOONPOS":
            jd = float(p[1]); obs.date = jd - 2415020.0; m = ephem.Moon(obs)
            print(f"  moonpos alt diff {float(p[2]) - math.degrees(m.alt):+.3f} az diff {((float(p[3]) - math.degrees(m.az)+180)%360)-180:+.3f}")
        if p[0] == "MOONINFO":
            jd = float(p[1]); obs.date = jd - 2415020.0; m = ephem.Moon(obs)
            print(f"  moon illum mine {float(p[2]):.4f} ephem {m.phase/100:.4f}")
        if p[0] == "GC":
            jd = float(p[1]); obs.date = jd - 2415020.0; g = ephem.FixedBody(); g._ra = ephem.hours(str(266.405/15)); g._dec = ephem.degrees(str(-28.936)); g._epoch = ephem.J2000; g.compute(obs)
            print(f"  GC alt diff {float(p[2]) - math.degrees(g.alt):+.3f}")
