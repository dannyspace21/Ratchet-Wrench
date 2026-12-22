// ManualSpecs.kt — find specs in an owner's manual's text, ON THE PHONE.
//
// A line-for-line port of the server's reader (server/app/manual_specs.py),
// so the phone reads a manual without the computer.  Both must give exactly
// the same result for every case in catalog/manual_tests.json (checked by
// ManualReaderTest here and test_manual_links.py on the server).
//
// Rules: nothing is guessed — a value is only proposed when the manual's own
// text has it next to the right words; every candidate keeps the page and the
// line it was found on; the owner approves each one before it's saved.
package com.ratchetwrench.app.domain

data class ManualFound(val value: String, val page: Int, val snippet: String)
data class ManualSpecResult(val key: String, val label: String, val options: List<ManualFound>)

object ManualSpecs {
    // Python's re works on Unicode (\d, \w, \s, \b); uRegex() makes Java's the same (and works on Android, which rejects the (?U) flag).
    private fun re(p: String, ignoreCase: Boolean = true) =
        if (ignoreCase) uRegex("$p", true) else uRegex("$p")

    private const val QTY = """\d{1,3}(?:[.,]\d{1,2})?\s*(?:L|liters?|litres?|US\s*qt\.?|qt\.?|quarts?|gal\.?|gallons?|US\s*gal\.?|Imp\.?\s*qt\.?)\b"""
    private val QTY_RE = re(QTY + """(?:\s*\([^)]{0,40}\))?""")
    private val ENGINE_AFTER_RE = re("""\s*(?:/\s*\d|EcoBoost|Duratec|engine|turbo|TFSI|TSI|TDI|GDI|hybrid|FHEV|PHEV|HEV|V\d|I\d|\d-cyl|all-wheel|front-wheel|rear-wheel|four-wheel|AWD|FWD|RWD|4WD|4x4)""")
    private val VISC_RE = re("""\b(?:SAE\s*)?(0W|5W|10W|15W|20W)\s*-?\s*(\d{2})\b""")
    private val OIL_STD_RE = re("""\b(API\s+S[A-Z](?:\s*(?:/|,|or)\s*S[A-Z])?|ILSAC\s+GF-?\d[A-Z]?|ACEA\s+[A-C]\d(?:/[A-C]\d)?)\b""")
    private val BRAKE_RE = re("""\bDOT[\s-]?(3|4|5\.1|5)\b(\s*LV\b)?|\bSAE\s?J1703\b|\bFMVSS\s*(?:No\.?\s*)?116\b""")
    private val FL_COOLANT_RE = re("""\bFL-?(\d{2})\b""", false)  // Mazda's "FL-22"
    // Which engine (and region) an oil grade / capacity is for: "SKYACTIV-G 2.5T", "2.0L EcoBoost", "2.5L 4-cylinder".  Only the manual's own words.
    private val ENGINE_LABEL_RE = re("""SKYACTIV-[GDX]\s?\d\.\d(?!\d)(?:T\b)?|\b\d\.\d\s?L\s+(?:EcoBoost|Turbo|V6|V8|I4|I-4|Hybrid|Diesel|4-cylinder|6-cylinder)\b""")
    private val REGION_RE = re("""(?:Except\s+)?U\.S\.A\.(?:\s*,\s*(?:and\s+)?Canada)?|\bCanada\b|\bMexico\b""")
    private val ENGINE_DEPENDENT = setOf("oil_type", "oil_capacity")

    /** The engine (with its region heading, if one comes first) named in the few lines up to and including line [i]. */
    private fun engineLabel(lines: List<String>, i: Int): String? {
        val text = lines.subList(maxOf(0, i - 5), i + 1).joinToString(" ")
        val engines = ENGINE_LABEL_RE.findAll(text).toList()
        if (engines.isEmpty()) return null
        val last = engines.last()
        val label = last.value.replace(WS, " ")
        val region = REGION_RE.findAll(text).filter { it.range.first < last.range.first }.lastOrNull()
        return if (region != null) "$label (${region.value.replace(WS, " ")})" else label
    }

