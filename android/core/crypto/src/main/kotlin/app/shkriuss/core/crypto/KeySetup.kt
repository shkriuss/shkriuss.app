package app.shkriuss.core.crypto

import com.google.crypto.tink.KeysetHandle

/** How many words [KeySetup.checkFourWords] checks: four, as when a recovery key is created. */
private const val WORDS_TO_CHECK = 4

/** What [KeySetup.storeDerivedKeys] did with a recovery key. */
enum class KeySetupResult {
    /** Every derived keyset is stored. The app has its keys from this recovery key. */
    STORED,

    /** The key is an older recovery key of this app, not the current one. Nothing was stored. */
    OLDER_RECOVERY_KEY,

    /** The app already holds keys from another recovery key. Nothing was stored. */
    DIFFERENT_RECOVERY_KEY,

    /**
     * The key ID of this recovery key is already the ID of another key
     * that seals this app's file keys. A wrapped file key names its key
     * only by that ID, so the two could not be told apart. Nothing was
     * stored. The chance is about 1 in 4 billion.
     */
    KEY_ID_IN_USE,
}

/** What [KeySetup.startOver] did with a new recovery key. */
enum class StartOverResult {
    /**
     * The app has its keys from the new recovery key. The file keys of
     * the stopped setup are kept in `file-key-old`, and the files are
     * sealed again under the new key as for a random `file-key`.
     */
    STORED,

    /**
     * Starting over is not offered now ([KeySetup.startOver]): the app
     * lacks nothing that its recovery words would bring back, the phone may
     * still keep the recovery key, or the app lock is on. Nothing was
     * stored.
     */
    NOT_OFFERED,

    /** As [KeySetupResult.KEY_ID_IN_USE]. Nothing was stored. */
    KEY_ID_IN_USE,

    /**
     * `file-key` or `file-key-old` is damaged. Its keys cannot be kept.
     * The user gives those files up first ([KeySetup.giveUpDamagedFileKeys]).
     * Nothing was stored.
     */
    FILE_KEYS_DAMAGED,
}

/**
 * Creating, entering, keeping and showing the recovery key, as far as
 * keys go ("The recovery key" in crypto-design.md), and the ways out when
 * a setup stopped half way or a keyset file went missing or is damaged.
 *
 * The order for a new key is: [createRecoveryKey], show the words, let the
 * user confirm four of them ([RecoveryKey.hasWordsAt]), and only then
 * [storeDerivedKeys] and [beginKeepRecoveryKey]. Entered words go straight
 * to the last two.
 */
class KeySetup internal constructor(private val vault: KeyVault) {
    /**
     * A new recovery key. Nothing is stored. A key whose key ID is 0, or
     * the ID of any key in a keyset this app stores, is thrown away and
     * made again.
     */
    fun createRecoveryKey(): RecoveryKey = vault.locked {
        val known = knownKeyIds()
        var key = RecoveryKey.newRandom()
        while (key.keyId.value == 0 || key.keyId in known) key = RecoveryKey.newRandom()
        key
    }

    /**
     * Derives the app's `record`, `backup` and `file-key` keysets from
     * [recoveryKey] and stores each one whose file is missing or whose
     * hardware key is gone. The others are left as they are. Each step can
     * be done twice without harm, so after a stop the same words finish it.
     *
     * Before anything is stored, every derived keyset that is already
     * stored and opens must be the one this key derives. If not, nothing
     * is stored. So only the same words can finish a setup that already
     * stored a derived keyset, and a different recovery key is never taken
     * by accident. A stored `file-key` that is not derived from this key
     * is allowed in one case: it is the old keyset, which is kept as
     * `file-key-old`.
     *
     * With neither a `record` nor a `backup` that opens, the words must
     * derive exactly the `file-key` that opens, or the note of the recovery
     * key must name them ([KeyVault.notedKeyId]). So key files that went
     * missing are made again only from the right ones.
     *
     * A damaged `record`, `backup` or `file-key` is repaired here, if the
     * words are proven ([isProven]): another of the three opens and is
     * exactly the keyset they derive, or, if none opens, the note of the
     * recovery key names them. The damaged file is first copied to the
     * set-aside folder and kept. A damaged `file-key-old` is left as it
     * is. A `file-key` under the app lock that a prompt found damaged is
     * stored again under a key that needs no prompt: the app lock is then
     * off.
     *
     * Proven words write one of the three also over a file that Android
     * cannot read, without a copy, because none can be made. Nothing is
     * lost: the file held the very keyset that the words derive. For
     * `file-key` that is sure only while a `record` file is there. Before
     * that, `file-key` can be the random one, which no words bring back,
     * and such a file is never written over.
     *
     * A `file-key` or `file-key-old` that is in memory while its file is
     * gone or damaged is stored again first
     * ([KeyVault.repairFileKeysFromMemory]).
     *
     * Throws [BlobException] if a stored keyset cannot be judged now, or
     * is damaged and the words cannot be proven. Nothing is stored then
     * either. It throws it also if a keyset file cannot be written now, for
     * example on a full phone. What was stored before that stays, and the
     * same words finish it.
     */
    fun storeDerivedKeys(recoveryKey: RecoveryKey): KeySetupResult =
        vault.locked { storeDerived(RecoveryKeyDeriver.recoveryKeyset(listOf(recoveryKey), recoveryKey)) }

    /** As [storeDerivedKeys], for a `recovery` keyset that may hold more than one recovery key. */
    internal fun storeDerived(recovery: KeysetHandle): KeySetupResult =
        storeKeysets(RecoveryKeyDeriver.derive(recovery, vault.app))

    /**
     * Stores the keysets a keeper app made for this app from the recovery
     * key it keeps ("Setting up a second app on the same phone" in
     * crypto-design.md). Exactly as [storeDerivedKeys] stores the keysets
     * that entered words derive: the same checks against what is stored
     * already, the same order, the same results, and the same repair of a
     * damaged keyset file. The recovery key is not kept: this app is not a
     * keeper afterwards.
     *
     * Throws [BlobException] as [storeDerivedKeys] does.
     */
    fun storeHandedOverKeys(keys: HandedOverKeys): KeySetupResult = vault.locked { storeKeysets(keys.derived) }

    /**
     * Whether everything that [storeDerivedKeys] stores for [recoveryKey]
     * is stored now. A write can fail at its last step, when the file is in
     * place. So after a failure only this says what the app has, and no
     * screen may call the keys "not stored" without it: the user could
     * throw the words away. Null while a keyset file or its hardware key
     * cannot be read: then nobody can tell. A `file-key` under the app lock
     * counts as stored, since only the prompt could open it.
     */
    fun isStored(recoveryKey: RecoveryKey): Boolean? =
        vault.locked { isInPlace(RecoveryKeyDeriver.derive(RecoveryKeyDeriver.recoveryKeyset(listOf(recoveryKey), recoveryKey), vault.app)) }

    /** As [isStored], for the [keys] that [storeHandedOverKeys] stores. */
    fun isStored(keys: HandedOverKeys): Boolean? = vault.locked { isInPlace(keys.derived) }

    private fun isInPlace(derived: DerivedKeysets): Boolean? {
        val wanted = mapOf(KeysetName.RECORD to derived.record, KeysetName.BACKUP to derived.backup, KeysetName.FILE_KEY to derived.fileKey)
        val answers = wanted.map { (name, keyset) ->
            when (val stored = vault.look(name)) {
                is Stored.Open -> KeysetCodec.holdsAll(stored.keyset, keyset)
                is Stored.NeedsPrompt -> !vault.isDamagedBehindPrompt(name, stored)
                is Stored.NotUsableNow -> null
                is Stored.Missing, is Stored.KeyGone, is Stored.Damaged -> false
            }
        }
        return when {
            false in answers -> false
            null in answers -> null
            else -> true
        }
    }

