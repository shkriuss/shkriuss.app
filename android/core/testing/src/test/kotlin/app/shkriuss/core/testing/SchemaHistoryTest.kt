package app.shkriuss.core.testing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Shows which committed schema histories the migration tests accept
 * ([MigrationTestRule.schemaHistoryProblem]). They must run from version 1
 * to the newest with no gap. A database class that was renamed has only its
 * newest schema under its new name; without this rule, the check that every
 * older version migrates to the newest would then check nothing.
 */
class SchemaHistoryTest {
    private val folder = "app.shkriuss.sample.SampleDatabase"

    private fun problem(vararg versions: Int) = MigrationTestRule.schemaHistoryProblem(folder, versions.toList())

    @Test
    fun aHistoryFromOneWithNoGapPasses() {
        assertNull(problem(1))
        assertNull(problem(1, 2))
        assertNull(problem(1, 2, 3))
    }

    @Test
    fun onlyTheNewestVersionFails() {
        // As after the database class was renamed.
        val found = problem(2)
        assertTrue(found, found!!.startsWith("The committed schema versions of $folder are [2]."))
        assertTrue(found, "renamed" in found)
        // A released schema file is never deleted, so the old folder stays.
        assertTrue(found, "copy the schema files" in found && "keep the old folder" in found)
    }

    @Test
    fun aGapFails() {
        assertTrue(problem(1, 3)!!.startsWith("The committed schema versions of $folder are [1, 3]."))
    }

    @Test
    fun aHistoryThatStartsAfterOneFails() {
        assertTrue(problem(2, 3)!!.startsWith("The committed schema versions of $folder are [2, 3]."))
    }

    @Test
    fun noSchemaFails() {
        assertEquals("No committed schema files for $folder", problem())
    }
}