    private val ATF_RE = re("""(ATF\s?(?:WS|T-IV|Type\s?T-IV|SP-?[IV]{1,4}|DW-1|Z-1|\+4|Matic[\w -]{0,10})|Dexron[®™\w -]{0,12}|Mercon[®™\w -]{0,12}|CVT\s?Fluid[\w -]{0,15}|CVTF[\w -]{0,10}|ATF\s?(?-i:[A-Z0-9+-]{2,8})|(?-i:(?:WSS|WSD|WSE)-[A-Z0-9]{3,}-[A-Z0-9]{1,3}))""")
    private val GEAR_RE = re("""\b(\d{2}W-\d{2,3}|API\s+GL-[45]|GL-[45]|Hypoid gear oil[\w -]{0,20})\b""")
    private val PLUG_RE = re("""\b(?:(DENSO|NGK|Champion|Bosch|Motorcraft|AC\s?Delco|Autolite)\s+)?([A-Z]{1,6}\d{1,3}[A-Z0-9]{0,6}(?:-[A-Z0-9]{1,6})?)\b""", false)
    // A plug code on its own (no maker named): never a model name like RC350.
    private val PLUG_CODE_RE = re("""^[A-Z]{1,3}\d{1,2}[A-Z]{1,4}\d{0,2}(?:-[A-Z0-9]{1,4})?$""", false)
    // Cross-references "(→P. 211)" and index / contents lines "Fog light switch ........ 216": page numbers, not values.
    private val PAGE_REF_RE = re("""[\uf0ae→]?\s*\(?\s*[\uf0ae→]?\s*\bP\.\s*(?:\d\s?){1,4}\)?""", false)
    private val LEADER_RE = re("""(?:\.\s?){4,}|(?:…\s?){2,}""", false)
    private val PRESSURE_NOISE_RE = re("""\b(add|below|between|under(?=\s+\d)|less\s+than|lower\s+than|above|exceed\w*|maximum|max\.?|increase|reduce|at\s+least)\b""")
    private val NUMBER_UNIT_RE = re("""\d[\d,.]{2,6}\s*(?:kg|lb)s?\b""")
    private val WEIGHT_WARNING_RE = re("""\b(over|exceed\w*|more\s+than|less\s+than|above|below|up\s+to|at\s+least)\b""")
    private val WEIGHT_DEFINITION_RE = re("""^\s*(?:\(?[\d,]+\s*(?:lb|lbs|kg)\.?\)?\s*)*(?:or\s+(?:less|more|greater|lower|under|over)|and\s+(?:less|under|over))""")
    private val MOTORCRAFT_PLUG_RE = re("""\b(SP-\d{2,4}(?:-[A-Z0-9]{1,3})?)\b""", false)
    private val FORD_WIPER_RE = re("""\b([A-Z]{2}-\d{3,4}-[A-Z])\b\s*\(\s*(driver|passenger)(?:['’]?s)?\s*side\s*\)""")
    private val FORD_BATTERY_RE = re("""\bBAG[M]?-(\d{2})(H\d)?[A-Z]?\d?-(\d{3})\b""", false)
    private val FILTER_PART_RE = re("""\b([A-Z]{2}-\d{3,4}(?:-[A-Z0-9]{1,3})?)\b""", false)
    private val TORQUE_RE = re("""\b(\d{2,3})\s*(?:f\s?t[\s·•.\-]{0,3}lbf?|lbf?[\s·•.\-]{0,3}ft)\b|\b(\d{2,3})\s*N\s?[·•.]?\s?m\b""")
    private val INCH_RE = re("""(\d{1,2}(?:\.\d)?)\s*(?:in\.?(?![a-z])|inch(?:es)?\b|")""")
    private val LONG_INCH_RE = re("""(\d{2,3}(?:\.\d)?)\s*(?:in\.?(?![a-z])|inch(?:es)?\b|")""")
    private val MM_RE = re("""(\d{3,4})\s*mm\b""")
    private val PSI_RE = re("""(\d{2})\s*psi\b""")
    private val KPA_RE = re("""(\d{3})\s*kPa\b""")
    private val BATTERY_RE = re("""\bgroup\s*(?:size\s*)?(?:no\.?\s*)?[:#]?\s*(\d{2,3}[A-Z]{0,2}|H\d|LN\d)\b|\b(\d{2,3}[A-H]\d{2}[LR]?(?:\(S\))?)\b|\b(LN\d|H\d{1,2}|T\d[A-Z]?)\b(?=[^a-z]*(?:AGM|battery|$))""")
    private val PART_NO_RE = re("""\b([A-Z0-9]{2,6}-[A-Z0-9]{3,6}(?:-[A-Z0-9]{1,5})?)\b""", false)
    private val RIM_RE = re("""\b(\d{2}(?:\.\d)?\s*[x×]\s*\d{1,2}(?:\.\d)?\s*J{1,2})\b|\b(\d{2})\s{1,3}(\d{1,2}(?:\.\d)?J)\b""")
    private val OCTANE_RE = re("""(?:octane(?:\s+number|\s+rating)?[^0-9]{0,25}(\d{2})|(\d{2})\s*(?:octane|AKI|RON|\(R\s*\+\s*M\)\s*/\s*2))""")
    private val CHAIN_RE = re("""\b(\d{3})(?:\s*[A-Z]{0,4}\d?)?\s*(?:[x×]\s*(\d{2,3})|[^0-9]{0,20}?(\d{2,3})\s*links)""")
    private val TEETH_RE = re("""(\d{2})\s*(?:T\b|teeth)""")
    private val SLACK_RE = re("""(\d{1,2}(?:\.\d)?\s*(?:[–-]|to)\s*\d{1,2}(?:\.\d)?\s*mm|\d{1,2}(?:\.\d)?\s*mm)""")
    private val FORK_RE = re("""\b(\d{1,2}W(?:-\d{2})?|G\s?\d{1,2}|SS-\d{1,2}|#\s?\d{1,2})\b""")
    private val SEATS_RE = re("""(\d{1,2})\s*(?:persons?|people|passengers?|occupants|seats?)\b|\bcapacity[^0-9]{0,15}(\d{1,2})\b""")
    private val BULB_RE = re("""\b(H\d{1,2}[A-Z]?|HB[1-5]|HIR[12]|D[1-8][SR]|9\d{3}(?:LL|XS|HP)?|[1-9]\d{2,3}(?:[A-Z]{1,3})?|WY?\d{1,2}W|P\d{2}(?:/\d{1,2})?W|PY\d{2}W|LED)\b""", false)
    private val REFRIGERANT_RE = re("""\b(?:R|HFO|HFC)\s?-?\s?(1234yf|134a|744)\b""")
    private val REFRIG_AMOUNT_RE = re("""(\d{3,4})\s*(?:±\s*\d{1,3}\s*)?g\b|(\d{1,2}(?:\.\d{1,2})?)\s*oz\b""")
    private val GAP_RE = re("""(\d\.\d{1,2})\s*(?:(?:[–-]|to)\s*(\d\.\d{1,2}))?\s*mm""")
    private val CCA_RE = re("""(\d{3,4})\s*(?:CCA\b|A?\s*\(?\s*CCA|cold[\s-]+cranking)""")
    private val RPM_RE = re("""(\d{1,2},?\d{3})\s*(?:±\s*(\d{2,3})\s*)?(?:r/min|rpm|min-1|min⁻¹)""")
    private val MM_SMALL_RE = re("""(\d{1,2}(?:\.\d{1,2})?(?:\s*(?:[–-]|to)\s*\d{1,2}(?:\.\d{1,2})?)?)\s*mm\b""")
    private val VALVE_RE = re("""(\d\.\d{2}(?:\s*(?:[–-]|to)\s*\d\.\d{2})?)\s*mm""")
    private val WS = re("""\s+""", false)

    private val BULB_WORDS = linkedMapOf(
        "bulb_low_beam" to """low[\s-]*beam|dipped\s+beam""",
        "bulb_high_beam" to """high[\s-]*beam|main\s+beam""",
        "bulb_fog" to """fog\s+(?:lights?|lamps?)""",
        "bulb_turn_front" to """front\s+(?:side\s+)?turn\s+signal|turn\s+signal\s+lights?\s*\(?front|front\s+direction""",
        "bulb_turn_rear" to """rear\s+(?:side\s+)?turn\s+signal|turn\s+signal\s+lights?\s*\(?rear|rear\s+direction""",
        "bulb_brake_tail" to """(?:stop|brake)\s*(?:/|and|&)\s*tail|tail\s*(?:/|and|&)\s*(?:stop|brake)|(?:stop|brake)\s+lights?|tail\s+lights?""",
        "bulb_reverse" to """back[\s-]*up\s+lights?|reverse\s+lights?|reversing\s+lights?""",
        "bulb_license" to """licen[cs]e\s+plate\s+lights?""",
    )
    private val ANY_LIGHT_RE = re(BULB_WORDS.values.joinToString("|") { "(?:$it)" } + """|\bturn\s+signal|\bside\s+marker|\binterior\b|\bdome\b|\bmap\s+light""")

    private val SIDE_RE = re("""\b(front|rear|driver(?:['’]?s)?(?:\s+side)?|passenger(?:['’]?s)?(?:\s+side)?|spare|temporary|compact|left|right)\b""")
    private val SIDE_OF = mapOf("front" to "front", "rear" to "rear", "driver" to "driver", "left" to "driver", "passenger" to "passenger",
        "right" to "passenger", "spare" to "spare", "temporary" to "spare", "compact" to "spare")

