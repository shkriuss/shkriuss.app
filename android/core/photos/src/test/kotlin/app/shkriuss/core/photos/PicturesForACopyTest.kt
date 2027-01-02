package app.shkriuss.core.photos

import android.graphics.Bitmap
import androidx.core.graphics.createBitmap
import app.shkriuss.core.testing.endsTheApp
import app.shkriuss.core.testing.testPreferences
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A picture that is decoded for a copy, by the rules of "A picture that fills the memory" in docs/architecture/large-files.md. */
@RunWith(RobolectricTestRunner::class)
class PicturesForACopyTest {
    private val tries = PictureTries(testPreferences())
    private val pictures = PicturesInTurn(tries)

    private suspend fun widthOf(id: String, pictures: PicturesInTurn = this.pictures, decode: (ByteArray) -> Bitmap? = { createBitmap(it.size, 5) }): Int? =
        pictures.forCopy(id, { ByteArray(7) }, decode) { it?.width }

    @Test
    fun theCopyGetsThePictureAndThenItGoes() = runBlocking {
        var held: Bitmap? = null
        assertEquals(7, pictures.forCopy(ID, { ByteArray(7) }, { createBitmap(it.size, 5) }) { picture -> picture.also { held = it }?.width })
        assertTrue(checkNotNull(held).isRecycled)
        assertEquals(null, widthOf(ID) { null })
        assertTrue("It did not end the app", tries.mayTry(ID))
    }

    /** Two large pictures would need twice the memory. */
    @Test
    fun oneIsReadOnlyOnceTheOneBeforeItIsUsed() = runBlocking {
        val isFirstUsed = CompletableDeferred<Unit>()
        val isFirstDecoded = CompletableDeferred<Unit>()
        var isSecondRead = false
        val first = async(Dispatchers.IO) {
            pictures.forCopy("first", { ByteArray(7) }, { createBitmap(5, 5) }) {
                isFirstDecoded.complete(Unit)
                runBlocking { isFirstUsed.await() }
            }
        }
        isFirstDecoded.await()
        val second = async(Dispatchers.IO) { pictures.forCopy("second", { ByteArray(7).also { isSecondRead = true } }, { createBitmap(5, 5) }) { it?.width } }
        Thread.sleep(200)
        assertFalse(isSecondRead)
        isFirstUsed.complete(Unit)
        first.await()
        assertEquals(5, second.await())
    }

    /** The user chose a hundred pictures, not this one: the others are to be saved. */
    @Test
    fun aPictureThatEndedTheAppTwiceIsNotTriedAgain() = runBlocking {
        endsTheApp(ID, times = 1)
        assertEquals("Once says little", 7, widthOf(ID))
        endsTheApp(ID, times = 2)
        var isRead = false
        assertEquals(null, pictures.forCopy(ID, { ByteArray(7).also { isRead = true } }, { createBitmap(5, 5) }) { it?.width })
        assertFalse(isRead)
    }

    @Test
    fun aDecoderThatHangsKeepsNoOtherWaiting() = runBlocking {
        val goesOn = CountDownLatch(1)
        val impatient = PicturesInTurn(tries, mostMillis = 200)
        assertEquals(null, widthOf("hangs", impatient) { null.also { goesOn.await(60, TimeUnit.SECONDS) } })
        assertEquals(7, widthOf(ID, impatient))
        goesOn.countDown()
    }

    private companion object {
        const val ID = "picture"
    }
}
