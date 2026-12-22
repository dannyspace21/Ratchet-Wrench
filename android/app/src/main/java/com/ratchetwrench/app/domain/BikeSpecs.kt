// BikeSpecs.kt — the motorcycle part of the owner's-manual reader, ON THE PHONE.
//
// A line-for-line port of server/app/bike_specs.py (see there for how motorcycle manuals are laid out).  Both must
// give exactly the same result for every motorcycle case in catalog/manual_tests.json.  Change both together.
package com.ratchetwrench.app.domain

internal object BikeSpecs {
    private fun re(p: String, ignoreCase: Boolean = true) = uRegex(p, ignoreCase)

    val LABELS: LinkedHashMap<String, String> = linkedMapOf(
        "clutch_fluid_type" to "Clutch fluid type",
        "fork_oil_capacity" to "Fork oil amount (each leg)",
        "fork_oil_level" to "Fork oil level",
        "final_drive_oil_type" to "Final drive oil type (shaft drive)",
        "final_drive_oil_capacity" to "Final drive oil capacity (shaft drive)",
        "primary_oil_type" to "Primary chaincase oil type",
        "primary_oil_capacity" to "Primary chaincase oil capacity",
        "battery_type" to "Battery type",
        "tread_depth_min" to "Tire tread — minimum depth",
        "brake_pad_front" to "Brake pads — front (type / material)",
        "brake_pad_rear" to "Brake pads — rear (type / material)",
        "brake_caliper_front" to "Brake caliper — front",
        "brake_caliper_rear" to "Brake caliper — rear",
        "brake_disc_front" to "Brake disc size — front",
        "brake_disc_rear" to "Brake disc size — rear",
        "brake_disc_limit_front" to "Brake disc wear limit — front",
        "brake_disc_limit_rear" to "Brake disc wear limit — rear",
        "chain_wear_limit" to "Chain wear limit (length)",
        "chain_lube_type" to "Chain lube",
        "belt_deflection" to "Drive belt deflection",
        "clutch_lever_play" to "Clutch lever free play",
        "throttle_play" to "Throttle free play",
    )

    // --- Headings, sides and labels of the technical data ---
    private val SECTIONS = listOf(
        "brake" to re("""^(?:(front|rear)\s+)?(?:brakes?|brake\s+system|braking\s+system)$"""),
        "tire" to re("""^(?:(front|rear)\s+)?(?:tires?|tyres?)$"""),
        "wheel" to re("""^(?:(front|rear)\s+)?(?:wheels?|rims?)$"""),
        "fork" to re("""^(?:(front|rear)\s+)?(?:suspensions?|forks?)$"""),
        "drive" to re("""^(?:transmission|final\s+drive|drive\s+chain|chain|drivetrain|drive\s*train|power\s+transmission)$"""),
        "plug" to re("""^spark\s*plugs?$"""),
    )

