package app.shkriuss.feature.drive

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What stays on this phone only (docs/apps/drive/spec.md, "On this phone only"). The numbers of the trash and of the adding are tested in `core/photos`. */
@RunWith(RobolectricTestRunner::class)
class DriveOnPhoneTest {
    private val preferences = context.getSharedPreferences(DriveOnPhone.FILE, Context.MODE_PRIVATE)
    private val phone = DriveOnPhone.of(context)

    private val orderOfTheNextRun: ListOrder get() = DriveOnPhone.of(context).order.value

    @Test
    fun theOrderHoldsAtOnceAndAfterAStop() {
        assertEquals(ListOrder.NAME, phone.order.value)
        phone.keepOrder(ListOrder.NEWEST)
        assertEquals(ListOrder.NEWEST, phone.order.value)
        assertEquals(ListOrder.NEWEST, orderOfTheNextRun)
    }

    @Test
    fun anOrderThatCannotBeReadIsByName() {
        preferences.edit().putString("order", "1").commit()
        assertEquals(ListOrder.NAME, orderOfTheNextRun)
        listOf(-1, 2).forEach {
            preferences.edit().remove("order").putInt("order", it).commit()
            assertEquals("$it", ListOrder.NAME, orderOfTheNextRun)
        }
    }

    /** An update that named another file, or another value in it, would forget the order, and that files were being added. */
    @Test
    fun everythingIsInOneFile() {
        phone.keepOrder(ListOrder.NEWEST)
        assertTrue(phone.files.keepAdding(3))
        assertEquals("app.shkriuss.drive", DriveOnPhone.FILE)
        assertEquals(mapOf("order" to 1, "adding" to 3), preferences.all)
    }
}