    /** The work of [storeDerivedKeys] and [storeHandedOverKeys], once the three keysets are there. */
    private fun storeKeysets(derived: DerivedKeysets): KeySetupResult {
        // The first write below would drop the only copy.
        if (!vault.repairFileKeysFromMemory()) throw BlobException(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW)
        val record = judgedOrUnreadable(KeysetName.RECORD)
        val backup = judgedOrUnreadable(KeysetName.BACKUP)
        val fileKey = judgedOrUnreadable(KeysetName.FILE_KEY)
        val fileKeyOld = judged(KeysetName.FILE_KEY_OLD)

        if (record is Stored.Open && !KeysetCodec.holdsAll(record.keyset, derived.record)) {
            return if (sharesAKey(record.keyset, derived.record)) {
                KeySetupResult.OLDER_RECOVERY_KEY
            } else {
                KeySetupResult.DIFFERENT_RECOVERY_KEY
            }
        }
        if (backup is Stored.Open && !KeysetCodec.holdsAll(backup.keyset, derived.backup)) {
            return KeySetupResult.DIFFERENT_RECOVERY_KEY
        }
        val looks = mapOf(KeysetName.RECORD to record, KeysetName.BACKUP to backup, KeysetName.FILE_KEY to fileKey)
        if (record !is Stored.Open && isOfAnotherKey(derived, looks, fileKeyOld)) return KeySetupResult.DIFFERENT_RECOVERY_KEY
        // A stored file-key that is not the derived one is the old keyset: the random
        // one, or one of a setup that was given up. It is kept as file-key-old. If
        // file-key-old exists already, file-key must still be that same keyset, which
        // is where a stop between the two writes leaves it, or these words must lead
        // back from a start over that stopped: file-key-old then holds their key.
        // Anything else was sealed by keys of another recovery key and would be lost.
        val oldKeys = (fileKeyOld as? Stored.Open)?.keyset
        val becomesOld = (fileKey as? Stored.Open)?.keyset?.takeIf { !KeysetCodec.holdsAll(it, derived.fileKey) }
        if (becomesOld != null && fileKeyOld !is Stored.Missing && !mayJoin(oldKeys, becomesOld, backup, derived)) {
            return KeySetupResult.DIFFERENT_RECOVERY_KEY
        }
        // No key ID may be in file-key and file-key-old with two different keys:
        // a wrapped file key names its key only by that ID.
        if (KeysetCodec.clashes(derived.fileKey, oldKeys) || KeysetCodec.clashes(derived.fileKey, becomesOld) ||
            KeysetCodec.clashes(becomesOld, oldKeys)
        ) {
            return KeySetupResult.KEY_ID_IN_USE
        }

        val damaged = damagedAmong(looks)
        val unreadable = unreadableAmong(looks)
        if (damaged.isNotEmpty() && !isProven(derived, looks)) throw BlobException(BlobAnswer.DAMAGED_OR_CHANGED)
        if (unreadable.isNotEmpty() && !(isProven(derived, looks) && holdDerivedKeysets(unreadable))) {
            throw BlobException(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW)
        }

        // A damaged file is copied aside first and kept. The ordinary
        // replace below then writes the keyset again over it, so no keyset
        // file is ever missing, not even after a stop. An unreadable one
        // cannot be copied.
        damaged.forEach { vault.setAside(it) }
        val broken = damaged + unreadable
        val lockKeyOfDamagedFileKey = (fileKey as? Stored.NeedsPrompt)?.key?.takeIf { KeysetName.FILE_KEY in damaged }

        // The page's order: file-key-old, file-key, backup, the note of the
        // recovery key, and record last. The app has its derived keys when
        // record exists. file-key-old is written only when it gains a key.
        if (fileKey is Stored.Open && becomesOld != null) {
            val newOld = if (oldKeys == null) becomesOld else KeysetCodec.union(oldKeys, becomesOld)
            if (newOld != null) vault.wrapAndStore(KeysetName.FILE_KEY_OLD, newOld, (fileKeyOld as? Stored.Open)?.key ?: fileKey.key)
        }
        if (becomesOld != null || isToStore(fileKey) || KeysetName.FILE_KEY in broken) {
            vault.wrapAndStore(KeysetName.FILE_KEY, derived.fileKey, vault.keyFor(HardwareKeyKind.UNLOCKED, unreadable))
        }
        // The repaired file-key no longer names the Lock key: the app lock is off.
        lockKeyOfDamagedFileKey?.let { vault.deleteIfUnnamed(it) }
        if (isToStore(backup) || KeysetName.BACKUP in broken) {
            vault.wrapAndStore(KeysetName.BACKUP, derived.backup, vault.keyFor(HardwareKeyKind.UNLOCKED, unreadable))
        }
        if (isToStore(record) || KeysetName.RECORD in broken) {
            storeRecord(derived, vault.keyFor(HardwareKeyKind.BACKGROUND, unreadable))
        }
        // If the phone keeps this very recovery key, which was another one until now, it is the app's own from here on.
        vault.keptKeyIsOwnNow(KeysetCodec.primaryId(derived.record))
        vault.forgetAll()
        return KeySetupResult.STORED
    }

    /**
     * Whether a `file-key` with the keyset [current] may join a
     * `file-key-old` with the keyset [old], so that the one of [derived]
     * takes its place. True if both are the same: a setup stopped between
     * the two writes. True also if the user started over, and that stopped
     * before the new `backup`: then [backup] is still the one of [derived],
     * or [old] holds the keys of [derived]. The kept recovery key can stop
     * the way on from there ([keepsNoRecoveryKey]), so the words before the
     * start over must lead back. The files of both keep opening.
     */
    private fun mayJoin(old: KeysetHandle?, current: KeysetHandle, backup: Stored, derived: DerivedKeysets): Boolean = old != null &&
        (
            current.equalsKeyset(old) ||
                (backup is Stored.Open && KeysetCodec.sameKeys(backup.keyset, derived.backup)) ||
                KeysetCodec.keyIds(derived.fileKey).all { it in KeysetCodec.keyIds(old) }
            )

    /**
     * For an app without a `record` that opens: true if [derived] comes
     * from another recovery key than the one the app had, as far as the
     * keysets in [looks], [fileKeyOld] and the note of the recovery key
     * say.
     *
     * A `backup` that opens has settled that already: it is what the words
     * derive, or the caller stopped. So does a `file-key` that opens and is
     * exactly the derived one: the app had these words last, also if a
     * start over stopped before it wrote them into the note. Both go before
     * the note, whose bytes nothing checks and which can be unreadable. But
     * the words of such a start over do not count while they would close
     * older files without a word ([startingOverWarnsFirst]). While nobody
     * can tell that, this throws [BlobException].
     *
     * Without them the note says so. An app that has none, because it lost
     * its keys before it wrote notes, can still tell by the `file-key` of
     * the app lock: the app lock needs a finished setup, so that keyset is
     * a derived one. It is in memory only while the app is unlocked. Until
     * then nothing can check the words, and this throws [BlobException].
     * Another `file-key` that opens without a prompt can be the random one
     * and shows nothing.
     */
    private fun isOfAnotherKey(derived: DerivedKeysets, looks: Map<KeysetName, Stored>, fileKeyOld: Stored): Boolean {
        if (looks[KeysetName.BACKUP] is Stored.Open) return false
        val warnsFirst = if (opensAsDerived(derived, looks)) startingOverWarnsFirst(fileKeyOld) else true
        if (warnsFirst == false) return false
        vault.notedKeyId()?.let { noted ->
            if (noted in KeysetCodec.keyIds(derived.record)) return false
            return warnsFirst ?: throw BlobException(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW)
        }
        val fileKey = looks[KeysetName.FILE_KEY]
        val canTell = fileKey is Stored.NeedsPrompt && !vault.isDamagedBehindPrompt(KeysetName.FILE_KEY, fileKey)
        if (!canTell) return false
        val unlocked = vault.fileKeyInMemory() ?: throw BlobException(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW)
        return !KeysetCodec.holdsAll(unlocked, derived.fileKey)
    }

    /**
     * For an app whose `file-key` is the one of a start over that stopped,
     * while the note names the recovery key from before: true if only the
     * noted words can bring back the older file keys, and the app offers to
     * start over. Any other words close those files for good. The start
     * over says so before the user confirms, and the words do not. If none
     * is offered, the words are the only way on.
     *
     * The noted words can do it only if no [fileKeyOld] of other keys is in
     * their way ([mayJoin]). A damaged one can be given up. Without a note,
     * nothing tells of another recovery key. If this phone keeps a recovery
     * key, its words may be the noted ones, and the start over is offered
     * once the user has seen that they are not. Null while that kept key
     * cannot be looked at. One look that fails can hide the offer, so all
     * this is asked for twice.
     */
    private fun startingOverWarnsFirst(fileKeyOld: Stored): Boolean? {
        if (fileKeyOld !is Stored.Missing && fileKeyOld !is Stored.Damaged || vault.isNoteMissing()) return false
        fun isOffered(): Boolean? = when {
            !lacksWordsOnly() || !setupCanBeLeft() -> false
            vault.look(KeysetName.RECOVERY) is Stored.NotUsableNow -> null
            else -> true
        }
        val answers = listOf(isOffered(), isOffered())
        return when {
            true in answers -> true
            null in answers -> null
            else -> false
        }
    }

