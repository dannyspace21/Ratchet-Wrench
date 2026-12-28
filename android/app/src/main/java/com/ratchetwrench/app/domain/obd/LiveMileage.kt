// LiveMileage.kt — keeps a vehicle's mileage current from the car itself.  Few cars before 2019 report their odometer, but nearly all
// count the distance driven since codes were last cleared.  Pairing the mileage in the app with that count once is enough: every
// later mile, including those driven without the app, is the difference.
package com.ratchetwrench.app.domain.obd

/** The mileage [miles] (in the vehicle's unit) was right when the car's counter read [counterKm]; [set] is the mileage written last. */
data class MileageAnchor(val miles: Int, val counterKm: Double, val set: Int) {
    override fun toString() = "$miles;$counterKm;$set"
    companion object {
        fun parse(s: String): MileageAnchor? = s.split(';').takeIf { it.size == 3 }?.let {
            MileageAnchor(it[0].toIntOrNull() ?: return null, it[1].toDoubleOrNull() ?: return null, it[2].toIntOrNull() ?: return null)
        }
    }
}

object LiveMileage {
    /** [mileage]: the new current mileage, or null to leave it alone. */
    data class Step(val anchor: MileageAnchor?, val mileage: Int?)

    /** More than this since last time, in a car whose VIN couldn't be checked, is more likely another car than a long drive. */
    private const val MAX_UNCHECKED_KM = 2000.0
    private const val COUNTER_FULL = 65535.0

    fun step(anchor: MileageAnchor?, current: Int?, unit: String, odometerKm: Double?, counterKm: Double?, sameCar: Boolean?): Step {
        if (sameCar == false) return Step(anchor, null)
        fun toUnit(km: Double) = if (unit == "mi") km * 0.621371 else km
        if (odometerKm != null && odometerKm > 0) {
            val now = toUnit(odometerKm).toInt()
            val far = current != null && now - current > toUnit(MAX_UNCHECKED_KM)
            return Step(anchor, now.takeIf { (current == null || it > current) && (sameCar == true || !far) })
        }
        if (counterKm == null || current == null || counterKm >= COUNTER_FULL) return Step(anchor, null)
        val driven = anchor?.let { counterKm - it.counterKm }
        // No pairing yet, someone changed the mileage, or the codes were cleared: pair the two again.
        if (anchor == null || driven == null || anchor.set != current || driven < 0 || (sameCar == null && driven > MAX_UNCHECKED_KM))
            return Step(MileageAnchor(current, counterKm, current), null)
        val now = anchor.miles + toUnit(driven).toInt()
        return if (now > current) Step(anchor.copy(set = now), now) else Step(anchor, null)
    }
}

/**
 * The distance worked out from the speed, for a car whose own count is missing or stands still (D197).  [km] = driven since the mileage
 * last went up, [seen] = the mileage then.  While the car's count works it moves the mileage first and this starts again at zero.
 */
class SpeedMiles(var km: Double = 0.0, var seen: Int? = null) {
    /** The car's own count said nothing for [PATIENCE_KM], so from now on every whole mile (or km) counts. */
    var leading = false; private set
    private var last: Pair<Long, Double>? = null

    fun add(now: Long, speed: Double) {
        last?.let { (at, before) -> if (now - at in 1..MAX_STEP_MS) km += (before + speed) / 2 * (now - at) / 3_600_000.0 }
        last = now to speed
    }

    /** Enough driven to be worth looking at the mileage. */
    val due get() = km >= if (leading) KM_PER_MILE / 2 else PATIENCE_KM

    /** The new mileage, or null.  A mileage changed by someone else starts the count again. */
    fun next(current: Int, unit: String): Int? {
        if (seen != null && seen != current) { restart(current); return null }
        seen = current
        if (!due) return null
        val each = if (unit == "mi") KM_PER_MILE else 1.0
        val whole = (km / each).toInt()
        if (whole < 1) return null
        km -= whole * each; seen = current + whole; leading = true
        return current + whole
    }

    fun restart(mileage: Int) { km = 0.0; seen = mileage }

    override fun toString() = "$km;${seen ?: ""}"
    companion object {
        const val PATIENCE_KM = 5.0
        private const val KM_PER_MILE = 1.609344
        private const val MAX_STEP_MS = 15_000L
        fun parse(s: String) = s.split(';').let { SpeedMiles(it[0].toDoubleOrNull() ?: 0.0, it.getOrNull(1)?.toIntOrNull()) }
    }
}