    // --- Values ---
    private val OTHER_HEADING_RE = re("""^(?:warning|important|notes?|caution|notice|engine|frame|chassis|battery|electrical\s+system|exhaust\s+system|fuel\s+system|timing\s+system|cooling\s+system|lubrication(?:\s+system)?|performance(?:\s+data)?|weights?|dimensions|colou?r\s+schemes|fuses|lights|bulbs)$""")
    private val SIDE_LINE_RE = re("""^(front|rear)\s*:?$""")
    private val LABEL_RE = re("""^([A-Za-z][A-Za-z ,/().-]{1,45}?)\s*:\s*(.*)$""", false)
    private val UNIT_HEAD_RE = re("""(?:dm\s?3|dm³|cu\.?\s?dm|lit(?:re|er)s?)\s*(?:\(\s*lit(?:re|er)s?\s*\))?\s*$""")
    private val ROW_NUMBER_RE = re("""\s(\d{1,2}(?:[.,]\d{1,2})?)$""", false)
    private val SUMP_ROW_RE = re("""^(?:oil\s+)?sump\b|^engine\s+oil\b|^crankcase\b""")
    private val TANK_ROW_RE = re("""^fuel\s+tank\b""")
    private val CC_RE = re("""(\d{2,4}(?:[.,]\d{1,2})?(?:\s*±\s*\d{1,3}(?:[.,]\d)?)?)\s*(cm\s?3|cm³|cu\.?\s?cm|cc|ml)(?![a-z0-9])""")
    private val FORK_ROW_RE = re("""^(?:front\s+)?forks?\b(?:\s+oil)?\s*:?\s*(.*)$""")
    private val FORK_OIL_RE = re("""\bfork\s+(?:oil|fluid)\b|\boil\b[^.]{0,20}\bfork\s+leg|\bfork\s+leg\b[^.]{0,20}\boil\b|\bsuspension\s+oil\b""")
    private val FORK_SAE_RE = re("""\bSAE\s?(\d{1,2}(?:\.\d)?)(?!\s*W|\d)""")
    private val SUSPENSION_OIL_RE = re("""((?:\b[A-Z][A-Za-z]+\s+)?\b[Ss]uspension\s+[Oo]il\s+(?=[A-Z0-9-]*\d)[A-Z0-9-]{1,8})\b""", false)
    private val FORK_LEVEL_RE = re("""\bfork\b[^.]{0,30}\boil\s+level\b\D{0,60}?(\d{2,3}(?:\s*±\s*\d{1,2})?)\s*mm\b""")
    private val DOT_RE = re("""\bDOT[\s-]?(3|4|5\.1|5)\b(\s*LV\b)?""")
    private val BRAKE_CIRCUIT_RE = re("""\bbrakes?\b[^.]{0,30}\b(?:circuits?|system|fluid|reservoir)""")
    private val CLUTCH_CIRCUIT_RE = re("""\bclutch\b[^.]{0,30}\b(?:circuits?|system|fluid|reservoir)""")
    private val BIKE_TIRE_RE = re("""\b(\d{2,3})\s?/\s?(\d{2,3})\s*[-–]?\s*(ZR|R|B|VR|HR|SR|-)\s*[-–]?\s*(\d{2})(?:\s*M/C)?(?:\s*\(?\s*(\d{2}\s?[A-Z]|\(\d{2}\s?W\))\s*\)?)?(?![\d/])""", false)
    private val BIKE_RIM_RE = re("""\b(?:MT\s?)?(\d{1,2}[.,]\d{1,2})\s*(?:\"|”|in\.?)?\s*[x×]\s*(\d{2})\b|\b(\d{2})\s*(?:M/C)?\s*[x×]\s*(?:MT\s?)?(\d{1,2}[.,]\d{1,2})""")
    private val BAR_RE = re("""\b(\d[.,]\d{1,2})\s*bar\b""")
    private val PSI_RE = re("""(?<![\d.])(\d{2})(?:\.\d)?\s*(?:psi\b|lb/in)""")
    private val PRESSURE_RE = re("""\b(front|rear)\b[^.\d]{0,20}\b(?:tires?|tyres?)\s+pressure|\b(?:tires?|tyres?)\s+pressure[^.\d]{0,20}\b(front|rear)\b""")
    private val RATIO_RE = re("""\b(?:final\s+(?:drive\s+|reduction\s+|gear\s+)?ratio|secondary\s+(?:(?:reduction|transmission|drive|gear)(?:\s+(?:ratio|system))?|ratio)|rear\s+sprocket\s*/\s*front\s+sprocket)[^\d]{0,20}(?:\d\.\d{2,3}(?::1)?\s*\(?\s*)?(\d{2})\s*(?:/|:|x|×)\s*(\d{2})\b""")
    private val CHAIN_CODE_RE = re("""\b(4[12]\d|5[23]\d|630)\s?((?:[A-Z]{1,4}[A-Z0-9-]{0,6})?)(?![\w/])""", false)
    private val LINKS_RE = re("""\b(\d{2,3}(?:\s*\+\s*\d)?)\s*(?:links?|open|pitch|rollers)?\b""")
    private val PLUG_CODE_RE = re("""\b(?=[A-Z0-9-]*\d)([A-Z]{1,5}\d{1,3}[A-Z0-9]{0,7}(?:-[A-Z0-9]{1,5})?)\b""", false)
    private val BATTERY_CODE_RE = re("""\b((?:YT|GT|FT|CT|HT|ET|TT|YB)[XZ]?-?\d{1,2}[A-Z]{0,4}(?:-(?:BS|[A-Z]?\d[A-Z]?))?)(?![\w-])""", false)
    private val BATTERY_AH_RE = re("""\b(?:12\s*V(?:olts?)?\b\s*[,/–-]?(?:\s*[\d.]+\s*kC\s*\()?|battery\s+capacity)\s*(\d{1,2}(?:[.,]\d)?)\s*Ah\b""")
    private val BULB_VALUE_RE = re("""^\W*(?:12\s*V\W{0,3}\d{1,2}\s*W\W{1,3})?(?:(?:lampade\s+tipo|bulb\s+type|bulb|type)\W*)?((?:H\d{1,2}|HB\d|HS1|R?PY?\d{1,2}W|RY?\d{1,2}W|WY?\d{1,2}W|C5W|P21/5W)|LED)\b""", false)
    private val DISC_LIMIT_RE = re("""\bbrake[\s-]dis[ck]s?\b[^.\d]{0,30}\b(?:wear\s+limit|minimum\s+thickness)\b""")
    private val CHAIN_LUBE_RE = re("""\blubricate\b[^.]{0,40}\b(?:link|chain)\b[^.]{0,20}?\bwith\s+([A-Z][^.;]{3,60}?)\s*[.;]""", false)
    private val FINAL_OIL_RE = re("""\bfinal\s+(?:drive|gear)\s+(?:gear\s+)?(?:oil|lubricant)|\b(?:rear\s+)?bevel\s+(?:drive|gear)\b[^.]{0,20}\boil""")
    private val PRIMARY_RE = re("""\bprimary\s+(?:chain\s?case|drive|chain)\b""")
    private val GEAR_OIL_RE = re("""\b(?:SAE\s*)?(\d{2}W\s?-?\s?\d{2,3})\b""")
    private val GL_RE = re("""\bGL-?([3-5])\b""", false)
    private val HD_OIL_RE = re("""\b(FORMULA\s?\+|SYN\s?3)(?![\w+])""")
    private val SMALL_QTY_RE = re("""\b(\d{1,2}[.,]\d{1,3}\s*(?:L|lit(?:er|re)s?)|\d{2,4}\s*(?:ml|cm\s?3|cm³|cc))(?![a-z0-9])""")
    private val PAD_RE = re("""\b(?:thickness\s+of\s+the\s+friction\s+material|brake[\s-]?pads?\s+(?:lining\s+)?(?:wear\s+limit|(?:minimum\s+)?thickness)|lining\s+(?:minimum\s+)?thickness(?:\s+service\s+limit)?|minimum\s+thickness\s+of\s+the\s+(?:brake\s+)?linings?)\b[^\d]{0,90}?(?<![\d.])(\d(?:\.\d)?)\s*mm\b""")
    private val PAD_REAR_RE = re("""^\s*(?:\([^)]{0,12}\))?\s*rear\s+(\d(?:\.\d)?)\s*mm\b""")
    private val SIDE_WORD_RE = re("""\b(front|rear)\b""")
    private val GAP_RE = re("""\bspark\s*plugs?\b.{0,200}?\bgap\b(?!\s+tolerance).{0,60}?(?<![\d.])(\d\.\d{1,2})(?:(\s*±\s*|(?:\s*(?:mm)?\s*(?:÷|–|-|~|to|\.\.\.|…|[\uE000-\uF8FF])\s*|\s+))(\d\.\d{1,2}))?\s*mm\b""")
    private val DISC_THICK_RE = re("""\bbrake[\s-]dis[ck]\s+thickness,?\s+(front|rear)\b.{0,40}?\bmin\.?\s*(\d(?:\.\d)?)\s*mm\b""")
    private val DISC_SIZE_RE = re("""\btype\s+of\s+(front|rear)\s+brake\b.{0,60}?\bdiameter\s+(\d{3})\s*mm\b""")
    private val CHAIN_LINE_RE = re("""^(?:final\s+)?drive\s+chain\s*:?\s+([A-Z].{1,40}?\b\d{2,3})\s*links?\b""")
    private val PAD_LINE_RE = re("""^brake[\s-]pad\s+material,\s+(front|rear)\s+(.{3,60})$""")
    private val RIM_LINE_RE = re("""^(?:(front|rear)[\s-]wheel\s+)?rim\s+size\s*:?\s*(?:(front|rear)\s+)?(.+)$""")
    private val REAR_LINE_RE = re("""^rear\s+(.+)$""")
    private val TIRE_LINE_RE = re("""^(?:(front|rear)\s+)?(?:tire|tyre)\s+designation,?\s+(?:(front|rear)\s+)?(.+)$""")
    private val PRESSURE_HEAD_RE = re("""\b(?:tires?|tyres?)\s+(?:air\s+)?pressures?\b""")
    private val SIDE_VALUE_RE = re("""^(front|rear)\b\s*:?(.*)$""")
    private val COOLANT_RE = re("""^coolant\s+type\s+([A-Z].{4,60})$""")
    private val TANK_RE = re("""^(?:fuel\s+)?tank\s+capacity\b|^usable\s+fuel\s+(?:quantity|capacity)\b""")
    private val TANK_QTY_RE = re("""\b\d{1,2}(?:[.,]\d{1,2})?\s*(?:(?:US\s+)?gal(?:lons?)?\b|L(?![a-z])|lit(?:er|re)s?\b)(?:\s*\([^)]{0,24}\))?""")
    private val LUBE_LINE_RE = re("""^drive\s+chain\s+(chain\s+(?:spray|lube|lubricant)\b.{0,60})$""")
    private val LITRES_RE = re("""\b\d{1,2}(?:\.\d{1,2})?\s*US\s*qt\s*\(\s*\d{1,2}(?:\.\d{1,2})?\s*L\s*\)|\b\d{1,2}(?:[.,]\d{1,2})?\s*(?:L|lit(?:er|re)s?)(?![a-z])(?:\s*\([^)]{0,24}\))?""")
    private val FILTER_BEFORE_RE = re("""\b(?:oil\s*(?:/|and|&)\s*(?:oil\s+)?filter\s+change|with\s+(?:oil\s+)?filter(?:\s+cartridge)?\s+(?:replacement|change)|oil\s+filter\s+change|(?:oil\s*(?:&|and)\s*)(?:engine\s+)?oil\s+filter)\b\s*:?\s*$""")
    private val FILTER_AFTER_RE = re("""^\s*\W?\s*when\s+(?:the\s+)?(?:oil\s+)?filter\s+is\s+removed""")
    private val WHEELBASE_RE = re("""\bwheelbase\s*:?\s*(\d{4})\s*mm\b(?:\s*\(\s*(\d{2}(?:\.\d{1,2})?)\s*in)?""")
    private val HEADLIGHT_LED_RE = re("""^headlights?\s*:?\s+LED\b""")
    private val BULB_WATTS_RE = re("""^\W*12\s*V\s*[-–]?\s*(\d{1,2}(?:/\d{1,2})?)\s*W\b""")
    private val HONDA_OIL_RE = re("""\brecommended\s+engine\s+oil\s+API\b.{0,260}?\bSAE\s*(\d{1,2}W-?\d{2})\b(?:.{0,40}?\bstandard\s+(M[AB]\d?)\b)?""")
    private val HONDA_COOLANT_RE = re("""\brecommended\s+coolant\s*:?\s+((?:Pro\s+)?Honda\s.{0,30}?coolant)\b""")
    private val HONDA_LUBE_RE = re("""\brecommended\s+drive\s+chain\s+lubricant\s*:?\s+(.{4,50}?)\s+(?:or\s+equivalent|drive\s+chain)\b""")
    private val HONDA_CHAIN_RE = re("""\bstandard\s+drive\s+chain\s*:?\s+(.{4,50}?)\s+No\.?\s+of\s+links\s*:?\s*(\d{2,3})\b""")
    private val TREAD_SIDES_RE = re("""\bminimum\s+tread\s+depth\s+front\b[^)]{0,20}?(\d\.\d)\s*mm\)?\s+rear\b[^)]{0,20}?(\d\.\d)\s*mm\b""")
    private val LOAD_RE = re("""\bmaximum\s+weight\s+capacity\s*(?:\*\s?\d\s+)?:?\s*(\d{3})\s*lbs?\b""")
    private val CURB_TWO_RE = re("""\bcurb\s+weight\s+([A-Z]{2,}[A-Z0-9]*)\s+(\d{3})\s*lb\s*\([^)]*\)\s+([A-Z]{2,}[A-Z0-9]*)\s+(\d{3})\s*lb\b""")
    private val BOTH_SIDES_RE = re("""\b(front|rear)\b((?:(?!\b(?:front|rear)\b).)*)""")
    private val STACKED_BELT_RE = re("""-\s*new\s+belt\b""")
    private val STACKED_TIRE_RE = re("""\b(front|rear)\s+tire\s+(?:type\s*(?:/\s*size)?|size)\s+(\d{2,3}/\d{2}\S{3,7}(?:\s+(?:\d{2}[A-Z]\b|\(\d{2}[A-Z]\)))?)""")
    private val TREAD_AFTER_RE = re("""\btread\s+depth\s+is\s+less\s+than\s+(\d\.\d)\s*mm\s*\([^)]*\)\s*front,\s*(\d\.\d)\s*mm\s*\([^)]*\)\s*rear\b""")
    private val CURB_MASS_RE = re("""\bcurb\s+mass\s+(?:\d{3}\s*kg\s*\(\d{3}\s*lbs?\)(?:\s*\.\.\.\s*\S+(?:\s+\([A-Z][a-z]+\))?)?\s*)+""")
    private val CURB_ONE_RE = re("""\((\d{3})\s*lbs?\)(?:\s*\.\.\.\s*(\S+(?:\s+\([A-Z][a-z]+\))?))?""")
    private val DOTTED_RE = re("""^(.{3,60}?)\s*\.{4,}\s*(\S.*)$""", false)
    private val PAGE_ONLY_RE = re("""^[\d\s,.-]*$""", false)
    private val BULBS = listOf(
        "bulb_brake_tail" to re("""^brake\s*light\s*(?:/|and|&)\s*tail\s*light\b"""),
        "bulb_low_beam" to re("""\blow\s+beam\b|\bdipped\s+beam\b"""),
        "bulb_high_beam" to re("""\b(?:main|high|full)\s+beam\b(?!\s+indicator)"""),
        "bulb_turn" to re("""\bturn\s+(?:signals?|indicators?)(?:\s*/\s*position)?(?:\s+(?:lights?|lamps?))?\b(?!\s+(?:indicator|light))|\bdirection\s+indicators?\b"""),
        "bulb_license" to re("""\b(?:number|licen[cs]e)\s+plate\s+(?:lights?|lamps?)\b"""),
    )

