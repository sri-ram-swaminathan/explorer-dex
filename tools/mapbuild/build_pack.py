"""Build an Explorer-Dex offline map pack (zip) from an OpenStreetMap extract.

  python build_pack.py --geofabrik nepal out/          -> out/nepal.zip
  python build_pack.py extract.osm.pbf out/ --name x   -> out/x.zip

Pack = places.sqlite (POIs + FTS4 search, road polylines with bbox columns),
       graph.bin (walking graph, CSR, little-endian), names.json, meta.json.
Only plain SQLite + FTS4 is used, so Android's built-in SQLite can read it.

graph.bin layout: b"DEXG", int32 version=1, int32 n, int32 m,
                  float32 lat[n], float32 lon[n], int32 comp[n],
                  int32 indptr[n+1], int32 indices[m], float32 w[m], int32 name[m]
"""
import argparse
import json
import math
import shutil
import sqlite3
import tempfile
import time
import urllib.request
import zipfile
from array import array
from pathlib import Path

import numpy as np

ROAD_CLASS = {
    "motorway": 0, "motorway_link": 0, "trunk": 0, "trunk_link": 0,
    "primary": 1, "primary_link": 1, "secondary": 1, "secondary_link": 1,
    "tertiary": 2, "tertiary_link": 2, "unclassified": 2, "residential": 2,
    "living_street": 2, "road": 2, "service": 3, "pedestrian": 3,
    "track": 4, "footway": 4, "path": 4, "steps": 4, "cycleway": 4, "bridleway": 4,
}
NO_WALK = {"motorway", "motorway_link", "trunk", "trunk_link"}
RIVER = 5
POI_KEYS = ("place", "amenity", "tourism", "shop", "healthcare", "emergency", "railway",
            "public_transport", "aeroway", "natural", "historic", "leisure", "mountain_pass", "man_made")
SKIP = {"bench", "waste_basket", "parking_space", "vending_machine", "bicycle_parking", "tree",
        "platform", "stop_position", "level_crossing", "crossing", "switch", "buffer_stop"}
GEOFABRIK_INDEX = "https://download.geofabrik.de/index-v1-nogeom.json"


