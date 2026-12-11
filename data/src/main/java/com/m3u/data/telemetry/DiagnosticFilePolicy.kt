package com.m3u.data.telemetry

import java.io.File

/**
 * Enforces strict separation between routine redacted diagnostics (logs and telemetry JSON bundles)
 * and raw JVM/ART heap dumps (`.hprof`), which can contain unredacted in-memory secrets and must
 * never be bundled into automated uploads or routine Send Logs ZIP exports.
 */
object DiagnosticFilePolicy {
    fun isHeapDumpFile(file: File): Boolean = isHeapDumpFileName(file.name)

    fun isHeapDumpFileName(fileName: String): Boolean {
        val lower = fileName.trim().lowercase()
        return lower.endsWith(".hprof") ||
            lower.endsWith(".hprof.gz") ||
            lower.endsWith(".hprof.zip") ||
            lower.contains(".hprof.")
    }

    fun isAllowedLogFile(file: File): Boolean =
        file.isFile &&
            !isHeapDumpFile(file) &&
            file.extension.equals("log", ignoreCase = true) &&
            file.length() > 0L

    fun isAllowedTelemetryBundleFile(file: File): Boolean =
        file.isFile &&
            !isHeapDumpFile(file) &&
            file.extension.equals("json", ignoreCase = true) &&
            !file.name.equals("fingerprints.json", ignoreCase = true) &&
            file.length() > 0L
}