    private val SPEC_WORDS = re("""capacit|specification|fluid\s+and\s+lubricant|lubricant|maintenance\s+data""")

    /** key -> (words that must appear on the line, how to pull the value out).  Same order as the server. */
    private val RULES: LinkedHashMap<String, Pair<Regex, String>> = linkedMapOf<String, Pair<Regex, String>>().apply {
        fun r(key: String, words: String, kind: String) { put(key, re(words) to kind) }
        r("oil_type", """engine\s+oil|oil\s+(?:grade|type|viscosity|quality)|motor\s+oil|recommended\s+oil""", "oil")
        r("oil_capacity", """(?:engine\s+oil|oil\s+capacity|oil\s+change)[^.]{0,60}(?:filter|capacit|drain|refill)|with\s+(?:oil\s+)?filter|including\s+(?:the\s+)?oil\s+filter""", "qty")
        r("coolant_type", """\bcoolant\b[^.]{0,40}(?:type|use|recommend|genuine|long\s*life|antifreeze|LLC)|\bantifreeze\b""", "coolant")
        r("coolant_capacity", """(?:engine\s+)?coolant[^.]{0,40}(?:capacit|system)|cooling\s+system""", "qty")
        r("transmission_fluid_type", """(?<!manual\s)(?:automatic\s+)?transmission\s+fluid|\bATF\b|\bCVT\b\s*fluid|transaxle\s+fluid""", "atf")
        r("transmission_fluid_capacity", """(?<!manual\s)(?:automatic\s+)?transmission(?:\s+fluid)?[^.]{0,40}capacit|transaxle[^.]{0,30}capacit|\bATF\b[^.]{0,30}capacit""", "qty")
        r("brake_fluid_type", """brakes?(?:\s*(?:and|/)\s*clutch)?\s+fluid|\bbrakes?\b[^.]{0,20}\bcircuits?\b""", "brake")
        r("clutch_fluid_type", """\bclutch\s+(?:hydraulic\s+)?(?:fluid|circuits?)\b""", "brake")
        r("differential_fluid_type", """(?<!front\s)differential(?:\s+(?:gear\s+)?oil|\s+fluid)?""", "gear")
        r("fuel_capacity", """fuel\s+tank|fuel\s+capacit""", "qty")
        r("spark_plug_part", """spark\s+plug|ignition\s+system""", "plug")
        r("lug_nut_torque", """(?:lug|wheel)\s+nut[^.]{0,40}torque|torque[^.]{0,30}(?:lug|wheel)\s+nut|^wheel\s+nuts?\b""", "torque")
        r("oil_filter_part", """oil\s+filter[^.]{0,30}(?:part|no\.|number|genuine)|oil\s+filter\s*[:#]|\bengine\s+oil\s+filter\b""", "partno")
        r("air_filter_part", """(?<!cabin\s)\bair\s+filter(?:\s+element)?\b""", "filterpart")
        r("cabin_filter_part", """cabin\s+air\s+filter|cabin\s+filter|pollen\s+filter""", "filterpart")
        r("power_steering_fluid_type", """power\s+steering\s+fluid""", "atf")
        r("fork_oil_type", """fork\s+oil""", "fork")
        r("fuel_type", """\boctane\b|\bAKI\b|\(R\s*\+\s*M\)\s*/\s*2""", "octane")
        r("tire_size_front", """\btires?\b|\btyres?\b""", "tire@front")
        r("tire_size_rear", """\btires?\b|\btyres?\b""", "tire@rear")
        r("tire_size_spare", """spare|temporary\s+(?:use\s+)?tire|compact\s+spare""", "spare_tire")
        r("tire_pressure_front", """(?:tire|tyre|inflation)\s+(?:inflation\s+)?pressure|cold\s+tire""", "psi@front")
        r("tire_pressure_rear", """(?:tire|tyre|inflation)\s+(?:inflation\s+)?pressure|cold\s+tire""", "psi@rear")
        r("tire_pressure_spare", """(?:tire|tyre|inflation)\s+(?:inflation\s+)?pressure|cold\s+tire""", "psi@spare")
        r("rim_size_front", """\bwheel\s+size|\brim\s+size|\bwheel\b[^.]{0,20}\b\d{2}\s*[x×]""", "rim@front")
        r("rim_size_rear", """\bwheel\s+size|\brim\s+size|\bwheel\b[^.]{0,20}\b\d{2}\s*[x×]""", "rim@rear")
        r("battery_group", """\bbattery\b""", "battery")
        r("wiper_size_driver", """\bwiper""", "inch@driver")
        r("wiper_size_passenger", """\bwiper""", "inch@passenger")
        r("seating_capacity", """seating\s+capacity|number\s+of\s+(?:seats|occupants|passengers)""", "seats")
        r("curb_weight", """curb\s+weight|kerb\s+weight""", "lb")
        r("wheelbase", """wheel\s*base""", "length")
        r("chain_size", """drive\s+chain|\bchain\b[^.]{0,20}(?:size|type|links)""", "chain")
        r("sprocket_front", """sprocket|gear\s+ratio""", "teeth@front")
        r("sprocket_rear", """sprocket|gear\s+ratio""", "teeth@rear")
        r("chain_slack", """chain\s+(?:slack|free\s*play|play|deflection)""", "slack")
        r("manual_transmission_oil_type", """manual\s+trans(?:mission|axle)""", "gear")
        r("manual_transmission_oil_capacity", """manual\s+trans(?:mission|axle)""", "qty")
        r("front_differential_fluid_type", """front\s+differential""", "gear")
        r("transfer_case_fluid_type", """transfer\s+(?:case|unit|gear)""", "gearatf")
        r("washer_fluid_capacity", """washer\s+(?:fluid|reservoir|tank)""", "qty")
        r("ac_refrigerant", """refrigerant|air\s+condition(?:ing|er)\s+(?:system|gas)|\bA/C\b""", "refrigerant")
        r("towing_capacity", """towing\s+capacity|maximum\s+trailer|trailer\s+(?:weight|towing)""", "lb:500")
        r("payload_capacity", """payload|load\s+capacity|vehicle\s+capacity\s+weight|occupants\s+and\s+cargo|maximum\s+load""", "lb:300")
        r("battery_cca", """\bbattery\b|cold[\s-]+cranking""", "cca")
        r("spark_plug_gap", """\bgap\b""", "gap")   // only counts under a spark plug / ignition system heading (see find)
        for ((key, words) in BULB_WORDS) r(key, words, "bulb")
        for (key in listOf("fork_oil_capacity", "brake_pad_front", "brake_pad_rear")) r(key, "(?!)", "section")   // only from sectionValues()
        r("front_axle_torque", """front\s+axle""", "torque")
        r("rear_axle_torque", """rear\s+axle""", "torque")
        r("drain_bolt_torque", """drain\s+(?:bolt|plug)""", "torque")
        r("valve_clearance_intake", """valve\s+clearance""", "valve@intake")
        r("valve_clearance_exhaust", """valve\s+clearance""", "valve@exhaust")
        r("idle_speed", """idl(?:e|ing)\s+speed""", "rpm")
        r("brake_pad_wear_limit", """pad[^.]{0,30}(?:wear\s+limit|service\s+limit|minimum\s+thickness)|lining\s+(?:wear\s+)?limit""", "padmm")
        r("gvwr", """gross\s+vehicle\s+weight(?:\s+rating)?|\bG\.?V\.?W\.?R\b""", "weight")
        r("gawr_front", """(?:gross\s+axle\s+weight(?:\s+rating)?|\bG\.?A\.?W\.?R\b)[^.]{0,25}\bfront\b|\bfront\b[^.]{0,15}(?:gross\s+axle\s+weight|\bGAWR\b)""", "weight")
        r("gawr_rear", """(?:gross\s+axle\s+weight(?:\s+rating)?|\bG\.?A\.?W\.?R\b)[^.]{0,25}\brear\b|\brear\b[^.]{0,15}(?:gross\s+axle\s+weight|\bGAWR\b)""", "weight")
    }

