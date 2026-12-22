"""Read the camera lists and parse each row's text into (route, km), (street, number) or a crossing.

A list is a JSON array of rows like
  {"provincia": "Buenos Aires", "localidad": "...", "ubicacion": "Ruta Provincial N°46 - km 10,3 ...",
   "tipo_equipo": "Cinemómetro fijo", "velocidad_maxima_kmh": 60,
   "estado_verificacion": "vigente", "vencimiento_verificacion": "2027-05-04"}
"""
import datetime
import json
import re

from .geo import province_code, route_key

ROUTE = re.compile(r'(?:\bRuta\s+(Nacional|Provincial|Prov\.?|Nac\.?)|\b(RN|RP|R\.N\.|R\.P\.)\s*)\s*(?:N\s*[°º.o]*\s*)?'
                   r'([A-Z]?\d+)(?:\s*/\s*\d+)?[^\d]{0,25}?\bkm\.?\s*-?\s*(\d+(?:[.,]\d+)?)', re.I)
# Santa Fe's autopista Rosario - Santa Fe: "Autopista AP 01", "AP-01", "AP01"
AUTOPISTA = re.compile(r'\bAP\s*-?\s*(\d+)\b[^\d]{0,60}?\bkm\.?\s*-?\s*(\d+(?:[.,]\d+)?)', re.I)
# Types kept: a fixed camera, or one the list does not name (most are fixed cameras on a post).
FIXED = ('Cinemómetro fijo', 'No especificado')
NOISE = re.compile(r'carril|sentido|provincia|pcia|municip|partido|localidad|argentina|ascendente|descendente|'
                   r'\bbs\.?\s*as|\bdesc\b|\basc\b|circulaci|jurisdicci|^\s*c\d\b|banquina|cantero', re.I)


def route_km(u, prov):
    """('RN 14', 602.2) or ('W:RP 27', 49.0) from the text, or None."""
    u2 = u.replace('Provicial', 'Provincial')
    u2 = re.sub(r'^uta ', 'Ruta ', u2)
    m = ROUTE.search(u2)
    if m:
        word = m.group(1) or m.group(2).replace('.', '')
        nat = word.upper().startswith('N') or word.upper() == 'RN'
        return route_key('RN' if nat else 'RP', m.group(3), prov), float(m.group(4).replace(',', '.'))
    m = AUTOPISTA.search(u2)
    if m:
        return route_key('AP', m.group(1), prov), float(m.group(2).replace(',', '.'))
    return None


EXPIRED_YEARS = 2


def cutoff(today=None, years=EXPIRED_YEARS):
    """The oldest verification expiry that still counts, as YYYY-MM-DD."""
    t = today or datetime.date.today()
    try:
        return t.replace(year=t.year - years).isoformat()
    except ValueError:  # 29 February
        return t.replace(year=t.year - years, day=28).isoformat()


def keep(r, oldest=None):
    """Why the row is left out, or None.

    A device whose verification ran out counts like one still verified, for `oldest` and later
    (two years back by default): it may stand there still, and the same post with its newer
    verification becomes one camera (build.SAME_POST_M). Older ones are taken as gone, and so are
    those whose authorization was withdrawn.
    """
    oldest = oldest or cutoff()
    if r['tipo_equipo'] not in FIXED:
        return r['tipo_equipo']
    if re.search(r'(?i)retir[óo] la autorizaci|autorizaci[óo]n retirada|dado de baja', r.get('observacion') or ''):
        return 'autorización retirada'
    if (r.get('vencimiento_verificacion') or '9999') < oldest:
        return 'vencida hace más de %d años' % EXPIRED_YEARS
    if 'Velocidad máxima permitida' in r['ubicacion'] or 'Operativo' in r['ubicacion']:
        return 'sin ubicación'
    return None


