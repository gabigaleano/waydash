"""Which Overture Maps places are reliable enough for the offline search, and under which category.

A place is a dict with name, confidence, basic_category, operating_status, taxonomy {primary,
hierarchy}, sources [dataset names] and addresses [{country, ...}].
"""
import re
import unicodedata

MIN_CONFIDENCE = 0.9

# basic_category -> the "key=value" the app's category search reads (OfflineSearch.CATEGORIES)
# whenever one fits. Anything neither here nor dropped becomes "overture=<basic_category>".
CATEGORY = {
    # road and vehicle
    "vehicle_parts_store": "shop=car_parts",
    "auto_dealer": "shop=car",
    "parking": "amenity=parking",
    "bridge": "man_made=bridge",
    # places to ride to
    "beach": "natural=beach",
    "nature_reserve": "leisure=nature_reserve",
    "sport_league": "leisure=sports_centre",  # in the data these are clubs with a ground
    "sport_team": "leisure=sports_centre",
    # food and drink
    "restaurant": "amenity=restaurant",
    "fast_food_restaurant": "amenity=fast_food",
    "food_truck_stand": "amenity=fast_food",
    "food_court": "amenity=food_court",
    "cafe": "amenity=cafe",
    "coffee_shop": "amenity=cafe",
    "non_alcoholic_beverage_venue": "amenity=cafe",
    "bar": "amenity=bar",
    "brewery": "craft=brewery",
    "winery": "craft=winery",
    "dance_club": "amenity=nightclub",
    # shops
    "convenience_store": "shop=convenience",
    "shopping_mall": "shop=mall",
    "department_store": "shop=department_store",
    "fashion_and_apparel_store": "shop=clothes",
    "electronics_store": "shop=electronics",
    "books_music_and_video_store": "shop=books",
    "animal_and_pet_store": "shop=pet",
    "toys_and_games_store": "shop=toys",
    "flowers_and_gifts_store": "shop=gift",
    "laundry_service": "shop=laundry",
    # health
    "hospital": "amenity=hospital",
    "pharmacy_and_drug_store": "amenity=pharmacy",
    "dental_clinic": "amenity=dentist",
    "animal_or_pet_service": "amenity=veterinary",
    # lodging
    "hotel": "tourism=hotel",
    "lodging": "tourism=guest_house",
    "bed_and_breakfast": "tourism=guest_house",
    "inn": "tourism=guest_house",
    "campground": "tourism=camp_site",
    "rv_park": "tourism=camp_site",
    # services and public places
    "police_station": "amenity=police",
    "fire_station": "amenity=fire_station",
    "bank_or_credit_union": "amenity=bank",
    "real_estate_service": "office=estate_agent",
    "attorney_or_law_firm": "office=lawyer",
    "government_office": "office=government",
    "courthouse": "amenity=courthouse",
    "embassy": "amenity=embassy",
    "library": "amenity=library",
    "place_of_learning": "amenity=school",
    "elementary_school": "amenity=school",
    "middle_school": "amenity=school",
    "high_school": "amenity=school",
    "preschool": "amenity=kindergarten",
    "college_university": "amenity=university",
    "christian_place_of_worship": "amenity=place_of_worship",
    "jewish_place_of_worship": "amenity=place_of_worship",
    "muslim_place_of_worship": "amenity=place_of_worship",
    "buddhist_place_of_worship": "amenity=place_of_worship",
    "hindu_place_of_worship": "amenity=place_of_worship",
    "gym": "leisure=fitness_centre",
    "park": "leisure=park",
    "public_plaza": "leisure=park",
    "stadium_arena": "leisure=stadium",
    "movie_theater": "amenity=cinema",
    "theatre_venue": "amenity=theatre",
    "museum": "tourism=museum",
    "zoo": "tourism=zoo",
    "monument": "historic=monument",
    "airport": "aeroway=aerodrome",
    "train_station": "railway=station",
}

# A finer taxonomy.primary that says something else than its basic_category.
PRIMARY = {
    "automotive_repair": "shop=car_repair",
    "auto_body_shop": "shop=car_repair",
    "oil_change_station": "shop=car_repair",
    "tire_dealer_and_repair": "shop=tyres",
    "tire_shop": "shop=tyres",
    "car_wash": "amenity=car_wash",
    "auto_detailing": "amenity=car_wash",
    "motorcycle_repair": "shop=motorcycle_repair",
    "motorcycle_dealer": "shop=motorcycle",
    "bike_repair_maintenance": "shop=bicycle",
    "bike_store": "shop=bicycle",
    "car_rental_service": "amenity=car_rental",
    "pub": "amenity=pub",
    "ice_cream_shop": "amenity=ice_cream",
    "gelato_shop": "amenity=ice_cream",
    "bakery": "shop=bakery",
    "grocery_store": "shop=supermarket",
    "butcher_shop": "shop=butcher",
    "liquor_store": "shop=alcohol",
    "health_food_store": "shop=health_food",
    "hardware_store": "shop=hardware",
    "furniture_store": "shop=furniture",
    "drugstore": "shop=chemist",
    "motel": "tourism=motel",
    "hostel": "tourism=hostel",
    "cabin": "tourism=chalet",
    "cottage": "tourism=chalet",
    "key_and_locksmith": "shop=locksmith",
    "post_office": "amenity=post_office",
    "eyewear_store": "shop=optician",
    "jewelry_store": "shop=jewelry",
    "shoe_store": "shop=shoes",
}