    /**
     * The last step of a setup, with the hardware key [key]. The note comes
     * first, so that a `record` that goes missing later always left one.
     */
    private fun storeRecord(derived: DerivedKeysets, key: HardwareKeyRef) {
        vault.noteKeyId(KeysetCodec.primaryId(derived.record))
        vault.wrapAndStore(KeysetName.RECORD, derived.record, key)
    }

    /**
     * Starts over with [recoveryKey], a new key or other words, when the
     * user cannot give the words that would finish an unfinished setup, or
     * bring back the keysets that a finished one lost ("Starting over
     * without the words" in crypto-design.md). Only while [canStartOver].
     *
     * A finished setup becomes an unfinished one first ([reopen]). The old
     * keys are kept as far as they are there: the stored `file-key` joins
     * `file-key-old`, which only ever gains keys, and the `backup` is
     * copied to the set-aside folder, because nobody can tell for certain
     * whether a backup used it. Then `file-key`, `backup` and `record` are
     * stored from [recoveryKey], `record` last. Each step can be done twice
     * without harm. A `file-key` that is gone stays gone: the files it
     * sealed then never open again ([startingOverLosesFiles]). A kept
     * recovery key that is of no use any more goes last
     * ([moveKeptKeyAside]). One that is [recoveryKey] itself stays.
     *
     * Throws [BlobException] if a stored keyset cannot be judged now, or
     * its file cannot be written now. The same words then finish it.
     */
    fun startOver(recoveryKey: RecoveryKey): StartOverResult =
        vault.locked { startOverWith(RecoveryKeyDeriver.recoveryKeyset(listOf(recoveryKey), recoveryKey)) }

    /** As [startOver], for a `recovery` keyset. */
    internal fun startOverWith(recovery: KeysetHandle): StartOverResult {
        // File keys that are only in memory are stored again, and kept below. If they cannot be, what follows would drop them.
        val nothingIsOnlyInMemory = vault.repairFileKeysFromMemory()
        if (!startingOverFits()) return StartOverResult.NOT_OFFERED
        if (!nothingIsOnlyInMemory) throw BlobException(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW)
        // Looked at before anything is written: the old recovery key may have no other name.
        vault.notedKeyId()
        val derived = RecoveryKeyDeriver.derive(recovery, vault.app)
        val record = judged(KeysetName.RECORD)
        val backup = judged(KeysetName.BACKUP)
        val fileKey = judgedTwice(KeysetName.FILE_KEY)
        val fileKeyOld = judgedTwice(KeysetName.FILE_KEY_OLD)
        if (fileKey is Stored.Damaged || fileKeyOld is Stored.Damaged) return StartOverResult.FILE_KEYS_DAMAGED
        check(fileKey !is Stored.NeedsPrompt) { "Starting over is not offered while the app lock is on" }

        val old = fileKeyOld as? Stored.Open
        val current = fileKey as? Stored.Open
        val keep = current?.keyset?.takeIf { !KeysetCodec.holdsAll(it, derived.fileKey) }
        if (KeysetCodec.clashes(derived.fileKey, old?.keyset) || KeysetCodec.clashes(derived.fileKey, keep) ||
            KeysetCodec.clashes(keep, old?.keyset)
        ) {
            return StartOverResult.KEY_ID_IN_USE
        }
        // Before anything changes: if Android cannot make this key, the last step would fail.
        val background = vault.keyFor(HardwareKeyKind.BACKGROUND)
        if (record !is Stored.Missing) reopen(record)

        // file-key-old first, and only when it gains a key. It never loses one.
        if (current != null && keep != null) {
            val newOld = if (old == null) keep else KeysetCodec.union(old.keyset, keep)
            if (newOld != null) vault.wrapAndStore(KeysetName.FILE_KEY_OLD, newOld, old?.key ?: current.key)
        }
        if (current == null || keep != null) {
            vault.wrapAndStore(KeysetName.FILE_KEY, derived.fileKey, vault.keyFor(HardwareKeyKind.UNLOCKED))
        }
        val backupIsNew = backup is Stored.Open && KeysetCodec.holdsAll(backup.keyset, derived.backup)
        if (!backupIsNew) {
            if (backup is Stored.Damaged || backup is Stored.Open) vault.setAside(KeysetName.BACKUP)
            vault.wrapAndStore(KeysetName.BACKUP, derived.backup, vault.keyFor(HardwareKeyKind.UNLOCKED))
        }
        storeRecord(derived, background)
        val keyId = KeysetCodec.primaryId(derived.record)
        // The phone keeps this very key if a prompt of this run found it there. Then a look at the file that fails now changes nothing.
        if (vault.otherKey == keyId) vault.keptKeyIsOwnNow(keyId) else if (!keepsRecoveryKey()) moveKeptKeyAside()
        vault.forgetAll()
        return StartOverResult.STORED
    }

    /**
     * The end of a start over: a `recovery` file that is there is one that
     * the app cannot use ([keepsNoRecoveryKey]), or that holds another
     * recovery key than the new one. Often only this run knows that. So the
     * file is copied to the set-aside folder and removed, and no later run
     * takes it for the new recovery key. It goes last, because without
     * `record` it shows that the app had a recovery key. The app has its
     * new keys by now: if the file cannot go, it stays, and every use of it
     * is checked ([differsFromOwn]).
     */
    private fun moveKeptKeyAside() {
        if (vault.isMissing(KeysetName.RECOVERY)) return
        try {
            vault.setAside(KeysetName.RECOVERY)
            vault.remove(KeysetName.RECOVERY)
        } catch (_: BlobException) {
            // The next start over or the next keeping of a recovery key does it.
        }
    }

    /**
     * Makes a finished setup, whose `record` is stored as [record], an
     * unfinished one: the note names its recovery key, a `record` that
     * opens is copied to the set-aside folder, and `record` is removed.
     * [startOver] does this before it stores the first keyset of another
     * recovery key. So a stop at any point leaves an app that asks for
     * words, and never a finished one that holds keysets of two recovery
     * keys.
     */
    private fun reopen(record: Stored) {
        keyIdOfSetup()?.let { vault.noteKeyId(it) }
        if (record is Stored.Open) vault.setAside(KeysetName.RECORD)
        vault.remove(KeysetName.RECORD)
    }

    /**
     * True if the user may start over ([startOver]) now: the app is one for
     * it ([startingOverFits]), and Android can read `backup` and the note
     * of the recovery key. Starting over copies the one aside, and names
     * the old recovery key by the other. The words need neither.
     */
    internal fun canStartOver(): Boolean = startingOverFits() && setupCanBeLeft()

    private fun setupCanBeLeft(): Boolean = vault.look(KeysetName.BACKUP) !is Stored.Unreadable && noteIsReadable()

    /**
     * True if the app lacks nothing but the words ([lacksWordsOnly]), and
     * it is certain that this phone keeps no recovery key it can use. A
     * kept key brings everything back: the user looks at the words and
     * enters them.
     */
    private fun startingOverFits(): Boolean = lacksWordsOnly() && keepsNoRecoveryKey()

    /**
     * True if only the words of the recovery key could finish the setup
     * ([KeyVault.setupIsUnfinished]) or bring back what a finished one lost
     * ([finishedSetupLacksKeys]), and the app lock is off. With the app
     * lock on, the user turns it off first, so that its `file-key` can be
     * kept.
     */
    private fun lacksWordsOnly(): Boolean =
        (vault.setupIsUnfinished() || finishedSetupLacksKeys()) && vault.look(KeysetName.FILE_KEY) !is Stored.NeedsPrompt

    /**
     * True if a finished setup lost a keyset for certain: its file, or its
     * hardware key, also the Lock key of an app lock that was reset. False
     * while one of the three is damaged: the words repair that file, and
     * after a start over that stopped, nothing could prove them any more.
     * False also while Android cannot read one of them, `file-key-old` or
     * the note: starting over needs them all, and the words do not.
     */
    private fun finishedSetupLacksKeys(): Boolean {
        val looks = looksOfDerived()
        if (looks.values.any { it is Stored.NotUsableNow || it is Stored.Damaged }) return false
        return goneFromFinishedSetup(looks).isNotEmpty() && vault.look(KeysetName.FILE_KEY_OLD) !is Stored.NotUsableNow && noteIsReadable()
    }

