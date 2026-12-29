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
     * Android cannot say whether the `record` file is there: whether the
     * app has its keys cannot be told then, and no screen may offer a new
     * recovery key. A `record` that is there and cannot be read still says
     * that the app has them.
     *
     * A key of files that is in memory while its file is damaged is stored
     * again first ([KeyVault.repairFileKeysFromMemory]).
     */
    fun status(): KeyStatus = vault.locked {
        vault.repairFileKeysFromMemory()
        // One look decides. A second one that failed would make the app look as if it had no keys, or as if it were new.
        val hasDerivedKeys = vault.isThere(KeysetName.RECORD) || vault.blobIfReadable(KeysetName.RECORD) != null
        val lock = appLock.read()
        val keys = hardwareKeys()
        // Asked once: a read that failed only the second time would promise that files stay, though they are lost.
        val canStartOver = setup.canStartOver()
        KeyStatus(
            hasDerivedKeys = hasDerivedKeys,
            keyId = (vault.look(KeysetName.RECORD) as? Stored.Open)?.let { KeysetCodec.primaryId(it.keyset) },
            // A kept copy that a prompt of this run found to be of no use is not kept.
            keepsRecoveryKey = setup.keepsRecoveryKey(),
            keepsOtherKey = setup.keepsOtherKey(),
            appLock = lock.state,
            appLockIsCertain = lock.isCertain,
            hasScreenLock = vault.hardware.hasScreenLock(),
            fileKeyMoveIsPending = vault.hasFileKeyOld(),
            setupIsUnfinished = !hasDerivedKeys && vault.hadRecoveryKey(),
            canStartOver = canStartOver,
            startingOverLosesFiles = canStartOver && setup.startingOverLosesFiles(),
            needsRepair = setup.needsRepair(),
            keysAreMissing = setup.keysAreMissing(),
            canWriteUnreadableAgain = setup.canWriteUnreadableAgain(),
            filesCanBeGivenUp = setup.fileKeysToGiveUp().isNotEmpty(),
            filesStopEveryKey = setup.damagedFileKeyStopsEveryKey(),
            hardwareKeys = keys.found,
            hardwareKeysAreCertain = keys.areCertain,
        )
    }

    /**
     * [status], for the screens that offer, show or take the 24 words of a
     * setup. It throws [BlobException] also while Android cannot read one
     * of the files that a setup needs and the words cannot write again, so
     * that they ask to try again before the user writes or types the words
     * for nothing. Every other
     * screen needs [status]: Settings, for example, still says then where
     * the recovery key stands and that the app lock needs repair.
     */
    fun statusForSetup(): KeyStatus = vault.locked {
        setup.checkFilesOfSetup()
        status()
    }

    /** The hardware keys that the keyset files name. One that is gone for good is left out, and that is certain. */
    private fun hardwareKeys(): HardwareKeysNow {
        var areCertain = true
        val named = KeysetName.entries.mapNotNull { name ->
            try {
                vault.blobIfReadable(name)?.let { WrappedKeyset.keyOf(it, name) }
            } catch (_: BlobException) {
                areCertain = false
                null
            }
        }
        val found = named.distinct().sortedWith(compareBy({ it.kind }, { it.number })).mapNotNull { key ->
            try {
                HardwareKeyStatus(key.kind, vault.hardware.securityLevel(key))
            } catch (_: HardwareKeyGone) {
                null
            } catch (_: HardwareKeyFailure) {
                areCertain = false
                null
            }
        }
        return HardwareKeysNow(found, areCertain)
    }

    private class HardwareKeysNow(val found: List<HardwareKeyStatus>, val areCertain: Boolean)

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
