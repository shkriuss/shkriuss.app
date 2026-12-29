package app.shkriuss.core.crypto

/** Whether the optional app lock is on. Nothing but the `file-key` keyset file stores this. */
enum class AppLockState {
    /** The app lock is off. */
    OFF,

    /** The app lock is on: the file keys need the system prompt. */
    ON,

    /**
     * The app lock was on, and its Lock key is gone, because the screen
     * lock was removed. The app lock is off and the app says that it was
     * reset. The app's files stay closed until the recovery words are
     * entered.
     */
    RESET,
}

/**
 * What one read of the `file-key` keyset file says of the app lock
 * ([AppLock.read]): [state] as [AppLock.state], [isLocked] as
 * [AppLock.isLocked] and [isCertain] as [AppLock.isStateCertain].
 */
class AppLockRead internal constructor(val state: AppLockState, val isLocked: Boolean, val isCertain: Boolean)

/**
 * The optional app lock, as far as keys go ("The app lock" in
 * crypto-design.md). With it on, the `file-key` keyset is wrapped by a
 * Lock key that needs the system prompt: one prompt, one operation, one
 * unlock. Records, sync and reminders go on while the app is locked.
 */
class AppLock internal constructor(private val vault: KeyVault) {
    /** The state of the app lock. */
    fun state(): AppLockState = read().state

    /**
     * False if the `file-key` keyset file is there but its first bytes
     * cannot be read, or if Android cannot say whether the file is there.
     * Then [state] says [AppLockState.OFF], because no Lock key can be
     * named, though the app lock may be on. Notifications hide their text
     * then ("If the state cannot be read, the text is hidden" in
     * crypto-design.md).
     */
    fun isStateCertain(): Boolean = read().isCertain

    /**
     * True if the app lock is on and the app is locked: the file keys are
     * not in memory, and the next use of a file needs [beginUnlock].
     */
    fun isLocked(): Boolean = read().isLocked

    /**
     * [state], [isLocked] and [isStateCertain] from one read of the
     * `file-key` file. Each of those reads the file again, and a read that
     * fails between two of them could make a state that is not certain
     * look certainly off. A decision that needs more than one of them
     * takes them from here.
     */
    fun read(): AppLockRead = vault.locked {
        vault.keepFileKeysInMemory()
        val blob = vault.storedBlob(KeysetName.FILE_KEY)
        val key = blob?.let {
            try {
                WrappedKeyset.keyOf(it, KeysetName.FILE_KEY)
            } catch (_: BlobException) {
                null
            }
        }
        val state = when {
            key?.kind != HardwareKeyKind.LOCK -> AppLockState.OFF
            vault.isGone(key) -> AppLockState.RESET
            else -> AppLockState.ON
        }
        AppLockRead(
            state = state,
            isLocked = state == AppLockState.ON && vault.fileKeyInMemory() == null,
            isCertain = if (blob != null) key != null else vault.isMissing(KeysetName.FILE_KEY),
        )
    }

    /**
     * True if the app lock can be turned on: it is off, the phone has a
     * screen lock, the app has its keys from a recovery key, and no file
     * key is still sealed by a key that exists only on this phone. Then
     * the recovery words can always bring the file keys back.
     */
    fun canTurnOn(): Boolean = vault.locked {
        state() == AppLockState.OFF && vault.hardware.hasScreenLock() && vault.mayShareFileKeys() &&
            vault.isStored(KeysetName.FILE_KEY)
    }