    private val LABELS = mapOf(
        "oil_type" to "Engine oil type / viscosity", "oil_capacity" to "Engine oil capacity (with filter)",
        "coolant_type" to "Coolant type", "coolant_capacity" to "Coolant capacity",
        "transmission_fluid_type" to "Transmission fluid type", "transmission_fluid_capacity" to "Transmission fluid capacity",
        "brake_fluid_type" to "Brake fluid type", "differential_fluid_type" to "Differential fluid type",
        "fuel_capacity" to "Fuel tank capacity", "spark_plug_part" to "Spark plug part number", "lug_nut_torque" to "Lug nut torque",
        "gvwr" to "GVWR (lb)", "gawr_front" to "GAWR front (lb)", "gawr_rear" to "GAWR rear (lb)",
        "oil_filter_part" to "Oil filter part number", "air_filter_part" to "Engine air filter part number", "cabin_filter_part" to "Cabin air filter part number", "power_steering_fluid_type" to "Power steering fluid type", "fork_oil_type" to "Fork oil type",
        "fuel_type" to "Fuel (octane)", "tire_size_front" to "Tire size — front", "tire_size_rear" to "Tire size — rear", "tire_size_spare" to "Tire size — spare",
        "tire_pressure_front" to "Tire pressure — front", "tire_pressure_rear" to "Tire pressure — rear", "tire_pressure_spare" to "Tire pressure — spare",
        "rim_size_front" to "Wheel size — front", "rim_size_rear" to "Wheel size — rear", "battery_group" to "Battery group size",
        "wiper_size_driver" to "Wiper size — driver", "wiper_size_passenger" to "Wiper size — passenger", "seating_capacity" to "Seating capacity",
        "curb_weight" to "Curb weight", "wheelbase" to "Wheelbase", "chain_size" to "Drive chain size", "sprocket_front" to "Front sprocket teeth",
        "sprocket_rear" to "Rear sprocket teeth", "chain_slack" to "Chain slack",
        "manual_transmission_oil_type" to "Manual transmission oil type", "manual_transmission_oil_capacity" to "Manual transmission oil capacity",
        "front_differential_fluid_type" to "Front differential fluid type", "transfer_case_fluid_type" to "Transfer case fluid type",
        "washer_fluid_capacity" to "Washer fluid capacity", "ac_refrigerant" to "A/C refrigerant", "towing_capacity" to "Towing capacity",
        "payload_capacity" to "Payload / load capacity", "battery_cca" to "Battery CCA", "spark_plug_gap" to "Spark plug gap",
        "bulb_low_beam" to "Low beam bulb", "bulb_high_beam" to "High beam bulb", "bulb_fog" to "Fog light bulb",
        "bulb_turn_front" to "Front turn signal bulb", "bulb_turn_rear" to "Rear turn signal bulb", "bulb_brake_tail" to "Brake / tail bulb",
        "bulb_reverse" to "Reverse light bulb", "bulb_license" to "License plate bulb", "front_axle_torque" to "Front axle torque",
        "rear_axle_torque" to "Rear axle nut torque", "drain_bolt_torque" to "Oil drain bolt torque",
        "valve_clearance_intake" to "Valve clearance — intake", "valve_clearance_exhaust" to "Valve clearance — exhaust",
        "idle_speed" to "Idle speed", "brake_pad_wear_limit" to "Brake pad wear limit",
        "clutch_fluid_type" to "Clutch fluid type", "fork_oil_capacity" to "Fork oil capacity",
        "brake_pad_front" to "Brake pad material — front", "brake_pad_rear" to "Brake pad material — rear",
    )

    private val PLUG_NOT = setOf("FOR", "TYPE", "AND", "THE", "WITH", "NGK", "DENSO", "SAE", "API", "DOT", "LF", "RF", "MPH")

    private fun MatchResult.g(i: Int): String? = groups[i]?.value
    private fun squash(s: String) = WS.replace(s, " ")
    /** "Driver's side" / "drivers" / "Driver’s" -> "driver" (the key in SIDE_OF); same as the server. */
    private fun sideWord(matched: String): String {
        val first = words(matched.lowercase())[0]
        return if (first.startsWith("driver") || first.startsWith("passenger")) first.replace(Regex("""['’]?s$"""), "") else first
    }

    /** Python's str.split() (any whitespace, no empty parts). */
    private fun words(s: String) = s.split(WS).filter { it.isNotEmpty() }

