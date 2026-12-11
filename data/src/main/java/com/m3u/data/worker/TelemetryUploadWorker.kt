package com.m3u.data.worker

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.m3u.core.foundation.architecture.preferences.PreferencesKeys
import com.m3u.core.foundation.architecture.preferences.Settings
import com.m3u.core.foundation.architecture.preferences.get
import com.m3u.data.telemetry.DiagnosticFilePolicy
import com.m3u.data.telemetry.DriveFailureReason
import com.m3u.data.telemetry.DriveUploadResult
import com.m3u.data.telemetry.GoogleDriveTelemetryClient
import com.m3u.data.telemetry.TelemetryCoordinator
import com.m3u.data.telemetry.TelemetryCredentialStore
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import timber.log.Timber
import java.io.File

internal enum class TelemetryBatchOutcome {
    SUCCESS,
    RETRY,
    FAILURE,
}

internal suspend fun executeTelemetryUploadBatch(
    pendingFiles: List<File>,
    runAttemptCount: Int,
    maxRetryAttempts: Int = TelemetryUploadWorker.MAX_RETRY_ATTEMPTS,
    nowMsProvider: () -> Long = System::currentTimeMillis,
    readFingerprint: (File) -> String,
    upload: suspend (fileName: String, contentJson: String, fingerprint: String) -> DriveUploadResult,
    onFileUploaded: (File) -> Unit,
    onUploadSuccess: (Long) -> Unit,
    onUploadError: (String, DriveFailureReason?) -> Unit,
    onWarn: (String) -> Unit = {},
    onError: (String) -> Unit = {},
): TelemetryBatchOutcome {
    for (file in pendingFiles) {
        if (!DiagnosticFilePolicy.isAllowedTelemetryBundleFile(file)) {
            continue
        }
        val contentJson = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: continue
        val fingerprint = readFingerprint(file)
        when (
            val outcome = upload(
                file.name,
                contentJson,
                fingerprint,
            )
        ) {
            is DriveUploadResult.Success -> {
                onFileUploaded(file)
                onUploadSuccess(nowMsProvider())
            }

            is DriveUploadResult.RetryableFailure -> {
                val reasonSuffix = outcome.reason?.wireCode?.let { ", reason=$it" }.orEmpty()
                if (runAttemptCount < maxRetryAttempts) {
                    onWarn(
                        "Retryable Drive upload failure (${outcome.statusCode}$reasonSuffix, " +
                            "attempt ${runAttemptCount + 1}/$maxRetryAttempts): ${outcome.message}"
                    )
                    onUploadError(outcome.message, outcome.reason)
                    return TelemetryBatchOutcome.RETRY
                } else {
                    onError(
                        "Drive upload retry limit reached (${outcome.statusCode}$reasonSuffix, " +
                            "attempts=$runAttemptCount): ${outcome.message}"
                    )
                    onUploadError(outcome.message, outcome.reason)
                    return TelemetryBatchOutcome.FAILURE
                }
            }

            is DriveUploadResult.PermanentFailure -> {
                val reasonSuffix = outcome.reason?.wireCode?.let { ", reason=$it" }.orEmpty()
                onError("Permanent Drive upload failure (${outcome.statusCode}$reasonSuffix): ${outcome.message}")
                onUploadError(outcome.message, outcome.reason)
                return TelemetryBatchOutcome.FAILURE
            }
        }
    }
    return TelemetryBatchOutcome.SUCCESS
}

/**
 * Uploads queued redacted diagnostic bundles from `filesDir/telemetry_queue/` into the
 * user's restricted Google Drive folder and deletes local copies upon HTTP 2xx confirmation.
 * Pending local bundles are always preserved on upload failures so manual ZIP export or a
 * later retry after fixing configuration remains possible.
 */
@HiltWorker
class TelemetryUploadWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val settings: Settings,
    private val telemetryCoordinator: TelemetryCoordinator,
    private val credentialStore: TelemetryCredentialStore,
    private val driveClient: GoogleDriveTelemetryClient,
) : CoroutineWorker(context, params) {
    private val timber = Timber.tag("TelemetryUploadWorker")

    override suspend fun doWork(): Result {
        val enabled = settings.get(PreferencesKeys.TELEMETRY_DRIVE_ENABLED)
        val folderId = settings.get(PreferencesKeys.TELEMETRY_DRIVE_FOLDER_ID).trim()
        val serviceAccount = credentialStore.loadServiceAccountKey()
        if (!enabled || folderId.isEmpty() || serviceAccount == null) {
            telemetryCoordinator.refreshStatus()
            return Result.success()
        }

        val pendingFiles = telemetryCoordinator.listPendingFiles()
        if (pendingFiles.isEmpty()) {
            telemetryCoordinator.refreshStatus()
            return Result.success()
        }

        val batchOutcome = executeTelemetryUploadBatch(
            pendingFiles = pendingFiles,
            runAttemptCount = runAttemptCount,
            maxRetryAttempts = MAX_RETRY_ATTEMPTS,
            readFingerprint = { file ->
                telemetryCoordinator.readBundle(file)?.fingerprint ?: file.nameWithoutExtension
            },
            upload = { fileName, contentJson, fingerprint ->
                driveClient.uploadBundle(
                    serviceAccount = serviceAccount,
                    folderId = folderId,
                    fileName = fileName,
                    contentJson = contentJson,
                    fingerprint = fingerprint,
                )
            },
            onFileUploaded = telemetryCoordinator::markUploaded,
            onUploadSuccess = credentialStore::recordUploadSuccess,
            onUploadError = credentialStore::recordUploadError,
            onWarn = { timber.w(it) },
            onError = { timber.e(it) },
        )

        telemetryCoordinator.refreshStatus()
        return when (batchOutcome) {
            TelemetryBatchOutcome.SUCCESS -> Result.success()
            TelemetryBatchOutcome.RETRY -> Result.retry()
            TelemetryBatchOutcome.FAILURE -> Result.failure()
        }
    }

    companion object {
        const val UNIQUE_WORK_NAME = "telemetry-drive-upload"
        const val WORK_TAG = "telemetry-drive-upload"
        const val MAX_RETRY_ATTEMPTS = 5
    }
}
