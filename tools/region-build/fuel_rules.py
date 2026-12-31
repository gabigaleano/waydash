"""Rules for the petrol stations of the offline search index (standard library only, so they are
tested without osmium). Used by fix_fuel_stations.py.
"""
import difflib
import re
import unicodedata

GENERIC = "Estación de servicio"
GAS_ONLY = "Estación de GNC"

# flag -> (name shown, pattern over the folded text)
FLAGS = {
    "ypf": ("YPF", r"\bypf\b"),
    "shell": ("Shell", r"\bshell\b"),
    "axion": ("Axion", r"\baxion\b"),
    "puma": ("Puma", r"\bpuma\b"),
    "gulf": ("Gulf", r"\bgulf\b"),
    "dapsa": ("Dapsa", r"\bdapsa\b"),
    "refinor": ("Refinor", r"\brefinor\b"),
    "voy": ("Voy", r"\bvoy\b"),
    "petrobras": ("Petrobras", r"\bpetrobras\b"),
    "esso": ("Esso", r"\besso\b"),
}
# The flags a station can be corrected TO: the others left the country.
CURRENT = {"ypf", "shell", "axion", "puma", "gulf", "dapsa", "refinor", "voy"}
ENERGIA_FLAGS = {"YPF": "ypf", "SHELL C.A.P.S.A.": "shell", "AXION": "axion", "PUMA": "puma",
                 "GULF": "gulf", "DAPSA S.A.": "dapsa", "REFINOR": "refinor", "VOY": "voy"}
# Same list as PETROL_BRANDS in fuel/FuelStations.kt (keep in sync).
PETROL_BRANDS = ("ypf", "shell", "axion", "puma", "petrobras", "esso", "refinor", "gulf", "dapsa")
INDEPENDENT = {"bandera blanca", "blanca", "sin bandera"}
CLOSED = re.compile(r"cerrad[oa] (?:permanentemente|definitivamente)")
# Words that may surround a brand in a name that says nothing else.
BRAND_ONLY_WORDS = {"energy", "estacion", "estaciones", "de", "servicio", "servicios"}


def fold(s):
    """Lower case, no accents, single spaces."""
    s = unicodedata.normalize("NFKD", s or "")
    s = "".join(c for c in s if not unicodedata.combining(c)).lower()
    return " ".join(re.sub(r"[^a-z0-9]+", " ", s).split())


def flags(text):
    t = fold(text)
    return {k for k, (_, pattern) in FLAGS.items() if re.search(pattern, t)}


def one_flag(text):
    f = flags(text)
    return next(iter(f)) if len(f) == 1 else None


def shown_flag(tags):
    """The flag a rider reads: the name wins over the brand tag ("Gulf" tagged brand=YPF is a Gulf)."""
    for key in ("name", "brand", "operator"):
        f = flags(tags.get(key))
        if f:
            return next(iter(f)) if len(f) == 1 else None
    return None


def is_brand_only(name, flag):
    """True when the name is nothing but that brand ("Axion", "Axion Energy", "Estación Shell")."""
    words = fold(name).split()
    return flag in words and all(w == flag or w in BRAND_ONLY_WORDS for w in words)


def is_gas_only_name(name):
    """Same test as FuelStations.isGasOnly in the app: such a name is never suggested as a stop."""
    n = (name or "").lower()
    return re.search(r"\bgnc\b", n) is not None and not any(b in n for b in PETROL_BRANDS)


def tagged_gas_only(tags):
    """OpenStreetMap says it sells CNG and no petrol."""
    petrol = any(v == "yes" and k.startswith(("fuel:octane", "fuel:gasoline", "fuel:e1", "fuel:e5"))
                 for k, v in tags.items())
    return tags.get("fuel:cng") == "yes" and not petrol


def brand_tag(tags):
    """The brand tag as something to show, or None for independents and leftovers."""
    b = (tags.get("brand") or "").strip()
    if not b or fold(b) in INDEPENDENT or CLOSED.search(fold(b)):
        return None
    return b


