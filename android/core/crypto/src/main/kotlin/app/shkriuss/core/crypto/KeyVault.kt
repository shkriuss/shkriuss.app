package app.shkriuss.core.crypto

import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.subtle.Random
import java.io.IOException
import java.util.concurrent.locks.ReentrantLock
import javax.crypto.Cipher
import kotlin.concurrent.withLock

/** What is stored for one keyset, and whether it can be opened now. */
internal sealed class Stored {
    /** No file. */
    object Missing : Stored()

    /** Opened with a hardware key that needs no prompt. */
    class Open(val keyset: KeysetHandle, val key: HardwareKeyRef) : Stored()

    /** Wrapped by a key that needs the system prompt, and that key exists. */
    class NeedsPrompt(val key: HardwareKeyRef, val blob: ByteArray) : Stored()

    /** Its hardware key is gone. Only then may the file be written over. */
    class KeyGone(val key: HardwareKeyRef) : Stored()

    /** It cannot be opened now, and nobody can say more: [KeyNotUsable] or [Unreadable]. Nothing is lost. */
    sealed class NotUsableNow : Stored()

    /** Its hardware key cannot be used or asked about now. */
    object KeyNotUsable : NotUsableNow()

    /**
     * Android cannot read its file now, or cannot say whether it is there.
     * That can pass in a moment. Where the storage is broken it never does.
     */
    object Unreadable : NotUsableNow()

    /** The file is damaged or changed, or holds what may not be there. */
    object Damaged : Stored()
}

/** The keysets that open wrapped file keys: `file-key`, and `file-key-old` while a move is not finished. */
internal class FileKeysets(val current: KeysetHandle, val old: KeysetHandle?)

/**
 * The keysets of one app and the hardware keys that wrap them. It keeps
 * the rules for making, replacing and losing a hardware key
 * (crypto-design.md), so that a mistake or a stop in the middle never
 * destroys a keyset that could be the only way to a user's files:
 *
 * 1. A hardware key is gone only if its exact alias is "not found", or
 *    Android says it is permanently invalidated. Every other failure is
 *    "not usable now": nothing is deleted and nothing is made again.
 * 2. A keyset file that cannot be opened is never written over, unless
 *    its hardware key is gone, or proven recovery words make the same
 *    keyset again ([KeySetup.storeDerivedKeys]).
 * 3. A new hardware key gets a number above every number in use, and is
 *    never made under an alias that exists.
 * 4. Everything here runs one step at a time under one lock. A prompt
 *    that waits for the user does not hold it.
 *
 * An app builds one vault. The functions without "locked" in their
 * comment must be called inside [locked].
 */
internal class KeyVault(val app: AppName, private val store: KeysetStore, val hardware: HardwareKeys) {
    private val lock = ReentrantLock()

    /**
     * Keys whose cipher Android refused as permanently invalidated, at its
     * start or at its finish, in this run (rule 1). Their alias may still
     * exist, but they are gone.
     * Only memory holds this: in a new run the first prompt finds it again.
     */
    private val invalidated = mutableSetOf<HardwareKeyRef>()
    private var record: KeysetHandle? = null
    private var fileKey: KeysetHandle? = null
    private var fileKeyOld: KeysetHandle? = null

    /**
     * True if [fileKey] came into memory through the system prompt: the app
     * lock is on. A damaged file does not always say that any more. It means
     * nothing while [fileKey] is not in memory.
     */
    private var fileKeyNeedsPrompt = false

    /**
     * Files behind a key that needs the prompt that this run of the app
     * could not open: the prompt succeeded, and the Keystore or Tink
     * refused the bytes. `look()` cannot see this without a prompt. Only
     * memory holds it. It goes when the file opens, or is replaced or
     * removed.
     */
    private val refusedBehindPrompt = mutableMapOf<KeysetName, RefusedFile>()

    /**
     * The key ID of the kept recovery key, once this run of the app opened
     * it and it was another one than the app has its keys from. Only memory
     * holds it. It goes when the file is replaced or removed, or when the
     * app has its keys from that recovery key ([keptKeyIsOwnNow]).
     */
    var otherKey: KeyId? = null
        private set

    /** True once the user saw the words of [otherKey] ([KeySetup.otherKeyWasShown]). */
    var otherKeyWasShown = false
        private set

    /**
     * Runs [action] alone, after the provider check. A hardware key that
     * is gone or not usable now becomes the answer "needs keys this app
     * does not have now", a refused blob "damaged or changed".
     */
    fun <T> locked(action: () -> T): T {
        TinkSetup.ready()
        return lock.withLock {
            try {
                action()
            } catch (_: HardwareBlobRefused) {
                throw BlobException(BlobAnswer.DAMAGED_OR_CHANGED)
            } catch (_: HardwareKeyFailure) {
                throw BlobException(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW)
            }
        }
    }

