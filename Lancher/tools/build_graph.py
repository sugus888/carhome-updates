"""Builds graph.bin, the road network that the app finds its way in without internet.

    pip install osmium
    python build_graph.py thailand-latest.osm.pbf ../app/src/main/assets

graph.bin, little endian: int cellCount, then per cell int key and int firstByte, then an int with the end. Cells are the
same as in roads.bin. Each holds a zlib stream of varints ("v"; "z" is zigzag for signed ones), all places in 1e-5 degrees:
  v nodes, then per node z x and z y: from the middle of the cell for the first, from the node before for the others
  v names, then per name v bytes and the name in UTF-8
  v edges, then per edge
    v first node, counted from that of the edge before
    v 2 * other node, or 2 * other node + 1 followed by z and z: cells up and to the right, and v: the same edge over there
    byte kind (see KINDS) + 16 * way (0 both, 1 only from first to other, 2 only back) + 64 if in a roundabout + 128 if toll
    byte speed / 5 + 32 * traffic lights (up to 3) + 128 if private
    v name, 0 for none
    v points between, then z x and z y each, from the point before; an edge to another cell has the other node as last point
  v forbidden turns, then per turn v edge and v edge after it
An edge between two cells is in both, seen from either side. Data (c) OpenStreetMap contributors, ODbL.
"""
import array, collections, math, os, re, struct, sys, time, zlib
import osmium
from build_roads import CELL, LAT0, LON0, limit_of, simplify

KINDS = {'motorway': 0, 'trunk': 1, 'primary': 2, 'secondary': 3, 'tertiary': 4, 'unclassified': 5, 'road': 5, 'residential': 6,
         'living_street': 6, 'service': 7, 'motorway_link': 8, 'trunk_link': 9, 'primary_link': 10, 'secondary_link': 11, 'tertiary_link': 12}
# What one really gets to drive, in km/h, traffic lights aside
SPEED = [95, 75, 60, 55, 45, 35, 20, 15, 50, 40, 35, 30, 30]
NOT_THROUGH = {'driveway', 'parking_aisle', 'drive-through', 'driving_learning', 'parking', 'emergency_access'}
CLOSED = {'no', 'agricultural', 'forestry', 'emergency', 'military'}
PRIVATE = {'private', 'customers', 'delivery', 'permit', 'residents', 'destination'}
BLOCKS = {'bollard', 'block', 'jersey_barrier', 'debris', 'log', 'chain'}
ONE, ROUND, TOLL, LOCKED = 1, 2, 4, 8
SMALLEST = 60  # a network with fewer crossings than this is taken for a mapping gap, and nobody is led into it


def access(tags):
    for key in ('motorcar', 'motor_vehicle', 'vehicle', 'access'):
        if key in tags:
            return tags[key]
    return ''


def name_of(tags, kind):
    if kind >= 8:
        to = tags.get('destination:th') or tags.get('destination')
        if to:
            return 'ไป ' + ', '.join(t.strip() for t in to.split(';')[:2])
    name = tags.get('name:th') or tags.get('name')
    ref = (tags.get('ref') or '').split(';')[0].strip()
    return name or ('ทางหลวง ' + ref if re.fullmatch(r'\d+', ref) else '')


def varint(out, v):
    while v > 127:
        out.append(v & 127 | 128)
        v >>= 7
    out.append(v)


def zigzag(out, v):
    varint(out, v * 2 if v >= 0 else -v * 2 - 1)