    /** Pull one value of this kind out of a short piece of text (or null). */
    fun value(kind: String, text: String): String? = when (kind) {
        "qty" -> QTY_RE.findAll(text).firstOrNull { m ->
            // Not an engine size: "… Specification - 2.0L", "1.5L/2.0L EcoBoost", "2.5L Hybrid".
            !re("""[-–/]\s*$""").containsMatchIn(text.substring(0, m.range.first)) &&
                ENGINE_AFTER_RE.find(text, m.range.last + 1)?.range?.first != m.range.last + 1
        }?.let { squash(it.value).trim() }
        "oil" -> oilValues(text).firstOrNull()
        "brake" -> {
            // "DOT 3" is what's on the bottle; prefer it over the standard's name.
            val ms = BRAKE_RE.findAll(text).toList()
            ms.firstOrNull { it.g(1) != null }?.let { "DOT ${it.g(1)}" + (if (it.g(2) != null) " LV" else "") } ?: ms.firstOrNull()?.let { squash(it.value).uppercase() }
        }
        "atf" -> ATF_RE.find(text)?.let { squash(it.g(1)!!).trim(' ', '-') }
        "gear" -> {
            // Gear oil = viscosity + API GL rating when both are given ("75W-90 GL-4").
            val visc = re("""\b(\d{2}W(?:-\d{2,3})?)\b""", false).find(text)
            val gl = re("""\b(?:API\s+)?(GL-[3-5])\b""").find(text)
            if (visc != null || gl != null) listOfNotNull(visc?.g(1), gl?.g(1)?.uppercase()).filter { it.isNotEmpty() }.joinToString(" ")
            else GEAR_RE.find(text)?.let { squash(it.g(1)!!).trim() }
        }
        // A coded coolant ("Coolant: FL-22 type" in Mazda's table) is named by its code only.
        "coolant" -> FL_COOLANT_RE.find(text)?.let { "FL-${it.g(1)}" } ?: re("""((?:[A-Z][\w®™-]*\s+){0,6}(?:Long\s*Life\s*Coolant|LLC|Coolant|Antifreeze)(?:\s*\([^)]{0,30}\))?)""", false)
            .findAll(text).map { squash(it.g(1)!!).trim() }
            .firstOrNull { words(it).size >= 2 && it.lowercase() !in setOf("engine coolant", "the coolant", "coolant type") }
            ?: re("""\b(?:Antifreeze|Coolant)\s+((?:WSS|WSD|WSE)-[A-Z0-9]{3,}-[A-Z0-9]{1,3})\b""", false).find(text)?.let { "Antifreeze ${it.g(1)}" }
        "plug" -> plugValues(text).firstOrNull()
        "tire" -> StickerParser.TIRE.find(text)?.takeIf { !it.value.uppercase().startsWith("T") }?.let { StickerParser.tireString(it) }
        "spare_tire" -> StickerParser.SPARE.find(text)?.let { "T${it.g(1)}/${it.g(2)}${it.g(3)!!.uppercase()}${it.g(4)}" }
            ?: StickerParser.TIRE.find(text)?.let { StickerParser.tireString(it) }
        // Only values a recommended cold pressure can be (20–70 psi / 140–480 kPa): thresholds in warnings ("below 19 psi") are not.
        "psi" -> PSI_RE.findAll(text).firstOrNull { it.g(1)!!.toInt() in 20..70 }?.let { "${it.g(1)} psi" }
            ?: KPA_RE.findAll(text).firstOrNull { it.g(1)!!.toInt() in 140..480 }?.let { "${it.g(1)} kPa" }
        "inch" -> INCH_RE.find(text)?.let { "${it.g(1)} in" } ?: MM_RE.find(text)?.let { "${it.g(1)} mm" }
        "length" -> INCH_RE.find(text)?.takeIf { it.g(1)!!.toDouble() > 20 }?.let { "${it.g(1)} in" }
            ?: LONG_INCH_RE.find(text)?.let { "${it.g(1)} in" } ?: MM_RE.find(text)?.let { "${it.g(1)} mm" }
        "rim" -> RIM_RE.find(text)?.let { m ->
            if (m.g(2) != null) "${m.g(2)} x ${m.g(3)!!.uppercase()}"
            else m.g(1)!!.replace(WS, "").replace("×", "x").uppercase().replace("X", " x ")
        }
        "battery" -> FORD_BATTERY_RE.find(text)?.let { "Group ${it.g(1)}" + (it.g(2)?.let { h -> " ($h)" } ?: "") }
            ?: BATTERY_RE.find(text)?.let { m ->
                val v = (1..3).firstNotNullOf { m.g(it) }
                if (m.g(1) != null) "Group ${v.uppercase()}" else v.uppercase()
            }
        "filterpart" -> FILTER_PART_RE.find(text)?.g(1)
        "partno" -> PART_NO_RE.findAll(text.uppercase()).map { it.g(1)!! }
            .firstOrNull { p -> p.any { it.isDigit() } && !re("""\d{1,2}W-\d{2}""", false).matches(p) }
        "fork" -> FORK_RE.find(text)?.let { it.g(1)!!.replace(WS, "").uppercase() }
        "octane" -> OCTANE_RE.find(text)?.let { m -> (m.g(1) ?: m.g(2))!!.takeIf { it.toInt() in 80..100 }?.let { "$it octane" } }
        "seats" -> SEATS_RE.find(text)?.let { m -> (m.g(1) ?: m.g(2))?.takeIf { it.toInt() in 1..15 } }
        "chain" -> CHAIN_RE.find(text)?.let { "${it.g(1)} x ${it.g(2) ?: it.g(3)}" }
        "teeth" -> TEETH_RE.find(text)?.g(1)
        "slack" -> SLACK_RE.find(text)?.let { squash(it.g(1)!!) }
        "gearatf" -> value("gear", text) ?: value("atf", text)
        // "LED" only when it's the light's own entry ("Interior light  LED"), not a remark ("the LED headlight system…").
        "bulb" -> BULB_RE.find(text)?.let { m ->
            if (m.g(1) == "LED" && text.substring(0, m.range.first).trim(' ', ':', '-', '–', '.', '(', ')').isNotEmpty()) null else m.g(1)!!.uppercase()
        }
        "refrigerant" -> REFRIGERANT_RE.find(text)?.let { m ->
            var v = "R-" + m.g(1)!!.lowercase()
            val a = REFRIG_AMOUNT_RE.find(text.substring(m.range.last + 1)) ?: REFRIG_AMOUNT_RE.find(text)
            if (a != null) v += if (a.g(1) != null) ", ${a.g(1)} g" else ", ${a.g(2)} oz"
            v
        }
        "gap" -> gapValues(text).firstOrNull()
        "cca" -> FORD_BATTERY_RE.find(text)?.let { "${it.g(3)} CCA" } ?: CCA_RE.find(text)?.let { "${it.g(1)} CCA" }
        "rpm" -> RPM_RE.find(text)?.let { m ->
            val n = m.g(1)!!.replace(",", "")
            if (m.g(2) != null) "$n ± ${m.g(2)} rpm" else "$n rpm"
        }
        "padmm" -> MM_SMALL_RE.find(text)?.let { squash(it.g(1)!!) + " mm" }
        "valve" -> VALVE_RE.find(text)?.let { re("""\s*(?:[–-]|to)\s*""").replace(it.g(1)!!, "–") + " mm" }
        "lb", "lb:300", "lb:500" -> value("weight", text)?.let { v ->
            // "Normal occupant weight 150 lb" is not a payload; 300 lb / 500 lb is the least a car or trailer rating can be.
            if (kind != "lb" && v.toInt() < kind.substringAfter(":").toInt()) null else "$v lb"
        }
        // In lb, like the door sticker ("5,000 lb (2,268 kg)" -> "5000").
        "weight" -> StickerParser.weight(text.uppercase())?.let { w ->
            // "GVWR of 10,000 lb. or less" is a definition, not this vehicle's rating.
            val m = re(Regex.escape(w.take(1)) + """[\d,]*\s*lb""").find(text)
            val after = if (m != null) text.substring(m.range.last + 1) else ""
            if (WEIGHT_DEFINITION_RE.containsMatchIn(after.trimStart('.', ' '))) null else w
        }
        "torque" -> {
            val ms = TORQUE_RE.findAll(text).toList()
            // ft-lb first (the app's unit), N·m if that's all there is
            ms.firstOrNull { it.g(1) != null }?.let { "${it.g(1)} ft-lb" } ?: ms.firstOrNull()?.let { "${it.g(2)} N·m" }
        }
        else -> null
    }

