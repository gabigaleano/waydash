"""Distances, street-name matching and province codes shared by the camera_list steps."""
import math
import re
import unicodedata

# ISO 3166-2:AR codes; provincial route numbers repeat between provinces, so their keys carry it.
PROVINCES = {
    'A': 'Salta', 'B': 'Buenos Aires', 'C': 'Ciudad Autónoma de Buenos Aires', 'D': 'San Luis',
    'E': 'Entre Ríos', 'F': 'La Rioja', 'G': 'Santiago del Estero', 'H': 'Chaco', 'J': 'San Juan',
    'K': 'Catamarca', 'L': 'La Pampa', 'M': 'Mendoza', 'N': 'Misiones', 'P': 'Formosa',
    'Q': 'Neuquén', 'R': 'Río Negro', 'S': 'Santa Fe', 'T': 'Tucumán', 'U': 'Chubut',
    'V': 'Tierra del Fuego', 'W': 'Corrientes', 'X': 'Córdoba', 'Y': 'Jujuy', 'Z': 'Santa Cruz',
}


def route_key(kind, number, prov):
    """'RN 14', 'RN A12' (Santa Fe's lettered national routes), 'W:RP 27', 'S:AP 1'.

    National routes are one numbering for the country; provincial ones and autopistas repeat
    between provinces, so their key carries the province.
    """
    number = number.upper().replace(' ', '')
    n = number[0] + str(int(number[1:])) if number[0].isalpha() else str(int(number))
    return f'{kind} {n}' if kind == 'RN' else f'{prov}:{kind} {n}'


def norm(s):
    s = unicodedata.normalize('NFD', (s or '').lower())
    s = ''.join(c for c in s if unicodedata.category(c) != 'Mn')
    return re.sub(r'\s+', ' ', re.sub(r'[^a-z0-9 ]', ' ', s)).strip()


def province_code(name):
    n = norm(name)
    for code, full in PROVINCES.items():
        if norm(full) == n:
            return code
    return None


def xy(p, o):
    """p in metres east and north of o."""
    return (p[1] - o[1]) * 111320 * math.cos(math.radians(o[0])), (p[0] - o[0]) * 110540


def dist(a, b):
    x, y = xy(a, b)
    return math.hypot(x, y)


def proj(p, a, b):
    """Nearest point to p on the segment a-b: (point, metres away, fraction along)."""
    px, py = xy(p, a)
    dx, dy = xy(b, a)
    n = dx * dx + dy * dy
    t = min(1, max(0, (px * dx + py * dy) / n)) if n else 0
    q = (a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t)
    return q, dist(p, q), t


# Words that say nothing about which street it is.
STOP = {'av', 'avda', 'avenida', 'calle', 'pres', 'presidente', 'pte', 'gral', 'general', 'dr', 'doctor', 'de', 'del',
        'la', 'las', 'los', 'el', 'y', 'ing', 'tte', 'teniente', 'cnel', 'coronel', 'acc', 'acceso', 'ruta', 'provincial',
        'boulevard', 'bv', 'blvd', 'camino', 'san', 'santa', 'n', 'c', 'j', 'd', 'a', 'm', 't', 'b', 'u', 'h'}


def tokens(s):
    return {t for t in norm(s).replace('yrigoyen', 'irigoyen').split() if t not in STOP}


def same_street(ours, theirs):
    """'Av. Pte. J. D. Perón' and 'Avenida Presidente Juan Domingo Perón' are one street."""
    a, b = tokens(ours), tokens(theirs or '')
    if not a:
        return False
    return bool(a & b) and (len(a & b) >= min(len(a), 2) or len(a) == 1 or any(len(t) >= 6 for t in a & b))