    /** False while the note of the recovery key may be there and Android cannot read it now. */
    private fun noteIsReadable(): Boolean = try {
        vault.notedKeyId()
        true
    } catch (_: BlobException) {
        false
    }

    /**
     * False if the keys of the recovery key with the short name [keyId]
     * would be refused here ([storeHandedOverKeys]), because something that
     * is stored comes from another one, or is damaged and they could not
     * prove it. True also while nobody can tell. An app that keeps that
     * recovery key can then bring back what this one lacks, and no screen
     * offers to start over ("Starting over without the words" in
     * crypto-design.md).
     */
    fun mayTakeKeysOf(keyId: String): Boolean = vault.locked {
        // As storing them does: a file-key that is only in memory counts, and can prove them.
        vault.repairFileKeysFromMemory()
        val looks = looksOfDerived()
        val opened = openedAmong(looks)
        fun opensWith(name: KeysetName): Boolean? =
            opened[name]?.let { keyset -> KeysetCodec.keyIds(keyset).any { it.toString() == keyId } }
        val record = opensWith(KeysetName.RECORD)
        val backup = opensWith(KeysetName.BACKUP)
        val fileKey = opensWith(KeysetName.FILE_KEY)
        when {
            record == false || backup == false -> false
            looks.values.any { it is Stored.NotUsableNow } -> true
            record == null && backup == null && !noteMayName(keyId) &&
                (fileKey != true || startingOverWarnsFirst(vault.look(KeysetName.FILE_KEY_OLD)) == true) -> false
            fileKey == false && !fileKeyMayBecomeOld(keyId, backup == true) -> false
            damagedAmong(looks).isEmpty() || true in listOf(record, backup, fileKey) -> true
            // None of the three opens. The note names this recovery key, or cannot be read now, or there is none.
            else -> opened.isEmpty() && wordsCouldBeProven(looks)
        }
    }

    private fun noteMayName(keyId: String): Boolean = try {
        vault.notedKeyId().let { it == null || it.toString() == keyId }
    } catch (_: BlobException) {
        true
    }

    /**
     * Whether [storeDerivedKeys] would keep a `file-key` of another key than
     * [keyId] in `file-key-old` ([mayJoin]). [backupFits]: the `backup` that
     * opens is the one of [keyId].
     */
    private fun fileKeyMayBecomeOld(keyId: String, backupFits: Boolean): Boolean {
        val fileKey = vault.look(KeysetName.FILE_KEY) as? Stored.Open ?: return true
        return when (val old = vault.look(KeysetName.FILE_KEY_OLD)) {
            is Stored.Missing, is Stored.NotUsableNow -> true
            is Stored.Open -> backupFits || fileKey.keyset.equalsKeyset(old.keyset) ||
                KeysetCodec.keyIds(old.keyset).any { it.toString() == keyId }
            else -> false
        }
    }

    /**
     * True if the `file-key` of the setup that [startOver] leaves is gone:
     * only the words of that setup bring it back. After [startOver], the
     * files that it sealed can never be opened again.
     *
     * A `file-key` that opens can be another one: that of a start over that
     * stopped, or a random one that an older version of the app made after
     * the loss. The key ID of the setup tells them apart ([keyIdOfSetup]),
     * because every derived keyset carries it. If nothing names that key
     * ID, nothing shows a loss. While Android cannot open or read a file
     * that decides this, the answer is true: a screen may promise that
     * files stay only if the app can tell.
     *
     * It means something only while [canStartOver], which it does not ask
     * itself: two answers from two reads could contradict each other.
     */
    internal fun startingOverLosesFiles(): Boolean {
        val fileKey = vault.look(KeysetName.FILE_KEY) as? Stored.Open ?: return true
        val ofSetup = try {
            keyIdOfSetup() ?: return false
        } catch (_: BlobException) {
            return true
        }
        val fileKeyOld = vault.look(KeysetName.FILE_KEY_OLD) as? Stored.Open
        return listOfNotNull(fileKey, fileKeyOld).none { ofSetup in KeysetCodec.keyIds(it.keyset) }
    }

    /**
     * The key ID of the recovery key that the app got its keys from: that
     * of a `record` that opens. Without one the note of the recovery key
     * names it, or else a `backup` that opens. Null if none does. Throws
     * [BlobException] if one of the three that is asked may name it, but
     * cannot be read or opened now.
     */
    private fun keyIdOfSetup(): KeyId? = primaryIdOf(KeysetName.RECORD) ?: vault.notedKeyId() ?: primaryIdOf(KeysetName.BACKUP)

    /** The primary key ID of the keyset [name], if it opens without a prompt. Throws [BlobException] while that cannot be judged. */
    private fun primaryIdOf(name: KeysetName): KeyId? = (judged(name) as? Stored.Open)?.let { KeysetCodec.primaryId(it.keyset) }

    /**
     * Throws [BlobException] if no setup can go on now, because Android
     * cannot read a `file-key`, `file-key-old` or `backup` file or a note
     * of the recovery key that may be there. A first setup needs them, and
     * so do both ways on from an unfinished one. Each would fail only after
     * the user wrote or typed 24 words. But one of `backup` and the note is
     * enough for the words. If the note names the recovery key, they write
     * an unreadable `backup` again. If `backup` opens, they write an
     * unreadable note again. Starting over is not offered in either case
     * ([canStartOver]). A setup that is finished, or that may be, is not
     * checked: its words can bring keysets back without the note, and
     * starting over is not offered then ([finishedSetupLacksKeys]).
     */
    internal fun checkFilesOfSetup() {
        if (!vault.isMissing(KeysetName.RECORD)) return
        listOf(KeysetName.FILE_KEY, KeysetName.FILE_KEY_OLD).forEach { vault.blobIfReadable(it) }
        if (vault.look(KeysetName.BACKUP) !is Stored.Open && vault.notedKeyId() == null) vault.blobIfReadable(KeysetName.BACKUP)
    }

    /**
     * True if a finished setup lacks a keyset that the recovery words bring
     * back: Android says for certain that its file is not there, or its
     * hardware key is gone. The user then enters the words. A `file-key`
     * whose Lock key is gone does not count: the app lock says that itself
     * ([AppLockState.RESET]). False also if a damaged or unreadable keyset
     * beside it would stop every words, because nothing could prove them
     * ([storeDerivedKeys]).
     */
    internal fun keysAreMissing(): Boolean =
        goneFromFinishedSetup(looksOfDerived()).any { it !is Stored.KeyGone || it.key.kind != HardwareKeyKind.LOCK }

    /**
     * What a finished setup lost of the three keysets in [looks]. Empty if
     * a damaged or unreadable keyset beside it would stop every words.
     */
    private fun goneFromFinishedSetup(looks: Map<KeysetName, Stored>): List<Stored> {
        if (vault.isMissing(KeysetName.RECORD)) return emptyList()
        val needsProof = damagedAmong(looks).isNotEmpty() || unreadableAmong(looks).isNotEmpty()
        if (needsProof && !wordsCouldBeProven(looks)) return emptyList()
        return looks.values.filter { isToStore(it) }
    }

    /**
     * True if a keyset that the recovery words can bring back is damaged,
     * and something could prove the words ([wordsCouldBeProven]). The user
     * then enters the words to repair it.
     */
    internal fun needsRepair(): Boolean {
        val looks = looksOfDerived()
        val recovery = vault.look(KeysetName.RECOVERY)
        val damaged = damagedAmong(looks).isNotEmpty() || recovery is Stored.Damaged ||
            (recovery is Stored.NeedsPrompt && vault.isDamagedBehindPrompt(KeysetName.RECOVERY, recovery))
        return damaged && wordsCouldBeProven(looks)
    }

    /**
     * True if Android cannot read the file of `record`, `backup` or
     * `file-key` now, and the words could write it again
     * ([storeDerivedKeys]). True also for the note of the recovery key,
     * which they write together with a `record` that is missing, if
     * `backup` can prove them without it. Nobody can tell a storage that is
     * busy from one that is broken there. So a screen first asks to try
     * again.
     */
    internal fun canWriteUnreadableAgain(): Boolean {
        val looks = looksOfDerived()
        val unreadable = unreadableAmong(looks)
        if (unreadable.isNotEmpty()) return wordsCouldBeProven(looks) && holdDerivedKeysets(unreadable)
        return looks[KeysetName.RECORD] is Stored.Missing && looks[KeysetName.BACKUP] is Stored.Open && !noteIsReadable()
    }

