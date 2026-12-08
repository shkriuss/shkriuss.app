package app.shkriuss.core.crypto

import app.shkriuss.core.testing.TestDevice
import com.google.crypto.tink.subtle.EcdsaVerifyJce
import com.google.crypto.tink.subtle.EllipticCurves
import com.google.crypto.tink.subtle.Enums
import java.io.File

/**
 * The test APK as an app of the suite on the emulator: its hardware keys
 * in the real Android Keystore and its keyset files in its own no-backup
 * files folder, exactly where [ShkCrypto.create] puts them.
 */
internal class DeviceApp {
    private val context = TestDevice.context

    /** The class under test: the hardware keys in the Android Keystore. */
    val hardware = AndroidHardwareKeys(context)

    /** The folder of the keyset files. */
    val folder = File(context.noBackupFilesDir, "shk-keys")

    /** Starts the app. A new call is the app started again, with nothing in memory. */
    fun open(): ShkCrypto = ShkCrypto.create(context, TestKeys.water).also { it.start() }

    /** The hardware key the stored keyset names, or null if there is no file. */
    fun keyOf(name: KeysetName): HardwareKeyRef? = KeysetFiles(folder).read(name)?.let { WrappedKeyset.keyOf(it, name) }

    /** The file of a keyset. */
    fun fileOf(name: KeysetName): File = File(folder, name.text)

    /** The aliases of this app's hardware keys of one kind. */
    fun aliasesOf(kind: HardwareKeyKind): Set<String> =
        hardware.aliases().filter { HardwareKeyRef.ofAlias(it)?.kind == kind }.toSet()

    /**
     * Signs with the device key [key], and checks the signature against
     * [publicKey], read from the key before: the key still signs as the
     * server knows it. Throws if it does not.
     */
    fun assertSigns(key: DeviceKeyRef, publicKey: ByteArray) {
        val data = "the bytes of a request".toByteArray()
        val signature = P256.derToRaw(hardware.sign(key, data))
        EcdsaVerifyJce(
            EllipticCurves.getEcPublicKey(EllipticCurves.CurveType.NIST_P256, EllipticCurves.PointFormatType.UNCOMPRESSED, publicKey),
            Enums.HashType.SHA256,
            EllipticCurves.EcdsaEncoding.IEEE_P1363,
        ).verify(signature, data)
    }

    /**
     * Leaves the emulator as a test expects to find it: no screen lock, no
     * hardware key and no keyset file. Every test calls it before and
     * after.
     */
    fun reset() {
        ScreenLock.reset()
        hardware.aliases().mapNotNull { HardwareKeyRef.ofAlias(it) }.forEach { hardware.delete(it) }
        hardware.aliases().mapNotNull { DeviceKeyRef.ofAlias(it) }.forEach { hardware.delete(it) }
        folder.deleteRecursively()
    }
}