    /** Whether a file is stored for [name]. */
    fun isStored(name: KeysetName): Boolean = store.read(name) != null

    /** True only if Android says for certain that no file of [name] is there. */
    fun isMissing(name: KeysetName): Boolean = store.isMissing(name)

    /**
     * The stored bytes of [name] from one read, or null if Android says
     * for certain that there is no file. Throws [BlobException] if the
     * file may be there but Android cannot read it now. A decision that a
     * second read could turn the other way reads through this: a read
     * that failed must not make a file look missing.
     */
    fun blobIfReadable(name: KeysetName): ByteArray? =
        store.read(name) ?: if (store.isMissing(name)) null else throw BlobException(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW)

    /** True only if Android says for certain that a file of [name] is there, whether it can be read or not. */
    fun isThere(name: KeysetName): Boolean = store.isThere(name)

    /** The stored bytes of [name], or null. */
    fun storedBlob(name: KeysetName): ByteArray? = store.read(name)

    /**
     * The key ID of the recovery key that this app got its keys from last,
     * as the app wrote it down in a small file of its own, the note of the
     * recovery key ("The note of the recovery key" in crypto-design.md).
     * It is not secret and opens nothing. It says two things when `record`
     * is gone: that the app had a recovery key, and which one.
     *
     * Null if there is no note, or if it is damaged. Throws [BlobException]
     * if it may be there but Android cannot read it now.
     */
    fun notedKeyId(): KeyId? {
        val bytes = store.readNote() ?: if (isNoteMissing()) return null else throw BlobException(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW)
        return if (bytes.size == NOTE_BYTES) KeyId.fromBytes(bytes) else null
    }

    /** True only if Android says for certain that there is no note of the recovery key. */
    fun isNoteMissing(): Boolean = store.isNoteMissing()

    /**
     * Writes [keyId] down as the recovery key of this app, if the note does
     * not say so already. Call it just before `record` is stored from that
     * key: a stop between the two leaves a setup that the same words
     * finish. A note that Android cannot read is written over: the app
     * knows its recovery key without it then. Throws [BlobException] if the
     * note cannot be written now.
     */
    fun noteKeyId(keyId: KeyId) {
        val noted = try {
            notedKeyId()
        } catch (_: BlobException) {
            null
        }
        if (noted != keyId) store.replaceNote(keyId.toBytes())
    }

    /**
     * True if the app has no `record`, but something shows that it has, or
     * had, a recovery key: a setup stopped half way, or key files went
     * missing. Then only the same words finish the setup, or
     * [KeySetup.startOver] begins again, and a new key made as in a new app
     * could close files for good.
     *
     * What shows it: the note of the recovery key, a kept recovery key, a
     * `file-key-kept`, a `file-key` under the Lock key, a `backup` or a
     * `file-key-old`. No app that never had a recovery key has one of
     * them. A `file-key` alone shows nothing: it can be the random one.
     *
     * "No `record`" is Android's certain answer. For the others a file that
     * may be there is enough: the app then asks for the words. Throws
     * [BlobException] if only a `backup` or a `file-key-old` could show it
     * and Android cannot read that now: then nobody can tell.
     */
    fun setupIsUnfinished(): Boolean = isMissing(KeysetName.RECORD) && hadRecoveryKey()

    /**
     * For an app that Android just said has no `record`: true if something
     * shows that it has, or had, a recovery key, as [setupIsUnfinished]
     * lists it. A caller that knows about `record` already asks this. A
     * second look at `record` could fail and turn the answer around.
     */
    fun hadRecoveryKey(): Boolean =
        !isNoteMissing() || !isMissing(KeysetName.RECOVERY) || !isMissing(KeysetName.FILE_KEY_KEPT) ||
            namedKeyOrNull(KeysetName.FILE_KEY)?.kind == HardwareKeyKind.LOCK ||
            blobIfReadable(KeysetName.BACKUP) != null || blobIfReadable(KeysetName.FILE_KEY_OLD) != null

    /**
     * True if two prompts in a row could not open [stored], the file of
     * [name]. A single refusal can come from one wrong read or one wrong
     * answer of the Keystore, and the user can lose a good key by what
     * follows from "damaged". So the first one only asks to try again.
     */
    fun isDamagedBehindPrompt(name: KeysetName, stored: Stored.NeedsPrompt): Boolean = refusalsOf(name, stored) >= REFUSALS_OF_A_DAMAGED_FILE

    private fun refusalsOf(name: KeysetName, stored: Stored.NeedsPrompt): Int =
        refusedBehindPrompt[name]?.takeIf { it.blob.contentEquals(stored.blob) }?.times ?: 0

