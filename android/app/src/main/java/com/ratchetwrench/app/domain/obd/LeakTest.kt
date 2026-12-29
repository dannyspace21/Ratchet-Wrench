// LeakTest.kt — a one-minute test that tells an air leak from a fuel problem (D206).  Air that slips in past the air flow sensor matters most at
// idle, when little else comes in: the fuel trim is high at idle and drops at 2,500 rpm.  A weak pump, a clogged filter or a dirty air flow
// sensor does the opposite, or stays the same.  The driver holds the engine speed; the app only reads.
package com.ratchetwrench.app.domain.obd

/** Averages in percent for each bank; null = that bank isn't there or wasn't measured. */
data class LeakResult(val at: Long, val idle: List<Double?>, val fast: List<Double?>) {
    enum class Verdict { LEAK, FUEL, RICH, FINE }
    /** The banks (1, 2) that add too much fuel at idle and clearly less at 2,500 rpm. */
    val banks: List<Int> get() = (1..2).filter { b -> val i = idle[b - 1]; val f = fast[b - 1]; i != null && f != null && i >= HIGH && i - f >= DROP }
    val verdict: Verdict get() {
        if (banks.isNotEmpty()) return Verdict.LEAK
        val all = (idle + fast).filterNotNull()
        return if (all.any { it >= HIGH }) Verdict.FUEL else if (all.any { it <= -HIGH }) Verdict.RICH else Verdict.FINE
    }
    val twoBanks get() = idle[1] != null
    val title get() = when (verdict) {
        Verdict.LEAK -> if (!twoBanks || banks.size == 2) "Most likely an air leak" else "Most likely an air leak on bank ${banks[0]}"
        Verdict.FUEL -> "Not a typical air leak"
        Verdict.RICH -> "Too much fuel, not an air leak"
        Verdict.FINE -> "No air leak found"
    }
    val text get() = when (verdict) {
        Verdict.LEAK -> "The trim drops when more air flows" + when { !twoBanks -> ". Check the intake gasket and hoses."; banks.size == 2 -> ", on both banks. Check what they share: the brake booster hose, the PCV hose and the intake boot."
            else -> ", on one bank only. Check the intake gasket and hoses on that side." }
        Verdict.FUEL -> "It adds extra fuel at 2,500 rpm too. Check the air flow sensor, the fuel pressure and the fuel filter."
        Verdict.RICH -> "It takes fuel away. Look for a leaking injector, high fuel pressure or a stuck purge valve."
        Verdict.FINE -> "The fuel trim is within its normal range at idle and at 2,500 rpm."
    }
    fun save() = "$at:" + (idle + fast).joinToString(",") { x -> x?.let { (Math.round(it * 10) / 10.0).toString() }.orEmpty() }

    companion object {
        const val HIGH = 10.0
        const val DROP = 5.0
        fun parse(s: String): LeakResult? { val at = s.substringBefore(':').toLongOrNull() ?: return null
            val x = s.substringAfter(':').split(',').map { it.toDoubleOrNull() }; return if (x.size == 4) LeakResult(at, x.take(2), x.drop(2)) else null }
        fun list(s: String) = s.split('|').mapNotNull(::parse)
    }
}

/** Runs the test on the live readings.  [update] is called with each round of them. */
class LeakTest {
    enum class Step { READY, IDLE, FAST, DONE }
    data class Now(val step: Step = Step.READY, /** 0 to 1 within this step. */ val part: Float = 0f, /** What is in the way right now. */ val wait: String? = null,
                   val idle: List<Double?> = listOf(null, null), val fast: List<Double?> = listOf(null, null), val points: List<Triple<Long, Double, Double?>> = emptyList(), val result: LeakResult? = null)
    var now = Now(); private set
    private var held = 0L; private var last = 0L
    private val at = List(2) { ArrayList<List<Double?>>() }

    fun start() { now = Now(Step.IDLE); held = 0; last = 0; at.forEach { it.clear() } }
    fun cancel() { now = Now() }

    /** Why the test can't start, or null. */
    fun blocked(v: Map<String, Double>): String? = when {
        LiveRange.trim(v, 1) == null -> "This car doesn't give the fuel trim, so the test can't run."
        (v["rpm"] ?: 0.0) <= 400 -> "Start the engine first."
        (v["speed"] ?: 0.0) >= 1 -> "Stop the car and put it in Park."
        (v["coolant"] ?: 0.0) < 75 -> "Let the engine warm up first."
        else -> null
    }

    fun update(time: Long, v: Map<String, Double>): Now {
        if (now.step != Step.IDLE && now.step != Step.FAST) return now
        val fast = now.step == Step.FAST; val rpm = v["rpm"] ?: 0.0
        val one = LiveRange.trim(v, 1); val two = LiveRange.trim(v, 2)
        val wait = blocked(v) ?: if (!fast && rpm > 1_300) "Let it idle, foot off the pedal." else if (fast && rpm < 2_100) "Press the pedal gently, up to 2,500 rpm." else if (fast && rpm > 2_900) "A little less. Aim for 2,500 rpm." else null
        val step = if (last == 0L) 0 else (time - last).coerceIn(0, 2_000); last = time
        val points = if (one == null) now.points else now.points + Triple(time, one, two)
        if (wait != null) { now = now.copy(wait = wait, points = points); return now }   // the time already held stays: only steady seconds count
        held += step
        // the first seconds at a new speed still belong to the old one
        if (held >= SETTLE_MS) at[if (fast) 1 else 0].add(listOf(one, two))
        fun mean(i: Int) = (0..1).map { b -> at[i].mapNotNull { it[b] }.takeIf { it.isNotEmpty() }?.average() }
        val need = if (fast) FAST_MS else IDLE_MS
        now = now.copy(part = (held.toFloat() / need).coerceAtMost(1f), wait = null, idle = mean(0), fast = mean(1), points = points)
        if (held >= need) { held = 0
            now = if (!fast) now.copy(step = Step.FAST, part = 0f) else now.copy(step = Step.DONE, part = 1f, result = LeakResult(time, now.idle, now.fast)) }
        return now
    }

    companion object { const val IDLE_MS = 25_000L; const val FAST_MS = 20_000L; const val SETTLE_MS = 5_000L }
}