def sentido(u):
    """'asc' or 'desc' when the text names one direction only, else None (both, or none said)."""
    t = u.lower()
    a, d = 'ascendente' in t, 'descendente' in t
    return 'asc' if a and not d else 'desc' if d and not a else None


def street_part(u):
    """{'street', 'number'} for 'Av. Monteverde 4408 - Carril 1 ...', or {'street', 'cross'}; None."""
    u = re.sub(r',\s*(N\s*[°º])', r' \1', u)
    u = re.sub(r'\s+[-–]\s+(N\s*[°º.]*\s*)?(\d{3,5})\b', r' \2', u)
    parts = [p.strip(' .') for p in re.split(r'\s+[-–]\s*|\s*[-–]\s+|,|;|\(|\)|\.\s+(?=Carril|Sentido|Municip|Partido|Pcia)',
                                             u, flags=re.I) if p.strip(' .')]
    for p in parts:
        p = re.sub(r'(?i)^carril(es)?\b.*?(ascendente|descendente)\.?\s*', '', p).strip()
        p = re.split(r'(?i)\s+(?:en la localidad|en jurisdicci|de la localidad|del partido|partido de|carril|sentido|c1\b|'
                     r'\d+\s*km/h)', p)[0].strip(' .')
        if not p or re.search(r'(?i)\bkm\b', p):
            continue
        p = re.split(r'(?i)\s+entre\s+', p)[0]
        n = (re.search(r'(?i)^(.+?)\s*(?:\bN\s*[°º.]+\s*o?|\bNro\.?\s*|\bNo\.?\s+|\bNº\s*)(\d{1,5})\b', p)
             or re.search(r'(?i)^(.*[a-záéíóúñ.])\s+(\d{2,5})$', p))
        if n and re.search(r'[A-Za-z]{2}', n.group(1)):
            return {'street': n.group(1).strip(' .'), 'number': int(n.group(2))}
        c = re.search(r'(?i)^(.+?)\s+(?:cruce(?:\s+(?:de|con))?|esq(?:uina|\.)?(?:\s+con)?|intersecci[oó]n(?:\s+con)?|y)\s+(.+)$', p)
        if c and not NOISE.search(p):
            return {'street': c.group(1).strip(' .'), 'cross': c.group(2).strip(' .')}
        if re.search(r'(?i)^cruce\s+', p) and parts.index(p) > 0:
            prev = parts[parts.index(p) - 1]
            return {'street': prev.strip(' .'), 'cross': re.sub(r'(?i)^cruce\s+(de\s+|con\s+)?', '', p)}
    return None


def load(paths, oldest=None):
    """Every row of the lists, with 'drop' (why it is left out, or None) and what its text says.

    oldest: verifications that ran out before this date (YYYY-MM-DD) are left out; see keep().
    """
    oldest = oldest or cutoff()
    out = []
    for f, path in enumerate(paths):
        seen = set()
        with open(path, encoding='utf-8') as fh:
            data = json.load(fh)
        for i, r in enumerate(data):
            prov = province_code(r['provincia'])
            if not prov:
                raise ValueError(f"{path} row {i}: unknown province {r['provincia']!r}")
            row = {'key': f'{prov}:{f}:{i}', 'prov': prov, 'provincia': r['provincia'], 'localidad': r['localidad'],
                   'ubicacion': r['ubicacion'], 'maxspeed': r['velocidad_maxima_kmh'] or 0,
                   'vence': r['vencimiento_verificacion']}
            why = keep(r, oldest)
            if not why and (r['localidad'], r['ubicacion']) in seen:
                why = 'repetida'
            seen.add((r['localidad'], r['ubicacion']))
            row['drop'] = why
            if not why:
                rk = route_km(r['ubicacion'], prov)
                if rk:
                    row['route'], row['km'] = rk
                    row['sentido'] = sentido(r['ubicacion'])
                else:
                    sp = street_part(r['ubicacion'])
                    if sp:
                        row.update(sp)
            out.append(row)
    return out
