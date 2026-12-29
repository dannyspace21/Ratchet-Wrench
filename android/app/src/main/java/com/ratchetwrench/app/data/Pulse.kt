// Pulse.kt — the OBD-II adapter connection (issue #21, D141).  One adapter, one vehicle at a time.
//
//  * Connecting runs in the background and never blocks the screen; every failure becomes a plain message, never a crash.
//  * While connected: the readings that move while driving refresh every round and the rest take turns, codes are read every minute,
//    and a reading of each value is saved about once a minute for Frodo.  The vehicle's mileage follows the car (LiveMileage) and
//    readings past a safe limit show a warning on the Pulse tab (LiveWatch).  The trip is counted too (TripMeter).
//  * So it keeps recording with the app closed, a quiet notification shows while it's connected (PulseService, D191).  Nothing else notifies,
//    except a NEW trouble code.
//  * While the car stands still, the manufacturer's own sensors are tried a few at a time (MakerScan); those that answer are read from then
//    on, on this and later trips.
//  * A connection that drops is made again by itself for about ten minutes (D196).  A missed answer or two isn't a drop.
//  * The quiet check (PulseCheckWorker) connects on its own now and then, reads the codes, and lets go.
//  * Everything is kept on the phone (Diagnostics.kt); the computer is never needed.
package com.ratchetwrench.app.data

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.ratchetwrench.app.domain.obd.CodeRead
import com.ratchetwrench.app.domain.obd.DemoLink
import com.ratchetwrench.app.domain.obd.DtcText
import com.ratchetwrench.app.domain.obd.Elm327
import com.ratchetwrench.app.domain.obd.HealthSigns
import com.ratchetwrench.app.domain.obd.LiveAlert
import com.ratchetwrench.app.domain.obd.LiveMileage
import com.ratchetwrench.app.domain.obd.LiveWatch
import com.ratchetwrench.app.domain.obd.MakerBook
import com.ratchetwrench.app.domain.obd.MakerScan
import com.ratchetwrench.app.domain.obd.MeteredLink
import com.ratchetwrench.app.domain.obd.MileageAnchor
import com.ratchetwrench.app.domain.obd.Misfires
import com.ratchetwrench.app.domain.obd.ObdException
import com.ratchetwrench.app.domain.obd.ObdLink
import com.ratchetwrench.app.domain.obd.OdometerFinder
import com.ratchetwrench.app.domain.obd.OutsideNow
import com.ratchetwrench.app.domain.obd.Pid
import com.ratchetwrench.app.domain.obd.Pids
import com.ratchetwrench.app.domain.obd.SpeedMiles
import com.ratchetwrench.app.domain.obd.StreamLink
import com.ratchetwrench.app.domain.obd.SwingRecorder
import com.ratchetwrench.app.domain.obd.TripMeter
import com.ratchetwrench.app.domain.obd.Trips
import com.ratchetwrench.app.domain.obd.VinCheck
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import java.util.UUID

/** The words for each code, from assets/dtc_codes.json (read once). */
object DtcCatalog {
    @Volatile private var map: Map<String, String>? = null
    fun get(context: Context): Map<String, String> = map ?: synchronized(this) {
        map ?: runCatching {
            val text = context.assets.open("dtc_codes.json").bufferedReader().use { it.readText() }
            Json.parseToJsonElement(text).jsonObject.mapValues { it.value.jsonPrimitive.content }
        }.getOrDefault(emptyMap()).also { map = it }
    }
    fun describe(context: Context, code: String) = DtcText.describe(code, get(context))
}

/** How a read changes the saved codes.  Pure, so it is unit tested. */
object DiagMerge {
    data class Result(val save: List<DiagCode>, val new: List<DiagCode>)

    /**
     * [open] = the vehicle's open codes before this read.  A code read again is updated; a new one is added (and returned in [Result.new]);
     * an open code the car no longer reports is closed ("car").  Permanent codes stay open until the car itself stops reporting them.
     */
    fun merge(vehicleId: String, open: List<DiagCode>, read: CodeRead, now: String, mileage: Int?, describe: (String) -> String): Result {
        val save = ArrayList<DiagCode>(); val new = ArrayList<DiagCode>()
        val byCode = open.associateBy { it.code }
        for (f in read.codes) {
            val frozen = read.freeze[f.code]?.entries?.joinToString(";") { "${it.key}=${it.value}" }.orEmpty()
            val old = byCode[f.code]
            if (old != null) save.add(old.copy(status = f.status, last_seen = now, freeze = old.freeze.ifEmpty { frozen }))
            else DiagCode(vehicle_id = vehicleId, code = f.code, status = f.status, description = describe(f.code).take(255), first_seen = now, last_seen = now,
                mileage = mileage, freeze = frozen).also { save.add(it); new.add(it) }
        }
        val still = read.codes.map { it.code }.toSet()
        for (o in open) if (o.code !in still) save.add(o.copy(cleared_at = now, cleared_by = "car"))
        return Result(save, new)
    }
}

