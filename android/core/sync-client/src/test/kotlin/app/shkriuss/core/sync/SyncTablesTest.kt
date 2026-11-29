package app.shkriuss.core.sync

import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The SQL that a data app's migration runs to add the seven `sync_`
 * tables is the SQL that Room writes for their entities: the committed
 * schema of the test database holds it. A migration test of an app then
 * finds a table that differs.
 */
@RunWith(RobolectricTestRunner::class)
class SyncTablesTest {
    @Test
    fun theStatementsAreTheOnesRoomWritesForTheSevenTables() {
        val schema = JSONObject(File("schemas/app.shkriuss.core.sync.ListsDatabase/1.json").readText())
        val entities = schema.getJSONObject("database").getJSONArray("entities")
        val expected = mutableListOf<String>()
        val names = mutableSetOf<String>()
        for (index in 0 until entities.length()) {
            val entity = entities.getJSONObject(index)
            val table = entity.getString("tableName")
            if (!table.startsWith("sync_")) continue
            names += table
            expected += entity.getString("createSql").replace("\${TABLE_NAME}", table)
            val indices = entity.optJSONArray("indices") ?: continue
            for (each in 0 until indices.length()) expected += indices.getJSONObject(each).getString("createSql").replace("\${TABLE_NAME}", table)
        }
        assertEquals(names, SyncTables.NAMES)
        assertEquals(expected.sorted(), SyncTables.CREATE.sorted())
    }
}
