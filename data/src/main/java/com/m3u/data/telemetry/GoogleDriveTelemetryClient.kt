package com.m3u.data.telemetry

import com.m3u.data.api.OkhttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton

enum class DriveFailureReason(val wireCode: String) {
    STORAGE_QUOTA_EXCEEDED("storageQuotaExceeded"),
    INSUFFICIENT_FILE_PERMISSIONS("insufficientFilePermissions"),
    FORBIDDEN("forbidden"),
    AUTH_ERROR("authError"),
    NOT_FOUND("notFound"),
    RATE_LIMIT_EXCEEDED("rateLimitExceeded"),
    UNKNOWN("unknown");

    companion object {
        fun fromWireCode(code: String?): DriveFailureReason? =
            entries.firstOrNull { it.wireCode.equals(code?.trim(), ignoreCase = true) }

        /**
         * Maps only whitelisted Google Drive API / OAuth error reason strings to a safe enum.
         * Unrecognized strings always collapse to [UNKNOWN] so raw server text is never surfaced.
         */
        fun fromGoogleReason(rawReason: String?): DriveFailureReason =
            when (rawReason?.trim()?.lowercase()) {
                "storagequotaexceeded",
                "quotaexceeded",
                -> STORAGE_QUOTA_EXCEEDED

                "insufficientfilepermissions",
                "insufficientpermissions",
                -> INSUFFICIENT_FILE_PERMISSIONS

                "forbidden",
                "cannotaddparent",
                "appnotauthorizedtofile",
                "domainpolicy",
                -> FORBIDDEN

                "autherror",
                "unauthorized",
                "invalidcredentials",
                "invalid_grant",
                "invalid_client",
                "unauthorized_client",
                "access_denied",
                -> AUTH_ERROR

                "notfound",
                -> NOT_FOUND

                "ratelimitexceeded",
                "userratelimitexceeded",
                "dailylimitexceeded",
                -> RATE_LIMIT_EXCEEDED

                else -> UNKNOWN
            }
    }
}

sealed interface DriveUploadResult {
    data class Success(val fileId: String?) : DriveUploadResult
    data class RetryableFailure(
        val statusCode: Int?,
        val message: String,
        val reason: DriveFailureReason? = null,
    ) : DriveUploadResult
    data class PermanentFailure(
        val statusCode: Int?,
        val message: String,
        val reason: DriveFailureReason? = null,
    ) : DriveUploadResult
}

