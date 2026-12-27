package app.shkriuss.feature.sync

import java.security.cert.CertPathValidator
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException
import java.security.cert.CertificateExpiredException
import java.security.cert.CertificateFactory
import java.security.cert.PKIXParameters
import java.security.cert.TrustAnchor
import java.security.cert.X509Certificate
import java.util.Base64
import javax.net.ssl.SSLHandshakeException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * What Sync makes of the reasons for which the system refuses a server's
 * certificate (docs/apps/sync/spec.md, join step 2 and "Problems"). The
 * reasons come from the system's own check of a certificate path, the one
 * Android's TLS uses, on the certificates below. So this runs on the JVM
 * and on the emulator: only a real Android shows that Sync knows the
 * reasons Android gives.
 */
class RefusedCertificatesTest {
    @Test
    fun aCertificateThatHasExpiredByThePhonesClockIsRefusedForItsDates() {
        assertEquals(HttpResult.CertificateDates, resultFor(EXPIRED))
    }

    @Test
    fun aCertificateThatIsNotValidYetByThePhonesClockIsRefusedForItsDates() {
        assertEquals(HttpResult.CertificateDates, resultFor(NOT_VALID_YET))
    }

    @Test
    fun aCertificateWhoseAuthorityHasExpiredIsRefusedForItsDates() {
        assertEquals(HttpResult.CertificateDates, resultFor(OF_EXPIRED_AUTHORITY, EXPIRED_AUTHORITY))
        // Android's TrustManagerImpl looks at such an authority by itself first, and gives its reason this way.
        val reason = assertThrows(CertificateExpiredException::class.java) { certificate(EXPIRED_AUTHORITY).checkValidity() }
        assertEquals(HttpResult.CertificateDates, resultOf(CertificateException("Unacceptable certificate", reason)))
    }

    @Test
    fun aCertificateOfAnUnknownAuthorityIsUntrustedWhateverItsDates() {
        assertEquals(HttpResult.Untrusted, resultFor(VALID, trusted = OTHER_ROOT))
        assertEquals(HttpResult.Untrusted, resultFor(EXPIRED, trusted = OTHER_ROOT))
        assertEquals(HttpResult.Untrusted, resultFor(NOT_VALID_YET, trusted = OTHER_ROOT))
    }

    @Test
    fun aValidCertificateOfATrustedAuthorityIsNotRefused() {
        assertNull(refusalOf(VALID, trusted = ROOT))
    }

    /** What Sync makes of the failed connection to a server that shows [chain], on a phone that trusts [trusted]. */
    private fun resultFor(vararg chain: String, trusted: String = ROOT): HttpResult {
        val reason = checkNotNull(refusalOf(*chain, trusted = trusted)) { "The certificate was not refused" }
        // As TrustManagerImpl.verifyChain in Android's TLS passes the reason on.
        return resultOf(CertificateException("Chain validation failed", reason))
    }

    /** What Sync makes of a connection that failed with [refusal], wrapped as SSLUtils.toSSLHandshakeException in Android's TLS does. */
    private fun resultOf(refusal: CertificateException): HttpResult =
        HttpsTransport.resultOf(SSLHandshakeException(refusal.message).apply { initCause(refusal) })