/** A Bluetooth Classic (serial port) link to an ELM327 adapter. */
class BluetoothLink private constructor(socket: BluetoothSocket) : StreamLink(socket.inputStream, socket.outputStream, { socket.close() }) {
    companion object {
        private val SPP = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

        @SuppressLint("MissingPermission")
        suspend fun open(context: Context, address: String): BluetoothLink = runInterruptible(Dispatchers.IO) {
            if (!Pulse.hasPermission(context)) throw ObdException("Ratchet Wrench needs the Nearby devices permission to talk to the adapter.")
            val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: throw ObdException("This phone has no Bluetooth.")
            if (!adapter.isEnabled) throw ObdException("Bluetooth is off. Turn it on and try again.")
            val device = runCatching { adapter.getRemoteDevice(address) }.getOrNull() ?: throw ObdException("That adapter isn't paired with this phone any more.")
            runCatching { adapter.cancelDiscovery() }
            // Most adapters take the normal connection; some clones only take the "insecure" one.
            val socket = try { device.createRfcommSocketToServiceRecord(SPP).also { it.connect() } }
                catch (e: Exception) {
                    try { device.createInsecureRfcommSocketToServiceRecord(SPP).also { it.connect() } }
                    catch (e2: Exception) { throw ObdException("Couldn't reach the adapter. Check it's plugged in, the ignition is on, and no other app is using it.") }
                }
            BluetoothLink(socket)
        }
    }
}

object Pulse {
    /** off | connecting | on | error.  [message] says what went wrong (error) or what is happening (connecting). */
    data class State(val phase: String = "off", val vehicleId: String? = null, val adapter: String = "", val message: String? = null, val values: Int = 0,
                     /** The adapter answers but the car doesn't: its ignition is off (error only). */
                     val carOff: Boolean = false,
                     /** The VIN the car gives when it isn't the vehicle's: the owner is asked whether this is the right car. */
                     val otherVin: String? = null,
                     /** The car's odometer reads this, too far from the mileage in the app to use it without asking (in the vehicle's unit). */
                     val odometerAsk: Int? = null,
                     /** The mileage is the car's odometer. */
                     val odometerOn: Boolean = false)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private val _live = MutableStateFlow<Map<String, Double>>(emptyMap())
    val live: StateFlow<Map<String, Double>> = _live
    private val _available = MutableStateFlow<List<Pid>>(emptyList())
    val available: StateFlow<List<Pid>> = _available

    private val _alerts = MutableStateFlow<List<LiveAlert>>(emptyList())
    /** Readings past a safe limit right now (LiveWatch), the serious ones first. */
    val alerts: StateFlow<List<LiveAlert>> = _alerts

    private val _light = MutableStateFlow(false)
    /** The check engine light is on, by the car's own word at the last look at its codes. */
    val light: StateFlow<Boolean> = _light

    private val _outside = MutableStateFlow<Set<String>>(emptySet())
    /** Readings outside their normal range for what the engine is doing (LiveRange). */
    val outside: StateFlow<Set<String>> = _outside
    private val _sure = MutableStateFlow<Set<String>>(emptySet())
    /** The manufacturer's sensors that are confirmed for this model and year. */
    val sure: StateFlow<Set<String>> = _sure
    private val _misfires = MutableStateFlow<Map<Int, Int>?>(null)
    /** Misfires this drive by cylinder; null when the car doesn't count them (or hasn't said yet). */
    val misfires: StateFlow<Map<Int, Int>?> = _misfires
    /** The lowest and highest of a reading since connecting (metric). */
    fun range(key: String): Pair<Double, Double>? = synchronized(minute) { peaks[key] }
    private val peaks = HashMap<String, Pair<Double, Double>>()
    /** The demo car's pedal, so the leak test can be tried without a car.  Nothing on a real one. */
    fun demoPedal(rpm: Double?) { lastDemo?.pedal = rpm }
    private fun forget() {
        _live.value = emptyMap(); _alerts.value = emptyList(); _search.value = null; _light.value = false; _outside.value = emptySet(); _sure.value = emptySet(); _misfires.value = null
        synchronized(minute) { minute.clear(); peaks.clear() }
    }

    /** The last minute of a reading (milliseconds, metric), oldest first, for its live graph. */
    fun recent(key: String): List<Pair<Long, Double>> = synchronized(minute) { minute[key]?.toList().orEmpty() }
    private val minute = HashMap<String, ArrayDeque<Pair<Long, Double>>>()
    private fun remember(now: Long, values: Map<String, Double>) = synchronized(minute) {
        for ((k, v) in values) peaks[k] = peaks[k]?.let { (lo, hi) -> minOf(lo, v) to maxOf(hi, v) } ?: (v to v)
        for ((k, v) in values) minute.getOrPut(k) { ArrayDeque() }.let { q -> q.addLast(now to v); while (q.first().first < now - 60_000) q.removeFirst() }
    }

    /** The drive being counted.  Kept over a short loss of the connection, so one drive stays one trip. */
    private var meter: Triple<String, TripMeter, Boolean>? = null

    /** The look for the manufacturer's own sensors: how many of the list were tried, and how many readings answered. */
    data class Search(val checked: Int, val total: Int, val found: Int, val paused: Boolean, val stopped: Boolean = false) { val done get() = checked >= total }
    private val _search = MutableStateFlow<Search?>(null)
    /** Null when there is no list for this car. */
    val search: StateFlow<Search?> = _search

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    @Volatile private var elm: Elm327? = null
    @Volatile private var generation = 0
    /** Someone is waiting for the car right now (Clear Codes, with the key being turned): try again at once, and don't stop trying. */
    @Volatile var hurry = false