# Never fuel: OpenStreetMap already has the stations and a wrong one can strand a rider.
FUEL = {"gas_station", "fueling_station", "ev_charging_station", "truck_gas_station"}

DROP = {
    # no door to ride to
    "media_service", "radio_station", "television_station", "political_organization",
    "home_service", "food_service", "atm",
    # mostly apartment blocks
    "historic_site",
    # photo tags: many are pinned on the nearest town, far from the thing itself
    "lake", "mountain", "river", "national_park",
    # too vague or too few to judge
    "waterfall", "forest", "land_feature", "geographic_entities", "animal_attraction", "canal",
}
# Online-only or visit-at-your-home trades inside otherwise useful categories.
DROP_PRIMARY = {
    "software_development", "web_designer", "graphic_designer", "internet_marketing_service",
    "marketing_agency", "advertising_agency", "luggage_storage",
}

# A grocery_store whose name says it is something smaller or more specific.
_GROCERY = (
    (r"\w*kiosco|almacen|despensa|mini ?market|mini ?mercado|mercadito|mini ?shop|polirrubro|polirubro", "shop=convenience"),
    (r"carniceria|polleria", "shop=butcher"),
    (r"verduleria|verduras?|frutas?", "shop=greengrocer"),
    (r"fiambreria", "shop=deli"),
    (r"panaderia|pasteleria", "shop=bakery"),
    (r"heladeria\w*", "amenity=ice_cream"),
    (r"dietetica", "shop=health_food"),
    (r"rotiseria", "amenity=fast_food"),
)

# Categories where "gomería" in the name outranks what Overture says.
_WHEELS = {"automotive_service", "vehicle_service", "vehicle_parts_store", "technical_service"}


def _fold(s):
    """Lower case without accents, so one pattern matches every spelling."""
    s = unicodedata.normalize("NFKD", s or "")
    return "".join(c for c in s if not unicodedata.combining(c)).casefold().strip()


def _has(name, words):
    return re.search(r"\b(?:%s)\b" % words, name) is not None


def _health(name):
    # Overture's "hospital" is mostly private practices; only the name tells a real one apart.
    if _has(name, r"veterinari\w*"):
        return "amenity=veterinary"
    if _has(name, "farmacia|optica|ortopedia|cooperadora|comision|fundacion|asociacion|obra social|"
                  r"plan de salud|banco de sangre") or "plandesalud" in name:
        return "overture=hospital"
    if _has(name, "hospital|sanatorio|sanatorium"):
        return "amenity=hospital"
    if _has(name, "clinica dental|clinica odontologica"):
        return "amenity=dentist"
    if _has(name, "clinica|policlinic[ao]|clinic"):
        return "amenity=clinic"
    return "amenity=doctors"


def _police(name):
    # Officers' clubs, unions and private guards are filed as police stations too.
    if _has(name, "comisaria|policia|policial") and not _has(
            name, "circulo|club|mutual|sindicato|obra social|privada|retirados|suboficiales|caja|escuela|"
            "instituto|antecedentes"):
        return "amenity=police"
    return "overture=police_station"


