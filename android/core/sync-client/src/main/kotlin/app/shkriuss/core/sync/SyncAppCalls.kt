package app.shkriuss.core.sync

import android.content.Context
import android.os.Bundle
import app.shkriuss.core.security.SyncAppCheck
import app.shkriuss.core.security.syncAppCheck
import app.shkriuss.core.security.syncAppPackage

/** What the Sync app said to a data app's `state`. */
sealed interface SyncAppAnswer {
    /** The Sync app of this build kind is not installed. */
    data object NotInstalled : SyncAppAnswer

    /** It is signed otherwise, or speaks another version of the courier interface: "Update both apps". */
    data object UpdateBoth : SyncAppAnswer

    /** It gave no answer, or one that breaks its layout: it may be stopped, or not opened since it was installed. */
    data object NoAnswer : SyncAppAnswer

    /** Its answer. */
    data class Answered(val state: SyncAppState) : SyncAppAnswer
}

/**
 * A data app's calls to the Sync app's own courier provider,
 * `app.shkriuss.sync.courier` (docs/architecture/sync-protocol.md, "What
 * the Sync app answers"): `poke` after a write that leaves something to
 * send, and `state` for the app's **Sync** row. It calls only the Sync app
 * of the same build kind that passes the check of the suite now, and only
 * when that app declares the authority ([ResolverCaller]).
 *
 * Both calls ask the package manager and wait for another process: call
 * them on a background thread.
 */
class SyncAppCalls(
    private val context: Context,
    private val caller: CourierCaller = ResolverCaller(context),
    private val check: () -> SyncAppCheck = { syncAppCheck(context) },
) {
    /**
     * Pokes the Sync app: it asks Android for a run soon. False when it
     * could not be called. A poke that is lost loses nothing: the Sync
     * app's next run asks every app for its `status`.
     */
    fun poke(): Boolean = check() == SyncAppCheck.PASSED && caller.call(syncAppPackage(context), Courier.POKE, versionOnly()) != null

    /** What the Sync app says of sync on this phone for this app. */
    fun state(): SyncAppAnswer = when (check()) {
        SyncAppCheck.NOT_INSTALLED -> SyncAppAnswer.NotInstalled
        SyncAppCheck.SIGNED_OTHERWISE -> SyncAppAnswer.UpdateBoth
        SyncAppCheck.PASSED -> answerOf(caller.call(syncAppPackage(context), Courier.STATE, versionOnly()))
    }

    private fun answerOf(answer: Bundle?): SyncAppAnswer = try {
        when {
            answer == null -> SyncAppAnswer.NoAnswer
            answer.getString(Courier.REFUSAL) == Refusal.UPDATE.name -> SyncAppAnswer.UpdateBoth
            else -> answer.getByteArray(Courier.BYTES)?.let(SyncAppState::read)?.let(SyncAppAnswer::Answered) ?: SyncAppAnswer.NoAnswer
        }
    } catch (_: RuntimeException) {
        // A bundle whose values are of other types, or that cannot be read.
        SyncAppAnswer.NoAnswer
    }

    private fun versionOnly() = Bundle().apply { putInt(Courier.VERSION_KEY, Courier.VERSION) }
}
