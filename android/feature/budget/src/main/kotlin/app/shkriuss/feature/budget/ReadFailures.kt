package app.shkriuss.feature.budget

import android.database.SQLException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.transform

/**
 * This flow of reads, begun again every two seconds while it cannot
 * start: it gives the failure each time. A read that fails later ends
 * nothing, because the repository gives its failure and goes on.
 *
 * [tryTables] reads every table that Room is to watch for writes, before
 * Room starts to. Room counts a table as watched before it can watch it,
 * and does not try again: if that failed, no screen would see a write
 * until the app starts again.
 */
internal fun <T> Flow<Result<T>>.startedAgain(tryTables: suspend () -> Unit): Flow<Result<T>> {
    val reads = this
    return flow {
        tryTables()
        emitAll(reads)
    }.retryWhen { failed, _ ->
        if (failed !is SQLException) return@retryWhen false
        emit(Result.failure(failed))
        delay(START_AGAIN_MILLIS)
        true
    }
}

/** How long a flow of reads that could not start waits before it tries again. */
private const val START_AGAIN_MILLIS = 2_000L

/**
 * What the reads that work give. One that fails changes nothing, and the
 * flow goes on with the next. For what follows a record beside its screen,
 * which shows the failure itself where it matters.
 */
internal fun <T> Flow<Result<T>>.ignoreReadFailure(): Flow<T> = transform { read -> read.onSuccess { emit(it) } }
