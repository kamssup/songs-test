package com.abinaavk.songs.playback

import androidx.media3.common.C
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import java.io.IOException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * How the player reacts when part of a song fails to load.
 *
 * ExoPlayer's default gives up after about three tries (a few seconds). Giving up puts the player in its error state,
 * and Android then treats the music as stopped: the notification disappears, the service stops running in the
 * foreground and the phone may close Songs while it is in the background, so the song never comes back.
 *
 * Here a weak or dropped connection (and a server that is restarting) is tried again for as long as it takes, after
 * 1, 2, 4, 8 and then every 10 seconds. Meanwhile the player is only "loading": the notification stays and the song
 * carries on by itself once data arrives. Songs that really can't play (signed out, deleted, broken file) still fail
 * at once, and other errors after three tries, so the sync can skip them.
 */
class PatientLoadPolicy : DefaultLoadErrorHandlingPolicy() {
    override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo): Long =
        retryDelay(info.exception, info.errorCount) { super.getRetryDelayMsFor(info) }

    /** The player never gives up by itself: [getRetryDelayMsFor] decides when an error is final. */
    override fun getMinimumLoadableRetryCount(dataType: Int): Int = Int.MAX_VALUE

    /** A dropped or weak connection (wait for it), a song that can't play (fail now), or anything else. */
    enum class Kind { CONNECTION, FINAL, OTHER }

    companion object {
        const val MAX_WAIT_MS = 10_000L

        /** How long to wait before try number [errorCount] + 1, or [C.TIME_UNSET] to fail now. */
        fun retryDelay(e: IOException, errorCount: Int, default: () -> Long): Long {
            when (kind(e)) {
                Kind.FINAL -> return C.TIME_UNSET
                Kind.CONNECTION -> return minOf(MAX_WAIT_MS, 1_000L shl (errorCount - 1).coerceIn(0, 4))
                Kind.OTHER -> {}
            }
            val d = default()
            return if (d == C.TIME_UNSET || errorCount > 3) C.TIME_UNSET else d
        }

        fun kind(e: IOException): Kind {
            var c: Throwable? = e
            while (c != null) {
                if (c is HttpDataSource.InvalidResponseCodeException) return forStatus(c.responseCode)
                if (c is HttpDataSource.CleartextNotPermittedException) return Kind.FINAL
                if (isConnection(c)) return Kind.CONNECTION
                c = c.cause
            }
            // OkHttp's other read and connect failures arrive as a plain HttpDataSourceException
            return if (e is HttpDataSource.HttpDataSourceException) Kind.CONNECTION else Kind.OTHER
        }

        /** 408 timeout, 429 busy, 5xx the server is restarting or overloaded: wait for it. Others can't play. */
        fun forStatus(code: Int): Kind = if (code == 408 || code == 429 || code >= 500) Kind.CONNECTION else Kind.FINAL

        private fun isConnection(c: Throwable) = c is SocketTimeoutException || c is UnknownHostException ||
            c is ConnectException || c is SocketException || c is SSLException
    }
}
