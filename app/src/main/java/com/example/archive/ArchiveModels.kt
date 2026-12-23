package com.example.archive

import android.net.Uri
import java.io.File

enum class ArchiveFormat(
    val label: String,
    val extension: String,
    val shortDesc: String,
    val supportsPassword: Boolean,
    val supportsCompressionLevel: Boolean,
    val supportsMultiFile: Boolean,
    val supportsSplit: Boolean
) {
    ZIP(
        label = "ZIP",
        extension = "zip",
        shortDesc = "Universal · Ideal para todos",
        supportsPassword = true,
        supportsCompressionLevel = true,
        supportsMultiFile = true,
        supportsSplit = true
    ),
    TAR_GZ(
        label = "TAR.GZ",
        extension = "tar.gz",
        shortDesc = "Alta compresión · Linux/Mac",
        supportsPassword = false,
        supportsCompressionLevel = true,
        supportsMultiFile = true,
        supportsSplit = false
    ),
    TAR(
        label = "TAR",
        extension = "tar",
        shortDesc = "Agrupar sin perder velocidad",
        supportsPassword = false,
        supportsCompressionLevel = false,
        supportsMultiFile = true,
        supportsSplit = false
    ),
    GZ(
        label = "GZ",
        extension = "gz",
        shortDesc = "Comprimir un solo archivo",
        supportsPassword = false,
        supportsCompressionLevel = true,
        supportsMultiFile = false,
        supportsSplit = false
    );

    companion object {
        fun detectFromName(name: String): ArchiveFormat? {
            val lower = name.lowercase()
            return when {
                lower.endsWith(".tar.gz") || lower.endsWith(".tgz") -> TAR_GZ
                lower.endsWith(".zip") || lower.endsWith(".cbz") ||
                    lower.endsWith(".jar") || lower.endsWith(".apk") ||
                    lower.endsWith(".epub") || lower.endsWith(".docx") ||
                    lower.endsWith(".xlsx") || lower.endsWith(".pptx") -> ZIP
                lower.endsWith(".tar") -> TAR
                lower.endsWith(".gz") -> GZ
                else -> null
            }
        }
    }
}

enum class CompressionStrength(
    val label: String,
    val description: String
) {
    STORE("Sin comprimir", "Instantáneo · Tamaño original"),
    FAST("Rápida", "Muy veloz · Ahorro moderado"),
    NORMAL("Normal", "Equilibrio ideal (recomendado)"),
    MAXIMUM("Máxima", "Menor tamaño · Tarda un poco más")
}

enum class SplitOption(
    val label: String,
    val bytes: Long
) {
    NONE("Sin dividir", 0L),
    MB_10("10 MB", 10L * 1024L * 1024L),
    MB_25("25 MB", 25L * 1024L * 1024L),
    MB_50("50 MB", 50L * 1024L * 1024L),
    MB_100("100 MB", 100L * 1024L * 1024L)
}

enum class ThemeMode(val label: String) {
    SYSTEM("Sistema"),
    LIGHT("Claro"),
    DARK("Oscuro")
}

data class SourceItem(
    val id: String,
    val uri: Uri,
    val displayName: String,
    val relativePath: String,
    val sizeBytes: Long,
    val mimeType: String,
    val isFromFolder: Boolean = false
)

data class ArchiveEntryInfo(
    val path: String,
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val compressedSizeBytes: Long,
    val lastModifiedMillis: Long,
    val isEncrypted: Boolean
) {
    val compressionPercent: Int
        get() = if (sizeBytes > 0L && compressedSizeBytes in 0L..sizeBytes) {
            (((sizeBytes - compressedSizeBytes) * 100L) / sizeBytes).toInt()
        } else 0
}

data class OpenedArchiveInfo(
    val localFile: File,
    val sourceUri: Uri?,
    val displayName: String,
    val format: ArchiveFormat,
    val archiveSizeBytes: Long,
    val totalUncompressedBytes: Long,
    val isEncrypted: Boolean,
    val entries: List<ArchiveEntryInfo>,
    val activePassword: String = ""
) {
    val fileCount: Int get() = entries.count { !it.isDirectory }
    val folderCount: Int get() = entries.count { it.isDirectory }
    val savedPercent: Int
        get() = if (totalUncompressedBytes > 0L && archiveSizeBytes in 0L..totalUncompressedBytes) {
            (((totalUncompressedBytes - archiveSizeBytes) * 100L) / totalUncompressedBytes).toInt()
        } else 0
}

data class CompressionProgress(
    val title: String,
    val currentFile: String,
    val processedBytes: Long,
    val totalBytes: Long,
    val processedItems: Int,
    val totalItems: Int,
    val bytesPerSecond: Long
) {
    val fraction: Float
        get() = when {
            totalBytes > 0L -> (processedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            totalItems > 0 -> (processedItems.toFloat() / totalItems.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        }
}

data class CompressionResult(
    val primaryFile: File,
    val allVolumeFiles: List<File>,
    val displayName: String,
    val format: ArchiveFormat,
    val originalSizeBytes: Long,
    val compressedSizeBytes: Long,
    val itemCount: Int,
    val isEncrypted: Boolean,
    val elapsedMillis: Long,
    val savedDisplayPath: String = "Download/ZipLibre/$displayName",
    val savedMediaUri: String? = null
) {
    val savedBytes: Long get() = (originalSizeBytes - compressedSizeBytes).coerceAtLeast(0L)
    val savedPercent: Int
        get() = if (originalSizeBytes > 0L && compressedSizeBytes in 0L..originalSizeBytes) {
            (((originalSizeBytes - compressedSizeBytes) * 100L) / originalSizeBytes).toInt()
        } else 0
}

data class ExtractionResult(
    val archiveName: String,
    val extractedFileCount: Int,
    val extractedBytes: Long,
    val destinationLabel: String,
    val elapsedMillis: Long
)

sealed interface IntegrityCheckState {
    data object Idle : IntegrityCheckState
    data object Checking : IntegrityCheckState
    data class Valid(val checkedEntries: Int) : IntegrityCheckState
    data class Invalid(val reason: String) : IntegrityCheckState
}
