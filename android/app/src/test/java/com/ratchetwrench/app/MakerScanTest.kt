// The manufacturer's own sensors (D189): choosing a vehicle's list, reading the answers, and finding what a car answers without ever
// leaving the adapter set up in a way that would stop the standard readings.
package com.ratchetwrench.app

import com.ratchetwrench.app.domain.obd.DemoLink
import com.ratchetwrench.app.domain.obd.Elm327
import com.ratchetwrench.app.domain.obd.MakerAsk
import com.ratchetwrench.app.domain.obd.MakerBook
import com.ratchetwrench.app.domain.obd.MakerScan
import com.ratchetwrench.app.domain.obd.MakerSensor
import com.ratchetwrench.app.domain.obd.ObdLink
import com.ratchetwrench.app.domain.obd.Pid
import com.ratchetwrench.app.domain.obd.Pids
import com.ratchetwrench.app.domain.obd.Route
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MakerScanTest {
    private val root = generateSequence(java.io.File("").absoluteFile) { it.parentFile }.first { java.io.File(it, "catalog/pulse_tests.json").isFile }
    private val makers = java.io.File(root, "android/app/src/main/resources/obd/makers.tsv")

    /** An adapter that keeps its settings like a real one: a request only gets an answer when it is set up for exactly that computer. */
    private class Car(val bus: Char, val answers: Map<Pair<Route, String>, String>, val refuse: Set<String> = emptySet()) : ObdLink {
        val demo = DemoLink(); val sent = ArrayList<String>()
        var header = ""; var priority = "18"; var receive = ""; var ext = ""; var extBack = "F1"; var protocol = bus
        private fun home() { header = ""; priority = "18"; receive = ""; ext = ""; extBack = "F1"; protocol = bus }
        override suspend fun send(cmd: String, timeoutMs: Long): String {
            sent += cmd
            if (refuse.any { cmd.startsWith(it) }) return "?\r\r>"
            fun ok(f: () -> Unit): String { f(); return "OK\r\r>" }
            return when {
                cmd == "ATZ" || cmd == "ATD" -> { home(); demo.send(cmd) }
                cmd == "ATDPN" -> "A$bus\r\r>"
                cmd.startsWith("ATSH") -> ok { header = cmd.drop(4) }
                cmd.startsWith("ATCP") -> ok { priority = cmd.drop(4) }
                cmd == "ATAR" -> ok { receive = "" }
                cmd.startsWith("ATCRA") -> ok { receive = cmd.drop(5) }
                cmd == "ATCEA" -> ok { ext = ""; extBack = "F1" }
                cmd.startsWith("ATCEA") -> ok { ext = cmd.drop(5) }
                cmd.startsWith("ATCER") -> ok { extBack = cmd.drop(5) }
                cmd.startsWith("ATTP") -> ok { protocol = cmd.last() }
                cmd.startsWith("AT") -> demo.send(cmd)
                cmd.take(2) in setOf("21", "22") -> {
                    val wide = protocol == '7'
                    val hit = answers.entries.firstOrNull { (k, _) -> k.second == cmd && k.first.wide == wide && k.first.send == (if (wide) priority else "") + header &&
                        k.first.receive == receive && k.first.ext == ext && (ext.isEmpty() || k.first.extBack == extBack) }
                    (hit?.value ?: "NO DATA") + "\r\r>"
                }
                // everything standard is only answered with no special settings left behind
                receive.isEmpty() && ext.isEmpty() && protocol == bus && header in setOf("", "7DF", "7E0", "DB33F1", "DA10F1") -> demo.send(cmd)
                else -> "NO DATA\r\r>"
            }
        }
        override fun close() = demo.close()
    }

    private fun sensor(key: String, bit: Int = 0, length: Int = 16, scale: Double = 0.1, add: Double = -40.0, min: Double? = -40.0, max: Double? = 200.0, same: String = "",
                       signed: Boolean = false, low: Boolean = false, empty: Double? = null) =
        MakerSensor(Pid(Pids.MAKER, key, key, "°C", 0) { null }, same, bit, length, signed, low, scale, add, min, max, null, empty)
    private fun ask(r: Route, request: String, vararg s: MakerSensor, sure: Boolean = false) = MakerAsk("${r.send}${r.ext}:$request", r, request, s.toList(), sure)

    private val gearbox = Route("7E1", "")
    private val bmw = Route("6F1", "612", "12", "F1")
    private val toyotaTires = Route("750", "758", "2A", "2A")
    private val body = Route("740", "760")
    private val audi = Route("17FC007B", "17FE007B")

    @Test fun findsWhatTheCarAnswersAndAlwaysPutsTheAdapterBack() = runBlocking {
        val asks = listOf(ask(gearbox, "221E1C", sensor("mgear")), ask(gearbox, "221E1D", sensor("mnone")), ask(body, "22C101", sensor("mbody")),
            ask(bmw, "224402", sensor("mbmw")), ask(toyotaTires, "2230", sensor("mtire")), ask(audi, "22028C", sensor("maudi")))
        val car = Car('6', mapOf((gearbox to "221E1C") to "62 1E 1C 04 B0", (gearbox to "221E1D") to "7F 22 31", (body to "22C101") to "62 C1 01 04 4C",
            (bmw to "224402") to "62 44 02 05 14", (toyotaTires to "2230") to "62 30 02 58", (audi to "22028C") to "62 02 8C 03 E8"))
        val elm = Elm327(car); elm.start("Test"); elm.learn()
        val standard = elm.read(elm.available())
        val scan = MakerScan(asks, standard.keys)
        val got = LinkedHashMap<String, Double>()
        while (!scan.done) {
            got += scan.look(elm, 1)
            assertEquals("standard readings after ${car.sent.takeLast(12)}", standard.keys, elm.read(elm.available()).keys)
        }
        assertEquals(mapOf("mgear" to 80.0, "mbody" to 70.0, "mbmw" to 90.0, "mtire" to 20.0, "maudi" to 60.0), got.mapValues { Math.round(it.value * 10) / 10.0 })
        assertEquals(6, scan.checked)
        // from now on every one of them is read in turn, one computer at a time
        val again = HashMap<String, Double?>(); repeat(5) { again += scan.read(elm, 6); assertEquals(standard.keys, elm.read(elm.available()).keys) }
        assertEquals(got.keys, again.keys); assertTrue(again.values.all { it != null })
        elm.readCodes(); assertEquals("7DF", car.header)
        assertTrue("only requests that read", car.sent.all { it.startsWith("AT") || it.take(2) in setOf("01", "02", "03", "07", "0A", "09", "21", "22") })

        // remembered: the next connection asks nothing again
        val next = MakerScan(asks, standard.keys, scan.save())
        assertTrue(next.done); car.sent.clear(); repeat(5) { next.read(elm, 6) }
        assertEquals(got.keys, next.pids.map { it.key }.toSet())
        assertTrue(car.sent.none { it == "221E1D" })
        // another list (a changed model year, a newer app) starts over
        assertTrue(!MakerScan(asks.drop(1), standard.keys, scan.save()).done)
    }

    @Test fun aClonesMissingSettingsNeverBreakTheStandardReadings() = runBlocking {
        val asks = listOf(ask(bmw, "224402", sensor("mbmw")), ask(audi, "22028C", sensor("maudi")), ask(body, "22C101", sensor("mbody")), ask(gearbox, "221E1C", sensor("mgear")))
        val answers = asks.associate { (it.route to it.request) to "62 ${it.request.substring(2, 4)} ${it.request.substring(4)} 04 B0" }
        for (refused in listOf("ATCEA", "ATCRA", "ATFC", "ATTP7", "ATAR", "ATCP", "ATSH6F1", "ATSH")) {
            val car = Car('6', answers, setOf(refused)); val elm = Elm327(car); elm.start("Test"); elm.learn()
            val standard = elm.read(elm.available()).keys
            val scan = MakerScan(asks, standard)
            while (!scan.done) { scan.look(elm, 1); assertEquals(refused, standard, elm.read(elm.available()).keys) }
            if (refused == "ATCEA") assertEquals(setOf("maudi", "mbody", "mgear"), scan.pids.map { it.key }.toSet())
        }
    }

    @Test fun carsWithLongAddressesWorkToo() = runBlocking {
        val engine = Route("18DA10F1", "18DAF110"); val cluster = Route("18DA60F1", "18DAF160")
        // the adapter lets the usual 18DAF1xx answers through by itself, so no receive address is set
        val car = Car('7', mapOf((engine.copy(receive = "") to "222028") to "62 20 28 04 B0", (cluster.copy(receive = "") to "222201") to "62 22 01 04 B0"))
        val elm = Elm327(car); elm.start("Honda"); elm.learn()
        val standard = elm.read(elm.available()).keys
        val scan = MakerScan(listOf(ask(engine, "222028", sensor("ma")), ask(cluster, "222201", sensor("mb"))), standard)
        while (!scan.done) { scan.look(elm, 1); assertEquals(standard, elm.read(elm.available()).keys) }
        assertEquals(setOf("ma", "mb"), scan.pids.map { it.key }.toSet())
    }

    @Test fun aComputerThatIsntThereIsLeftAloneAndABusyOneIsAskedOnceMore() = runBlocking {
        val asks = (0x10..0x20).map { ask(gearbox, "2211%02X".format(it), sensor("m$it")) } + ask(Route("7E0"), "221234", sensor("mbusy"))
        val car = Car('6', mapOf((Route("7E0") to "221234") to "7F 22 22")); val elm = Elm327(car); elm.start("Test")
        val scan = MakerScan(asks, emptySet())
        while (!scan.done) scan.look(elm, 4)
        assertEquals(3, car.sent.count { it.startsWith("2211") }); assertEquals(2, car.sent.count { it == "221234" })
        assertTrue(scan.pids.isEmpty())
    }

    @Test fun aStandardReadingIsNotRepeatedAndOnlyAConfirmedOneTakesItsPlace() = runBlocking {
        val r = Route("7E0"); val reply = "62 F4 05 04 B0"
        suspend fun keys(standard: Set<String>, sure: Boolean): List<String> {
            val elm = Elm327(Car('6', mapOf((r to "22F405") to reply))); elm.start("Test")
            return MakerScan(listOf(ask(r, "22F405", sensor("mcool", same = "coolant"), sure = sure)), standard).also { while (!it.done) it.look(elm, 9) }.pids.map { it.key }
        }
        assertEquals(emptyList<String>(), keys(setOf("coolant"), true))
        assertEquals(listOf("coolant"), keys(emptySet(), true))
        val elm = Elm327(Car('6', mapOf((r to "22F405") to reply))); elm.start("Test")
        fun two(sure: Boolean) = MakerScan(listOf(ask(r, "22F405", sensor("mtwo"), sensor("mtwo", scale = 0.05), sensor("mone", bit = 8, length = 8), sure = sure)), emptySet())
        assertEquals("two ways to read it: neither is shown", listOf("mone"), two(false).also { it.look(elm, 9) }.pids.map { it.key })
        assertEquals(listOf("mtwo", "mone"), two(true).also { it.look(elm, 9) }.pids.map { it.key })
        assertEquals(listOf("mcool"), keys(emptySet(), false))   // so a wrong guess can't raise the overheating warning
    }

    @Test fun valuesAreReadTheWayTheListSays() {
        fun d(vararg b: Int) = b
        assertEquals(80.0, sensor("a").read(d(0x04, 0xB0))!!, 1e-9)
        assertNull("too short", sensor("a").read(d(0x04)))
        assertNull("no value", sensor("a", max = null).read(d(0xFF, 0xFF)))
        assertNull("past its limits", sensor("a", max = 100.0).read(d(0x10, 0x00)))
        assertNull(sensor("a", empty = 80.0).read(d(0x04, 0xB0)))
        assertEquals(-2.0, sensor("a", length = 8, scale = 1.0, add = 0.0, min = -128.0, max = 127.0, signed = true).read(d(0xFE))!!, 1e-9)
        assertEquals(0x1234.toDouble(), sensor("a", bit = 8, scale = 1.0, add = 0.0, max = 65535.0, low = true).read(d(0, 0x34, 0x12))!!, 1e-9)
        assertEquals(5.0, sensor("a", bit = 3, length = 3, scale = 1.0, add = 0.0, max = 7.0).read(d(0b00010100))!!, 1e-9)
        val a = ask(Route("7E0"), "22115A", sensor("a"))
        assertEquals(listOf(1, 2), a.data("62 11 5A 01 02\r\r>")!!.toList())
        assertEquals("a long answer in pieces", 9, a.data("00C\r0: 62 11 5A 01 02 03\r1: 04 05 06 07 08 09 00\r\r>")!!.size)
        assertNull(a.data("62 11 5B 01 02")); assertNull(a.data("NO DATA")); assertEquals(0x31, a.refusal("7F 22 31"))
        assertEquals("Sport", Pids.text(Pid(Pids.MAKER, "m", "Mode", "", 0, measure = "pick:0=Off|1=Sport") { null }, 1.0, "mi"))
        assertEquals("7", Pids.text(Pid(Pids.MAKER, "m", "Mode", "", 0, measure = "pick:0=Off|1=Sport") { null }, 7.0, "mi"))
    }

    @Test fun everyVehicleGetsTheRightList() {
        val names = makers.readLines().filter { it.startsWith("M\t") }.map { it.split('\t')[1] }.toSet()
        for ((car, list) in listOf(("Lexus" to "RC 350") to "Lexus-RC", ("Lexus" to "RC") to "Lexus-RC", ("Lexus" to "IS250") to "Lexus-IS", ("Lexus" to "ES 350 F Sport") to "Lexus-ES",
            ("Ford" to "F-150 Lariat") to "Ford-F-150", ("Ford" to "F150") to "Ford-F-150", ("Chevy" to "Silverado") to "Chevrolet-Silverado", ("BMW" to "328i") to "BMW-3-Series",
            ("BMW" to "M340i xDrive") to "BMW-3-Series", ("BMW" to "X3 xDrive30i") to "BMW-X3", ("Mercedes-Benz" to "C 300") to "Mercedes-Benz-C-Class",
            ("Mercedes" to "GLC300 4MATIC") to "Mercedes-Benz-GLC-Class", ("toyota" to "camry hybrid le") to "Toyota-Camry-Hybrid", ("Opel" to "Astra") to "VauxhallOpel-Astra", ("Kia" to "") to "Kia",
            ("Toyota" to "Nothing like it") to "Toyota"))
            if (list in names || list == "Lexus-RC") assertEquals("$car", list, MakerBook.match(names, car.first, car.second)) else println("not in OBDb: $list")
        assertNull(MakerBook.match(names, "", "RC")); assertNull(MakerBook.match(names, "Homemade", "Cart"))
    }

    @Test fun theWholeListLoadsAndOnlyReads() {
        assertEquals("the web shows the same names", java.io.File(root, "web/obd/names.tsv").readText(), java.io.File(root, "android/app/src/main/resources/obd/names.tsv").readText())
        val lines = makers.readLines()
        assertTrue(lines.filter { it.startsWith("C\t") }.all { Regex("(21[0-9A-F]{2}|22[0-9A-F]{4})").matches(it.split('\t')[2]) })
        assertTrue("credited", lines.take(3).joinToString("").contains("OBDb") && lines.take(3).joinToString("").contains("CC BY-SA 4.0"))
        val makes = lines.filter { it.startsWith("M\t") }.map { it.split('\t')[1].substringBefore('-') }.toSet()
        assertTrue("${makes.size} makes", makes.size >= 50)
        for ((make, model) in listOf("Lexus" to "RC 350", "Ford" to "F-150", "Honda" to "Civic", "Hyundai" to "Tucson", "BMW" to "330i", "Volkswagen" to "Golf")) {
            val asks = MakerBook.asks(make, model, 2018)
            assertTrue("$make $model: ${asks.size}", asks.size > 5)
            val known = Pids.GROUPS.map { it.first }.toSet()
            for (s in asks.flatMap { it.sensors }) { assertTrue(s.pid.key, Regex("[a-z0-9_]{1,16}").matches(s.pid.key)); assertTrue(s.pid.group in known); assertNotNull(Pids.find(s.pid.key)) }
        }
        assertTrue(MakerBook.asks("Homemade", "Cart", null).isEmpty())
    }
}
