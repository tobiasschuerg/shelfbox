package com.tobiasschuerg.shelfbox.wear

import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.wearable.WearableListenerService
import com.tobiasschuerg.shelfbox.AccountActions
import com.tobiasschuerg.shelfbox.NewLogin
import com.tobiasschuerg.shelfbox.WatchStatus
import com.tobiasschuerg.shelfbox.api.catching
import com.tobiasschuerg.shelfbox.data.dataGraph
import com.tobiasschuerg.shelfbox.playback.PlaybackGraph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Answers the phone: takes the login it made for this watch, and tells it who is logged in. */
class PhoneService : WearableListenerService() {

    override fun onRequest(nodeId: String, path: String, request: ByteArray): Task<ByteArray>? = when (path) {
        NewLogin.PATH -> NewLogin.decode(request)?.let(::acceptLogin)
        WatchStatus.PATH -> status()
        else -> null
    }

    private fun acceptLogin(login: NewLogin): Task<ByteArray> {
        val answer = TaskCompletionSource<ByteArray>()
        val graph = dataGraph
        graph.scope.launch {
            val accepted = catching { AccountActions(graph).acceptLogin(login) }.isSuccess
            // Without the expected answer the phone ends the session again
            answer.setResult(if (accepted) NewLogin.ACCEPTED else ByteArray(0))
        }
        return answer.task
    }

    private fun status(): Task<ByteArray> {
        val answer = TaskCompletionSource<ByteArray>()
        // The playback graph belongs to the main thread
        dataGraph.scope.launch(Dispatchers.Main) {
            val account = dataGraph.accounts.account.value
            val status = WatchStatus(
                username = account?.username,
                serverUrl = account?.serverUrl?.toString(),
                appVersion = packageManager.getPackageInfo(packageName, 0).versionName,
                downloadedBytes = PlaybackGraph.get(this@PhoneService).downloadedBytes,
            )
            answer.setResult(status.encode())
        }
        return answer.task
    }
}
