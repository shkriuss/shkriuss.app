package app.shkriuss.core.testing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Shows which committed schema histories the migration tests accept
 * ([MigrationTestRule.committedVersionsIn], which reads the file names as
 * `committedVersions` does). They must run from version 1 to the newest
 * with no gap. A database class that was renamed, or moved to another
 * module, has only its newest schema in its new folder; without this rule,
 * the check that every older version migrates to the newest would then
 * check nothing.
 */
class SchemaHistoryTest {
    private val folder = "app.shkriuss.sample.SampleDatabase"

    private fun versionsOf(vararg files: String) = MigrationTestRule.committedVersionsIn(folder, arrayOf(*files))

    private fun problemOfFiles(files: Array<String>?): String =
        assertThrows(IllegalStateException::class.java) {
            MigrationTestRule.committedVersionsIn(folder, files)
        }.message!!

    private fun problemOf(vararg files: String) = problemOfFiles(arrayOf(*files))

    @Test
    fun aHistoryFromOneWithNoGapPasses() {
        assertEquals(listOf(1), versionsOf("1.json"))
        assertEquals(listOf(1, 2), versionsOf("2.json", "1.json"))
        assertEquals(listOf(1, 2, 3), versionsOf("3.json", "1.json", "2.json"))
    }

    @Test
    fun otherFilesAreLeftOut() {
        assertEquals(listOf(1, 2), versionsOf("2.json", "1.json", "notes.txt"))
    }

    @Test
    fun onlyTheNewestVersionFails() {
        // As after the database class was renamed or moved to another module.
        val found = problemOf("2.json")
        assertTrue(found, found.startsWith("The committed schema versions of $folder are [2]."))
        assertTrue(found, "renamed or moved to another module" in found)
        // A released schema file is never deleted, so the old folder stays,
        // and nothing checks the copies.
        assertTrue(found, "copy the schema file of every older version, unchanged," in found)
        assertTrue(found, "keep the old folder" in found)
        assertTrue(found, "no check compares the copies with the released files" in found)
    }

    @Test
    fun aGapFails() {
        assertTrue(problemOf("1.json", "3.json").startsWith("The committed schema versions of $folder are [1, 3]."))
    }

    @Test
    fun aHistoryThatStartsAfterOneFails() {
        assertTrue(problemOf("3.json", "2.json").startsWith("The committed schema versions of $folder are [2, 3]."))
    }

    @Test
    fun noSchemaFails() {
        assertEquals("No committed schema files for $folder", problemOf())
        assertEquals("No committed schema files for $folder", problemOfFiles(null))
        assertEquals("No committed schema files for $folder", problemOf("notes.txt"))
    }
}
