package com.tobiasschuerg.shelfbox

import android.content.Context
import android.util.Log
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

data class Watch(val nodeId: String, val name: String)

/** Talks to ShelfBox on a paired watch through Play services. */
class WatchConnection(context: Context) {

    private val context = context.applicationContext

    /** Watches in reach that have ShelfBox. Empty on phones without Play services or a watch. */
    suspend fun watches(): List<Watch> = try {
        Wearable.getCapabilityClient(context).getCapability(NewLogin.WATCH_CAPABILITY, CapabilityClient.FILTER_REACHABLE).await()
            .nodes.map { Watch(it.id, it.displayName) }
    } catch (e: ApiException) {
        Log.i(TAG, "No watches available", e)
        emptyList()
    }

    /** Null when the watch doesn't answer, or has a version of the app that can't. */
    suspend fun status(watch: Watch): WatchStatus? = try {
        withTimeoutOrNull(ANSWER_TIMEOUT) {
            Wearable.getMessageClient(context).sendRequest(watch.nodeId, WatchStatus.PATH, ByteArray(0)).await()
        }?.let(WatchStatus::decode)
    } catch (e: ApiException) {
        Log.i(TAG, "No status from the watch", e)
        null
    }

    /** A message is only delivered now or not at all, unlike a data item, which would leave the tokens in Play services. */
    suspend fun send(watch: Watch, login: NewLogin): Boolean = try {
        val answer = withTimeoutOrNull(ANSWER_TIMEOUT) {
            Wearable.getMessageClient(context).sendRequest(watch.nodeId, NewLogin.PATH, login.encode()).await()
        }
        answer.contentEquals(NewLogin.ACCEPTED)
    } catch (e: ApiException) {
        Log.w(TAG, "Sending the login to the watch failed", e)
        false
    }

    private companion object {
        const val TAG = "WatchConnection"
        val ANSWER_TIMEOUT = 20.seconds
    }
}
