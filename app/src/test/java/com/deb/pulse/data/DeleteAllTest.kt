package com.deb.pulse.data

import com.deb.pulse.data.hcwrite.HcLogClient
import com.deb.pulse.data.hcwrite.HcLogPermissions
import com.deb.pulse.data.hcwrite.HcLogWriter
import com.deb.pulse.data.hcwrite.HcRecordSpec
import com.deb.pulse.data.hcwrite.HcType
import com.deb.pulse.data.hcwrite.asHcSource
import com.deb.pulse.data.store.AttachmentKind
import com.deb.pulse.data.store.Attachments
import com.deb.pulse.data.store.FakeLogDao
import com.deb.pulse.data.store.LogStore
import com.deb.pulse.log.Ecg
import com.deb.pulse.log.LogFixtures
import com.deb.pulse.log.LogRecords
import com.deb.pulse.log.Water
import com.deb.pulse.log.Weight
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DeleteAllTest {
    @get:Rule val tmp = TemporaryFolder()

    /** Records every call in order; [hcError] / [failAt] make a step fail. */
    class Rec(
        var avail: Boolean = true, val logIds: List<String> = listOf("pulse-log-a", "pulse-log-b"), val workoutIds: List<String> = listOf("pulse-w1"),
        var hcError: String? = null, var workoutHcError: String? = null, var failAt: String? = null,
    ) : DeleteTargets {
        val calls = mutableListOf<String>()
        private fun c(n: String) { calls += n; if (failAt == n) error("$n broke") }
        override suspend fun hcAvailable() = avail.also { calls += "hcAvailable" }
        override suspend fun logHcClientIds() = logIds.also { calls += "logHcClientIds" }
        override suspend fun deleteLogsFromHc(clientIds: List<String>): String? { calls += "hcLogs:" + clientIds.joinToString(","); return hcError }
        override suspend fun workoutHcClientIds() = workoutIds.also { calls += "workoutHcClientIds" }
        override suspend fun deleteWorkoutsFromHc(clientIds: List<String>): String? { calls += "hcWorkouts:" + clientIds.joinToString(","); return workoutHcError }
        override suspend fun deleteLogStore() = c("logStore")
        override suspend fun deleteAttachmentFiles() = c("attachments")
        override suspend fun clearLayout() = c("layout")
        override suspend fun clearMeditation() = c("med")
        override suspend fun deleteWorkouts() = c("workouts")
        override suspend fun clearPrefs() = c("prefs")
        val mutating get() = calls.filter { it !in setOf("hcAvailable", "logHcClientIds", "workoutHcClientIds") }
    }

    @Test fun typedConfirmationMustBeExactlyDelete() {
        assertTrue(DeleteAll.confirmed("DELETE")); assertTrue(DeleteAll.confirmed("  DELETE "))
        listOf("", "delete", "Delete", "DELET", "DELETE!", "DELETE ALL", "D E L E T E").forEach { assertFalse(it, DeleteAll.confirmed(it)) }
    }

    @Test fun orderKeepingWorkouts() = runBlocking {
        val t = Rec()
        val out = DeleteAll.run(t, DeleteOptions(keepWorkouts = true))
        assertEquals(listOf("hcLogs:pulse-log-a,pulse-log-b", "logStore", "attachments", "layout", "med", "prefs"), t.mutating)
        assertTrue(out is DeleteOutcome.Done)
        assertFalse(t.calls.any { it.startsWith("hcWorkouts") || it == "workouts" || it == "workoutHcClientIds" })
        // the HC ids are read before anything local is deleted
        assertTrue(t.calls.indexOf("logHcClientIds") < t.calls.indexOf("logStore"))
    }

    @Test fun orderDeletingWorkoutsPutsBothHcStepsFirst() = runBlocking {
        val t = Rec()
        val out = DeleteAll.run(t, DeleteOptions(keepWorkouts = false)) as DeleteOutcome.Done
        assertEquals(listOf("hcLogs:pulse-log-a,pulse-log-b", "hcWorkouts:pulse-w1", "logStore", "attachments", "layout", "med", "workouts", "prefs"), t.mutating)
        assertEquals(DeleteAll.plan(DeleteOptions(keepWorkouts = false)), out.steps)
        assertFalse(out.hcSkipped)
    }

    @Test fun hcFailureStopsBeforeAnyLocalDelete() = runBlocking {
        val t = Rec(hcError = "NutritionRecord: binder died")
        val out = DeleteAll.run(t, DeleteOptions())
        assertEquals(DeleteOutcome.HcFailed("NutritionRecord: binder died"), out)
        assertEquals(listOf("hcLogs:pulse-log-a,pulse-log-b"), t.mutating)

        val w = Rec(workoutHcError = "timeout")
        assertTrue(DeleteAll.run(w, DeleteOptions(keepWorkouts = false)) is DeleteOutcome.HcFailed)
        assertEquals(listOf("hcLogs:pulse-log-a,pulse-log-b", "hcWorkouts:pulse-w1"), w.mutating)
    }

    @Test fun hcUnavailableWithPulseRecordsStops_butNothingToDeleteGoesOn() = runBlocking {
        val t = Rec(avail = false)
        assertEquals(DeleteOutcome.HcFailed("Health Connect is unavailable"), DeleteAll.run(t, DeleteOptions()))
        assertTrue(t.mutating.isEmpty())

        val empty = Rec(avail = false, logIds = emptyList(), workoutIds = emptyList())
        val out = DeleteAll.run(empty, DeleteOptions(keepWorkouts = false)) as DeleteOutcome.Done
        assertEquals(listOf("logStore", "attachments", "layout", "med", "workouts", "prefs"), empty.mutating)
        assertTrue(out.warnings.isNotEmpty())
    }

    @Test fun phoneOnlySkipsHealthConnect() = runBlocking {
        val t = Rec(hcError = "nope")
        val out = DeleteAll.run(t, DeleteOptions(keepWorkouts = false, skipHc = true)) as DeleteOutcome.Done
        assertTrue(out.hcSkipped)
        assertEquals(listOf("logStore", "attachments", "layout", "med", "workouts", "prefs"), t.mutating)
        assertFalse(t.calls.any { it.startsWith("hc") || it.endsWith("ClientIds") })
    }

    @Test fun localFailureReportsStepAndWhatWasDone() = runBlocking {
        val t = Rec(failAt = "layout")
        val out = DeleteAll.run(t, DeleteOptions()) as DeleteOutcome.Failed
        assertEquals(DeleteStep.LAYOUT, out.at)
        assertEquals(listOf(DeleteStep.HC_LOGS, DeleteStep.LOGS, DeleteStep.ATTACHMENTS), out.done)
        assertFalse("med" in t.calls)
    }

    @Test fun progressWalksThePlan() = runBlocking {
        val seen = mutableListOf<Pair<DeleteStep, Int>>()
        DeleteAll.run(Rec(), DeleteOptions(keepWorkouts = false)) { s, i, n -> seen += s to i; assertEquals(8, n) }
        assertEquals(DeleteStep.entries.toList(), seen.take(8).map { it.first })
        assertEquals((0..8).toList(), seen.map { it.second })
    }

    // ------------------------------------------------------------------ real LogStore + HcLogWriter, fake HC with foreign data

    /** HC with app ownership: deletes by clientRecordId and range-deletes only touch Pulse's own records, like the real API. */
    class OwnedHc : HcLogClient {
        data class R(val type: HcType, val clientId: String?, val pkg: String)
        val records = mutableListOf<R>()
        val asked = mutableListOf<String>()
        override suspend fun availability() = HcAvailability.AVAILABLE
        override suspend fun granted() = HcLogPermissions.ALL
        override suspend fun featureAvailable(type: HcType) = true
        override suspend fun insert(specs: List<HcRecordSpec>) {
            specs.forEach { s -> records.removeAll { it.type == s.type && it.clientId == s.clientRecordId && it.pkg == PULSE }; records += R(s.type, s.clientRecordId, PULSE) }
        }
        override suspend fun deleteByClientIds(type: HcType, clientIds: List<String>) {
            asked += clientIds
            records.removeAll { it.type == type && it.pkg == PULSE && it.clientId in clientIds }
        }
        override suspend fun deleteAllOwn(type: HcType) { records.removeAll { it.type == type && it.pkg == PULSE } }
        companion object { const val PULSE = "com.deb.pulse" }
    }

    @Test fun endToEndDeletesPulseRecordsOnlyThenLocalData() = runBlocking {
        val att = Attachments(tmp.newFolder("logs"))
        val store = LogStore(FakeLogDao(), att)
        val hc = OwnedHc()
        val writer = HcLogWriter(hc, store.asHcSource())
        // Fitbit's own weight and water in HC, plus a foreign record that happens to reuse a Pulse-like client id.
        hc.records += OwnedHc.R(HcType.WEIGHT, "fitbit-1", "com.fitbit.FitbitMobile")
        hc.records += OwnedHc.R(HcType.HYDRATION, null, "com.google.android.apps.fitness")
        hc.records += OwnedHc.R(HcType.HYDRATION, "pulse-log-w", "com.other.app")

        val w = store.save(LogRecords.create(Water(300.0), LogFixtures.T0, LogFixtures.NOW, LogFixtures.IST, id = "w"))
        val kg = store.save(LogRecords.create(Weight(72.0, 18.0), LogFixtures.T0, LogFixtures.NOW, LogFixtures.IST, id = "kg"))
        writer.writeNow(store.get(w.id)!!); writer.writeNow(store.get(kg.id)!!)
        val ecgRec = LogRecords.create(Ecg("Kardia"), LogFixtures.T0, LogFixtures.NOW, LogFixtures.IST, id = "e")
        val a = store.stageAttachment("e", AttachmentKind.ECG_PDF, "application/pdf", "PDF".byteInputStream())
        store.save(ecgRec, listOf(a))
        assertEquals(3, hc.records.count { it.pkg == OwnedHc.PULSE }) // water, weight, body fat
        assertTrue(att.usedBytes() > 0)

        var layoutCleared = false; var medCleared = false; var prefsCleared = false
        val order = mutableListOf<String>()
        val targets = object : DeleteTargets {
            override suspend fun hcAvailable() = true
            override suspend fun logHcClientIds() = store.hcClientIds()
            override suspend fun deleteLogsFromHc(clientIds: List<String>) = writer.deleteFromHc(clientIds).also { order += "hc" }
            override suspend fun workoutHcClientIds() = emptyList<String>()
            override suspend fun deleteWorkoutsFromHc(clientIds: List<String>): String? = null
            override suspend fun deleteLogStore() { assertEquals(listOf("hc"), order); store.deleteAll(); order += "store" }
            override suspend fun deleteAttachmentFiles() { att.deleteAll(); order += "files" }
            override suspend fun clearLayout() { layoutCleared = true; order += "layout" }
            override suspend fun clearMeditation() { medCleared = true; order += "med" }
            override suspend fun deleteWorkouts() = error("workouts kept")
            override suspend fun clearPrefs() { prefsCleared = true; order += "prefs" }
        }
        val out = DeleteAll.run(targets, DeleteOptions(keepWorkouts = true))
        assertTrue(out.toString(), out is DeleteOutcome.Done)
        assertEquals(listOf("hc", "store", "files", "layout", "med", "prefs"), order)
        // Only Pulse's records left HC; every foreign one is still there.
        assertEquals(0, hc.records.count { it.pkg == OwnedHc.PULSE })
        assertEquals(3, hc.records.size)
        assertTrue(hc.asked.all { it.startsWith("pulse-log-") })
        assertEquals(0, store.count())
        assertTrue(store.hcClientIds().isEmpty())
        assertEquals(0L, att.usedBytes())
        assertTrue(layoutCleared && medCleared && prefsCleared)
    }
}
