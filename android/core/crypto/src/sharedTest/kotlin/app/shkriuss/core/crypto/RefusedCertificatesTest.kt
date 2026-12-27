package app.shkriuss.core.crypto

import java.security.KeyStore
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException
import java.security.cert.CertificateExpiredException
import java.security.cert.CertificateFactory
import java.security.cert.CertificateNotYetValidException
import java.security.cert.X509Certificate
import java.util.Base64
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The reasons the system gives when it refuses a server's certificate, from
 * its own check of certificates made for this test. The Sync app picks its
 * words by them (docs/apps/sync/spec.md, "Problems", point 2). It takes two
 * signs of the dates among the causes: a [CertificateExpiredException] or a
 * [CertificateNotYetValidException], or a [CertPathValidatorException] that
 * carries a certificate which is out of date.
 *
 * It is here and not in `feature/sync` because a check of a certificate is
 * cryptography. `SyncServerTest` there covers what Sync makes of these
 * reasons. It runs on the JVM and on the emulator: only a real Android
 * shows the reasons Android gives.
 */
class RefusedCertificatesTest {
    @Test
    fun aCertificateThatHasExpiredIsRefusedWithThatReason() {
        assertTrue(causesOf(refusalOf(EXPIRED)).any { it is CertificateExpiredException })
    }

    @Test
    fun aCertificateThatIsNotValidYetIsRefusedWithThatReason() {
        assertTrue(causesOf(refusalOf(NOT_VALID_YET)).any { it is CertificateNotYetValidException })
    }

    @Test
    fun aCertificateWhoseAuthorityHasExpiredIsRefusedWithThatReason() {
        assertTrue(causesOf(refusalOf(OF_EXPIRED_AUTHORITY, EXPIRED_AUTHORITY)).any { it is CertificateExpiredException })
    }

    /**
     * Some servers also send the root once more, signed by another authority.
     * When Android does not trust that one, it finds the date first, goes on
     * to the second way, and gives only the reason why that one failed. The
     * server's certificate is then in the path that the reason carries.
     */
    @Test
    fun withASecondWayToAnUnknownAuthorityTheReasonNamesTheDatesOrCarriesTheCertificate() {
        assertNull(refusalOf(VALID, ROOT_BY_OTHER_ROOT))
        listOf(EXPIRED, NOT_VALID_YET).forEach { sent ->
            val causes = causesOf(refusalOf(sent, ROOT_BY_OTHER_ROOT))
            val named = causes.any { it is CertificateExpiredException || it is CertificateNotYetValidException }
            val carried = causes.filterIsInstance<CertPathValidatorException>().any { certificate(sent) in it.certPath?.certificates.orEmpty() }
            assertTrue("$causes", named || carried)
        }
    }

    @Test
    fun aCertificateOfAnUnknownAuthorityIsRefusedWithNoReasonThatNamesItsDates() {
        listOf(VALID, EXPIRED, NOT_VALID_YET).forEach { certificate ->
            val dates = causesOf(refusalOf(certificate, trusted = OTHER_ROOT))
                .filter { it is CertificateExpiredException || it is CertificateNotYetValidException }
            assertEquals(emptyList<Throwable>(), dates)
        }
    }

    @Test
    fun aValidCertificateOfATrustedAuthorityIsNotRefused() {
        assertNull(refusalOf(VALID))
    }

    private fun causesOf(refusal: CertificateException?): List<Throwable> {
        assertNotNull("The certificate was not refused", refusal)
        return generateSequence<Throwable>(refusal) { it.cause }.toList()
    }

