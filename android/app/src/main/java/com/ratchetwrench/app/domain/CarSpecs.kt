// CarSpecs.kt — the car, truck and SUV part of the owner's-manual reader, ON THE PHONE.
//
// A line-for-line port of server/app/car_specs.py (see there for how car manuals are laid out).  Both must give
// exactly the same result for every car case in catalog/manual_tests.json.  Change both together.
package com.ratchetwrench.app.domain

internal object CarSpecs {
    private fun re(p: String, ignoreCase: Boolean) = uRegex(p, ignoreCase)

    val LABELS: LinkedHashMap<String, String> = linkedMapOf(
        "oil_spec" to "Engine oil specification",
        "transfer_case_fluid_capacity" to "Transfer case fluid capacity",
        "wiper_size_rear" to "Wiper size — rear",
        "key_battery" to "Key fob battery",
        "tongue_weight" to "Trailer tongue weight (maximum)",
        "tread_depth_min" to "Tire tread — minimum depth",
        "length" to "Overall length",
        "width" to "Overall width",
        "height" to "Overall height",
        "engine_code" to "Engine model",
    )
    const val MAX_OPTIONS = 8   // one book can cover this many models or tire sizes

    private val SPLIT_START_RE = re("""(?m)^((?:[•▷–-]\s*)?[A-Za-z]{1,2})\n(?=[a-z])""", false)
    private val SPLIT_SURE_RE = re("""(?m)^[A-Z][a-z]\n(?=[a-z])""", false)
    private val ARROW_REF_RE = re("""(?m)(?<=[A-Za-z)”\"])[ ]{1,2}3[ ]{1,2}\d{1,3}(?=[\s.,;)]|$)|^3[ ]{1,2}\d{2,3}(?=[\s.,;)]|$)""", false)
    // "ﬁlter" in one letter, and the mark this phone's PDF reader leaves where a word was split at the end of a line.
    private val LIGATURES = mapOf("\uFB00" to "ff", "\uFB01" to "fi", "\uFB02" to "fl", "\uFB03" to "ffi", "\uFB04" to "ffl", "\uFFFE" to "")
    private val LIGATURE_RE = re("[\uFB00-\uFB04\uFFFE]", false)
    private val METRIC_US_RE = re("""^(.*?)\s*\b(\d{1,3}\.\d{1,2})\s*L\s+(\d{1,3}\.\d{1,2})\s*(qt|gal)\b""", true)
    private val CAPACITY_OF = listOf(
        "transfer_case_fluid_capacity" to re("""transfer\s+case""", true),
        "coolant_capacity" to re("""cooling\s+system|coolant""", true),
        "oil_capacity" to re("""engine\s+oil""", true),
        "transmission_fluid_capacity" to re("""transmission|transaxle""", true),
        "fuel_capacity" to re("""fuel\s+tank""", true),
    )
    private val SLASH_RE = re("""^(.+?),?\s+(?:approx\.\s+)?(lbs?/kg|in/mm|US\s+gal/lit(?:er|re)s?)\s+([\d,]+(?:\.\d+)?)/([\d,]+(?:\.\d+)?)$""", true)
    private val SLASH_OF = listOf(
        "gvwr" to re("""gross\s+vehicle\s+weight""", true),
        "gawr_front" to re("""front\s+axle\s+(?:weight|load)""", true),
        "gawr_rear" to re("""rear\s+axle\s+(?:weight|load)""", true),
        "payload_capacity" to re("""^payload""", true),
        "curb_weight" to re("""(?:curb|unladen)\s+weight""", true),
        "fuel_capacity" to re("""^fuel\s+tank""", true),
        "wheelbase" to re("""^wheelbase""", true),
        "length" to re("""^(?:overall\s+)?length$""", true),
        "height" to re("""^(?:overall\s+)?height$""", true),
        "width" to re("""^(?:overall\s+)?width(?:\s+without\s+mirrors)?$""", true),
    )
    private val MODEL_LINE_RE = re("""^(?=.{2,45}$)(?=.*[A-Za-z])(?=.*\d)[A-Z0-9][\w ,.+-]*$""", false)
    private val PART_ROW_RE = re("""^(.+?)\s+(\d{8})\s+([A-Z0-9][A-Z0-9-]{2,11})$""", false)
    private val PART_OF = listOf(
        "cabin_filter_part" to re("""(?:passenger\s+compartment|cabin)\s+air\s+filter""", true),
        "oil_filter_part" to re("""oil\s+filter""", true),
        "air_filter_part" to re("""air\s+(?:cleaner|filter)""", true),
        "spark_plug_part" to re("""spark\s+plug""", true),
    )
    private val REAR_WIPER_RE = re("""^Rear\s*[–-]\s*\d{2}\s*cm\s*\((\d{1,2})\s*in\)""", true)
    private val SIZE_ROW_RE = re("""^((?:P|LT)?\d{3}/\d{2}\s?Z?R\s?\d{2}\s\d{2,3}[A-Z])(?:\s+\((?:2WD|4WD|AWD)\))?\s+\d{3}\s*kPa\s*\(\d{2}\s*psi\)$""", true)
    private val OIL_GRADE_LINE_RE = re("""^SAE\s+(\d{1,2}W)-?(\d{2})\.?$""", true)
    private val FOOTNOTE_RE = re("""^\*(\d)\s?:\s?(.+)$""", false)
    private val OVERALL_RE = re("""^Overall\s+(length|width|height)(?:\*\d)?\s*(.*)$""", true)
    private val INCH_ROW_RE = re("""^(\d{2,3}\.\d)\s*in\.?\s*\([\d,]+\s*mm\)(?:\*(\d))?$""", true)
    private val GAL_ROW_RE = re("""^(\d{1,2}\.\d)\s*gal\.?\s*\((\d{2,3}\.\d)\s*L\b""", true)
    private val TIRE_BLOCK_RE = re("""^Tire\s+size\s+((?:P|LT)?\d{3}/\d{2}Z?R\d{2})\b""", true)
    private val SIDE_ROW_RE = re("""^[^A-Za-z0-9]*\b(front|rear|spare)\b\s*:?\s*(.*)$""", true)
    private val PSI_ROW_RE = re("""^(\d{2})\s*psi\b""", true)
    private val WHEEL_ROW_RE = re("""^Wheel\s+size\s+(\d{2})[^\dA-Za-z]+(\d{1,2}(?:\s?1/2|\.\d)?)\s?(J{1,2})\b""", true)
    private val BULB_ROW_RE = re("""^(.*?)\s*([—–\uE000-\uF8FF]|H\d{1,2}[A-Z]?|HB\d|HIR\d|D\d[SR]|\d{3,4}[A-Z]{0,2}|WY?\d{1,2}W)\s+\d[\d/.]*(?:\s+[A-Z])?$""", false)
    private val BULB_OF = listOf(
        "bulb_low_beam" to re("""low\s+beam""", true),
        "bulb_high_beam" to re("""high\s+beam""", true),
        "bulb_fog" to re("""\bfog\b""", true),
        "bulb_turn_front" to re("""front\s+turn\s+signal""", true),
        "bulb_turn_rear" to re("""rear\s+turn\s+signal""", true),
        "bulb_brake_tail" to re("""\b(?:stop|brake|tail)\b""", true),
        "bulb_reverse" to re("""back-?up|revers""", true),
        "bulb_license" to re("""licen[cs]e""", true),
    )
    private val PAD_LIMIT_RE = re("""\bBrake\s+pad\s+wear\s+limit\W*Front\W*[\d.]+\s*in\.\s*\((\d\.\d)\s*mm\)\W*Rear\W*[\d.]+\s*in\.\s*\((\d\.\d)\s*mm\)""", true)
    private val ENGINE_CODE_RES = listOf(
        re("""^Model\s+(\d\.\d)\s?L\s+[^(]{0,25}\(([A-Z0-9][A-Z0-9-]{3,11})\)$""", false),
        re("""^(\d\.\d)\s?L\s+[^(]{0,20}\bEngine\s+\(([A-Z0-9]{3})\)""", false),
    )
    private val OIL_BEST_RE = re("""\bRecommended\s+viscosity\s*:?\s*SAE\s+(\d{1,2}W)-?(\d{1,2})\b""", true)
    private val OIL_ELSE_RE = re("""\bIf\s+SAE\s+(\d{1,2}W-?\d{1,2})\s+is\s+not\s+available,\s+SAE\s+(\d{1,2}W)-?(\d{1,2})\b""", true)
    private val DOT_RE = re("""\bDOT\s?(3|4|5\.1)\b""", true)
    private val BAR_PSI_RE = re("""^(-|\d\.\d\s*/\s*\d{2})\s+(-|\d\.\d\s*/\s*\d{2})$""", false)
    private val SPARE_BAR_RE = re("""^\d\.\d\s*/\s*(\d{2})$""", false)
    private val SPACED_SIZE_RE = re("""(?:(Front|Rear)\s*:\s*)?(?<!T )\b(\d{3}/\d{2})\s?Z?R\s?(\d{2})\s+(\d{2,3})\s([A-Z])\b""", false)
    private val SPARE_SIZE_RE = re("""\bT\s?(\d{3}/\d{2})\s?R\s?(\d{2})\s+(\d{2,3})\s([A-Z])\b""", false)
    private val OIL_FOR_ENGINE_RE = re("""\bFor\s+the\s+([^.,;]{0,20}?\d\.\d\s?L[^.,;]{0,25}?)\s+engines?,?\s+use\s+(?:only\s+)?SAE\s+(\d{1,2}W)-?(\d{2})\b""", true)
    private val OIL_NOT_FOR_RE = re("""\bSAE\s+(\d{1,2}W)-?(\d{2})\s+is\s+not\s+suitable\s+for\s+the\s+([^.]{2,40}?)\s+(?:gasoline\s+|diesel\s+)?engines?\b""", true)
    private val OIL_SPEC_RE = re("""\bdexos\s?(?:\d|[DR]\b)|\bBMW\s+Longlife-\d{2}(?:\s+FE\+?)?|\bMB[\s-]*(?:Approval|Freigabe)?\s*229\.\d{1,2}\b|\bVW\s*50\d\s?\d{2}\b|\bJASO\s+GLV-\d\b|\bAPI\s+S[J-Z](?:-RC|\s+PLUS)?\b|\bILSAC\s+GF-\d[AB]?\b|\bWSS-M2C\d{3}-[A-Z]\d\b""", true)
    private val OCTANE_US_RE = re("""\bAKI\s+(\d{2})\b|\boctane\s+rating\s+\(R\s?\+\s?M\)\s?/\s?2\s+of\s+(\d{2})\s+or\s+(?:greater|higher)\s+is\s+recommended|\boctane\s+rating\s+(?:of\s+)?(\d{2})\s+\(Research""", true)
    private val FUEL_ENGINE_RE = re("""^Recommended\s+Fuel\s+\(([^)]{2,40})\)$""", true)
    private val COOLANT_NAME_RE = re("""\b(DEX-?COOL|BMW\s+LC-\d{2}|G12\s?evo|G13|G48|G05)\b""", true)
    private val BOLT_TORQUE_RE = re("""\b(?:lug|wheel)\s+(?:nuts?|bolts?)\b[^•]{0,90}?\btorque\s+(?:is|of|to|:)\s*(\d{2,3})\s*(?:lbs?f?[\s·.-]?ft|ft[\s·.-]?lbs?f?)\b""", true)
    private val TONGUE_RE = re("""\bmaximum\s+(?:trailer\s+)?tongue\s+(?:weight|load)\s+of\s+[\d,.]+\s*kg\s*\(([\d,]{3,6})\s*lbs?\)""", true)
    private val KEY_CELL_RE = re("""\bCR\s?(\d{4})\b""", false)
    private val TREAD_RE = re("""\bwear\s+(?:indicator|bar)s?\b[^.]{0,60}(?:\.\d[^.]{0,20}){0,2}?\b(0\.0\d{1,2})\s*in(?:ch(?:es)?|\.)?\s*/\s*(1\.\d)\s*mm\b""", true)
    private val ALL_LED_RE = re("""\bAll\s+(?:headlights\s+and\s+lights|exterior\s+lights|lights)\s+are\s+(?:made\s+)?(?:using\s+)?LEDs?\b([^.]*)""", true)
    private val FURNITURE_RE = re("""^(?:\d{1,4}|Seite\s+\d+|Online\s+Edition\b.*)$""", true)
    private val LEADER_RE = re("""(?:\.\s?){4,}""", false)
    private val PRESSURE_PLACE_RE = re("""\bsealant\b|\bhigh[\s-]+speed\s+operation\b|\bcompressor\b|\btire\s+inflator\b|\bplacard\s+pressure\s+values\b""", true)
    private val PAYLOAD_EXAMPLE_RE = re("""\bexample\b|\bavailable\s+cargo\s+and\s+luggage\b|\bamount\s+equals\b|\bXXX\b|\bx\s*150\b|=\s*[\d,]+\s*lb""", true)
    private val NOT_TOWING_RE = re("""\btongue\b|\bweight[\s-]distributing\b|\bguidelines?\b""", true)
    private val FLUID_TABLE_RE = re("""Recommended\s+Fluids/Lubricants""", false)
    private val FLUID_ROW_RE = re("""^(.*?)\s*\b(\d{1,3}(?:\.\d{1,3})?)\s*L\s+(\d{1,3}(?:\.\d{1,3})?)\s*(qt|gal)\b(.*)$""", true)
    private val FLUID_OF = listOf(
        "fuel_capacity" to re("""^fuel\b""", true),
        "oil_capacity" to re("""\bwith\s+oil\s+filter""", true),
        "coolant_capacity" to re("""\bengine\s+coolant\b""", true),
        "transmission_fluid_capacity" to re("""\btransaxle\b|\b(?:CVT|transmission)\s+fluid""", true),
        "transfer_case_fluid_capacity" to re("""\btransfer\b""", true),
        "washer_fluid_capacity" to re("""\bwasher\b""", true),
    )
    private val NISSAN_ATF_RE = re("""\bGenuine\s+(NISSAN\s+(?:Matic\s+\w+(?:\s+ATF)?|CVT\s+Fluid\s+NS-?\d))\b""", true)
    private val NISSAN_COOLANT_RE = re("""\bGenuine\s+(NISSAN\s+Long\s+Life\s+Antifreeze/Coolant(?:\s+\((?:blue|green)\))?)""", true)
    private val LENGTH_ROW_RE = re("""^(?:Overall\s+(length|width|height)|(Wheelbase))\s+in\s+\(mm\)\s+(\d{2,3}\.\d)\s+\([\d,]+\)$""", true)
    private val ENGINE_ROW_RE = re("""^Engine\s+model\s+([A-Z0-9]{3,10})$""", false)
    private val RIM_ROW_RE = re("""^(?:Conventional\s+)?(\d{2})\s*x\s*(\d{1,2}(?:\.\d)?)\s?(J{1,2})\s+\d\.\d{1,2}\s*\(\d{2}\)$""", true)
    private val TIRE_ROW_RE = re("""^(?:Conventional\s+)?(?:P|LT)?(\d{3}/\d{2}Z?R\d{2}\s\d{2,3}[A-Z])\s+(\d{2})\s*\(\d{3}\)$""", true)
    private val BATTERY_ROW_RE = re("""^Type\s+(LN?\d|H\d|\d{2}[A-Z]{0,2})\b""", true)
    private val CCA_ROW_RE = re("""^CCA\s+\((EN|SAE)\)\s+(\d{3,4})\s*A$""", false)
    private val NUT_TORQUE_RE = re("""\bWheel\s+nut\s+tightening\s+torque\s*:?\s*(\d{2,3})\s+to\s+(\d{2,3})\s*ft-?lb""", true)
    private val CHART_LOAD_RE = re("""\bMaximum\s+(Towing\s+Capacity|Tongue\s+Load)(?:\s?\*\d)?\s+([\d,]{3,6})\s*lb\b""", true)
    private val TREAD_FRACTION_RE = re("""\btread\s+is\s+worn\s+down\s+to\s+(1/16)\s+inch\s+\((1\.\d)\s*mm\)""", true)
    private val WEIGHED_EXAMPLE_RE = re("""\bcertifica-?\s*tion\s+label\s*-\s*[\d,]|[−]\s*[\d,]+\s*lb""", true)
    // Kia and Hyundai's specification pages
    private val KIA_ENGINES_RE = re("""^Item\s+((?:\d\.\d\s?L?\s+(?:T-?GDI|(?:Turbo\s+)?GDI|MPI)\s*){1,6})$""", true)
    private val KIA_ENGINE_RE = re("""(\d\.\d)\s?L?\s+(T-?GDI|(?:Turbo\s+)?GDI|MPI)""", true)
    private val KIA_FLUIDS_RE = re("""\bLubricant\s+Volume\s+Classification\b""", true)
    // Groups: 1 the item, 2 an engine, 3 a gearbox, 4-7 an amount (low, high, unit, litres).
    private val KIA_FLUID_RE = re(
        """(\bEngine\s+oil\b(?=[^.]{0,60}(?:drain|refill|\d\s*US))|\bManual\s+transaxle\s+fluid|\bAutomatic\s+transaxle\s+fluid|\bCoolant\b(?=\s+(?:MPI|GDI|Turbo|\d|M/T|A/T))""" +
        """|\bBrake\s?/\s?clutch\s+fluid|\bFuel\b(?=\s+\d)|\bRear\s+differential\s+oil|\bTransfer\s+case\s+oil)""" +
        """|((?<![\w/])(?:\d\.\d\s?L?\s+)?(?:MPI\s?/\s?GDI|Turbo\s+GDI|T-?GDI|MPI|GDI))\s+engine\b|(?<![\w/])([MA]/T)(?![\w/])""" +
        """|(\d{1,2}(?:\.\d{1,2})?)(?:\s?~\s?(\d{1,2}(?:\.\d{1,2})?))?\s*US\s*(qt|gal)\.?\s*\(\s*(\d{1,3}(?:\.\d{1,2})?(?:\s?~\s?\d{1,2}(?:\.\d{1,2})?)?)\s*l""", true)
    private val KIA_FLUID_OF = listOf(
        "oil_capacity" to re("""^engine""", true), "manual_transmission_oil_capacity" to re("""^manual""", true),
        "transmission_fluid_capacity" to re("""^automatic""", true), "coolant_capacity" to re("""^coolant""", true),
        "fuel_capacity" to re("""^fuel""", true), "transfer_case_fluid_capacity" to re("""^transfer""", true),
    )
    private val KIA_GEAR_OIL_RE = re("""\bAPI\s+(GL-[3-5])[^.]{0,20}?SAE\s+(\d{2}W)\s?[/-]\s?(\d{2,3})\b""", true)
    private val KIA_BRAKE_DOT_RE = re("""\bDOT[\s-]?(3|4)\b""", true)
    private val KIA_COOLANT_RE = re("""\b(Ethylene[\s-]+glycol\s+based?\s+coolant(?:\s+for\s+alumini?um\s+radiators?)?)""", true)
    private val KIA_OIL_FOR_RE = re("""\bEngine\s+Oil\s*\(([^)]{2,24})\)\s*\*(\d)""", true)
    private val KIA_OIL_RE = re("""\*(\d)\s*\.?\s*For\s+better\s+fuel\s+economy[^.]{0,80}?viscosity\s+grade\s+(?:SAE\s+)?(\d{1,2}W)-?(\d{2})\s*(?:\((API\s+S[A-Z])?)?""", true)
    private val KIA_SIZE_RE = re("""^(Overall\s+(?:length|width|height)|Wheelbase)(?:\s+(\d{2,3}\.\d)\s*\([\d,]+\))?$""", true)
    private val KIA_BODY_ROW_RE = re("""^(\D{0,3}\d\s*Door|Sedan|Hatchback|Coupe|Wagon|Koup)\s+(\d{2,3}\.\d)\s*\([\d,]+\)$""", true)
    private val KIA_BODY_RE = re("""\d\s*Door|Sedan|Hatchback|Coupe|Wagon|Koup""", true)
    private val KIA_WEIGHT_RE = re("""^([MA]/T)((?:\s+\d,\d{3}\s*\(\d,\d{3}\))+)$""", false)
    private val KIA_WEIGHT_CELL_RE = re("""(\d,\d{3})\s*\(""", false)
    private val KIA_TIRE_RE = re("""^P?(\d{3}/\d{2})\s?R(\d{2})(\s\d{2,3}[A-Z])?\s+(\d{1,2}(?:\.\d)?)\s?(J{1,2})\s?[x×]\s?(\d{2})\b""", true)
    private val KIA_SPARE_RE = re("""\b(T\d{3}/\d{2}\s?[DR]\s?\d{2}(?:\s\d{2,3}[A-Z])?)\s+\d(?:\.\d)?\s?T\s?[x×]\s?\d{2}\s+\d{3}\s*\((\d{2})\)""", true)
    private val KIA_SPARE_GAP_RE = re("""(?<=\d)\s(?=[DR])|(?<=[DR])\s""", false)
    private val KIA_PRESSURE_RE = re("""(?:^|\s)\d{3}\s*\((\d{2})\)\s+\d{3}\s*\((\d{2})\)\s+\d{3}\s*\(\d{2}\)\s+\d{3}\s*\(\d{2}\)""", false)
    private val KIA_NUT_RE = re("""\bwheel\s+nut\s+tightening\s+torque\b[^•]{0,60}?(\d{2,3})\s?~\s?(\d{2,3})\s*lb\W{0,2}ft\b""", true)
    private val KIA_BULB_RE = re("""^(.*?[A-Za-z)].*?)\s*\*?\s+(?:\d{1,3}(?:/\d{1,2})?|LED)\s+([A-Z]{1,3}\d{1,2}(?:[A-Z]{1,2})?(?:/\d{1,2}W?)?|LED)$""", false)
    private val KIA_BULB_OF = listOf(
        "bulb_low_beam" to re("""headlamps?\s*\(low""", true), "bulb_high_beam" to re("""headlamps?\s*\(high""", true),
    ) + BULB_OF.drop(2)
    private val KIA_TURBO_RE = re("""^T-?GDI$""", true)
    private val KIA_INCHES_RE = re("""^Item\s+in\s*\(mm\)$""", true)
    private val KIA_PRESSURES_RE = re("""\bInflation\s+pressure\s+kPa\s*\(psi\)""", true)
    private val KIA_WATTS_RE = re("""^bulb\s+wattage$""", true)
    private val KIA_GVWR_RE = re("""\bGross\s+vehicle\s+weight\s+lbs?\.?\s*\(kg\)""", true)
    private val PUMP_OCTANE_RE = re("""\bpump\s+octane\s+(?:number|rating)[^.;]{0,24}?\bof\s+(\d{2})\b""", true)
    private val TILDE_RE = re("""\s?~\s?""", false)
    private val SLASHES_RE = re("""\s?/\s?""", false)
    private val HIGH_MOUNTED_RE = re("""high\s+mounted""", true)
    private val SIDE_NAMED_RE = re("""\((outside|inside)\)""", true)
    private val HID_RE = re("""\bHID\b""", false)
    private val DIGIT_RE = re("""\d""", false)
    private val SIZE_GAP_RE = re("""\s+(?=Z?R|\d{2}\s)""", true)
    private val OIL_STD_BEFORE_RE = re("""\b(API\s+S[A-Z]|ILSAC\s+GF-?\d[A-Z]?)\b[^.]{0,40}$""", true)
    private val LED_KEYS = listOf("bulb_low_beam", "bulb_fog", "bulb_turn_front", "bulb_turn_rear", "bulb_brake_tail", "bulb_reverse", "bulb_license")
    private val BULB_NUMBERS = setOf("158", "161", "168", "175", "192", "194", "579", "882", "885", "889", "893", "899", "904", "906", "912", "916", "921", "922")