def read(pbf):
    """The ways a car may use, the nodes with lights and with posts in the way, and the signs that forbid a turn."""
    lights, posts, signs = set(), set(), []
    for o in osmium.FileProcessor(pbf).with_filter(osmium.filter.KeyFilter('highway', 'barrier', 'restriction')):
        if o.is_node():
            if o.tags.get('highway') == 'traffic_signals':
                lights.add(o.id)
            elif o.tags.get('barrier') in BLOCKS:
                posts.add(o.id)
        elif o.is_relation() and o.tags.get('type') == 'restriction' and 'motorcar' not in (o.tags.get('except') or ''):
            part = collections.defaultdict(list)
            for m in o.members:
                part[m.role, m.type].append(m.ref)
            if len(part['via', 'n']) == 1 and part['from', 'w'] and part['to', 'w']:
                signs.append((part['via', 'n'][0], part['from', 'w'], part['to', 'w'], o.tags['restriction'].startswith('only')))
    names, ways, at = {'': 0}, [], {}
    for w in osmium.FileProcessor(pbf).with_locations().with_filter(osmium.filter.KeyFilter('highway')):
        if not w.is_way():
            continue
        t = dict(w.tags)
        kind = KINDS.get(t['highway'])
        may = access(t)
        if kind is None or may in CLOSED or t.get('service') in NOT_THROUGH or t.get('area') == 'yes':
            continue
        refs = array.array('q')
        for n in w.nodes:
            if n.location.valid() and (not refs or refs[-1] != n.ref):
                refs.append(n.ref)
                at[n.ref] = (round(n.location.lon * 1e5), round(n.location.lat * 1e5))
        if len(refs) < 2:
            continue
        one, round_ = t.get('oneway'), t.get('junction') in ('roundabout', 'circular')
        if one == '-1':
            refs.reverse()
        flags = ONE * (one in ('yes', '1', 'true', '-1') or one != 'no' and (round_ or kind == 0)) | ROUND * round_ | TOLL * (t.get('toll') == 'yes') | LOCKED * (may in PRIVATE)
        limit = limit_of(t.get('maxspeed'))
        speed = min(SPEED[kind], limit * 0.9) if limit else SPEED[kind]
        ways.append((w.id, refs, kind, max(1, min(31, round(speed / 5))), flags, names.setdefault(name_of(t, kind), len(names))))
    return lights, posts, signs, list(names), ways, at


def edges_of(ways, lights, posts):
    """Cuts the ways at their crossings, and joins what is only cut on the map: (nodes, look, lights, way at the start, way at the end)."""
    used = collections.Counter()
    for _, refs, *_ in ways:
        used.update(refs)
        used[refs[0]] += 1
        used[refs[-1]] += 1
    edges = []
    for id, refs, *look in ways:
        look, start = tuple(look), 0
        for i in range(1, len(refs)):
            if used[refs[i]] > 1 or refs[i] in posts:
                part = refs[start:i + 1]
                if not posts.intersection(part) and not (len(part) == 2 and part[0] == part[1]):
                    edges.append([part, look, id, id])
                start = i
    del used
    ends = collections.defaultdict(list)
    for n, e in enumerate(edges):
        ends[e[0][0]].append(n)
        ends[e[0][-1]].append(n)
    for node, two in ends.items():
        if len(two) != 2 or two[0] == two[1]:
            continue
        a, b = two
        x, y = edges[a], edges[b]
        if x[1] != y[1] or x[0][0] == x[0][-1] or y[0][0] == y[0][-1]:
            continue
        one = x[1][2] & ONE
        if x[0][-1] != node:
            if y[0][-1] == node:
                a, b, x, y = b, a, y, x
            elif one:
                continue  # both lead away
            else:
                x[0].reverse()
                x[2], x[3] = x[3], x[2]
        if y[0][0] != node:
            if one:
                continue
            y[0].reverse()
            y[2], y[3] = y[3], y[2]
        if x[0][0] == y[0][-1]:
            continue  # would become a ring without a crossing
        x[0].extend(y[0][1:])
        x[3] = y[3]
        far = ends[x[0][-1]]
        far[far.index(b)] = a
        edges[b] = None
    edges = [e for e in edges if e]
    # Only what hangs together
    up = {}

    def top(n):
        while up.setdefault(n, n) != n:
            up[n] = n = up[up[n]]
        return n
    for e in edges:
        up[top(e[0][0])] = top(e[0][-1])
    size = collections.Counter(top(n) for n in list(up))
    kept = [e for e in edges if size[top(e[0][0])] >= SMALLEST]
    print(len(edges), 'edges,', len(edges) - len(kept), 'in small networks left out; the largest have', [n for _, n in size.most_common(5)], 'crossings')
    return [(e[0], e[1], min(3, sum(n in lights for n in e[0][1:])), e[2], e[3]) for e in kept]


