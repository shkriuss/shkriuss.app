package app.shkriuss.core.data

import app.shkriuss.core.testing.TestIdSource
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The form of a record's ID (docs/architecture/data.md, "Record fields").
 * Every app refuses a backup or a record from sync with another one, so
 * the rule may be neither narrower nor wider than what the apps make.
 */
class RecordIdsTest {
    @Test
    fun everyIdThatAnAppMakesHasTheForm() {
        repeat(1_000) {
            val id = IdSource.RandomUuid.newId()
            assertTrue(id, RecordIds.allows(id))
        }
        // The IDs of the tests have it too.
        assertTrue(RecordIds.allows(TestIdSource().newId()))
    }

    @Test
    fun theFourVariantsOfAVersion4UuidHaveTheForm() {
        listOf('8', '9', 'a', 'b').forEach { variant ->
            assertTrue("variant $variant", RecordIds.allows("3f2b8c1e-5d4a-4f6b-${variant}c7d-2e1a0b9c8d7e"))
        }
    }

    @Test
    fun noOtherTextHasIt() {
        val others = mapOf(
            "upper case" to "3F2B8C1E-5D4A-4F6B-9C7D-2E1A0B9C8D7E",
            "one letter in upper case" to "3f2b8c1e-5d4a-4f6b-9c7d-2e1a0b9c8d7E",
            "version 1" to "3f2b8c1e-5d4a-1f6b-9c7d-2e1a0b9c8d7e",
            "version 7" to "3f2b8c1e-5d4a-7f6b-9c7d-2e1a0b9c8d7e",
            "variant 7" to "3f2b8c1e-5d4a-4f6b-7c7d-2e1a0b9c8d7e",
            "variant c" to "3f2b8c1e-5d4a-4f6b-cc7d-2e1a0b9c8d7e",
            "only zeros" to "00000000-0000-0000-0000-000000000000",
            "no hyphens" to "3f2b8c1e5d4a4f6b9c7d2e1a0b9c8d7e",
            "a hyphen in another place" to "3f2b8c1-e5d4a-4f6b-9c7d-2e1a0b9c8d7e",
            "a letter that is no hex digit" to "3f2b8c1e-5d4a-4f6b-9c7d-2e1a0b9c8d7g",
            "digits of another script" to "٣f2b8c1e-5d4a-4f6b-9c7d-2e1a0b9c8d7e",
            "one character less" to "3f2b8c1e-5d4a-4f6b-9c7d-2e1a0b9c8d7",
            "one character more" to "3f2b8c1e-5d4a-4f6b-9c7d-2e1a0b9c8d7e0",
            "a line break after it" to "3f2b8c1e-5d4a-4f6b-9c7d-2e1a0b9c8d7e\n",
            "a space before it" to " 3f2b8c1e-5d4a-4f6b-9c7d-2e1a0b9c8d7e",
            "braces" to "{3f2b8c1e-5d4a-4f6b-9c7d-2e1a0b9c8d7e}",
            "a path" to "../3f2b8c1e-5d4a-4f6b-9c7d-2e1a0b9c8d7e",
            "nothing" to "",
        )
        others.forEach { (what, id) -> assertFalse(what, RecordIds.allows(id)) }
    }
}
