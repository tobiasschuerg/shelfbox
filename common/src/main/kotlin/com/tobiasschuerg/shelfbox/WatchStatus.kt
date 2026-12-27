package com.tobiasschuerg.shelfbox

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What the watch tells the phone about itself, [username] and [serverUrl] are null while it is logged out. */
@Serializable
data class WatchStatus(
    val username: String? = null,
    val serverUrl: String? = null,
    val appVersion: String? = null,
    val downloadedBytes: Long = 0,
) {
    fun encode(): ByteArray = json.encodeToString(this).toByteArray()

    companion object {
        /** Where the watch listens for the question, also in the manifest of :wear. */
        const val PATH = "/shelfbox/status"

        // The other device may have another version of the app
        private val json = Json { ignoreUnknownKeys = true }

        /** Null when these aren't the bytes of a status. */
        fun decode(bytes: ByteArray): WatchStatus? = try {
            json.decodeFromString<WatchStatus>(String(bytes))
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
