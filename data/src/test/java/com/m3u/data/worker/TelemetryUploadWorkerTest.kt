package com.m3u.data.worker

import com.m3u.data.telemetry.DriveFailureReason
import com.m3u.data.telemetry.DriveUploadResult
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TelemetryUploadWorkerTest {
    @Test
    fun `permanent 403 preserves local bundles and allows subsequent retry after config fix`(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("telemetry-worker-test").toFile()
        try {
            val bundleFile = File(tempDir, "1700000000000-uncaught_exception-abc1234567.json").apply {
                writeText("""{"fingerprint":"abc1234567","summary":"redacted"}""", Charsets.UTF_8)
            }
            val heapDumpFile = File(tempDir, "2026-12-11_10-00-00.hprof").apply {
                writeBytes(byteArrayOf(1, 2, 3, 4))
            }

            val uploadedNames = mutableListOf<String>()
            var lastError: String? = null
            var lastReason: DriveFailureReason? = null

            // First attempt fails with 403 storageQuotaExceeded: bundle must stay on disk, heap dump skipped.
            val firstOutcome = executeTelemetryUploadBatch(
                pendingFiles = listOf(heapDumpFile, bundleFile),
                runAttemptCount = 0,
                readFingerprint = { "abc1234567" },
                upload = { fileName, _, _ ->
                    uploadedNames += fileName
                    DriveUploadResult.PermanentFailure(
                        statusCode = 403,
                        message = "Google Drive rejected upload (HTTP 403, reason=storageQuotaExceeded)",
                        reason = DriveFailureReason.STORAGE_QUOTA_EXCEEDED,
                    )
                },
                onFileUploaded = { it.delete() },
                onUploadSuccess = {},
                onUploadError = { msg, reason ->
                    lastError = msg
                    lastReason = reason
                },
            )

            assertEquals(TelemetryBatchOutcome.FAILURE, firstOutcome)
            assertEquals(listOf(bundleFile.name), uploadedNames)
            assertTrue(bundleFile.exists(), "Local diagnostic bundle must be preserved on permanent failure")
            assertEquals(DriveFailureReason.STORAGE_QUOTA_EXCEEDED, lastReason)
            assertTrue(lastError.orEmpty().contains("storageQuotaExceeded"))

            // Second attempt after configuration fix succeeds and cleans up the local bundle.
            var recordedSuccessAt: Long? = null
            val retryOutcome = executeTelemetryUploadBatch(
                pendingFiles = listOf(heapDumpFile, bundleFile),
                runAttemptCount = 0,
                nowMsProvider = { 1_700_000_999_000L },
                readFingerprint = { "abc1234567" },
                upload = { _, _, _ -> DriveUploadResult.Success("drive-file-42") },
                onFileUploaded = { it.delete() },
                onUploadSuccess = { recordedSuccessAt = it },
                onUploadError = { _, _ -> },
            )

            assertEquals(TelemetryBatchOutcome.SUCCESS, retryOutcome)
            assertFalse(bundleFile.exists(), "Local bundle should be deleted after HTTP 2xx upload")
            assertEquals(1_700_000_999_000L, recordedSuccessAt)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `retryable failures are bounded by maxRetryAttempts and preserve local bundles`(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("telemetry-worker-retry-test").toFile()
        try {
            val bundleFile = File(tempDir, "1700000000001-anr_watchdog-def9876543.json").apply {
                writeText("""{"fingerprint":"def9876543"}""", Charsets.UTF_8)
            }

            val underLimit = executeTelemetryUploadBatch(
                pendingFiles = listOf(bundleFile),
                runAttemptCount = TelemetryUploadWorker.MAX_RETRY_ATTEMPTS - 1,
                readFingerprint = { "def9876543" },
                upload = { _, _, _ ->
                    DriveUploadResult.RetryableFailure(
                        statusCode = 503,
                        message = "Google Drive temporary failure (HTTP 503)",
                        reason = DriveFailureReason.UNKNOWN,
                    )
                },
                onFileUploaded = { it.delete() },
                onUploadSuccess = {},
                onUploadError = { _, _ -> },
            )
            assertEquals(TelemetryBatchOutcome.RETRY, underLimit)
            assertTrue(bundleFile.exists())

            val atLimit = executeTelemetryUploadBatch(
                pendingFiles = listOf(bundleFile),
                runAttemptCount = TelemetryUploadWorker.MAX_RETRY_ATTEMPTS,
                readFingerprint = { "def9876543" },
                upload = { _, _, _ ->
                    DriveUploadResult.RetryableFailure(
                        statusCode = 503,
                        message = "Google Drive temporary failure (HTTP 503)",
                        reason = DriveFailureReason.UNKNOWN,
                    )
                },
                onFileUploaded = { it.delete() },
                onUploadSuccess = {},
                onUploadError = { _, _ -> },
            )
            assertEquals(TelemetryBatchOutcome.FAILURE, atLimit)
            assertTrue(bundleFile.exists(), "Bundle must remain on disk even after retry budget is exhausted")
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