def main(pbf, out):
    began = time.time()
    lights, posts, signs, names, ways, at = read(pbf)
    print(len(ways), 'ways', len(signs), 'signs', round(time.time() - began), 's')
    edges = edges_of(ways, lights, posts)
    del ways
    print(len(edges), 'edges', round(time.time() - began), 's')

    def cell_of(n):
        x, y = at[n]
        return (y - LAT0) // CELL, (x - LON0) // CELL
    nodes = collections.defaultdict(set)
    for refs, *_ in edges:
        for n in (refs[0], refs[-1]):
            nodes[cell_of(n)].add(n)
    place = {}
    for cell, inside in nodes.items():
        nodes[cell] = sorted(inside, key=lambda n: (at[n][1] // 200, at[n][0]))  # neighbours close together
        for i, n in enumerate(nodes[cell]):
            place[n] = cell, i
    # Every edge as seen from its cell: (first node, edge, turned round)
    seen = collections.defaultdict(list)
    for k, (refs, *_) in enumerate(edges):
        (ca, a), (cb, b) = place[refs[0]], place[refs[-1]]
        seen[ca].append((a, k, 0))
        if ca != cb:
            seen[cb].append((b, k, 1))
    for cell in seen:
        seen[cell].sort()
    where = {(cell, k): i for cell, list_ in seen.items() for i, (_, k, _) in enumerate(list_)}
    # Signs: the edges that meet at the spot and belong to the ways named
    touching = collections.defaultdict(list)
    wanted = {s[0] for s in signs}
    for k, (refs, _, _, first, last) in enumerate(edges):
        if refs[0] in wanted:
            touching[refs[0]].append((k, first))
        if refs[-1] in wanted:
            touching[refs[-1]].append((k, last))
    banned = collections.defaultdict(set)
    for via, from_, to, only in signs:
        here = touching.get(via, ())
        if via not in place or only and not any(w in to for _, w in here):
            continue
        cell = place[via][0]
        for k, w in here:
            if w in from_:
                for m, v in here:
                    if m != k and (v in to) != only:
                        banned[cell].add((where[cell, k], where[cell, m]))
    print(sum(map(len, banned.values())), 'forbidden turns', round(time.time() - began), 's')

    packed = {}
    for cell, list_ in seen.items():
        cy, cx = cell
        if not (0 <= cx < 4096 and cy >= 0):
            continue
        raw = bytearray()
        x, y = LON0 + cx * CELL + CELL // 2, LAT0 + cy * CELL + CELL // 2
        varint(raw, len(nodes[cell]))
        for n in nodes[cell]:
            zigzag(raw, at[n][0] - x)
            zigzag(raw, at[n][1] - y)
            x, y = at[n]
        local = {}
        for _, k, _ in list_:
            if edges[k][1][3]:
                local.setdefault(edges[k][1][3], len(local) + 1)
        varint(raw, len(local))
        for n in local:
            text = names[n].encode()
            varint(raw, len(text))
            raw += text
        varint(raw, len(list_))
        before = 0
        for a, k, back in list_:
            refs, (kind, speed, flags, name), red, _, _ = edges[k]
            varint(raw, a - before)
            before = a
            line = simplify([at[n] for n in refs], 4 if kind < 5 else 6)
            (oc, b) = place[refs[0] if back else refs[-1]]
            if back:
                line.reverse()
            if oc == cell:
                varint(raw, 2 * b)
                line = line[:-1]
            else:
                varint(raw, 2 * b + 1)
                zigzag(raw, oc[0] - cy)
                zigzag(raw, oc[1] - cx)
                varint(raw, where[oc, k])
            raw.append(kind + 16 * ((1 + back) if flags & ONE else 0) + 64 * bool(flags & ROUND) + 128 * bool(flags & TOLL))
            raw.append(speed + 32 * red + 128 * bool(flags & LOCKED))
            varint(raw, local.get(name, 0))
            varint(raw, len(line) - 1)
            for p, q in zip(line, line[1:]):
                zigzag(raw, q[0] - p[0])
                zigzag(raw, q[1] - p[1])
        varint(raw, len(banned[cell]))
        for f, t in sorted(banned[cell]):
            varint(raw, f)
            varint(raw, t)
        packed[cy * 4096 + cx] = zlib.compress(bytes(raw), 9)
    first = 4 + len(packed) * 8 + 4
    with open(os.path.join(out, 'graph.bin'), 'wb') as f:
        f.write(struct.pack('<i', len(packed)))
        for key in sorted(packed):
            f.write(struct.pack('<ii', key, first))
            first += len(packed[key])
        f.write(struct.pack('<i', first))
        for key in sorted(packed):
            f.write(packed[key])
    print(len(packed), 'cells', first // 1024, 'KB', round(time.time() - began), 's')


if __name__ == '__main__':
    main(*sys.argv[1:])
