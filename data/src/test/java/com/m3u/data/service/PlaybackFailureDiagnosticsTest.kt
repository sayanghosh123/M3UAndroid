package com.m3u.data.service

import android.os.Bundle
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import org.junit.Test
import java.io.EOFException
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlaybackFailureDiagnosticsTest {

    private fun invalidResponseCodeException(
        responseCode: Int,
        responseMessage: String?,
        cause: IOException?,
    ): HttpDataSource.InvalidResponseCodeException {
        val constructor = HttpDataSource.InvalidResponseCodeException::class.java.getConstructor(
            Int::class.javaPrimitiveType,
            String::class.java,
            IOException::class.java,
            Map::class.java,
            DataSpec::class.java,
            ByteArray::class.java,
        )
        return constructor.newInstance(
            responseCode,
            responseMessage,
            cause,
            emptyMap<String, List<String>>(),
            null,
            ByteArray(0),
        )
    }

    private fun testPlaybackException(
        message: String?,
        cause: Throwable?,
        errorCode: Int,
    ): PlaybackException {
        val constructor = PlaybackException::class.java.getDeclaredConstructor(
            String::class.java,
            Throwable::class.java,
            Int::class.javaPrimitiveType,
            Bundle::class.java,
            Long::class.javaPrimitiveType,
        )
        constructor.isAccessible = true
        return constructor.newInstance(message, cause, errorCode, null, 1L)
    }

    @Test
    fun `counter separates direct playback and cast failures and counts one incident per failure`() {
        val counter = PlaybackFailureCounter()
        val deepStackTraceThrowable = IOException(
            "Upstream failed\n\tat com.example.Line1\n\tat com.example.Line2\n\tat com.example.Line3"
        )

        val directError = testPlaybackException(
            "Direct HTTP 502",
            invalidResponseCodeException(
                responseCode = 502,
                responseMessage = "Bad Gateway",
                cause = deepStackTraceThrowable,
            ),
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
        )

        counter.record(PlaybackFailureClassifier.classifyDirectPlayback(directError))
        counter.record(
            PlaybackFailureClassifier.classifyHttpStatus(
                source = PlaybackFailureSource.CAST_PROBE,
                statusCode = 999,
            )
        )
        counter.record(
            PlaybackFailureClassifier.classifyThrowable(
                source = PlaybackFailureSource.CAST_RELAY,
                throwable = SocketTimeoutException("Read timed out"),
            )
        )
        counter.record(
            PlaybackFailureClassifier.classifyHttpStatus(
                source = PlaybackFailureSource.CAST_RECEIVER,
                statusCode = 2100,
                detail = "Receiver load failed",
            )
        )

        val counts = counter.snapshot()
        assertEquals(1, counts.directPlaybackCount)
        assertEquals(1, counts.castProbeCount)
        assertEquals(1, counts.castRelayCount)
        assertEquals(1, counts.castReceiverCount)
        assertEquals(3, counts.totalCastCount)
        assertEquals(
            1,
            counts.bySourceAndCategory[PlaybackFailureSource.DIRECT_PLAYBACK to PlaybackFailureCategory.UPSTREAM_HTTP_SERVER_ERROR],
        )
        assertEquals(
            1,
            counts.bySourceAndCategory[PlaybackFailureSource.CAST_PROBE to PlaybackFailureCategory.UPSTREAM_HTTP_NONSTANDARD],
        )
        assertEquals(
            1,
            counts.bySourceAndCategory[PlaybackFailureSource.CAST_RELAY to PlaybackFailureCategory.NETWORK_TIMEOUT],
        )
    }

    @Test
    fun `classifyDirectPlayback distinguishes nonstandard http status timeouts aborted connections and decoder errors`() {
        val http999 = testPlaybackException(
            "HTTP 999",
            invalidResponseCodeException(
                responseCode = 999,
                responseMessage = "Nonstandard",
                cause = null,
            ),
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
        )
        val classified999 = PlaybackFailureClassifier.classifyDirectPlayback(http999)
        assertEquals(PlaybackFailureCategory.UPSTREAM_HTTP_NONSTANDARD, classified999.category)
        assertEquals(999, classified999.httpStatusCode)
        assertFalse(classified999.isRetryable)

        val timeout = testPlaybackException(
            "Timeout",
            SocketTimeoutException("connect timed out"),
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        )
        val classifiedTimeout = PlaybackFailureClassifier.classifyDirectPlayback(timeout)
        assertEquals(PlaybackFailureCategory.NETWORK_TIMEOUT, classifiedTimeout.category)
        assertTrue(classifiedTimeout.isRetryable)

        val aborted = testPlaybackException(
            "Aborted",
            EOFException("unexpected end of stream"),
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
        )
        val classifiedAborted = PlaybackFailureClassifier.classifyDirectPlayback(aborted)
        assertEquals(PlaybackFailureCategory.CONNECTION_ABORTED, classifiedAborted.category)
        assertTrue(classifiedAborted.isRetryable)

        val reset = PlaybackFailureClassifier.classifyThrowable(
            source = PlaybackFailureSource.CAST_RELAY,
            throwable = SocketException("Connection reset by peer"),
        )
        assertEquals(PlaybackFailureCategory.CONNECTION_ABORTED, reset.category)

        val unreachable = PlaybackFailureClassifier.classifyThrowable(
            source = PlaybackFailureSource.CAST_PROBE,
            throwable = UnknownHostException("Unable to resolve host"),
        )
        assertEquals(PlaybackFailureCategory.NETWORK_UNREACHABLE, unreachable.category)

        val decoder = testPlaybackException(
            "Decoder init failed",
            null,
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        )
        assertEquals(
            PlaybackFailureCategory.DECODER_FAILURE,
            PlaybackFailureClassifier.classifyDirectPlayback(decoder).category,
        )
    }

    @Test
    fun `redactStreamDiagnostics strips hostnames paths credentials query tokens ips and kodi headers`() {
        val raw = "Failed opening https://demoUser:demoPass@stream.synthetic.test:8443/live/acct1/secret2/9876.m3u8?token=tok_xyz123&auth=abc|User-Agent=TestUA from 198.51.100.7:8080 Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.payload.sig"

        val redacted = PlaybackFailureClassifier.redactStreamDiagnostics(raw)

        assertFalse(redacted.contains("stream.synthetic.test"))
        assertFalse(redacted.contains("demoUser"))
        assertFalse(redacted.contains("demoPass"))
        assertFalse(redacted.contains("acct1"))
        assertFalse(redacted.contains("secret2"))
        assertFalse(redacted.contains("9876.m3u8"))
        assertFalse(redacted.contains("tok_xyz123"))
        assertFalse(redacted.contains("198.51.100.7"))
        assertFalse(redacted.contains("eyJhbGciOiJIUzI1NiJ9"))
        assertTrue(redacted.contains("[REDACTED_URL]"))
        assertTrue(redacted.contains("[REDACTED_IP]"))
        assertTrue(redacted.contains("Authorization: [REDACTED]"))
    }
}