    /** Why the system refuses [chain] when it trusts only [trusted], or null when it takes it. */
    private fun refusalOf(vararg chain: String, trusted: String): CertPathValidatorException? {
        val path = CertificateFactory.getInstance("X.509").generateCertPath(chain.map(::certificate))
        val rules = PKIXParameters(setOf(TrustAnchor(certificate(trusted), null))).apply { isRevocationEnabled = false }
        return try {
            CertPathValidator.getInstance("PKIX").validate(path, rules)
            null
        } catch (refused: CertPathValidatorException) {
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
            "MIIBWDCB/6ADAgECAhQIAD+iyM/vhg3522g48JBzwtffGDAKBggqhkjOPQQDAjAZMRcwFQYDVQQDDA5UZXN0IGF1dGhvcml0eTAg" +
            "Fw0yMDAxMDEwMDAwMDBaGA8yMTIwMDEwMTAwMDAwMFowGTEXMBUGA1UEAwwOVGVzdCBhdXRob3JpdHkwWTATBgcqhkjOPQIBBggq" +
            "hkjOPQMBBwNCAARNIw9Wb3t5CLyt3xkqXQPZnbptrfbSTJ5bkoPO6eHGCa6qLZpeW5naD3Ncz7vyrLvFbF9aqMt2AjQntL+YClF/" +
            "oyMwITAPBgNVHRMBAf8EBTADAQH/MA4GA1UdDwEB/wQEAwIBBjAKBggqhkjOPQQDAgNIADBFAiEAvcddVn4XVaCh258i0Kc0iJdj" +
            "SKw5oVDs+M6S4zkvM9gCICGafqbQkvpAclis+NmaJiPBz4dOIYLURUCgMF56DZTa"

        /** Another authority, which signed none of the others. */
        const val OTHER_ROOT =
            "MIIBaTCCAQ+gAwIBAgIUNmeUiE+CqUh1Bl6ll1FArAJSlqwwCgYIKoZIzj0EAwIwITEfMB0GA1UEAwwWQW5vdGhlciB0ZXN0IGF1" +
            "dGhvcml0eTAgFw0yMDAxMDEwMDAwMDBaGA8yMTIwMDEwMTAwMDAwMFowITEfMB0GA1UEAwwWQW5vdGhlciB0ZXN0IGF1dGhvcml0" +
            "eTBZMBMGByqGSM49AgEGCCqGSM49AwEHA0IABB6sCuSwf92CK6ERHCz/pCZzXx48eJRlV2enFDMBfh/F1Kqmsm2Ryhle4d5d91w+" +
            "J+Vx3VMcncrjjAkh9cBRTjajIzAhMA8GA1UdEwEB/wQFMAMBAf8wDgYDVR0PAQH/BAQDAgEGMAoGCCqGSM49BAMCA0gAMEUCIC3i" +
            "4H2eqtnVv5hrtEYTJYLcE97bslu3AnxsmWHvQRE9AiEA5hirlaJwkKGnVAqtT+JomrYTleBUfTgv/rQBfPe051M="

        /** Signed by [ROOT], valid in 2020 only. */
        const val EXPIRED_AUTHORITY =
            "MIIBZDCCAQqgAwIBAgIUJXEy+fHjA50ADowwwo8fvyxcJWcwCgYIKoZIzj0EAwIwGTEXMBUGA1UEAwwOVGVzdCBhdXRob3JpdHkw" +
            "HhcNMjAwMTAxMDAwMDAwWhcNMjEwMTAxMDAwMDAwWjAmMSQwIgYDVQQDDBtUZXN0IGF1dGhvcml0eSB0aGF0IGV4cGlyZWQwWTAT" +
            "BgcqhkjOPQIBBggqhkjOPQMBBwNCAARILuqtyhLCbVXF7g1wtgsTig0cllIS6eD4NoJc9a3XJODoNwQZUwpXYHhMimouFtAFblB8" +
            "5X24SrghspHfDZ5YoyMwITAPBgNVHRMBAf8EBTADAQH/MA4GA1UdDwEB/wQEAwIBBjAKBggqhkjOPQQDAgNIADBFAiEApYq9iJtP" +
            "Z+ICTLDXfrJwnpajl1wMJf8u6qVlqBTGy7kCIHB90KT5WNKwWCfKQh3FrNKR7W31iSvZ9FiBz2e7TGB6"

        /** Signed by [ROOT]. */
        const val VALID =
            "MIIBmTCCAUCgAwIBAgIUXlFWmSUK+b5VjGDk7LorGVojQ4wwCgYIKoZIzj0EAwIwGTEXMBUGA1UEAwwOVGVzdCBhdXRob3JpdHkw" +
            "IBcNMjAwMTAxMDAwMDAwWhgPMjEyMDAxMDEwMDAwMDBaMCMxITAfBgNVBAMMGHN5bmMuZXhhbXBsZS53b3JrZXJzLmRldjBZMBMG" +
            "ByqGSM49AgEGCCqGSM49AwEHA0IABN3WtUwCnwmrY/314uLUUgni2cXGfa4B0ASYC5MGHlz1ExytudIqspnUeuVBkre2gaHfe9dW" +
            "92IB/vCDkX+2aWujWjBYMAwGA1UdEwEB/wQCMAAwDgYDVR0PAQH/BAQDAgeAMBMGA1UdJQQMMAoGCCsGAQUFBwMBMCMGA1UdEQQc" +
            "MBqCGHN5bmMuZXhhbXBsZS53b3JrZXJzLmRldjAKBggqhkjOPQQDAgNHADBEAiBehKKKdyzUJaCdcs6q8TFHrUN4nqPGoK0/gHHQ" +
            "f3/WuAIgO4XYhOGM6PoS0QM4EnWziiad+fzmsGsXWbmSW8wb62s="

        /** Signed by [ROOT], valid until April 2020: what a phone whose clock is ahead sees. */
        const val EXPIRED =
            "MIIBmTCCAT6gAwIBAgIUCphHn93bSOA9sTtrw2GeRPF1A74wCgYIKoZIzj0EAwIwGTEXMBUGA1UEAwwOVGVzdCBhdXRob3JpdHkw" +
            "HhcNMjAwMTAxMDAwMDAwWhcNMjAwNDAxMDAwMDAwWjAjMSEwHwYDVQQDDBhzeW5jLmV4YW1wbGUud29ya2Vycy5kZXYwWTATBgcq" +
            "hkjOPQIBBggqhkjOPQMBBwNCAARKqLjEqyZFIHkKGnHjUJJfDd6a6CS5RNG9rOMIP9Ojh+AmWK172eq0pmER4tNEsvQPi2Mbg6Ts" +
            "884faTZ+XXi4o1owWDAMBgNVHRMBAf8EAjAAMA4GA1UdDwEB/wQEAwIHgDATBgNVHSUEDDAKBggrBgEFBQcDATAjBgNVHREEHDAa" +
            "ghhzeW5jLmV4YW1wbGUud29ya2Vycy5kZXYwCgYIKoZIzj0EAwIDSQAwRgIhAIKCvHMlxiudv5cbUgJZn+Gi7MeJfk6E2lSb2CyC" +
            "GAvpAiEA74DFHX/iqYlY2o4FA5dUU9oAtRZFhoc9qcJP09PQayw="

        /** Signed by [ROOT], valid from 2119: what a phone whose clock is behind sees. */
        const val NOT_VALID_YET =
            "MIIBnTCCAUKgAwIBAgIUKzty0VQ7OA49zdaZmYdo51FKn+IwCgYIKoZIzj0EAwIwGTEXMBUGA1UEAwwOVGVzdCBhdXRob3JpdHkw" +
            "IhgPMjExOTAxMDEwMDAwMDBaGA8yMTE5MDQwMTAwMDAwMFowIzEhMB8GA1UEAwwYc3luYy5leGFtcGxlLndvcmtlcnMuZGV2MFkw" +
            "EwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAERJx08F+/5WfdygUrreZAIxkaCbITMsW5y3/g8Oc3fg9Iit2MTWJ0/PhNGowUc/NHQoVa" +
            "s5tIRMbiQB7ZUOainqNaMFgwDAYDVR0TAQH/BAIwADAOBgNVHQ8BAf8EBAMCB4AwEwYDVR0lBAwwCgYIKwYBBQUHAwEwIwYDVR0R" +
            "BBwwGoIYc3luYy5leGFtcGxlLndvcmtlcnMuZGV2MAoGCCqGSM49BAMCA0kAMEYCIQCjaAt5TY5UKOnFjLG6DkxU1dEINk91AFfE" +
            "5LTQPQHlewIhAN1UTJRemN7cWeWvn3DLPB6CFzlcu1lCebzquCffKGHZ"

        /** Signed by [EXPIRED_AUTHORITY]. */
        const val OF_EXPIRED_AUTHORITY =
            "MIIBpzCCAU2gAwIBAgIUQ0oXqR043I3Wah2VqodKlFlKQCswCgYIKoZIzj0EAwIwJjEkMCIGA1UEAwwbVGVzdCBhdXRob3JpdHkg" +
            "dGhhdCBleHBpcmVkMCAXDTIwMDEwMTAwMDAwMFoYDzIxMjAwMTAxMDAwMDAwWjAjMSEwHwYDVQQDDBhzeW5jLmV4YW1wbGUud29y" +
            "a2Vycy5kZXYwWTATBgcqhkjOPQIBBggqhkjOPQMBBwNCAARanonQ+4Cj3KCP4fno3hUR3UQd9y+Sb+KqCY+UF4llhwEMmJ3tw04k" +
            "aqgVOXP+visV7t2IHeSNRYV7/RLBoEJTo1owWDAMBgNVHRMBAf8EAjAAMA4GA1UdDwEB/wQEAwIHgDATBgNVHSUEDDAKBggrBgEF" +
            "BQcDATAjBgNVHREEHDAaghhzeW5jLmV4YW1wbGUud29ya2Vycy5kZXYwCgYIKoZIzj0EAwIDSAAwRQIhAJoFb3H5Q/XQj5eLaSAV" +
            "yhXF+3QlymbNSP4YSJyTxDt4AiACuVdiL6zK3mWVGbDx8r1pmEzi4zO42yysdpyL2tEZ5A=="
    }
}