    /** Counts that a prompt could not open [stored]. True if that makes the file count as damaged. */
    private fun countRefusal(name: KeysetName, stored: Stored.NeedsPrompt): Boolean {
        refusedBehindPrompt[name] = RefusedFile(stored.blob, refusalsOf(name, stored) + 1)
        return isDamagedBehindPrompt(name, stored)
    }

    /**
     * From now on in this run, the kept recovery key counts as another one
     * than this app's: its key ID is [keyId]. [wordsShown] says whether the
     * user saw its words. What was shown once stays so.
     */
    fun markOtherKey(keyId: KeyId, wordsShown: Boolean) {
        otherKeyWasShown = wordsShown || (otherKeyWasShown && otherKey == keyId)
        otherKey = keyId
    }

    /** The app has its keys from [keyId] now. If the kept recovery key is that one, it is the app's own again. */
    fun keptKeyIsOwnNow(keyId: KeyId) {
        if (otherKey == keyId) forgetOtherKey()
    }

    private fun forgetOtherKey() {
        otherKey = null
        otherKeyWasShown = false
    }

    /** The file of [name] is another one now, or gone: what a prompt found out about the old one says nothing any more. */
    private fun forgetMarks(name: KeysetName) {
        refusedBehindPrompt -= name
        if (name == KeysetName.RECOVERY) forgetOtherKey()
    }

    /** The hardware key the stored file of [name] names, or null if there is no file. Throws [BlobException]. */
    fun namedKey(name: KeysetName): HardwareKeyRef? = store.read(name)?.let { WrappedKeyset.keyOf(it, name) }

    /** As [namedKey], but null also for a file whose first bytes cannot be read. */
    fun namedKeyOrNull(name: KeysetName): HardwareKeyRef? = try {
        namedKey(name)
    } catch (_: BlobException) {
        null
    }

    /**
     * As [namedKeyOrNull], from one read through [blobIfReadable]: throws
     * [BlobException] if the file may be there but Android cannot read it
     * now, because then it may name any key.
     */
    fun namedKeyIfReadable(name: KeysetName): HardwareKeyRef? = blobIfReadable(name)?.let { blob ->
        try {
            WrappedKeyset.keyOf(blob, name)
        } catch (_: BlobException) {
            null
        }
    }

    /** Reads the stored keyset [name] as far as that is possible without a prompt. */
    fun look(name: KeysetName): Stored {
        // A file that Android cannot look at may be there. Only Android's certain answer makes it missing, so that
        // nothing is written over it ("Rules for making, replacing and losing a hardware key").
        val blob = store.read(name) ?: return if (store.isMissing(name)) Stored.Missing else Stored.Unreadable
        val key = try {
            WrappedKeyset.keyOf(blob, name)
        } catch (_: BlobException) {
            return Stored.Damaged
        }
        try {
            if (key in invalidated || !hardware.exists(key)) return Stored.KeyGone(key)
            if (key.kind.needsPrompt) return Stored.NeedsPrompt(key, blob)
            val plain = hardware.decrypt(key, WrappedKeyset.afterPrefix(blob), AssociatedData.forKeyset(key, name))
            try {
                return Stored.Open(KeysetCodec.parse(plain, name.type), key)
            } finally {
                plain.fill(0)
            }
        } catch (_: HardwareKeyGone) {
            return Stored.KeyGone(key)
        } catch (_: HardwareKeyNotUsable) {
            return Stored.KeyNotUsable
        } catch (_: HardwareBlobRefused) {
            return Stored.Damaged
        } catch (_: BlobException) {
            return Stored.Damaged
        }
    }

    /**
     * Wraps [keyset] with the hardware key [key], which needs no prompt,
     * opens the new blob again to check it, and only then replaces the
     * file of [name].
     */
    fun wrapAndStore(name: KeysetName, keyset: KeysetHandle, key: HardwareKeyRef) =
        replaceFile(name, keyset, wrappedAndChecked(name, keyset, key))

    /** The file of [name] that holds [keyset] wrapped with [key], which needs no prompt. It was opened again to check it. */
    private fun wrappedAndChecked(name: KeysetName, keyset: KeysetHandle, key: HardwareKeyRef): ByteArray {
        check(!key.kind.needsPrompt && key.kind.mayWrap(name))
        val plain = KeysetCodec.serialize(keyset)
        try {
            val associatedData = AssociatedData.forKeyset(key, name)
            val wrapped = hardware.encrypt(key, plain, associatedData)
            val again = hardware.decrypt(key, wrapped, associatedData)
            val same = again.contentEquals(plain)
            again.fill(0)
            if (!same) throw BlobException(BlobAnswer.DAMAGED_OR_CHANGED)
            return WrappedKeyset.prefix(key) + wrapped
        } finally {
            plain.fill(0)
        }
    }

