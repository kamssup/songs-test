package com.abinaavk.songs

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.ParserException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import com.abinaavk.songs.playback.PatientLoadPolicy
import com.abinaavk.songs.playback.PatientLoadPolicy.Kind
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class PatientLoadPolicyTest {
    @Suppress("DEPRECATION")
    private val spec = DataSpec(Uri.parse("http://songs.test/api/tracks/1/stream"))

    private fun http(code: Int) = HttpDataSource.InvalidResponseCodeException(code, null, null, emptyMap(), spec, ByteArray(0))
    private fun drop(cause: IOException) =
        HttpDataSource.HttpDataSourceException(cause, spec, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, HttpDataSource.HttpDataSourceException.TYPE_READ)

    private fun delay(e: IOException, n: Int, default: Long = 1_000) = PatientLoadPolicy.retryDelay(e, n) { default }

    @Test fun droppedConnectionsAreRetriedForever() {
        for (e in listOf(drop(SocketTimeoutException()), drop(UnknownHostException()), drop(IOException("unexpected end of stream")), http(503), http(502), http(429))) {
            assertEquals(e.toString(), Kind.CONNECTION, PatientLoadPolicy.kind(e))
            assertEquals(1_000L, delay(e, 1))
            assertEquals(2_000L, delay(e, 2))
            assertEquals(8_000L, delay(e, 4))
            assertEquals(PatientLoadPolicy.MAX_WAIT_MS, delay(e, 5))
            assertEquals(PatientLoadPolicy.MAX_WAIT_MS, delay(e, 500))
        }
    }

    @Test fun songsThatCantPlayFailAtOnce() {
        for (code in listOf(401, 403, 404, 410, 416)) {
            assertEquals(Kind.FINAL, PatientLoadPolicy.kind(http(code)))
            assertEquals(C.TIME_UNSET, delay(http(code), 1))
        }
    }

    @Test fun otherErrorsGetThreeTries() {
        val e = IOException("disk")
        assertEquals(Kind.OTHER, PatientLoadPolicy.kind(e))
        assertEquals(1_000L, delay(e, 1))
        assertEquals(1_000L, delay(e, 3))
        assertEquals(C.TIME_UNSET, delay(e, 4))
        // what ExoPlayer itself treats as final (a broken file) stays final
        assertEquals(C.TIME_UNSET, delay(ParserException.createForMalformedContainer("bad", null), 1, C.TIME_UNSET))
    }
}
