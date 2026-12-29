// EngineShape.kt — how the vehicle's engine is laid out, for the engine map (D206): how many cylinders, in one row or two, and which numbers
// are on which bank.  It comes from the specs the VIN filled in, or from the owner when those don't say.  Bank 1 is the one with cylinder 1.
// Makers number cylinders differently: a make that isn't listed here gets the usual odd and even numbers, and the page says to check them.
package com.ratchetwrench.app.domain.obd

data class EngineShape(val kind: Kind, val cylinders: Int, /** Front to back; bank 1 first. */ val banks: List<List<Int>>,
                       /** Bank 1 is drawn on the right. */ val oneRight: Boolean, /** The numbers follow this make's own order. */ val sure: Boolean) {
    enum class Kind(val letter: Char) { ROW('I'), VEE('V'), FLAT('F') }
    val name get() = when (kind) { Kind.ROW -> "In-line $cylinders"; Kind.VEE -> "V$cylinders"; Kind.FLAT -> "Flat $cylinders" }
    /** 1 or 2; engines in one row have only bank 1. */
    fun bankOf(cylinder: Int) = if (banks.size > 1 && cylinder in banks[1]) 2 else 1
    /** The cylinder to swap a coil with: another one of the same bank. */
    fun other(cylinder: Int): Int? = banks[bankOf(cylinder) - 1].let { b -> val i = b.indexOf(cylinder); b.getOrNull(i + 1) ?: b.getOrNull(i - 1) }
    /** What is saved when the owner picks it. */
    val code get() = "${kind.letter}$cylinders"

    companion object {
        /** What the owner can pick from when the specs don't say. */
        val CHOICES = listOf("I4", "V6", "V8", "I6", "I3", "I5", "F4", "F6", "V10", "V12")

        private val WORDS = Regex("""\b(v|w|i|l|h|in-?line|straight|flat|boxer|opposed)[\s-]*(\d{1,2})\b""", RegexOption.IGNORE_CASE)
        private val COUNT = Regex("""\b(\d{1,2})[\s-]*cyl""", RegexOption.IGNORE_CASE)

        /** [specs] = the vehicle's spec values by key; [chosen] = the owner's pick ("V6"), which goes first. */
        fun of(make: String, specs: Map<String, String>, chosen: String = ""): EngineShape? {
            if (chosen.length >= 2) Kind.entries.firstOrNull { it.letter == chosen[0] }?.let { k -> chosen.drop(1).toIntOrNull()?.let { return build(k, it, make) } }
            val text = listOf("engine", "engine_details", "engine_code").mapNotNull { specs[it] }.joinToString(" ")
            val found = WORDS.findAll(text).map { it.groupValues[1].lowercase() to it.groupValues[2].toInt() }.firstOrNull { it.second in 2..16 }
            val n = specs["cylinders"]?.let { Regex("""\d{1,2}""").find(it)?.value?.toInt() } ?: found?.second ?: COUNT.find(text)?.groupValues?.get(1)?.toInt() ?: return null
            val m = plain(make)
            val flat = Regex("""\b(flat|boxer|opposed)\b""", RegexOption.IGNORE_CASE).containsMatchIn(text)
            val kind = when {
                flat || m == "subaru" && n in setOf(4, 6) -> Kind.FLAT
                found != null && found.second == n -> when (found.first) { "v", "w" -> Kind.VEE; "h" -> Kind.FLAT; else -> Kind.ROW }
                n in 2..5 -> if (m == "porsche") return null else Kind.ROW
                n == 6 -> when (m) { "bmw" -> Kind.ROW; in USUAL_V6 -> Kind.VEE; else -> return null }
                n >= 8 -> Kind.VEE
                else -> return null
            }
            return build(kind, n, make)
        }

        private fun plain(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
        private val GM = setOf("chevrolet", "chevy", "gmc", "cadillac", "buick", "pontiac", "oldsmobile", "saturn", "hummer")
        private val MOPAR = setOf("chrysler", "dodge", "jeep", "ram", "plymouth")
        private val TOYOTA = setOf("toyota", "lexus", "scion")
        private val KOREA = setOf("hyundai", "kia", "genesis")
        private val NISSAN = setOf("nissan", "infiniti")
        private val FORD = setOf("ford", "lincoln", "mercury")
        private val HONDA = setOf("honda", "acura")
        private val GERMAN = setOf("bmw", "mercedesbenz", "mercedes", "audi", "volkswagen", "vw", "porsche")
        private val USUAL_V6 = GM + TOYOTA + KOREA + NISSAN + FORD + HONDA + MOPAR

        private fun build(kind: Kind, n: Int, make: String): EngineShape? {
            if (n !in 2..16) return null
            val all = (1..n).toList(); val m = plain(make)
            if (kind == Kind.ROW) return EngineShape(kind, n, listOf(all), true, true)
            if (n % 2 != 0) return null
            val halves = m in FORD || m in HONDA || m in GERMAN
            val known = halves || m in GM || m in MOPAR || m in TOYOTA || m in KOREA || m in NISSAN || m == "subaru"
            val right = !(m in GM || m in MOPAR || m in TOYOTA && n == 8 || m == "porsche" && kind == Kind.FLAT)
            return EngineShape(kind, n, if (halves) listOf(all.take(n / 2), all.drop(n / 2)) else all.partition { it % 2 == 1 }.toList(), right, known)
        }
    }
}