    private val WIPER_RE = re("""\bwiper""", true)
    private val VISC_GRADE_RE = re("""viscosity\s+grade""", true)
    private val HYPHEN_RE = re("""(?<=[a-z])- (?=[a-z])""", false)
    private val SPACE_RE = re("""\s+""", false)

    class Option(val value: String, val page: Int, val snippet: String, val labels: MutableList<String> = mutableListOf(), val rank: Int = 0)

    private class State(var on: Boolean = false, var model: String = "", var sizes: String = "", var size: String = "")

    private class Found {
        val keys = LinkedHashMap<String, LinkedHashMap<String, Option>>()

        fun add(key: String, value: String?, page: Int, snippet: String, label: String = "", rank: Int = 0) {
            if (value.isNullOrEmpty()) return
            val o = keys.getOrPut(key) { LinkedHashMap() }.getOrPut(SPACE_RE.replace(value.lowercase(), "")) { Option(value, page, snippet.take(220), rank = rank) }
            if (label.isEmpty() || label in o.labels) return
            val at = label.indexOf(": ")
            val head = if (at >= 0) label.substring(0, at) else label
            val same = if (at < 0) -1 else o.labels.indexOfFirst { it.startsWith("$head: ") }
            if (same < 0) o.labels += label
            else {   // "540i: 245/45R18" and "540i: 245/40R19" are one label
                val have = o.labels[same].substring(head.length + 2).split(", ")
                o.labels[same] = "$head: " + (have + label.substring(at + 2).split(", ")).distinct().joinToString(", ")
            }
        }
    }