def osm_category(place):
    """OSM-like "key=value" for the place, or None to drop it."""
    basic = place.get("basic_category")
    tax = place.get("taxonomy") or {}
    primary = tax.get("primary")
    kinds = {basic, primary, *(tax.get("hierarchy") or [])}
    if not basic or kinds & FUEL:
        return None
    name = _fold(place.get("name"))
    # a station filed as a cafe or a shop is still a promise of fuel
    if _has(name, "estacion(?:es)? de servicios?") and not _has(name, "frente|al lado"):
        return None
    if primary == "key_and_locksmith":  # the one home service a stranded rider looks for
        return PRIMARY[primary]
    if basic == "private_lodging":  # mostly listing titles for flats; cabins are real places
        return "tourism=chalet" if _has(name, "cabanas?") else None
    if basic in DROP or basic.startswith("b2b_") or primary in DROP_PRIMARY:
        return None

    if basic in _WHEELS and _has(name, r"gomeri\w*|gomero|neumaticos?"):
        return "shop=tyres"
    if basic == "hospital":
        return _health(name)
    if basic == "police_station":
        return _police(name)
    if primary == "automotive_repair" and _has(name, "motos?"):
        return "shop=motorcycle_repair"
    if primary == "grocery_store" and not _has(name, r"super\w*"):
        for words, value in _GROCERY:
            if _has(name, words):
                return value
    if basic == "vehicle_parts_store" and _has(name, r"motos?|motopartes|motorepuestos?|motorcycles?"):
        return "shop=motorcycle"
    if basic in ("sport_league", "sport_team") and _has(name, "liga|torneo"):
        return None  # the competition, not a club
    if basic in ("resort", "inn") and _has(name, "hotel|hosteria"):
        return "tourism=hotel"
    if basic == "fire_station" and not _has(name, "bomberos|cuartel|fire"):
        return "overture=fire_station"

    if basic in ("hotel", "lodging"):
        if _has(name, "hostel"):
            return "tourism=hostel"
        if _has(name, r"camping"):
            return "tourism=camp_site"
        if _has(name, "cabanas?") and not _has(name, "hotel"):
            return "tourism=chalet"
        if basic == "lodging" and _has(name, "hotel|hosteria"):
            return "tourism=hotel"
    if basic in ("campground", "rv_park") and not _has(name, r"camping|camp|acamp\w*|agreste"):
        return "overture=" + basic
    if basic == "shopping_mall" and not _has(name, "shopping|galerias?|gallery|paseo|mall|centro comercial"):
        return "overture=shopping_mall"
    if primary == "bank_or_credit_union" and not _has(name, "banco"):
        return "overture=bank_or_credit_union"
    if primary == "credit_union":
        return "overture=bank_or_credit_union"
    if basic in ("travel_and_transportation", "public_transit_facility_or_service"):
        if re.match(r"(?:parada|linea|colectivo)\b", name):  # bus stops, not places
            return None
        if _has(name, "terminal") and primary == "bus_station":
            return "amenity=bus_station"

    return PRIMARY.get(primary) or CATEGORY.get(basic) or "overture=" + basic


# Whole names (folded, punctuation turned into spaces) that name nothing.
_PLACEHOLDERS = {
    "sin uso", "sin nombre", "no name", "n a", "na", "none", "null", "undefined", "cerrado",
    "cerrado definitivamente", "cerrado permanentemente", "clausurado", "test", "testing",
    "prueba", "asdf", "xxx", "casa", "mi casa", "home", "departamento", "depto", "dpto", "edificio",
    "local", "negocio", "comercio", "oficina", "consultorio", "consultorios", "quirofano",
    "estacion de servicio", "argentina", "buenos aires", "capital federal", "caba",
    "ciudad autonoma de buenos aires",
}
_STREET = r"(?:av|avda|avenida|calle|pasaje|pje|bv|boulevard|diagonal)\b\.?"
_JUNK = [re.compile(p) for p in (
    r"^(?:https?://|www\.)\S+$",
    r"^[\w.+-]+@[\w-]+(?:\.[\w-]+)+$",
    # bare street address: a street word plus a number, or a corner
    r"^" + _STREET + r"\s*(?:[\w.'-]+\s+){0,5}?(?:n[°ro.]*\s*)?\d+$",
    r"^(?:av|avda|avenida)\b\.?\s+[\w. ]+? y [\w. ]+$",
    # notices: closed, for sale, for rent
    r"\b(?:cerrado (?:definitivamente|permanentemente)|fuera de servicio)\b",
    r"[(\[-]\s*cerrado\W*$",
    r"\bse (?:vende|alquila)\b|\bdueno (?:vende|alquila)\b|\ben venta\W*$",
    r"^(?:departamento|depto|dpto|casa|local|terreno|ph)\b\.? (?:en )?(?:venta|alquiler)\b",
    r"^alquiler temporari[oa]\b",
)]


def is_junk_name(name):
    """True when the text is not the name of a place."""
    folded = _fold(name)
    letters = sum(c.isalpha() for c in folded)
    digits = re.sub(r"\D", "", folded)
    if not letters:
        # a year is a common bar name ("1810"); other bare numbers or symbols are not
        return not re.fullmatch(r"(?:1[6-9]|20)\d\d", folded)
    if letters + len(digits) < 2:
        return True
    words = " ".join(re.sub(r"[\W_]+", " ", folded).split())
    if words in _PLACEHOLDERS:
        return True
    if len(digits) >= 7 and re.fullmatch(r"(?:tel|telefono|cel|celular|whatsapp|wsp|wpp|tfno)?[\W\d]+", folded):
        return True
    return any(p.search(folded) for p in _JUNK)


def source_ok(place):
    """True when the record itself can be trusted, whatever its name and category."""
    if any("foursquare" in (s or "").casefold() for s in place.get("sources") or []):
        return False
    if (place.get("confidence") or 0) < MIN_CONFIDENCE:
        return False
    if place.get("operating_status") not in (None, "", "open"):
        return False
    addresses = place.get("addresses") or [{}]
    return (addresses[0] or {}).get("country") in (None, "", "AR")