    /**
     * Wraps [keyset] with the started [cipher] of [key], a key that needs
     * the prompt, and replaces the file of [name]. Call it only after the
     * prompt succeeded. The new blob cannot be opened again to check it:
     * that would need a second prompt.
     */
    fun storeWithPrompt(name: KeysetName, keyset: KeysetHandle, key: HardwareKeyRef, cipher: PromptCipher) {
        check(key.kind.needsPrompt && key.kind.mayWrap(name))
        val plain = KeysetCodec.serialize(keyset)
        try {
            val wrapped = cipher.finish(plain, AssociatedData.forKeyset(key, name))
            replaceFile(name, keyset, WrappedKeyset.prefix(key) + wrapped)
        } finally {
            plain.fill(0)
        }
    }

    /**
     * Opens what [stored] holds with the started [cipher], after the prompt
     * succeeded. If the Keystore refuses the blob, or what it opens is not
     * a keyset, this says "damaged" only the second time in a row
     * ([isDamagedBehindPrompt]). The first time it says that the keys are
     * not here now, so that the user tries again. If Android says the key
     * is permanently invalidated, the key is gone from then on ([isGone]).
     */
    fun openWithPrompt(name: KeysetName, stored: Stored.NeedsPrompt, cipher: PromptCipher): KeysetHandle {
        val plain = try {
            cipher.finish(WrappedKeyset.afterIv(stored.blob), AssociatedData.forKeyset(stored.key, name))
        } catch (refused: HardwareBlobRefused) {
            throw if (countRefusal(name, stored)) refused else HardwareKeyNotUsable()
        } catch (gone: HardwareKeyGone) {
            // The cipher said that its key is permanently invalidated when it finished: gone from then on, as at its start.
            invalidated += stored.key
            throw gone
        }
        try {
            return KeysetCodec.parse(plain, name.type).also { refusedBehindPrompt -= name }
        } catch (damaged: BlobException) {
            throw if (countRefusal(name, stored)) damaged else HardwareKeyNotUsable()
        } finally {
            plain.fill(0)
        }
    }

    /**
     * Removes the file of [name]. Throws [BlobException] if it is not sure
     * that the file is gone.
     *
     * The keysets in memory are dropped then too: the file may be gone all
     * the same. A `file-key` kept in memory would go on sealing the keys of
     * new files, and after the next start nothing could open them.
     */
    fun remove(name: KeysetName) {
        try {
            store.delete(name)
            forgetMarks(name)
        } finally {
            dropAfterChangeOf(name)
        }
    }

    /** Copies the file of [name] to the set-aside folder. The file itself stays. */
    fun setAside(name: KeysetName) = store.setAside(name)

    /**
     * Replaces the file of [name] with [blob], which holds [keyset]. The
     * marks go with the old file, and the keysets in memory are dropped.
     *
     * They are dropped too when it fails: the new file may be there all the
     * same. Only a `file-key` in memory that is the very keyset of [blob]
     * stays then, because it fits the old file and the new one, and can be
     * the only one left: the one that [keepFileKeysInMemory] stores.
     */
    private fun replaceFile(name: KeysetName, keyset: KeysetHandle, blob: ByteArray) {
        try {
            store.replace(name, blob)
        } catch (failed: IOException) {
            if (!isStoredOnASecondTry(name, blob)) {
                // The new file is there all the same: the damaged one is gone.
                if (blob.contentEquals(store.read(name))) forgetMarks(name)
                if (name != KeysetName.FILE_KEY || fileKey?.equalsKeyset(keyset) != true) dropAfterChangeOf(name)
                throw failed
            }
        }
        forgetMarks(name)
        dropAfterChangeOf(name)
    }

    /**
     * A write can fail at its very last step, with [blob] in place as the
     * file of [name] already, and nobody can say whether it survives a
     * power loss. If storage failed only for a moment, writing the same
     * file once more settles that. Then the caller finishes its steps, such
     * as deleting the old hardware key. Any other failure is no case for a
     * second try: the old file is still there.
     */
    private fun isStoredOnASecondTry(name: KeysetName, blob: ByteArray): Boolean {
        if (!blob.contentEquals(store.read(name))) return false
        return try {
            store.replace(name, blob)
            true
        } catch (_: IOException) {
            false
        }
    }

    /**
     * After any change to a keyset file: every keyset in memory is
     * dropped, so that the next use reads the files again. A keyset kept
     * from before a change that failed half way would seal with the wrong
     * key. But `file-key-kept` is never in memory and seals nothing: it
     * drops nothing, so that an unlocked app stays unlocked when it goes.
     * Nor does the change of one file drop another keyset that is, or may
     * be, only in memory: [keepFileKeysInMemory] stores it at the next use.
     */
    private fun dropAfterChangeOf(name: KeysetName) {
        if (name == KeysetName.FILE_KEY_KEPT) return
        val current = fileKey?.takeIf { name != KeysetName.FILE_KEY && mayBeOnlyInMemory(KeysetName.FILE_KEY) }
        val old = fileKeyOld?.takeIf { name != KeysetName.FILE_KEY_OLD && mayBeOnlyInMemory(KeysetName.FILE_KEY_OLD) }
        forgetAll()
        fileKey = current
        fileKeyOld = old
    }

