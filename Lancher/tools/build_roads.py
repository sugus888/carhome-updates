"""Builds the offline road and camera files that ship with the app.

    pip install osmium
    python build_roads.py thailand-latest.osm.pbf bangkok.json accidents ../app/src/main/assets

thailand-latest.osm.pbf  https://download.geofabrik.de/asia/thailand.html
bangkok.json             Overpass: [out:json];rel["ISO3166-2"="TH-10"];out geom;
accidents                folder with the files named in kilometres.py
spots.csv                cameras and usual checkpoints from the news and forums, with their sources
Data (c) OpenStreetMap contributors, ODbL.

roads.bin, little endian: int cellCount, then per cell int key and int firstSegment, then an int with
the segment count, then 10-byte segments sorted by cell: 4 shorts x1 y1 x2 y2 in 1e-5 degrees from the
cell centre, a byte with the limit in km/h (0 unknown) and a flag byte (1 one-way, 2 estimated, 4 cameras along the whole road;
the lanes in one direction times 8, 0 unknown).
"""
import collections, csv, json, math, os, re, struct, sys
import osmium
import kilometres

MAIN = {'motorway', 'trunk', 'primary', 'secondary', 'tertiary'}
KINDS = MAIN | {k + '_link' for k in MAIN} | {'unclassified', 'residential', 'living_street', 'service'}
# Most common tagged limit per road class (by length): (outside Bangkok, inside Bangkok)
TYPICAL = {'motorway': (120, 100), 'trunk': (90, 80), 'primary': (80, 60), 'secondary': (80, 60)}
# The M6 is on a free trial with an 80 km/h limit, enforced by cameras; the map has no signs for it.
# https://bangkokmotorhaus.com/news/tax-license/motorway-m6-korat-196km-free-24h-m9-link-2569/ (25 Dec 2026)
TRIAL = {'6': 80}
WATCHED = {'6', '81'}  # toll motorways with cameras; their spots are only for cars on them, not for the highway beside
CELL, LON0, LAT0 = 2000, 9700000, 500000  # 0.02 degrees, in units of 1e-5

# Highway police camera spots shared on Thai forums years ago; may have moved, so marked unconfirmed
FORUM = """N8.95962 E99.89500|N9.05416 E99.83947|N9.15042 E99.61305|N14.09377 E99.72153|N16.27383 E99.68297
N15.31261 E100.18383|N12.86280 E101.08066|N11 50.798 E99 46.921|N13 54.158 E101 37.005|N13 21.176 E99 54.814
N12.90837 E101.02976|N14.86422 E101.70474|N14.86119 E101.69302|N13.65548 E100.75536|N13.68153 E100.76222
N13 39.551 E101 04.057|N10 20.912 E99 06.732|N13 46.256 E102 03.633|N13 19.443 E101 00.865|N16 29.045 E102 34.104
N14 40.428 E101 27.332|N11 43.555 E99 43.670|N17.21228 E102.92117|N17.31812 E102.84720|N12.71886 E101.22478
N13.12059 E99.89596|N7.18478 E100.23542|N12.66442 E102.11223|N13.39939 E100.00716"""


def bangkok(path):
    rel = next(e for e in json.load(open(path, encoding='utf-8'))['elements'] if e['type'] == 'relation')
    edges = [(p['lon'], p['lat'], q['lon'], q['lat'])
             for m in rel['members'] if m['type'] == 'way' and m['role'] in ('outer', '')
             for p, q in zip(m['geometry'], m['geometry'][1:])]

    def inside(x, y):
        if not (100.3 < x < 100.95 and 13.45 < y < 13.96):
            return False
        odd = False
        for a, b, c, d in edges:
            if (b > y) != (d > y) and x < (c - a) * (y - b) / (d - b) + a:
                odd = not odd
        return odd
    return inside


