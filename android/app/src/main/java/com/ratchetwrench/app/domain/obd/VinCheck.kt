// VinCheck.kt — is the car the adapter is in the vehicle the owner chose?  Only a clear "no" may stop the mileage (D199).
package com.ratchetwrench.app.domain.obd

import com.ratchetwrench.app.domain.Vin

/** [same]: null when it can't be told.  [says] is for Connection details, so it never holds a VIN. */
data class VinCheck(val same: Boolean?, val says: String) {
    companion object {
        /** [saved] with the vehicle, [read] from the car, and [confirmed]: the VIN the owner said is this vehicle's. */
        fun of(saved: String, read: String?, confirmed: String = ""): VinCheck {
            val mine = Vin.normalize(saved)
            if (read == null) return VinCheck(null, "the car doesn't give its VIN")
            if (mine == read) return VinCheck(true, "matches this vehicle")
            if (confirmed == read) return VinCheck(true, "confirmed by you")
            if (mine.length != 17) return VinCheck(null, "no full VIN saved for this vehicle")
            val differ = mine.indices.count { mine[it] != read[it] }
            // A reading with a wrong check digit was most likely garbled on the way (or is a car from a country without one).
            if (!Vin.isValid(read)) return VinCheck(null, "read from the car but unclear, $differ of 17 characters differ")
            if (!Vin.isValid(mine) && differ <= 3) return VinCheck(true, "matches but for $differ characters: the saved VIN looks mistyped")
            return VinCheck(false, "another VIN, $differ of 17 characters differ")
        }
    }
}
