"""House-number interpolation between OSM addresses on the same street, near the locality.

Every way of getting the number (the address itself, each pair of addresses around it that lie
on one stretch) must give the same point within 200 m: a street name repeats between localities.
"""
import collections
import random

from .geo import dist, same_street, tokens

HINT_KM = 8.0     # addresses this far from the hint
MAX_SPAN = 600    # numbers between the two addresses used
CLOSE = 60        # with no pair around it, one address this close in numbers


class Addresses:
    def __init__(self, addresses):
        self.all = [tuple(a) for a in addresses]  # (street, number, lat, lon)
        self.by_tok = collections.defaultdict(list)
        for a in self.all:
            for t in tokens(a[0]):
                self.by_tok[t].append(a)

    def candidates(self, street, near):
        seen, out = set(), []
        for t in tokens(street):
            for a in self.by_tok.get(t, []):
                if id(a) in seen:
                    continue
                seen.add(id(a))
                if same_street(street, a[0]) and dist(near, (a[2], a[3])) <= HINT_KM * 1000:
                    out.append(a)
        return out

    def interpolate(self, street, number, near, exclude=None):
        """(lat, lon) of street + number near the hint, and how; (None, why)."""
        c = [a for a in self.candidates(street, near)
             if not (exclude and a[1] == exclude[1] and a[0] == exclude[0])]
        if not c:
            return None, 'no OSM addresses on the street'
        sols = [((a[2], a[3]), 'exact') for a in c if a[1] == number]
        lo = [a for a in c if number - MAX_SPAN <= a[1] < number]
        hi = [a for a in c if number < a[1] <= number + MAX_SPAN]
        for a in lo:
            best = None
            for b in hi:
                span = b[1] - a[1]
                d = dist((a[2], a[3]), (b[2], b[3]))
                # numbering runs ~100 per 100-130 m block; pairs off that are not one stretch
                if 0.5 * span - 60 <= d <= 2.0 * span + 60 and (best is None or d < best[0]):
                    best = (d, b)
            if best:
                b = best[1]
                t = (number - a[1]) / (b[1] - a[1])
                sols.append(((a[2] + (b[2] - a[2]) * t, a[3] + (b[3] - a[3]) * t), 'interpolated'))
        if not sols:
            sols = [((a[2], a[3]), 'nearby number') for a in lo + hi if abs(a[1] - number) <= CLOSE]
        if not sols:
            return None, 'no addresses close in number'
        pts = [p for p, _ in sols]
        centre = max(pts, key=lambda p: sum(dist(p, q) <= 150 for q in pts))
        if any(dist(centre, q) > 200 for q in pts):
            return None, 'ambiguous'
        close = [q for q in pts if dist(centre, q) <= 150]
        lat = sorted(q[0] for q in close)[len(close) // 2]
        lon = sorted(q[1] for q in close)[len(close) // 2]
        how = 'exact' if any(h == 'exact' for _, h in sols) else sols[0][1]
        return (lat, lon), how

    def validate(self, n=500, seed=2):
        """Leave sampled addresses out, place their number from the rest, print the error."""
        random.seed(seed)
        e, why = [], collections.Counter()
        for a in random.sample(self.all, min(n, len(self.all))):
            q, how = self.interpolate(a[0], a[1], (a[2], a[3]), exclude=a)
            if q is None:
                why[how] += 1
            else:
                e.append(dist(q, (a[2], a[3])))
        e.sort()
        print('addresses: left out', dict(why))
        if e:
            k = len(e)
            print('  placed n=%d median %.0f m  p95 %.0f  p98 %.0f  over 200 m: %d  over 500 m: %d' % (
                k, e[k // 2], e[int(k * .95)], e[int(k * .98)], sum(d > 200 for d in e), sum(d > 500 for d in e)))
