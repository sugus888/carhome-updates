"""Builds map.bin, the offline map on the first page.

    pip install osmium
    python build_map.py thailand-latest.osm.pbf ../app/src/main/assets

map.bin, little endian: int cellCount, then per cell int key and int firstByte, then an int with the end.
A cell holds lines: a byte with the kind (see KINDS), a byte with the number of points, a byte with the length
of the name, the name in UTF-8, then 2 shorts per point in 1e-5 degrees from the middle of the cell.
Cells are the same as in roads.bin. Data (c) OpenStreetMap contributors, ODbL.
"""
import collections, os, struct, sys
import osmium
from build_roads import CELL, LAT0, LON0, simplify

KINDS = {'motorway': 0, 'trunk': 0, 'primary': 1, 'secondary': 2, 'tertiary': 3, 'motorway_link': 2, 'trunk_link': 2, 'primary_link': 3,
         'secondary_link': 3, 'tertiary_link': 3, 'unclassified': 4, 'residential': 4, 'living_street': 4}
WATER = {'river': 5, 'canal': 5}


def pieces(points):
    """Cuts a line where it changes cell, so that each piece can be filed under one."""
    fine = [points[0]]
    for a, b in zip(points, points[1:]):
        n = int(max(abs(b[0] - a[0]), abs(b[1] - a[1])) // 1000) + 1
        fine += [(round(a[0] + (b[0] - a[0]) * i / n), round(a[1] + (b[1] - a[1]) * i / n)) for i in range(1, n + 1)]
    piece, cell = [fine[0]], None
    for a, b in zip(fine, fine[1:]):
        here = ((a[1] + b[1]) // 2 - LAT0) // CELL, ((a[0] + b[0]) // 2 - LON0) // CELL
        if cell is not None and (here != cell or len(piece) == 255):
            yield cell, piece
            piece = [a]
        cell = here
        piece.append(b)
    if cell is not None:
        yield cell, piece


def main(source, out):
    cells = collections.defaultdict(bytearray)
    # Locations are gathered before the filter, so nodes without a tag need not pass it
    ways = osmium.FileProcessor(source).with_locations().with_filter(osmium.filter.KeyFilter('highway', 'waterway'))
    for w in ways:
        if not w.is_way():
            continue
        kind = KINDS.get(w.tags.get('highway'), WATER.get(w.tags.get('waterway')))
        if kind is None:
            continue
        line = [(round(n.lon * 1e5), round(n.lat * 1e5)) for n in w.nodes if n.location.valid()]
        if len(line) < 2:
            continue
        name = (w.tags.get('name:th') or w.tags.get('name') or '').encode()[:255] if kind < 4 and '_link' not in w.tags.get('highway') else b''
        name = name.decode(errors='ignore').encode()
        for (cy, cx), p in pieces(simplify(line, 8 if kind >= 4 else 5)):
            if not (0 <= cx < 4096 and cy >= 0):
                continue
            mx, my = LON0 + cx * CELL + CELL // 2, LAT0 + cy * CELL + CELL // 2
            label = name if abs(p[-1][0] - p[0][0]) + abs(p[-1][1] - p[0][1]) > 250 else b''
            cells[cy * 4096 + cx] += bytes((kind, len(p), len(label))) + label + struct.pack(f'<{len(p) * 2}h', *(v for x, y in p for v in (x - mx, y - my)))
    at = 4 + len(cells) * 8 + 4
    with open(os.path.join(out, 'map.bin'), 'wb') as f:
        f.write(struct.pack('<i', len(cells)))
        for k in sorted(cells):
            f.write(struct.pack('<ii', k, at))
            at += len(cells[k])
        f.write(struct.pack('<i', at))
        for k in sorted(cells):
            f.write(cells[k])
    print(len(cells), 'cells', at // 1024, 'KB')


if __name__ == '__main__':
    main(*sys.argv[1:])