    /** Tests: replaces how a link is opened (the demo adapter is used for "demo" either way). */
    @androidx.annotation.VisibleForTesting
    var openForTests: (suspend (Context, String) -> ObdLink)? = null
    /** Tests: the demo adapter of the current connection. */
    @androidx.annotation.VisibleForTesting
    var lastDemo: DemoLink? = null
    /** Tests: how long the live loop waits between rounds. */
    @androidx.annotation.VisibleForTesting
    var roundMs = 200L
    /** The readings that don't move quickly take turns: this many each round. */
    private const val SLOW_PER_ROUND = 8
    /** The manufacturer's requests read each round, and tried each round while the car stands still. */
    private const val MAKER_PER_ROUND = 6
    private const val LOOK_PER_ROUND = 8

    /** Reading codes and saving them, or clearing them, is one step: the regular look never sees half a clear. */
    private val codesLock = Mutex()

    /** Waits before asking a quiet car again, and before each new try after a drop (about ten minutes in all).  A connection this long was a good one. */
    private val ASK_AGAIN_MS = longArrayOf(300, 1_000, 2_000, 3_000, 4_000)
    @androidx.annotation.VisibleForTesting
    var RECONNECT_MS = longArrayOf(1_000, 3_000, 5_000, 10_000, 20_000, 30_000, 60_000, 60_000, 120_000, 120_000, 120_000)
    private const val TRIES_CAR_OFF = 5
    @androidx.annotation.VisibleForTesting
    var MISFIRE_EVERY_MS = 4_000L
    private const val STEADY_MS = 60_000L
    private const val DETAILS_EVERY_MS = 10_000L
    private const val LOG_EVERY_MS = 5 * 60_000L

    const val SAVE_EVERY_MS = 60_000L
    const val CODES_EVERY_MS = 60_000L
    /** At least 40 hours of driving: one snapshot a minute, or a few in a car with many readings (the computer keeps them all). */
    const val KEEP_SNAPSHOTS = 10_000

    fun hasPermission(context: Context) = Build.VERSION.SDK_INT < 31 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    suspend fun openLink(context: Context, address: String): ObdLink {
        openForTests?.let { return it(context, address) }
        return if (address == "demo") DemoLink().also { lastDemo = it } else BluetoothLink.open(context, address)
    }

    fun connected(vehicleId: String?) = _state.value.let { it.phase == "on" && (vehicleId == null || it.vehicleId == vehicleId) }

    /** Connect the chosen adapter to [vehicleId] and keep reading until [disconnect].  Safe to call again (reconnects). */
    fun connect(context: Context, vehicleId: String) {
        val app = context.applicationContext
        val store = SecureStore(app)
        val address = store.obdAddress
        if (address.isEmpty()) { _state.value = State("error", vehicleId, message = "Choose an adapter first (Settings > OBD-II adapter)."); return }
        disconnect()
        val name = store.obdName.ifBlank { "Adapter" }
        _state.value = State("connecting", vehicleId, name, "Connecting to $name…")
        val gen = ++generation
        PulseService.keepAlive(app, address)
        store.logObd("Connect")
        job = scope.launch {
            val drive = Drive(vehicleId)
            var tries = 0
            while (true) {
                val began = System.currentTimeMillis()
                var on = 0L
                val lost = try { session(app, store, address, name, drive, gen) { on = System.currentTimeMillis() }; return@launch }
                    catch (c: kotlinx.coroutines.CancellationException) { store.logObd("Stopped"); throw c }
                    catch (e: ObdException) { e }
                    catch (e: Exception) { ObdException("Lost the adapter: ${e.message ?: "unknown problem"}.") }
                if (gen != generation) return@launch
                val awake = app.getSystemService(android.os.PowerManager::class.java)?.isInteractive == true
                store.logObd((if (on > 0) "Dropped after ${(System.currentTimeMillis() - on) / 1000} s" else "No connection after ${(System.currentTimeMillis() - began) / 1000} s") +
                    ": ${lost.message}${if (drive.busy.isEmpty()) "" else " While ${drive.busy}."} Screen ${if (awake) "on" else "off"}.")
                if (on > 0) { drive.wasOn = true; drive.calm = true; drive.drops++ }
                drive.meter?.last()?.takeIf { it.isNotEmpty() }?.let { store.logObd("Last requests: $it") }
                if (on > 0 && System.currentTimeMillis() - on >= STEADY_MS) tries = 0
                // Never connected: say why.  Dropped on the road: connect again, a little later each time.  A car that is off answers nothing: fewer tries.
                if (!drive.wasOn || tries >= (if (lost.carOff) TRIES_CAR_OFF else RECONNECT_MS.size)) {
                    if (drive.wasOn) store.logObd("Stopped trying")
                    _state.value = State("error", vehicleId, name, lost.message, carOff = lost.carOff)
                    return@launch
                }
                _state.value = State("connecting", vehicleId, name, "The connection dropped. Reconnecting…")
                val until = System.currentTimeMillis() + RECONNECT_MS[tries++]
                while (System.currentTimeMillis() < until && !hurry) delay(100)
                if (hurry) { tries = 0; delay(1_000) }
            }
        }
    }

