// PulseReconnectTest.kt — a connection that drops on the road comes back by itself, and one missed answer isn't a drop (D196).  The
// adapter is the demo one, made to misbehave; a real adapter and car can't run here.
package com.ratchetwrench.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.ratchetwrench.app.data.AppDatabase
import com.ratchetwrench.app.data.Pulse
import com.ratchetwrench.app.data.SecureStore
import com.ratchetwrench.app.data.Vehicle
import com.ratchetwrench.app.domain.obd.DemoLink
import com.ratchetwrench.app.domain.obd.Elm327
import com.ratchetwrench.app.domain.obd.ObdException
import com.ratchetwrench.app.domain.obd.ObdLink
import com.ratchetwrench.app.domain.obd.StreamLink
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.PipedInputStream
import java.io.PipedOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = TestApp::class)
class PulseReconnectTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    /** The demo adapter that loses its connection, or goes quiet, when told to. */
    private class Shaky : ObdLink {
        val demo = DemoLink()
        @Volatile var gone = false
        @Volatile var quietFor = 0
        /** The car's count of the distance driven, when a test moves it. */
        var vin: String? = null
        /** The odometer in km, as a Lexus engine computer gives it. */
        var odometer: java.util.concurrent.atomic.AtomicInteger? = null
        var count: java.util.concurrent.atomic.AtomicInteger? = null
        override suspend fun send(cmd: String, timeoutMs: Long): String {
            if (gone) throw ObdException("The adapter stopped answering.")
            if (quietFor > 0 && !cmd.startsWith("AT")) { quietFor--; return "NO DATA\r\r>" }
            odometer?.let { if (cmd == "2128") return "61 28 %06X\r\r>".format(it.get()) }
            vin?.let { if (cmd == "0902") return "014\r0:490201" + it.take(3).hex() + "\r1:" + it.substring(3, 10).hex() + "\r2:" + it.substring(10).hex() + "\r\r>" }
            count?.let { if (cmd == "0131") return "41 31 %04X\r\r>".format(it.get()); if (cmd.startsWith("01") && cmd.length > 4) return "NO DATA\r\r>" }
            return demo.send(cmd, timeoutMs)
        }
        override fun close() = demo.close()
    }
    private companion object { fun String.hex() = map { "%02X".format(it.code) }.joinToString("") }
    private val links = java.util.Collections.synchronizedList(ArrayList<Shaky>())
    private val waits = Pulse.RECONNECT_MS

    @Before fun start() {
        Pulse.roundMs = 20; Pulse.RECONNECT_MS = longArrayOf(50, 50, 50)
        Pulse.openForTests = { _, _ -> Shaky().also { links += it } }
        SecureStore(ctx).obdAddress = "demo"
        runBlocking { AppDatabase.get(ctx).vehicles().upsert(Vehicle(id = "v", make = "Lexus", model = "RC 350")) }
    }
    @After fun stop() { Pulse.disconnect(); Pulse.openForTests = null; Pulse.roundMs = 200; Pulse.RECONNECT_MS = waits }

    private suspend fun until(what: String, test: () -> Boolean) =
        try { withTimeout(20_000) { while (!test()) delay(10) } } catch (e: Exception) { throw AssertionError("$what: ${Pulse.state.value}\n${SecureStore(ctx).obdLog}", e) }

    @Test fun aDropComesBackByItself() = runBlocking {
        Pulse.connect(ctx, "v")
        until("connects") { Pulse.connected("v") && Pulse.live.value.isNotEmpty() }
        links[0].gone = true
        until("connects again") { links.size == 2 && Pulse.connected("v") && Pulse.live.value.isNotEmpty() }
        val log = SecureStore(ctx).obdLog
        assertTrue(log, log.contains("Dropped after") && log.contains("The adapter stopped answering"))
    }

    @Test fun oneQuietMomentIsNotADrop() = runBlocking {
        Pulse.connect(ctx, "v")
        until("connects") { Pulse.connected("v") && Pulse.live.value.isNotEmpty() }
        withTimeout(20_000) { while (AppDatabase.get(ctx).diag().openCodes("v").isEmpty()) delay(10) }
        links[0].quietFor = 40
        until("the quiet passes") { links[0].quietFor == 0 }
        delay(500)
        assertTrue(Pulse.state.value.toString(), Pulse.connected("v"))
        assertEquals("the same connection", 1, links.size)
        assertTrue("codes the car didn't get to answer for aren't closed", AppDatabase.get(ctx).diag().openCodes("v").isNotEmpty())
    }

    @Test fun theMileageGoesUpWhileDrivingAndAfterADrop() = runBlocking {
        SecureStore(ctx).obdAddress = "00:00:00:00:00:01"   // not the demo, which never moves a mileage
        AppDatabase.get(ctx).vehicles().upsert(Vehicle(id = "v", make = "Lexus", model = "RC 350", current_mileage = 174_611, mileage_unit = "mi"))
        val km = java.util.concurrent.atomic.AtomicInteger(4741)
        Pulse.openForTests = { _, _ -> Shaky().also { it.count = km; links += it } }
        suspend fun miles(atLeast: Int) = withTimeout(30_000) { while ((AppDatabase.get(ctx).vehicles().get("v")?.current_mileage ?: 0) < atLeast) delay(10) }
        Pulse.connect(ctx, "v")
        until("paired") { SecureStore(ctx).obdMileageAnchor("v").isNotEmpty() }
        km.addAndGet(10); miles(174_617)
        links[0].gone = true
        until("connects again") { links.size == 2 && Pulse.connected("v") }
        km.addAndGet(10); miles(174_623)
        assertEquals("one odometer entry for the drive", 1, AppDatabase.get(ctx).odometer().observeFor("v").first().size)
    }

    @Test fun theDetailsSayHowTheConnectionIsDoingAndNeverTheVin() = runBlocking {
        val fake = object : ObdLink {
            override suspend fun send(cmd: String, timeoutMs: Long) = when (cmd) {
                "010C" -> "41 0C 0B E0\r\r>"; "0131" -> "NO DATA\r\r>"; "0902" -> "49 02 01 4A 54 48\r\r>"; "010D" -> "CAN ERROR\r\r>"; "ATRV" -> "12.6V\r\r>"; else -> "" }
            override fun close() {}
        }
        var t = 0L
        val m = com.ratchetwrench.app.domain.obd.MeteredLink(fake) { t += 25; t }
        for (c in listOf("ATRV", "010C", "0131", "0902", "010D", "0105")) m.send(c, 100)
        val l = m.lines().toMap()
        assertEquals("5 asked, 3 answered", l["Requests"]); assertEquals("25 ms on average, 25 ms at most", l["Answer speed"])
        assertEquals("1", l["Missed answers"]); assertEquals("1", l["Not available in the car"]); assertEquals("CAN ERROR 1", l["Adapter errors"])
        assertTrue(m.last(), m.last().contains("0902 = (hidden)") && m.last().contains("0105 = nothing") && !m.last().contains("4A 54"))

        Pulse.connect(ctx, "v")
        until("details") { SecureStore(ctx).obdDetails.contains("Answer speed") }
        val text = com.ratchetwrench.app.ui.screens.pulse.ConnectionReport.of(ctx).text()
        for (want in listOf("VIN check: ", "App: Ratchet Wrench", "Adapter: ", "Car's connection: ", "Vehicle: Lexus RC 350", "Missed answers: ", "Mileage: ", "LOG", "Connected:")) assertTrue(want + "\n" + text, text.contains(want))
    }

    @Test fun anotherVinAsksTheOwnerAndTheAnswerIsRemembered() = runBlocking {
        SecureStore(ctx).obdAddress = "00:00:00:00:00:01"
        AppDatabase.get(ctx).vehicles().upsert(Vehicle(id = "v", make = "Honda", model = "Accord", vin = "1HGCM82633A004352", current_mileage = 1000, mileage_unit = "mi"))
        val km = java.util.concurrent.atomic.AtomicInteger(500)
        Pulse.openForTests = { _, _ -> Shaky().also { it.count = km; it.vin = "11111111111111111"; links += it } }
        Pulse.connect(ctx, "v")
        until("asks") { Pulse.state.value.otherVin == "11111111111111111" }
        km.addAndGet(50); delay(500)
        assertEquals(1000, AppDatabase.get(ctx).vehicles().get("v")?.current_mileage)
        Pulse.thisIsTheCar(ctx)
        until("paired") { SecureStore(ctx).obdMileageAnchor("v").isNotEmpty() }
        km.addAndGet(50)
        withTimeout(30_000) { while ((AppDatabase.get(ctx).vehicles().get("v")?.current_mileage ?: 0) < 1031) delay(10) }
        Pulse.connect(ctx, "v")
        until("connects again") { links.size == 2 && Pulse.connected("v") && SecureStore(ctx).obdDetails.contains("confirmed by you") }
        assertEquals(null, Pulse.state.value.otherVin)
    }

    @Test fun theCarsOdometerReplacesTheMileage() = runBlocking {
        SecureStore(ctx).obdAddress = "00:00:00:00:00:01"
        suspend fun miles() = AppDatabase.get(ctx).vehicles().get("v")?.current_mileage
        suspend fun reach(want: Int) = try { withTimeout(20_000) { while (miles() != want) delay(10) } } catch (e: Exception) { throw AssertionError("wanted $want, has ${miles()}: ${Pulse.state.value}\n${SecureStore(ctx).obdLog}", e) }
        AppDatabase.get(ctx).vehicles().upsert(Vehicle(id = "v", make = "Lexus", model = "RC 350", year = 2015, current_mileage = 90_000, mileage_unit = "mi"))
        val odo = java.util.concurrent.atomic.AtomicInteger(281_000)          // 174,605 mi
        Pulse.openForTests = { _, _ -> Shaky().also { it.odometer = odo; links += it } }
        // far from the app's number: the owner is asked, and nothing changes until then
        Pulse.connect(ctx, "v")
        until("asks") { Pulse.state.value.odometerAsk == 174_605 }
        assertEquals(90_000, miles())
        Pulse.odometerIs(ctx, true); reach(174_605)
        // from then on it wins without asking, also over a higher number typed in the app
        AppDatabase.get(ctx).vehicles().upsert(AppDatabase.get(ctx).vehicles().get("v")!!.copy(current_mileage = 180_000))
        odo.addAndGet(10); Pulse.connect(ctx, "v")
        reach(174_611); until("says so") { Pulse.state.value.odometerOn }
        // refused: not used again
        Pulse.odometerIs(ctx, false); odo.addAndGet(100); Pulse.connect(ctx, "v")
        until("connected") { links.size == 3 && Pulse.connected("v") && Pulse.live.value.isNotEmpty() }
        delay(500); assertEquals(174_611, miles()); assertEquals(null, Pulse.state.value.odometerAsk)
    }

    @Test fun aClearFromBeforePulseGoesInHistoryAtItsMileage() = runBlocking {
        SecureStore(ctx).obdAddress = "00:00:00:00:00:01"
        val db = AppDatabase.get(ctx)
        db.vehicles().upsert(Vehicle(id = "v", make = "Lexus", model = "RC 350", year = 2015, current_mileage = 100_000, mileage_unit = "mi"))
        val km = java.util.concurrent.atomic.AtomicInteger(4794)              // 2,978 mi
        Pulse.openForTests = { _, _ -> Shaky().also { it.count = km; links += it } }
        suspend fun events() = db.diag().observeEvents("v").first()
        suspend fun reach(what: String, test: suspend () -> Boolean) = try { withTimeout(20_000) { while (!test()) delay(10) } } catch (e: Exception) { throw AssertionError("$what: ${events()}", e) }
        Pulse.connect(ctx, "v")
        reach("added") { events().size == 1 }
        assertEquals("outside", events()[0].kind); assertEquals(97_022, events()[0].mileage)
        // the mileage is corrected: so is the clear's.  Still one event after connecting again
        db.vehicles().upsert(db.vehicles().get("v")!!.copy(current_mileage = 90_000))
        reach("corrected") { events().single().mileage == 87_022 }
        Pulse.connect(ctx, "v")
        until("connects again") { links.size == 2 && Pulse.connected("v") && Pulse.live.value.isNotEmpty() }
        delay(300); assertEquals(1, events().size)
    }

    @Test fun aLexusDashGivesItsOdometerInItsOwnUnit() {
        val asks = com.ratchetwrench.app.domain.obd.MakerBook.odometers("Lexus")
        assertEquals(listOf("7E0:2128", "701:220103", "700:220103"), asks.map { it.id })
        fun shown(i: Int, reply: String) = asks[i].data(reply)?.let { asks[i].sensors[0].read(it) }?.let { com.ratchetwrench.app.domain.obd.OdometerFinder.shown(it, "mi") }
        assertEquals("miles", 174_611, shown(1, "62 01 03 02 02 AA 13"))
        assertEquals("km", 174_611, shown(1, "62 01 03 01 04 49 B2"))
        assertEquals(174_611, shown(0, "61 28 04 49 B2"))
        assertEquals(null, shown(1, "62 01 03 00 02 AA 13")); assertEquals(null, shown(0, "61 28 FF FF FF")); assertEquals(null, shown(0, "7F 21 12"))
        assertTrue(com.ratchetwrench.app.domain.obd.MakerBook.odometers("Ford").isEmpty())
    }

    @Test fun onlyAClearNoIsAnotherCar() {
        val mine = "1HGCM82633A004352"
        fun same(saved: String, read: String?, ok: String = "") = com.ratchetwrench.app.domain.obd.VinCheck.of(saved, read, ok).same
        assertEquals(true, same(" 1hgcm82633a004352 ", mine))
        assertEquals(null, same(mine, null)); assertEquals(null, same("", mine))
        assertEquals("a garbled reading", null, same(mine, "1HGCM82633A004353"))
        assertEquals("a typo in the saved one", true, same("1HGCM82633A004353", mine))
        assertEquals(false, same("11111111111111111", mine)); assertEquals(true, same("11111111111111111", mine, mine))
    }

    @Test fun noAnswerToACodeReadIsNotTheSameAsNoCodes() = runBlocking {
        val link = Shaky(); val e = Elm327(link); e.start("Lexus")
        assertTrue(e.readCodes().answered)
        link.demo.codesStored.clear(); link.demo.codesPending.clear()
        assertTrue("no codes is an answer", e.readCodes().answered)
        link.quietFor = 1_000
        assertFalse(e.readCodes().answered)
    }

    @Test fun aFirstTryThatFailsSaysSoAtOnce() = runBlocking {
        Pulse.openForTests = { _, _ -> throw ObdException("Couldn't reach the adapter.") }
        Pulse.connect(ctx, "v")
        until("says so") { Pulse.state.value.phase == "error" }
        assertEquals("Couldn't reach the adapter.", Pulse.state.value.message)
    }

    @Test fun aLateAnswerIsNotTakenForTheNextOne() = runBlocking {
        val fromAdapter = PipedInputStream(4096); val adapter = PipedOutputStream(fromAdapter)
        val toAdapter = PipedInputStream(4096); val fromPhone = PipedOutputStream(toAdapter)
        val t = Thread {
            val cmd = StringBuilder()
            runCatching { while (true) {
                val c = toAdapter.read().toChar()
                if (c == ' ') continue
                if (c != '\r') { cmd.append(c); continue }
                val asked = cmd.toString(); cmd.clear()
                if (asked == "010C") Thread.sleep(400)   // slower than the 200 ms it is given
                adapter.write("41 ${asked.substring(2)} 11\r\r>".toByteArray()); adapter.flush()
            } }
        }.apply { isDaemon = true; start() }
        val link = StreamLink(fromAdapter, fromPhone) { adapter.close() }
        assertEquals("", link.send("010C", 200))
        assertEquals("41 0D 11", link.send("010D", 1000).trim())
        assertEquals("41 05 11", link.send("0105", 1000).trim())
        link.close(); t.interrupt()
    }
}