    /** The three keysets that the recovery words bring back. */
    private fun looksOfDerived(): Map<KeysetName, Stored> =
        listOf(KeysetName.RECORD, KeysetName.BACKUP, KeysetName.FILE_KEY).associateWith { vault.look(it) }

    /** What is stored for [name]. Stops the setup if that cannot be judged now. */
    private fun judged(name: KeysetName): Stored = when (val stored = vault.look(name)) {
        is Stored.NotUsableNow -> throw BlobException(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW)
        else -> stored
    }

    /** As [judged], for a file that is written over if its keyset is lost ([lookTwice]). */
    private fun judgedTwice(name: KeysetName): Stored {
        val stored = lookTwice(name)
        if (stored is Stored.NotUsableNow) throw BlobException(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW)
        return stored
    }

    /** As [judgedTwice], for a keyset that proven words can write again: its file may be unreadable. */
    private fun judgedOrUnreadable(name: KeysetName): Stored {
        val stored = lookTwice(name)
        if (stored is Stored.KeyNotUsable) throw BlobException(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW)
        return stored
    }

    /**
     * What is stored for [name]. A file that looks lost is looked at once
     * more, and the second look counts: one read that fails or gives wrong
     * bytes must not cost a file that is good. The file can hold the only
     * copy of its keys, such as those of a start over that stopped.
     *
     * A file that was damaged at the first look, and that nobody can read
     * at the second, stays a damaged one: it is written over only after a
     * copy of it was made, which an unreadable file cannot have.
     */
    private fun lookTwice(name: KeysetName): Stored {
        val first = vault.look(name)
        if (first !is Stored.Damaged && first !is Stored.KeyGone && first !is Stored.Unreadable) return first
        val second = vault.look(name)
        return if (first is Stored.Damaged && second is Stored.Unreadable) first else second
    }

    /** The keysets among [looks] whose files Android cannot read now. */
    private fun unreadableAmong(looks: Map<KeysetName, Stored>): Set<KeysetName> = looks.filterValues { it is Stored.Unreadable }.keys

    /**
     * True if the [unreadable] files surely held keysets that recovery
     * words derive, so that nothing is lost when they are written over. A
     * `record` and a `backup` come only from words. A `file-key` can be the
     * random one, or one that a start over left. But `record` is stored last, and
     * a start over removes it first. So `file-key` is the derived one if
     * Android says for certain that a `record` file is there, whether it
     * can be read or not.
     */
    private fun holdDerivedKeysets(unreadable: Set<KeysetName>): Boolean =
        KeysetName.FILE_KEY !in unreadable || vault.isThere(KeysetName.RECORD)

    /** The keysets among [looks] that are damaged, as `look()` sees it or as a prompt found it. */
    private fun damagedAmong(looks: Map<KeysetName, Stored>): List<KeysetName> = looks.filter { (name, stored) ->
        stored is Stored.Damaged || (stored is Stored.NeedsPrompt && vault.isDamagedBehindPrompt(name, stored))
    }.keys.toList()

    /**
     * True if the words that gave [derived] are proven: a keyset that opens
     * is exactly the one they derive. Exactly: a stored keyset with more
     * keys would lose some if the repair stored only these.
     *
     * If none opens, the note of the recovery key must name them. That is a
     * weaker proof, 4 bytes: one in about 4 billion other recovery keys
     * passes it. So it never counts beside a keyset that opens.
     */
    private fun isProven(derived: DerivedKeysets, looks: Map<KeysetName, Stored>): Boolean =
        if (openedAmong(looks).isEmpty()) vault.notedKeyId() == KeysetCodec.primaryId(derived.record) else opensAsDerived(derived, looks)

    /** True if a keyset among [looks] opens and is exactly the one in [derived]. */
    private fun opensAsDerived(derived: DerivedKeysets, looks: Map<KeysetName, Stored>): Boolean {
        val wanted = mapOf(KeysetName.RECORD to derived.record, KeysetName.BACKUP to derived.backup, KeysetName.FILE_KEY to derived.fileKey)
        return openedAmong(looks).any { (name, keyset) -> KeysetCodec.sameKeys(keyset, wanted.getValue(name)) }
    }

    /**
     * True if something could prove the right words ([isProven]): a keyset
     * among [looks] that opens, or the note of the recovery key. True also
     * while Android cannot read the note now: then nobody can tell.
     */
    private fun wordsCouldBeProven(looks: Map<KeysetName, Stored>): Boolean = openedAmong(looks).isNotEmpty() || try {
        vault.notedKeyId() != null
    } catch (_: BlobException) {
        true
    }

    /** The keysets among [looks] that open, and the `file-key` in memory: behind the app lock, a prompt opened it. */
    private fun openedAmong(looks: Map<KeysetName, Stored>): Map<KeysetName, KeysetHandle> = buildMap {
        vault.fileKeyInMemory()?.let { put(KeysetName.FILE_KEY, it) }
        looks.forEach { (name, stored) -> if (stored is Stored.Open) put(name, stored.keyset) }
    }

    /** A keyset is stored when its file is missing or its hardware key is gone. */
    private fun isToStore(stored: Stored): Boolean = stored is Stored.Missing || stored is Stored.KeyGone

    private fun sharesAKey(stored: KeysetHandle, derived: KeysetHandle): Boolean =
        (0 until derived.size()).any { index ->
            val entry = derived.getAt(index)
            (0 until stored.size()).any { stored.getAt(it).id == entry.id && stored.getAt(it).key.equalsKey(entry.key) }
        }

    /** Every key ID in the keysets this app stores that open without a prompt. */
    internal fun knownKeyIds(): Set<KeyId> =
        listOf(KeysetName.RECORD, KeysetName.BACKUP, KeysetName.FILE_KEY, KeysetName.FILE_KEY_OLD, KeysetName.FILE_KEY_KEPT)
            .mapNotNull { (vault.look(it) as? Stored.Open)?.keyset }
            .flatMap { KeysetCodec.keyIds(it) }
            .toSet()

    /**
     * True if this app keeps the recovery key on the phone, so it can show
     * it again. Such an app is a keeper. A kept copy that prompts of this
     * run found to be damaged, or another recovery key than this app's,
     * does not count.
     */
    fun keepsRecoveryKey(): Boolean = vault.locked {
        val stored = vault.look(KeysetName.RECOVERY)
        stored is Stored.NeedsPrompt && !vault.isDamagedBehindPrompt(KeysetName.RECOVERY, stored) && vault.otherKey == null
    }

    /**
     * True only if it is certain that this app keeps no recovery key it can
     * use now: Android says that no kept copy is stored, its Recovery guard
     * is gone, or the kept copy is of no use ([isOfNoUse]). False when it
     * keeps one, also another one that the user did not see yet, and when
     * Android or the Keystore cannot say now, so that a handover screen
     * asks to try again instead of saying that the key is not kept.
     */
    fun keepsNoRecoveryKey(): Boolean = vault.locked {
        when (val stored = vault.look(KeysetName.RECOVERY)) {
            is Stored.Missing -> true
            is Stored.KeyGone, is Stored.Damaged -> true
            is Stored.NeedsPrompt -> isOfNoUse(stored)
            else -> false
        }
    }

    /**
     * True if this app keeps another recovery key than its own, as a prompt
     * of this run found out. Other apps and old backups may need its words,
     * so a screen offers to show them ([beginShowRecoveryKey]). Until the
     * user saw them ([otherKeyWasShown]), nothing may take the place of
     * that key, and [keepsNoRecoveryKey] stays false.
     */
    fun keepsOtherKey(): Boolean = vault.locked {
        val stored = vault.look(KeysetName.RECOVERY)
        stored is Stored.NeedsPrompt && !vault.isDamagedBehindPrompt(KeysetName.RECOVERY, stored) && vault.otherKey != null
    }

    /**
     * True if the app can do without the kept copy [stored], and another
     * may take its place: two prompts of this run found it damaged, or the
     * user saw the words of a recovery key that is not this app's
     * ([otherKeyWasShown]).
     */
    private fun isOfNoUse(stored: Stored.NeedsPrompt): Boolean =
        vault.isDamagedBehindPrompt(KeysetName.RECOVERY, stored) || vault.otherKeyWasShown

