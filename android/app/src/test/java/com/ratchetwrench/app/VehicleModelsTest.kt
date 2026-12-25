// VehicleModelsTest.kt — the models built into the app (D193): the shared cases (catalog/vehicle_models_tests.json), and that the real
// list has every make the Add vehicle form offers.
package com.ratchetwrench.app

import com.ratchetwrench.app.domain.VehicleModels
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class VehicleModelsTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "catalog/catalog.json").isFile }
    private fun file(path: String) = File(root, path).readText()

    @Test fun sharedCases() {
        val t = Json.parseToJsonElement(file("catalog/vehicle_models_tests.json")).jsonObject
        val list = VehicleModels.parse(t.getValue("list").toString())
        for (c in t.getValue("cases").jsonArray.map { it.jsonObject }) {
            val got = VehicleModels.of(list, c.getValue("make").jsonPrimitive.content, c.getValue("year").jsonPrimitive.intOrNull, c.getValue("kind").jsonPrimitive.content)
            assertEquals(c.toString(), c.getValue("models").jsonArray.map { it.jsonPrimitive.contentOrNull }, got)
        }
    }

    @Test fun everyMakeOfferedHasModels() {
        val text = file("android/app/src/main/assets/vehicle_models.json")
        assertEquals("the phone's copy is the shared list", file("catalog/vehicle_models.json"), text)
        val list = VehicleModels.parse(text)
        val names = Json.parseToJsonElement(file("catalog/catalog.json")).jsonObject.getValue("make_names").jsonObject
        for ((kind, makes) in names) for (make in makes.jsonArray.map { it.jsonPrimitive.content })
            assertTrue("$kind $make has models", VehicleModels.of(list, make, null, kind).isNotEmpty())
        assertTrue("Corolla" in VehicleModels.of(list, "Toyota", 2015, "car"))
    }

    @Test fun joinKeepsEachNameOnce() =
        assertEquals(listOf("4Runner", "Camry", "Corolla"), VehicleModels.join(listOf("Camry", "4Runner"), listOf("CAMRY", "Corolla")))
}