    private fun MatchResult.g(i: Int): String = groups[i]?.value ?: ""
    /** Python's re.match: at the start of the text only. */
    private fun at(r: Regex, s: String): MatchResult? = r.find(s)?.takeIf { it.range.first == 0 }
    private fun has(p: String, s: String) = re(p, true).containsMatchIn(s)
    private fun span(lines: List<String>, from: Int, to: Int) = lines.subList(maxOf(0, from), minOf(to, lines.size)).joinToString(" ")
    private fun join(lines: List<String>) = HYPHEN_RE.replace(lines.joinToString(" "), "")
    private fun around(text: String, m: MatchResult) = text.substring(maxOf(0, m.range.first - 40), minOf(text.length, m.range.last + 101)).trim()
    private fun keyOf(of: List<Pair<String, Regex>>, s: String): String? = of.firstOrNull { it.second.containsMatchIn(s) }?.first

    /** Undo faults some PDFs have on every page; a document without them is left exactly as it is. */
    fun repair(pages0: List<String>): List<String> {
        var pages = pages0
        if (pages.any { LIGATURE_RE.containsMatchIn(it) }) pages = pages.map { LIGATURE_RE.replace(it) { m -> LIGATURES.getValue(m.value) } }
        if (pages.count { SPLIT_SURE_RE.containsMatchIn(it) } >= maxOf(2, pages.size / 20)) pages = pages.map { SPLIT_START_RE.replace(it) { m -> m.g(1) } }
        if (pages.count { ARROW_REF_RE.containsMatchIn(it) } >= maxOf(3, pages.size / 10)) pages = pages.map { ARROW_REF_RE.replace(it, "") }
        return pages
    }