    /**
     * False only if the keyset [name] can be read again: its file opens, or
     * a prompt can open it. A damaged file, and one read that fails, must
     * not cost the only copy. To keep a keyset that is stored after all does
     * no harm: it is the very keyset of its file.
     */
    private fun mayBeOnlyInMemory(name: KeysetName): Boolean = when (look(name)) {
        is Stored.Open, is Stored.NeedsPrompt -> false
        else -> true
    }

    /**
     * Makes a new hardware key of [kind]. Its number is one above the
     * highest of that kind, counted over the aliases the Keystore lists
     * and the numbers the keyset files name. The list can be short when
     * the Keystore fails, so the exact alias is asked for before the key
     * is made: if a key is there, the next number is taken, and if the
     * Keystore cannot say, this stops and makes nothing. The number of a
     * key that was invalidated and then deleted can come back: the new
     * key under it is not invalidated. A keyset file that Android cannot
     * read now may name any number of a kind that may wrap it, so then
     * this throws [BlobException] and makes nothing (rule 4 of "Rules for
     * making, replacing and losing a hardware key"). A file that no key of
     * [kind] may wrap cannot name one, and stops nothing.
     *
     * [toReplace] are unreadable files that proven recovery words are about
     * to write over. They stop nothing. If one of them can be under a key
     * of [kind], the new number is more than [FREE_NUMBERS] higher, by a
     * step picked at random: the file may name a key that is gone, whose
     * number nobody can tell, also one that an earlier repair made this
     * way. If the file can be read again after a stop, it must not name the
     * new key.
     */
    fun newKey(kind: HardwareKeyKind, toReplace: Set<KeysetName> = emptySet()): HardwareKeyRef {
        val listed = hardware.aliases().mapNotNull { HardwareKeyRef.ofAlias(it) }
        val named = KeysetName.entries.filter { kind.mayWrap(it) }
            .mapNotNull { if (it in toReplace) namedKeyOrNull(it) else namedKeyIfReadable(it) }
        var number = (listed + named).filter { it.kind == kind }.maxOfOrNull { it.number }?.plus(1) ?: 1
        if (toReplace.any { kind.mayWrap(it) }) number += FREE_NUMBERS + Random.randInt(RANDOM_STEP)
        while (hardware.exists(HardwareKeyRef(kind, number))) number++
        val key = HardwareKeyRef(kind, number)
        hardware.make(key)
        invalidated -= key
        return key
    }

    /**
     * The key of [kind] that a keyset is wrapped with now: the one the
     * files name, with the highest number, if it still exists. Else a new
     * one ([newKey], also for [toReplace]).
     */
    fun keyFor(kind: HardwareKeyKind, toReplace: Set<KeysetName> = emptySet()): HardwareKeyRef {
        val named = KeysetName.entries.mapNotNull { namedKeyOrNull(it) }.filter { it.kind == kind }
        val newest = named.maxByOrNull { it.number }
        return if (newest != null && hardware.exists(newest)) newest else newKey(kind, toReplace)
    }

    /**
     * Deletes [key] if no keyset file names it, in two looks: one wrong
     * read can name another key. A keyset file that Android cannot read now
     * may be there and name it, so then nothing is deleted (rule 7 of
     * "Rules for making, replacing and losing a hardware key" in
     * crypto-design.md). A file that no key of this kind may wrap does not
     * count: [newKey] goes on beside it, so each try that fails would leave
     * a key behind. A failure, and a key kept because of a file, is left
     * for a later start.
     */
    fun deleteIfUnnamed(key: HardwareKeyRef) {
        if (mayBeNamed(key) || mayBeNamed(key)) return
        try {
            hardware.delete(key)
        } catch (_: HardwareKeyFailure) {
            // Rule 8 deletes it at a later start.
        }
    }

    private fun mayBeNamed(key: HardwareKeyRef): Boolean = try {
        KeysetName.entries.any { key.kind.mayWrap(it) && namedKeyIfReadable(it) == key }
    } catch (_: BlobException) {
        true
    }

    /**
     * True if [key] is gone for certain: its alias does not exist, or a
     * cipher of it was refused as permanently invalidated. False also when
     * the Keystore cannot say.
     */
    fun isGone(key: HardwareKeyRef): Boolean = key in invalidated || try {
        !hardware.exists(key)
    } catch (_: HardwareKeyFailure) {
        false
    }

