package app.shkriuss.core.crypto

/** One hardware key the app has, for the security screen. */
class HardwareKeyStatus internal constructor(val kind: HardwareKeyKind, val level: SecurityLevel) {
    override fun toString(): String = "$kind: $level"
}

/**
 * What an app's security screen shows about its keys. Nothing here is
 * secret.
 */
class KeyStatus internal constructor(
    /** True if the app has its keys from a recovery key: its `record` keyset is stored. */
    val hasDerivedKeys: Boolean,
    /** The public ID of the current recovery key, if the app has its keys and can read them now. */
    val keyId: KeyId?,
    /**
     * True if this app keeps the recovery key on the phone and can show it
     * again. A kept copy that prompts of this run of the app found damaged
     * does not count, nor one that holds another recovery key than the
     * app's ([keepsOtherKey]).
     */
    val keepsRecoveryKey: Boolean,
    /**
     * True if this phone keeps another recovery key than the app's in its
     * place, as a prompt of this run of the app found out. The app can show
     * its words. Once it did ([KeySetup.keepsNoRecoveryKey] says so), the
     * app's own may take their place.
     */
    val keepsOtherKey: Boolean,
    /** The state of the app lock. */
    val appLock: AppLockState,
    /** False if nobody can tell the state of the app lock ([AppLock.isStateCertain]): [appLock] then says off, though it may be on. */
    val appLockIsCertain: Boolean,
    /** True if the phone has a screen lock. Without one, the recovery key is not kept and there is no app lock. */
    val hasScreenLock: Boolean,
    /** True while file keys are still sealed by a key that exists only on this phone. */
    val fileKeyMoveIsPending: Boolean,
    /**
     * True if the app has no `record`, but something shows that it has, or
     * had, a recovery key: a setup stopped half way, or key files went
     * missing. The same words finish it. No screen may offer a new recovery
     * key as in a new app then.
     */
    val setupIsUnfinished: Boolean,
    /**
     * True if a user who cannot give the recovery words can start over with
     * a new recovery key ([KeySetup.startOver]): the setup is unfinished,
     * or a finished one lost keysets ([keysAreMissing], or an [appLock]
     * that was reset). False while the phone may still keep the recovery
     * key, and while the app lock is on.
     */
    val canStartOver: Boolean,
    /**
     * True if starting over closes files of the app for good, because the
     * key that opens them went missing, or if the app cannot tell now. The
     * screen says so before.
     */
    val startingOverLosesFiles: Boolean,
    /**
     * True if a keyset file that the recovery words can bring back is
     * damaged. Entering the words repairs it ([KeySetup.storeDerivedKeys],
     * then [KeySetup.beginKeepRecoveryKey] for a kept key).
     */
    val needsRepair: Boolean,
    /**
     * True if a finished setup lacks a keyset that the recovery words bring
     * back: its file went missing, or its hardware key is gone. Entering
     * the words stores it again, as for [needsRepair].
     */
    val keysAreMissing: Boolean,
    /**
     * True if Android cannot read a keyset file now that the recovery words
     * can bring back. That can pass in a moment, so a screen first asks to
     * try again. If it stays, entering the words writes the file again, as
     * for [needsRepair].
     */
    val canWriteUnreadableAgain: Boolean,
    /**
     * True if a keyset that seals file keys is damaged, or its hardware
     * key is gone, and no words can bring it back. The user can give those
     * files up
     * ([KeySetup.giveUpDamagedFileKeys]). They can then never be opened,
     * on any device.
     */
    val filesCanBeGivenUp: Boolean,
    /**
     * True if no recovery key can be stored before those files are given
     * up: a new one, entered words and keys from another app all fail. It
     * is so in an app with no recovery key yet whose key of the files is
     * damaged, unless a setup that stopped left something that can prove
     * its words.
     */
    val filesStopEveryKey: Boolean,
    /** The hardware keys that wrap this app's keysets, with the level of each. */
    val hardwareKeys: List<HardwareKeyStatus>,
    /**
     * False if [hardwareKeys] may lack a key: a keyset file or the Keystore
     * cannot be read now, or a file is too damaged to name its key. An
     * empty list then does not mean that the app has no keys.
     */
    val hardwareKeysAreCertain: Boolean,
)
