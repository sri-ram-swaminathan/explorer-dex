"""Live check of the queries the app's MapBuilder sends (Nominatim + Overpass). Run in CI."""
import json, math, sys, urllib.parse, urllib.request

UA = {"User-Agent": "ExplorerDex/1.0 (offline travel guide)"}
KEYS = "place|amenity|tourism|shop|healthcare|emergency|railway|public_transport|aeroway|natural|historic|leisure|mountain_pass|man_made"

def get(url, data=None):
    req = urllib.request.Request(url, data=data, headers=UA)
    with urllib.request.urlopen(req, timeout=600) as r:
        return r.read()

q = sys.argv[1] if len(sys.argv) > 1 else "Vaduz"
hit = json.loads(get("https://nominatim.openstreetmap.org/search?format=jsonv2&limit=1&q=" + urllib.parse.quote(q)))[0]
la, lo = float(hit["lat"]), float(hit["lon"])
s, n, w, e = map(float, hit["boundingbox"])
half = min(12.0, max(5.0, max((n - s) / 2 * 111, (e - w) / 2 * 111 * math.cos(math.radians(la)))))
dla, dlo = half / 111, half / (111 * max(0.2, math.cos(math.radians(la))))
bb = f"{la-dla},{lo-dlo},{la+dla},{lo+dlo}"
print("place:", hit.get("name"), "half km:", round(half, 1), "bbox:", bb)

roads_q = (f'[out:json][timeout:180][maxsize:268435456];(way[highway]({bb});'
           f'way[waterway~"^(river|stream|canal)$"]({bb}););out geom qt;')
pois_q = f'[out:json][timeout:120];nwr[name][~"^({KEYS})$"~"."]({bb});out tags center qt;'
SERVERS = ["https://overpass-api.de/api/interpreter", "https://overpass.private.coffee/api/interpreter",
           "https://overpass.kumi.systems/api/interpreter",
           "https://maps.mail.ru/osm/tools/overpass/api/interpreter"]

def overpass(query):  # same server order as the app
    for attempt in range(2):
        for url in SERVERS:
            try:
                raw = get(url, ("data=" + urllib.parse.quote(query)).encode())
                if not raw.startswith(b"{"): raise ValueError("not JSON: " + raw[-400:].decode(errors="replace"))
                out = json.loads(raw)
                print("  served by", url)
                return out
            except Exception as ex:
                print("  ", url, "->", ex)
    raise SystemExit("all Overpass servers failed")

roads = overpass(roads_q)
pois = overpass(pois_q)
ways = roads["elements"]
assert ways, "no roads"
ok = sum(1 for x in ways if len(x.get("nodes", [])) == len(x.get("geometry", [])) and "tags" in x)
print(f"roads: {len(ways)} ways, {ok} with matching nodes+geometry, {len(json.dumps(roads))/1e6:.1f} MB")
assert ok / len(ways) > 0.99, "ways missing nodes or geometry"
pe = pois["elements"]
withpos = sum(1 for x in pe if ("lat" in x or "center" in x) and "name" in x.get("tags", {}))
print(f"places: {len(pe)}, {withpos} with name+position; e.g.", [x["tags"]["name"] for x in pe[:5]])
assert withpos > 20, "too few places"
assert "runtime error" not in json.dumps(roads.get("remark", "")), roads.get("remark")
print("OK")
