package com.deb.pulse.ui.dash

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Plain JVM: codec + DataStore round trips (preferences DataStore runs without Android). */
class LayoutStoreTest {

    private fun spec(id: String, visible: Boolean = true, after: String? = null) =
        CardSpec(id, id, CardCategory.SCORES, visible, CardSize.HALF, after, null, emptyHint = "")
    private val v1 = CardCatalog(listOf(spec("a"), spec("b", after = "a"), spec("c", after = "b")))

    private val dir: File = Files.createTempDirectory("pulse_layout").toFile()
    private val scopes = mutableListOf<CoroutineScope>()
    @After fun tearDown() { scopes.forEach { it.cancel() }; dir.deleteRecursively() }

    private fun store(cat: CardCatalog, name: String = "pulse_layout"): Pair<LayoutStore, androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences>> {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob()).also { scopes += it }
        val ds = PreferenceDataStoreFactory.create(scope = scope) { File(dir, "$name.preferences_pb") }
        return LayoutStore(ds, cat) to ds
    }

    // ------------------------------------------------------------- codec

    @Test fun codecRoundTrip() {
        val l = DashboardLayout(order = listOf("c", "a", "b"), hidden = setOf("b"), pinned = setOf("c"),
            sizes = mapOf("a" to CardSize.FULL), knownIds = setOf("a", "b", "c", "zz"), updatedAt = 42)
        assertEquals(l, LayoutCodec.decode(LayoutCodec.encode(l), v1))
    }

    @Test fun codecDefaultsOnMissingOrCorrupt() {
        assertEquals(DashboardLayout.default(v1), LayoutCodec.decode(null, v1))
        assertEquals(DashboardLayout.default(v1), LayoutCodec.decode("", v1))
        assertEquals(DashboardLayout.default(v1), LayoutCodec.decode("{not json", v1))
        assertEquals(DashboardLayout.default(v1), LayoutCodec.decode("[1,2]", v1))
    }

    @Test fun codecIgnoresUnknownFieldsAndBadSizes() {
        val json = """{"schemaVersion":1,"order":["a","b",""],"sizes":{"a":"GIANT","b":"FULL"},"future":{"x":1},"knownIds":["a","b"]}"""
        val l = LayoutCodec.decode(json, v1)
        assertEquals(listOf("a", "b"), l.order)
        assertEquals(mapOf("b" to CardSize.FULL), l.sizes)
        assertEquals(setOf("a", "b"), l.knownIds)
    }

    @Test fun codecWithoutKnownIdsTreatsPlacedAsKnown() {
        val l = LayoutCodec.decode("""{"order":["b"]}""", v1)
        assertEquals(setOf("b"), l.knownIds)
        assertEquals(listOf("a", "b", "c"), Layout.migrate(l, v1).order) // a goes to the top (after=null), c after b
    }

    @Test fun schemaBumpRunsSteps() {
        // A hypothetical schema 2 that renamed "order" to "cards": the 1 -> 2 step rewrites old blobs.
        val step: (JSONObject) -> JSONObject = { o -> o.put("cards", o.remove("order")); o.put("schemaVersion", 2) }
        val old = """{"schemaVersion":1,"order":["b","a"],"knownIds":["a","b","c"]}"""
        val upgraded = LayoutCodec.decode(old, v1, steps = mapOf(1 to step), target = 2)
        assertEquals(2, upgraded.schemaVersion)
        assertEquals(emptyList<String>(), upgraded.order) // v1 reader looks for "order"; proves the step ran
        val noStep = LayoutCodec.decode(old, v1, steps = emptyMap(), target = 2)
        assertEquals(listOf("b", "a"), noStep.order) // missing step: read as-is rather than lose the layout
    }

    @Test fun newerSchemaReadBestEffort() {
        val future = """{"schemaVersion":7,"order":["c","a"],"hidden":["a"],"knownIds":["a","b","c"],"widgets":[1]}"""
        val l = Layout.migrate(LayoutCodec.decode(future, v1), v1)
        assertEquals(listOf("c", "a"), l.order)
        assertEquals(setOf("a"), l.hidden)
        assertEquals(DashboardLayout.SCHEMA_VERSION, l.schemaVersion)
    }

    // ------------------------------------------------------------- DataStore

    @Test fun firstRunIsDefaultAndEditsPersist() = runBlocking {
        val (s, _) = store(v1)
        assertEquals(DashboardLayout.default(v1), s.current())
        s.hide("b")
        s.pin("c", true)
        val saved = s.resize("a", CardSize.FULL)
        assertTrue(saved.updatedAt > 0)
        val again = s.current()
        assertEquals(listOf("c", "a"), Layout.renderOrder(again, v1))
        assertEquals(CardSize.FULL, again.sizes["a"])
        assertEquals(saved, again)
    }

    @Test fun noOpEditKeepsTimestamp() = runBlocking {
        val (s, _) = store(v1)
        val first = s.hide("b")
        val second = s.hide("b")
        assertEquals(first.updatedAt, second.updatedAt)
    }

    @Test fun upgradeInsertsNewCardAndWritesBack() = runBlocking {
        val (s1, ds) = store(v1)
        s1.move("c", 0)
        val v2 = CardCatalog(v1.all + spec("d", after = "a") + spec("e", visible = false))
        val s2 = LayoutStore(ds, v2)
        val l = s2.current()
        assertEquals(listOf("c", "a", "d", "b"), l.order)
        assertFalse("e" in l.order)
        assertTrue("e" in l.knownIds)
        // User hides the new card; a later read must not re-insert it.
        s2.hide("d")
        assertTrue("d" in s2.current().hidden)
        val raw = ds.data.first()[stringPreferencesKey("layout_json")]!!
        assertTrue(JSONObject(raw).getJSONArray("knownIds").toString().contains("\"e\""))
    }

    @Test fun downgradeDropsUnknownCard() = runBlocking {
        val v2 = CardCatalog(v1.all + spec("d", after = "a"))
        val (s2, ds) = store(v2)
        s2.pin("d", true)
        val l = LayoutStore(ds, v1).current()
        assertEquals(listOf("a", "b", "c"), Layout.renderOrder(l, v1))
        assertTrue(l.pinned.isEmpty())
    }

    @Test fun corruptStoredValueFallsBackAndResetClears() = runBlocking {
        val (s, ds) = store(v1)
        ds.edit { it[stringPreferencesKey("layout_json")] = "garbage" }
        assertEquals(DashboardLayout.default(v1), s.current())
        s.hide("a")
        s.reset()
        assertEquals(listOf("a", "b", "c"), Layout.renderOrder(s.current(), v1))
        s.hide("a")
        s.clear()
        assertEquals(DashboardLayout.default(v1), s.current())
    }
}