    private suspend fun about(name: String, e: Elm327, car: Vehicle?): List<Pair<String, String>> {
        suspend fun ask(cmd: String) = e.adapter(cmd).take(60)
        return listOf("Adapter" to "$name, ${e.adapterId.take(40)}", "Voltage at the port" to ask("ATRV"), "Car's connection" to ask("ATDP")) +
            listOfNotNull(car?.let { "Vehicle" to listOfNotNull(it.year?.toString(), it.make, it.model).joinToString(" ") }) +
            listOf("Readings" to "${e.available().size} live",
                "Car's list" to e.supported.sorted().joinToString(" ") { String.format(java.util.Locale.US, "%02X", it) },
                "Listed but not given" to e.notGiven.joinToString().ifEmpty { "none" })
    }
    private fun lines(l: List<Pair<String, String>>) = l.joinToString("\n") { "${it.first}: ${it.second}" }

    /** What stays the same when the connection drops and comes back: one drive, one trip, one odometer entry. */
    private class Drive(val vehicleId: String) {
        val saver = SnapshotSaver(vehicleId)
        val watch = LiveWatch()
        var trip: Trip? = null
        var wasOn = false
        /** After a drop: don't look for new sensors, and leave the computers with unusual addresses alone, for the rest of this drive. */
        var calm = false
        /** What was being asked, for the connection log. */
        var busy = ""
        var drops = 0
        /** The cylinders the car counts misfires for (null = not asked yet), and the last count of each. */
        var cylinders: List<Int>? = null
        val misfires = sortedMapOf<Int, Int>()
        var meter: MeteredLink? = null
    }