    // --- Limits and adjustments written as sentences (looked for in a page's joined text) ---
    private val SENTENCES = listOf(
        "chain_slack" to re("""\b(?:tension(?:ing)?(?:\s+of)?\s+(?:the\s+)?(?:drive\s+)?chain|chain\s+(?:slack|tension|deflection|sag|free\s*play|play)|movement\s+of\s+the\s+(?:drive\s+)?chain)\b.{0,450}?(?<![\d.])(\d{1,2}(?:\.\d{1,2})?)(?:\s*(?:mm)?\s*(?:÷|–|-|~|to|\.\.\.|…|[\uE000-\uF8FF])\s*|\s+)(\d{1,2}(?:\.\d{1,2})?)\s*mm\b"""),
        "belt_deflection" to re("""\bbelt\s+(?:deflection|slack|tension)\b.{0,200}?(?<![\d.])(\d{1,2}(?:\.\d{1,2})?)(?:\s*(?:mm)?\s*(?:÷|–|-|~|to|\.\.\.|…|[\uE000-\uF8FF])\s*|\s+)(\d{1,2}(?:\.\d{1,2})?)\s*mm\b"""),
        "clutch_lever_play" to re("""\bclutch\s+(?:lever|cable)\s+(?:free\s*)?play\b.{0,130}?(?<![\d.])(\d{1,2}(?:\.\d{1,2})?)(?:\s*(?:mm)?\s*(?:÷|–|-|~|to|\.\.\.|…|[\uE000-\uF8FF])\s*|\s+)(\d{1,2}(?:\.\d{1,2})?)\s*mm\b"""),
        "clutch_lever_play" to re("""(?<![\d.])(\d{1,2}(?:\.\d{1,2})?)(?:\s*(?:mm)?\s*(?:÷|–|-|~|to|\.\.\.|…|[\uE000-\uF8FF])\s*|\s+)(\d{1,2}(?:\.\d{1,2})?)\s*mm\b\s+of\s+free\s*play\s+at\s+the\s+clutch\s+lever"""),
        "throttle_play" to re("""\bthrottle\s+(?:grip\s+|cable\s+)?(?:free\s*)?play\b[^.]{0,80}?(?<![\d.])(\d{1,2}(?:\.\d{1,2})?)(?:\s*(?:mm)?\s*(?:÷|–|-|~|to|\.\.\.|…|[\uE000-\uF8FF])\s*|\s+)(\d{1,2}(?:\.\d{1,2})?)\s*mm\b"""),
        "chain_wear_limit" to re("""\b(?:20[\s-]?links?\s+length|length\s+of\s+20\s+links|chain\s+(?:wear|length)|18\s+chain\s+rollers|21\s+pins)\b.{0,260}?\b(?:service\s+limit|wear\s+limit|limit|maximum|max\.?|exceeds?|more\s+than|rollers)\b\D{0,40}?(\d{3}(?:\.\d)?)\s*mm\b"""),
        "tread_depth_min" to re("""\btread\s+depth\b.{0,220}?\b(?:less\s+than|at\s+least|minimum|limit|below|≥)\s*:?\s*(\d(?:\.\d)?)\s*mm\b"""),
        "tread_depth_min" to re("""\bminimum\s+(?:recommended\s+)?tread\s+depth\s+(?:front\W{0,5})?(\d(?:\.\d)?)\s*mm\b"""),
        "rear_axle_torque" to re("""\bdrive\s+chain\b.{0,1100}?(?<!front )\baxle\s+nut\b[^.]{0,110}?\btorque\b[^.\d]{0,25}(\d{2,3})\s*N\s?[·•.]?\s?m\b(?:[^)]{0,20}?(\d{2,3}(?:\.\d)?)\s*(?:ft|lbf?)\b)?"""),
        "rear_axle_torque" to re("""\b(?:tightening\s+torques?\s*:?|rear)\s+(?:wheel\s+)?(?:axle|spindle)\s+nut(?:\s+tightening\s+torque)?\s*:?\s+(?:to\s+)?(\d{2,3})\s*N\s?[·•.]?\s?m\b(?:[^)]{0,20}?(\d{2,3}(?:\.\d)?)\s*(?:ft|lbf?)\b)?"""),
    )

