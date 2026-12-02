package com.deb.pulse.data.sync

import com.deb.pulse.data.store.RawCodec
import com.deb.pulse.data.store.RawKind
import com.deb.pulse.diag.CallResult
import com.deb.pulse.diag.DataType
import com.deb.pulse.diag.ReadState
import com.deb.pulse.diag.ReadTask
import com.deb.pulse.score.CachedDay
import com.deb.pulse.score.DailyInputs
import com.deb.pulse.score.HrDaily
import com.deb.pulse.score.HrSample
import com.deb.pulse.score.PhaseData
import com.deb.pulse.score.SleepNight
import com.deb.pulse.score.Timed
import com.deb.pulse.score.UserProfile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** v0.8.2 incremental sync against a fake Health Connect and an in-memory store. */
class SyncEngineTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 10, 28)
    private val profile = UserProfile()

    class MemStore : LocalStore {
        val raw = mutableMapOf<Pair<RawKind, LocalDate>, String>()
        val days = mutableMapOf<LocalDate, CachedDay>()
        val kv = mutableMapOf<String, String>()
        var putRawCalls = 0
        override suspend fun rawRows(from: LocalDate, to: LocalDate) = raw.filterKeys { !it.second.isBefore(from) && !it.second.isAfter(to) }
        override suspend fun rawDays(kind: RawKind, from: LocalDate, to: LocalDate) =
            raw.keys.filter { it.first == kind && !it.second.isBefore(from) && !it.second.isAfter(to) }.map { it.second }.toSet()
        override suspend fun putRaw(rows: Map<Pair<RawKind, LocalDate>, String>, at: Long) { putRawCalls++; raw += rows }
        override suspend fun hcDays(from: LocalDate, to: LocalDate) = days.filterKeys { !it.isBefore(from) && !it.isAfter(to) }
        override suspend fun putHcDays(days: List<CachedDay>) { days.forEach { this.days[it.inputs.date] = it } }
        override suspend fun get(key: String) = kv[key]
        override suspend fun put(key: String, value: String) { kv[key] = value }
    }

    /** A Health Connect holding steps per day, an RHR record per day and a night of sleep per day. */
    inner class FakeHc : HcSource {
        val steps = mutableMapOf<LocalDate, Long>()
        val rhr = mutableMapOf<LocalDate, Double>()
        val sleep = mutableMapOf<LocalDate, SleepNight>()
        val reads = mutableListOf<ReadTask>()
        var changedDays = mutableSetOf<LocalDate>()
        var expired = false
        var failType: DataType? = null
        var tokens = 0
        var changeCalls = 0

        override suspend fun read(task: ReadTask, zone: ZoneId, p: PhaseData, granted: Set<String>?): CallResult {
            reads += task
            if (task.type == failType) return CallResult(ReadState.TIMEOUT, message = "no answer")
            val ds = generateSequence(task.first) { it.plusDays(1) }.takeWhile { !it.isAfter(task.last) }.toList()
            var n = 0
            when (task.type) {
                DataType.SLEEP -> p.sleeps = ds.mapNotNull { sleep[it] }.also { n = it.size }
                DataType.RESTING_HR -> p.rhr = ds.mapNotNull { d -> rhr[d]?.let { Timed(d.atTime(6, 0).atZone(zone).toInstant(), it) } }.also { n = it.size }
                DataType.STEPS -> ds.forEach { d -> p.aggDays += d; steps[d]?.let { p.steps[d] = it; n++ } }
                DataType.HEART_RATE_DAILY -> ds.forEach { d -> p.hrDailyDays += d; if (steps[d] != null) { p.hrDaily[d] = HrDaily(70.0, 50.0, 120.0); n++ } }
                DataType.HEART_RATE -> {
                    val d = task.first
                    p.hrRaw[d] = if (steps[d] != null) (0 until 120).map { HrSample(d.atTime(10, 0).atZone(zone).toInstant().plusSeconds(it * 60L), 80.0 + it % 5) } else emptyList()
                    n = p.hrRaw.getValue(d).size
                }
                DataType.HRV -> p.hrv = emptyList()
                DataType.RESPIRATORY -> p.resp = emptyList()
                DataType.SPO2 -> p.spo2 = emptyList()
                DataType.EXERCISE -> { p.exercise = emptyList(); p.exerciseRaw = emptyList() }
            }
            return CallResult(if (n > 0) ReadState.OK else ReadState.EMPTY, n, origins = if (n > 0) setOf("com.fitbit.FitbitMobile") else emptySet())
        }

        override suspend fun changesToken(g: TokenGroup): String { tokens++; return "t$tokens" }
        override suspend fun changes(g: TokenGroup, token: String, zone: ZoneId): ChangeBatch {
            changeCalls++
            if (expired) return ChangeBatch(false, expired = true)
            return ChangeBatch(true, if (g == TokenGroup.STEPS || g == TokenGroup.HEART_RATE) changedDays.toSet() else emptySet(), next = "$token+")
        }
    }

    private fun night(d: LocalDate) = SleepNight(d.minusDays(1).atTime(23, 0).atZone(zone).toInstant(), d.atTime(7, 0).atZone(zone).toInstant())

    private fun filled(): FakeHc = FakeHc().apply {
        for (i in 0 until 200) { val d = today.minusDays(i.toLong()); steps[d] = 5000L + i; rhr[d] = 55.0; sleep[d] = night(d) }
    }

    @Test fun firstSyncStoresTheWindowAndTakesTokens() = runBlocking {
        val hc = filled(); val st = MemStore()
        val r = SyncEngine(hc, st).run(today, zone, null, profile)
        assertTrue(r.firstRun)
        assertEquals(SyncEngine.READ_DAYS, st.rawDays(RawKind.STEPS, LocalDate.MIN, today).size)
        assertEquals(SyncEngine.READ_DAYS, st.rawDays(RawKind.SLEEP, LocalDate.MIN, today).size)
        assertEquals(TokenGroup.entries.size, hc.tokens)
        TokenGroup.entries.forEach { assertNotNull(st.kv[SyncEngine.tokenKey(it)]) }
        assertEquals(5000L, st.days[today]!!.inputs.steps)
        assertEquals(55.0, st.days[today]!!.inputs.restingHr!!, 0.0)
        assertNotNull(st.days[today]!!.inputs.strain) // minute HR read for today → strain stored
        assertTrue(r.changed.containsAll(listOf(today, today.minusDays(100))))
        assertNotNull(st.kv[SyncEngine.K_LAST_OK])
        assertEquals(today.minusDays(119).toString(), st.kv[SyncEngine.K_OLDEST])
    }

    @Test fun secondSyncReadsOnlyTheOverlapAndChangesNothing() = runBlocking {
        val hc = filled(); val st = MemStore(); val e = SyncEngine(hc, st)
        e.run(today, zone, null, profile)
        hc.reads.clear()
        val r = e.run(today, zone, null, profile)
        assertFalse(r.firstRun)
        assertEquals(TokenGroup.entries.size, hc.changeCalls)
        val sleepRead = hc.reads.filter { it.type == DataType.SLEEP }
        // overlap (last 3 days) + the backfill chunk (window complete → one older chunk)
        assertTrue(sleepRead.any { it.last == today && it.first == today.minusDays(2) })
        assertTrue(r.changed.none { !it.isBefore(today.minusDays(2)) }) // same data → nothing rebuilt in the overlap
        assertEquals(today.minusDays(149).toString(), st.kv[SyncEngine.K_OLDEST]) // backfilled 30 more days
    }

    @Test fun changesTokenPicksUpAnOldDayWrittenLate() = runBlocking {
        val hc = filled(); val st = MemStore(); val e = SyncEngine(hc, st)
        e.run(today, zone, null, profile)
        val old = today.minusDays(40)
        hc.steps[old] = 12345L
        hc.changedDays = mutableSetOf(old)
        hc.reads.clear()
        val r = e.run(today, zone, null, profile)
        assertTrue(old in r.changed)
        assertEquals(12345L, st.days[old]!!.inputs.steps)
        assertTrue(hc.reads.any { it.type == DataType.STEPS && !old.isBefore(it.first) && !old.isAfter(it.last) })
        assertTrue(hc.reads.any { it.type == DataType.HEART_RATE && it.first == old }) // heart rate changed → minute HR re-read
    }

    @Test fun expiredTokenFallsBackToTheOverlapAndRenews() = runBlocking {
        val hc = filled(); val st = MemStore(); val e = SyncEngine(hc, st)
        e.run(today, zone, null, profile)
        val before = hc.tokens
        hc.expired = true
        e.run(today, zone, null, profile)
        assertEquals(before + TokenGroup.entries.size, hc.tokens)
    }

    @Test fun failedReadKeepsStoredDataAndRetriesNextTime() = runBlocking {
        val hc = filled(); val st = MemStore(); val e = SyncEngine(hc, st)
        e.run(today, zone, null, profile)
        hc.steps[today] = 9999L
        hc.failType = DataType.STEPS
        val r = e.run(today, zone, null, profile)
        assertEquals(ReadState.TIMEOUT, r.statuses[DataType.STEPS]!!.state)
        assertEquals(5000L, st.days[today]!!.inputs.steps) // stored value survives
        assertTrue(st.kv[SyncEngine.K_DIRTY]!!.contains(today.toString())) // still pending
        hc.failType = null; hc.reads.clear()
        e.run(today, zone, null, profile)
        assertEquals(9999L, st.days[today]!!.inputs.steps)
    }

    @Test fun importedDayWithoutRowsKeepsItsValues() = runBlocking {
        val st = MemStore()
        val d = today.minusDays(5)
        st.days[d] = CachedDay(DailyInputs(d, hrvRmssd = 61.0, steps = 777), true)
        st.raw[RawKind.STEPS to d] = RawCodec.encodeSteps(com.deb.pulse.data.store.StepsDay(888, null, null))
        SyncEngine(FakeHc(), st).rebuild(setOf(d), today, zone, profile)
        assertEquals(888L, st.days[d]!!.inputs.steps)      // re-read kind replaced
        assertEquals(61.0, st.days[d]!!.inputs.hrvRmssd!!, 0.0) // never-read kind kept
    }

    @Test fun profileChangeRecomputesStrainWithoutReading() = runBlocking {
        val hc = filled(); val st = MemStore(); val e = SyncEngine(hc, st)
        e.run(today, zone, null, profile)
        val s0 = st.days[today]!!.inputs.strain!!
        hc.reads.clear()
        val r = e.run(today, zone, null, UserProfile(age = 60))
        assertTrue(today in r.changed)
        val s1 = st.days[today]!!.inputs.strain!!
        assertTrue(s1.trimp != s0.trimp || s1.zoneMinutes != s0.zoneMinutes)
    }

    @Test fun phasesAndRescoreWindow() {
        val d = today
        val ph = SyncEngine.phases((0..9).map { d.minusDays(it.toLong()) }.toSet() + d.minusDays(40))
        assertEquals(7, ph[0].size); assertEquals(d, ph[0].last())
        assertEquals(3, ph[1].size); assertEquals(listOf(d.minusDays(40)), ph[2])
        assertNull(Rescore.from(emptySet(), today, false, today.minusDays(100), today))
        assertEquals(today.minusDays(3), Rescore.from(setOf(today.minusDays(3)), today, false, today.minusDays(100), today))
        assertEquals(today, Rescore.from(emptySet(), today, false, null, today.minusDays(1)))
        assertEquals(today.minusDays(100), Rescore.from(setOf(today), today, true, today.minusDays(100), today))
        assertEquals(Rescore.HISTORY + 1, Rescore.days(today, today).size)
    }

    @Test fun rawRoundTripRebuildsTheSameDay() {
        val p = PhaseData()
        val d = today
        p.sleeps = listOf(night(d))
        val raw = (0 until 8 * 60 * 6).map { i -> HrSample(night(d).start.plusSeconds(i * 10L), if (i in 1000..1300) 49.0 else 63.0) }
        p.hrRaw[d.minusDays(1)] = raw.filter { it.time.atZone(zone).toLocalDate() == d.minusDays(1) }
        p.hrRaw[d] = raw.filter { it.time.atZone(zone).toLocalDate() == d }
        p.rhr = emptyList(); p.hrv = listOf(Timed(d.atTime(3, 0).atZone(zone).toInstant(), 44.0))
        val direct = com.deb.pulse.score.DayBuilder.build(d, d, zone, p).single()
        val rows = mutableMapOf<Pair<RawKind, LocalDate>, String>()
        listOf(DataType.SLEEP, DataType.RESTING_HR, DataType.HRV, DataType.HEART_RATE).forEach { t ->
            RawCodec.rowsFor(t, listOf(d.minusDays(1), d), p, zone).forEach { (day, j) -> rows[RawKind.of(t) to day] = j }
        }
        val fromStore = com.deb.pulse.score.DayBuilder.build(d, d, zone, RawCodec.toPhase(rows)).single()
        assertEquals(direct.sleep, fromStore.sleep)
        assertEquals(direct.restingHr!!, fromStore.restingHr!!, 0.01)
        assertEquals(direct.hrvRmssd!!, fromStore.hrvRmssd!!, 0.0)
        assertEquals(direct.hrSamples.size, fromStore.hrSamples.size)
        assertEquals(direct.hrSamples.map { it.bpm }.average(), fromStore.hrSamples.map { it.bpm }.average(), 0.05)
        assertTrue(RawCodec.hasData(RawKind.SLEEP, rows[RawKind.SLEEP to d]!!))
        assertFalse(RawCodec.hasData(RawKind.RHR, rows[RawKind.RHR to d]!!))
        assertEquals(Instant.ofEpochSecond(0), RawCodec.decodeHr(RawCodec.encodeHr(listOf(com.deb.pulse.score.HrMinute(Instant.ofEpochSecond(0), 60.0, 70.0, 55.0)))).single().time)
    }
}