@Singleton
class GoogleDriveTelemetryClient @Inject constructor(
    @OkhttpClient(false) private val okHttpClient: OkHttpClient,
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun uploadBundle(
        serviceAccount: GoogleServiceAccountKey,
        folderId: String,
        fileName: String,
        contentJson: String,
        fingerprint: String,
        uploadEndpoint: String = DEFAULT_UPLOAD_ENDPOINT,
        nowEpochSeconds: Long = System.currentTimeMillis() / 1_000L,
    ): DriveUploadResult = withContext(Dispatchers.IO) {
        val normalizedFolderId = folderId.trim()
        if (normalizedFolderId.isEmpty()) {
            return@withContext DriveUploadResult.PermanentFailure(
                statusCode = null,
                message = "Target Google Drive folder ID is empty",
            )
        }

        val accessToken = try {
            fetchAccessToken(serviceAccount, nowEpochSeconds)
        } catch (failure: IOException) {
            return@withContext DriveUploadResult.RetryableFailure(
                statusCode = null,
                message = failure.message ?: "Network error requesting OAuth token",
            )
        } catch (failure: DriveHttpException) {
            return@withContext if (failure.statusCode >= 500 || failure.statusCode == 429) {
                DriveUploadResult.RetryableFailure(
                    statusCode = failure.statusCode,
                    message = failure.message,
                    reason = failure.reason,
                )
            } else {
                DriveUploadResult.PermanentFailure(
                    statusCode = failure.statusCode,
                    message = failure.message,
                    reason = failure.reason,
                )
            }
        } catch (failure: Throwable) {
            return@withContext DriveUploadResult.PermanentFailure(
                statusCode = null,
                message = "Failed to create Google Drive OAuth assertion",
                reason = DriveFailureReason.AUTH_ERROR,
            )
        }

        val metadataJson = json.encodeToString(
            DriveFileMetadata.serializer(),
            DriveFileMetadata(
                name = fileName,
                parents = listOf(normalizedFolderId),
                mimeType = JSON_MEDIA_TYPE_STRING,
                description = "M3UAndroid redacted diagnostic bundle (fingerprint=$fingerprint)",
            ),
        )
        val multipartBody = MultipartBody.Builder()
            .setType("multipart/related".toMediaType())
            .addPart(metadataJson.toRequestBody(JSON_MEDIA_TYPE))
            .addPart(contentJson.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val request = Request.Builder()
            .url(uploadEndpoint)
            .header("Authorization", "Bearer $accessToken")
            .post(multipartBody)
            .build()

        try {
            okHttpClient.newCall(request).execute().use { response ->
                val responseText = response.body.string()
                when {
                    response.isSuccessful -> {
                        val fileId = runCatching {
                            json.decodeFromString(DriveFileUploadResponse.serializer(), responseText).id
                        }.getOrNull()
                        DriveUploadResult.Success(fileId)
                    }
                    else -> {
                        val parsedReason = parseDriveErrorReason(responseText, response.code)
                        val isRetryable = response.code == 429 ||
                            response.code >= 500 ||
                            parsedReason == DriveFailureReason.RATE_LIMIT_EXCEEDED
                        if (isRetryable) {
                            DriveUploadResult.RetryableFailure(
                                statusCode = response.code,
                                message = formatSafeFailureMessage(
                                    prefix = "Google Drive temporary failure",
                                    statusCode = response.code,
                                    reason = parsedReason,
                                ),
                                reason = parsedReason,
                            )
                        } else {
                            DriveUploadResult.PermanentFailure(
                                statusCode = response.code,
                                message = formatSafeFailureMessage(
                                    prefix = "Google Drive rejected upload",
                                    statusCode = response.code,
                                    reason = parsedReason,
                                ),
                                reason = parsedReason,
                            )
                        }
                    }
                }
            }
        } catch (failure: IOException) {
            DriveUploadResult.RetryableFailure(
                statusCode = null,
                message = "Network error uploading diagnostic bundle",
                reason = null,
            )
        }
    }

    internal fun createJwtAssertion(
        serviceAccount: GoogleServiceAccountKey,
        nowEpochSeconds: Long,
        scope: String = DRIVE_FILE_SCOPE,
    ): String {
        val header = """{"alg":"RS256","typ":"JWT"}"""
        val audience = serviceAccount.tokenUri.ifBlank { GoogleServiceAccountKey.DEFAULT_TOKEN_URI }
        val claims = json.encodeToString(
            JwtClaims.serializer(),
            JwtClaims(
                iss = serviceAccount.clientEmail,
                scope = scope,
                aud = audience,
                iat = nowEpochSeconds,
                exp = nowEpochSeconds + 3600L,
            ),
        )
        val encoder = Base64.getUrlEncoder().withoutPadding()
        val signingInput = buildString {
            append(encoder.encodeToString(header.toByteArray(Charsets.UTF_8)))
            append('.')
            append(encoder.encodeToString(claims.toByteArray(Charsets.UTF_8)))
        }
        val privateKey = decodeRsaPrivateKey(serviceAccount.privateKey)
        val signature = Signature.getInstance("SHA256withRSA").run {
            initSign(privateKey)
            update(signingInput.toByteArray(Charsets.UTF_8))
            sign()
        }
        return "$signingInput.${encoder.encodeToString(signature)}"
    }

    private fun fetchAccessToken(
        serviceAccount: GoogleServiceAccountKey,
        nowEpochSeconds: Long,
    ): String {
        val assertion = createJwtAssertion(serviceAccount, nowEpochSeconds)
        val tokenEndpoint = serviceAccount.tokenUri.ifBlank { GoogleServiceAccountKey.DEFAULT_TOKEN_URI }
        val body = FormBody.Builder()
            .add("grant_type", JWT_BEARER_GRANT_TYPE)
            .add("assertion", assertion)
            .build()
        val request = Request.Builder()
            .url(tokenEndpoint)
            .post(body)
            .build()

        okHttpClient.newCall(request).execute().use { response ->
            val responseText = response.body.string()
            if (!response.isSuccessful) {
                val reason = parseOAuthErrorReason(responseText, response.code)
                throw DriveHttpException(
                    statusCode = response.code,
                    message = formatSafeFailureMessage(
                        prefix = "OAuth token exchange failed",
                        statusCode = response.code,
                        reason = reason,
                    ),
                    reason = reason,
                )
            }
            val token = json.decodeFromString(OAuthTokenResponse.serializer(), responseText)
            if (token.accessToken.isBlank()) {
                throw DriveHttpException(
                    statusCode = response.code,
                    message = "OAuth response missing access_token",
                    reason = DriveFailureReason.AUTH_ERROR,
                )
            }
            return token.accessToken
        }
    }

    internal fun parseDriveErrorReason(
        responseText: String,
        statusCode: Int,
    ): DriveFailureReason {
        val parsedError = runCatching {
            json.decodeFromString(DriveErrorEnvelope.serializer(), responseText).error
        }.getOrNull()
        val firstReason = parsedError?.errors?.firstOrNull { !it.reason.isNullOrBlank() }?.reason
        val mapped = DriveFailureReason.fromGoogleReason(firstReason)
        if (mapped != DriveFailureReason.UNKNOWN) {
            return mapped
        }
        return when (statusCode) {
            401 -> DriveFailureReason.AUTH_ERROR
            404 -> DriveFailureReason.NOT_FOUND
            429 -> DriveFailureReason.RATE_LIMIT_EXCEEDED
            else -> DriveFailureReason.UNKNOWN
        }
    }

    internal fun parseOAuthErrorReason(
        responseText: String,
        statusCode: Int,
    ): DriveFailureReason {
        val oauthError = runCatching {
            json.decodeFromString(OAuthErrorResponse.serializer(), responseText).error
        }.getOrNull()
        val mapped = DriveFailureReason.fromGoogleReason(oauthError)
        if (mapped != DriveFailureReason.UNKNOWN) {
            return mapped
        }
        return when (statusCode) {
            400, 401, 403 -> DriveFailureReason.AUTH_ERROR
            429 -> DriveFailureReason.RATE_LIMIT_EXCEEDED
            else -> DriveFailureReason.UNKNOWN
        }
    }

    private fun formatSafeFailureMessage(
        prefix: String,
        statusCode: Int,
        reason: DriveFailureReason,
    ): String = if (reason != DriveFailureReason.UNKNOWN) {
        "$prefix (HTTP $statusCode, reason=${reason.wireCode})"
    } else {
        "$prefix (HTTP $statusCode)"
    }

    @Serializable
    private data class JwtClaims(
        val iss: String,
        val scope: String,
        val aud: String,
        val iat: Long,
        val exp: Long,
    )

    @Serializable
    private data class OAuthTokenResponse(
        @SerialName("access_token") val accessToken: String = "",
    )

    @Serializable
    private data class OAuthErrorResponse(
        val error: String? = null,
    )

    @Serializable
    private data class DriveErrorEnvelope(
        val error: DriveErrorBody? = null,
    )

    @Serializable
    private data class DriveErrorBody(
        val code: Int? = null,
        val errors: List<DriveErrorDetail> = emptyList(),
    )

    @Serializable
    private data class DriveErrorDetail(
        val reason: String? = null,
    )

    @Serializable
    private data class DriveFileMetadata(
        val name: String,
        val parents: List<String>,
        val mimeType: String,
        val description: String,
    )

    @Serializable
    private data class DriveFileUploadResponse(
        val id: String? = null,
    )

    private class DriveHttpException(
        val statusCode: Int,
        override val message: String,
        val reason: DriveFailureReason,
    ) : RuntimeException(message)

    companion object {
        const val DRIVE_FILE_SCOPE = "https://www.googleapis.com/auth/drive.file"
        const val DEFAULT_UPLOAD_ENDPOINT =
            "https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&supportsAllDrives=true"
        private const val JWT_BEARER_GRANT_TYPE = "urn:ietf:params:oauth:grant-type:jwt-bearer"
        private const val JSON_MEDIA_TYPE_STRING = "application/json; charset=UTF-8"
        private val JSON_MEDIA_TYPE = JSON_MEDIA_TYPE_STRING.toMediaType()

        fun decodeRsaPrivateKey(pem: String): PrivateKey {
            val base64Body = pem
                .replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replace("\\n", "")
                .replace("\r", "")
                .replace("\n", "")
                .trim()
            val derBytes = Base64.getDecoder().decode(base64Body)
            return KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(derBytes))
        }
    }
}
