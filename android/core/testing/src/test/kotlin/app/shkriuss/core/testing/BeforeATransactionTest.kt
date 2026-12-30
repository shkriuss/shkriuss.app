package app.shkriuss.core.testing

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * What comes right before a read transaction ([BeforeATransaction]), while
 * Room and the app also begin transactions of their own on other threads.
 * A test that uses it would else fail by chance.
 */
@RunWith(RobolectricTestRunner::class)
class BeforeATransactionTest {
    private val driver = BeforeATransaction()
    private val ran = AtomicInteger()

    private fun SQLiteConnection.begins(type: String) {
        execSQL("BEGIN $type TRANSACTION")
        execSQL("END TRANSACTION")
    }

    @Test
    fun itRunsOnceBeforeTheNextReadTransactionAndNoWriteTakesItsPlace() {
        driver.open(":memory:").use { connection ->
            driver.next = { ran.incrementAndGet() }

            connection.begins("IMMEDIATE")
            assertEquals("Room's look for changed tables", 0, ran.get())

            repeat(2) { connection.begins("DEFERRED") }
            assertEquals(1, ran.get())
            assertNull(driver.next)
        }
    }

    @Test
    fun aReadThatBeginsWhileItRunsWaitsUntilItIsOver() {
        driver.open(":memory:").use { connection ->
            val running = CountDownLatch(1)
            val goOn = CountDownLatch(1)
            driver.next = {
                running.countDown()
                goOn.await(LIMIT, TimeUnit.SECONDS)
                ran.incrementAndGet()
            }
            val ofTheApp = thread { connection.begins("DEFERRED") }
            assertTrue(running.await(LIMIT, TimeUnit.SECONDS))

            val seen = FutureTask {
                connection.begins("DEFERRED")
                ran.get()
            }
            val ofTheTest = thread { seen.run() }
            while (ofTheTest.isAlive && ofTheTest.state != Thread.State.BLOCKED) Thread.sleep(1)
            goOn.countDown()

            assertEquals("the second read sees what it did", 1, seen.get(LIMIT, TimeUnit.SECONDS))
            ofTheApp.join()
        }
    }

    private companion object {
        /** Seconds, only for a fault. */
        const val LIMIT = 30L
    }
}