    // --- Indian's web manuals: the name on one line, the values on the lines under it.  {1} is the first number found, and so on. ---
    private val STACKED = listOf(
        Triple("oil_capacity", "{1} qt ({2} L)", re("""\bengine\s+oil\s+(\d{1,2}(?:\.\d)?)\s*qts?\.?\s*\(\s*(\d{1,2}(?:\.\d)?)\s*l\s*\)""")),
        Triple("coolant_capacity", "{1} qt ({2} L)", re("""\bcoolant\s+(\d{1,2}(?:\.\d)?)\s*qts?\.?\s*\(\s*(\d{1,2}(?:\.\d)?)\s*l\s*\)""")),
        Triple("fuel_capacity", "{1} gal ({2} L)", re("""\bfuel\s+(\d{1,2}(?:\.\d)?)\s*gal\.?\s*\(\s*(\d{1,2}(?:\.\d)?)\s*l\s*\)""")),
        Triple("fork_oil_capacity", "{1} fl oz ({2} mL) per leg", re("""\bfork\s+oil\s+(\d{1,2}(?:\.\d)?)\s*fl\.?\s*oz\.?\s*\(\s*(\d{3})\s*ml\s*\)\s*per\s+fork\s+leg\b""")),
        Triple("fork_oil_capacity", "{1} oz ({2} cc)", re("""\bfork\s+oil\s+(\d{1,2}(?:\.\d)?)\s*oz\.?\s*\(\s*(\d{3})\s*cc\s*\)""")),
        Triple("curb_weight", "{1} lb", re("""\bwet\s+weight\s*\([^)]{0,30}\)\s*(\d{3,4})\s*lbs?\b""")),
        Triple("rim_size_front", "{1} x {2}", re("""\bfront\s+wheel\s+size\s*(?:/\s*type)?\s+(\d{2})\W{0,3}[x×]\s*(\d(?:\.\d{1,2})?)""")),
        Triple("rim_size_rear", "{1} x {2}", re("""\brear\s+wheel\s+size\s*(?:/\s*type)?\s+(\d{2})\W{0,3}[x×]\s*(\d(?:\.\d{1,2})?)""")),
        Triple("brake_disc_front", "{1} mm", re("""\bfront\s+brakes?\s+(?:dual|single)\s*/\s*(\d{3})\s*mm\b""")),
        Triple("brake_disc_rear", "{1} mm", re("""\brear\s+brakes?\s+(?:dual|single)\s*/\s*(\d{3})\s*mm\b""")),
        Triple("idle_speed", "{1} ± {2} rpm", re("""\bidle\s+rpm\s+(\d{3,4})\s*(?:rpm\s*)?(?:\+\s*/\s*-|±)\s*(\d{2,3})\s*rpm\b""")),
        Triple("spark_plug_part", "NGK {1}", re("""\bspark\s+plug\s*(?:type|/\s*gap)\s+NGK\W{0,3}([A-Z]{2,7}\d[A-Z0-9]{0,4}(?:-\d{1,2}[A-Z]?)?)\b""")),
        Triple("rear_axle_torque", "{1} ft-lb ({2} N·m)", re("""\brear\s+axle\s+nut\s+to\s+specification\b.{0,60}?\btorque\s*:?\s*(\d{2,3})\s*ft-?\s?lbs?\s*\(\s*(\d{2,3})\s*N""")),
        Triple("belt_deflection", "New belt {1} in ({2} mm), used belt {3} in ({4} mm)", re("""\bbelt\s+deflection\b.{0,80}?(?<![\d.])(\d\.\d{1,2})\s*in\s*\((\d{1,2})\s*mm\)\s*-\s*new\s+belt\s+(\d\.\d{1,2})\s*in\s*\((\d{1,2})\s*mm\)""")),
        Triple("belt_deflection", "{1} in ({2} mm)", re("""\bdeflection\s*@.{0,120}?(?<![\d.])(\d\.\d{1,2})\s*(?:in\.?|[\x22”])\s*\((\d{1,2})\s*mm\)(?!\s*-\s*new)""")),
        Triple("tread_depth_min", "{1} mm", re("""\btread\s+depth\s+of\s+less\s+than\s+\d/\d{1,2}\s*in\W{0,3}(\d\.\d)\s*mm\b""")),
        Triple("brake_pad_wear_limit", "{1} mm", re("""\bfriction\s+material\s+(?:\d\s+)?has\s+worn\s+to\s+(\d(?:\.\d)?)\s*mm\b""")),
        Triple("tire_pressure_front", "{1} psi", re("""\btires?\s+(?:air\s+)?pressure\b.{0,60}?\bfront\s*:?\s*\d{3}\s*kPa\s*\([^)]{0,24}?(\d{2})\s*psi\s*\)""")),
        Triple("tire_pressure_rear", "{2} psi", re("""\btires?\s+(?:air\s+)?pressure\b.{0,60}?\bfront\s*:?\s*\d{3}\s*kPa\s*\([^)]{0,24}?(\d{2})\s*psi\s*\)\s*rear\s*:?\s*\d{3}\s*kPa\s*\([^)]{0,24}?(\d{2})\s*psi\s*\)""")),
        Triple("coolant_capacity", "{1} L ({2} US qt)", re("""\bradiator\s*\(including\s+all\s+routes\)\s*:?\s*(\d\.\d{1,2})\s*L\s*\(\s*(\d{1,2}(?:\.\d{1,2})?)\s*US\s*qt\b""")),
        Triple("coolant_capacity", "{2} US qt ({1} mL)", re("""\bwith\s+filter\s+change\b.{0,60}?\bcoolant\s+(\d{4})\s*ml\s*\(\s*(\d{1,2}(?:\.\d{1,2})?)\s*US\s*qt\b""")),
        Triple("oil_capacity", "{2} US qt ({1} mL)", re("""\bwith\s+filter\s+change\s+(\d{4})\s*ml\s*\(\s*(\d{1,2}(?:\.\d{1,2})?)\s*US\s*qt\b""")),
        Triple("fuel_capacity", "{2} US gal ({1} L)", re("""\bfuel\s+tank\s+(\d{1,2}\.\d)\s*L\s*\(\s*(\d\.\d)\s*US\s+gal\b""")),
        Triple("coolant_type", "{1}", re("""\brecommended\s+coolant\s*:\s*(YAMALUBE.{0,60}?\b(?:antifreeze|coolant))\b""")),
        Triple("coolant_type", "{1} or {2}", re("""\bcoolant\s+solution\s+use\s+[“\x22]([^”\x22]{4,50}?coolant)[”\x22]\s+or\s+[“\x22]([^”\x22]{4,50}?coolant)[”\x22]""")),
        Triple("spark_plug_part", "NGK {1} or DENSO {2}", re("""\bspark\s+plug\s+NGK\s+([A-Z0-9-]{4,14})\s+or\s+DENSO\s+([A-Z0-9-]{4,14})\b""")),
        Triple("spark_plug_part", "NGK {1}", re("""\bspark\s+plug(?:\(s\))?\s*:\s*(?:manufacturer/model\s*:\s*)?NGK\s*/\s*([A-Z0-9-]{4,14})(?![\w-])""")),
        Triple("idle_speed", "{1}–{2} rpm", re("""\bidl(?:e|ing)\s+speed\s*(?::|should\s+be)\s*(\d{3,4})\s*[–-]\s*(\d{3,4})\s*r/min\b""")),
        Triple("front_axle_torque", "{2} ft-lb ({1} N·m)", re("""\bfront\s+axle\s+nut\s+tightening\s+torque\s*:\s*(\d{2,3})\s*N·m\s*\([^)]{0,16}?(\d{2,3}(?:\.\d)?)\s*lbf?""")),
        Triple("drain_bolt_torque", "{2} ft-lb ({1} N·m)", re("""\bdrain\s+plug\s+tightening\s+torque\s*:\s*(\d{2,3})\s*N·m\s*\([^)]{0,16}?(\d{2,3}(?:\.\d)?)\s*lbf?""")),
        Triple("tread_depth_min", "{1} mm", re("""\bminimum\s+tire\s+tread\s+depth\s*\(front\s+and\s+rear\)\s*:?\s*(\d\.\d)\s*mm\b""")),
        Triple("chain_lube_type", "{1}", re("""\blubricate\s+(?:the\s+drive\s+chain\s+)?with\s+an?\s+((?:special\s+O-ring|motorcycle\s+sealed)\s+(?:drive\s+)?chain\s+lubricant)\b""")),
        Triple("coolant_type", "{1}", re("""\bcoolant\s+recommendation\s+we\s+recommend\s+the\s+use\s+of\s+(.{5,60}?\bcoolant)\b""")),
    )