    /** Tables with one row per line. */
    private fun rows(lines: List<String>, page: Int, found: Found) {
        var item: String? = null      // the heading the capacity rows are under
        var model = ""
        var part: String? = null
        val acdelco = lines.any { "ACDelco" in it }
        val wipers = lines.any { WIPER_RE.containsMatchIn(it) }
        val fluids = lines.any { FLUID_TABLE_RE.containsMatchIn(it) }   // that table has a reader of its own
        for ((i, line) in lines.withIndex()) {
            if (LEADER_RE.containsMatchIn(line)) continue
            val snippet = span(lines, i - 1, i + 2)
            val m = if (fluids) null else at(METRIC_US_RE, line)
            if (m != null) {
                val name = m.g(1).trim(' ', '*', ':')
                val own = keyOf(CAPACITY_OF, name)
                val key = own ?: item
                if (key != null) found.add(key, "${m.g(3)} ${m.g(4).lowercase()} (${m.g(2)} L)", page, snippet, if (own != null) "" else name)
                continue
            }
            if (!DIGIT_RE.containsMatchIn(line) && line.length <= 45) item = keyOf(CAPACITY_OF, line)
            val s = at(SLASH_RE, line)
            if (s != null) {
                val key = keyOf(SLASH_OF, s.g(1))
                val unit = s.g(2).lowercase(); val us = s.g(3); val metric = s.g(4)
                if (key != null) {
                    val n = us.replace(",", "")
                    val value = when {
                        unit.startsWith("lb") -> if (key.startsWith("g")) n else "$n lb"
                        unit.startsWith("in") -> "$n in"
                        else -> "$us gal ($metric L)"
                    }
                    found.add(key, value, page, snippet, model)
                }
                continue
            }
            if (at(MODEL_LINE_RE, line) != null && at(FURNITURE_RE, line) == null) model = if (has("""\bseries\b""", line)) "" else line.trimEnd('.')
            if (acdelco) {
                val r = at(PART_ROW_RE, line)
                val own = keyOf(PART_OF, r?.g(1) ?: line)
                if (r != null) {
                    val key = own ?: part
                    if (key != null) {
                        val label = if (key == "air_filter_part") r.g(1) else ""
                        found.add(key, "ACDelco ${r.g(3)}", page, line, label)
                        found.add(key, "GM ${r.g(2)}", page, line, label, rank = 1)
                    }
                } else if (line.length <= 45) part = own
            }
            if (wipers) at(REAR_WIPER_RE, line)?.let { found.add("wiper_size_rear", "${it.g(1)} in", page, snippet) }
            at(SIZE_ROW_RE, line)?.let { t ->
                val size = SIZE_GAP_RE.replace(t.g(1), "").uppercase()
                for (side in listOf("front", "rear")) found.add("tire_size_$side", size, page, snippet)
            }
            val g = at(OIL_GRADE_LINE_RE, line)
            if (g != null && lines.subList(maxOf(0, i - 4), i).any { VISC_GRADE_RE.containsMatchIn(it) }) {
                val grade = "${g.g(1).uppercase()}-${g.g(2)}"
                val no = OIL_NOT_FOR_RE.findAll(join(lines)).firstOrNull { "${it.g(1).uppercase()}-${it.g(2)}" == grade }
                found.add("oil_type", grade, page, span(lines, i - 1, i + 4), if (no != null) "not for the ${no.g(3)} engine" else "")
            }
        }
    }