    /**
     * Starts the cipher of [key], a key that needs the prompt. If Android
     * says that the key is permanently invalidated, the key is gone from
     * then on ([isGone], [look]), and [HardwareKeyGone] is thrown.
     */
    fun startCipher(key: HardwareKeyRef, iv: ByteArray?): Cipher = try {
        hardware.startCipher(key, iv)
    } catch (gone: HardwareKeyGone) {
        invalidated += key
        throw gone
    }

    /**
     * What an app does at start, locked:
     *
     * 1. Removes what a stopped file replacement left behind.
     * 2. Deletes hardware keys of its own that no keyset file names, but
     *    only if it could list the keyset files, and read the first bytes
     *    of each one or knows for certain that it is not there. The
     *    contents of the files must show it too ([noFileNeeds]). It deletes
     *    only keys the Keystore's list shows, so a list that failed
     *    deletes nothing.
     * 3. Writes the note of the recovery key, if there is none and
     *    `record` opens: an app that got its keys before it wrote notes.
     *    Never in the Sync app: its `record` is a name key, which the words
     *    do not bring back, and leaving the server deletes it.
     */
    fun start() = locked {
        val everyFileIsKnown = store.tidy() != null
        if (everyFileIsKnown) deleteUnnamedKeys()
        noteKeyOfRecord()
    }

    private fun deleteUnnamedKeys() {
        keysNoFileNames().filter { noFileNeeds(it) }.forEach { key ->
            try {
                hardware.delete(key)
            } catch (_: HardwareKeyFailure) {
                // Tried again at the next start.
            }
        }
    }

    /** The listed hardware keys that no keyset file names. None if a file may be there and cannot be read or judged now. */
    private fun keysNoFileNames(): Set<HardwareKeyRef> {
        val named = try {
            // A file that the read did not find may be there and name any key. The list cannot tell: when the
            // folder cannot be read to its end, java.io.File gives the names it got so far, or none, and no error.
            KeysetName.entries.mapNotNull { name -> namedKey(name) ?: if (store.isMissing(name)) null else return emptySet() }
        } catch (_: BlobException) {
            return emptySet()
        } catch (_: IOException) {
            return emptySet()
        }
        return hardware.aliases().mapNotNull { HardwareKeyRef.ofAlias(it) }.toSet() - named.toSet()
    }

    /**
     * True if each keyset file that [key] may wrap is missing for certain,
     * opens under another key, or asks for the prompt of another key that
     * exists. The name in a file is not enough to delete a key that the
     * file may need: a wrong copy of the file in the phone's memory gives
     * the same wrong name at every read. But no wrong key opens the file.
     */
    private fun noFileNeeds(key: HardwareKeyRef): Boolean = KeysetName.entries.filter { key.kind.mayWrap(it) }.all { name ->
        when (val stored = look(name)) {
            is Stored.Missing -> true
            is Stored.Open -> stored.key != key
            is Stored.NeedsPrompt -> stored.key != key
            is Stored.KeyGone, is Stored.Damaged, is Stored.NotUsableNow -> false
        }
    }

    private fun noteKeyOfRecord() {
        if (app == RecoveryKeyDeriver.SYNC) return
        try {
            if (notedKeyId() != null) return
            val record = look(KeysetName.RECORD) as? Stored.Open ?: return
            noteKeyId(KeysetCodec.primaryId(record.keyset))
        } catch (_: BlobException) {
            // Tried again at the next start.
        }
    }

    /** The `record` keyset, locked. It may stay in memory for the life of the process. */
    fun recordKeyset(): KeysetHandle = locked { record ?: open(KeysetName.RECORD).also { record = it } }

    /** The `backup` keyset, locked. It is loaded for one backup or restore and never kept. */
    fun backupKeyset(): KeysetHandle = locked { open(KeysetName.BACKUP) }

    private fun open(name: KeysetName): KeysetHandle = when (val stored = look(name)) {
        is Stored.Open -> stored.keyset
        is Stored.Damaged -> throw BlobException(BlobAnswer.DAMAGED_OR_CHANGED)
        else -> throw BlobException(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW)
    }

    /**
     * The keysets that seal and open file keys, locked. With the app lock
     * on they are there only between unlock and lock.
     *
     * With [create], an app that has no `file-key` yet and never had a
     * recovery key gets one random key, which exists only on this phone: adding files
     * needs no recovery key. If its file cannot be written, this throws an
     * [IOException] that is no [BlobException] ([storeFirstFileKey]).
     */
    fun fileKeysets(create: Boolean): FileKeysets = locked {
        keepFileKeysInMemory()
        val current = fileKey ?: loadFileKey(create).also {
            fileKey = it
            fileKeyNeedsPrompt = false
        }
        val old = fileKeyOld ?: loadFileKeyOld().also { fileKeyOld = it }
        FileKeysets(current, old)
    }