    /** One connection: reads until it is lost (throws) or [disconnect] ends it.  [onReady] is called once readings come in. */
    private suspend fun session(app: Context, store: SecureStore, address: String, name: String, drive: Drive, gen: Int, onReady: () -> Unit): Unit = kotlinx.coroutines.coroutineScope {
        val vehicleId = drive.vehicleId
        var link: ObdLink? = null
        var mine: Elm327? = null
        drive.busy = "connecting"
        try {
            drive.meter = null
            val metered = MeteredLink(openLink(app, address)); link = metered; drive.meter = metered
            if (gen != generation) return@coroutineScope
            _state.value = State("connecting", vehicleId, name, if (drive.wasOn) "The connection dropped. Reconnecting…" else "Finding the car's language… (up to 15 seconds)")
            val db = AppDatabase.get(app)
            val car = db.vehicles().get(vehicleId)
            val e = Elm327(link); mine = e; e.usualOnly = drive.calm; e.start(car?.make.orEmpty()); if (gen == generation) elm = e
            val first = e.learn()
            if (gen != generation) return@coroutineScope
            _available.value = e.available()
            _live.value = first
            _state.value = State("on", vehicleId, name, null, e.available().size)
            onReady()
            store.logObd("Connected: ${e.adapterId.take(40)}, ${e.available().size} readings")
            val standard = e.available()
            val scan = if (!e.canAddress || car == null) null else MakerScan(MakerBook.asks(car.make, car.model, car.year), standard.map { it.key }.toSet(), store.obdFound(vehicleId))
                .takeIf { it.total > 0 }
            var remembered = store.obdFound(vehicleId)
            val finder = OdometerFinder(if (!e.canAddress || car == null) emptyList() else MakerBook.odometers(car.make) + MakerBook.asks(car.make, car.model, car.year),
                store.obdOdometer(vehicleId), standard.any { it.key == "odometer" })
            finderNow = finder; var noted = 0; var gaveUp = false
            // The demo car isn't anyone's, so it never moves a vehicle's mileage.
            if (drive.trip == null && address != "demo") drive.trip = Trip(app, vehicleId)
            val trip = drive.trip
            if (trip != null) {
                fun look() { trip.vin = VinCheck.of(car?.vin.orEmpty(), trip.read, store.obdVinOk(vehicleId)) }
                if (trip.read == null) trip.read = e.vin()
                look()
                if (trip.vin.same == false) { trip.read = e.vin() ?: trip.read; look() }   // once more, before telling the owner it's another car
                if (gen != generation) return@coroutineScope
                tripNow = trip
                if (trip.vin.same == false) _state.value = _state.value.copy(otherVin = trip.read)
            }
            val gasoline = db.specs().find(vehicleId, "fuel_type")?.value?.contains("diesel", true) != true
            val counter = meter?.takeIf { it.first == vehicleId && it.third == gasoline }?.second ?: TripMeter(gasoline).also { meter = Triple(vehicleId, it, gasoline) }
            // Fuel economy needs the fuel rate or the air flow; the trip's distance needs only the speed.
            val fuel = standard.any { it.key == "fuel_rate" || (gasoline && it.key == "maf") }
            val own = if (standard.none { it.key == "speed" }) emptyList() else Trips.PIDS.filter { fuel || it.key == Trips.KM }
            _available.value = standard + own
            val (fast, slow) = standard.partition { it.key in Pids.FAST }
            var turn = 1
            var lastCodes = 0L; var lastSave = 0L
            // the drives before this one get their summary, so nothing is lost when their snapshots go (D205)
            launch(Dispatchers.Default) { try { db.diag().summarizeDrives(vehicleId) } catch (c: kotlinx.coroutines.CancellationException) { throw c } catch (x: Exception) { store.logObd("Drives not summed up: ${x.javaClass.simpleName}") } }
            val swings = SwingRecorder(store.obdSwings(vehicleId))
            val rear = slow.filter { it.key in SwingRecorder.KEYS }
            val facts = about(name, e, car)
            val began = System.currentTimeMillis(); var lastNote = 0L; var lastLine = began
            val odd = OutsideNow(); var lastCount = 0L; var cylinder = 0; var silent = 0
            metered.restart()
            while (isActive) {
                val now = System.currentTimeMillis()
                if (now - lastNote >= DETAILS_EVERY_MS) {
                    lastNote = now
                    store.obdDetails = lines(facts + ("VIN check" to (trip?.vin?.says ?: "not checked (demo)")) + ("Connected for" to "${(now - began) / 60_000} min, ${drive.drops} drops this drive") + metered.lines() +
                        ("Mileage" to (trip?.how() ?: "not followed (demo)")) + ("Updated" to java.time.LocalDateTime.now().withNano(0).toString().replace('T', ' ')))
                }
                if (now - lastLine >= LOG_EVERY_MS) { lastLine = now; store.logObd("Still connected: ${metered.brief()}. Mileage ${trip?.how() ?: "not followed"}") }
                if (now - lastCodes >= CODES_EVERY_MS) { lastCodes = now; drive.busy = "reading codes"; codesLock.withLock { saveCodes(app, vehicleId, e.readCodes(), notify = true) } }
                // Everything was read once while connecting; from then on the slower ones take turns.
                val asked = (fast + slow.drop((turn - 1) * SLOW_PER_ROUND).take(SLOW_PER_ROUND) +
                    if (HealthSigns.cruise(_live.value)) rear else emptyList()).distinct()   // every round while cruising: how they move is what counts
                turn = if (turn * SLOW_PER_ROUND >= slow.size) 1 else turn + 1
                drive.busy = "reading"
                var got = e.read(asked)
                // Nothing at all: put the adapter back to normal and ask again, for about ten seconds, before calling it a drop.
                var again = 0
                while (got.isEmpty() && asked.isNotEmpty() && again < ASK_AGAIN_MS.size) {
                    delay(ASK_AGAIN_MS[again++]); e.recover(); got = e.read(fast.ifEmpty { asked })
                    if (got.isNotEmpty()) store.logObd("Missed an answer, back after ${again} more")
                }
                if (got.isEmpty() && asked.isNotEmpty()) throw ObdException("The car stopped answering. Was the ignition turned off?", carOff = true)
                // A reading that went unanswered is dropped rather than left showing an old value.
                val askedKeys = asked.map { it.key }.toSet()
                val merged = _live.value.filterKeys { it !in askedKeys } + got
                val maker = LinkedHashMap<String, Double>()
                if (scan != null) {
                    drive.busy = "reading the manufacturer's sensors"
                    val read = scan.read(e, MAKER_PER_ROUND)
                    val still = (merged["speed"] ?: 0.0) < 1
                    val new = if (still && !scan.done && !drive.calm) { drive.busy = "looking for the manufacturer's sensors"; scan.look(e, LOOK_PER_ROUND) } else emptyMap()
                    for (p in scan.pids) (new[p.key] ?: if (p.key in read) read[p.key] else merged[p.key])?.let { maker[p.key] = it }
                    if (gen != generation) break
                    val now2 = scan.save()
                    if (now2 != remembered) { remembered = now2; store.setObdFound(vehicleId, now2) }
                    _search.value = Search(scan.checked, scan.total, scan.pids.size, !still, drive.calm)
                    if (standard.size + own.size + scan.pids.size != _available.value.size) {
                        _available.value = standard + own + scan.pids
                        _state.value = _state.value.copy(values = standard.size + scan.pids.size)
                    }
                }
                val all = LinkedHashMap<String, Double>()
                for (p in standard) merged[p.key]?.let { all[p.key] = it }   // always in the order they are shown
                all += maker
                if (gen != generation) break
                val counted = counter.update(now, all)
                val shown = all + if (own.isEmpty()) emptyMap() else Trips.live(counted, all, gasoline)
                remember(now, shown)
                _outside.value = odd.update(now, shown)
                scan?.let { _sure.value = it.sure }
                _live.value = shown
                // The car's own misfire counts, one cylinder at a time.  Like everything extra, not after the connection dropped.
                if (!drive.calm && (all["rpm"] ?: 0.0) > 400 && now - lastCount >= MISFIRE_EVERY_MS) {
                    lastCount = now; drive.busy = "reading the misfire counts"
                    val list = drive.cylinders ?: e.misfireCylinders().also { drive.cylinders = it; store.logObd(if (it.isEmpty()) "Misfires: this car doesn't count them" else "Misfires: counted for ${it.size} cylinders") }
                    if (list.isNotEmpty() && silent < list.size) {
                        val n = list[cylinder++ % list.size]; val count = e.misfires(n)
                        if (gen != generation) break
                        if (count == null) silent++ else { silent = 0; drive.misfires[n] = count }
                    }
                }
                if (drive.misfires.isNotEmpty()) _misfires.value = drive.misfires.toMap()
                if (address != "demo" && swings.add(now, all, got.keys)) store.setObdSwings(vehicleId, swings.save())
                val warned = _alerts.value.map { it.key }.toSet()
                _alerts.value = drive.watch.update(now, all)
                if (trip != null && trip.vin.same != false) {
                    drive.busy = "reading the odometer"
                    val odometer = finder.read(e, now, (merged["speed"] ?: 0.0) < 1 && !drive.calm, got["odometer"])
                    if (gen != generation) break
                    while (noted < finder.notes.size) store.logObd("Odometer: ${finder.notes[noted++]}")
                    if (finder.searched && !gaveUp) { gaveUp = true; store.logObd("Odometer: this car doesn't give it") }
                    try { if (odometer != null) trip.odometer(now, odometer, finder, gen) }
                    catch (c: kotlinx.coroutines.CancellationException) { throw c }
                    catch (x: Exception) { store.logObd("Mileage not saved: ${x.message ?: x.javaClass.simpleName}") }
                }
                try { trip?.update(now, got + maker.filterKeys { it in Trip.USES }) }
                catch (c: kotlinx.coroutines.CancellationException) { throw c }
                catch (x: Exception) { store.logObd("Mileage not saved: ${x.message ?: x.javaClass.simpleName}") }   // never a reason to let go of the car
                // The moment a warning starts is saved too, so it can be looked at afterwards.
                if (now - lastSave >= SAVE_EVERY_MS || _alerts.value.any { it.key !in warned }) {
                    lastSave = now
                    val km = db.vehicles().get(vehicleId)?.let { v -> v.current_mileage?.let { if (v.mileage_unit == "mi") it / 0.621371 else it.toDouble() } }
                    for (snap in drive.saver.next(now, all - maker.keys, maker, km, counted + drive.misfires.entries.associate { Misfires.key(it.key) to it.value.toDouble() })) db.diag().putSnapshot(snap)
                    if (db.diag().snapshotCount(vehicleId) > KEEP_SNAPSHOTS + 100) db.diag().trimSnapshots(vehicleId, KEEP_SNAPSHOTS)
                }
                delay(roundMs)
            }
        } finally {
            if (gen == generation) { if (elm === mine) elm = null; forget() }
            runCatching { link?.close() }
        }
    }

