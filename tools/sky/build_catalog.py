"""Build the compact plate-solving index from HYG v4.1 (CC BY-SA 4.0).

Usage: python build_catalog.py hygdata_v41.csv app/src/main/assets/sky
Requires numpy. Source and attribution are in the output directory's NOTICE.md.
"""
import csv
import itertools
import math
import struct
import sys
from pathlib import Path

import numpy as np

source, output = Path(sys.argv[1]), Path(sys.argv[2])
output.mkdir(parents=True, exist_ok=True)
with source.open(encoding="utf-8", newline="") as f:
    rows = [r for r in csv.DictReader(f) if r['id'] != '0' and r['mag'] and float(r['mag']) <= 5.8]
rows.sort(key=lambda r: (float(r['mag']), int(r['id'])))
with (output / 'stars.tsv').open('w', encoding='utf-8', newline='\n') as f:
    for r in rows:
        name = r['proper'] or ('HIP ' + r['hip'] if r['hip'] else 'HYG ' + r['id'])
        f.write(f"{name}\t{float(r['ra']) * 15:.7f}\t{float(r['dec']):.7f}\t{float(r['mag']):.2f}\n")
ra = np.radians([float(r['ra']) * 15 for r in rows])
dec = np.radians([float(r['dec']) for r in rows])
xyz = np.stack((np.cos(dec)*np.cos(ra), np.cos(dec)*np.sin(ra), np.sin(dec)), axis=1)
triangles = set()
for i in range(len(rows)):
    dots = xyz @ xyz[i]
    nearest = np.argsort(-dots)[1:8]
    for j, k in itertools.combinations(nearest, 2):
        ids = (i, int(j), int(k))
        # Order vertices by the length of the opposite side, longest first.
        sides = [float(np.linalg.norm(xyz[ids[(n+1)%3]] - xyz[ids[(n+2)%3]])) for n in range(3)]
        order = sorted(range(3), key=lambda n: -sides[n])
        longest, middle, shortest = (sides[n] for n in order)
        if longest > 0.26 or shortest < 0.003 or shortest / longest < 0.12:
            continue
        if min(longest-middle, middle-shortest) / longest < 0.015:
            continue
        a, b, c = (ids[n] for n in order)
        triangles.add((a, b, c, round(middle / longest * 1000), round(shortest / longest * 1000)))
with (output / 'triangles.bin').open('wb') as f:
    for t in sorted(triangles):
        f.write(struct.pack('<5H', *t))
print(f'{len(rows)} stars, {len(triangles)} triangles')