    /**
     * Starts keeping [recoveryKey] on the phone: makes a Recovery guard,
     * which needs the system prompt for every use, and returns the step to
     * show the prompt for. `finish()` stores the key.
     *
     * The app must have its keys from this recovery key already
     * ([storeDerivedKeys]): it is the current recovery key of the stored
     * `record`. Otherwise this throws [IllegalArgumentException].
     *
     * A kept recovery key that is damaged, or that the user saw to be
     * another one, is replaced: `finish()` copies its file to the set-aside
     * folder first. Two reads must find a file damaged, or its hardware key
     * gone. One wrong read never costs a kept key.
     *
     * Returns null if there is nothing to do: the phone has no screen
     * lock, so the key cannot be kept, or this app keeps it already. If
     * the user cancels the prompt, the key is not kept and everything else
     * still works.
     */
    fun beginKeepRecoveryKey(recoveryKey: RecoveryKey): PromptStep<Unit>? = vault.locked {
        if (!vault.hardware.hasScreenLock()) return@locked null
        val recovery = RecoveryKeyDeriver.recoveryKeyset(listOf(recoveryKey), recoveryKey)
        require(givesOwnRecord(judged(KeysetName.RECORD), recovery)) { "The app has no keys from this recovery key" }
        val stored = judgedTwice(KeysetName.RECOVERY)
        val replacing = stored is Stored.Damaged || (stored is Stored.NeedsPrompt && isOfNoUse(stored))
        if (stored is Stored.NeedsPrompt && !replacing) return@locked null
        val judgedBlob = when {
            !replacing -> null
            stored is Stored.NeedsPrompt -> stored.blob
            else -> damagedBlobOf(KeysetName.RECOVERY)
        }
        val oldGuard = (stored as? Stored.NeedsPrompt)?.key
        val guard = vault.newKey(HardwareKeyKind.RECOVERY_GUARD)
        val cipher = try {
            PromptCipher(vault.startCipher(guard, null), encrypts = true)
        } catch (failed: HardwareKeyFailure) {
            vault.deleteIfUnnamed(guard)
            throw failed
        }
        PromptStep(
            cryptoObject = cipher.cryptoObject,
            onFinish = {
                vault.locked {
                    if (replacing) {
                        check(vault.storedBlob(KeysetName.RECOVERY) contentEquals judgedBlob) {
                            "The recovery keyset was changed"
                        }
                        vault.setAside(KeysetName.RECOVERY)
                    }
                    vault.storeWithPrompt(KeysetName.RECOVERY, recovery, guard, cipher)
                    if (oldGuard != null) vault.deleteIfUnnamed(oldGuard)
                }
            },
            onCancel = { vault.locked { vault.deleteIfUnnamed(guard) } },
        )
    }

    /**
     * The bytes of the file of [name], whose first bytes were damaged a
     * moment ago. Throws [BlobException] if a second read says otherwise:
     * one read that went wrong must not cost a good file.
     */
    private fun damagedBlobOf(name: KeysetName): ByteArray {
        val blob = vault.blobIfReadable(name)
        val isDamaged = blob != null && try {
            WrappedKeyset.keyOf(blob, name)
            false
        } catch (_: BlobException) {
            true
        }
        return blob.takeIf { isDamaged } ?: throw BlobException(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW)
    }

    /**
     * Starts showing the kept recovery key again: one prompt, one showing.
     * `finish()` returns the key. Drop it when the screen closes. It can be
     * another recovery key than this app's: say so beside the words
     * ([isOfAnotherKey]). Throws [BlobException] if this app does not keep
     * the key, or its Recovery guard is gone because the screen lock was
     * removed, or the kept key is damaged: `finish()` says that only the
     * second time in a row, and first that the key is not here now. A
     * damaged kept key is replaced by entering the words and keeping them
     * again.
     */
    fun beginShowRecoveryKey(): PromptStep<RecoveryKey> = vault.locked { beginOpenKept { RecoveryKeyDeriver.recoveryKeys(it).first() } }

    /**
     * As [beginShowRecoveryKey], for a check of the words, here or for
     * another app: `finish()` gives only this app's own recovery key. If the
     * kept one is another, it throws [BlobException] "needs another recovery
     * key".
     */
    fun beginReadOwnRecoveryKey(): PromptStep<RecoveryKey> = vault.locked {
        beginOpenKept { RecoveryKeyDeriver.recoveryKeys(requireOwn(it)).first() }
    }

    /** One prompt of the Recovery guard for the kept `recovery` keyset. `finish()` gives what [use] makes of it, locked. */
    private fun <T> beginOpenKept(use: (KeysetHandle) -> T): PromptStep<T> {
        val stored = keptRecoveryKeyset()
        val cipher = PromptCipher(vault.startCipher(stored.key, WrappedKeyset.iv(stored.blob)), encrypts = false)
        return PromptStep(
            cryptoObject = cipher.cryptoObject,
            onFinish = { vault.locked { use(vault.openWithPrompt(KeysetName.RECOVERY, stored, cipher)) } },
            onCancel = {},
        )
    }

    /**
     * True if something that is stored shows that the app has its keys from
     * another recovery key than [kept], which [beginShowRecoveryKey] gave.
     * An older file can have stayed behind when the app got a new recovery
     * key. The screen shows the words all the same, because an old backup
     * may need them, and says that they are not this app's. False also
     * while nobody can tell.
     */
    fun isOfAnotherKey(kept: RecoveryKey): Boolean = vault.locked {
        try {
            differsFromOwn(RecoveryKeyDeriver.recoveryKeyset(listOf(kept), kept))
        } catch (_: BlobException) {
            false
        }
    }

    /**
     * The user saw the words of [kept], and that they are not this app's
     * ([isOfAnotherKey]). From now on in this run the app counts as one
     * that does not keep its recovery key. So it offers to keep its own,
     * and [beginKeepRecoveryKey] then replaces the other. Never call it
     * before the words showed: they can be the only copy.
     */
    fun otherKeyWasShown(kept: RecoveryKey) = vault.locked {
        if (isOfAnotherKey(kept)) vault.markOtherKey(kept.keyId, wordsShown = true)
    }

    /**
     * Whether [recovery] is another recovery key than the one the app has
     * its keys from. `record` says so, or while it does not open `backup`,
     * or else the note of the recovery key, as for words that are entered
     * ([storeDerivedKeys]). If the app has none of the three, nothing shows
     * another one, and the kept key can bring everything back. Throws
     * [BlobException] while one that is asked cannot be judged. A key that
     * is proven to be the app's own no longer counts as another one
     * ([keepsOtherKey]).
     */
    private fun differsFromOwn(recovery: KeysetHandle): Boolean {
        val isOwn = isProvenOwn(RecoveryKeyDeriver.derive(recovery, vault.app))
        if (isOwn == true) vault.keptKeyIsOwnNow(KeysetCodec.primaryId(recovery))
        return isOwn == false
    }

    /** What is stored says whether the app has its keys from the recovery key of [derived], or null if nothing is there that could. */
    private fun isProvenOwn(derived: DerivedKeysets): Boolean? {
        (judged(KeysetName.RECORD) as? Stored.Open)?.let { return KeysetCodec.holdsAll(it.keyset, derived.record) }
        (judged(KeysetName.BACKUP) as? Stored.Open)?.let { return KeysetCodec.holdsAll(it.keyset, derived.backup) }
        return vault.notedKeyId()?.let { it in KeysetCodec.keyIds(derived.record) }
    }

    /**
     * The kept keyset [recovery], if nothing shows that it is another
     * recovery key than this app's. Else throws [BlobException], and from
     * then on in this run the app says that it keeps another key
     * ([keepsOtherKey]).
     */
    private fun requireOwn(recovery: KeysetHandle): KeysetHandle {
        if (!differsFromOwn(recovery)) return recovery
        val keyId = KeysetCodec.primaryId(recovery)
        vault.markOtherKey(keyId, wordsShown = false)
        throw BlobException(BlobAnswer.NEEDS_ANOTHER_RECOVERY_KEY, keyId)
    }

    /**
     * Starts handing over keys to another app of the suite, the
     * [asker], from the recovery key this app keeps ("Setting up a second
     * app on the same phone" in crypto-design.md). One prompt of the
     * Recovery guard, one handover. `finish()` derives the asker's
     * `record`, `backup` and `file-key` keysets and drops the recovery key
     * at once. The screen code never sees it.
     *
     * The [asker] is the app that Android names as the caller, never a name
     * the caller gives. It must hold data keys and must not be this app;
     * otherwise this throws [IllegalArgumentException]. Throws
     * [BlobException] as [beginReadOwnRecoveryKey] does when this app does
     * not keep the key now, or keeps another one than its own.
     */
    fun beginHandOver(asker: AppName): PromptStep<HandedOverKeys> = vault.locked {
        requireAnotherDataApp(asker)
        beginOpenKept { HandedOverKeys(RecoveryKeyDeriver.derive(requireOwn(it), asker), wordsChecked = false) }
    }

