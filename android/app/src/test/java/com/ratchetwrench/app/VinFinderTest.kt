// VinFinderTest.kt — finding a VIN in scanned barcodes and printed text.
package com.ratchetwrench.app

import com.ratchetwrench.app.domain.VinFinder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VinFinderTest {
    private val vin = "1HGCM82633A004352" // a valid VIN (correct check digit)

    @Test fun barcodeVariants() {
        assertEquals(vin, VinFinder.fromBarcode(vin))
        assertEquals(vin, VinFinder.fromBarcode("I$vin"))      // Code 39 import prefix
        assertEquals(vin, VinFinder.fromBarcode("$vin*"))      // stray trailing char
        assertNull(VinFinder.fromBarcode("HELLO"))
        assertNull(VinFinder.fromBarcode("1HGCM82633A004353")) // wrong check digit
    }

    @Test fun printedVinWithLabelAndSpaces() {
        assertEquals(listOf(vin), VinFinder.fromText("VIN: $vin"))
        assertEquals(listOf(vin), VinFinder.fromText("VIN 1HG CM826 33A 004352"))
        assertEquals(listOf(vin), VinFinder.fromText("MFD BY HONDA\n$vin\nGVWR 4000 LB"))
    }

    @Test fun lowercaseAndLetterOAreFixed() {
        // O read instead of 0, lowercase from the recogniser.
        assertEquals(listOf(vin), VinFinder.fromText("1hgcm82633aoo4352"))
    }

    @Test fun oneLookAlikeCharacterIsRepaired() {
        assertEquals(listOf(vin), VinFinder.fromText("1HGCMB2633A004352")) // 8 read as B
        assertEquals(listOf(vin), VinFinder.fromText("1HGCM82633A0043S2")) // 5 read as S
    }

    @Test fun labelsAroundThePrintedVin() {
        // How door stickers, title cards and registration cards print it.
        assertEquals(listOf(vin), VinFinder.fromText("VEHICLE IDENTIFICATION NO. $vin"))
        assertEquals(listOf(vin), VinFinder.fromText("V.I.N.: $vin"))
        assertEquals(listOf(vin), VinFinder.fromText("VIN# 1HGCM 82633 A004352"))
        assertEquals(listOf(vin), VinFinder.fromText("Chassis No: $vin  MFD 08/03"))
        // A label AND a misread character together (used to find nothing).
        assertEquals(listOf(vin), VinFinder.fromText("VIN: 1HGCMB2633A004352"))
    }

    @Test fun twoLookAlikeCharactersAreRepaired() {
        assertEquals(listOf(vin), VinFinder.fromText("1HGCMB2633A00435Z")) // 8 read as B and 2 read as Z
        assertEquals(listOf(vin), VinFinder.fromText("VIN 1HGCM82G33A0D4352")) // 6 read as G and 0 read as D, with a label
    }

    @Test fun framesAreCombined() {
        // Each frame misreads a different character (not a look-alike, so no single frame can be repaired);
        // over a few frames the right character wins at each position.
        val v = VinFinder.Votes()
        assertNull(v.add(listOf("1HGXM82633A004352")))
        v.add(listOf("1HGCM82633A004Y52"))
        assertEquals(vin, v.add(listOf("1HGCM8263KA004352")))
        assertEquals(vin, v.best())
        v.clear(); assertNull(v.best())
    }

    @Test fun ordinaryTextIsNotAVin() {
        assertTrue(VinFinder.fromText("THE QUICK BROWN FOX JUMPS OVER THE LAZY DOG").isEmpty())
        assertTrue(VinFinder.fromText("TIRE AND LOADING INFORMATION\nSEATING CAPACITY TOTAL 5").isEmpty())
        assertTrue(VinFinder.fromText("").isEmpty())
        assertTrue(VinFinder.fromText("VEHICLE IDENTIFICATION NUMBER").isEmpty())
        assertTrue(VinFinder.fromText("GVWR 2268KG 5000LB GAWR FRT 1179KG").isEmpty())
    }
}

/** NHTSA answers -> specs: the same results as the server (catalog/vin_tests.json). */
class NhtsaSpecsTest {
    private fun name0(o: kotlinx.serialization.json.JsonObject) = (o["name"] as kotlinx.serialization.json.JsonPrimitive).content

    @org.junit.Test fun sameSpecsAsTheServer() {
        val root = generateSequence(java.io.File("").absoluteFile) { it.parentFile }.first { java.io.File(it, "catalog/vin_tests.json").isFile }
        val cases = kotlinx.serialization.json.Json.parseToJsonElement(java.io.File(root, "catalog/vin_tests.json").readText())
            .let { kotlinx.serialization.json.JsonObject::class.java.cast(it) }["cases"]!!.let { it as kotlinx.serialization.json.JsonArray }
        for (c in cases) {
            val o = c as kotlinx.serialization.json.JsonObject
            val expected = (o["specs"] as kotlinx.serialization.json.JsonObject).mapValues { (it.value as kotlinx.serialization.json.JsonPrimitive).content }
            val vinText = (o["vin"] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: ""
            val res = com.ratchetwrench.app.data.Nhtsa.parse(o["result"] as kotlinx.serialization.json.JsonObject, vinText)
            // The plain-English messages and the offered fix match the server too.
            (o["notes"] as? kotlinx.serialization.json.JsonArray)?.let { want ->
                org.junit.Assert.assertEquals(name0(o), want.map { (it as kotlinx.serialization.json.JsonPrimitive).content }, res.notes)
                org.junit.Assert.assertEquals(name0(o), (o["suggested_vin"] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content, res.suggestedVin)
            }
            val name = (o["name"] as kotlinx.serialization.json.JsonPrimitive).content
            org.junit.Assert.assertEquals(name, expected, res.specs.toMap())
            // Year, make, model and trim (missing = not known) match the server too.
            val veh = (o["vehicle"] as kotlinx.serialization.json.JsonObject).mapValues { (it.value as kotlinx.serialization.json.JsonPrimitive).content }
            val gotVeh = mapOf("year" to res.year?.toString(), "make" to res.make, "model" to res.model, "trim" to res.trim, "kind" to res.kind)
                .filterValues { it != null }.mapValues { it.value!! }
            org.junit.Assert.assertEquals(name, veh, gotVeh)
        }
    }
}
