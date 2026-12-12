package app.shkriuss.feature.budget

import android.database.SQLException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch

/**
 * A screen's state that becomes [failed] when the database cannot be read
 * (docs/apps/budget/spec.md, "A write fails": `ShkErrorState`, "Could not
 * open your budget."). Any other error goes on.
 */
internal fun <T> Flow<T>.onReadFailure(failed: () -> T): Flow<T> = catch { error ->
    if (error is SQLException) emit(failed()) else throw error
}

/** This flow without the error of a database read: it ends there. The screen's state shows the failure ([onReadFailure]). */
internal fun <T> Flow<T>.ignoreReadFailure(): Flow<T> = catch { error -> if (error !is SQLException) throw error }