    /**
     * Starts turning the app lock on. Before this, the app has checked the
     * recovery words: [proof] comes from [KeySetup.checkFourWords] in an
     * app that keeps the recovery key, or from [KeySetup.checkAllWords] in
     * one that does not, or from [KeySetup.checkWordsAtKeeper] when a
     * keeper checked four words for it. A proof for another `record` key than the one
     * stored now is refused with [IllegalStateException]: the keys changed
     * since the words were checked. The steps, in an order that a stop at
     * any point cannot harm:
     *
     * 1. A new key of the kind that wrapped `file-key` until now is made,
     *    and the other keysets of the old one move to it.
     * 2. A new Lock key is made, and the step for its prompt is returned.
     * 3. `finish()` wraps `file-key` with the Lock key and replaces its
     *    file. The app lock is now on, and unlocked.
     * 4. The old key is deleted last. Without this, an old copy of the
     *    keyset file somewhere on the phone's storage could still be
     *    opened without the prompt.
     *
     * After a stop, the old key is either still in use or named by no
     * file. Then a start deletes it, as soon as every file that it could
     * wrap opens under another key or is missing ([KeyVault.start]). If
     * the prompt is cancelled, the app lock stays off.
     */
    fun beginTurnOn(proof: WordsProof): PromptStep<Unit> = vault.locked {
        check(canTurnOn()) { "The app lock cannot be turned on now" }
        val record = vault.look(KeysetName.RECORD) as? Stored.Open
            ?: throw BlobException(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW)
        check(KeysetCodec.primaryId(record.keyset) == proof.keyId) { "The words were checked against another recovery key" }
        val fileKey = vault.look(KeysetName.FILE_KEY) as? Stored.Open
            ?: throw BlobException(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW)
        val oldKey = fileKey.key
        moveOtherKeysetsOff(oldKey)
        val lockKey = vault.newKey(HardwareKeyKind.LOCK)
        val cipher = try {
            PromptCipher(vault.startCipher(lockKey, null), encrypts = true)
        } catch (failed: HardwareKeyFailure) {
            vault.deleteIfUnnamed(lockKey)
            throw failed
        }
        PromptStep(
            cryptoObject = cipher.cryptoObject,
            onFinish = {
                vault.locked {
                    check(vault.namedKeyOrNull(KeysetName.FILE_KEY) == oldKey) { "The file-key keyset was changed" }
                    vault.storeWithPrompt(KeysetName.FILE_KEY, fileKey.keyset, lockKey, cipher)
                    vault.rememberFileKey(fileKey.keyset)
                    vault.deleteIfUnnamed(oldKey)
                }
            },
            onCancel = { vault.locked { vault.deleteIfUnnamed(lockKey) } },
        )
    }

    /**
     * Moves every keyset but `file-key` from [oldKey] to a new key of the
     * same kind. Each file is judged from one read. A keyset file that
     * Android cannot read now may be one of them and could not move, so
     * then nothing moves. Only a file that [oldKey] may wrap can be one.
     *
     * A damaged `file-key-kept` opens nothing any more, and no words
     * repair it. It is copied to the set-aside folder and removed: it must
     * neither hold the app lock back nor go on naming [oldKey].
     */
    private fun moveOtherKeysetsOff(oldKey: HardwareKeyRef) {
        val mayBeUnder = KeysetName.entries.filter { it != KeysetName.FILE_KEY && oldKey.kind.mayWrap(it) }
        val named = mayBeUnder.filter { vault.namedKeyIfReadable(it) == oldKey }
        val looks = named.associateWith { vault.look(it) }
        val keptIsDamaged = looks[KeysetName.FILE_KEY_KEPT] is Stored.Damaged
        val opened = looks.filterKeys { it != KeysetName.FILE_KEY_KEPT || !keptIsDamaged }.mapValues { (_, stored) ->
            stored as? Stored.Open ?: throw BlobException(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW)
        }
        if (opened.isNotEmpty()) {
            val newKey = vault.newKey(oldKey.kind)
            opened.forEach { (name, stored) -> vault.wrapAndStore(name, stored.keyset, newKey) }
        }
        if (keptIsDamaged) {
            vault.setAside(KeysetName.FILE_KEY_KEPT)
            vault.remove(KeysetName.FILE_KEY_KEPT)
        }
    }

    /**
     * Starts an unlock: one decrypt operation with the Lock key, for one
     * prompt. `finish()` puts the `file-key` keyset into memory, where it
     * stays until [lock]. Throws [BlobException] if the app lock is not
     * on, or its Lock key is gone.
     */
    fun beginUnlock(): PromptStep<Unit> = vault.locked {
        val stored = vault.look(KeysetName.FILE_KEY) as? Stored.NeedsPrompt
            ?: throw BlobException(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW)
        val cipher = PromptCipher(vault.startCipher(stored.key, WrappedKeyset.iv(stored.blob)), encrypts = false)
        PromptStep(
            cryptoObject = cipher.cryptoObject,
            onFinish = {
                vault.locked { vault.rememberFileKey(vault.openWithPrompt(KeysetName.FILE_KEY, stored, cipher)) }
            },
            onCancel = {},
        )
    }

    /**
     * Turns the app lock off, while unlocked: wraps `file-key` with a key
     * that needs no prompt, checks the new blob, replaces the file, and
     * then deletes the Lock key. Throws [BlobException] if the app is
     * locked. Throws it also if the file cannot be written now: [state]
     * then says whether the app lock is still on.
     */
    fun turnOff() = vault.locked {
        val lockKey = vault.namedKeyOrNull(KeysetName.FILE_KEY)
        check(lockKey?.kind == HardwareKeyKind.LOCK) { "The app lock is not on" }
        val keyset = vault.fileKeyInMemory() ?: throw BlobException(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW)
        vault.wrapAndStore(KeysetName.FILE_KEY, keyset, vault.keyFor(HardwareKeyKind.UNLOCKED))
        vault.deleteIfUnnamed(lockKey)
    }

    /** Locks the app: drops the file keys from memory. The next use of a file needs a new unlock. */
    fun lock() = vault.forgetFileKeys()
}
