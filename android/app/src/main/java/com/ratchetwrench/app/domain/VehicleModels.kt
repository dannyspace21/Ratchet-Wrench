// VehicleModels.kt — the models built into the app (assets/vehicle_models.json, from NHTSA's vPIC by tools/make_vehicle_models.py), so
// "Add vehicle" has them with no internet (D193).  Same rule as the computer (server/app/catalog.py: built_in_models); shared cases:
// catalog/vehicle_models_tests.json.
package com.ratchetwrench.app.domain

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** kind -> make -> model -> its years, like "1996-2004,2010" ("" when NHTSA gives none). */
@Serializable data class ModelList(val asof: String = "", /** NHTSA's name for a make, when it isn't ours. */ val nhtsa: Map<String, String> = emptyMap(),
                                   val car: Map<String, Map<String, String>> = emptyMap(),
                                   val motorcycle: Map<String, Map<String, String>> = emptyMap())

object VehicleModels {
    private val json = Json { ignoreUnknownKeys = true }
    @Volatile private var data: ModelList? = null

    fun parse(text: String): ModelList = json.decodeFromString(ModelList.serializer(), text)

    /** Reads the list the first time: call from a background thread. */
    fun get(context: Context): ModelList = data ?: synchronized(this) {
        data ?: parse(context.assets.open("vehicle_models.json").bufferedReader().use { it.readText() }).also { data = it }
    }

    /** "Zero" is "Zero Motorcycles" at NHTSA. */
    fun nhtsaMake(list: ModelList, make: String): String = list.nhtsa.entries.firstOrNull { it.key.equals(make.trim(), ignoreCase = true) }?.value ?: make

    private fun inYears(spans: String, year: Int) = spans.split(',').filter { it.isNotEmpty() }.any { s ->
        year in s.substringBefore('-').toInt()..s.substringAfter('-').toInt()
    }

    /**
     * Models of a make for a year.  A year the list has nothing for (none typed, before 1981, or newer than the list) gives every
     * model of the make.
     */
    fun of(list: ModelList, make: String, year: Int?, kind: String): List<String> {
        val makes = if (kind == "motorcycle") list.motorcycle else list.car
        val models = makes.entries.firstOrNull { it.key.equals(make.trim(), ignoreCase = true) }?.value ?: return emptyList()
        return (if (year == null) emptyList() else models.filterValues { inYears(it, year) }.keys.toList()).ifEmpty { models.keys.toList() }
    }

    /** The built-in models with what NHTSA has now, each name once, in order. */
    fun join(builtIn: List<String>, live: List<String>): List<String> =
        (builtIn + live).distinctBy { it.lowercase() }.sortedBy { it.lowercase() }
}
