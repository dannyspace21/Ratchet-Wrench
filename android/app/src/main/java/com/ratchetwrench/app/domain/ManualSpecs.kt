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
    // Python's re works on Unicode (\d, \w, \s, \b); (?U) makes Java's the same.
    private fun re(p: String, ignoreCase: Boolean = true) =
        if (ignoreCase) Regex("(?U)$p", RegexOption.IGNORE_CASE) else Regex("(?U)$p")

    private const val QTY = """\d{1,3}(?:[.,]\d{1,2})?\s*(?:L|liters?|litres?|US\s*qt\.?|qt\.?|quarts?|gal\.?|gallons?|US\s*gal\.?|Imp\.?\s*qt\.?)\b"""
    private val QTY_RE = re(QTY + """(?:\s*\([^)]{0,40}\))?""")
    private val ENGINE_AFTER_RE = re("""\s*(?:/\s*\d|EcoBoost|Duratec|engine|turbo|TFSI|TSI|TDI|GDI|hybrid|FHEV|PHEV|HEV|V\d|I\d|\d-cyl)""")
    private val VISC_RE = re("""\b(?:SAE\s*)?(0W|5W|10W|15W|20W)\s*-?\s*(\d{2})\b""")
    private val OIL_STD_RE = re("""\b(API\s+S[A-Z](?:\s*(?:/|,|or)\s*S[A-Z])?|ILSAC\s+GF-?\d[A-Z]?|ACEA\s+[A-C]\d(?:/[A-C]\d)?)\b""")
    private val BRAKE_RE = re("""\bDOT[\s-]?(3|4|5\.1|5)\b|\bSAE\s?J1703\b|\bFMVSS\s*(?:No\.?\s*)?116\b""")
    private val ATF_RE = re("""(ATF\s?(?:WS|T-IV|Type\s?T-IV|SP-?[IV]{1,4}|DW-1|Z-1|\+4|Matic[\w -]{0,10})|Dexron[\w -]{0,12}|Mercon[\w -]{0,12}|CVT\s?Fluid[\w -]{0,15}|CVTF[\w -]{0,10}|ATF\s?[A-Z0-9+-]{2,8})""")
    private val GEAR_RE = re("""\b(\d{2}W-\d{2,3}|API\s+GL-[45]|GL-[45]|Hypoid gear oil[\w -]{0,20})\b""")
    private val PLUG_RE = re("""\b(?:(DENSO|NGK|Champion|Bosch|Motorcraft|AC Delco)\s+)?([A-Z]{1,6}\d{1,3}[A-Z0-9]{0,6}(?:-[A-Z0-9]{1,6})?)\b""", false)
    private val TORQUE_RE = re("""\b(\d{2,3})\s*(?:ft[·.\- ]?lbf?|lbf?[·.\- ]?ft|ft-lb)\b|\b(\d{2,3})\s*N[·.]?m\b""")
    private val INCH_RE = re("""(\d{1,2}(?:\.\d)?)\s*(?:in\.?(?![a-z])|inch(?:es)?\b|")""")
    private val LONG_INCH_RE = re("""(\d{2,3}(?:\.\d)?)\s*(?:in\.?(?![a-z])|inch(?:es)?\b|")""")
    private val MM_RE = re("""(\d{3,4})\s*mm\b""")
    private val PSI_RE = re("""(\d{2})\s*psi\b""")
    private val KPA_RE = re("""(\d{3})\s*kPa\b""")
    private val BATTERY_RE = re("""\bgroup\s*(?:size\s*)?(?:no\.?\s*)?[:#]?\s*(\d{2,3}[A-Z]{0,2}|H\d|LN\d)\b|\b(\d{2,3}[A-H]\d{2}[LR]?(?:\(S\))?)\b|\b(LN\d|H\d{1,2}|T\d[A-Z]?)\b(?=[^a-z]*(?:AGM|battery|$))""")
    private val PART_NO_RE = re("""\b([A-Z0-9]{3,6}-[A-Z0-9]{3,6}(?:-[A-Z0-9]{1,5})?)\b""", false)
    private val RIM_RE = re("""\b(\d{2}(?:\.\d)?\s*[x×]\s*\d{1,2}(?:\.\d)?\s*J{1,2})\b""")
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
        r("brake_fluid_type", """brakes?(?:\s*(?:and|/)\s*clutch)?\s+fluid""", "brake")
        r("differential_fluid_type", """(?<!front\s)differential(?:\s+(?:gear\s+)?oil|\s+fluid)?""", "gear")
        r("fuel_capacity", """fuel\s+tank|fuel\s+capacit""", "qty")
        r("spark_plug_part", """spark\s+plug""", "plug")
        r("lug_nut_torque", """(?:lug|wheel)\s+nut[^.]{0,40}torque|torque[^.]{0,30}(?:lug|wheel)\s+nut""", "torque")
        r("oil_filter_part", """oil\s+filter[^.]{0,30}(?:part|no\.|number|genuine)|oil\s+filter\s*[:#]""", "partno")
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
        r("towing_capacity", """towing\s+capacity|maximum\s+trailer|trailer\s+(?:weight|towing)""", "lb")
        r("payload_capacity", """payload|load\s+capacity|vehicle\s+capacity\s+weight|occupants\s+and\s+cargo|maximum\s+load""", "lb")
        r("battery_cca", """\bbattery\b|cold[\s-]+cranking""", "cca")
        r("spark_plug_gap", """plug[^.]{0,40}\bgap\b|\bgap\b[^.]{0,30}plug""", "gap")
        for ((key, words) in BULB_WORDS) r(key, words, "bulb")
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
        "oil_filter_part" to "Oil filter part number", "power_steering_fluid_type" to "Power steering fluid type", "fork_oil_type" to "Fork oil type",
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
            ms.firstOrNull { it.g(1) != null }?.let { "DOT ${it.g(1)}" } ?: ms.firstOrNull()?.let { squash(it.value).uppercase() }
        }
        "atf" -> ATF_RE.find(text)?.let { squash(it.g(1)!!).trim(' ', '-') }
        "gear" -> {
            // Gear oil = viscosity + API GL rating when both are given ("75W-90 GL-4").
            val visc = re("""\b(\d{2}W(?:-\d{2,3})?)\b""", false).find(text)
            val gl = re("""\b(?:API\s+)?(GL-[3-5])\b""").find(text)
            if (visc != null || gl != null) listOfNotNull(visc?.g(1), gl?.g(1)?.uppercase()).filter { it.isNotEmpty() }.joinToString(" ")
            else GEAR_RE.find(text)?.let { squash(it.g(1)!!).trim() }
        }
        "coolant" -> re("""((?:[A-Z][\w®™-]*\s+){0,6}(?:Long\s*Life\s*Coolant|LLC|Coolant|Antifreeze)(?:\s*\([^)]{0,30}\))?)""", false)
            .findAll(text).map { squash(it.g(1)!!).trim() }
            .firstOrNull { words(it).size >= 2 && it.lowercase() !in setOf("engine coolant", "the coolant", "coolant type") }
        "plug" -> PLUG_RE.findAll(text).firstNotNullOfOrNull { m ->
            val part = m.g(2)!!
            if (part in PLUG_NOT || !part.any { it.isDigit() } || !re("[A-Z]", false).containsMatchIn(part) || part.length < 4) null
            else if (m.g(1) != null) "${m.g(1)} $part" else part
        }
        "tire" -> StickerParser.TIRE.find(text)?.takeIf { !it.value.uppercase().startsWith("T") }?.let { StickerParser.tireString(it) }
        "spare_tire" -> StickerParser.SPARE.find(text)?.let { "T${it.g(1)}/${it.g(2)}${it.g(3)!!.uppercase()}${it.g(4)}" }
            ?: StickerParser.TIRE.find(text)?.let { StickerParser.tireString(it) }
        "psi" -> PSI_RE.find(text)?.let { "${it.g(1)} psi" } ?: KPA_RE.find(text)?.let { "${it.g(1)} kPa" }
        "inch" -> INCH_RE.find(text)?.let { "${it.g(1)} in" } ?: MM_RE.find(text)?.let { "${it.g(1)} mm" }
        "length" -> INCH_RE.find(text)?.takeIf { it.g(1)!!.toDouble() > 20 }?.let { "${it.g(1)} in" }
            ?: LONG_INCH_RE.find(text)?.let { "${it.g(1)} in" } ?: MM_RE.find(text)?.let { "${it.g(1)} mm" }
        "rim" -> RIM_RE.find(text)?.let { it.g(1)!!.replace(WS, "").replace("×", "x").uppercase().replace("X", " x ") }
        "battery" -> BATTERY_RE.find(text)?.let { m ->
            val v = (1..3).firstNotNullOf { m.g(it) }
            if (m.g(1) != null) "Group ${v.uppercase()}" else v.uppercase()
        }
        "partno" -> PART_NO_RE.findAll(text.uppercase()).map { it.g(1)!! }
            .firstOrNull { p -> p.any { it.isDigit() } && !re("""\d{1,2}W-\d{2}""", false).matches(p) }
        "fork" -> FORK_RE.find(text)?.let { it.g(1)!!.replace(WS, "").uppercase() }
        "octane" -> OCTANE_RE.find(text)?.let { m -> (m.g(1) ?: m.g(2))!!.takeIf { it.toInt() in 80..100 }?.let { "$it octane" } }
        "seats" -> SEATS_RE.find(text)?.let { m -> (m.g(1) ?: m.g(2))?.takeIf { it.toInt() in 1..15 } }
        "chain" -> CHAIN_RE.find(text)?.let { "${it.g(1)} x ${it.g(2) ?: it.g(3)}" }
        "teeth" -> TEETH_RE.find(text)?.g(1)
        "slack" -> SLACK_RE.find(text)?.let { squash(it.g(1)!!) }
        "gearatf" -> value("gear", text) ?: value("atf", text)
        "bulb" -> BULB_RE.find(text)?.g(1)?.uppercase()
        "refrigerant" -> REFRIGERANT_RE.find(text)?.let { m ->
            var v = "R-" + m.g(1)!!.lowercase()
            val a = REFRIG_AMOUNT_RE.find(text.substring(m.range.last + 1)) ?: REFRIG_AMOUNT_RE.find(text)
            if (a != null) v += if (a.g(1) != null) ", ${a.g(1)} g" else ", ${a.g(2)} oz"
            v
        }
        "gap" -> GAP_RE.find(text)?.let { if (it.g(2) != null) "${it.g(1)}–${it.g(2)} mm" else "${it.g(1)} mm" }
        "cca" -> CCA_RE.find(text)?.let { "${it.g(1)} CCA" }
        "rpm" -> RPM_RE.find(text)?.let { m ->
            val n = m.g(1)!!.replace(",", "")
            if (m.g(2) != null) "$n ± ${m.g(2)} rpm" else "$n rpm"
        }
        "padmm" -> MM_SMALL_RE.find(text)?.let { squash(it.g(1)!!) + " mm" }
        "valve" -> VALVE_RE.find(text)?.let { re("""\s*(?:[–-]|to)\s*""").replace(it.g(1)!!, "–") + " mm" }
        "lb" -> value("weight", text)?.let { "$it lb" }
        // In lb, like the door sticker ("5,000 lb (2,268 kg)" -> "5000").
        "weight" -> StickerParser.weight(text.uppercase())
        "torque" -> {
            val ms = TORQUE_RE.findAll(text).toList()
            // ft-lb first (the app's unit), N·m if that's all there is
            ms.firstOrNull { it.g(1) != null }?.let { "${it.g(1)} ft-lb" } ?: ms.firstOrNull()?.let { "${it.g(2)} N·m" }
        }
        else -> null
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
        if ("@" in kind) {
            val base = kind.substringBefore("@"); val side = kind.substringAfter("@")
            for (text in listOf(line, window)) {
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

    private class Opt(val value: String, val page: Int, val snippet: String, var score: Int)

    /** Candidates for each spec found in the manual's pages, best first.  Specs not found are absent. */
    fun find(pages: List<String>): List<ManualSpecResult> {
        val found = LinkedHashMap<String, LinkedHashMap<String, Opt>>()
        pages.forEachIndexed { idx, text ->
            val pageNo = idx + 1
            if (text.isEmpty()) return@forEachIndexed
            val lines = splitLines(text).map { re("[ \t]+", false).replace(it, " ").trim() }.filter { it.isNotEmpty() }
            val specPage = SPEC_WORDS.containsMatchIn(text)
            for ((i, line) in lines.withIndex()) {
                val window = lines.subList(i, minOf(i + 3, lines.size)).joinToString(" ")  // tables often put the value on the next line
                // A section heading on the line above gives context to the line below.
                val context = if (i > 0) lines[i - 1] + " " + line else line
                for ((key, rule) in RULES) {
                    val (words, kind) = rule
                    if (!words.containsMatchIn(context)) continue
                    // Matched only thanks to the heading above: take the value from this line only.
                    val own = words.containsMatchIn(line)
                    // A heading only carries over if it had no value of its own.
                    if (!own && value(kind.substringBefore("@"), lines[i - 1]) != null) continue
                    // A line the reader can't make sense of is skipped, never an error for the whole manual.
                    val vals = runCatching {
                        if (kind == "bulb") {
                            val m = words.find(line)
                            val seg = if (m != null) line.substring(m.range.last + 1) else line
                            val nxt = ANY_LIGHT_RE.find(seg)
                            listOfNotNull(value("bulb", if (nxt != null) seg.substring(0, nxt.range.first) else seg))
                        } else if (own) values(kind, line, window) else values(kind, line, line)
                    }.getOrNull() ?: continue
                    for (v in vals) {
                        val opts = found.getOrPut(key) { LinkedHashMap() }
                        val o = opts.getOrPut(v.lowercase()) { Opt(v, pageNo, window.take(220), 0) }
                        o.score += if (specPage) 3 else 1
                    }
                }
            }
        }
        return RULES.keys.mapNotNull { key ->
            val opts = found[key] ?: return@mapNotNull null
            val best = opts.values.sortedWith(compareBy<Opt>({ -it.score }, { it.page })).take(4)
            ManualSpecResult(key, LABELS.getValue(key), best.map { ManualFound(it.value, it.page, it.snippet) })
        }
    }
}
