package app.shkriuss.feature.reminders

import app.shkriuss.core.testing.LicenceSource
import app.shkriuss.core.testing.LicencesCheck
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The third-party parts the Licences screen of Reminders lists
 * (docs/apps/water/spec.md, "Licences"): the seven that ship, each with
 * its name, its notice and the licence of its source. Both are as
 * docs/development/third-party.md records them.
 */
@RunWith(RobolectricTestRunner::class)
class LicencesTest {
    @Test
    fun everyPartThatShipsHasItsNoticeAndTheLicenceOfItsSource() {
        LicencesCheck.check(
            appName = "Reminders",
            parts = Licences.parts,
            sources = mapOf(
                "androidx" to APACHE_2_0,
                "bip39" to MIT_OF_THE_WORD_LIST,
                "compose" to APACHE_2_0,
                "kotlin" to APACHE_2_0,
                "coroutines" to APACHE_2_0,
                "protobuf" to BSD_OF_PROTOBUF,
                "tink" to APACHE_2_0,
            ),
        )
    }

    private companion object {
        /** The text of apache.org. */
        val APACHE_2_0 = LicenceSource("Apache License 2.0", "cfc7749b96f63bd31c3c42b5c471bf756814053e847c10f3eb003417bc523d30")

        val BSD_OF_PROTOBUF = LicenceSource("BSD 3-Clause License", "6e5e117324afd944dcf67f36cf329843bc1a92229a8cd9bb573d7a83130fea7d")

        /** The licence file that ships next to the word list in core/crypto, which is the source's own. */
        val MIT_OF_THE_WORD_LIST = LicenceSource(
            "MIT License",
            "d5e3c7c62a84e80073201e2f6e5130e9e6804fa05f8ac4f8b26a13c7d3969697",
            shipped = "/app/shkriuss/core/crypto/words/LICENSE.txt",
        )
    }
}
