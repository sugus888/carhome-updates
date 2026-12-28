"""Builds provinces.bin, the borders that tell in which province the car is.

    pip install osmium
    python build_provinces.py thailand-latest.osm.pbf ../app/src/main/assets

provinces.bin, little endian: byte count, then per province a byte with its ISO 3166-2 number (TH-50 is 50) and a byte
with the number of rings, then per ring a short with the number of points and 2 ints per point (lon, lat in 1e-5 degrees).
Data (c) OpenStreetMap contributors, ODbL.
"""
import os, struct, sys
import osmium
from build_roads import simplify

LEVEL = osmium.filter.TagFilter(('admin_level', '4'))


def rings(ways):
    """Joins the pieces of a border end to end."""
    left, out = [list(w) for w in ways if len(w) > 1], []
    while left:
        ring = left.pop()
        while ring[0] != ring[-1]:
            k = next((k for k, w in enumerate(left) if ring[-1] in (w[0], w[-1])), None)
            if k is None:
                break
            w = left.pop(k)
            ring += w[1:] if w[0] == ring[-1] else w[-2::-1]
        if ring[0] == ring[-1] and len(ring) > 3:
            out.append(ring)
    return out


def main(source, out):
    found = {}
    for r in osmium.FileProcessor(source, osmium.osm.RELATION).with_filter(LEVEL):
        iso = r.tags.get('ISO3166-2', '')
        if iso.startswith('TH-') and iso[3:].isdigit() and r.tags.get('boundary') == 'administrative':
            found[int(iso[3:])] = [m.ref for m in r.members if m.type == 'w' and m.role != 'inner']
    ids = {w for ways in found.values() for w in ways}
    ways = {w.id: [n.ref for n in w.nodes] for w in osmium.FileProcessor(source, osmium.osm.WAY).with_filter(osmium.filter.IdFilter(ids))}
    ids = {n for w in ways.values() for n in w}
    at = {n.id: (round(n.lon * 1e5), round(n.lat * 1e5)) for n in osmium.FileProcessor(source, osmium.osm.NODE).with_filter(osmium.filter.IdFilter(ids))}
    data = bytes((len(found),))
    for iso, members in sorted(found.items()):
        lines = []
        for ring in rings([ways[w] for w in members if w in ways]):
            points = [at[n] for n in ring]
            far = max(range(len(points)), key=lambda i: abs(points[i][0] - points[0][0]) + abs(points[i][1] - points[0][1]))
            line = simplify(points[:far + 1], 100)[:-1] + simplify(points[far:], 100)
            if len(line) > 3:
                lines.append(line)
        lines = sorted(lines, key=len, reverse=True)[:255]
        assert lines, iso
        data += bytes((iso, len(lines)))
        for line in lines:
            data += struct.pack(f'<H{len(line) * 2}i', len(line), *(v for p in line for v in p))
    with open(os.path.join(out, 'provinces.bin'), 'wb') as f:
        f.write(data)
    print(len(found), 'provinces,', len(data), 'bytes')


main(*sys.argv[1:])
