package com.tobiasschuerg.shelfbox.playback

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Log
import com.tobiasschuerg.shelfbox.data.dataGraph
import kotlinx.coroutines.launch
import okhttp3.Request
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Serves cover images from a disk cache.
 *
 * Android Auto loads artwork in its own process and only accepts content:// uris, so http urls of the server
 * can't be handed out directly. This also keeps covers available offline.
 */
class CoverProvider : ContentProvider() {

    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val context = context ?: throw FileNotFoundException()
        val itemId = uri.lastPathSegment?.takeIf { ID_PATTERN.matches(it) } ?: throw FileNotFoundException(uri.toString())
        val file = coverFile(context, itemId)
        if (!file.exists()) {
            // Several rows may ask for the same cover at once, load it only once
            synchronized(locks.getOrPut(itemId) { Any() }) {
                if (!file.exists()) download(context, itemId, file)
            }
        } else if (System.currentTimeMillis() - file.lastModified() > MAX_AGE && refreshing.add(itemId)) {
            // The old one is good enough until then, the server may be out of reach
            context.dataGraph.scope.launch {
                try {
                    download(context, itemId, file)
                } finally {
                    refreshing -= itemId
                }
            }
        }
        if (!file.exists()) throw FileNotFoundException(uri.toString())
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    private val locks = ConcurrentHashMap<String, Any>()
    private val refreshing: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private fun download(context: Context, itemId: String, target: File) {
        val graph = context.dataGraph
        if (graph.accounts.account.value == null) return
        val request = Request.Builder().url(graph.api.coverUrl(itemId, width = COVER_SIZE)).build()
        runCatching {
            graph.api.client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return
                target.parentFile?.mkdirs()
                val temp = File.createTempFile(itemId, ".tmp", target.parentFile)
                try {
                    temp.outputStream().use { response.body.byteStream().copyTo(it) }
                    temp.renameTo(target)
                } finally {
                    temp.delete()
                }
            }
        }.onFailure { Log.w(TAG, "Loading the cover of $itemId failed", it) }
    }

    override fun getType(uri: Uri) = "image/jpeg"

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0

    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0

    companion object {
        private const val TAG = "CoverProvider"
        private const val COVER_SIZE = 512
        private val MAX_AGE = TimeUnit.DAYS.toMillis(14)
        private val ID_PATTERN = Regex("[A-Za-z0-9_-]+")

        fun authority(context: Context) = "${context.packageName}.covers"

        fun uri(context: Context, itemId: String): Uri = Uri.Builder()
            .scheme("content")
            .authority(authority(context))
            .appendPath("item")
            .appendPath(itemId)
            .build()

        fun coverFile(context: Context, itemId: String) = File(File(context.filesDir, "covers"), "$itemId.jpg")
    }
}