    /** Some PDFs (Toyota's) give headings with the letters spaced out: "Ti r e  s i z e" -> "Tire  size".  Same as the server. */
    fun unkern(line: String): String {
        val out = StringBuilder()
        var last = 0
        val parts = mutableListOf<String>()
        for (m in re("""\s{2,}""", false).findAll(line)) { parts += line.substring(last, m.range.first); parts += m.value; last = m.range.last + 1 }
        parts += line.substring(last)
        val letters = re("""[A-Za-z]{1,2}""", false)
        for (part in parts) {
            if (part.length >= 2 && part.all { it.isWhitespace() }) { out.append(part); continue }
            val toks = part.split(" ")
            val res = mutableListOf<String>()
            var i = 0
            while (i < toks.size) {
                var j = i
                while (j < toks.size && letters.matches(toks[j])) j++
                val run = toks.subList(i, j)
                if (run.size >= 3 && run.count { it.length == 1 } >= 2) { res += run.joinToString(""); i = j } else { res += toks[i]; i++ }
            }
            out.append(res.joinToString(" "))
        }
        return out.toString()
    }

    /** Spark plug part numbers: a maker's name before the code, or a code that looks like a plug code on its own. */
    private fun plugValues(text: String): List<String> {
        val out = MOTORCRAFT_PLUG_RE.findAll(text).map { it.g(1)!! }.toMutableList()
        for (m in PLUG_RE.findAll(text)) {
            val part = m.g(2)!!
            if (part in PLUG_NOT || !part.any { it.isDigit() } || !re("[A-Z]", false).containsMatchIn(part) || part.length < 4) continue
            if (m.g(1) == null && !PLUG_CODE_RE.containsMatchIn(part)) continue
            val v = ((m.g(1)?.replace(" ", "")?.uppercase() ?: "") + " " + part).trim()
            if (v !in out) out += v
        }
        return out
    }

    private fun gapValues(text: String): List<String> {
        val out = mutableListOf<String>()
        for (m in GAP_RE.findAll(text)) {
            val v = if (m.g(2) != null) "${m.g(1)}–${m.g(2)} mm" else "${m.g(1)} mm"
            if (v !in out) out += v
        }
        return out
    }

    /** Every oil grade on the line, with the oil standard next to the first one. */
    private fun oilValues(text: String): List<String> {
        val out = mutableListOf<String>()
        val std = OIL_STD_RE.find(text)
        VISC_RE.findAll(text).forEachIndexed { n, m ->
            var v = "${m.g(1)!!.uppercase()}-${m.g(2)}"
            if (n == 0 && std != null) v += " (" + squash(std.g(1)!!) + ")"
            if (v !in out) out += v
        }
        return out
    }

    /** The part of the text for one side ("Front 33 psi  Rear 35 psi" -> rear: "Rear 35 psi");
     *  whole = true when the text names no side; null if it names other sides only. */
    private class Seg(val text: String, val whole: Boolean)

    private fun sideSegment(text: String, side: String): Seg? {
        val hits = SIDE_RE.findAll(text).toList()
        if (hits.isEmpty()) return Seg(text, true)
        for ((n, m) in hits.withIndex()) {
            if (SIDE_OF[sideWord(m.g(1)!!)] == side) {
                val end = if (n + 1 < hits.size) hits[n + 1].range.first else text.length
                val seg = text.substring(m.range.last + 1, end)
                // "Front and rear 35 psi": the value comes after the second word.
                if (n + 1 < hits.size && seg.trim(' ', ',', '/', '&', ':').lowercase() !in setOf("", "and")) return Seg(seg, false)
                return Seg(text.substring(m.range.last + 1), false)
            }
        }
        return null
    }

    private fun values(kind: String, line: String, window: String): List<String> {
        if (kind.startsWith("valve@")) {
            val intake = kind.substringAfter("@") == "intake"
            val mine = re(if (intake) """\b(intake|inlet|IN)\b""" else """\b(exhaust|EX)\b""", false)
            val other = re(if (intake) """\b(exhaust|EX)\b""" else """\b(intake|inlet|IN)\b""", false)
            for (text in listOf(line, window)) {
                val m = mine.find(text) ?: continue
                val rest = text.substring(m.range.last + 1)
                val o = other.find(rest)
                value("valve", if (o != null) rest.substring(0, o.range.first) else rest)?.let { return listOf(it) }
            }
            return emptyList()
        }
        if (kind == "plug") return plugValues(line).ifEmpty { plugValues(window).take(1) }
        if (kind == "gap") return gapValues(line).ifEmpty { gapValues(window).take(1) }
        if ("@" in kind) {
            val base = kind.substringBefore("@"); val side = kind.substringAfter("@")
            var line2 = line; var window2 = window
            if (base == "inch") {
                // Some manuals (Ford's) give the blade's part number, with the side after it.
                FORD_WIPER_RE.findAll(window).firstOrNull { it.g(2)!!.lowercase() == side }?.let { return listOf(it.g(1)!!.uppercase()) }
            }
            if (base == "psi") {
                // Never read past a warning word: "…inflation pressure is below 19 psi" isn't the recommended pressure.
                PRESSURE_NOISE_RE.find(window)?.let { window2 = window.substring(0, it.range.first) }
            }
            if (base in setOf("tire", "rim") && side in setOf("front", "rear")) {
                line2 = SPARE_ITEM_RE.replace(line, ""); window2 = SPARE_ITEM_RE.replace(window2, "")  // the spare's size isn't the front/rear tire's
            }
            for (text in listOf(line2, window2)) {
                val seg = sideSegment(text, side) ?: continue
                if (seg.whole && side in setOf("driver", "passenger")) continue  // no side named: can't tell driver from passenger
                if (seg.whole && SIDE_RE.find(text) == null && side == "spare") continue
                if (seg.whole && "spare" in text.lowercase() && side in setOf("front", "rear")) continue
                value(base, seg.text)?.let { return listOf(it) }
            }
            return emptyList()
        }
        if (kind == "oil") return oilValues(line).ifEmpty { oilValues(window).take(1) }
        return listOfNotNull(value(kind, line) ?: value(kind, window))
    }

