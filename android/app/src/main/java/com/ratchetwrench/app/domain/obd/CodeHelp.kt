// CodeHelp.kt — what a trouble code means in plain words, whether to keep driving, and what usually causes it (D191).  Written for the kinds
// of code (a misfire, a lean engine, a lost sensor), not for each of the thousands of numbers, so every standard code gets an answer that is
// true for it.  Codes of one manufacturer's own say so instead of guessing.  The words for the code itself are in assets/dtc_codes.json.
package com.ratchetwrench.app.domain.obd

/** [parts] = catalog type keys that would show the cause was looked at (their last service is shown beside it). */
data class CodeCause(val name: String, val parts: List<String> = emptyList())
/** [urgent] = driving on can do real damage or isn't safe. */
data class CodeHelp(val meaning: String, val driving: String, val urgent: Boolean, val causes: List<CodeCause>) {
    companion object {
        private const val GENTLE = "Usually yes, for now. Drive gently and have it looked at soon."
        private const val FINE = "Yes. It won't harm the engine, but fix it before it hides another problem."
        private fun c(name: String, vararg parts: String) = CodeCause(name, parts.toList())
        private val WIRING = c("Damaged wiring or a loose plug", "rewiring")

        private val MISFIRE = CodeHelp("One or more of the engine's cylinders isn't burning its fuel properly. You may feel shaking, a rough idle or less power.",
            "If the check engine light is flashing, slow down and stop when it's safe: it can ruin the catalytic converter. If the light is steady, drive gently and fix it soon.", true,
            listOf(c("Spark plug", "spark_plugs"), c("Ignition coil", "ignition_coils"), c("Fuel injector", "fuel_system_cleaning"), c("Air leak into the engine", "air_filter"), c("Low compression")))
        private val LEAN = CodeHelp("The engine is getting too much air or too little fuel, and the computer can't make up for it.", GENTLE, false,
            listOf(c("Air leak after the air flow sensor", "hoses"), c("Dirty air flow sensor", "air_filter"), c("Weak fuel pump or clogged fuel filter", "fuel_filter"), c("Clogged injectors", "fuel_system_cleaning"), c("Exhaust leak near a sensor", "exhaust")))
        private val RICH = CodeHelp("The engine is getting too much fuel for the air it takes in. You may notice a fuel smell or worse mileage.", GENTLE, false,
            listOf(c("Leaking fuel injector", "fuel_system_cleaning"), c("Fuel pressure too high"), c("Clogged air filter", "air_filter"), c("Faulty air flow or oxygen sensor")))
        private val CATALYST = CodeHelp("The catalytic converter isn't cleaning the exhaust as well as it should.", "Yes, but don't put it off. If the car shakes or loses power, the converter may be blocked: stop driving it.", false,
            listOf(c("Worn catalytic converter", "catalytic_converter"), c("Exhaust leak", "exhaust"), c("Faulty oxygen sensor"), c("Misfire that damaged the converter", "spark_plugs", "ignition_coils")))
        private val EVAP = CodeHelp("Fuel vapor is leaking, or isn't being drawn into the engine as it should.", FINE, false,
            listOf(c("Loose or worn gas cap"), c("Cracked vapor hose", "hoses"), c("Purge or vent valve stuck"), c("Leaking charcoal canister")))
        private val OXYGEN = CodeHelp("An oxygen sensor in the exhaust is slow, silent or out of range. The computer uses it to set the fuel.", GENTLE, false,
            listOf(c("Worn oxygen sensor"), WIRING, c("Exhaust leak", "exhaust"), c("Blown fuse for the sensor's heater", "fuses")))
        private val COOLING = CodeHelp("The engine takes too long to warm up, or never gets warm enough.", GENTLE, false,
            listOf(c("Thermostat stuck open", "thermostat"), c("Low coolant", "coolant"), c("Faulty coolant temperature sensor")))
        private val HOT = CodeHelp("The engine got too hot.", "No. Stop when it's safe, turn the engine off and let it cool before checking the coolant.", true,
            listOf(c("Low coolant or a leak", "coolant", "hoses"), c("Thermostat stuck closed", "thermostat"), c("Failing water pump", "water_pump"), c("Blocked radiator or dead fan", "radiator")))
        private val OIL = CodeHelp("The oil pressure is too low, or its sensor is wrong. Low pressure can destroy an engine in minutes.", "Not until you know. Turn the engine off and check the oil level first.", true,
            listOf(c("Low oil", "oil_change"), c("Faulty oil pressure sensor"), c("Worn oil pump or engine bearings")))
        private val CHARGING = CodeHelp("The car's voltage is too low or too high.", "For a short trip. If the battery light is on, the car can stop when the battery runs out.", false,
            listOf(c("Weak battery", "battery"), c("Failing alternator", "alternator"), c("Worn or loose belt", "serpentine_belt"), c("Corroded battery terminals", "battery")))
        private val TIMING = CodeHelp("The camshaft isn't where the computer expects it to be.", "Drive as little as you can. If the engine rattles or runs badly, stop: a slipped chain or belt can ruin it.", true,
            listOf(c("Old or low oil", "oil_change"), c("Oil control valve stuck"), c("Stretched timing chain or worn belt", "timing_chain", "timing_belt"), c("Faulty camshaft or crankshaft sensor")))
        private val POSITION = CodeHelp("The computer can't follow the turning of the crankshaft or camshaft. The engine may stumble, stall or not start.", "Only a short way. It can stall without warning.", true,
            listOf(c("Faulty crankshaft or camshaft sensor"), WIRING, c("Stretched timing chain or worn belt", "timing_chain", "timing_belt")))
        private val FAN = CodeHelp("The computer can't switch the radiator fan as it should.", "Yes, but watch the temperature gauge, above all in slow traffic. Stop if it climbs.", false,
            listOf(c("Blown fuse or relay", "fuses"), c("Failed fan motor", "radiator"), WIRING))
        private val AIR_PUMP = CodeHelp("The pump that adds air to the exhaust after a cold start isn't working as it should.", FINE, false,
            listOf(c("Failed air pump or its relay", "fuses"), c("Stuck valve"), c("Split hose", "hoses")))
        private val OVERREV = CodeHelp("The engine was turned faster than it is built for, often by shifting into too low a gear.", "If it runs normally, yes. If it is noisy or runs badly, have it looked at first.", false, emptyList())
        private val TRANSMISSION = CodeHelp("The transmission isn't doing what its computer asks: a wrong gear, a slipping clutch, or a sensor or valve that doesn't answer.",
            "Gently, and not far. If it slips, bangs into gear or gets hot, stop driving it.", true,
            listOf(c("Low or worn transmission fluid", "transmission_fluid"), c("Faulty solenoid or sensor inside it"), WIRING, c("Worn clutch or band")))
        private val KNOCK = CodeHelp("The sensor that listens for engine knock isn't reading right, or it hears knocking.", GENTLE, false,
            listOf(c("Faulty knock sensor"), WIRING, c("Fuel with too low an octane"), c("Carbon buildup", "fuel_system_cleaning")))
        private val EGR = CodeHelp("Exhaust gas isn't being sent back into the engine as it should.", GENTLE, false,
            listOf(c("EGR valve clogged with carbon"), c("Blocked EGR passage"), c("Faulty valve or its vacuum line", "hoses")))
        private val IDLE = CodeHelp("The computer can't hold the idle speed it wants, or can't trust the throttle's position.", GENTLE, false,
            listOf(c("Dirty throttle body", "throttle_body"), c("Air leak into the engine", "hoses"), c("Faulty throttle or pedal sensor"), WIRING))
        private val BOOST = CodeHelp("The turbo or supercharger is making more or less boost than it should.", GENTLE, false,
            listOf(c("Loose or split boost hose", "hoses"), c("Wastegate or boost valve stuck"), c("Worn turbo"), c("Clogged air filter", "air_filter")))
        private val FUEL_PRESSURE = CodeHelp("The fuel pressure or a fuel injector isn't what the computer expects.", "Gently. If you smell fuel, don't drive it and keep flames away.", true,
            listOf(c("Weak fuel pump"), c("Clogged fuel filter", "fuel_filter"), c("Faulty injector", "fuel_system_cleaning"), c("Faulty pressure sensor or its wiring", "rewiring")))
        private val SENSOR = CodeHelp("A sensor or circuit the engine's computer relies on is reading outside its range, or not at all.", GENTLE, false,
            listOf(WIRING, c("Faulty sensor"), c("Dirty air flow sensor or filter", "air_filter"), c("Blown fuse", "fuses")))
        private val COMPUTER = CodeHelp("A computer in the car reports a problem with itself, its power or its messages.", GENTLE, false,
            listOf(c("Weak battery or bad connection", "battery"), c("Blown fuse", "fuses"), WIRING, c("Computer needs an update or replacement")))
        private val BRAKES = CodeHelp("The computer for the brakes, steering or stability control has lost a sensor or found a fault.", "The normal brakes should still work, but the anti-lock or stability system may be off. Drive carefully and fix it soon.", true,
            listOf(c("Dirty or failed wheel speed sensor", "abs"), c("Worn wheel bearing", "wheel_bearings"), WIRING, c("Low brake fluid", "brake_fluid")))
        private val AIRBAG = CodeHelp("The airbag system has a fault. The airbags may not work in a crash.", "The car drives, but have it repaired soon. Leave airbag work to a shop.", true,
            listOf(c("Loose plug under a seat"), c("Faulty sensor or seat belt switch", "seat_belt"), WIRING))
        private val BODY = CodeHelp("The computer for the cabin (locks, lights, climate and so on) found a fault.", FINE, false, listOf(c("Blown fuse", "fuses"), WIRING, c("Faulty switch or motor")))
        private val MAKER = CodeHelp("This code is the manufacturer's own, so what it means depends on the make. Search for it with your car's make and model.",
            "It depends on the code. If the check engine light is flashing, or the car runs badly or gets hot, stop when it's safe.", false, emptyList())

        fun of(code: String): CodeHelp {
            val c = code.uppercase()
            val n = c.drop(1)
            if (c.length != 5) return MAKER
            fun within(a: String, b: String) = n in a..b
            return when (c[0]) {
                'U' -> COMPUTER
                'C' -> BRAKES
                'B' -> if (c == "B0001" || c == "B0100") AIRBAG else if (n[0] == '0') BODY else MAKER
                'P' -> when {
                    n[0] == '1' || within("3000", "33FF") -> MAKER
                    within("0300", "0314") || n == "0316" -> MISFIRE
                    within("0350", "0362") -> MISFIRE
                    within("0010", "0029") -> TIMING
                    within("0320", "0323") || within("0335", "0349") || within("0365", "0394") -> POSITION
                    n == "0219" -> OVERREV
                    within("0410", "0419") -> AIR_PUMP
                    within("0480", "0485") -> FAN
                    within("0324", "0334") -> KNOCK
                    n == "0171" || n == "0174" || n == "2195" || n == "2096" -> LEAN
                    n == "0172" || n == "0175" || n == "2196" || n == "2097" -> RICH
                    within("0420", "0439") -> CATALYST
                    within("0440", "0459") || within("0496", "0499") -> EVAP
                    within("0130", "0167") || within("0030", "0064") || within("2270", "2279") || c == "P2A00" -> OXYGEN
                    n == "0125" || n == "0126" || n == "0128" -> COOLING
                    n == "0217" -> HOT
                    n == "0218" -> TRANSMISSION
                    n == "0234" || n == "0299" -> BOOST
                    within("0400", "0409") -> EGR
                    within("0520", "0524") -> OIL
                    within("0560", "0563") || n == "0620" -> CHARGING
                    within("0600", "0610") -> COMPUTER
                    within("0700", "0899") -> TRANSMISSION
                    within("0505", "0507") || within("0120", "0124") || within("0220", "0229") || n == "0068" || n == "2135" || n == "2138" -> IDLE
                    within("0087", "0093") || within("0190", "0194") || within("0200", "0216") || n == "0627" -> FUEL_PRESSURE
                    n[0] == '0' -> SENSOR
                    else -> MAKER
                }
                else -> MAKER
            }
        }

        /** What is searched for: the car and the code, nothing else.  "2015 Lexus RC 350 P0301 cylinder 1 misfire how to fix". */
        fun query(year: Int?, make: String, model: String, code: String, description: String): String =
            listOfNotNull(year?.toString(), make.trim(), model.trim(), code.uppercase(), description.substringBefore(" (specific to").trim().replaceFirstChar { it.lowercase() }, "how to fix")
                .filter { it.isNotEmpty() }.joinToString(" ")
    }
}

