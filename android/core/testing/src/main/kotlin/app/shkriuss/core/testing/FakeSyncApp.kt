package app.shkriuss.core.testing

import android.content.Intent
import app.shkriuss.core.sync.SyncApp
import app.shkriuss.core.sync.SyncAppAnswer
import java.util.concurrent.atomic.AtomicInteger

/**
 * A Sync app that a test controls: whether it passes the check, what it
 * answers to `state`, and the pokes it got. It is not installed, unless
 * the test says otherwise.
 */
class FakeSyncApp(
    @Volatile var passes: Boolean = false,
    @Volatile var answer: SyncAppAnswer = SyncAppAnswer.NotInstalled,
) : SyncApp {
    /** How many pokes it got, also while it does not pass. */
    val pokes = AtomicInteger()

    /** What **Open Sync** gets while it passes. */
    val opens: Intent = Intent("open.sync")

    /** Runs before each check of the Sync app, so that a test can hold a read there. */
    @Volatile
    var beforePasses: () -> Unit = {}

    /** Runs before each question for `state`, so that a test can hold the Sync app's answer. */
    @Volatile
    var beforeState: () -> Unit = {}

    /** Runs before each poke, so that a test can hold a write there. */
    @Volatile
    var beforePoke: () -> Unit = {}

    override fun passes(): Boolean {
        beforePasses()
        return passes
    }

    override fun state(): SyncAppAnswer {
        beforeState()
        return answer
    }

    override fun poke(): Boolean {
        beforePoke()
        pokes.incrementAndGet()
        return passes
    }

    override fun openIntent(): Intent? = if (passes) opens else null
}