    /** Python's str.splitlines(). */
    private fun splitLines(text: String) = text.split(Regex("\r\n|[\n\r\u000B\u000C\u001C\u001D\u001E\u0085  ]")).let {
        if (it.isNotEmpty() && it.last().isEmpty()) it.dropLast(1) else it
    }

    // Rules whose heading is a few lines above the value: how many lines above to look.
    private val SECTION_LINES = mapOf("tire_pressure_front" to 5, "tire_pressure_rear" to 5, "tire_pressure_spare" to 5, "tire_size_front" to 2,
        "tire_size_rear" to 2, "spark_plug_part" to 4, "spark_plug_gap" to 4, "rim_size_front" to 2, "rim_size_rear" to 2)
    private val PLUG_SECTION_RE = re("""spark\s+plug|ignition\s+system""")
    private val SPARE_ITEM_RE = re(""",?\s*[^,;]*\((?:spare|temporary)[^)]*\)""")   // "…, T155/70D17 110M (spare)"

    /** GVWR / GAWR: the number must follow the label directly ("Do not exceed the GVWR… If the gross trailer weight is over 2000 lb" isn't a rating). */
    private fun weightBelongsToLabel(words: Regex, line: String, window: String): Boolean {
        for (text in listOf(line, window)) {
            val m = words.find(text) ?: continue
            val n = NUMBER_UNIT_RE.find(text, m.range.last + 1) ?: continue
            if (!WEIGHT_WARNING_RE.containsMatchIn(text.substring(m.range.last + 1, n.range.first))) return true
        }
        return false
    }

    // Motorcycle manuals (Ducati's) that print their data as a "fuel, lubricants and other fluids" table with bare litres in the
    // last column, and as a list with the label on one line and the value on the next.  Same patterns as the server.
    private const val FLUID_TABLE_LINES = 14
    private val FLUID_TABLE_RE = re("""\blubricants?\b.*\b(?:dm\s?[3³]|lit(?:re|er)s?)""")
    private val LAST_NUMBER_RE = re("""\s(\d{1,2}(?:[.,]\d{1,2})?)$""", false)
    private val FUEL_ROW_RE = re("""^fuel\s+tank\b""")
    private val SUMP_ROW_RE = re("""^(?:oil\s+)?sump\s+and\s+(?:oil\s+)?filter\b""")
    private val FORK_ROW_RE = re("""^front\s+forks?\s+(?=\S)""")
    private val FORK_AMOUNT_RE = re("""\s(\d{2,4}(?:\s?±\s?\d{1,2}(?:[.,]\d)?)?)\s?(cm\s?[3³]|cc|ml)(?![A-Za-z0-9])|\s(0[.,]\d{2,3})(?=\s*\()""")
    private val PER_LEG_RE = re("""\b(?:per|each|for)\s+(?:each\s+)?leg\b""")
    private val SIDE_HEADING_RE = re("""^(front|rear)(?:\s+brakes?)?\s*:?$""")
    private val FRICTION_RE = re("""^friction\s+material\s*:\s*(.*)$""")
    private val PAD_NAME_RE = re("""^(?=.*[A-Za-z]{2})(?=.*\d)[A-Za-z0-9/ .+-]{4,40}$""", false)
    private val PAD_LIMIT_RE = re("""friction\s+material\b[^.]{0,60}\bpads?\b[^.]{0,40}?(?:at\s+least|about)\s+(\d(?:\.\d)?)\s*mm\b""")
    private val CHAIN_BLOCK_RE = re("""\bchain\s*:?\s+(?:make\s*:\s*([A-Z]{2,10})\b\.?\s*)?type\s*:\s*(\d{3}(?:\s?[A-Z][A-Z0-9]{0,5})?)\b.{0,60}?\blinks\s*:\s*(\d{2,3})(?:\s*\+\s*(\d)\b)?""")
    private val FINAL_RATIO_RE = re("""(?:final\s+drive\s+ratio|front\s*/\s*rear\s+sprocket\s+ratio)\s*:\s*(\d{2})\s*/\s*(\d{2})\b""")
    private val CHAIN_TENSION_RE = re("""\btension\w*\s+(?:of\s+)?(?:the\s+)?(?:drive\s+)?chain\b|\bchain\s+tension""")
    private val CHAIN_DISTANCE_RE = re("""\bdistance\s+(?:should|must)\s+be\s+(?:within\s+|between\s+)?(\d{1,2})\s*(?:to|and|[–÷-])\s*(\d{1,2})\s*mm\b""")

    /** (key, value) pairs that start on line [i] and need more than one line, or the table they're in, to read. */
    private fun sectionValues(lines: List<String>, i: Int): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        val line = lines[i]
        fun join(n: Int) = lines.subList(i, minOf(i + n, lines.size)).joinToString(" ")
        val after = join(3)

        if (lines.subList(maxOf(0, i - FLUID_TABLE_LINES), i).any { FLUID_TABLE_RE.containsMatchIn(it) }) {
            for ((key, row) in listOf("fuel_capacity" to FUEL_ROW_RE, "oil_capacity" to SUMP_ROW_RE)) {
                if (row.containsMatchIn(line)) LAST_NUMBER_RE.find(line)?.let { out += key to "${it.g(1)} L" }
            }
            val forkEnd = FORK_ROW_RE.find(line)?.let { it.range.last + 1 }
            val amount = forkEnd?.let { FORK_AMOUNT_RE.find(line, it) }
            if (forkEnd != null && amount != null) {
                val oil = line.substring(forkEnd, amount.range.first).trim(' ', '-', ':')
                if (re("""[A-Za-z]{3}""").containsMatchIn(oil)) out += "fork_oil_type" to oil
                val size = if (amount.g(1) != null) {
                    val unit = amount.g(2)!!.lowercase()
                    "${amount.g(1)} ${if (unit.startsWith("cm")) "cm³" else unit}"
                } else "${amount.g(3)} L"
                out += "fork_oil_capacity" to size + (if (PER_LEG_RE.find(line, amount.range.last + 1) != null) " (per leg)" else "")
            }
        }