    /** Tire pressures per model and size, in bar/PSI (BMW).  Only the everyday table is read, not the one for over 100 mph.
     *  The table goes on over several pages, so the model and the tires waiting for their pressure are kept in [state]. */
    private fun tireTable(lines: List<String>, page: Int, state: State, found: Found) {
        for ((i, line) in lines.withIndex()) {
            if (has("""^tire\s+pressure\s+values\s+up\s+to\b""", line)) { state.on = true; state.model = ""; state.sizes = ""; continue }
            if (has("""^tire\s+(?:inflation\s+)?pressure(?:s|\s+values)\s+(?:at\s+maximum|over)\b""", line)) state.on = false
            if (!state.on || at(FURNITURE_RE, line) != null) continue
            if (has("""^tire\s+size\s+pressure\b""", line)) {
                val before = if (i > 0) lines[i - 1] else ""
                if (at(MODEL_LINE_RE, before) != null && !has("""\d\s*/\s*\d""", before)) { state.model = before; state.sizes = "" }
                continue
            }
            val sides = at(BAR_PSI_RE, line)
            val spare = at(SPARE_BAR_RE, line)
            if (sides == null && spare == null) { state.sizes = "${state.sizes} $line".trim().takeLast(400); continue }
            val text = state.sizes
            state.sizes = ""
            if (spare != null) {
                val t = SPARE_SIZE_RE.find(text)
                if (t != null) {
                    found.add("tire_size_spare", "T${t.g(1)}R${t.g(2)} ${t.g(3)}${t.g(4)}", page, text.takeLast(200))
                    found.add("tire_pressure_spare", "${spare.g(1)} psi", page, "$text $line".takeLast(200))
                }
                continue
            }
            val sizes = SPACED_SIZE_RE.findAll(text).map { "${it.g(2)}R${it.g(3)} ${it.g(4)}${it.g(5)}" }.toList()
            val firsts = sizes.map { it.substringBefore(" ") }.distinct()
            val short = firsts.joinToString(", ")
            for ((side, cell) in listOf("front" to sides!!.g(1), "rear" to sides.g(2))) {
                if (cell == "-" || sizes.isEmpty()) continue
                // One entry per size: the all-season, winter and summer tires differ only in their speed letter.
                for (size in firsts) {
                    val have = found.keys["tire_size_$side"]?.values?.firstOrNull { it.value.substringBefore(" ") == size }?.value
                    found.add("tire_size_$side", have ?: sizes.first { it.substringBefore(" ") == size }, page, "$text $line".takeLast(200), state.model)
                }
                found.add("tire_pressure_$side", "${cell.split("/")[1].trim()} psi", page, "$text $line".takeLast(200),
                    if (state.model.isNotEmpty()) "${state.model}: $short" else short)
            }
        }
    }

    /** Toyota's maintenance data: a heading, then its value or values on the lines below, each marked for a version. */
    private fun dataPage(lines: List<String>, page: Int, state: State, found: Found) {
        val notes = lines.mapNotNull { at(FOOTNOTE_RE, it) }.associate { it.g(1) to it.g(2) }
        var overall = ""; var tank = 0; var side = ""
        var bulbs = false; var name = ""; var brakes = 0
        for ((i, line) in lines.withIndex()) {
            val snippet = span(lines, i - 2, i + 2)
            val o = at(OVERALL_RE, line)
            if (o != null) overall = o.g(1).lowercase()
            val v = at(INCH_ROW_RE, if (o != null) o.g(2) else line)
            if (v != null && overall.isNotEmpty()) found.add(overall, "${v.g(1)} in", page, snippet, notes[v.g(2)] ?: "")
            else if (o == null) overall = ""
            if (has("""^fuel\s+tank\s+capacity\b""", line)) tank = i + 1
            val g = at(GAL_ROW_RE, line)
            if (g != null && tank > 0 && i < tank + 7) {
                val before = lines[i - 1]
                val label = if (has("""\b(?:vehicles?|models?|wheel\s*base)\b|\b\d\.\d\s?L\b|\bdrive\b""", before)) re("""^\W+""", false).replace(before, "").trimEnd('.') else ""
                tank = i + 1
                found.add("fuel_capacity", "${g.g(1)} gal (${g.g(2)} L)", page, snippet, label)
            }
            val t = at(TIRE_BLOCK_RE, line)
            if (t != null) { state.size = t.g(1).uppercase(); side = "" }   // the last tire's wheel can be on the next page
            else if (state.size.isNotEmpty() && has("""^light\s+bulbs""", line)) state.size = ""
            else if (state.size.isNotEmpty()) {
                val r = at(SIDE_ROW_RE, line)
                if (r != null) side = r.g(1).lowercase()
                val p = at(PSI_ROW_RE, if (r != null) r.g(2) else line)
                if (p != null && side.isNotEmpty()) {
                    found.add("tire_pressure_$side", "${p.g(1)} psi", page, snippet, if (side == "spare") "" else state.size)
                    side = ""
                }
                at(WHEEL_ROW_RE, line)?.let { w ->
                    for (end in listOf("front", "rear")) found.add("rim_size_$end", "${w.g(1)} x ${w.g(2)}${w.g(3).uppercase()}", page, snippet, state.size)
                }
            }
            if (has("""^light\s+bulbs\s+bulb\s+no""", line)) { bulbs = true; name = "" }
            else if (bulbs) {
                val b = at(BULB_ROW_RE, line)
                if (b != null) {
                    val whole = "$name ${b.g(1)}".trim()
                    val key = keyOf(BULB_OF, whole)
                    if (key != null && b.g(2)[0].isLetterOrDigit()) found.add(key, b.g(2), page, "$whole ${line.substring(b.g(1).length).trim()}")
                    name = ""
                } else name = "$name $line".trim().takeLast(200)
            }
            for (rx in ENGINE_CODE_RES) {
                val c = at(rx, line) ?: continue
                if (c.g(2).any { it in 'A'..'Z' } && DIGIT_RE.containsMatchIn(c.g(2))) found.add("engine_code", c.g(2), page, snippet, "${c.g(1)}L")
            }
            if (has("""^brakes?$""", line)) brakes = i + 1
            if (brakes > 0 && i < brakes + 25 && has("""FMVSS|fluid""", line)) {
                for (d in DOT_RE.findAll(line)) found.add("brake_fluid_type", "DOT ${d.g(1)}", page, snippet)
            }
        }
    }