    private val WS = re("""\s+""", false)
    private val PLUS_MINUS = re("""\s*±\s*""", false)
    private val CONTENTS_RE = re("""(?:\.\s?){4,}""", false)
    private val FLUID_WORDS_RE = re("""\b(?:fluids?|lubricants?|capacit\w+)\b""")
    private val DIMENSIONS_RE = re("""^dimensions\s*:""")
    private val HEADLIGHT_ALONE_RE = re("""^headlights?\s*:$""")
    private val SPLIT_WORD_RE = re("""(?<=[a-z])- (?=[a-z])""", false)
    private val RANGES = setOf("chain_slack", "belt_deflection", "clutch_lever_play", "throttle_play")
    private val MAKE = setOf("make", "manufacturer", "brand")

    private fun MatchResult.g(i: Int): String? = groups[i]?.value
    private fun MatchResult.start() = range.first
    private fun MatchResult.end() = range.last + 1
    private fun sp(s: String) = WS.replace(s, " ").trim()

    private fun dot(text: String): String? {
        val m = DOT_RE.find(text) ?: return null
        val either = re("""^\s*(?:or|/)\s*(?:DOT\s?)?([45])\b""").find(text.substring(m.end()))
        return "DOT ${m.g(1)}" + (if (m.g(2) != null) " LV" else "") + (either?.let { " or ${it.g(1)}" } ?: "")
    }

    private fun torque(m: MatchResult) = if (m.g(2) != null) "${m.g(2)} ft-lb (${m.g(1)} N·m)" else "${m.g(1)} N·m"

    /** The manual's own words without the closing dot and stray dashes ("DID." -> "DID", "SHELL - Advance" -> "SHELL Advance"). */
    private fun tidy(s: String) = sp(re("""\s+[-–—]\s+""", false).replace(s, " ")).trim(' ', '.', ';', ',', '-', '–', '—')

    private fun cc(m: MatchResult): String {
        val unit = when (m.g(2)!!.lowercase()) { "ml" -> "ml"; "cc" -> "cc"; else -> "cm³" }
        return PLUS_MINUS.replace(m.g(1)!!, " ± ") + " " + unit
    }

    private fun tire(text: String): String? = BIKE_TIRE_RE.find(text)?.let { m ->
        val speed = re("""[()\s]""", false).replace(m.g(5) ?: "", "")
        "${m.g(1)}/${m.g(2)}${m.g(3)!!.uppercase()}${m.g(4)}" + if (speed.isNotEmpty()) " $speed" else ""
    }

    private fun rim(text: String): String? = BIKE_RIM_RE.find(text)?.let { m ->
        val width = m.g(1) ?: m.g(4)!!
        val size = if (m.g(1) != null) m.g(2) else m.g(3)
        "$size x ${width.replace(',', '.')}"
    }

    /** "2.1 bar" -> "30 psi (2.1 bar)": the app shows psi, the manual's own number stays next to it. */
    private fun pressure(text: String): String? {
        PSI_RE.findAll(text).firstOrNull { it.g(1)!!.toInt() in 20..60 }?.let { return "${it.g(1)} psi" }
        val b = BAR_RE.findAll(text).firstOrNull { it.g(1)!!.replace(',', '.').toDouble() in 1.3..4.0 } ?: return null
        val bar = b.g(1)!!.replace(',', '.')
        return "${(bar.toDouble() * 14.5038 + 0.5).toInt()} psi ($bar bar)"
    }

    private class Opt(val value: String, val page: Int, val snippet: String, var score: Int = 0)

    /** The values found so far: key -> value (spaces ignored) -> where, and how good. */
    private class Found {
        val keys = LinkedHashMap<String, LinkedHashMap<String, Opt>>()
        fun add(key: String, value: String?, page: Int, snippet: String, score: Int) {
            if (value.isNullOrEmpty()) return
            keys.getOrPut(key) { LinkedHashMap() }
                .getOrPut(WS.replace(value.lowercase(), "")) { Opt(value, page, sp(snippet).take(220)) }.score += score
        }
    }

    private fun joined(lines: List<String>, from: Int, to: Int) = lines.subList(from, minOf(to, lines.size)).joinToString(" ")