    fun disconnect() {
        generation++
        job?.cancel(); job = null
        elm?.close(); elm = null
        _available.value = emptyList(); forget()
        _state.value = State()
    }

    @Volatile private var tripNow: Trip? = null
    @Volatile private var finderNow: OdometerFinder? = null

    /** The owner's answer to "is this your car's odometer?".  Yes: it is the mileage from now on.  No: that way of reading it isn't used again. */
    fun odometerIs(context: Context, right: Boolean) {
        val id = _state.value.vehicleId ?: return; val f = finderNow ?: return
        if (right) f.trust() else f.refuse()
        SecureStore(context).run { setObdOdometer(id, f.save()); logObd(if (right) "Odometer confirmed by the owner" else "Odometer refused by the owner") }
        val at = _state.value.odometerAsk
        _state.value = _state.value.copy(odometerAsk = null, odometerOn = false)
        if (right && at != null) tripNow?.let { t -> scope.launch { runCatching { t.setExact(at) } } }
    }

    /** The owner says the car the adapter is in is this vehicle, although its VIN isn't the saved one: remembered, and counted from now on. */
    fun thisIsTheCar(context: Context) {
        val s = _state.value; val read = s.otherVin ?: return; val id = s.vehicleId ?: return
        SecureStore(context).run { setObdVinOk(id, read); logObd("VIN confirmed by the owner") }
        tripNow?.let { it.vin = VinCheck(true, "confirmed by you") }
        _state.value = _state.value.copy(otherVin = null)
    }

    /** One connection's mileage: raises the vehicle's mileage as it is driven, with one odometer entry for the whole trip. */
    private class Trip(private val context: Context, private val vehicleId: String) {
        /** The VIN the car gives, and whether that is this vehicle. */
        var read: String? = null
        @Volatile var vin = VinCheck(null, "not checked yet")
        private val sameCar get() = vin.same
        private val repo = Repository(context)
        private val entryId = newId()
        private val bySpeed = SpeedMiles.parse(repo.store.obdSpeedMiles(vehicleId))
        private var savedAt = 0L
        private var reads = ""      // how the mileage is followed, as last written in the connection log
        private var odometerAt = 0L      // when the car's odometer was last read; meanwhile nothing else moves the mileage
        private fun hasOdometer(now: Long) = odometerAt > 0 && now - odometerAt < 180_000
        private var count: Double? = null
        private var raised = 0
        /** For Connection details: how the mileage is followed, and what it did. */
        fun how() = "${reads.ifEmpty { "waiting for the first reading" }}; went up $raised this drive; car's count ${count?.let { "${it.toInt()} km" } ?: "not given"}; " +
            "${String.format(java.util.Locale.US, "%.1f", bySpeed.km)} km by speed since"
        companion object { val USES = setOf("clr_dist", "speed") }

        private fun follow(how: String) { if (reads != how) { reads = how; repo.store.logObd("Mileage: $how") } }