/** The words for a health sign ([HealthSigns.RULES]): what it is about, and what to have looked at when it drifts. */
object HealthWords {
    class About(val text: String, val check: String)
    private val ABOUT = mapOf(
        "trim" to About("Near zero means the engine gets the air and fuel it expects. A steady climb hints at an air leak, a dirty air flow sensor or weak fuel pressure.", "Look for an air leak"),
        "rest" to About("A healthy battery rests near 12.6 V. One that slips a little every week is wearing out, and cold mornings make it harder to start.", "Test the battery"),
        "charge" to About("Lower than this points to the alternator or its belt. Higher can cook the battery.", "Check the alternator"),
        "hot" to About("Peaks that keep climbing point to low coolant, a thermostat, a water pump or a blocked radiator.", "Check the cooling system"),
        "warm" to About("An engine that stays cool after 15 minutes often has a thermostat stuck open. It uses more fuel.", "Check the thermostat"),
        "atf" to About("Heat is what wears out transmission fluid. Repeated peaks mean it should be changed sooner.", "Change the transmission fluid"),
        "oil" to About("Very hot oil thins out and wears out sooner. Check the level, and shorten the time between changes.", "Check the engine oil"),
        "rear" to About("This sensor should hold steady, because the catalyst evens out the exhaust. When it starts to swing like the sensor in front, the catalyst is usually wearing out, and P0420 often follows. An exhaust leak can look the same.",
            "Check the catalyst and O2 sensor"),
    )
    fun of(key: String): About = ABOUT.getValue(key.trimEnd('1', '2'))
}