    /**
     * Checks four of the recovery words for another app of the suite, the
     * [asker], before its app lock is turned on ("The app lock" in
     * crypto-design.md, rule 2), and hands over its keys marked as
     * checked. [kept] is this app's kept key, read with
     * [beginReadOwnRecoveryKey]. [answers] maps four positions, 1 to 24, to
     * the words the user typed.
     *
     * Returns null if [kept] is not the current recovery key of this app's
     * `record`, or a word does not match. Nothing is stored here. The
     * asker takes the keys as its proof only with
     * [checkWordsAtKeeper]. Throws as [beginHandOver] and [checkFourWords]
     * do.
     */
    fun handOverAfterWords(kept: RecoveryKey, answers: Map<Int, String>, asker: AppName): HandedOverKeys? =
        vault.locked {
            requireAnotherDataApp(asker)
            if (checkFourWords(kept, answers) == null) return@locked null
            val recovery = RecoveryKeyDeriver.recoveryKeyset(listOf(kept), kept)
            HandedOverKeys(RecoveryKeyDeriver.derive(recovery, asker), wordsChecked = true)
        }

    /**
     * The proof that the user gave this app's recovery words, when a keeper
     * checked four of them for this app ([handOverAfterWords]). [keys] are
     * what the keeper handed over. Their `record` must be the current one
     * of this app's stored `record`, as for [checkAllWords].
     *
     * Returns the proof that [AppLock.beginTurnOn] needs, or null: the
     * keeper did not check the words, or the keys are of another recovery
     * key. Nothing is stored. Throws [BlobException] if `record` cannot be
     * judged now or is damaged.
     */
    fun checkWordsAtKeeper(keys: HandedOverKeys): WordsProof? = vault.locked {
        if (!keys.wordsChecked) return@locked null
        val record = judged(KeysetName.RECORD)
        if (record is Stored.Damaged) throw BlobException(BlobAnswer.DAMAGED_OR_CHANGED)
        if (record is Stored.Open && KeysetCodec.holdsAll(record.keyset, keys.derived.record)) {
            WordsProof(KeysetCodec.primaryId(record.keyset))
        } else {
            null
        }
    }

    /**
     * True if this app has keys of the recovery key [keyId]: its `record`
     * keyset holds a key under that ID. A keeper signs a join only with
     * such a key, and says so before it shows anything when the Sync app
     * names another ([beginSignDevice]). Throws [BlobException] if
     * `record` cannot be judged now or is damaged.
     */
    fun hasKeysOf(keyId: KeyId): Boolean = vault.locked {
        when (val record = judged(KeysetName.RECORD)) {
            is Stored.Open -> keyId in KeysetCodec.keyIds(record.keyset)
            is Stored.Damaged -> throw BlobException(BlobAnswer.DAMAGED_OR_CHANGED)
            else -> false
        }
    }

    /**
     * Starts signing that a device may join a sync server, for the Sync
     * app, from the recovery key this app keeps (the mode "Sign a device"
     * of crypto-design.md, "The handover format, version 2"). One prompt
     * of the Recovery guard, one signature. `finish()` makes the account
     * key of the recovery key that [request] names, or else of the current
     * key of this app's `record`, the one its screen names. It signs the
     * join statement with the time [clock] gives at that moment, derives
     * the name key, and drops the recovery key and the account key at once.
     * The screen code never sees either.
     *
     * Throws [BlobException] as [beginShowRecoveryKey] does when this app
     * does not keep the key now. `finish()` throws [BlobException] "needs
     * another recovery key" if the kept keys do not hold that key: check
     * with [hasKeysOf] first. It throws "needs keys this app does not have
     * now" if `record` cannot be read now.
     */
    fun beginSignDevice(request: DeviceJoinRequest, clock: () -> Long = System::currentTimeMillis): PromptStep<SignedJoin> =
        vault.locked {
            check(vault.app.holdsDataKeys) { "Only a data app signs a join" }
            beginOpenKept { recovery ->
                val wanted = request.keyId ?: currentRecordKeyId()
                val signer = RecoveryKeyDeriver.recoveryKeys(recovery).firstOrNull { it.keyId == wanted }
                    ?: throw BlobException(BlobAnswer.NEEDS_ANOTHER_RECOVERY_KEY, KeysetCodec.primaryId(requireOwn(recovery)))
                SignedJoin.sign(signer, request, clock())
            }
        }

    /**
     * Signs that a device may join a sync server, for the Sync app, with
     * all 24 words that the user just entered, in an app that does not
     * keep the recovery key (crypto-design.md, "The handover format,
     * version 2", the words in an app that is not a keeper). Only the
     * words of this app's own keys are taken: [entered] must be the
     * recovery key that [request] names, or this app's current one, and
     * this app's `record` must hold the key it derives.
     *
     * Returns the signed statement, with the time [clock] gives, or null
     * for words of another recovery key. Nothing is stored. Throws
     * [BlobException] if `record` cannot be judged now or is damaged.
     */
    fun signDeviceWithWords(
        entered: RecoveryKey,
        request: DeviceJoinRequest,
        clock: () -> Long = System::currentTimeMillis,
    ): SignedJoin? = vault.locked {
        check(vault.app.holdsDataKeys) { "Only a data app signs a join" }
        val record = when (val stored = judged(KeysetName.RECORD)) {
            is Stored.Open -> stored.keyset
            is Stored.Damaged -> throw BlobException(BlobAnswer.DAMAGED_OR_CHANGED)
            else -> return@locked null
        }
        val wanted = request.keyId ?: KeysetCodec.primaryId(record)
        val derived = RecoveryKeyDeriver.derive(RecoveryKeyDeriver.recoveryKeyset(listOf(entered), entered), vault.app).record
        val own = entered.keyId == wanted && (0 until record.size()).any { index ->
            record.getAt(index).id == entered.keyId.value && record.getAt(index).key.equalsKey(derived.primary.key)
        }
        if (own) SignedJoin.sign(entered, request, clock()) else null
    }

    private fun requireAnotherDataApp(asker: AppName) {
        require(asker.holdsDataKeys && asker != vault.app) { "Keys are handed over only to another data app" }
    }

    /**
     * The key ID of the current key of this app's `record`: the key whose
     * short name a keeper's screen shows when it signs a join. Throws
     * [BlobException] "damaged or changed" for a damaged file, and "needs
     * keys this app does not have now" when it cannot be read now or there
     * is none.
     */
    private fun currentRecordKeyId(): KeyId = when (val record = judged(KeysetName.RECORD)) {
        is Stored.Open -> KeysetCodec.primaryId(record.keyset)
        is Stored.Damaged -> throw BlobException(BlobAnswer.DAMAGED_OR_CHANGED)
        else -> throw BlobException(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW)
    }

    /** The kept `recovery` keyset, behind its Recovery guard. Throws as [beginShowRecoveryKey] does. */
    private fun keptRecoveryKeyset(): Stored.NeedsPrompt = when (val looked = judged(KeysetName.RECOVERY)) {
        is Stored.NeedsPrompt -> looked
        is Stored.Damaged -> throw BlobException(BlobAnswer.DAMAGED_OR_CHANGED)
        else -> throw BlobException(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW)
    }

    /**
     * Checks four of the recovery words before the app lock is turned on,
     * in an app that keeps the recovery key ("The app lock" in
     * crypto-design.md, rule 2). [kept] is the kept key, read with
     * [beginReadOwnRecoveryKey]. [answers] maps four positions, 1 to 24, to
     * the words the user typed.
     *
     * Returns the proof that [AppLock.beginTurnOn] needs if [kept] is the
     * current recovery key of this app's `record` and every word matches.
     * Returns null if not. Nothing is stored, and no key leaves memory.
     * Throws [BlobException] if `record` cannot be judged now or is
     * damaged.
     */
    fun checkFourWords(kept: RecoveryKey, answers: Map<Int, String>): WordsProof? = vault.locked {
        require(answers.size == WORDS_TO_CHECK && answers.keys.all { it in 1..Bip39.WORD_COUNT }) {
            "Four words at positions 1 to 24 are checked"
        }
        if (isOwnRecoveryKey(kept) && kept.hasWordsAt(answers)) WordsProof(kept.keyId) else null
    }

