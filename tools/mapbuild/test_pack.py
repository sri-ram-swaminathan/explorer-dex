"""Builds a pack from a synthetic town and checks it the way the app reads it:
FTS4 search, graph.bin layout, and a Dijkstra route.  python test_pack.py"""
import heapq
import json
import sqlite3
import struct
import tempfile
import zipfile
from pathlib import Path

import numpy as np
import osmium
from osmium.osm.mutable import Node, Way

from build_pack import build, haversine, zip_pack

LAT0, LON0, STEP = 27.700, 85.300, 0.0009


def make_town(path):
    w = osmium.SimpleWriter(str(path))
    nid = lambda i, j: 1000 + i * 100 + j  # noqa: E731
    for i in range(10):
        for j in range(10):
            w.add_node(Node(id=nid(i, j), location=(LON0 + j * STEP, LAT0 + i * STEP)))
    for k, name, tags, i, j in [(1, "City Hospital", {"amenity": "hospital"}, 8.2, 8.1),
                                (2, "Blue Pharmacy", {"amenity": "pharmacy"}, 2.1, 6.2),
                                (3, "Testpur", {"place": "village"}, 4.5, 4.5)]:
        w.add_node(Node(id=k, location=(LON0 + j * STEP, LAT0 + i * STEP), tags={"name": name, **tags}))
    wid = 1
    for i in range(10):
        w.add_way(Way(id=wid, nodes=[nid(i, j) for j in range(10)],
                      tags={"highway": "residential", "name": f"East Road {i}"})); wid += 1
    for j in range(10):
        w.add_way(Way(id=wid, nodes=[nid(i, j) for i in range(10)],
                      tags={"highway": "footway", "name": f"North Lane {j}"})); wid += 1
    w.close()


def read_graph(p):
    b = p.read_bytes()
    assert b[:4] == b"DEXG"
    _, n, m = struct.unpack_from("<3i", b, 4)
    o = 16
    def take(dt, k):
        nonlocal o
        a = np.frombuffer(b, dt, k, o); o += a.nbytes; return a
    g = dict(lat=take("<f4", n), lon=take("<f4", n), comp=take("<i4", n), indptr=take("<i4", n + 1),
             indices=take("<i4", m), w=take("<f4", m), name=take("<i4", m))
    assert o == len(b)
    return g


def dijkstra(g, s, t):
    dist = {s: 0.0}; pred = {}; pq = [(0.0, s)]
    while pq:
        d, u = heapq.heappop(pq)
        if u == t:
            break
        if d > dist[u]:
            continue
        for k in range(g["indptr"][u], g["indptr"][u + 1]):
            v, nd = int(g["indices"][k]), d + float(g["w"][k])
            if nd < dist.get(v, 1e18):
                dist[v], pred[v] = nd, u
                heapq.heappush(pq, (nd, v))
    path = [t]
    while path[-1] != s:
        path.append(pred[path[-1]])
    return dist[t], path[::-1]


with tempfile.TemporaryDirectory() as d:
    d = Path(d)
    make_town(d / "t.osm.pbf")
    build(d / "t.osm.pbf", d / "pack", "town")
    zip_pack(d / "pack", d / "town.zip")
    assert set(zipfile.ZipFile(d / "town.zip").namelist()) == {"places.sqlite", "graph.bin", "names.json", "meta.json"}
    db = sqlite3.connect(d / "pack" / "places.sqlite")
    rows = db.execute("SELECT p.name, p.lat, p.lon FROM poi_fts f JOIN poi p ON p.rowid=f.rowid "
                      "WHERE poi_fts MATCH ?", ("hospital* OR doctors*",)).fetchall()
    assert rows and rows[0][0] == "City Hospital", rows
    assert db.execute("SELECT count(*) FROM road WHERE maxlat>=? AND minlat<=?", (LAT0, LAT0 + 1)).fetchone()[0] == 20
    g = read_graph(d / "pack" / "graph.bin")
    names = json.loads((d / "pack" / "names.json").read_text())
    near = lambda la, lo: int(np.argmin((g["lat"] - la) ** 2 + (g["lon"] - lo) ** 2))  # noqa: E731
    s, t = near(LAT0, LON0), near(rows[0][1], rows[0][2])
    length, path = dijkstra(g, s, t)
    crow = haversine(LAT0, LON0, rows[0][1], rows[0][2])
    assert crow < length < crow * 1.6
    print(f"route {length:.0f} m over {len(path)} nodes; names e.g. {names[1:3]}")
    print("pack OK")
