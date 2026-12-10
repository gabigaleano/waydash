"""CABA boundary for app/src/main/java/com/recon/dash/speed/LocalSpeedRules.kt.

  python caba_boundary.py admin.osm.pbf caba_pts.txt
where admin.osm.pbf is the admin-boundaries extract build_region.sh makes. Writes "lat,lon" lines
(outer ring of the largest part, simplified to ~40 m) to paste into LocalSpeedRules.CABA.
"""
import sys
import osmium, shapely.wkb as wkblib, shapely
from shapely.geometry import MultiPolygon
fab = osmium.geom.WKBFactory()
class H(osmium.SimpleHandler):
    def __init__(s): super().__init__(); s.g=None
    def area(s, a):
        t=a.tags
        if t.get('admin_level')=='4' and 'Buenos Aires' in t.get('name','') and 'Ciudad' in t.get('name',''):
            s.g=wkblib.loads(fab.create_multipolygon(a), hex=True); print('found',t.get('name'))
h=H(); h.apply_file(sys.argv[1], locations=True, idx='flex_mem')
g=h.g
big=max(g.geoms, key=lambda p:p.area) if isinstance(g,MultiPolygon) else g
print('parts', len(getattr(g,'geoms',[g])), 'bounds', big.bounds)
s=big.exterior.simplify(0.0004)
pts=list(s.coords)[:-1]
print('points',len(pts))
open(sys.argv[2],'w').write('\n'.join(f'{y:.4f},{x:.4f}' for x,y in pts))
