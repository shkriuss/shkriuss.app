package app.shkriuss.core.design

import app.shkriuss.core.testing.LicenceSource
import app.shkriuss.core.testing.LicencesCheck
import java.security.MessageDigest
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The check of an app's list for the Licences screen ([LicencesCheck]), on
 * sample parts: a list that passes, and one for each way to fail.
 */
@RunWith(RobolectricTestRunner::class)
class LicencesCheckTest {
    private val samples = SampleLicences()
    private val alpha = samples.part("alpha")
    private val beta = samples.part("beta")

    /** What third-party.md would say of [alpha] and [beta]. */
    private val sources = mapOf("alpha" to source("alpha"), "beta" to source("beta"))

    private fun source(id: String, shipped: String? = null) =
        LicenceSource("Sample License", sha256("The text of the licence of $id.\n".toByteArray()), shipped)

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun check(vararg parts: ShkLicensedPart, sources: Map<String, LicenceSource> = this.sources, appName: String = "Water") =
        LicencesCheck.check(appName, parts.toList(), sources, samples.resources)

    private fun assertFails(message: String, vararg parts: ShkLicensedPart, sources: Map<String, LicenceSource> = this.sources, appName: String = "Water") {
        val failure = assertThrows(AssertionError::class.java) { check(*parts, sources = sources, appName = appName) }.message.orEmpty()
        assertTrue(failure, failure.contains(message))
    }

    @Test
    fun aListAsItMustBePasses() {
        check(alpha, beta)
    }

    @Test
    fun aPartThatIsMissingOrThereTwiceOrDoesNotShipFails() {
        assertFails("The list has [alpha]", alpha)
        assertFails("The list has [alpha, beta, beta]", alpha, beta, beta)
        assertFails("The list has [alpha, beta, gamma]", alpha, beta, samples.part("gamma"))
        // As many as ship, but not those.
        assertFails("The list has [alpha, gamma]", alpha, samples.part("gamma"))
    }

    @Test
    fun aNameThatIsMissingOrThereTwiceFails() {
        assertFails("A part has no name", samples.part("alpha", name = " "), beta)
        assertFails("Two parts have the same name", alpha, samples.part("beta", name = "Part alpha"))
    }

    @Test
    fun aListThatIsNotSortedByNameFails() {
        assertFails("not sorted by name", beta, alpha)
        // By the name that shows, not by the ID, and a small letter comes no later than a capital one.
        assertFails("not sorted by name", samples.part("alpha", name = "Zebra"), samples.part("beta", name = "apple"))
        check(samples.part("beta", name = "apple"), samples.part("alpha", name = "Zebra"))
    }

    @Test
    fun aNoticeThatDoesNotSayWhoseThePartIsOrWhereItComesFromFails() {
        assertFails("The notice of beta does not say whose it is", alpha, samples.part("beta", notice = "Source: https://example.org"))
        assertFails("The notice of beta does not say where it comes from", alpha, samples.part("beta", notice = "Copyright its author"))
    }

    /** As after the notices of one app were copied into the next. */
    @Test
    fun aNoticeThatNamesAnotherAppFails() {
        assertFails("The notice of alpha in Budget names another app: [Water]", alpha, beta, appName = "Budget")
        val both = samples.part("beta", notice = "Copyright its author\nSource: https://example.org\nIn Water: all of it. In Budget: nothing.")
        assertFails("The notice of beta in Water names another app: [Budget]", alpha, both)
        // An app whose name starts with that of this one.
        assertFails("names another app: [Water]", alpha, beta, appName = "Wat")
        assertFails("names another app: [Water]", alpha, beta, appName = "Waters")
    }

    @Test
    fun aNoticeThatNamesNoAppPasses() {
        val plain = "Copyright its author\nSource: https://example.org\nIn use for the screens."
        check(samples.part("alpha", notice = plain), samples.part("beta", notice = plain), appName = "Budget")
    }

    @Test
    fun aLicenceWithAnotherNameThanAtItsSourceFails() {
        assertFails("The licence of beta is called \"Other License\", not \"Sample License\"", alpha, samples.part("beta", licence = "Other License"))
    }

    @Test
    fun aLicenceTextThatIsNotTheOneOfItsSourceFails() {
        assertFails("The licence text of beta is not the one of its source", alpha, samples.part("beta", text = "The text of the licence of alpha.\n"))
        // One line end less, which nobody would see on the screen.
        assertFails("The licence text of beta is not the one of its source", alpha, samples.part("beta", text = "The text of the licence of beta."))
    }

    @Test
    fun aLicenceThatIsNotTheFileThatShipsWithItsPartFails() {
        assertFails("beta has no licence at /no/such/LICENSE.txt", alpha, beta, sources = sources + ("beta" to source("beta", "/no/such/LICENSE.txt")))
        assertFails("The licence text of beta is not the one at $SHIPPED", alpha, beta, sources = sources + ("beta" to source("beta", SHIPPED)))

        val bytes = checkNotNull(javaClass.getResourceAsStream(SHIPPED)).use { it.readBytes() }
        val shipped = LicenceSource("Sample License", sha256(bytes), SHIPPED)
        check(alpha, samples.part("beta", text = bytes.decodeToString()), sources = sources + ("beta" to shipped))
    }

    private companion object {
        /** Any text file that is on the class path of every test. */
        const val SHIPPED = "/LICENSE-junit.txt"
    }
}
