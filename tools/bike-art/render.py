"""Builds the bike artwork from bikes.json: per model and colour a home image, and per model a
headlight layer. Frames are cached in cache/ (git-ignored).
Images are Royal Enfield's (royalenfieldar.com 360 views): private use only.
Usage: python tools/bike-art/render.py   (needs Pillow and curl)"""
import json, pathlib, subprocess
from PIL import Image, ImageChops, ImageDraw, ImageFilter

HERE = pathlib.Path(__file__).resolve().parent
MAIN = HERE.parents[1] / "app/src/main"
CACHE, BIKES = HERE / "cache", MAIN / "assets/bikes"
LED = (225, 236, 255)  # cool white LED
HERO_W, HERO_H = 1230, 785
BIKE_W = 895  # widest a bike gets: a longer one shrinks, so all of them take the same place

def halo(size, centre, rx, ry, colour, strength):
    """Soft elliptical glow, fading to nothing at its edge."""
    g = ImageChops.invert(Image.radial_gradient("L")).point(lambda v: int(max(0, (v - 75) / 180) ** 2 * 255 * strength))
    g = g.resize((rx * 2, ry * 2), Image.BICUBIC)
    a = Image.new("L", size, 0)
    a.paste(g, (centre[0] - rx, centre[1] - ry))
    out = Image.new("RGBA", size, colour + (0,))
    out.putalpha(a)
    return out

def headlight(size, lamp):
    x, y, rx, ry = lamp
    layer = halo(size, (x, y), 330, 330, LED, .55)
    layer.alpha_composite(halo(size, (x, y), 130, 130, (240, 246, 255), .85))
    lens = Image.new("RGBA", size, (255, 255, 255, 0))
    ImageDraw.Draw(lens).ellipse((x - rx, y - ry, x + rx, y + ry), fill=(255, 255, 255, 245))
    layer.alpha_composite(lens.filter(ImageFilter.GaussianBlur(7)))
    return layer

def hero_box(bike, lamp):
    """Bike plus room for the glow ahead of it, at the home image's aspect ratio."""
    x0, y0, x1, y1 = bike.getchannel("A").point(lambda a: 255 if a > 200 else 0).getbbox()
    length = x1 - x0
    x0, y0, x1, y1 = x0 - 10, y0 - 10, max(x1, lamp[0] + lamp[2]) + 150, y1 + 10
    w = max(x1 - x0, (y1 - y0) * HERO_W / HERO_H, length * HERO_W / BIKE_W)
    grow = (w * HERO_H / HERO_W - (y1 - y0)) / 2
    return x1 - int(w), int(y0 - grow), x1, int(y1 + grow)

def hull(points):
    """Convex outline of a cloud of points."""
    def half(seq):
        out = []
        for p in seq:
            while len(out) > 1 and (out[-1][0] - out[-2][0]) * (p[1] - out[-2][1]) <= (out[-1][1] - out[-2][1]) * (p[0] - out[-2][0]):
                out.pop()
            out.append(p)
        return out[:-1]
    points = sorted(points)
    return half(points) + half(points[::-1])

def without_floor(bike, floor):
    """Blackens the shadow on the floor: in some views it is grey, a slanted band on the app's black.
    floor = [top, [x0, x1] of each tyre]: what is inside a tyre's outline stays as it is."""
    top, *tyres = floor
    out, px = bike.copy(), bike.load()
    lit = lambda x, y: max(px[x, y][:3]) * px[x, y][3] > 34 * 255
    keep = Image.new("L", bike.size, 0)
    for x0, x1 in tyres:
        ImageDraw.Draw(keep).polygon(hull([(x, y) for x in range(x0, x1) for y in range(top, bike.height) if lit(x, y)]), fill=255)
    inside, to = keep.load(), out.load()
    for x in range(out.width):
        for y in range(out.height - 1, top, -1):
            if inside[x, y] or lit(x, y):
                break
            to[x, y] = (0, 0, 0, px[x, y][3])
    return out

def frame(url, name):
    f = CACHE / name
    if not f.exists():
        CACHE.mkdir(exist_ok=True)
        subprocess.run(["curl", "-sfo", str(f), url], check=True)
    return Image.open(f).convert("RGBA")

def main():
    spec = json.loads((HERE / "bikes.json").read_text(encoding="utf8"))
    BIKES.mkdir(parents=True, exist_ok=True)
    catalogue = []
    for m in spec["models"]:
        box = light = None
        for cid, cname, url in m["colors"]:
            bike = frame(url, f"{m['id']}_{cid}{pathlib.Path(url).suffix}")
            if "floor" in m:
                bike = without_floor(bike, m["floor"])
            if box is None:
                box = hero_box(bike, m["lamp"])
                light = headlight(bike.size, m["lamp"])
                light.crop(box).resize((HERO_W, HERO_H), Image.LANCZOS).save(BIKES / f"{m['id']}_light.webp", quality=88)
            bike.crop(box).resize((HERO_W, HERO_H), Image.LANCZOS).save(BIKES / f"{m['id']}_{cid}.webp", quality=88)
        catalogue.append({"id": m["id"], "name": m["name"], "tankLitres": m["tankLitres"],
                          "ratedLitresPer100Km": m["ratedLitresPer100Km"], "colors": [{"id": c[0], "name": c[1]} for c in m["colors"]]})
    (BIKES / "bikes.json").write_text(json.dumps(catalogue, indent=1, ensure_ascii=False), encoding="utf8")

if __name__ == "__main__":
    main()
