package com.abinaavk.songs

import androidx.media3.common.C
import androidx.media3.common.ParserException
import com.abinaavk.songs.playback.PatientLoadPolicy
import com.abinaavk.songs.playback.PatientLoadPolicy.Kind
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** Plain JVM tests: Media3's HTTP exceptions need a real android.net.Uri, so the rules are tested through their parts. */
class PatientLoadPolicyTest {
    private fun delay(e: IOException, n: Int, default: Long = 1_000) = PatientLoadPolicy.retryDelay(e, n) { default }

    @Test fun droppedConnectionsAreRetriedForever() {
        for (e in listOf(IOException("read", SocketTimeoutException()), IOException("dns", UnknownHostException()), IOException("open", ConnectException()))) {
            assertEquals(e.toString(), Kind.CONNECTION, PatientLoadPolicy.kind(e))
            assertEquals(1_000L, delay(e, 1))
            assertEquals(2_000L, delay(e, 2))
            assertEquals(8_000L, delay(e, 4))
            assertEquals(PatientLoadPolicy.MAX_WAIT_MS, delay(e, 5))
            assertEquals(PatientLoadPolicy.MAX_WAIT_MS, delay(e, 500))
        }
    }

    @Test fun serverTroubleIsWaitedOut() {
        for (code in listOf(408, 429, 500, 502, 503)) assertEquals("$code", Kind.CONNECTION, PatientLoadPolicy.forStatus(code))
    }

    @Test fun songsThatCantPlayFailAtOnce() {
        for (code in listOf(401, 403, 404, 410, 416)) assertEquals("$code", Kind.FINAL, PatientLoadPolicy.forStatus(code))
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