    private fun loadFileKey(create: Boolean): KeysetHandle = when (val stored = look(KeysetName.FILE_KEY)) {
        is Stored.Open -> stored.keyset
        is Stored.Damaged -> throw BlobException(BlobAnswer.DAMAGED_OR_CHANGED)
        is Stored.Missing -> {
            // A random file-key only in an app that Android says for certain has no record yet, and that never had one:
            // the words bring back the file-key that went missing.
            if (!create || !isMissing(KeysetName.RECORD) || hadRecoveryKey()) throw BlobException(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW)
            KeysetCodec.newRandom(KeysetType.SEALING).also(::storeFirstFileKey)
        }
        else -> throw BlobException(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW)
    }

    /**
     * Stores the random `file-key` [keyset] of an app that had none.
     *
     * "Needs keys this app does not have now" would be the wrong answer to
     * a write that fails here: it sends the user to the recovery key, and
     * this app has none. The phone may be full, as when the file itself
     * cannot be written. So the caller gets a plain [IOException] for both.
     */
    private fun storeFirstFileKey(keyset: KeysetHandle) {
        val blob = wrappedAndChecked(KeysetName.FILE_KEY, keyset, keyFor(HardwareKeyKind.UNLOCKED))
        try {
            replaceFile(KeysetName.FILE_KEY, keyset, blob)
        } catch (failed: BlobException) {
            throw IOException("The first file-key could not be stored", failed)
        }
    }

    /**
     * A `file-key-old` that is damaged, or whose hardware key is gone,
     * counts as absent here, so that the files that `file-key` sealed still
     * open. The files it sealed never open again. The user can give them up
     * ([KeySetup.giveUpDamagedFileKeys]).
     */
    private fun loadFileKeyOld(): KeysetHandle? = when (val stored = look(KeysetName.FILE_KEY_OLD)) {
        is Stored.Missing, is Stored.Damaged, is Stored.KeyGone -> null
        is Stored.Open -> stored.keyset
        else -> throw BlobException(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW)
    }

    /** The `file-key` keyset if it is in memory. */
    fun fileKeyInMemory(): KeysetHandle? = fileKey

    /** Keeps the `file-key` keyset that a prompt just opened or wrapped. */
    fun rememberFileKey(keyset: KeysetHandle) {
        fileKey = keyset
        fileKeyNeedsPrompt = true
    }

    /**
     * Drops the file-key keysets from memory, locked: when the app locks,
     * and when the screen turns off. No words bring back a `file-key-old`,
     * nor a `file-key` from before the recovery key, which is there without
     * a `record`. So if such a file is gone or damaged, this is the last
     * moment to store it again. It is tried twice, because the first look
     * or write can fail only for a moment. Both can fail, as on a phone
     * that is locked already, and the keysets go all the same.
     */
    fun forgetFileKeys() = locked {
        try {
            if (fileKeyOld != null || fileKey != null && !isThere(KeysetName.RECORD)) repeat(2) { repairFileKeysFromMemory() }
        } finally {
            fileKey = null
            fileKeyOld = null
        }
    }

    /** Drops every keyset from memory, so that the next use reads the files again. */
    fun forgetAll() {
        record = null
        fileKey = null
        fileKeyOld = null
    }

    /**
     * If a `file-key` or `file-key-old` keyset is in memory and nowhere
     * else, because its hardware key is gone or its file went missing while
     * the app runs, it is stored under a key that needs no prompt at once.
     * Then the files stay open and no recovery words are needed.
     *
     * False if such a keyset could not be stored now. It stays in memory,
     * and the next use tries again. Whoever is about to write another
     * keyset into its file stops then: that would drop the only copy.
     */
    fun keepFileKeysInMemory(): Boolean {
        val current = fileKey
        val old = fileKeyOld
        // The old one first: no words bring it back if the app stops between the two.
        if (old != null && isOnlyInMemory(KeysetName.FILE_KEY_OLD)) storeFromMemory(KeysetName.FILE_KEY_OLD, old)
        if (current != null && isOnlyInMemory(KeysetName.FILE_KEY)) storeFromMemory(KeysetName.FILE_KEY, current)
        // Each write dropped both. They are the very keysets of the two files, whether the write failed or not.
        fileKey = current
        fileKeyOld = old
        return (current == null || !isOnlyInMemory(KeysetName.FILE_KEY)) && (old == null || !isOnlyInMemory(KeysetName.FILE_KEY_OLD))
    }

