"""Place 'route + km' rows on the road.

Anchors are points of known km on a route: official cameras (PBA, ANSV) and OSM milestones.
  1. km of an anchor            -> that anchor, snapped to the road
  2. between anchors <= GAP km  -> straight interpolation, snapped to the road
  3. else, within WALK km of one anchor and with a second anchor to calibrate: walk the route's
     road graph from both anchors and take the point whose road distances fit the two km gaps.
The caller keeps only points with an anchor within 1 km (see build.py): further out the error grows.
"""
import collections
import heapq

from .geo import dist, proj

GAP, WALK = 4.0, 5.0
CELL = 0.01


class Routes:
    def __init__(self, osm_ways, milestones, km_points):
        self.grid = collections.defaultdict(list)
        self.graphs = {}  # route key -> {node: [(node, metres)]}
        for key, ways in osm_ways.items():
            self.graphs[key] = self._graph(key, ways)
        self.anchors = collections.defaultdict(list)  # route key -> [(km, (lat, lon), source)]
        for key, km, p, src in km_points:
            if key in self.graphs and self.snap(p, key, 80):
                self.anchors[key].append((km, p, src))
        for m in milestones:
            try:
                km = float(m['tags']['distance'].replace(',', '.'))
            except (KeyError, ValueError):
                continue
            p = (m['lat'], m['lon'])
            cand = sorted((d, k) for k, (q, d, *_) in self.near_routes(p).items() if d <= 40)
            if cand and (len(cand) == 1 or cand[1][0] - cand[0][0] > 15):
                self.anchors[cand[0][1]].append((km, p, 'OSM'))

    def _graph(self, key, ways):
        adj = collections.defaultdict(list)
        ends = []
        for w in ways:
            pts = [tuple(p) for p in w['pts']]
            for a, b in zip(pts, pts[1:]):
                d = dist(a, b)
                adj[a].append((b, d))
                adj[b].append((a, d))
                for c in {(int(a[0] // CELL), int(a[1] // CELL)), (int(b[0] // CELL), int(b[1] // CELL))}:
                    self.grid[c].append((key, a, b))
            ends += [pts[0], pts[-1]]
        # bridge small gaps between ways of the same route (roundabouts, bridges without the ref)
        ng = collections.defaultdict(list)
        for n in list(adj):
            ng[(round(n[0] * 2000), round(n[1] * 2000))].append(n)
        for e in ends:
            if len(adj[e]) > 1:
                continue
            cy, cx = round(e[0] * 2000), round(e[1] * 2000)
            for dy in (-1, 0, 1):
                for dx in (-1, 0, 1):
                    for n in ng.get((cy + dy, cx + dx), []):
                        d = dist(e, n)
                        if n != e and d <= 60 and all(m != n for m, _ in adj[e]):
                            adj[e].append((n, d))
                            adj[n].append((e, d))
        return adj

    def near_routes(self, p, r=1):
        cy, cx = int(p[0] // CELL), int(p[1] // CELL)
        best = {}
        for dy in range(-r, r + 1):
            for dx in range(-r, r + 1):
                for key, a, b in self.grid.get((cy + dy, cx + dx), []):
                    q, d, t = proj(p, a, b)
                    if key not in best or d < best[key][1]:
                        best[key] = (q, d, a, b, t)
        return best

    def snap(self, p, key, maxd=300):
        b = self.near_routes(p, 3).get(key)
        return b if b and b[1] <= maxd else None

    def road_dists(self, key, p, limit):
        """Road distance from p (snapped) to every node of the route within limit metres."""
        s = self.snap(p, key, 80)
        if not s:
            return None
        q, _, a, b, t = s
        adj = self.graphs[key]
        out = {}
        h = [(dist(q, a), a), (dist(q, b), b)]
        heapq.heapify(h)
        while h:
            d, n = heapq.heappop(h)
            if n in out:
                continue
            out[n] = d
            if d > limit:
                continue
            for m, w in adj[n]:
                if m not in out:
                    heapq.heappush(h, (d + w, m))
        return out

    def walk(self, key, km, pts):
        A = min(pts, key=lambda a: abs(a[0] - km))
        if abs(A[0] - km) > WALK:
            return None, 'no anchor within %g km' % WALK
        others = [b for b in pts if abs(b[0] - A[0]) >= 1.0 and abs(b[0] - km) <= 40]
        if not others:
            return None, 'no second anchor'
        # prefer one on the other side of km, then the nearest
        B = min(others, key=lambda b: ((b[0] - km) * (A[0] - km) > 0, abs(b[0] - km)))
        span = abs(B[0] - A[0]) * 1000
        dA = self.road_dists(key, A[1], span * 1.3 + 2000)
        dB = self.road_dists(key, B[1], span * 1.3 + 2000)
        if not dA or not dB:
            return None, 'anchor off the road'
        sB = self.snap(B[1], key, 80)
        road_AB = min(dA.get(sB[2], 1e12) + dist(sB[0], sB[2]), dA.get(sB[3], 1e12) + dist(sB[0], sB[3]))
        scale = road_AB / span
        if not 0.9 <= scale <= 1.1:
            return None, 'anchors inconsistent (%.2f)' % scale
        tA, tB = abs(km - A[0]) * 1000 * scale, abs(km - B[0]) * 1000 * scale
        best = None
        for u, nbrs in self.graphs[key].items():
            if u not in dA or u not in dB:
                continue
            for v, w in nbrs:
                if v not in dA or v not in dB or not w:
                    continue
                lo, hi = dA[u], dA[v]
                if not (min(lo, hi) <= tA <= max(lo, hi)) or hi == lo:
                    continue
                f = (tA - lo) / (hi - lo)
                db = dB[u] + (dB[v] - dB[u]) * f
                err = abs(db - tB)
                if best is None or err < best[0]:
                    best = (err, (u[0] + (v[0] - u[0]) * f, u[1] + (v[1] - u[1]) * f))
        if not best or best[0] > 250:
            return None, 'no point fits both anchors'
        return best[1], 'walked'

    def place(self, key, km, pts=None):
        """(lat, lon) for km on route key, and how; (None, why) when it cannot be placed."""
        pts = self.anchors.get(key, []) if pts is None else pts
        if key not in self.graphs:
            return None, 'route not in OSM'
        exact = [p for k, p, _ in pts if abs(k - km) <= 0.05]
        if exact:
            s = self.snap(exact[0], key, 80)
            return (s[0] if s else None), 'anchor'
        lo = max(((k, p) for k, p, _ in pts if k < km), default=None)
        hi = min(((k, p) for k, p, _ in pts if k > km), default=None)
        if lo and hi and hi[0] - lo[0] <= GAP and dist(lo[1], hi[1]) <= (hi[0] - lo[0]) * 1000 * 1.3 + 200:
            t = (km - lo[0]) / (hi[0] - lo[0])
            p = (lo[1][0] + (hi[1][0] - lo[1][0]) * t, lo[1][1] + (hi[1][1] - lo[1][1]) * t)
            s = self.snap(p, key, 300)
            if s:
                return s[0], 'interpolated'
        if not pts:
            return None, 'no anchors on route'
        return self.walk(key, km, pts)

    def validate(self, near_km=1.0):
        """Leave each official camera out, place its km from the other anchors, print the error."""
        errs, why = collections.defaultdict(list), collections.Counter()
        for key, pts in self.anchors.items():
            for km, p, src in pts:
                if src == 'OSM':
                    continue
                rest = [a for a in pts if abs(a[0] - km) > 0.05]
                q, how = self.place(key, km, rest)
                if q is None:
                    why[how.split(' (')[0]] += 1
                elif min(abs(a[0] - km) for a in rest) > near_km:
                    why['anchor further than %g km' % near_km] += 1
                else:
                    errs[how].append(dist(p, q))
        print('routes: left out', dict(why))
        for how, e in errs.items():
            e.sort()
            print('  %-12s n=%3d median %4.0f m  p75 %4.0f  p90 %4.0f  max %5.0f' % (
                how, len(e), e[len(e) // 2], e[len(e) * 3 // 4], e[int(len(e) * .9)], e[-1]))