    /** Nissan's fluid table, specification pages and towing chart. */
    private fun nissan(lines: List<String>, page: Int, found: Found) {
        val text = join(lines)
        if (lines.any { FLUID_TABLE_RE.containsMatchIn(it) }) {
            for ((i, line) in lines.withIndex()) {
                val snippet = span(lines, i - 2, i + 2)
                val m = at(FLUID_ROW_RE, line)
                if (m != null) {
                    // The item's name is on the row, or on the two lines above when the row holds only the amounts.
                    val name = if (m.g(1).length >= 3) m.g(1) else span(lines, i - 2, i)
                    val key = keyOf(FLUID_OF, name)
                    if (key != null) {
                        val label = re("""\b(front|rear)\s+transaxle\b""", true).find(name)?.value?.lowercase() ?: ""
                        found.add(key, "${m.g(3)} ${m.g(4).lowercase()} (${m.g(2)} L)", page, snippet, label)
                        if (key == "transmission_fluid_capacity") NISSAN_ATF_RE.find(m.g(5))?.let {
                            found.add("transmission_fluid_type", SPACE_RE.replace(it.g(1), " "), page, snippet)
                        }
                    }
                }
                if (has("""\bbrake\s+fluid\b""", line)) for (d in DOT_RE.findAll(line)) found.add("brake_fluid_type", "DOT ${d.g(1)}", page, snippet)
            }
            for (m in NISSAN_COOLANT_RE.findAll(text)) found.add("coolant_type", SPACE_RE.replace(m.g(1), " "), page, around(text, m))
        }
        var battery = 0
        for ((i, line) in lines.withIndex()) {
            val snippet = span(lines, i - 1, i + 2)
            at(LENGTH_ROW_RE, line)?.let { found.add(it.g(1).ifEmpty { it.g(2) }.lowercase(), "${it.g(3)} in", page, snippet) }
            at(ENGINE_ROW_RE, line)?.let { m ->
                if (m.g(1).any { it in 'A'..'Z' } && DIGIT_RE.containsMatchIn(m.g(1))) found.add("engine_code", m.g(1), page, snippet)
            }
            at(RIM_ROW_RE, line)?.let { m ->
                for (end in listOf("front", "rear")) found.add("rim_size_$end", "${m.g(1)} x ${m.g(2)}${m.g(3).uppercase()}", page, snippet)
            }
            at(TIRE_ROW_RE, line)?.let { m ->
                for (end in listOf("front", "rear")) {
                    found.add("tire_size_$end", m.g(1).uppercase(), page, snippet)
                    found.add("tire_pressure_$end", "${m.g(2)} psi", page, snippet)
                }
            }
            if (has("""^12-volt\s+battery$""", line)) battery = i + 1
            if (battery > 0 && i < battery + 4) {
                at(BATTERY_ROW_RE, line)?.let { found.add("battery_group", it.g(1).uppercase(), page, snippet) }
                at(CCA_ROW_RE, line)?.let { found.add("battery_cca", "${it.g(2)} CCA" + (if (it.g(1) == "EN") " (EN)" else ""), page, snippet) }
            }
        }
        NUT_TORQUE_RE.find(text)?.let { found.add("lug_nut_torque", "${it.g(1)}–${it.g(2)} ft-lb", page, around(text, it)) }
        for (m in CHART_LOAD_RE.findAll(text)) {
            val key = if (m.g(1).lowercase().startsWith("towing")) "towing_capacity" else "tongue_weight"
            found.add(key, "${m.g(2).replace(",", "")} lb", page, around(text, m))
        }
        TREAD_FRACTION_RE.find(text)?.let { found.add("tread_depth_min", "${it.g(2)} mm (${it.g(1)} in)", page, around(text, it)) }
    }

    /** "MPI/GDI" -> "1.8L MPI, 2.0L GDI": the book's name for an engine, with the sizes its own table gives. */
    private fun kiaEngine(raw: String, engines: Map<String, List<String>>): String {
        val names = raw.split(SLASHES_RE).flatMap { engines[KIA_TURBO_RE.replace(SPACE_RE.replace(it.trim().uppercase(), " "), "TURBO GDI")] ?: emptyList() }
        return names.joinToString(", ").ifEmpty { SPACE_RE.replace(raw.trim(), " ") }
    }

    private fun kiaEngines(pages: List<List<String>>): Map<String, List<String>> {
        val out = LinkedHashMap<String, MutableList<String>>()
        for (lines in pages) for (line in lines) {
            val m = at(KIA_ENGINES_RE, line) ?: continue
            for (e in KIA_ENGINE_RE.findAll(m.g(1))) {
                val kind = KIA_TURBO_RE.replace(SPACE_RE.replace(e.g(2), " "), "Turbo GDI")
                val have = out.getOrPut(kind.uppercase()) { mutableListOf() }
                val name = "${e.g(1)}L $kind"
                if (name !in have) have += name
            }
        }
        return out
    }

