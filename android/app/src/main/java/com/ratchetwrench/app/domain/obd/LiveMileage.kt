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