    /** The fluids table and lines that name a fluid. */
    private fun fluids(lines: List<String>, i: Int, litres: Boolean, add: (String, String?, String) -> Unit) {
        val line = lines[i]
        val pair = joined(lines, i, i + 2)
        if (litres) {
            val n = ROW_NUMBER_RE.find(line)
            if (n != null && SUMP_ROW_RE.containsMatchIn(line)) add("oil_capacity", "${n.g(1)} L", pair)
            if (n != null && TANK_ROW_RE.containsMatchIn(line)) add("fuel_capacity", "${n.g(1)} L", pair)
        }
        if (TANK_RE.containsMatchIn(line)) add("fuel_capacity", TANK_QTY_RE.find(pair)?.let { sp(it.value) }, pair)
        val before = lines.subList(maxOf(0, i - 2), i).joinToString(" ")   // a table can put "After draining / & engine oil / filter change" above the amount
        val near3 = (if (before.isNotEmpty()) "$before " else "") + joined(lines, i, i + 3)
        val at = if (before.isNotEmpty()) before.length + 1 else 0
        for (q in LITRES_RE.findAll(near3)) {
            // "Oil/Filter Change 3.00 litres", "2.0 L (2.1 US qt) [when filter is removed]": not the dry fill, and not without the filter.
            if (q.start() >= at && q.start() < at + line.length && (FILTER_BEFORE_RE.containsMatchIn(near3.substring(0, q.start())) || FILTER_AFTER_RE.containsMatchIn(near3.substring(q.end()))))
                add("oil_capacity", sp(q.value), near3)
        }
        COOLANT_RE.find(line)?.let { add("coolant_type", tidy(it.g(1)!!), line) }
        val row = FORK_ROW_RE.find(line)
        val amount = CC_RE.find(line)
        if (row != null && amount != null && amount.start() > row.groups[1]!!.range.first) {
            val name = tidy(line.substring(row.groups[1]!!.range.first, amount.start()))
            // "Fork oil per fork leg 600 ml" names an amount, not an oil.
            if (re("""[A-Z]{2,}|\d""", false).containsMatchIn(name) && !FORK_SAE_RE.containsMatchIn(line)) add("fork_oil_type", name.take(60), line)
            add("fork_oil_capacity", cc(amount), line)
        } else if (FORK_OIL_RE.containsMatchIn(line)) {
            (amount ?: CC_RE.find(pair))?.let { add("fork_oil_capacity", cc(it), pair) }
        }
        if (FORK_OIL_RE.containsMatchIn(line)) {
            val sae = FORK_SAE_RE.find(line)
            val brand = SUSPENSION_OIL_RE.find(line)
            if (sae != null) add("fork_oil_type", "SAE ${sae.g(1)}", line)
            else if (brand != null) add("fork_oil_type", sp(brand.g(1)!!), line)
        }
        FORK_LEVEL_RE.find(pair)?.let {
            if (re("""\bfork\b""").containsMatchIn(line)) add("fork_oil_level", PLUS_MINUS.replace(it.g(1)!!, " ± ") + " mm", pair)
        }
        dot(line)?.let { first ->
            val after = lines.getOrNull(i + 1)?.let { SIDE_VALUE_RE.find(it) }
            val rear = if (after != null && after.g(1)!!.lowercase() == "rear" && re("""\bfront\b""").containsMatchIn(line)) dot(after.g(2)!!) else null
            val value = if (rear != null && rear != first) "Front $first, rear $rear" else first
            val clutch = CLUTCH_CIRCUIT_RE.containsMatchIn(line)
            if (BRAKE_CIRCUIT_RE.containsMatchIn(line) || (clutch && re("""\bbrakes?\b""").containsMatchIn(line))) add("brake_fluid_type", value, line)
            if (clutch) add("clutch_fluid_type", value, line)
        }
        for ((prefix, words) in listOf("final_drive_oil" to FINAL_OIL_RE, "primary_oil" to PRIMARY_RE)) {
            if (!words.containsMatchIn(line)) continue
            val visc = GEAR_OIL_RE.find(pair); val gl = GL_RE.find(pair); val hd = HD_OIL_RE.find(pair)
            if (hd != null && prefix == "primary_oil") add("primary_oil_type", WS.replace(hd.g(1)!!, "").uppercase(), pair)
            else if (visc != null) add(prefix + "_type", re("""[\s-]""", false).replace(visc.g(1)!!, "").uppercase().replace("W", "W-") + (gl?.let { " GL-${it.g(1)}" } ?: ""), pair)
            SMALL_QTY_RE.find(pair)?.let { add(prefix + "_capacity", sp(it.g(1)!!), pair) }
        }
    }

    /** Pressures, sprockets, battery and bulbs. */
    private fun parts(lines: List<String>, i: Int, add: (String, String?, String) -> Unit) {
        val line = lines[i]
        val pair = joined(lines, i, i + 2)
        val p = PRESSURE_RE.find(line)
        if (p != null) {
            val side = (p.g(1) ?: p.g(2))!!.lowercase()
            add("tire_pressure_$side", pressure(line.substring(p.start())) ?: pressure(pair.substring(p.start())), pair)
        } else if (PRESSURE_HEAD_RE.containsMatchIn(line)) {
            // "Tire air pressure Front 36 psi (250 kPa) Rear 42 psi (290 kPa)"
            for (m in BOTH_SIDES_RE.findAll(line.substring(PRESSURE_HEAD_RE.find(line)!!.end())))
                add("tire_pressure_${m.g(1)!!.lowercase()}", pressure(m.g(2)!!), line)
            for (near in lines.subList(i + 1, minOf(i + 4, lines.size))) SIDE_VALUE_RE.find(near)?.let { v ->
                add("tire_pressure_${v.g(1)!!.lowercase()}", pressure(v.g(2)!!), "$line $near")
            }
        }
        CHAIN_LINE_RE.find(line)?.let { add("chain_size", tidy(it.g(1)!!) + " links", line) }
        LUBE_LINE_RE.find(line)?.let { add("chain_lube_type", tidy(it.g(1)!!), line) }
        PAD_LINE_RE.find(line)?.let { add("brake_pad_${it.g(1)!!.lowercase()}", tidy(it.g(2)!!), line) }
        RIM_LINE_RE.find(line)?.let { m ->
            val side = (m.g(1) ?: m.g(2))?.lowercase() ?: return@let
            add("rim_size_$side", rim(m.g(3)!!), pair)
            if (side == "front") lines.getOrNull(i + 1)?.let { REAR_LINE_RE.find(it) }?.let { add("rim_size_rear", rim(it.g(1)!!), pair) }
        }
        TIRE_LINE_RE.find(line)?.let { m ->
            val side = (m.g(1) ?: m.g(2))?.lowercase() ?: return@let
            add("tire_size_$side", tire(m.g(3)!!), line)
        }
        WHEELBASE_RE.find(line)?.let { add("wheelbase", if (it.g(2) != null) "${it.g(2)} in" else "${it.g(1)} mm", line) }
        RATIO_RE.find(pair)?.let { r ->
            if (r.start() < line.length) {
                val a = minOf(r.g(1)!!.toInt(), r.g(2)!!.toInt()); val b = maxOf(r.g(1)!!.toInt(), r.g(2)!!.toInt())
                if (a in 10..25 && b in 26..70) { add("sprocket_front", "$a", pair); add("sprocket_rear", "$b", pair) }
            }
        }
        if (re("""\bbattery\b""").containsMatchIn(line)) {
            val near = joined(lines, i, i + 5)
            val code = BATTERY_CODE_RE.find(near)?.g(1)
            val ah = BATTERY_AH_RE.find(near)?.let { "12 V ${it.g(1)} Ah" }
            add("battery_type", listOfNotNull(code, ah).joinToString(", "), near)
        }
        if (HEADLIGHT_LED_RE.containsMatchIn(if (HEADLIGHT_ALONE_RE.containsMatchIn(line.trim())) pair else line)) {
            add("bulb_low_beam", "LED", pair)
            add("bulb_high_beam", "LED", pair)
        }
        for ((key, words) in BULBS) {
            val w = words.find(line) ?: continue
            val rest = line.substring(w.end())
            // "Front turn signal light 12V 21W": only the front's.
            val own = SIDE_WORD_RE.find(line)?.takeIf { it.start() == 0 }?.g(1)?.lowercase()
            val into = if (key != "bulb_turn") listOf(key) else if (own != null) listOf("bulb_turn_$own") else listOf("bulb_turn_front", "bulb_turn_rear")
            if (key == "bulb_turn") {
                val both = pair.substring(w.end())
                val named = listOf("front", "rear").mapNotNull { side ->
                    re("""\b""" + side + """\b(.*)""").find(both)?.let { side to BULB_VALUE_RE.find(it.g(1)!!)?.g(1) }
                }
                if (named.any { it.second != null }) { for ((side, v) in named) add("bulb_turn_$side", v, pair); continue }
            }
            val v = BULB_VALUE_RE.find(rest) ?: (if (rest.trim(' ', ':').isEmpty() && i + 1 < lines.size) BULB_VALUE_RE.find(lines[i + 1]) else null)
            if (v == null) {
                BULB_WATTS_RE.find(rest)?.let { for (k in into) add(k, "12 V ${it.g(1)} W", line) }
                continue
            }
            for (k in into) add(k, v.g(1), pair)
        }
    }

