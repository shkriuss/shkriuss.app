package app.shkriuss.core.photos

import android.content.SharedPreferences
import androidx.core.content.edit
import app.shkriuss.core.testing.endsTheApp
import app.shkriuss.core.testing.testPreferences
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What the phone keeps of the pictures that are being decoded ("A picture that fills the memory" in docs/architecture/large-files.md). */
@RunWith(RobolectricTestRunner::class)
class PictureTriesTest {
    /** As after a start of the app. */
    private fun tries() = PictureTries(testPreferences())

    private fun kept() = testPreferences().all

    /** The preferences file as an app that is ended knows it: what is written later (`apply`) is lost. */
    private class WrittenAtOnce(private val file: SharedPreferences) : SharedPreferences by file {
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor by file.edit() {
            override fun apply() = Unit
        }
    }

    @Test
    fun aPictureIsKeptOnlyWhileItIsDecoded() {
        val tries = tries()
        assertEquals("an image", tries.decode(ONE) { "an image".also { assertEquals(mapOf("picture-$ONE" to 1), kept()) } })
        assertEquals(emptyMap<String, Any>(), kept())
        assertNull(tries.decode<String>(ONE) { null })
        assertThrows(OutOfMemoryError::class.java) { tries.decode<String>(ONE) { throw OutOfMemoryError() } }
        assertEquals(emptyMap<String, Any>(), kept())
        assertTrue(tries.mayTry(ONE))
    }

    /** The app can end in the very next moment. Under Robolectric, a later write would come at once too, so it goes nowhere here. */
    @Test
    fun thatAPictureIsDecodedIsOnTheStorageBeforeItBegins() {
        val tries = PictureTries(WrittenAtOnce(testPreferences()))
        tries.decode(ONE) { assertEquals(mapOf("picture-$ONE" to 1), kept()) }
        assertEquals(emptyMap<String, Any>(), kept())
    }

    @Test
    fun afterTwoEndsOfTheAppOnlyTheUserMayAskForIt() {
        endsTheApp(ONE, times = 1)
        assertTrue(tries().mayTry(ONE))
        endsTheApp(ONE, times = 1)
        assertFalse(tries().mayTry(ONE))
        assertTrue("Another picture", tries().mayTry(OTHER))

        endsTheApp(ONE, times = 3)
        assertFalse(tries().mayTry(ONE))
        assertEquals("It showed", "an image", tries().decode(ONE) { "an image" })
        assertTrue(tries().mayTry(ONE))
    }

    /** One that was given up still holds its memory, and the user can tap it again. */
    @Test
    fun aPictureIsNeverDecodedTwiceAtATime() {
        val tries = tries()
        val goesOn = CountDownLatch(1)
        val isDecoding = CountDownLatch(1)
        val first = thread {
            tries.decode(ONE) {
                isDecoding.countDown()
                goesOn.await()
            }
        }
        assertTrue(isDecoding.await(30, TimeUnit.SECONDS))
        assertNull(tries.decode(ONE) { "an image" })
        assertTrue(tries.isDecoding(ONE))
        assertFalse(tries.isDecoding(OTHER))
        assertEquals("another", tries.decode(OTHER) { "another" })
        assertEquals("The first one still counts", mapOf("picture-$ONE" to 1), kept())

        goesOn.countDown()
        first.join(30_000)
        assertFalse(tries.isDecoding(ONE))
        assertEquals("an image", tries.decode(ONE) { "an image" })
        assertEquals(emptyMap<String, Any>(), kept())
    }

    @Test
    fun whatIsErasedIsForgotten() {
        testPreferences().edit { putInt("trash", 3) }
        endsTheApp(ONE, times = 2)
        endsTheApp(OTHER, times = 2)

        val tries = tries()
        tries.decode(NEW) {
            // It has no stream yet that this look could know of.
            tries.forgetMissing { it == OTHER }
            assertEquals(mapOf("trash" to 3, "picture-$OTHER" to 2, "picture-$NEW" to 1), kept())
        }
        assertTrue(tries.mayTry(ONE))
        assertFalse(tries.mayTry(OTHER))
    }

    @Test
    fun aValueThatCannotBeReadCountsAsNone() {
        testPreferences().edit { putString("picture-$ONE", "two") }
        assertTrue(tries().mayTry(ONE))
        testPreferences().edit { putInt("picture-$ONE", Int.MAX_VALUE) }
        assertFalse(tries().mayTry(ONE))
        assertEquals("an image", tries().decode(ONE) { "an image" })
        testPreferences().edit { putInt("picture-$ONE", -5) }
        assertTrue(tries().mayTry(ONE))
    }

    private companion object {
        const val ONE = "3b9f0c52-6c8e-4f6a-9d27-1a2b3c4d5e6f"
        const val OTHER = "7c1d2e3f-4a5b-4c6d-8e7f-9a0b1c2d3e4f"
        const val NEW = "0f1e2d3c-4b5a-4978-8695-a4b3c2d1e0ff"
    }
}