class Neighbours:
    """Signs further along the same road. Checked against known signs, one within 8 km on the same class of road is
    right 7 to 9 times in 10; the usual limit of the class only 5 times in 10."""
    REACH_KM = 8

    def __init__(self, pbf):
        self.signs = collections.defaultdict(list)
        for o in osmium.FileProcessor(pbf).with_locations():
            limit = limit_of(o.tags.get('maxspeed')) if o.is_way() and o.tags.get('highway') in MAIN else 0
            pts = [n.location for n in o.nodes if n.location.valid()] if limit else []
            if pts:
                m = pts[len(pts) // 2]
                for name in self.names(o.tags):
                    self.signs[o.tags['highway'], name].append((m.lat, m.lon, limit))

    @staticmethod
    def names(tags):
        return {t for t in (*(tags.get('ref') or '').split(';'), tags.get('name')) if t}

    def limit(self, kind, tags, lat, lon):
        near = [(kilometres.metres((lat, lon), s), s[2]) for n in self.names(tags) for s in self.signs.get((kind, n), ()) if abs(s[0] - lat) < 0.1]
        d, limit = min(near, default=(1e9, 0))
        return limit if d < self.REACH_KM * 1000 else 0


def limit_of(text):
    m = re.match(r'\d+', text or '')
    v = int(m[0]) if m else 0
    return v if v % 5 == 0 and 20 <= v <= 120 and 'mph' not in text else 0


def lanes_of(tags, one_way):
    """Lanes for one direction, 1 to 7; 0 when the map does not say."""
    both = '' if one_way else tags.get('lanes:forward') or tags.get('lanes:backward') or ''
    m = re.fullmatch(r'\d+', both or tags.get('lanes') or '')
    n = int(m[0]) if m else 0
    # An odd lane in the middle is taken to be for this side
    return min(7, n if one_way or both else (n + 1) // 2)


def simplify(p, tol=4):
    """Douglas-Peucker; points and tolerance in 1e-5 degrees (about a metre)."""
    keep, stack = {0, len(p) - 1}, [(0, len(p) - 1)]
    while stack:
        a, b = stack.pop()
        (x1, y1), (x2, y2) = p[a], p[b]
        n = math.hypot(x2 - x1, y2 - y1)
        far, at = tol, -1
        for i in range(a + 1, b):
            x, y = p[i]
            d = abs((x2 - x1) * (y1 - y) - (x1 - x) * (y2 - y1)) / n if n else math.hypot(x - x1, y - y1)
            if d > far:
                far, at = d, i
        if at > 0:
            keep.add(at)
            stack += [(a, at), (at, b)]
    return [p[i] for i in sorted(keep)]


def bearing(a, b):
    return math.degrees(math.atan2((b[1] - a[1]) * math.cos(math.radians(a[0])), b[0] - a[0])) % 360


def spots(folder, lines):
    """Rows for spots.csv, moved onto their highway. "toward" is up or down the kilometres, blank for both; without a kilometre it is the direction in degrees."""
    posts, rows = kilometres.load(folder), []
    with open(os.path.join(os.path.dirname(os.path.abspath(__file__)), 'spots.csv'), encoding='utf-8') as f:
        for s in csv.DictReader(f):
            near = tuple(map(float, s['near'].split())) if s['near'] else None
            at, heading = near, float(s['toward']) if s['toward'].isdigit() else None
            if s['km']:
                known = [p for p in posts[s['route']] if not near or kilometres.metres(near, p[1:]) < 30000]
                found = kilometres.locate(known, float(s['km']))
                if not found:
                    print('not placed:', s['place'], s['route'], s['km'])
                    continue
                at, up, _ = found
                heading = {'up': up, 'down': (up + 180) % 360}.get(s['toward'])
            best = None
            for a, b in lines[s['route']]:
                if abs(a[1] - at[0] * 1e5) > 3000 or abs(a[0] - at[1] * 1e5) > 3000:
                    continue
                q = bearing((a[1] / 1e5, a[0] / 1e5), (b[1] / 1e5, b[0] / 1e5))
                if heading is not None and abs((q - heading + 540) % 360 - 180) > 60:
                    continue
                x, y, k = at[1] * 1e5, at[0] * 1e5, math.cos(math.radians(at[0]))
                dx, dy = (b[0] - a[0]) * k, b[1] - a[1]
                t = max(0, min(1, ((x - a[0]) * k * dx + (y - a[1]) * dy) / (dx * dx + dy * dy or 1)))
                spot = (a[1] + t * (b[1] - a[1])) / 1e5, (a[0] + t * (b[0] - a[0])) / 1e5
                d = kilometres.metres(at, spot)
                if best is None or d < best[0]:
                    best = d, spot, q
            if not best or best[0] > (1800 if near else 400):
                print('not on its road:', s['place'], s['route'], s['km'], best and round(best[0]))
                continue
            print(f"{s['kind']:6} {s['route']:>3} {s['km']:>7} moved {best[0]:4.0f} m  {best[1][0]:.5f},{best[1][1]:.5f} {s['place']}")
            rows.append([*best[1], None if heading is None else round(best[2]), int(s['limit'] or 0), int(s['confirmed']), s['kind'], int(s['route'] in WATCHED)])
    return rows


def main(pbf, bkk, accidents, out):
    inside = bangkok(bkk)
    neighbours = Neighbours(pbf)
    cells, stats = collections.defaultdict(bytearray), collections.Counter()
    cams, relations, lines = {}, [], collections.defaultdict(list)
    with open(os.path.join(os.path.dirname(os.path.abspath(__file__)), 'spots.csv'), encoding='utf-8') as f:
        routes = {s['route'] for s in csv.DictReader(f)}
    for o in osmium.FileProcessor(pbf).with_filter(osmium.filter.KeyFilter('enforcement')):
        if o.is_relation() and o.tags.get('enforcement') == 'maxspeed':
            relations.append(([(m.role, m.ref) for m in o.members if m.type == 'n'], limit_of(o.tags.get('maxspeed'))))
    wanted, where = {r for m, _ in relations for _, r in m}, {}

    for o in osmium.FileProcessor(pbf).with_locations():
        if o.is_node():
            if o.id in wanted:
                where[o.id] = (o.location.lat, o.location.lon)
            if o.tags.get('highway') == 'speed_camera':
                cams[o.id] = [o.location.lat, o.location.lon, None, limit_of(o.tags.get('maxspeed')), 1, 'fixed']
            continue
        if not o.is_way():
            continue
        kind = o.tags.get('highway')
        if kind not in KINDS:
            continue
        refs = (o.tags.get('ref') or '').split(';')
        limit = limit_of(o.tags.get('maxspeed'))
        if kind == 'motorway' and refs[0] in TRIAL:
            limit = TRIAL[refs[0]]
        if not limit and kind.removesuffix('_link') not in MAIN:
            continue
        pts = [(round(n.location.lon * 1e5), round(n.location.lat * 1e5)) for n in o.nodes if n.location.valid()]
        if len(pts) < 2:
            continue
        flags = 4 if kind == 'motorway' and refs[0] in WATCHED else 0
        if not limit and kind in TYPICAL:
            x, y = pts[len(pts) // 2]
            limit, flags = 80 if refs[0] == '82' else TYPICAL[kind][inside(x / 1e5, y / 1e5)], flags | 2  # the M82 is on trial too
        if not limit or flags & 2:
            x, y = pts[len(pts) // 2]
            near = neighbours.limit(kind, o.tags, y / 1e5, x / 1e5)
            if near:
                limit, flags = near, flags | 2
                stats['from a neighbour'] += 1
        stats['unknown' if not limit else 'estimated' if flags & 2 else 'signed'] += 1
        way = o.tags.get('oneway')
        if way == '-1':
            pts.reverse()
        if way in ('yes', '1', '-1', 'true') or kind == 'motorway' or o.tags.get('junction') == 'roundabout':
            flags |= 1
        flags |= lanes_of(o.tags, flags & 1) << 3
        pts = simplify(pts)
        for ref in refs:
            if ref in routes:
                lines[ref] += zip(pts, pts[1:])
                if not flags & 1:
                    lines[ref] += zip(pts[::-1], pts[-2::-1])
        for (x1, y1), (x2, y2) in zip(pts, pts[1:]):
            n = max(1, math.ceil(max(abs(x2 - x1), abs(y2 - y1)) / 1000))
            line = [(round(x1 + (x2 - x1) * i / n), round(y1 + (y2 - y1) * i / n)) for i in range(n + 1)]
            for (ax, ay), (bx, by) in zip(line, line[1:]):
                cx, cy = ((ax + bx) // 2 - LON0) // CELL, ((ay + by) // 2 - LAT0) // CELL
                ox, oy = LON0 + cx * CELL + CELL // 2, LAT0 + cy * CELL + CELL // 2
                cells[cy * 4096 + cx] += struct.pack('<4hBB', ax - ox, ay - oy, bx - ox, by - oy, limit, flags)

    for members, limit in relations:
        nodes = {role: ref for role, ref in reversed(members)}
        device = nodes.get('device') or next((r for _, r in members if r in cams), None)
        if device not in where:
            continue
        cam = cams.setdefault(device, [*where[device], None, 0, 1, 'fixed'])
        cam[3] = limit or cam[3]
        if nodes.get('from') in where:
            cam[2] = round(bearing(where[nodes['from']], where[device]))
    rows = list(cams.values())
    for spot in re.split(r'[|\n]', FORUM):
        lat, lon = (float(d) + float(m or 0) / 60 for d, m in re.findall(r'[NE](\d+(?:\.\d+)?)(?: (\d+\.\d+))?', spot))
        if all(math.hypot(lat - r[0], lon - r[1]) > 0.002 for r in rows):
            rows.append([lat, lon, None, 0, 0, 'fixed'])
    for s in spots(accidents, lines):
        # Two kinds can share a spot, and so can opposite directions
        if all(r[5] != s[5] or r[2] != s[2] and None not in (r[2], s[2]) or kilometres.metres(r, s) > 200 for r in rows):
            rows.append(s)

    keys, start = sorted(cells), 0
    with open(os.path.join(out, 'roads.bin'), 'wb') as f:
        f.write(struct.pack('<i', len(keys)))
        for k in keys:
            f.write(struct.pack('<2i', k, start))
            start += len(cells[k]) // 10
        f.write(struct.pack('<i', start))
        for k in keys:
            f.write(cells[k])
    with open(os.path.join(out, 'cameras.csv'), 'w', newline='\n') as f:
        f.write('lat,lon,heading,limit,confirmed,kind,motorway\n')
        for r in rows:
            f.write(f"{r[0]:.6f},{r[1]:.6f},{'' if r[2] is None else r[2]},{r[3] or ''},{r[4]},{r[5]},{r[6] if len(r) > 6 else 0}\n")
    print(dict(stats), 'cells', len(keys), 'segments', start, 'cameras', len(rows))


if __name__ == '__main__':
    main(*sys.argv[1:5])