        FRICTION_RE.find(line)?.let { m ->
            val name = m.g(1).orEmpty().ifEmpty { lines.getOrNull(i + 1).orEmpty() }.trim(' ', '.')
            val side = lines.subList(maxOf(0, i - 25), i).asReversed().firstNotNullOfOrNull { SIDE_HEADING_RE.find(it) }?.g(1)?.lowercase()
            if (side != null && PAD_NAME_RE.containsMatchIn(name)) out += "brake_pad_$side" to name
        }
        PAD_LIMIT_RE.find(after)?.takeIf { it.range.first < line.length }?.let { out += "brake_pad_wear_limit" to "${it.g(1)} mm" }

        CHAIN_BLOCK_RE.find(join(11))?.takeIf { it.range.first < line.length }?.let { m ->
            // "107 + 1 open" is 107 links and the master link: a 108-link chain, as chains are sold.
            val links = m.g(3)!!.toInt() + (m.g(4)?.toInt() ?: 0)
            out += "chain_size" to listOfNotNull(m.g(1), m.g(2)).joinToString(" ") + " x $links"
        }
        FINAL_RATIO_RE.find(after)?.takeIf { it.range.first < line.length }?.let {
            out += "sprocket_front" to it.g(1)!!
            out += "sprocket_rear" to it.g(2)!!
        }
        CHAIN_DISTANCE_RE.find(after)?.takeIf { it.range.first < line.length }?.let { m ->
            if (lines.subList(maxOf(0, i - 10), i + 1).any { CHAIN_TENSION_RE.containsMatchIn(it) }) out += "chain_slack" to "${m.g(1)} - ${m.g(2)} mm"
        }
        return out
    }

    private class Opt(val value: String, val page: Int, var snippet: String, var score: Int, val engines: MutableList<String> = mutableListOf())

    /** Candidates for each spec found in the manual's pages, best first.  Specs not found are absent. */
    fun find(pages: List<String>, titles: List<String?>? = null): List<ManualSpecResult> {
        val found = LinkedHashMap<String, LinkedHashMap<String, Opt>>()
        fun add(key: String, v: String, pageNo: Int, lines: List<String>, i: Int, specPage: Boolean) {
            val opts = found.getOrPut(key) { LinkedHashMap() }
            val dk = v.lowercase().replace(WS, "")   // "DEXRON®II" and "DEXRON® II" are the same value
            // the line above is in the snippet: it often says which variant a table row is for ("2.0L all-wheel drive.")
            val o = opts.getOrPut(dk) { Opt(v, pageNo, lines.subList(maxOf(0, i - 1), minOf(i + 3, lines.size)).joinToString(" ").take(220), 0) }
            o.score += if (specPage) 3 else 1
            if (key in ENGINE_DEPENDENT) engineLabel(lines, i)?.let { if (it !in o.engines) o.engines += it }
        }
        pages.forEachIndexed { idx, text ->
            val pageNo = idx + 1
            if (text.isEmpty()) return@forEachIndexed
            // A topic page's title (web manuals with one topic per page) says what the table below it is about.
            val title = titles?.getOrNull(idx).orEmpty()
            val lines = splitLines(text).map { re("[ \t]+", false).replace(PAGE_REF_RE.replace(unkern(it), " "), " ").trim() }.filter { it.isNotEmpty() }
            val specPage = SPEC_WORDS.containsMatchIn(text)
            for ((i, line) in lines.withIndex()) {
                val window = lines.subList(i, minOf(i + 3, lines.size)).joinToString(" ")  // tables often put the value on the next line
                // A section heading on the line above gives context to the line below.
                val context = if (i > 0) lines[i - 1] + " " + line else line
                if (LEADER_RE.containsMatchIn(line)) continue  // a table of contents / index line: its numbers are page numbers
                for ((key, rule) in RULES) {
                    val (words, kind) = rule
                    val back = SECTION_LINES[key] ?: 1
                    var ctx = if (back > 1) lines.subList(maxOf(0, i - back), i + 1).joinToString(" ") else context
                    if (title.isNotEmpty() && i > 0) ctx = "$title $ctx"
                    if (!words.containsMatchIn(ctx)) continue
                    if (key == "spark_plug_gap" && !PLUG_SECTION_RE.containsMatchIn(ctx)) continue
                    if (kind.startsWith("psi") && PRESSURE_NOISE_RE.containsMatchIn(context)) continue  // "below 19 psi", "Add 3 psi…" aren't the recommended pressure
                    // Matched only thanks to the heading above: take the value from this line only.
                    val own = words.containsMatchIn(line)
                    // A heading only carries over if it had no value of its own.
                    if (back == 1 && !own && value(kind.substringBefore("@"), lines[i - 1]) != null) continue
                    // A line the reader can't make sense of is skipped, never an error for the whole manual.
                    val vals = runCatching {
                        when {
                            // The type and the amount can be on different lines ("Refrigerant - R-1234yf…" / "19.4 oz (0.55 kg)").
                            kind == "refrigerant" -> if (REFRIGERANT_RE.containsMatchIn(line)) listOfNotNull(value("refrigerant", lines.joinToString(" "))) else emptyList()
                            kind == "bulb" -> {
                                val m = words.find(line)
                                val seg = if (m != null) line.substring(m.range.last + 1) else line
                                val nxt = ANY_LIGHT_RE.find(seg)
                                listOfNotNull(value("bulb", if (nxt != null) seg.substring(0, nxt.range.first) else seg))
                            }
                            else -> {
                                val v = if (own) values(kind, line, window) else values(kind, line, line)
                                if (kind == "weight") v.filter { weightBelongsToLabel(words, line, window) } else v
                            }
                        }
                    }.getOrNull() ?: continue
                    for (v in vals) add(key, v, pageNo, lines, i, specPage)
                }
                for ((key, v) in runCatching { sectionValues(lines, i) }.getOrDefault(emptyList())) add(key, v, pageNo, lines, i, specPage)
            }
        }
        return RULES.keys.mapNotNull { key ->
            val opts = found[key] ?: return@mapNotNull null
            // "0W-20" and "0W-20 (ILSAC GF-5)" are the same answer: keep the one with the qualifier, and its score.
            for ((low, o) in opts.entries.toList()) {
                val longer = opts.entries.filter { it.key != low && it.key.startsWith("$low(") }.map { it.value }
                if (longer.isNotEmpty()) {
                    val top = longer.maxByOrNull { it.score }!!
                    top.score += o.score
                    top.engines += o.engines.filter { it !in top.engines }
                    opts.remove(low)
                }
            }
            val best = opts.values.sortedWith(compareBy<Opt>({ -it.score }, { it.page })).take(4)
            // An oil grade differs by engine: say which engine(s) the manual names it for.
            best.forEach { if (it.engines.isNotEmpty()) it.snippet = "${it.engines.joinToString("; ")} — ${it.snippet}" }
            ManualSpecResult(key, LABELS.getValue(key), best.map { ManualFound(it.value, it.page, it.snippet) })
        }
    }
}
