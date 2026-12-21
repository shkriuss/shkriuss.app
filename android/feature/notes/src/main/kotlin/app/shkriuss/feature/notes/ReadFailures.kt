package app.shkriuss.feature.notes

import android.database.SQLException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch

/**
 * This flow of reads, which gives a failure when it cannot start: Room
 * cannot watch the database for writes. It ends there. A read that fails
 * later ends nothing: the repository gives its failure and goes on.
 */
internal fun <T> Flow<Result<T>>.failedIfItCannotStart(): Flow<Result<T>> =
    catch { error -> if (error is SQLException) emit(Result.failure(error)) else throw error }