        suspend fun update(now: Long, values: Map<String, Double>) {
            if (sameCar == false) { follow("not followed, the car's VIN isn't the one saved for this vehicle"); return }
            values["clr_dist"]?.let { count = it }
            byCount(now, values)
            values["clr_dist"]?.let { firstClear(it) }
            values["speed"]?.let { bySpeed.add(now, it) }
            if (!hasOdometer(now) && bySpeed.due) {
                val v = repo.db.vehicles().get(vehicleId) ?: return
                val current = v.current_mileage ?: return follow("not followed, this vehicle has no mileage yet")
                bySpeed.next(current, v.mileage_unit)?.let {
                    follow("from the speed, the car's own count isn't moving")
                    raised += it - current
                    repo.pulseMileage(vehicleId, it, entryId)
                    // The two would count the same miles twice: they are paired again once the car's count is used again.
                    repo.store.setObdMileageAnchor(vehicleId, "")
                    keep(now)
                }
            }
            if (now - savedAt >= 30_000) keep(now)
        }

        /** The car's odometer, read twice alike: it replaces the mileage in the app, up or down.  Far from it, the owner is asked first. */
        suspend fun odometer(now: Long, km: Double, finder: OdometerFinder, gen: Int) {
            val v = repo.db.vehicles().get(vehicleId) ?: return
            val car = OdometerFinder.shown(km, v.mileage_unit); val current = v.current_mileage
            if (!finder.trusted) {
                val sure = if (finder.isStandard) sameCar == true || current == null else current != null && OdometerFinder.close(car, current)
                if (!sure && !(current != null && OdometerFinder.close(car, current))) { if (gen == generation) _state.value = _state.value.copy(odometerAsk = car); return }
                finder.trust()
            }
            repo.store.setObdOdometer(vehicleId, finder.save())
            odometerAt = now
            follow("from the car's odometer (${finder.source})")
            if (gen == generation && !_state.value.odometerOn) _state.value = _state.value.copy(odometerAsk = null, odometerOn = true)
            if (car != current) setExact(car)
            bySpeed.restart(car)
        }

        suspend fun setExact(mileage: Int) {
            repo.db.vehicles().get(vehicleId)?.current_mileage?.let { raised += maxOf(0, mileage - it) }
            repo.pulseMileage(vehicleId, mileage, entryId, exact = true)
        }

        private fun keep(now: Long) { savedAt = now; repo.store.setObdSpeedMiles(vehicleId, bySpeed.toString()) }

        /**
         * The car knows how far it was driven since its codes were last cleared, so a clear from before Pulse goes in History too, at the
         * mileage it happened.  That mileage is put right when the vehicle's own is corrected (by the odometer or the owner).
         */
        private suspend fun firstClear(counter: Double) {
            val known = repo.store.obdFirstClear(vehicleId)
            if (known == "-" || counter >= 65_535) return   // at its highest the count only says "at least"
            val v = repo.db.vehicles().get(vehicleId) ?: return
            val at = (v.current_mileage ?: return) - (if (v.mileage_unit == "mi") counter * 0.621371 else counter).toInt()
            if (at < 0) return
            if (known.isEmpty()) {
                val id = if (repo.db.diag().observeEvents(vehicleId).first().any { e -> e.mileage?.let { kotlin.math.abs(it - at) <= 25 } == true }) "-" else newId()
                if (id != "-") { repo.db.diag().upsertEvent(DiagEvent(id = id, vehicle_id = vehicleId, at = Instant.now().toString(), kind = "outside", codes = "", mileage = at)); syncSoon(context) }
                repo.store.setObdFirstClear(vehicleId, id)
                return
            }
            val e = repo.db.diag().event(known)?.takeIf { it.deleted_at == null } ?: return
            if (e.mileage == null || kotlin.math.abs(e.mileage - at) > 5) { repo.db.diag().upsertEvent(e.copy(mileage = at)); syncSoon(context) }
        }

        private suspend fun byCount(now: Long, values: Map<String, Double>) {
            if (bySpeed.leading) return
            val counter = values["clr_dist"] ?: return
            val v = repo.db.vehicles().get(vehicleId) ?: return
            val old = MileageAnchor.parse(repo.store.obdMileageAnchor(vehicleId))
            // The car's count since codes were cleared starts again at zero with every clear.  Not cleared here: a scan tool or a dead battery did it.
            if (old != null && counter < old.counterKm) {
                repo.store.setObdFirstClear(vehicleId, "-")
                if (repo.store.obdClearedHere(vehicleId)) repo.store.setObdClearedHere(vehicleId, false)
                else if (sameCar == true) {
                    val since = if (v.mileage_unit == "mi") counter * 0.621371 else counter
                    repo.db.diag().upsertEvent(DiagEvent(vehicle_id = vehicleId, at = Instant.now().toString(), kind = "outside", codes = "", mileage = v.current_mileage?.let { maxOf(0, it - since.toInt()) }))
                }
            }
            if (hasOdometer(now)) {
                // Kept paired, so the count can take over when the odometer can't be read.
                v.current_mileage?.let { repo.store.setObdMileageAnchor(vehicleId, MileageAnchor(it, counter, it).toString()) }
                return
            }
            follow("from the car's own distance count")
            val step = LiveMileage.step(old, v.current_mileage, v.mileage_unit, null, counter, sameCar)
            // Mileage first: if the app stops in between, the next connection pairs them again instead of counting twice.
            step.mileage?.let { raised += it - (v.current_mileage ?: it); repo.pulseMileage(vehicleId, it, entryId); bySpeed.restart(it) }
            if (step.anchor != null && step.anchor != old) repo.store.setObdMileageAnchor(vehicleId, step.anchor.toString())
        }
    }