    /** Why the system refuses [chain], as a server shows it, when it trusts only [trusted], or null when it takes it. */
    private fun refusalOf(vararg chain: String, trusted: String = ROOT): CertificateException? {
        val authorities = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setCertificateEntry("authority", certificate(trusted))
        }
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(authorities) }
        val check = factory.trustManagers.filterIsInstance<X509TrustManager>().single()
        return try {
            check.checkServerTrusted(chain.map(::certificate).toTypedArray(), "ECDHE_ECDSA")
            null
        } catch (refused: CertificateException) {
            refused
        }
    }

    private fun certificate(base64: String): X509Certificate =
        CertificateFactory.getInstance("X.509").generateCertificate(Base64.getDecoder().decode(base64).inputStream()) as X509Certificate

    /**
     * Certificates made for this test, for `sync.example.workers.dev`. Their
     * private keys were never stored.
     */
    private companion object {
        /** An authority, valid from 2020 to 2120, as every certificate here whose name does not say otherwise. */
        const val ROOT =
            "MIIBVzCB/6ADAgECAhQldVwDeJ4rDrJHtxYyZBHhcEeq/zAKBggqhkjOPQQDAjAZMRcwFQYDVQQDDA5UZXN0IGF1dGhvcml0eTAg" +
            "Fw0yMDAxMDEwMDAwMDBaGA8yMTIwMDEwMTAwMDAwMFowGTEXMBUGA1UEAwwOVGVzdCBhdXRob3JpdHkwWTATBgcqhkjOPQIBBggq" +
            "hkjOPQMBBwNCAASL6j/xrLDsrwi1aJPhe7XHcQKlcJeJ7ofVw1uTxZUQx+ONZfVbKsu3XpnBlMDms0gibbHYqxWG5QUDCtX8d6Vp" +
            "oyMwITAPBgNVHRMBAf8EBTADAQH/MA4GA1UdDwEB/wQEAwIBBjAKBggqhkjOPQQDAgNHADBEAiAdsu3qoiXU9kdG8+EEP7Q1J8xI" +
            "tRNtitUbt0EMiDbEWQIgTaAC/ObToYnwi4gFT2P7Rl0miOJqTYaUAuZJQkHawvM="

        /** Another authority, which signed none of the others. */
        const val OTHER_ROOT =
            "MIIBaTCCAQ+gAwIBAgIUSmOcIh6eRAYBzO4POt/f7apHI2UwCgYIKoZIzj0EAwIwITEfMB0GA1UEAwwWQW5vdGhlciB0ZXN0IGF1" +
            "dGhvcml0eTAgFw0yMDAxMDEwMDAwMDBaGA8yMTIwMDEwMTAwMDAwMFowITEfMB0GA1UEAwwWQW5vdGhlciB0ZXN0IGF1dGhvcml0" +
            "eTBZMBMGByqGSM49AgEGCCqGSM49AwEHA0IABC40KmkSCA7d5TZXh+XnNWFRO5Ki4nW8ZH7cy0KHOtSjzvKBFL5qMxthnAPUvlPo" +
            "FkSru9AI/bvqYQ0rMgW2IeijIzAhMA8GA1UdEwEB/wQFMAMBAf8wDgYDVR0PAQH/BAQDAgEGMAoGCCqGSM49BAMCA0gAMEUCIQCT" +
            "JBy2j0zfSuj0m+ZXcQHcwl7dW60n2FLljBSmcWYxLAIgETELglmUbiaz3PdXyMpUoBHkEEjV/bOK+E7GPo8zDOY="

        /** [ROOT] itself, its name and its key, signed once more by [OTHER_ROOT]: a second way to an authority. */
        const val ROOT_BY_OTHER_ROOT =
            "MIIBYTCCAQegAwIBAgIUMXcngMBeFbPXSBiEQ6wudrpl9rgwCgYIKoZIzj0EAwIwITEfMB0GA1UEAwwWQW5vdGhlciB0ZXN0IGF1" +
            "dGhvcml0eTAgFw0yMDAxMDEwMDAwMDBaGA8yMTIwMDEwMTAwMDAwMFowGTEXMBUGA1UEAwwOVGVzdCBhdXRob3JpdHkwWTATBgcq" +
            "hkjOPQIBBggqhkjOPQMBBwNCAASL6j/xrLDsrwi1aJPhe7XHcQKlcJeJ7ofVw1uTxZUQx+ONZfVbKsu3XpnBlMDms0gibbHYqxWG" +
            "5QUDCtX8d6VpoyMwITAPBgNVHRMBAf8EBTADAQH/MA4GA1UdDwEB/wQEAwIBBjAKBggqhkjOPQQDAgNIADBFAiAIbkk0kNVLvaDm" +
            "ohvPuRbXs3DO9QpP+pylRli/Lu7YkAIhAImpL27z6k8sUNxu3zoaOUFwcTC7NRBzTMNaLp1T+C84"

        /** Signed by [ROOT], valid in 2020 only. */
        const val EXPIRED_AUTHORITY =
            "MIIBYzCCAQqgAwIBAgIUGyD+q542M9ZBXWkWLe80n4LXy0gwCgYIKoZIzj0EAwIwGTEXMBUGA1UEAwwOVGVzdCBhdXRob3JpdHkw" +
            "HhcNMjAwMTAxMDAwMDAwWhcNMjEwMTAxMDAwMDAwWjAmMSQwIgYDVQQDDBtUZXN0IGF1dGhvcml0eSB0aGF0IGV4cGlyZWQwWTAT" +
            "BgcqhkjOPQIBBggqhkjOPQMBBwNCAATvPu5n/2UJMxD44I57xKcYWcrrmndLq+yMVuxQn5S0eYcXeTFYbfwplatG9c6igHdcua13" +
            "c8KsEyWOL17zVLxXoyMwITAPBgNVHRMBAf8EBTADAQH/MA4GA1UdDwEB/wQEAwIBBjAKBggqhkjOPQQDAgNHADBEAiA9Jc+vpS5v" +
            "vksHcoVRKwm8iqNOaYWtdjod2YrRDOr6nwIgL7eASOxcLRKjXTIN/ztCprYbZSsd0O34v0FIOOiU9PU="

        /** Signed by [ROOT]. */
        const val VALID =
            "MIIBmjCCAUCgAwIBAgIUB2i/Htx/faup8nDFb2HLNNVnFQwwCgYIKoZIzj0EAwIwGTEXMBUGA1UEAwwOVGVzdCBhdXRob3JpdHkw" +
            "IBcNMjAwMTAxMDAwMDAwWhgPMjEyMDAxMDEwMDAwMDBaMCMxITAfBgNVBAMMGHN5bmMuZXhhbXBsZS53b3JrZXJzLmRldjBZMBMG" +
            "ByqGSM49AgEGCCqGSM49AwEHA0IABOBFMeWUEUM9sjiBLU1CNNfGkRtaVJCj8kSbodeyEXvkir1xU+8m6QeEizkAPkufisgV6eH0" +
            "77sthzo+V/+H2LSjWjBYMAwGA1UdEwEB/wQCMAAwDgYDVR0PAQH/BAQDAgeAMBMGA1UdJQQMMAoGCCsGAQUFBwMBMCMGA1UdEQQc" +
            "MBqCGHN5bmMuZXhhbXBsZS53b3JrZXJzLmRldjAKBggqhkjOPQQDAgNIADBFAiBhnOtQDgT/khNdXdM18D1Nui+l7M7rBEU6Hb1c" +
            "Eg6cjwIhAIlC2hcKAUlqwX8GM01mCGpd+zD/HFoMSt/8dnOQ8auC"

        /** Signed by [ROOT], valid until April 2020: what a phone whose clock is ahead sees. */
        const val EXPIRED =
            "MIIBlzCCAT6gAwIBAgIUXbjUyns/B33slvETF8U0QxFJ5pYwCgYIKoZIzj0EAwIwGTEXMBUGA1UEAwwOVGVzdCBhdXRob3JpdHkw" +
            "HhcNMjAwMTAxMDAwMDAwWhcNMjAwNDAxMDAwMDAwWjAjMSEwHwYDVQQDDBhzeW5jLmV4YW1wbGUud29ya2Vycy5kZXYwWTATBgcq" +
            "hkjOPQIBBggqhkjOPQMBBwNCAASWJYFfZ/ZmSwvdL7U6EgxKtHdSh8q3ZWd8zEwImo2wy0H8eUNRKbkbCWFxb0Owy2KbcCPx2gxa" +
            "ZJZ5gpvIrh8Ro1owWDAMBgNVHRMBAf8EAjAAMA4GA1UdDwEB/wQEAwIHgDATBgNVHSUEDDAKBggrBgEFBQcDATAjBgNVHREEHDAa" +
            "ghhzeW5jLmV4YW1wbGUud29ya2Vycy5kZXYwCgYIKoZIzj0EAwIDRwAwRAIgAPC/1k906EbZlk8DRz1PJ+Ojg9YOiMsv+UEMBbdj" +
            "Rl4CIFrsODw963NxeulVbf98szJE2yjfDTKzkV+uczRFhcFf"

        /** Signed by [ROOT], valid from 2119: what a phone whose clock is behind sees. */
        const val NOT_VALID_YET =
            "MIIBnTCCAUKgAwIBAgIUBDTnK6V+rva0a5rot3o0IR4+4xMwCgYIKoZIzj0EAwIwGTEXMBUGA1UEAwwOVGVzdCBhdXRob3JpdHkw" +
            "IhgPMjExOTAxMDEwMDAwMDBaGA8yMTE5MDQwMTAwMDAwMFowIzEhMB8GA1UEAwwYc3luYy5leGFtcGxlLndvcmtlcnMuZGV2MFkw" +
            "EwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEyj3UPiHdxfhOTZK8tXuHX9gvI5t0SF/kKQ28k7qm27zJMjPa1WKn4mqjGsdmB3ZpEgTN" +
            "Dr8OWMg/cpLmn/b1AaNaMFgwDAYDVR0TAQH/BAIwADAOBgNVHQ8BAf8EBAMCB4AwEwYDVR0lBAwwCgYIKwYBBQUHAwEwIwYDVR0R" +
            "BBwwGoIYc3luYy5leGFtcGxlLndvcmtlcnMuZGV2MAoGCCqGSM49BAMCA0kAMEYCIQDna//YifaLAy5MT3SWcAvclZWM1WPSmmHQ" +
            "7Pi3WThYhQIhAKjzD+DK3msa14pXsM9KaraBz+MJ5BA061APHMxo8EIQ"

        /** Signed by [EXPIRED_AUTHORITY]. */
        const val OF_EXPIRED_AUTHORITY =
            "MIIBpzCCAU2gAwIBAgIULsrKlqUs6eTPMOIpRTKr29NcQVowCgYIKoZIzj0EAwIwJjEkMCIGA1UEAwwbVGVzdCBhdXRob3JpdHkg" +
            "dGhhdCBleHBpcmVkMCAXDTIwMDEwMTAwMDAwMFoYDzIxMjAwMTAxMDAwMDAwWjAjMSEwHwYDVQQDDBhzeW5jLmV4YW1wbGUud29y" +
            "a2Vycy5kZXYwWTATBgcqhkjOPQIBBggqhkjOPQMBBwNCAARo9OWU6odNei9xfMKMzweScTTArh7VZIu8brg+2/5kOcpTFS8PRLka" +
            "NZQ5NHsBJoqxfjO7nLsSacBFY6NrSRQDo1owWDAMBgNVHRMBAf8EAjAAMA4GA1UdDwEB/wQEAwIHgDATBgNVHSUEDDAKBggrBgEF" +
            "BQcDATAjBgNVHREEHDAaghhzeW5jLmV4YW1wbGUud29ya2Vycy5kZXYwCgYIKoZIzj0EAwIDSAAwRQIhAMwX9Pk8cVhwDkarDVLD" +
            "lJemKjkoZ3t1EPw4SP4q0En3AiBi4owu+e3rmdRP+/akQoJUmT2uvRS4xGdvv3KY/VoTxw=="
    }
}
