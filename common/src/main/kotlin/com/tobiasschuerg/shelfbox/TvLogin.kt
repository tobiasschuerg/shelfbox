package com.tobiasschuerg.shelfbox

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * What the QR code on the TV says: where it waits for a login in the home network, and the [key] to encrypt it with.
 * The key is new for every code and only travels from the display to the camera, so nobody else in the network can
 * read the login or send one.
 */
data class TvCode(val addresses: List<String>, val port: Int, val key: String, val name: String) {

    /** Without the key. */
    override fun toString() = "TvCode($name, $addresses, $port)"

    fun encode(): String = listOf(PREFIX, addresses.joinToString(","), port, key, name).joinToString("|")

    /** Hands [login] to the TV, false when it didn't confirm it. */
    suspend fun send(login: NewLogin): Boolean = withContext(Dispatchers.IO) {
        addresses.any { address ->
            try {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(address, port), CONNECT_TIMEOUT)
                    socket.soTimeout = ANSWER_TIMEOUT
                    val channel = TvChannel(key)
                    channel.write(socket, LOGIN, login.encode())
                    channel.read(socket, ANSWER).contentEquals(NewLogin.ACCEPTED)
                }
            } catch (_: IOException) {
                false
            } catch (_: GeneralSecurityException) {
                false
            }
        }
    }

    companion object {
        private const val PREFIX = "SHELFBOX-TV-1"
        private const val KEY_BYTES = 32
        private const val CONNECT_TIMEOUT = 4_000
        private const val ANSWER_TIMEOUT = 15_000
        private val IPV4 = Regex("""\d{1,3}(\.\d{1,3}){3}""")

        fun create(addresses: List<String>, port: Int, name: String): TvCode {
            val key = ByteArray(KEY_BYTES).also(SecureRandom()::nextBytes)
            return TvCode(addresses, port, Base64.getUrlEncoder().withoutPadding().encodeToString(key), name)
        }

        /** Null when [text] is another QR code. Only accepts home network addresses, a login never goes further. */
        fun decode(text: String): TvCode? {
            val parts = text.split("|", limit = 5)
            if (parts.size != 5 || parts[0] != PREFIX) return null
            val addresses = parts[1].split(",")
            // Checked first, so nothing here is a name that would be looked up
            if (!addresses.all { it.matches(IPV4) && it.split(".").all { part -> part.toInt() <= 255 } }) return null
            if (!addresses.all { LocalNetwork.isLocal(InetAddress.getByName(it)) }) return null
            val port = parts[2].toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            val keySize = try {
                Base64.getUrlDecoder().decode(parts[3]).size
            } catch (_: IllegalArgumentException) {
                return null
            }
            return if (keySize == KEY_BYTES) TvCode(addresses, port, parts[3], parts[4]) else null
        }
    }
}

/**
 * On the TV: waits until a phone sent a login that [accept] took. [onCode] gets the code to show, which is valid until
 * this returns or is cancelled.
 */
suspend fun receiveTvLogin(
    addresses: List<String>,
    name: String,
    onCode: (TvCode) -> Unit,
    accept: suspend (NewLogin) -> Boolean,
) = withContext(Dispatchers.IO) {
    ServerSocket(0).use { server ->
        // Waiting can't be interrupted, so look regularly if it was cancelled
        server.soTimeout = 500
        val code = TvCode.create(addresses, server.localPort, name)
        onCode(code)
        var done = false
        while (!done) {
            ensureActive()
            val socket = try {
                server.accept()
            } catch (_: SocketTimeoutException) {
                continue
            }
            // The login screen goes away with the login, but the phone still needs its answer
            done = withContext(NonCancellable) { socket.use { answer(it, TvChannel(code.key), accept) } }
        }
    }
}

private suspend fun answer(socket: Socket, channel: TvChannel, accept: suspend (NewLogin) -> Boolean): Boolean {
    val login = try {
        socket.soTimeout = 5_000
        NewLogin.decode(channel.read(socket, LOGIN))
    } catch (_: IOException) {
        null
    } catch (_: GeneralSecurityException) {
        null // from someone who didn't see the code
    }
    if (login == null || !accept(login)) return false
    try {
        channel.write(socket, ANSWER, NewLogin.ACCEPTED)
    } catch (_: IOException) {
        // Logged in anyway, the phone just doesn't know
    }
    return true
}

/** Messages encrypted with the key of the code. The purpose is part of them, so none can be sent back as the answer. */
private class TvChannel(key: String) {

    private val key = SecretKeySpec(Base64.getUrlDecoder().decode(key), "AES")

    fun write(socket: Socket, purpose: String, content: ByteArray) {
        val iv = ByteArray(IV_BYTES).also(SecureRandom()::nextBytes)
        val message = iv + cipher(Cipher.ENCRYPT_MODE, iv, purpose).doFinal(content)
        val output = DataOutputStream(socket.getOutputStream().buffered())
        output.writeInt(message.size)
        output.write(message)
        output.flush()
    }

    fun read(socket: Socket, purpose: String): ByteArray {
        val input = DataInputStream(socket.getInputStream())
        val size = input.readInt()
        if (size !in IV_BYTES..MAX_BYTES) throw IOException("Unexpected message size")
        val message = ByteArray(size).also(input::readFully)
        return cipher(Cipher.DECRYPT_MODE, message.copyOf(IV_BYTES), purpose).doFinal(message, IV_BYTES, size - IV_BYTES)
    }

    private fun cipher(mode: Int, iv: ByteArray, purpose: String): Cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, key, GCMParameterSpec(128, iv))
        updateAAD(purpose.toByteArray())
    }

    private companion object {
        const val IV_BYTES = 12
        const val MAX_BYTES = 64 * 1024
    }
}

private const val LOGIN = "login"
private const val ANSWER = "answer"
