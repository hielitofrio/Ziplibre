package com.example.archive

import java.text.DecimalFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

object FormatUtils {
    private val oneDecimal = DecimalFormat("0.0")
    private val dateFormatter = SimpleDateFormat("dd MMM yyyy · HH:mm", Locale("es", "ES"))
    private val shortDateFormatter = SimpleDateFormat("dd MMM · HH:mm", Locale("es", "ES"))
    private val stampFormatter = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US)

    fun formatBytes(bytes: Long): String {
        val safe = abs(bytes)
        return when {
            safe < 1024L -> "$bytes B"
            safe < 1024L * 1024L -> "${oneDecimal.format(bytes / 1024.0)} KB"
            safe < 1024L * 1024L * 1024L -> "${oneDecimal.format(bytes / (1024.0 * 1024.0))} MB"
            else -> "${oneDecimal.format(bytes / (1024.0 * 1024.0 * 1024.0))} GB"
        }
    }

    fun formatSpeed(bytesPerSecond: Long): String {
        return if (bytesPerSecond <= 0L) "Calculando…" else "${formatBytes(bytesPerSecond)}/s"
    }

    fun formatDuration(millis: Long): String {
        val seconds = millis / 1000.0
        return if (seconds < 1.0) "< 1 s" else "${oneDecimal.format(seconds)} s"
    }

    fun formatDate(millis: Long): String = if (millis <= 0L) "—" else dateFormatter.format(Date(millis))

    fun formatShortDate(millis: Long): String = if (millis <= 0L) "—" else shortDateFormatter.format(Date(millis))

    fun defaultArchiveName(): String = "Archivos_${stampFormatter.format(Date())}"

    fun sanitizeFileName(raw: String): String {
        val trimmed = raw.trim()
        val cleaned = trimmed.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
        return cleaned.ifBlank { defaultArchiveName() }
    }

    fun ensureExtension(name: String, format: ArchiveFormat): String {
        val clean = sanitizeFileName(name)
        var stripped = clean.trim().trimEnd('.')
        while (true) {
            val lower = stripped.lowercase()
            val next = when {
                lower.endsWith(".tar.gz") -> stripped.dropLast(7)
                lower.endsWith(".tar.xz") -> stripped.dropLast(7)
                lower.endsWith(".tgz") -> stripped.dropLast(4)
                lower.endsWith(".txz") -> stripped.dropLast(4)
                lower.endsWith(".zip") -> stripped.dropLast(4)
                lower.endsWith(".zlb") -> stripped.dropLast(4)
                lower.endsWith(".cbz") -> stripped.dropLast(4)
                lower.endsWith(".tar") -> stripped.dropLast(4)
                lower.endsWith(".gz") -> stripped.dropLast(3)
                lower.endsWith(".xz") -> stripped.dropLast(3)
                else -> break
            }.trim().trimEnd('.')
            stripped = next
        }
        val base = stripped.ifBlank { defaultArchiveName() }
        return "$base.${format.extension}"
    }

    /** Returns a MediaStore-safe MIME type that preserves the exact file extension. */
    fun mediaStoreMimeType(fileName: String): String {
        val lower = fileName.lowercase()
        return when {
            lower.endsWith(".tar.gz") || lower.endsWith(".gz") || lower.endsWith(".tgz") -> "application/gzip"
            lower.endsWith(".tar.xz") || lower.endsWith(".xz") || lower.endsWith(".txz") -> "application/octet-stream"
            lower.endsWith(".zlb") || lower.endsWith(".cbz") -> "application/octet-stream"
            lower.endsWith(".tar") -> "application/x-tar"
            lower.endsWith(".zip") -> "application/zip"
            lower.contains(Regex("\\.z\\d{2}$")) -> "application/octet-stream"
            else -> guessMimeType(fileName)
        }
    }

    fun stripArchiveExtension(name: String): String {
        val lower = name.lowercase()
        return when {
            lower.endsWith(".tar.gz") -> name.dropLast(7)
            lower.endsWith(".tar.xz") -> name.dropLast(7)
            lower.endsWith(".tgz") -> name.dropLast(4)
            lower.endsWith(".txz") -> name.dropLast(4)
            lower.endsWith(".zip") -> name.dropLast(4)
            lower.endsWith(".zlb") -> name.dropLast(4)
            lower.endsWith(".tar") -> name.dropLast(4)
            lower.endsWith(".gz") -> name.dropLast(3)
            lower.endsWith(".xz") -> name.dropLast(3)
            lower.endsWith(".cbz") -> name.dropLast(4)
            lower.endsWith(".jar") -> name.dropLast(4)
            else -> name
        }.ifBlank { "extraido" }
    }

    /** Rejects absolute paths, drive letters, null bytes, and parent-directory traversals. */
    fun sanitizeRelativePath(raw: String): String? {
        if (raw.contains('\u0000')) return null
        val normalized = raw.replace('\\', '/').trimStart('/')
        if (normalized.isBlank()) return null
        val parts = normalized.split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.isEmpty()) return null
        for (part in parts) {
            if (part == ".." || part.contains(':')) return null
        }
        return parts.joinToString("/")
    }

    fun guessMimeType(fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "zip", "cbz" -> "application/zip"
            "tar" -> "application/x-tar"
            "gz", "tgz" -> "application/gzip"
            "pdf" -> "application/pdf"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "mp4", "mkv", "mov" -> "video/*"
            "mp3", "wav", "ogg", "m4a" -> "audio/*"
            "txt", "md", "log", "csv" -> "text/plain"
            "json" -> "application/json"
            "xml" -> "application/xml"
            "doc", "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "xls", "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "ppt", "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            else -> "application/octet-stream"
        }
    }
}