    /** Brake-pad limits.  One for the front and one for the rear are kept apart in [pads] until the whole manual is read. */
    private fun padLimits(text: String, add: (String, String?, String) -> Unit, pads: MutableMap<String, Pair<String, String>>) {
        for (m in PAD_RE.findAll(text)) {
            val snippet = text.substring(maxOf(0, m.start() - 40), minOf(m.end() + 40, text.length))
            val value = "${m.g(1)} mm"
            val side = SIDE_WORD_RE.findAll(text.substring(maxOf(0, m.start() - 25), m.end())).lastOrNull()?.value?.lowercase()
            if (side == null) { add("brake_pad_wear_limit", value, snippet); continue }
            if (side !in pads) pads[side] = value to snippet
            if (side == "front" && "rear" !in pads) PAD_REAR_RE.find(text.substring(m.end()))?.let { pads["rear"] = "${it.g(1)} mm" to snippet }
        }
    }

    /** Limits and adjustments inside sentences. */
    private fun sentences(text: String, add: (String, String?, String) -> Unit) {
        for ((key, pattern) in listOf("coolant_type" to HONDA_COOLANT_RE, "chain_lube_type" to HONDA_LUBE_RE))
            pattern.find(text)?.let { add(key, tidy(it.g(1)!!), it.value) }
        HONDA_OIL_RE.find(text)?.let { m ->
            add("oil_type", m.g(1)!! + (m.g(2)?.let { " (JASO $it)" } ?: ""), text.substring(maxOf(m.start(), m.end() - 120), m.end()))
        }
        HONDA_CHAIN_RE.find(text)?.let { add("chain_size", "${tidy(it.g(1)!!)}, ${it.g(2)} links", it.value) }
        LOAD_RE.find(text)?.let { add("payload_capacity", "${it.g(1)} lb", it.value) }
        CURB_MASS_RE.find(text)?.let { mass ->   // one book for several versions: each weight once, with the versions it is for
            val weights = LinkedHashMap<String, MutableList<String>>()
            for (x in CURB_ONE_RE.findAll(mass.value)) weights.getOrPut(x.g(1)!!) { mutableListOf() }.add(x.g(2) ?: "")
            for ((lb, names) in weights) add("curb_weight", "$lb lb", "${names.joinToString(", ")} $lb lb")
        }
        CURB_TWO_RE.find(text)?.let { m ->   // one book for two versions: the owner picks theirs
            add("curb_weight", "${m.g(2)} lb", "${m.g(1)} ${m.g(2)} lb")
            add("curb_weight", "${m.g(4)} lb", "${m.g(3)} ${m.g(4)} lb")
        }
        val sides = TREAD_SIDES_RE.find(text) ?: TREAD_AFTER_RE.find(text)
        sides?.let { m ->
            add("tread_depth_min", if (m.g(1) == m.g(2)) "${m.g(1)} mm" else "Front ${m.g(1)} mm, rear ${m.g(2)} mm", m.value)
        }
        for ((key, words, pattern) in STACKED) {
            val m = pattern.find(text) ?: continue
            // One belt value only when the new-belt/used-belt pair isn't there.
            if (key == "belt_deflection" && "{3}" !in words && STACKED_BELT_RE.containsMatchIn(text)) continue
            var value = words
            for (n in 1 until m.groupValues.size) value = value.replace("{$n}", m.groupValues[n])
            add(key, tidy(value), text.substring(maxOf(m.start(), m.end() - 200), m.end()))
        }
        for (m in STACKED_TIRE_RE.findAll(text)) add("tire_size_${m.g(1)!!.lowercase()}", tire(m.g(2)!!), m.value)
        for (m in GAP_RE.findAll(text)) {
            if (m.g(1)!!.toDouble() !in 0.3..2.0) continue
            val value = m.g(1)!! + if (m.g(3) != null) (if ("±" in m.g(2)!!) " ± " else "–") + m.g(3) else ""
            add("spark_plug_gap", "$value mm", text.substring(maxOf(m.start(), m.end() - 120), minOf(m.end() + 15, text.length)))
        }
        for (m in DISC_THICK_RE.findAll(text)) add("brake_disc_limit_${m.g(1)!!.lowercase()}", "${m.g(2)} mm", text.substring(m.start(), minOf(m.end() + 15, text.length)))
        for (m in DISC_SIZE_RE.findAll(text)) add("brake_disc_${m.g(1)!!.lowercase()}", "${m.g(2)} mm", m.value)
        for ((key, pattern) in SENTENCES) {
            if (key == "tread_depth_min" && sides != null) continue   // both sides were read above
            // The first one that makes sense ("1", a picture's number, then "2 - 3 mm" reads as "12 - 3 mm").
            val m = pattern.findAll(text).firstOrNull { key !in RANGES || it.g(1)!!.toDouble() < it.g(2)!!.toDouble() } ?: continue
            val snippet = text.substring(maxOf(m.start(), m.end() - 200), minOf(m.end() + 15, text.length))
            when (key) {
                in RANGES -> add(key, "${m.g(1)}–${m.g(2)} mm", snippet)
                "rear_axle_torque" -> add(key, torque(m), snippet)
                // "Front 1 mm" is only the front's (Kawasaki's rear limit depends on the speed).
                "tread_depth_min" -> add(key, (if (re("""\bfront\b""").containsMatchIn(m.value)) "Front " else "") + "${m.g(1)} mm", snippet)
                else -> add(key, "${m.g(1)} mm", snippet)
            }
        }
        CHAIN_LUBE_RE.find(text)?.let { add("chain_lube_type", tidy(it.g(1)!!), it.value) }
        DISC_LIMIT_RE.find(text)?.let { disc ->
            val after = text.substring(disc.end(), minOf(disc.end() + 160, text.length))
            for (side in listOf("front", "rear")) {
                val m = re("""\b""" + side + """\b\D{0,20}(\d(?:\.\d)?)\s*mm\b""").find(after) ?: continue
                add("brake_disc_limit_$side", "${m.g(1)} mm", text.substring(disc.start(), minOf(disc.end() + 80, text.length)))
            }
        }
    }