def haversine(la1, lo1, la2, lo2):
    p1, p2 = math.radians(la1), math.radians(la2)
    a = math.sin((p2 - p1) / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(math.radians(lo2 - lo1) / 2) ** 2
    return 2 * 6371008.8 * math.asin(math.sqrt(a))


def poi_cat(tags):
    for k in POI_KEYS:
        v = tags.get(k)
        if v and v not in SKIP and v != "yes":
            return f"{k}={v}"
    return None


def build(pbf: Path, out: Path, name: str) -> Path:
    import osmium

    out.mkdir(parents=True, exist_ok=True)
    db_path = out / "places.sqlite"
    db_path.unlink(missing_ok=True)
    db = sqlite3.connect(db_path)
    db.executescript("""
        CREATE TABLE poi(id INTEGER PRIMARY KEY, name TEXT, name_en TEXT, cat TEXT, lat REAL, lon REAL);
        CREATE VIRTUAL TABLE poi_fts USING fts4(content="poi", name, name_en, cat);
        CREATE TABLE road(id INTEGER PRIMARY KEY, cls INTEGER, name TEXT,
                          minlat REAL, maxlat REAL, minlon REAL, maxlon REAL, pts BLOB);
    """)
    bbox = [90.0, -90.0, 180.0, -180.0]

    def grow(la0, la1, lo0, lo1):
        bbox[0], bbox[1] = min(bbox[0], la0), max(bbox[1], la1)
        bbox[2], bbox[3] = min(bbox[2], lo0), max(bbox[3], lo1)

    class H(osmium.SimpleHandler):
        def __init__(self):
            super().__init__()
            self.pois, self.roads = [], []
            self.nref, self.nlat, self.nlon = array("q"), array("d"), array("d")
            self.ea, self.eb, self.ew, self.en = array("q"), array("q"), array("f"), array("i")
            self.names, self.name_ix = [""], {"": 0}

        def flush(self, final=False):
            if len(self.pois) > 20000 or (final and self.pois):
                db.executemany("INSERT INTO poi(name,name_en,cat,lat,lon) VALUES(?,?,?,?,?)", self.pois)
                self.pois = []
            if len(self.roads) > 20000 or (final and self.roads):
                db.executemany("INSERT INTO road(cls,name,minlat,maxlat,minlon,maxlon,pts) VALUES(?,?,?,?,?,?,?)",
                               self.roads)
                self.roads = []

        def node(self, n):
            nm = n.tags.get("name")
            cat = nm and poi_cat(n.tags)
            if cat:
                la, lo = n.location.lat, n.location.lon
                self.pois.append((nm, n.tags.get("name:en"), cat, la, lo))
                grow(la, la, lo, lo)
                self.flush()

        def way(self, w):
            t = w.tags
            hw, ww = t.get("highway"), t.get("waterway")
            cls = ROAD_CLASS.get(hw) if hw else (RIVER if ww in ("river", "stream", "canal") else None)
            nm = t.get("name")
            cat = nm and cls is None and poi_cat(t)
            if cls is None and not cat:
                return
            try:
                nodes = [(nd.ref, nd.lat, nd.lon) for nd in w.nodes]
            except osmium.InvalidLocationError:
                return
            if len(nodes) < 2:
                return
            if cat:
                la = sum(p[1] for p in nodes) / len(nodes)
                lo = sum(p[2] for p in nodes) / len(nodes)
                self.pois.append((nm, t.get("name:en"), cat, la, lo))
                return
            pts = np.array([(p[1], p[2]) for p in nodes], dtype="<f4")
            la, lo = pts[:, 0], pts[:, 1]
            self.roads.append((cls, nm or "", float(la.min()), float(la.max()), float(lo.min()),
                               float(lo.max()), pts.tobytes()))
            grow(float(la.min()), float(la.max()), float(lo.min()), float(lo.max()))
            walk = (cls != RIVER and hw not in NO_WALK and t.get("foot") not in ("no", "private")
                    and t.get("access") not in ("no", "private"))
            if walk:
                key = nm or t.get("ref") or ""
                ni = self.name_ix.setdefault(key, len(self.names))
                if ni == len(self.names):
                    self.names.append(key)
                for (r1, la1, lo1), (r2, la2, lo2) in zip(nodes, nodes[1:]):
                    self.ea.append(r1); self.eb.append(r2)
                    self.ew.append(max(0.1, haversine(la1, lo1, la2, lo2)))
                    self.en.append(ni)
                for r, a, b in nodes:
                    self.nref.append(r); self.nlat.append(a); self.nlon.append(b)
            self.flush()

    t0 = time.time()
    h = H()
    h.apply_file(str(pbf), locations=True, idx="flex_mem")
    h.flush(final=True)
    db.executescript("""
        INSERT INTO poi_fts(poi_fts) VALUES('rebuild');
        CREATE INDEX road_lat ON road(minlat);
        CREATE INDEX road_cls ON road(cls);
    """)
    db.commit()
    db.execute("VACUUM")
    db.close()

    refs = np.frombuffer(h.nref, dtype=np.int64)
    uniq, first = np.unique(refs, return_index=True)
    lat = np.frombuffer(h.nlat, dtype=np.float64)[first]
    lon = np.frombuffer(h.nlon, dtype=np.float64)[first]
    a = np.searchsorted(uniq, np.frombuffer(h.ea, dtype=np.int64))
    b = np.searchsorted(uniq, np.frombuffer(h.eb, dtype=np.int64))
    w = np.frombuffer(h.ew, dtype=np.float32)
    nm = np.frombuffer(h.en, dtype=np.int32)
    src, dst = np.concatenate([a, b]), np.concatenate([b, a])
    w, nm = np.concatenate([w, w]), np.concatenate([nm, nm])
    order = np.lexsort((w, dst, src))
    src, dst, w, nm = src[order], dst[order], w[order], nm[order]
    keep = np.ones(len(src), bool)
    keep[1:] = (src[1:] != src[:-1]) | (dst[1:] != dst[:-1])
    src, dst, w, nm = src[keep], dst[keep], w[keep], nm[keep]
    n, m = len(uniq), len(src)
    indptr = np.zeros(n + 1, np.int64)
    np.cumsum(np.bincount(src, minlength=n), out=indptr[1:])
    from scipy.sparse import csr_matrix
    from scipy.sparse.csgraph import connected_components
    _, comp = connected_components(csr_matrix((w, dst.astype(np.int32), indptr), shape=(n, n)), directed=False)

    with open(out / "graph.bin", "wb") as f:
        f.write(b"DEXG")
        np.array([1, n, m], "<i4").tofile(f)
        lat.astype("<f4").tofile(f); lon.astype("<f4").tofile(f)
        comp.astype("<i4").tofile(f); indptr.astype("<i4").tofile(f)
        dst.astype("<i4").tofile(f); w.astype("<f4").tofile(f); nm.astype("<i4").tofile(f)
    (out / "names.json").write_text(json.dumps(h.names, ensure_ascii=False))
    meta = {"name": name, "bbox": bbox, "source": pbf.name, "built": time.strftime("%Y-%m-%d"),
            "nodes": int(n), "edges": int(m), "format": 1}
    (out / "meta.json").write_text(json.dumps(meta, indent=1))
    print(f"[maps] {name}: {n} nodes, {m} edges in {time.time() - t0:.0f}s")
    return out


def zip_pack(folder: Path, zip_path: Path):
    with zipfile.ZipFile(zip_path, "w", zipfile.ZIP_DEFLATED) as z:
        for f in folder.iterdir():
            z.write(f, f.name)


def geofabrik_lookup(region: str, index_file: str | None = None):
    if index_file:
        feats = [f["properties"] for f in json.loads(Path(index_file).read_text())["features"]]
    else:
        with urllib.request.urlopen(GEOFABRIK_INDEX, timeout=60) as r:
            feats = [f["properties"] for f in json.load(r)["features"]]
    q = region.strip().lower().replace(" ", "-")
    for test in (lambda p: p["id"] == q or p["name"].lower() == region.lower(),
                 lambda p: p["id"].startswith(q) or p["name"].lower().startswith(region.lower())):
        hits = [p for p in feats if test(p) and "pbf" in p.get("urls", {})]
        if hits:
            return hits[0]["id"], hits[0]["urls"]["pbf"]
    raise SystemExit(f"No Geofabrik region matches '{region}'")


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("src", help=".osm.pbf file, or a region name with --geofabrik")
    ap.add_argument("out", help="output folder for the zip")
    ap.add_argument("--geofabrik", action="store_true")
    ap.add_argument("--name")
    ap.add_argument("--resolve", metavar="INDEX_JSON",
                    help="only print '<name> <pbf url>' for the region in src, using a downloaded Geofabrik index")
    a = ap.parse_args()
    if a.resolve:
        rid, url = geofabrik_lookup(a.src, a.resolve)
        print(rid.split("/")[-1], url)
        raise SystemExit(0)
    out = Path(a.out)
    out.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory() as tmp:
        tmp = Path(tmp)
        if a.geofabrik:
            rid, url = geofabrik_lookup(a.src)
            pbf = tmp / "extract.osm.pbf"
            req = urllib.request.Request(url, headers={"User-Agent": "explorer-dex"})
            with urllib.request.urlopen(req, timeout=300) as r, open(pbf, "wb") as f:
                shutil.copyfileobj(r, f, 1 << 20)
            name = a.name or rid.split("/")[-1]
        else:
            pbf, name = Path(a.src), a.name or Path(a.src).name.split(".")[0]
        build(pbf, tmp / "pack", name)
        zip_pack(tmp / "pack", out / f"{name}.zip")
        print(out / f"{name}.zip")
