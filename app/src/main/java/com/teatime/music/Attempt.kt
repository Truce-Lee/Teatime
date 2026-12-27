package com.teatime.music

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Don't turn a superseded request into a fallback, an empty result or a UI error. */
internal suspend inline fun <T> attempt(block: () -> T): Result<T> {
    return try {
        val value = block()
        currentCoroutineContext().ensureActive()
        Result.success(value)
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (failure: Exception) {
        currentCoroutineContext().ensureActive()
        Result.failure(failure)
    }
}
