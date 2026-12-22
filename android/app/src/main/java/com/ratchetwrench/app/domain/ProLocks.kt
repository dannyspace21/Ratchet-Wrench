// ProLocks.kt — what the Google Play build keeps for Pro, in the words a locked feature shows (D157, D167).
// The direct build always has Pro, so none of these ever shows there.
package com.ratchetwrench.app.domain

object ProLocks {
    const val VEHICLES = "Adding a second vehicle is part of Pro. Your first vehicle is free."
    const val MANUAL = "Reading your owner's manual is part of Pro."
    const val SCHEDULE = "Reading your service schedule is part of Pro."
    const val REPORT = "Generate Report is part of Pro."
    const val SAURON = "Sauron, the advanced metrics, is part of Pro."
    const val DOCUMENTS = "Documents (owner's manual, service schedule and the files you add) is part of Pro. Warranty and Carfax stay free."
    const val PHOTOS = "Photos and receipts on service records are part of Pro. Notes stay free."
    const val METRICS = "Most frequent services, the by-year chart and the records behind the numbers are part of Pro. The totals and By category stay free."
    const val PULSE = "Pulse, live readings and trouble codes from an OBD-II adapter, is coming soon. It will be part of Pro."
    const val PULSE_SETTINGS = "Coming soon · live data and trouble codes (Pro)"
    const val UNLOCKED_NOTE = "Buy Pro once and everything here opens on this phone, offline."

    /** Free vehicles in the Play build without Pro. */
    const val FREE_VEHICLES = 1

    /** May this phone add one more vehicle?  [count] is how many it has now. */
    fun mayAddVehicle(pro: Boolean, count: Int): Boolean = pro || count < FREE_VEHICLES
}
