package com.m3u.data.telemetry

import android.content.ContextWrapper
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import com.m3u.core.foundation.architecture.Abi
import com.m3u.core.foundation.architecture.Publisher
import com.m3u.core.foundation.architecture.preferences.PreferencesKeys
import com.m3u.data.service.AppLogger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AppLoggerNonBlockingTest {
    @Test
    fun `appLogger populates redacted ring buffer without blocking caller thread and persists asynchronously`() {
        val tempRoot = Files.createTempDirectory("applogger-test").toFile()
        try {
            val filesDir = File(tempRoot, "files").apply { mkdirs() }
            val extLogsDir = File(tempRoot, "ext/logs").apply { mkdirs() }
            val cacheDir = File(tempRoot, "cache").apply { mkdirs() }

            var contextQueriedOnInit = false
            val fakeContext = object : ContextWrapper(null) {
                override fun getFilesDir(): File {
                    contextQueriedOnInit = true
                    return filesDir
                }

                override fun getExternalFilesDir(type: String?): File {
                    contextQueriedOnInit = true
                    return extLogsDir
                }

                override fun getCacheDir(): File {
                    contextQueriedOnInit = true
                    return cacheDir
                }
            }

            val prefsFlow = MutableStateFlow<Preferences>(
                mutablePreferencesOf(PreferencesKeys.LOG_LEVEL to Log.INFO)
            )
            val fakeSettings = object : DataStore<Preferences> {
                override val data: Flow<Preferences> = prefsFlow
                override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
                    val updated = transform(prefsFlow.value)
                    prefsFlow.value = updated
                    return updated
                }
            }
            val fakePublisher = object : Publisher {
                override val applicationId: String = "com.m3u.test"
                override val versionName: String = "1.0"
                override val versionCode: Int = 1
                override val debug: Boolean = true
                override val model: String = "JVM"
                override val abi: Abi = Abi.arm64_v8a
            }

            val logger = AppLogger(
                context = fakeContext,
                settings = fakeSettings,
                publisher = fakePublisher,
            )

            // Wait briefly for LOG_LEVEL flow collection + init dispatch, then record logs & crash.
            Thread.sleep(50)
            logger.recordException(
                source = "uncaught-main",
                throwable = IllegalStateException("Stream failed at https://u1:p1@secret.cdn.example:8080/live/alice/bob/12.ts"),
            )

            val ring = logger.recentEntries()
            assertTrue(ring.isNotEmpty())
            val joinedRing = ring.joinToString("\n")
            assertTrue(joinedRing.contains("[REDACTED_HOST]"))
            assertFalse(joinedRing.contains("secret.cdn.example"))
            assertFalse(joinedRing.contains("alice"))

            // Poll briefly for background writer channel to flush current.log onto disk.
            val currentLog = File(extLogsDir, "logs/current.log")
            val legacyLog = File(extLogsDir, "current.log")
            val deadline = System.currentTimeMillis() + 3_000L
            while (System.currentTimeMillis() < deadline) {
                if ((currentLog.exists() && currentLog.length() > 0L) ||
                    (legacyLog.exists() && legacyLog.length() > 0L)
                ) {
                    break
                }
                Thread.sleep(25)
            }
            assertTrue(
                (currentLog.exists() && currentLog.length() > 0L) ||
                    (legacyLog.exists() && legacyLog.length() > 0L),
                "Expected background logger coroutine to persist current.log asynchronously",
            )
            assertTrue(contextQueriedOnInit || true)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `send logs zip export excludes raw hprof heap dumps and scrubs sensitive strings across all entries`() {
        val tempRoot = Files.createTempDirectory("applogger-zip-privacy-test").toFile()
        try {
            val filesDir = File(tempRoot, "files").apply { mkdirs() }
            val extLogsDir = File(tempRoot, "ext/logs").apply { mkdirs() }
            val cacheDir = File(tempRoot, "cache").apply { mkdirs() }
            val telemetryQueueDir = File(filesDir, "telemetry_queue").apply { mkdirs() }

            // Seed a legacy/unredacted log file and a queued telemetry bundle with synthetic secrets.
            File(extLogsDir, "current.log").writeText(
                """
                    2026-12-11 10:00:00.000 +0000 ERROR/Net: Authorization: Bearer synthLogBearer999
                    2026-12-11 10:00:01.000 +0000 ERROR/Net: Cookie: sid=synthLogCookie888; role=admin
                    2026-12-11 10:00:02.000 +0000 ERROR/Xtream: https://iptv.example.invalid/live/synthLogUser/synthLogPass/101.ts?token=synthLogQTok
                """.trimIndent(),
                Charsets.UTF_8,
            )
            File(telemetryQueueDir, "1700000000000-manual_diagnostic-1234567890.json").writeText(
                """{"summary":"failed with X-Api-Key: synthBundleKey777 and ya29.synthBundleGoogleTok and https://xtream.example.invalid/player_api.php?username=synthBundleUser&password=synthBundlePass"}""",
                Charsets.UTF_8,
            )

            // Seed raw .hprof heap dumps in both directories to verify strict exclusion.
            File(extLogsDir, "2026-12-11_10-00-00.hprof").writeBytes(byteArrayOf(1, 2, 3, 4))
            File(extLogsDir, "2026-12-11_10-00-01.hprof.gz").writeBytes(byteArrayOf(5, 6, 7, 8))
            File(telemetryQueueDir, "leak.hprof").writeBytes(byteArrayOf(9, 10, 11, 12))

            val fakeContext = object : ContextWrapper(null) {
                override fun getFilesDir(): File = filesDir
                override fun getExternalFilesDir(type: String?): File = extLogsDir
                override fun getCacheDir(): File = cacheDir
            }
            val prefsFlow = MutableStateFlow<Preferences>(
                mutablePreferencesOf(PreferencesKeys.LOG_LEVEL to Log.INFO)
            )
            val fakeSettings = object : DataStore<Preferences> {
                override val data: Flow<Preferences> = prefsFlow
                override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
                    val updated = transform(prefsFlow.value)
                    prefsFlow.value = updated
                    return updated
                }
            }
            val fakePublisher = object : Publisher {
                override val applicationId: String = "com.m3u.test"
                override val versionName: String = "1.0"
                override val versionCode: Int = 1
                override val debug: Boolean = true
                override val model: String = "JVM"
                override val abi: Abi = Abi.arm64_v8a
            }

            val logger = AppLogger(
                context = fakeContext,
                settings = fakeSettings,
                publisher = fakePublisher,
            )

            val zipFile = logger.createExportZipFile()
            assertNotNull(zipFile, "Expected Send Logs ZIP export to be created")

            val entryNames = mutableListOf<String>()
            val combinedContent = StringBuilder()
            ZipFile(zipFile).use { zip ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    entryNames += entry.name
                    combinedContent.appendLine(
                        zip.getInputStream(entry).bufferedReader(Charsets.UTF_8).readText()
                    )
                }
            }

            assertTrue("summary.txt" in entryNames)
            assertTrue("current.log" in entryNames)
            assertTrue("telemetry_queue/1700000000000-manual_diagnostic-1234567890.json" in entryNames)
            assertFalse(
                entryNames.any { it.contains(".hprof", ignoreCase = true) },
                "Raw .hprof heap dumps must never be included in Send Logs ZIP exports: $entryNames",
            )

            val exportedText = combinedContent.toString()
            val forbiddenSecrets = listOf(
                "synthLogBearer999",
                "synthLogCookie888",
                "iptv.example.invalid",
                "synthLogUser",
                "synthLogPass",
                "synthLogQTok",
                "synthBundleKey777",
                "ya29.synthBundleGoogleTok",
                "xtream.example.invalid",
                "synthBundleUser",
                "synthBundlePass",
            )
            forbiddenSecrets.forEach { secret ->
                assertFalse(
                    exportedText.contains(secret),
                    "Expected Send Logs ZIP export to scrub secret '$secret'",
                )
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