def describe(tags, energia_products=None):
    """(name, brand) of a station from its OpenStreetMap tags.

    name: what `place.name` holds. brand: the flag to show, None when independent or unknown.
    energia_products: what the official list says it sells, only for a firm match.
    """
    name = (tags.get("name") or "").strip()
    flag = shown_flag(tags)
    brand = FLAGS[flag][0] if flag else brand_tag(tags)
    if name:                       # a mapped name is left as it is, as the app already treats it
        return name, brand
    sells_petrol = energia_products is not None and any(p.startswith("Nafta") for p in energia_products)
    gas = not sells_petrol and (
        energia_products == {"GNC"}
        or (tagged_gas_only(tags) and flag not in PETROL_BRANDS)
        or is_gas_only_name(tags.get("brand") or tags.get("operator")))
    if gas:
        other = brand if brand and not flag else None
        return (f"{other} GNC" if other and not flags(other) else GAS_ONLY), other
    if brand:
        return brand, brand
    if not (tags.get("brand") or "").strip() and tags.get("operator"):
        return tags["operator"].strip(), None
    return GENERIC, None


def clean_street(name):
    """"274 - Hipólito Yrigoyen" (a municipal code first) -> "Hipólito Yrigoyen"."""
    return re.sub(r"^\s*\d+\s*-\s*", "", name or "").strip()


_STREET_NOISE = {"avenida", "av", "avda", "calle", "boulevard", "bulevar", "bv", "diagonal", "general",
                 "gral", "doctor", "dr", "presidente", "pte", "pres", "de", "del", "la", "las", "los", "el",
                 "ruta", "nacional", "provincial", "rn", "rp", "km", "y", "e", "esquina", "esq"}


def street_words(s):
    return [w for w in fold(s).split() if w not in _STREET_NOISE and not w.isdigit()]


def parse_address(address):
    """(street part, house number or None) of an official address ("AV H. YRIGOYEN 8504 Y P. LUCENA")."""
    a = re.split(r"\s+(?:y|e|esq\.?|esquina)\s+|\s*[-,(/]", (address or "").strip(), maxsplit=1, flags=re.I)[0]
    if re.search(r"\b(?:km|ruta|rn|rp|rta)\b", fold(a)):
        return a, None              # a kilometre or a route number is not a house number
    m = re.match(r"^(.*?[^\d\s])\s+(?:n(?:ro|°|º)?\.?\s*)?(\d{2,5})\s*$", a, flags=re.I)
    return (m.group(1), int(m.group(2))) if m else (a, None)


def same_street(official, osm):
    """How well an official street text matches a mapped street name, 0 to 1. Forgives a typo
    ("Hilpolito") and Yrigoyen/Irigoyen."""
    a = [w.replace("irigoyen", "yrigoyen") for w in street_words(official)]
    b = [w.replace("irigoyen", "yrigoyen") for w in street_words(osm)]
    if not a or not b:
        return 0.0
    short, long_ = sorted((a, b), key=len)
    scores = [max(difflib.SequenceMatcher(None, w, x).ratio() for x in long_) for w in short if len(w) > 1]
    if not scores or min(scores) < 0.8:
        return 0.0
    # the longest word (the surname) must be among those matched
    return sum(scores) / len(scores) if max(map(len, short)) >= 4 else 0.0


def decide(tags, osm_edited, official, overture, rivals_with_new_flag):
    """Whether to change a station's flag. Returns (new flag or None, reason or None).

    official: the firm match of the Energy Secretariat ({"flag", "last"}) or None.
    overture: [(distance m, flag, from Uberall)] of the Overture stations around it.
    reason says why a disagreement is left for a person; None when there is nothing to say.
    """
    if official is None:
        return None, None
    old, new = shown_flag(tags), official["flag"]
    if new == old:
        return None, None
    if new is None:
        return (None, "oficial sin bandera (blanca)") if old else (None, None)
    near = [(d, f, u) for d, f, u in overture if d <= 60]
    firm = [x for x in near if x[2] and x[0] <= 40]          # Uberall: the brand's own locator
    said = {f for _, f, _ in (firm or near)}
    if said != {new}:
        if old is None:
            return None, "sin bandera en OSM y Overture no confirma"
        return None, "Overture no confirma" if not said else "Overture no coincide"
    if not any(d <= 40 and f == new for d, f, _ in (firm or near)):
        return None, "Overture confirma solo a más de 40 m"
    if new not in CURRENT:
        return None, "bandera oficial fuera de uso"
    if not official["recent"]:
        return None, "precio oficial viejo"
    if osm_edited > official["last"][:10]:
        return None, "OSM editado después del último precio"
    if rivals_with_new_flag:
        return None, "hay otra estación OSM de esa bandera al lado"
    name = (tags.get("name") or "").strip()
    if old and flags(name) and not is_brand_only(name, old):
        return None, "el nombre dice algo más que la bandera"
    if old is None and flags(name):
        return None, "el nombre tiene dos banderas"
    return new, None
