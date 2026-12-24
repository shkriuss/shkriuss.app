package app.shkriuss.core.crypto

import android.content.Context
import java.io.File

/**
 * The way into `core/crypto` for one app. An app builds one, at start,
 * and passes its parts to the code that needs them. All cryptography of
 * the suite is behind this class (crypto-design.md).
 */
class ShkCrypto internal constructor(private val vault: KeyVault) {
    /** Seals and opens records for sync. */
    val records: RecordSealer = RecordSealer(vault)

    /** Makes, seals and opens file keys. */
    val files: FileCrypto = FileCrypto(vault)

    /** Encrypts and decrypts backup streams. */
    val backups: BackupCrypto = BackupCrypto(vault)

    /** Creating, entering, keeping and showing the recovery key. */
    val setup: KeySetup = KeySetup(vault)

    /** The optional app lock. */
    val appLock: AppLock = AppLock(vault)

    /** The device key, the name key and setup codes, in the Sync app only. */
    val sync: SyncKeys = SyncKeys(vault)

    /**
     * Call once when the app starts, before anything else here. It removes
     * what a stopped change left behind and deletes hardware keys that no
     * keyset names. It never fails because a key is not usable now: what
     * could not be done waits for a later start.
     */
    fun start() = vault.start()

    /**
     * Call when the screen turns off. Every keyset but `record` is dropped
     * from memory. What is being read or written at that moment may
     * finish.
     */
    fun onScreenOff() = vault.forgetFileKeys()

    /** True if the phone has a screen lock. Unlike [status], it reads no keyset file. */
    fun hasScreenLock(): Boolean = vault.hardware.hasScreenLock()

    /**
     * What the security screen shows. Throws [BlobException] while
     * Android cannot read the `record` file now: whether the app has its
     * keys cannot be told then, and no screen may offer a new recovery
     * key.
     */
    fun status(): KeyStatus = vault.locked {
        // One read decides. A second read that failed would make the app look as if it had no keys.
        val hasDerivedKeys = vault.blobIfReadable(KeysetName.RECORD) != null
        val named = KeysetName.entries.mapNotNull { vault.namedKeyOrNull(it) }.distinct()
        val lock = appLock.read()
        KeyStatus(
            hasDerivedKeys = hasDerivedKeys,
            keyId = (vault.look(KeysetName.RECORD) as? Stored.Open)?.let { KeysetCodec.primaryId(it.keyset) },
            // A kept copy that a prompt of this run found damaged cannot be shown or handed over: it is not kept.
            keepsRecoveryKey = vault.look(KeysetName.RECOVERY) is Stored.NeedsPrompt && !vault.isDamagedBehindPrompt(KeysetName.RECOVERY),
            appLock = lock.state,
            appLockIsCertain = lock.isCertain,
            hasScreenLock = vault.hardware.hasScreenLock(),
            fileKeyMoveIsPending = !vault.isMissing(KeysetName.FILE_KEY_OLD),
            setupIsUnfinished = setup.isUnfinished(),
            needsRepair = setup.needsRepair(),
            filesCanBeGivenUp = setup.damagedFileKeysToGiveUp().isNotEmpty(),
            hardwareKeys = named.sortedWith(compareBy({ it.kind }, { it.number })).mapNotNull { key ->
                try {
                    HardwareKeyStatus(key.kind, vault.hardware.securityLevel(key))
                } catch (_: HardwareKeyFailure) {
                    null
                }
            },
        )
    }

    companion object {
        /** The folder of the keyset files, inside the app's no-backup files folder. */
        private const val FOLDER = "shk-keys"

        /**
         * The cryptography of the app [appName], with its hardware keys in
         * the Android Keystore and its keyset files in the app's no-backup
         * files folder.
         */
        fun create(context: Context, appName: AppName): ShkCrypto {
            val application = context.applicationContext
            val files = KeysetFiles(File(application.noBackupFilesDir, FOLDER))
            return ShkCrypto(KeyVault(appName, files, AndroidHardwareKeys(application)))
        }
    }
}