    private fun kia(lines: List<String>, page: Int, engines: Map<String, List<String>>, found: Found) {
        val text = join(lines)
        val gearbox = mapOf("M/T" to "manual transmission", "A/T" to "automatic transmission")
        if (KIA_FLUIDS_RE.containsMatchIn(text)) {
            var key: String? = null; var engine = ""; var gears = ""
            for (m in KIA_FLUID_RE.findAll(text)) {
                if (m.g(1).isNotEmpty()) {
                    val item = m.g(1); engine = ""; gears = ""
                    key = keyOf(KIA_FLUID_OF, item)
                    val after = text.substring(m.range.last + 1).take(260)
                    val g = if (key == "manual_transmission_oil_capacity") KIA_GEAR_OIL_RE.find(after) else null
                    if (g != null) found.add("manual_transmission_oil_type", "${g.g(2).uppercase()}-${g.g(3)} ${g.g(1).uppercase()}", page, around(text, m))
                    if (item.lowercase().startsWith("brake")) for (d in KIA_BRAKE_DOT_RE.findAll(after.take(80))) found.add("brake_fluid_type", "DOT ${d.g(1)}", page, around(text, m))
                } else if (m.g(2).isNotEmpty()) { engine = kiaEngine(m.g(2), engines); gears = "" }
                else if (m.g(3).isNotEmpty()) gears = gearbox.getValue(m.g(3).uppercase())
                else if (key != null) {
                    val us = m.g(4) + (if (m.g(5).isNotEmpty()) "–${m.g(5)}" else "")
                    found.add(key, "$us ${m.g(6).lowercase()} (${TILDE_RE.replace(m.g(7), "–")} L)", page, around(text, m),
                        listOf(engine, gears).filter { it.isNotEmpty() }.joinToString("; "))
                }
            }
            KIA_COOLANT_RE.find(text)?.let { found.add("coolant_type", SPACE_RE.replace(it.g(1), " "), page, around(text, it)) }
        }
        val which = KIA_OIL_FOR_RE.findAll(text).associate { it.g(2) to kiaEngine(it.g(1), engines) }
        for (m in KIA_OIL_RE.findAll(text)) {
            val std = if (m.g(4).isNotEmpty()) " (${SPACE_RE.replace(m.g(4), " ").uppercase()})" else ""
            found.add("oil_type", "${m.g(2).uppercase()}-${m.g(3)}$std", page, around(text, m), which[m.g(1)] ?: "")
        }
        KIA_NUT_RE.find(text)?.let { found.add("lug_nut_torque", "${it.g(1)}–${it.g(2)} ft-lb", page, around(text, it)) }
        PUMP_OCTANE_RE.find(text)?.let { if (it.g(1).toInt() in 80..100) found.add("fuel_type", "${it.g(1)} octane", page, around(text, it)) }
        val sizes = lines.any { KIA_INCHES_RE.containsMatchIn(it) }
        val tires = KIA_PRESSURES_RE.containsMatchIn(text)
        val bulbs = lines.any { KIA_WATTS_RE.containsMatchIn(it) }
        val weights = KIA_GVWR_RE.containsMatchIn(text)
        var size = ""; var cars = emptyList<String>(); var bodies = emptyList<String>()
        for ((i, line) in lines.withIndex()) {
            val snippet = span(lines, i - 1, i + 2)
            val s = if (sizes) at(KIA_SIZE_RE, line) else null
            val b = if (sizes && size.isNotEmpty() && s == null) at(KIA_BODY_ROW_RE, line) else null
            if (s != null) {
                size = s.g(1).split(SPACE_RE).last().lowercase()
                found.add(size, if (s.g(2).isNotEmpty()) "${s.g(2)} in" else null, page, snippet)
            } else if (b != null) found.add(size, "${b.g(2)} in", page, snippet, b.g(1))
            else size = ""
            if (tires) {
                at(KIA_TIRE_RE, line)?.let { t ->
                    val name = "${t.g(1)}R${t.g(2)}"
                    for (end in listOf("front", "rear")) {
                        found.add("tire_size_$end", name + t.g(3).uppercase(), page, snippet)
                        found.add("rim_size_$end", "${t.g(6)} x ${t.g(4)}${t.g(5).uppercase()}", page, snippet, name)
                    }
                }
                val spare = KIA_SPARE_RE.find(line)
                if (spare != null) {
                    found.add("tire_size_spare", KIA_SPARE_GAP_RE.replace(spare.g(1).uppercase(), ""), page, snippet)
                    found.add("tire_pressure_spare", "${spare.g(2)} psi", page, snippet)
                } else KIA_PRESSURE_RE.find(line)?.let { t ->
                    found.add("tire_pressure_front", "${t.g(1)} psi", page, snippet)
                    found.add("tire_pressure_rear", "${t.g(2)} psi", page, snippet)
                }
            }
            if (bulbs) {
                val t = at(KIA_BULB_RE, line)
                val key = if (t != null && !HIGH_MOUNTED_RE.containsMatchIn(t.g(1))) keyOf(KIA_BULB_OF, t.g(1)) else null
                if (t != null && key != null) {
                    val led = t.g(2) == "LED"
                    val label = listOf(SIDE_NAMED_RE.find(t.g(1))?.g(1)?.lowercase() ?: "", if (led) "LED type" else "", if (HID_RE.containsMatchIn(t.g(1))) "HID" else "")
                        .filter { it.isNotEmpty() }.joinToString(", ")
                    found.add(key, t.g(2), page, line, label, rank = if (led || label == "HID") 1 else 0)
                }
            }
            if (weights) {
                val e = KIA_ENGINE_RE.findAll(line).map { "${it.g(1)}L ${SPACE_RE.replace(it.g(2), " ")}" }.toList()
                if (e.isNotEmpty()) cars = e
                val here = KIA_BODY_RE.findAll(line).map { it.value }.toList()
                if (here.size >= 2) bodies = here
                val t = at(KIA_WEIGHT_RE, line) ?: continue
                val values = KIA_WEIGHT_CELL_RE.findAll(t.g(2)).map { it.g(1) }.toList()
                // Which columns are under which engine: a body that comes again starts the next engine.
                val heads = ArrayList<Pair<Int, String>>()
                var group = 0
                val seen = HashSet<String>()
                for (body in bodies) {
                    if (body in seen) { group++; seen.clear() }
                    seen += body
                    heads += group to body
                }
                val named = heads.isNotEmpty() && heads.size == values.size && heads.last().first + 1 == cars.size
                values.forEachIndexed { n, v ->
                    val about = if (named) "${cars[heads[n].first]}, ${heads[n].second}; " else ""
                    found.add("gvwr", v.replace(",", ""), page, snippet, about + gearbox.getValue(t.g(1)))
                }
            }
        }
    }

