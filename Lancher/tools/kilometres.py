"""Turns "highway 2, km 104" into a position.

There is no public table of Thai kilometre posts, but the Ministry of Transport's accident records
(https://datagov.mot.go.th/dataset/ - accident2019.csv to accident2026.csv) give the highway number,
the kilometre and the position of about 145,000 accidents.
"""
import csv
import glob
import math
import os
from collections import defaultdict


def load(folder):
    """{highway number: sorted [(km, lat, lon)]}"""
    posts = defaultdict(list)
    for path in glob.glob(os.path.join(folder, 'accident*.csv')):
        with open(path, encoding='utf-8-sig', errors='replace') as f:
            rows = csv.DictReader(f)
            km = next(c for c in rows.fieldnames if c in ('KM', 'ก.ม.'))
            if 'รหัสสายทาง' not in rows.fieldnames:
                continue  # 2019 has no highway number
            for r in rows:
                if r['หน่วยงาน'] != 'กรมทางหลวง':
                    continue
                try:
                    p = float(r[km]), float(r['LATITUDE']), float(r['LONGITUDE'])
                except ValueError:
                    continue
                if 5 < p[1] < 21 and 97 < p[2] < 106:
                    posts[r['รหัสสายทาง'].strip()].append(p)
    return {k: sorted(v) for k, v in posts.items()}


def metres(a, b):
    return math.hypot((b[1] - a[1]) * math.cos(math.radians(a[0])), b[0] - a[0]) * 111195


def _line(points, km):
    """Least squares of position against km, evaluated at km."""
    n = len(points)
    mk = sum(p[0] for p in points) / n
    spread = sum((p[0] - mk) ** 2 for p in points)
    out = []
    for i in (1, 2):
        m = sum(p[i] for p in points) / n
        slope = sum((p[0] - mk) * (p[i] - m) for p in points) / spread if spread > 1e-6 else 0
        out.append((m + slope * (km - mk), slope))
    return (out[0][0], out[1][0]), (out[0][1], out[1][1])


def locate(posts, km):
    """(lat, lon), heading of increasing km, number of records used; None without enough records."""
    for reach in (0.6, 1.2, 2.5):
        near = [p for p in posts if abs(p[0] - km) <= reach]
        # Drop records whose position does not belong to their kilometre
        for _ in range(4):
            if len(near) < 5:
                break
            spot, _slope = _line(near, km)
            kept = [p for p in near if metres(spot, p[1:]) < abs(p[0] - km) * 1000 + 400]
            if len(kept) == len(near):
                break
            near = kept
        if len(near) >= 5 and min(p[0] for p in near) <= km <= max(p[0] for p in near):
            spot, (dlat, dlon) = _line(near, km)
            heading = math.degrees(math.atan2(dlon * math.cos(math.radians(spot[0])), dlat)) % 360
            return spot, heading, len(near)
    return None