    /**
     * Checks all 24 recovery words before the app lock is turned on, in an
     * app that does not keep the recovery key ("The app lock" in
     * crypto-design.md, rule 2). Words that give this app's own `record`
     * key are the proof: [entered] must be the current recovery key of the
     * stored `record`.
     *
     * Returns the proof that [AppLock.beginTurnOn] needs, or null. Nothing
     * is stored: the key is not kept here. Keeping stays the user's own
     * choice. No key leaves memory. Throws [BlobException] if `record`
     * cannot be judged now or is damaged.
     */
    fun checkAllWords(entered: RecoveryKey): WordsProof? = vault.locked {
        if (isOwnRecoveryKey(entered)) WordsProof(entered.keyId) else null
    }

    /** True if [key] is the current recovery key of this app's stored `record`. */
    private fun isOwnRecoveryKey(key: RecoveryKey): Boolean {
        val record = judged(KeysetName.RECORD)
        if (record is Stored.Damaged) throw BlobException(BlobAnswer.DAMAGED_OR_CHANGED)
        return givesOwnRecord(record, RecoveryKeyDeriver.recoveryKeyset(listOf(key), key))
    }

    /** True if [record] opens and holds the `record` keyset that [recovery] derives, with the same primary. */
    private fun givesOwnRecord(record: Stored, recovery: KeysetHandle): Boolean =
        record is Stored.Open && KeysetCodec.holdsAll(record.keyset, RecoveryKeyDeriver.derive(recovery, vault.app).record)

    /**
     * True while file keys are still sealed by the random key the app had
     * before its recovery key. Until every row is sealed again
     * ([FileCrypto.sealAgain]) and [finishFileKeyMove] is called, the app
     * makes no backup, sends no file records to sync and cannot turn the
     * app lock on.
     */
    fun fileKeyMoveIsPending(): Boolean = vault.locked { vault.hasFileKeyOld() }

    /**
     * Deletes the old random file-key keyset. Call it only when no row is
     * left whose file key it sealed: after this, the app can never open
     * such a file key again. Only in an app that has its keys from a
     * recovery key; otherwise this throws [IllegalStateException]. A
     * damaged old keyset is copied to the set-aside folder first. An old
     * keyset that Android cannot look at now stays, and this throws
     * [BlobException]: it is removed once Android can look at it. The same
     * answer comes while the `record` file cannot be read, and when the
     * old keyset cannot be removed now.
     *
     * With [keepOld], its keys first go into `file-key-kept`, where they
     * stay until [deleteKeptFileKeys]. An app says so while a damaged
     * database file is put aside: that file may hold rows that only the
     * old keys open, and nothing can seal them again. If the keys cannot
     * be kept now, the old keyset stays, and the move is still pending.
     * Keys that are only in memory are stored first, so that they are kept
     * too.
     */
    fun finishFileKeyMove(keepOld: Boolean) = vault.locked {
        check(vault.blobIfReadable(KeysetName.RECORD) != null) { "The app has no keys from a recovery key yet" }
        if (keepOld && !vault.repairFileKeysFromMemory()) throw BlobException(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW)
        // One look decides. A second read that failed would make a damaged file look like one to remove without a copy.
        when (val old = vault.look(KeysetName.FILE_KEY_OLD)) {
            is Stored.NotUsableNow -> throw BlobException(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW)
            is Stored.Damaged -> vault.setAside(KeysetName.FILE_KEY_OLD)
            is Stored.Open -> if (keepOld) keep(old)
            else -> Unit
        }
        vault.remove(KeysetName.FILE_KEY_OLD)
    }

    /**
     * Puts the keys of [old] into `file-key-kept`, which only ever gains
     * keys. A damaged one is copied aside first.
     *
     * A key that `file-key` holds is left out: `file-key-old` can hold it
     * after setups that stopped ([startOver]). `file-key-kept` never needs
     * the prompt of the app lock, so with that key it would open every
     * file of a locked app. `file-key` itself opens what the key sealed.
     * If `file-key` does not open now, nobody can tell which keys those
     * are: nothing is kept, and the move is still pending.
     */
    private fun keep(old: Stored.Open) {
        val current = judged(KeysetName.FILE_KEY) as? Stored.Open ?: throw BlobException(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW)
        val onlyOld = KeysetCodec.without(old.keyset, current.keyset) ?: return
        val kept = judged(KeysetName.FILE_KEY_KEPT)
        if (kept is Stored.Open) {
            check(!KeysetCodec.clashes(kept.keyset, onlyOld)) { "A key ID would stand for two keys" }
            KeysetCodec.union(kept.keyset, onlyOld)?.let { vault.wrapAndStore(KeysetName.FILE_KEY_KEPT, it, kept.key) }
            return
        }
        if (kept is Stored.Damaged) vault.setAside(KeysetName.FILE_KEY_KEPT)
        vault.wrapAndStore(KeysetName.FILE_KEY_KEPT, onlyOld, old.key)
    }

    /**
     * Deletes the keys that [finishFileKeyMove] kept for a damaged
     * database file. Call it only once no such file is put aside any more:
     * what only these keys open can then never be opened again. Without
     * such keys it does nothing. It needs no hardware key, and an unlocked
     * app stays unlocked. Throws [BlobException] if they cannot be deleted
     * now.
     */
    fun deleteKeptFileKeys() = vault.locked {
        if (!vault.isMissing(KeysetName.FILE_KEY_KEPT)) vault.remove(KeysetName.FILE_KEY_KEPT)
    }

    /**
     * Gives up the files whose keys no recovery words can bring back,
     * because the keyset that seals their keys is damaged or can never be
     * opened again ("A damaged keyset file" in crypto-design.md). Three
     * cases:
     *
     * - a damaged `file-key-old`;
     * - a `file-key-old` whose hardware key is gone, once `record`,
     *   `backup` and `file-key` open: the words come first, if they can
     *   still bring something back;
     * - a damaged `file-key` while the app has no `record`: a random key
     *   of an app with no recovery key yet, or the key of an unfinished
     *   setup.
     *
     * Each such file is copied to the set-aside folder, never deleted, and
     * removed from the keyset folder. The files its keys sealed can then
     * never be opened, on any device. Backup, sync of file records and the
     * app lock work again. A keyset that is still in memory is not given
     * up: the files it sealed still open. It is stored again first
     * ([KeyVault.repairFileKeysFromMemory]), and then nothing may be left to
     * give up.
     *
     * Throws [IllegalStateException] if no case holds: a keyset that still
     * opens is never given up, also not after one wrong read. Throws [BlobException] if a file cannot be
     * copied or removed now.
     */
    fun giveUpDamagedFileKeys() = vault.locked {
        vault.repairFileKeysFromMemory()
        val names = fileKeysToGiveUp()
        check(names.isNotEmpty()) { "No file keys to give up" }
        names.forEach { name ->
            vault.setAside(name)
            vault.remove(name)
        }
    }

    /** The file-key keysets that [giveUpDamagedFileKeys] would give up now. */
    internal fun fileKeysToGiveUp(): List<KeysetName> = buildList {
        if (!vault.holdsFileKeyOld() && fileKeyOldNeverOpens()) add(KeysetName.FILE_KEY_OLD)
        // Only Android's certain answer says there is no record: a derived file-key is repaired with the words, never given up.
        if (vault.isMissing(KeysetName.RECORD) && vault.fileKeyInMemory() == null && lookTwice(KeysetName.FILE_KEY) is Stored.Damaged) {
            add(KeysetName.FILE_KEY)
        }
    }

    /**
     * True if nothing can open the stored `file-key-old` any more. One
     * whose hardware key is gone counts only once the app has its other
     * keys: until then the words come first.
     */
    private fun fileKeyOldNeverOpens(): Boolean = when (lookTwice(KeysetName.FILE_KEY_OLD)) {
        is Stored.Damaged -> true
        is Stored.KeyGone -> looksOfDerived().values.all { it is Stored.Open }
        else -> false
    }

    /**
     * True if no recovery key can be stored before the damaged `file-key`
     * is given up: the app has no `record`, and nothing that could prove
     * any words ([wordsCouldBeProven]). False while nobody can say whether
     * its `backup` opens.
     */
    internal fun damagedFileKeyStopsEveryKey(): Boolean {
        if (KeysetName.FILE_KEY !in fileKeysToGiveUp()) return false
        val looks = looksOfDerived()
        return looks[KeysetName.BACKUP] !is Stored.NotUsableNow && !wordsCouldBeProven(looks)
    }
}