    private fun sentences(lines: List<String>, page: Int, found: Found) {
        val text = join(lines)
        for (m in OIL_FOR_ENGINE_RE.findAll(text)) found.add("oil_type", "${m.g(2).uppercase()}-${m.g(3)}", page, around(text, m), "${m.g(1)} engine")
        OIL_BEST_RE.find(text)?.let { m ->
            val std = OIL_STD_BEFORE_RE.find(text.substring(0, m.range.first))
            found.add("oil_type", "${m.g(1).uppercase()}-${m.g(2)}" + (if (std != null) " (${std.g(1)})" else ""), page, around(text, m))
        }
        OIL_ELSE_RE.find(text)?.let { m -> found.add("oil_type", "${m.g(2).uppercase()}-${m.g(3)}", page, around(text, m), "only if ${m.g(1)} isn't available", rank = 1) }
        PAD_LIMIT_RE.find(text)?.let { m -> found.add("brake_pad_wear_limit", "Front ${m.g(1)} mm, rear ${m.g(2)} mm", page, around(text, m)) }
        if (has("""\bengine\s+oils?\b""", text)) {
            val other = re("""\balternative\s+engine\s+oil""", true).find(text)
            for (m in OIL_SPEC_RE.findAll(text)) {
                val alternative = other != null && m.range.first > other.range.first
                found.add("oil_spec", SPACE_RE.replace(m.value, " "), page, around(text, m), if (alternative) "alternative" else "", rank = if (alternative) 1 else 0)
            }
        }
        for (m in COOLANT_NAME_RE.findAll(text)) {
            if (has("""\bcoolant\b""", text.substring(maxOf(0, m.range.first - 120), minOf(text.length, m.range.last + 61))))
                found.add("coolant_type", SPACE_RE.replace(m.g(1), " "), page, around(text, m))
        }
        BOLT_TORQUE_RE.find(text)?.let { m -> found.add("lug_nut_torque", "${m.g(1)} ft-lb", page, around(text, m)) }
        TONGUE_RE.find(text)?.let { m -> found.add("tongue_weight", "${m.g(1).replace(",", "")} lb", page, around(text, m)) }
        if (has("""\b(?:key|remote|fob|transmitter)\b""", text)) for (m in KEY_CELL_RE.findAll(text)) {
            val who = at(re("""\s*\(vehicles?\s+([^)]{4,40})\)""", true), text.substring(m.range.last + 1))
            found.add("key_battery", "CR${m.g(1)}", page, around(text, m), who?.g(1) ?: "")
        }
        TREAD_RE.find(text)?.let { m -> found.add("tread_depth_min", "${m.g(2)} mm (${m.g(1)} in)", page, around(text, m)) }
        ALL_LED_RE.find(text)?.let { m ->
            for (key in LED_KEYS + (if (has("""\blaser\b""", m.g(1))) emptyList() else listOf("bulb_high_beam"))) found.add(key, "LED", page, around(text, m))
        }
        // Octane: the engine is in the heading above, or the model on the line before.
        var label = ""
        for ((i, line) in lines.withIndex()) {
            val h = at(FUEL_ENGINE_RE, line)
            if (h != null) label = h.g(1)
            else if (has("""^minimum\s+fuel\s+grade$""", line)) label = "minimum"
            else if (has("""^(?:recommended\s+(?:gas|fuel)|prohibited\s+fuels?)\b""", line)) label = ""
            else if (line.endsWith(":") && line.length <= 40 && has("""\b(?:model|engine)""", line)) label = line.trimEnd(':')
            val pair = span(lines, i, i + 3)
            val m = OCTANE_US_RE.find(pair) ?: continue
            val n = (1 until m.groups.size).firstNotNullOf { m.groups[it]?.value }
            if (m.range.first < line.length && n.toInt() in 80..100) found.add("fuel_type", "$n octane", page, pair, label, rank = if (label == "minimum") 1 else 0)
        }
    }

    /** key -> the values found, in the order the book prints them, from each page's tidied lines. */
    fun find(pages: List<List<String>>): Map<String, List<Option>> {
        val found = Found()
        val state = State()
        val engines = kiaEngines(pages)
        pages.forEachIndexed { n, lines ->
            rows(lines, n + 1, found)
            dataPage(lines, n + 1, state, found)
            tireTable(lines, n + 1, state, found)
            nissan(lines, n + 1, found)
            kia(lines, n + 1, engines, found)
            sentences(lines, n + 1, found)
        }
        return found.keys.mapValues { (_, opts) -> opts.values.sortedBy { it.rank } }
    }

    /** A pressure that isn't the everyday one: a sealant kit's, a tire inflator's, or the table for driving at high speed. */
    fun wrongPlace(kind: String, lines: List<String>, i: Int): Boolean = kind.startsWith("psi") && PRESSURE_PLACE_RE.containsMatchIn(span(lines, i - 9, i + 2))

    /** Whether a value found by the general rules makes sense for a car. */
    fun plausible(key: String, value: String, snippet: String): Boolean = when {
        // "Low beams 176" is a page number
        key.startsWith("bulb_") && value.length == 3 && value.all { it.isDigit() } -> value in BULB_NUMBERS
        // the standard every brake fluid meets, not a kind of fluid
        key == "brake_fluid_type" -> !value.uppercase().startsWith("FMVSS")
        // every US manual works an example with five 150 lb people
        key == "payload_capacity" -> !PAYLOAD_EXAMPLE_RE.containsMatchIn(snippet)
        key == "gvwr" && WEIGHED_EXAMPLE_RE.containsMatchIn(snippet) -> false   // the worked towing example's numbers
        key == "fuel_type" || key == "gvwr" -> !has("""\b(?:less|greater|more)\s+than\s+(?:a\s+)?""" + value.takeWhile { it.isDigit() }.take(1), snippet)
        key == "towing_capacity" -> !NOT_TOWING_RE.containsMatchIn(snippet)
        key == "tire_size_spare" -> !has("""\bif\s+the\s+vehicle\s+has\b""", snippet)
        else -> true
    }

    // --- Which of a book's models is the owner's ---
    private fun tokens(s: String): List<String> = re("""[a-z0-9.]*[a-z0-9]""", false).findAll(s.lowercase().replace("-", "")).map { it.value }.toList()

    /** How well a label names the owner's vehicle; null when it names another one. */
    private fun fit(label: String, car: List<String>): Double? {
        var best: Double? = null
        for (alt in label.substringBefore(":").split(',', ';', '/')) {
            val toks = tokens(alt)
            val ids = toks.filter { DIGIT_RE.containsMatchIn(it) }
            if (ids.isEmpty()) continue
            if (!ids.all { t -> car.any { c -> c == t || (t.length == 3 && c.endsWith(t) && c.length <= 5) } }) continue
            val rest = toks.filter { it !in ids && it !in setOf("engine", "engines", "the", "not", "for") }
            val score = 1 + rest.sumOf { if (it in car) 1.0 else -0.25 }
            best = maxOf(best ?: score, score)
        }
        if (label.startsWith("not for ")) return if (best != null) null else 0.5
        return best
    }

    /** The options for the owner's vehicle first ("2023 BMW 540i xDrive 3.0L").  The rest stay, in the book's order,
     *  except a value the book gives only for another engine size, or says is not for this one. */
    fun choose(options: List<Option>, vehicle: String): List<Option> {
        val car = tokens(vehicle)
        if (car.isEmpty()) return options
        val size = re("""\d\.\dl""", false)
        val litres = car.filter { size.matches(it) }.toSet()
        fun other(o: Option): Boolean {
            if (o.labels.size == 1 && o.labels[0].startsWith("not for ")) return fit(o.labels[0], car) == null
            val named = o.labels.map { re("""\b\d\.\dl""", false).findAll(it.lowercase().replace(" l", "l")).map { m -> m.value }.toSet() }
            return litres.isNotEmpty() && named.isNotEmpty() && named.all { it.isNotEmpty() && it.none { n -> n in litres } }
        }
        fun score(o: Option): Double = o.labels.mapNotNull { fit(it, car) }.maxOrNull() ?: if (o.labels.isEmpty()) 0.0 else -1.0
        return options.filter { !other(it) }.sortedByDescending { score(it) }
    }
}
