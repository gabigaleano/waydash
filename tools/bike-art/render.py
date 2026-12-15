"""Builds the bike artwork from bikes.json: per model and colour a home image, per model a headlight
layer, and a dash wallpaper (526x300 dome) for each colour. Frames are cached in cache/ (git-ignored).
Images are Royal Enfield's (royalenfieldar.com 360 views): private use only.
Usage: python tools/bike-art/render.py   (needs Pillow and curl)"""
import json, pathlib, subprocess
from PIL import Image, ImageChops, ImageDraw, ImageFilter

HERE = pathlib.Path(__file__).resolve().parent
MAIN = HERE.parents[1] / "app/src/main"
CACHE, BIKES, WALL = HERE / "cache", MAIN / "assets/bikes", MAIN / "assets/wallpapers"
LED = (225, 236, 255)  # cool white LED
HERO_W, HERO_H = 1230, 785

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
    x0, y0, x1, y1 = x0 - 10, y0 - 10, max(x1, lamp[0] + lamp[2]) + 150, y1 + 10
    want = (y1 - y0) * HERO_W / HERO_H
    if want > x1 - x0:
        x0 -= int(want - (x1 - x0))
    else:
        grow = ((x1 - x0) * HERO_H / HERO_W - (y1 - y0)) / 2
        y0, y1 = int(y0 - grow), int(y1 + grow)
    return x0, y0, x1, y1

def wallpaper(bike, light, path):
    """Dash idle screen: the bike lit, inside the same dome as the bundled wallpapers."""
    W, H = 1578, 900
    x0, y0, x1, y1 = bike.getchannel("A").point(lambda a: 255 if a > 200 else 0).getbbox()
    cx = (x0 + x1) // 2
    scene = halo(bike.size, (cx, (y0 + y1) // 2), 900, 520, (110, 110, 120), .45)
    scene.alpha_composite(halo(bike.size, (cx, y1 - 10), 640, 60, LED, .5))
    scene.alpha_composite(bike)
    scene.alpha_composite(light)
    k = 700 / (y1 - y0)
    scene = scene.resize((int(scene.width * k), int(scene.height * k)), Image.LANCZOS)
    dx, dy = W // 2 - int(cx * k), 810 - int(y1 * k)
    out = Image.new("RGBA", (W, H), (0, 0, 0, 255))
    out.alpha_composite(scene.crop((-dx, -dy, -dx + W, -dy + H)))
    dome = Image.new("L", (W, H), 0)
    ImageDraw.Draw(dome).ellipse((0, 0, W, W), fill=255)
    Image.composite(out, Image.new("RGBA", (W, H), (0, 0, 0, 255)), dome).convert("RGB").save(path, quality=90)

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
            if box is None:
                box = hero_box(bike, m["lamp"])
                light = headlight(bike.size, m["lamp"])
                light.crop(box).resize((HERO_W, HERO_H), Image.LANCZOS).save(BIKES / f"{m['id']}_light.webp", quality=88)
            bike.crop(box).resize((HERO_W, HERO_H), Image.LANCZOS).save(BIKES / f"{m['id']}_{cid}.webp", quality=88)
            wallpaper(bike, light, WALL / f"bike_{m['id']}_{cid}.jpg")
        catalogue.append({"id": m["id"], "name": m["name"], "tankLitres": m["tankLitres"],
                          "ratedLitresPer100Km": m["ratedLitresPer100Km"], "colors": [{"id": c[0], "name": c[1]} for c in m["colors"]]})
    (BIKES / "bikes.json").write_text(json.dumps(catalogue, indent=1, ensure_ascii=False), encoding="utf8")

if __name__ == "__main__":
    main()
