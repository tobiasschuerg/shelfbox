package com.tobiasschuerg.shelfbox.api

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Like [runCatching], but a cancelled coroutine stops here instead of treating its cancellation as a failure. */
suspend inline fun <T> catching(block: () -> T): Result<T> = runCatching(block).onFailure {
    if (it is CancellationException) currentCoroutineContext().ensureActive()
}