    /** Check the adapter answers and how many readings the car reports (the "Check adapter" button).  Leaves a live connection alone. */
    suspend fun check(context: Context, address: String): String = withContext(Dispatchers.IO) {
        elm?.let { return@withContext "Adapter answered · ${it.available().size} values this car reports" }
        var link: ObdLink? = null
        try {
            val store = SecureStore(context)
            val meter = MeteredLink(openLink(context.applicationContext, address)); link = meter
            val e = Elm327(meter); e.start(); e.learn()
            store.obdDetails = lines(about(store.obdName.ifBlank { "Adapter" }, e, null) + meter.lines() + ("Updated" to java.time.LocalDateTime.now().withNano(0).toString().replace('T', ' ') + " (Check adapter)"))
            "Adapter answered · ${e.available().size} values this car reports"
        } catch (e: ObdException) { e.message ?: "The adapter didn't answer." }
        catch (e: Exception) { "The adapter didn't answer: ${e.message ?: "unknown problem"}." }
        finally { runCatching { link?.close() } }
    }

    /** Read the codes now over the live connection. */
    suspend fun readCodesNow(context: Context): String {
        val e = elm ?: return "Connect the adapter first."
        val vid = _state.value.vehicleId ?: return "Connect the adapter first."
        return try { val n = codesLock.withLock { saveCodes(context.applicationContext, vid, e.readCodes(), notify = false).size }; if (n == 0) "Codes checked just now." else "$n new code${if (n == 1) "" else "s"} found." }
        catch (x: Exception) { x.message ?: "Couldn't read the codes." }
    }

    /** What Clear Codes did.  Not [ok] = the car didn't confirm, and nothing was changed or saved.  [still] = codes the car reports again right away. */
    data class Cleared(val ok: Boolean, val codes: List<DiagCode> = emptyList(), val at: String = "", val mileage: Int? = null, val still: List<String> = emptyList(), val lightOn: Boolean = false)

    /**
     * Clear Codes (D191).  The engine speed is asked again first, so it never happens with the engine running.  The codes and their freeze
     * frames are read and kept, the car is told to clear them, and only once it confirms are they marked cleared and a "Codes cleared" event
     * added: with no codes it is a clean baseline.  Permanent codes stay until the car confirms the fix.
     */
    suspend fun clearCodes(context: Context): Cleared = withContext(Dispatchers.IO) {
        val e = elm; val vid = _state.value.vehicleId
        if (e == null || vid == null) return@withContext Cleared(false)
        val app = context.applicationContext; val db = AppDatabase.get(app)
        try {
            codesLock.withLock {
                if (e.engineSpeed()?.let { it < 1 } != true) return@withLock Cleared(false)
                saveCodes(app, vid, e.readCodes(), notify = false)
                val open = db.diag().openCodes(vid)
                if (!e.clearCodes()) return@withLock Cleared(false)
                val now = Instant.now().toString()
                val cleared = open.filter { it.status != "permanent" }.map { it.copy(cleared_at = now, cleared_by = "you", in_history = true) }
                cleared.forEach { db.diag().upsertCode(it) }
                val mileage = db.vehicles().get(vid)?.current_mileage
                db.diag().upsertEvent(DiagEvent(vehicle_id = vid, at = now, codes = cleared.joinToString(",") { it.code }, mileage = mileage))
                SecureStore(app).let { if (it.obdAddress != "demo") { it.setObdClearedHere(vid, true); it.setObdFirstClear(vid, "-") } }
                val after = runCatching { e.readCodes() }.getOrNull()?.takeIf { it.answered }
                if (after != null) saveCodes(app, vid, after, notify = false)
                syncSoon(app)
                Cleared(true, cleared, now, mileage, after?.codes.orEmpty().map { it.code }, after?.milOn == true)
            }
        } catch (c: kotlinx.coroutines.CancellationException) { throw c } catch (x: Exception) { Cleared(false) }
    }

    /** Send new and cleared codes to the computer soon (when the phone is set up with one); readings go with the regular sync. */
    fun syncSoon(context: Context) { runCatching { com.ratchetwrench.app.sync.SyncWorker.runSoon(context.applicationContext) } }

    /** Save a read; returns the new codes (and notifies about them when [notify]). */
    suspend fun saveCodes(context: Context, vehicleId: String, read: CodeRead, notify: Boolean): List<DiagCode> {
        if (!read.answered) return emptyList()   // the car said nothing: its codes aren't gone
        val db = AppDatabase.get(context)
        if (_state.value.vehicleId == vehicleId) read.milOn?.let { _light.value = it }
        val v = db.vehicles().get(vehicleId)
        val r = DiagMerge.merge(vehicleId, db.diag().openCodes(vehicleId), read, Instant.now().toString(), v?.current_mileage) { DtcCatalog.describe(context, it) }
        r.save.forEach { db.diag().upsertCode(it) }
        if (r.new.isNotEmpty() || r.save.any { !it.open }) syncSoon(context)
        if (notify && r.new.isNotEmpty() && v != null) com.ratchetwrench.app.sync.PulseCheckWorker.notifyNew(context, v, r.new)
        return r.new
    }
}