    /**
     * As [keepFileKeysInMemory], and also for a `file-key` or `file-key-old`
     * in memory whose file is damaged: the file is copied to the set-aside
     * folder, and the keyset is stored again over it. This opens the files
     * with the Keystore to look at them, so it does not run at each use of a
     * file key, but where the keysets are judged anyway.
     *
     * A `file-key` that came through the system prompt is left alone: a
     * file that needs no prompt would turn the app lock off, and the
     * recovery words repair it.
     *
     * False if a keyset that needs this could not be stored now. It stays
     * in memory, and nobody may write another keyset into its file.
     */
    fun repairFileKeysFromMemory(): Boolean {
        val nothingIsOnlyInMemory = keepFileKeysInMemory()
        val current = fileKey
        val old = fileKeyOld
        val oldIsStored = old == null || isStoredOverDamage(KeysetName.FILE_KEY_OLD, old)
        val currentIsStored = current == null || fileKeyNeedsPrompt || isStoredOverDamage(KeysetName.FILE_KEY, current)
        fileKey = current
        fileKeyOld = old
        return nothingIsOnlyInMemory && oldIsStored && currentIsStored
    }

    /** Stores [keyset] again if the file of [name] is damaged. False if that does not work now, or if nobody can tell. */
    private fun isStoredOverDamage(name: KeysetName, keyset: KeysetHandle): Boolean = when (look(name)) {
        is Stored.Damaged -> isStoredAgain(name, keyset)
        // The file may be damaged. The words can bring back only a file-key, and check it themselves.
        is Stored.NotUsableNow -> name == KeysetName.FILE_KEY
        // The keyset is only in memory, and the look before this one could not see it.
        is Stored.Missing, is Stored.KeyGone -> false
        is Stored.Open, is Stored.NeedsPrompt -> true
    }

    private fun isStoredAgain(name: KeysetName, keyset: KeysetHandle): Boolean {
        try {
            setAside(name)
        } catch (_: BlobException) {
            // No copy of the damaged file can be made now, so it is not written over.
            return false
        }
        storeFromMemory(name, keyset)
        return look(name) is Stored.Open
    }

    /**
     * True if nothing stored can open the keyset [name] any more, for
     * certain. Two looks must say so: one wrong read can name a hardware
     * key that was never made, and storing the keyset again would turn an
     * app lock off.
     */
    private fun isOnlyInMemory(name: KeysetName): Boolean = isGoneFromStorage(name) && isGoneFromStorage(name)

    private fun isGoneFromStorage(name: KeysetName): Boolean = namedKeyOrNull(name)?.let { isGone(it) } ?: isMissing(name)

    /** If this fails, the keyset stays in memory, and the next use tries again. */
    private fun storeFromMemory(name: KeysetName, keyset: KeysetHandle) {
        val key = try {
            keyFor(HardwareKeyKind.UNLOCKED)
        } catch (_: HardwareKeyFailure) {
            return
        } catch (_: CannotMakeHardwareKeyException) {
            return
        } catch (_: BlobException) {
            // A keyset file that cannot be read now may name the number a new key would get.
            return
        }
        try {
            wrapAndStore(name, keyset, key)
            if (name == KeysetName.FILE_KEY) fileKeyNeedsPrompt = false
        } catch (_: HardwareKeyFailure) {
            // The Keystore refuses its use now.
        } catch (_: BlobException) {
            // The file cannot be written now, as on a full phone.
        }
        // If no file names it now, each further try would leave one more behind.
        deleteIfUnnamed(key)
    }

    /** True if file keys are, or may be, still sealed by a `file-key-old`: its file may be there, or it is in memory. */
    fun hasFileKeyOld(): Boolean = holdsFileKeyOld() || !isMissing(KeysetName.FILE_KEY_OLD)

    /** True if `file-key-old` is in memory: what it sealed still opens, whatever happened to its file. */
    fun holdsFileKeyOld(): Boolean = fileKeyOld != null

    /**
     * True if file keys may leave the phone: the app has its
     * recovery-key-derived keys, and no file key is still sealed by a key
     * that exists only on this phone. A `file-key-old` that Android cannot
     * look at now still counts: only Android's certain answer makes it
     * missing (rule 3 of "Rules for making, replacing and losing a
     * hardware key"). So does one that is only in memory.
     */
    fun mayShareFileKeys(): Boolean = isStored(KeysetName.RECORD) && !hasFileKeyOld()

    /** The bytes of a keyset file that a prompt could not open, and how often in a row that was so. */
    private class RefusedFile(val blob: ByteArray, val times: Int)

    private companion object {
        /** A key ID ([KeyId.toBytes]). */
        const val NOTE_BYTES = 4

        /** One prompt can go wrong by chance. A second one that ends the same way shows that the file is damaged. */
        const val REFUSALS_OF_A_DAMAGED_FILE = 2

        /** Far more hardware keys of one kind than an app makes: each change of the app lock makes one or two. */
        const val FREE_NUMBERS = 1000

        /** Two repairs in a row take the same step once in a million times. The numbers last for more than 2,000 repairs. */
        const val RANDOM_STEP = 1_000_000
    }
}
