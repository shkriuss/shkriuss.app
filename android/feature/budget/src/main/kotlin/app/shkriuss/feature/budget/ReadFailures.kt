package app.shkriuss.feature.budget

import android.database.SQLException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.transform

/**
 * This flow of reads, which gives a failure when it cannot start: Room
 * cannot watch the database for writes. It ends there. A read that fails
 * later ends nothing: the repository gives its failure and goes on. A
 * screen shows a failure as `ShkErrorState`, "Could not open your budget."
 * (docs/apps/budget/spec.md, "A write fails"). Any other error goes on.
 */
internal fun <T> Flow<Result<T>>.failedIfItCannotStart(): Flow<Result<T>> =
    catch { error -> if (error is SQLException) emit(Result.failure(error)) else throw error }

/**
 * What the reads that work give. One that fails changes nothing, and the
 * flow goes on with the next. For what follows a record beside its screen,
 * which shows the failure itself where it matters.
 */
internal fun <T> Flow<Result<T>>.ignoreReadFailure(): Flow<T> =
    failedIfItCannotStart().transform { read -> read.onSuccess { emit(it) } }