    /** One "label: value" of the technical data, under its heading and side. */
    private fun label(section: String, side: String?, label: String, value: String, chain: MutableMap<String, String>, plug: MutableMap<String, String>,
                      add: (String, String?, String) -> Unit, snippet: String) {
        val low = label.lowercase()
        if (section == "brake" && side != null) {
            if (re("""friction\s+material|\bpads?\b|\blinings?\b""").containsMatchIn(low)) {
                if (!re("""\d\s*mm\b""", false).containsMatchIn(value)) add("brake_pad_$side", tidy(value).take(60), snippet)
            } else if (re("""make\s+and\s+type|^calipers?$""").containsMatchIn(low)) add("brake_caliper_$side", tidy(value).take(60), snippet)
            else if (re("""\bdis[ck]\b[^:]*\b(?:diameter|size)|^(?:outside\s+)?diameter""").containsMatchIn(low))
                add("brake_disc_$side", re("""\b(\d{3})(?:\.\d)?\s*mm\b""").find(value)?.let { "${it.g(1)} mm" }, snippet)
        } else if (section == "tire" && side != null && "size" in low && "rim" !in low) add("tire_size_$side", tire(value), snippet)
        else if ((section == "wheel" || section == "tire") && side != null && re("size|dimension").containsMatchIn(low)) add("rim_size_$side", rim(value), snippet)
        else if (section == "drive") {
            if (low in MAKE) chain["make"] = tidy(value)
            else if (low in setOf("type", "size", "type/manufacturer", "make and type", "drive chain", "chain")) CHAIN_CODE_RE.find(value)?.let {
                chain["code"] = "${it.g(1)} ${it.g(2)}".trim()
                chain["snippet"] = snippet
            } else if ("links" in low) LINKS_RE.find(value)?.let { chain["links"] = WS.replace(it.g(1)!!, "") }
        } else if (section == "plug") {
            if (low in MAKE) plug["make"] = tidy(value)
            else if (low in setOf("type", "make and type", "manufacturer/model")) PLUG_CODE_RE.find(value)?.let { plug["code"] = it.g(1)!!; plug["snippet"] = snippet }
        }
    }

    /** "Wheelbase ........ 1420 mm": the same line without its dots; a contents line ends in a page number and is left alone. */
    private fun undotted(line: String): String =
        DOTTED_RE.find(line)?.takeIf { !PAGE_ONLY_RE.containsMatchIn(it.g(2)!!) }?.let { "${it.g(1)} ${it.g(2)}" } ?: line

    /** key -> the values found, best first, from each page's tidied lines (see ManualSpecs.find). */
    fun find(pages: List<List<String>>, specPages: List<Boolean>): Map<String, List<ManualFound>> {
        val found = Found()
        val pads = LinkedHashMap<String, Triple<String, Int, String>>()   // front / rear -> the limit, its page and its line
        pages.forEachIndexed { n, printed ->
            val lines = printed.map(::undotted)
            val add = { key: String, value: String?, snippet: String -> found.add(key, value, n + 1, snippet, if (specPages[n]) 3 else 1) }
            var section: String? = null
            var side: String? = null
            var litres = false
            val chain = HashMap<String, String>()
            val plug = HashMap<String, String>()
            for ((i, line) in lines.withIndex()) {
                if (CONTENTS_RE.containsMatchIn(line)) continue  // a table of contents line
                val bare = line.trimEnd(' ', '.', ':')
                val head = SECTIONS.firstNotNullOfOrNull { (s, p) -> p.find(bare)?.let { s to it } }
                val alone = SIDE_LINE_RE.find(line)
                val label = LABEL_RE.find(line)
                if (head != null) {
                    section = head.first
                    side = if (head.second.groups.size > 1) head.second.g(1)?.lowercase() else null
                } else if (alone != null) side = alone.g(1)!!.lowercase()
                else if (OTHER_HEADING_RE.containsMatchIn(bare) && !(section != null && DIMENSIONS_RE.containsMatchIn(line))) { section = null; side = null }
                else if (section != null && label != null) {
                    val value = label.g(2)!!.ifEmpty { lines.getOrNull(i + 1)?.takeIf { !LABEL_RE.containsMatchIn(it) } ?: "" }
                    if (value.isNotEmpty()) label(section, side, label.g(1)!!.trim(), value, chain, plug, add, joined(lines, maxOf(0, i - 1), i + 3))
                }
                if (UNIT_HEAD_RE.containsMatchIn(line) && FLUID_WORDS_RE.containsMatchIn(line)) litres = true
                fluids(lines, i, litres, add)
                parts(lines, i, add)
            }
            chain["code"]?.let { code ->
                add("chain_size", listOfNotNull(chain["make"]?.ifEmpty { null }, code).joinToString(" ") + (chain["links"]?.let { " x $it" } ?: ""), chain["snippet"]!!)
            }
            plug["code"]?.let { code -> add("spark_plug_part", listOfNotNull(plug["make"]?.ifEmpty { null }, code).joinToString(" "), plug["snippet"]!!) }
            val text = SPLIT_WORD_RE.replace(lines.joinToString(" "), "")   // "brake pad thick- ness", split at the end of a line
            sentences(text, add)
            val pagePads = LinkedHashMap<String, Pair<String, String>>()
            padLimits(text, add, pagePads)
            for ((side, x) in pagePads) if (side !in pads) pads[side] = Triple(x.first, n + 1, x.second)
        }
        if (pads.isNotEmpty()) {
            val same = pads.values.map { it.first }.toSet().size == 1
            val value = if (!same) "Front ${pads["front"]!!.first}, rear ${pads["rear"]!!.first}"
            else pads.values.first().first + if (pads.size > 1) "" else " (${pads.keys.first()})"
            val at = pads["front"] ?: pads["rear"]!!
            found.add("brake_pad_wear_limit", value, at.second, at.third, 10)
        }
        return found.keys.mapValues { (_, opts) ->
            opts.values.sortedWith(compareBy<Opt>({ -it.score }, { it.page })).take(4).map { ManualFound(it.value, it.page, it.snippet) }
        }
    }

    /** Whether a value found by the general rules makes sense for a motorcycle. */
    fun plausible(key: String, value: String, snippet: String): Boolean = when {
        key.startsWith("bulb_") && re("""^\d{3}$""", false).containsMatchIn(value) -> value in setOf("158", "168", "194")   // "Brake light switches 160" is a page number
        key == "coolant_type" && value.lowercase().startsWith("see ") -> false   // "See Engine Coolant Recommendation"
        key == "oil_filter_part" && re("""\bwrench\b""").containsMatchIn(snippet) -> false   // "Oil filter wrench (Part No. 09915-40620)" is the tool
        key == "tire_pressure_front" || key == "tire_pressure_rear" -> {
            // "Front: 250 kPa (36 psi) Rear:": the number belongs to the word before it.
            val at = re("""^[\d.]+""", false).find(value)?.let { snippet.indexOf(it.value) } ?: -1
            val named = SIDE_WORD_RE.findAll(snippet.substring(0, maxOf(at, 0))).lastOrNull()?.value?.lowercase()
            named == null || named == key.substring(14)
        }
        key == "idle_speed" -> re("""^\d+""", false).find(value)!!.value.toInt() <= 2000   // "don't hold it above 2500 rpm" isn't the idle speed
        key == "sprocket_front" -> re("""\bsprocket""").containsMatchIn(snippet) && value.toInt() in 10..25
        key == "sprocket_rear" -> re("""\bsprocket""").containsMatchIn(snippet) && value.toInt() in 26..70
        else -> true
    }
}
