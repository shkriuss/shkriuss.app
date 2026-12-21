package app.shkriuss.feature.budget

import android.database.SQLException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.transform

/**
 * What [read] gives for each value of this flow. A read that fails gives
 * its failure, and is tried again every two seconds until one works. It
 * does not wait for the next write: a screen that cannot show its data
 * offers hardly a way to write.
 */
internal fun <T, R> Flow<T>.readEach(read: suspend (T) -> R): Flow<Result<R>> = transform { value ->
    do {
        val answer: Result<R> = try {
            Result.success(read(value))
        } catch (failed: SQLException) {
            Result.failure(failed)
        }
        emit(answer)
        if (answer.isFailure) delay(TRY_AGAIN_MILLIS)
    } while (answer.isFailure)
}

/**
 * This flow of reads, once [tryTables] can read every table that Room is
 * to watch for writes. While it cannot, this gives the failure and tries
 * again every two seconds. A read that fails later ends nothing:
 * [readEach] tries it again.
 *
 * Room starts to watch a table only once. If the tables can be read but
 * that start fails, this gives the failure and ends: Room would take the
 * table for watched from then on, so reads begun again would show the
 * data once, as if it were current, and follow no write. The screen
 * keeps its error until the app starts again.
 */
internal fun <T> Flow<Result<T>>.startedAgain(tryTables: suspend () -> Unit): Flow<Result<T>> {
    val reads = this
    return flow {
        tryTables()
        emitAll(reads.catch { failed -> if (failed is SQLException) emit(Result.failure(failed)) else throw failed })
    }.retryWhen { failed, _ ->
        if (failed !is SQLException) return@retryWhen false
        emit(Result.failure(failed))
        delay(TRY_AGAIN_MILLIS)
        true
    }
}

/** How long a read that failed waits before it is tried again. */
private const val TRY_AGAIN_MILLIS = 2_000L

/**
 * What the reads that work give. One that fails changes nothing, and the
 * flow goes on with the next. For what follows a record beside its screen,
 * which shows the failure itself where it matters.
 */
internal fun <T> Flow<Result<T>>.ignoreReadFailure(): Flow<T> = transform { read -> read.onSuccess { emit(it) } }
