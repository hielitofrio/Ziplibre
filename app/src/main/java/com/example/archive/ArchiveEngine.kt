package com.example.archive

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.exception.ZipException
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.CompressionLevel
import net.lingala.zip4j.model.enums.CompressionMethod
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.XZInputStream
import org.tukaani.xz.XZOutputStream
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.zip.Deflater
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

class WrongPasswordException : Exception("Contraseña incorrecta")
class UnsupportedFormatException(message: String) : Exception(message)

class ArchiveEngine(private val context: Context) {

    private val archivesDir: File
        get() = File(context.cacheDir, "archives").apply { mkdirs() }

    private val extractedCacheDir: File
        get() = File(context.cacheDir, "extracted").apply { mkdirs() }

    suspend fun resolveDocumentItems(uris: List<Uri>): List<SourceItem> = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        uris.mapNotNull { uri ->
            val info = queryDisplayMeta(uri)
            val name = info.first.ifBlank { "archivo_${UUID.randomUUID().toString().take(6)}" }
            val size = info.second
            val mime = resolver.getType(uri) ?: FormatUtils.guessMimeType(name)
            SourceItem(
                id = "${uri}_$name",
                uri = uri,
                displayName = name,
                relativePath = FormatUtils.sanitizeRelativePath(name) ?: name,
                sizeBytes = size,
                mimeType = mime,
                isFromFolder = false
            )
        }
    }

    suspend fun resolveFolderItems(treeUri: Uri): Pair<String, List<SourceItem>> = withContext(Dispatchers.IO) {
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val rootMeta = queryDocById(treeUri, rootDocId)
        val rootName = FormatUtils.sanitizeFileName(rootMeta?.first ?: "carpeta")
        val collected = mutableListOf<SourceItem>()
        collectTreeChildren(treeUri, rootDocId, rootName, collected)
        rootName to collected
    }

    private suspend fun collectTreeChildren(
        treeUri: Uri,
        parentDocId: String,
        parentPath: String,
        out: MutableList<SourceItem>
    ) {
        currentCoroutineContext().ensureActive()
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE
        )
        context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val sizeIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_SIZE)
            while (cursor.moveToNext()) {
                currentCoroutineContext().ensureActive()
                val docId = cursor.getString(idIdx) ?: continue
                val name = cursor.getString(nameIdx) ?: "elemento"
                val mime = cursor.getString(mimeIdx) ?: "application/octet-stream"
                val size = if (cursor.isNull(sizeIdx)) 0L else cursor.getLong(sizeIdx)
                val fullRel = FormatUtils.sanitizeRelativePath("$parentPath/$name") ?: name
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    collectTreeChildren(treeUri, docId, fullRel, out)
                } else {
                    val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                    out.add(
                        SourceItem(
                            id = docId,
                            uri = docUri,
                            displayName = name,
                            relativePath = fullRel,
                            sizeBytes = size.coerceAtLeast(0L),
                            mimeType = mime,
                            isFromFolder = true
                        )
                    )
                }
            }
        }
    }

    suspend fun compress(
        items: List<SourceItem>,
        outputBaseName: String,
        format: ArchiveFormat,
        strength: CompressionStrength,
        password: String,
        splitOption: SplitOption,
        deleteOriginals: Boolean = false,
        onProgress: (CompressionProgress) -> Unit
    ): CompressionResult = withContext(Dispatchers.IO) {
        require(items.isNotEmpty()) { "Selecciona al menos un archivo" }

        val startedAt = System.currentTimeMillis()
        val finalName = FormatUtils.ensureExtension(outputBaseName, format)
        val outFile = uniqueOutputFile(finalName)
        val totalBytes = items.sumOf { it.sizeBytes.coerceAtLeast(0L) }
        val dedupedItems = deduplicatePaths(items)
        val tracker = ProgressTracker(
            title = "Comprimiendo en ${format.label}…",
            totalBytes = totalBytes,
            totalItems = dedupedItems.size,
            onProgress = onProgress
        )

        try {
            val volumeFiles: List<File> = when (format) {
                ArchiveFormat.ZIP, ArchiveFormat.CBZ -> createZipArchive(
                    items = dedupedItems,
                    outFile = outFile,
                    strength = strength,
                    password = password,
                    splitBytes = if (format.supportsSplit) splitOption.bytes else 0L,
                    tracker = tracker
                )

                ArchiveFormat.ZLB -> {
                    createZlbArchive(dedupedItems, outFile, strength, password, tracker)
                    listOf(outFile)
                }

                ArchiveFormat.TAR -> {
                    createTarArchive(dedupedItems, outFile, tracker)
                    listOf(outFile)
                }

                ArchiveFormat.TAR_GZ -> {
                    createTarGzArchive(dedupedItems, outFile, strength, tracker)
                    listOf(outFile)
                }

                ArchiveFormat.TAR_XZ -> {
                    createTarXzArchive(dedupedItems, outFile, strength, tracker)
                    listOf(outFile)
                }

                ArchiveFormat.GZ -> {
                    createGzArchive(dedupedItems.first(), outFile, strength, tracker)
                    listOf(outFile)
                }

                ArchiveFormat.XZ -> {
                    createXzArchive(dedupedItems.first(), outFile, strength, tracker)
                    listOf(outFile)
                }
            }

            val totalOutSize = volumeFiles.sumOf { if (it.exists()) it.length() else 0L }
            val actualInputSize = maxOf(totalBytes, tracker.processedBytes)
            val savedInfo = saveVolumesToPublicDownloads(volumeFiles, format)

            // Only delete original source files AFTER every volume is verified saved with matching byte size.
            val allSaved = savedInfo.savedVolumeCount == volumeFiles.size &&
                totalOutSize > 0L &&
                savedInfo.totalSavedBytes == totalOutSize
            val deletionResult = if (deleteOriginals && allSaved) {
                val urisToDelete = if (format.supportsMultiFile) {
                    dedupedItems.map { it.uri }
                } else {
                    listOf(dedupedItems.first().uri)
                }
                deleteOriginalUris(urisToDelete)
            } else {
                null
            }

            CompressionResult(
                primaryFile = outFile,
                allVolumeFiles = volumeFiles,
                displayName = savedInfo.primaryDisplayName,
                format = format,
                originalSizeBytes = actualInputSize,
                compressedSizeBytes = totalOutSize,
                itemCount = if (format.supportsMultiFile) dedupedItems.size else 1,
                isEncrypted = format.supportsPassword && password.isNotEmpty(),
                elapsedMillis = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L),
                savedDisplayPath = savedInfo.displayPath,
                savedMediaUri = savedInfo.primaryUri?.toString(),
                deletionResult = deletionResult
            )
        } catch (t: Throwable) {
            outFile.delete()
            throw t
        }
    }

    private suspend fun createZipArchive(
        items: List<SourceItem>,
        outFile: File,
        strength: CompressionStrength,
        password: String,
        splitBytes: Long,
        tracker: ProgressTracker
    ): List<File> {
        val resolver = context.contentResolver
        val params = ZipParameters().apply {
            if (strength == CompressionStrength.STORE) {
                compressionMethod = CompressionMethod.STORE
            } else {
                compressionMethod = CompressionMethod.DEFLATE
                compressionLevel = when (strength) {
                    CompressionStrength.FAST -> CompressionLevel.FASTEST
                    CompressionStrength.NORMAL -> CompressionLevel.NORMAL
                    CompressionStrength.MAXIMUM -> CompressionLevel.MAXIMUM
                    CompressionStrength.STORE -> CompressionLevel.NO_COMPRESSION
                }
            }
            if (password.isNotEmpty()) {
                isEncryptFiles = true
                encryptionMethod = EncryptionMethod.AES
                aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256
            }
        }

        val zipFile = if (password.isNotEmpty()) {
            ZipFile(outFile, password.toCharArray())
        } else {
            ZipFile(outFile)
        }

        if (splitBytes > 0L) {
            val stagingDir = File(context.cacheDir, "staging_${UUID.randomUUID()}").apply { mkdirs() }
            try {
                items.forEachIndexed { idx, item ->
                    currentCoroutineContext().ensureActive()
                    tracker.beginItem(item.displayName, idx)
                    val safeRel = FormatUtils.sanitizeRelativePath(item.relativePath) ?: item.displayName
                    val target = File(stagingDir, safeRel)
                    target.parentFile?.mkdirs()
                    resolver.openInputStream(item.uri)?.use { input ->
                        BufferedOutputStream(FileOutputStream(target), BUFFER_SIZE).use { output ->
                            copyWithProgress(input, output) { tracker.addBytes(it) }
                        }
                    } ?: throw IllegalStateException("No se pudo leer ${item.displayName}")
                }
                val topChildren = stagingDir.listFiles()?.toList().orEmpty()
                val files = topChildren.filter { it.isFile }
                val folders = topChildren.filter { it.isDirectory }
                if (folders.isNotEmpty() && files.isEmpty() && folders.size == 1) {
                    zipFile.createSplitZipFileFromFolder(folders.first(), params, true, splitBytes)
                } else {
                    val allEntries = stagingDir.walkTopDown().filter { it.isFile }.toList()
                    zipFile.createSplitZipFile(allEntries, params, true, splitBytes)
                }
                return zipFile.splitZipFiles.ifEmpty { listOf(outFile) }
            } finally {
                stagingDir.deleteRecursively()
            }
        } else {
            items.forEachIndexed { idx, item ->
                currentCoroutineContext().ensureActive()
                tracker.beginItem(item.displayName, idx)
                val entryParams = ZipParameters(params).apply {
                    fileNameInZip = FormatUtils.sanitizeRelativePath(item.relativePath) ?: item.displayName
                }
                resolver.openInputStream(item.uri)?.use { raw ->
                    val counted = CountingInputStream(BufferedInputStream(raw, BUFFER_SIZE)) {
                        tracker.addBytes(it)
                    }
                    zipFile.addStream(counted, entryParams)
                } ?: throw IllegalStateException("No se pudo leer ${item.displayName}")
            }
            return listOf(outFile)
        }
    }

    private suspend fun createTarArchive(
        items: List<SourceItem>,
        outFile: File,
        tracker: ProgressTracker
    ) {
        BufferedOutputStream(FileOutputStream(outFile), BUFFER_SIZE).use { buffered ->
            writeItemsToTar(items, buffered, tracker)
        }
    }

    private suspend fun createTarGzArchive(
        items: List<SourceItem>,
        outFile: File,
        strength: CompressionStrength,
        tracker: ProgressTracker
    ) {
        val level = toDeflaterLevel(strength)
        LeveledGzipOutputStream(BufferedOutputStream(FileOutputStream(outFile), BUFFER_SIZE), BUFFER_SIZE, level).use { gzip ->
            BufferedOutputStream(gzip, BUFFER_SIZE).use { buffered ->
                writeItemsToTar(items, buffered, tracker)
            }
        }
    }

    private suspend fun writeItemsToTar(
        items: List<SourceItem>,
        out: OutputStream,
        tracker: ProgressTracker
    ) {
        val writer = TarCodec.TarWriter(out)
        val resolver = context.contentResolver
        items.forEachIndexed { idx, item ->
            currentCoroutineContext().ensureActive()
            tracker.beginItem(item.displayName, idx)
            val actualSize = if (item.sizeBytes > 0L) {
                item.sizeBytes
            } else {
                // Unknown SAF size: copy to temp file to know exact TAR header byte length
                val tmp = File(context.cacheDir, "tar_tmp_${UUID.randomUUID()}")
                try {
                    resolver.openInputStream(item.uri)?.use { input ->
                        FileOutputStream(tmp).use { input.copyTo(it, BUFFER_SIZE) }
                    }
                    FileInputStream(tmp).use { input ->
                        writer.addFile(item.relativePath, tmp.length(), System.currentTimeMillis(), input) {
                            tracker.addBytes(it)
                        }
                    }
                } finally {
                    tmp.delete()
                }
                return@forEachIndexed
            }

            resolver.openInputStream(item.uri)?.use { input ->
                writer.addFile(
                    relativePath = item.relativePath,
                    size = actualSize,
                    lastModifiedMillis = System.currentTimeMillis(),
                    source = BufferedInputStream(input, BUFFER_SIZE)
                ) { tracker.addBytes(it) }
            } ?: throw IllegalStateException("No se pudo leer ${item.displayName}")
        }
        writer.finish()
    }

    private suspend fun createZlbArchive(
        items: List<SourceItem>,
        outFile: File,
        strength: CompressionStrength,
        password: String,
        tracker: ProgressTracker
    ) {
        val useCompression = strength != CompressionStrength.STORE
        val level = toDeflaterLevel(strength)
        ZlbCodec.createPayloadOutputStream(
            outFile = outFile,
            deflaterLevel = level,
            useCompression = useCompression,
            password = password
        ).use { payloadOut ->
            writeItemsToTar(items, payloadOut, tracker)
        }
    }

    private suspend fun createTarXzArchive(
        items: List<SourceItem>,
        outFile: File,
        strength: CompressionStrength,
        tracker: ProgressTracker
    ) {
        val options = toLzma2Options(strength)
        BufferedOutputStream(FileOutputStream(outFile), BUFFER_SIZE).use { fileOut ->
            XZOutputStream(fileOut, options).use { xz ->
                BufferedOutputStream(xz, BUFFER_SIZE).use { buffered ->
                    writeItemsToTar(items, buffered, tracker)
                }
            }
        }
    }

    private suspend fun createGzArchive(
        item: SourceItem,
        outFile: File,
        strength: CompressionStrength,
        tracker: ProgressTracker
    ) {
        tracker.beginItem(item.displayName, 0)
        val level = toDeflaterLevel(strength)
        context.contentResolver.openInputStream(item.uri)?.use { raw ->
            LeveledGzipOutputStream(BufferedOutputStream(FileOutputStream(outFile), BUFFER_SIZE), BUFFER_SIZE, level).use { gzip ->
                copyWithProgress(BufferedInputStream(raw, BUFFER_SIZE), gzip) {
                    tracker.addBytes(it)
                }
            }
        } ?: throw IllegalStateException("No se pudo leer ${item.displayName}")
    }

    private suspend fun createXzArchive(
        item: SourceItem,
        outFile: File,
        strength: CompressionStrength,
        tracker: ProgressTracker
    ) {
        tracker.beginItem(item.displayName, 0)
        val options = toLzma2Options(strength)
        context.contentResolver.openInputStream(item.uri)?.use { raw ->
            BufferedOutputStream(FileOutputStream(outFile), BUFFER_SIZE).use { fileOut ->
                XZOutputStream(fileOut, options).use { xz ->
                    copyWithProgress(BufferedInputStream(raw, BUFFER_SIZE), xz) {
                        tracker.addBytes(it)
                    }
                    xz.finish()
                }
            }
        } ?: throw IllegalStateException("No se pudo leer ${item.displayName}")
    }

    private fun deleteOriginalUris(uris: List<Uri>): OriginalsDeletionResult {
        val resolver = context.contentResolver
        var deleted = 0
        var failed = 0
        for (uri in uris.distinct()) {
            val removed = runCatching {
                if (DocumentsContract.isDocumentUri(context, uri)) {
                    DocumentsContract.deleteDocument(resolver, uri)
                } else {
                    resolver.delete(uri, null, null) > 0
                }
            }.getOrDefault(false)
            if (removed) deleted++ else failed++
        }
        return OriginalsDeletionResult(
            attempted = true,
            deletedCount = deleted,
            failedCount = failed
        )
    }

    fun deleteCachedOpenCopy(file: File?) {
        if (file == null) return
        runCatching {
            val isManagedOpenTemp = file.parentFile?.canonicalFile == archivesDir.canonicalFile &&
                file.name.startsWith("open_")
            if (isManagedOpenTemp && file.exists()) {
                file.delete()
            }
        }
    }

    private fun purgeStaleOpenCopies(maxAgeMillis: Long = 24L * 60L * 60L * 1000L) {
        val cutoff = System.currentTimeMillis() - maxAgeMillis
        runCatching {
            archivesDir.listFiles()?.forEach { file ->
                if (file.isFile && file.name.startsWith("open_") && file.lastModified() < cutoff) {
                    file.delete()
                }
            }
        }
    }

    suspend fun openArchiveFromUri(uri: Uri, password: String = ""): OpenedArchiveInfo = withContext(Dispatchers.IO) {
        purgeStaleOpenCopies()
        val meta = queryDisplayMeta(uri)
        val displayName = meta.first.ifBlank { "archivo.zip" }
        val format = ArchiveFormat.detectFromName(displayName)
            ?: sniffFormat(uri)
            ?: throw UnsupportedFormatException("Formato no compatible. Usa ZIP, ZLB, TAR.XZ, TAR.GZ, TAR, CBZ, XZ o GZ.")
        val safeName = FormatUtils.sanitizeFileName(displayName)
        val cachedCopy = File(archivesDir, "open_${System.currentTimeMillis()}_$safeName")
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                BufferedOutputStream(FileOutputStream(cachedCopy), BUFFER_SIZE).use { output ->
                    input.copyTo(output, BUFFER_SIZE)
                    output.flush()
                }
            } ?: throw IllegalStateException("No se pudo abrir el archivo seleccionado")

            openLocalArchive(cachedCopy, uri, displayName, format, password)
        } catch (t: Throwable) {
            cachedCopy.delete()
            throw t
        }
    }

    suspend fun openLocalArchive(
        file: File,
        sourceUri: Uri? = null,
        displayName: String = file.name,
        format: ArchiveFormat? = ArchiveFormat.detectFromName(displayName),
        password: String = ""
    ): OpenedArchiveInfo = withContext(Dispatchers.IO) {
        val resolvedFormat = format ?: sniffFormat(file)
            ?: throw UnsupportedFormatException("Formato no compatible. Usa ZIP, ZLB, TAR.XZ, TAR.GZ, TAR, CBZ, XZ o GZ.")

        when (resolvedFormat) {
            ArchiveFormat.ZIP, ArchiveFormat.CBZ -> {
                val zip = if (password.isNotEmpty()) ZipFile(file, password.toCharArray()) else ZipFile(file)
                val headers = zip.fileHeaders
                val entries = headers.map { header ->
                    val normalized = header.fileName.replace('\\', '/').trimEnd('/')
                    val name = normalized.substringAfterLast('/', normalized)
                    ArchiveEntryInfo(
                        path = if (header.isDirectory) "$normalized/" else normalized,
                        name = name,
                        isDirectory = header.isDirectory,
                        sizeBytes = header.uncompressedSize.coerceAtLeast(0L),
                        compressedSizeBytes = header.compressedSize.coerceAtLeast(0L),
                        lastModifiedMillis = header.lastModifiedTimeEpoch.coerceAtLeast(0L),
                        isEncrypted = header.isEncrypted
                    )
                }.sortedWith(compareByDescending<ArchiveEntryInfo> { it.isDirectory }.thenBy { it.path.lowercase() })

                OpenedArchiveInfo(
                    localFile = file,
                    sourceUri = sourceUri,
                    displayName = displayName,
                    format = resolvedFormat,
                    archiveSizeBytes = file.length(),
                    totalUncompressedBytes = entries.filterNot { it.isDirectory }.sumOf { it.sizeBytes },
                    isEncrypted = entries.any { it.isEncrypted } || zip.isEncrypted,
                    entries = entries,
                    activePassword = password
                )
            }

            ArchiveFormat.ZLB -> {
                val zlbHeader = ZlbCodec.peekHeader(file)
                    ?: throw UnsupportedFormatException("El archivo .zlb está dañado o no es válido.")
                if (zlbHeader.isEncrypted && password.isEmpty()) {
                    OpenedArchiveInfo(
                        localFile = file,
                        sourceUri = sourceUri,
                        displayName = displayName,
                        format = ArchiveFormat.ZLB,
                        archiveSizeBytes = file.length(),
                        totalUncompressedBytes = 0L,
                        isEncrypted = true,
                        entries = emptyList(),
                        activePassword = ""
                    )
                } else {
                    readTarArchiveInfo(
                        file = file,
                        sourceUri = sourceUri,
                        displayName = displayName,
                        format = ArchiveFormat.ZLB,
                        compressed = zlbHeader.isCompressed,
                        isEncrypted = zlbHeader.isEncrypted,
                        password = password
                    )
                }
            }

            ArchiveFormat.TAR -> readTarArchiveInfo(file, sourceUri, displayName, ArchiveFormat.TAR, compressed = false)
            ArchiveFormat.TAR_GZ -> readTarArchiveInfo(file, sourceUri, displayName, ArchiveFormat.TAR_GZ, compressed = true)
            ArchiveFormat.TAR_XZ -> readTarArchiveInfo(file, sourceUri, displayName, ArchiveFormat.TAR_XZ, compressed = true)
            ArchiveFormat.GZ, ArchiveFormat.XZ -> {
                val innerName = FormatUtils.stripArchiveExtension(displayName)
                OpenedArchiveInfo(
                    localFile = file,
                    sourceUri = sourceUri,
                    displayName = displayName,
                    format = resolvedFormat,
                    archiveSizeBytes = file.length(),
                    totalUncompressedBytes = file.length(),
                    isEncrypted = false,
                    entries = listOf(
                        ArchiveEntryInfo(
                            path = innerName,
                            name = innerName,
                            isDirectory = false,
                            sizeBytes = 0L,
                            compressedSizeBytes = file.length(),
                            lastModifiedMillis = file.lastModified(),
                            isEncrypted = false
                        )
                    )
                )
            }
        }
    }

    private fun openTarPayloadInputStream(file: File, format: ArchiveFormat, password: String): InputStream {
        return when (format) {
            ArchiveFormat.TAR -> BufferedInputStream(FileInputStream(file), BUFFER_SIZE)
            ArchiveFormat.TAR_GZ -> GZIPInputStream(BufferedInputStream(FileInputStream(file), BUFFER_SIZE), BUFFER_SIZE)
            ArchiveFormat.TAR_XZ -> XZInputStream(BufferedInputStream(FileInputStream(file), BUFFER_SIZE))
            ArchiveFormat.ZLB -> ZlbCodec.openPayloadInputStream(file, password).second
            else -> throw UnsupportedFormatException("Formato TAR no compatible.")
        }
    }

    private fun openSinglePayloadInputStream(file: File, format: ArchiveFormat): InputStream {
        return when (format) {
            ArchiveFormat.GZ -> GZIPInputStream(BufferedInputStream(FileInputStream(file), BUFFER_SIZE), BUFFER_SIZE)
            ArchiveFormat.XZ -> XZInputStream(BufferedInputStream(FileInputStream(file), BUFFER_SIZE))
            else -> throw UnsupportedFormatException("Formato comprimido no compatible.")
        }
    }

    private fun readTarArchiveInfo(
        file: File,
        sourceUri: Uri?,
        displayName: String,
        format: ArchiveFormat,
        compressed: Boolean,
        isEncrypted: Boolean = false,
        password: String = ""
    ): OpenedArchiveInfo {
        val entries = mutableListOf<ArchiveEntryInfo>()
        openTarPayloadInputStream(file, format, password).use { tarStream ->
            TarCodec.readEntries(tarStream) { header, _ ->
                val normalized = header.name.replace('\\', '/').trimStart('/').trimEnd('/')
                if (normalized.isNotEmpty()) {
                    entries.add(
                        ArchiveEntryInfo(
                            path = if (header.isDirectory) "$normalized/" else normalized,
                            name = normalized.substringAfterLast('/', normalized),
                            isDirectory = header.isDirectory,
                            sizeBytes = header.size.coerceAtLeast(0L),
                            compressedSizeBytes = if (compressed) 0L else header.size.coerceAtLeast(0L),
                            lastModifiedMillis = header.lastModifiedMillis,
                            isEncrypted = isEncrypted
                        )
                    )
                }
            }
        }
        val sorted = entries.sortedWith(compareByDescending<ArchiveEntryInfo> { it.isDirectory }.thenBy { it.path.lowercase() })
        return OpenedArchiveInfo(
            localFile = file,
            sourceUri = sourceUri,
            displayName = displayName,
            format = format,
            archiveSizeBytes = file.length(),
            totalUncompressedBytes = sorted.filterNot { it.isDirectory }.sumOf { it.sizeBytes },
            isEncrypted = isEncrypted,
            entries = sorted
        )
    }

    suspend fun extractToTree(
        archive: OpenedArchiveInfo,
        destinationTreeUri: Uri,
        selectedPaths: Set<String>?,
        password: String,
        onProgress: (CompressionProgress) -> Unit
    ): ExtractionResult = withContext(Dispatchers.IO) {
        val startedAt = System.currentTimeMillis()
        val destFolderName = queryDocById(destinationTreeUri, DocumentsContract.getTreeDocumentId(destinationTreeUri))?.first
            ?: "carpeta seleccionada"
        val subFolderName = FormatUtils.sanitizeFileName(FormatUtils.stripArchiveExtension(archive.displayName))
        val targetTreeRootDocId = DocumentsContract.getTreeDocumentId(destinationTreeUri)
        val rootFolderId = if ((selectedPaths == null || selectedPaths.size > 1) && archive.fileCount > 1) {
            createOrFindDirectory(destinationTreeUri, targetTreeRootDocId, subFolderName)
        } else {
            targetTreeRootDocId
        }
        val dirCache = mutableMapOf<String, String>("" to rootFolderId)
        val filterSet = selectedPaths?.map { it.trimEnd('/') }?.toSet()
        val totalItems = archive.entries.count { !it.isDirectory && shouldExtract(it.path, filterSet) }.coerceAtLeast(1)
        val totalBytes = archive.entries.filter { !it.isDirectory && shouldExtract(it.path, filterSet) }.sumOf { it.sizeBytes }
        val tracker = ProgressTracker(
            title = "Extrayendo ${archive.format.label}…",
            totalBytes = totalBytes,
            totalItems = totalItems,
            onProgress = onProgress
        )

        var extractedCount = 0
        when (archive.format) {
            ArchiveFormat.ZIP, ArchiveFormat.CBZ -> {
                val zip = if (password.isNotEmpty()) ZipFile(archive.localFile, password.toCharArray()) else ZipFile(archive.localFile)
                try {
                    val headers = zip.fileHeaders
                    for (header in headers) {
                        currentCoroutineContext().ensureActive()
                        if (header.isDirectory) continue
                        val safeRel = FormatUtils.sanitizeRelativePath(header.fileName) ?: continue
                        if (!shouldExtract(safeRel, filterSet)) continue
                        tracker.beginItem(safeRel.substringAfterLast('/'), extractedCount)
                        val docUri = createTargetDocument(destinationTreeUri, dirCache, safeRel)
                        zip.getInputStream(header).use { input ->
                            context.contentResolver.openOutputStream(docUri, "w")?.use { rawOut ->
                                BufferedOutputStream(rawOut, BUFFER_SIZE).use { output ->
                                    copyWithProgress(BufferedInputStream(input, BUFFER_SIZE), output) {
                                        tracker.addBytes(it)
                                    }
                                    output.flush()
                                }
                            }
                        }
                        extractedCount++
                    }
                } catch (e: ZipException) {
                    if (e.type == ZipException.Type.WRONG_PASSWORD) {
                        throw WrongPasswordException()
                    }
                    throw e
                }
            }

            ArchiveFormat.TAR, ArchiveFormat.TAR_GZ, ArchiveFormat.TAR_XZ, ArchiveFormat.ZLB -> {
                val job = currentCoroutineContext()[Job]
                val saveEachAsZip = archive.format == ArchiveFormat.ZLB
                openTarPayloadInputStream(archive.localFile, archive.format, password).use { stream ->
                    TarCodec.readEntries(stream) { header, dataStream ->
                        job?.ensureActive()
                        if (header.isDirectory) return@readEntries
                        val safeRel = FormatUtils.sanitizeRelativePath(header.name) ?: return@readEntries
                        if (!shouldExtract(safeRel, filterSet)) return@readEntries
                        val originalName = safeRel.substringAfterLast('/')
                        val entryDir = safeRel.substringBeforeLast('/', "")
                        val shouldWrap = saveEachAsZip && ZlbCodec.shouldWrapAsCompressedFile(originalName)
                        val targetName = if (shouldWrap) ZlbCodec.compressedEntryFileName(originalName) else originalName
                        val targetRel = if (entryDir.isEmpty()) targetName else "$entryDir/$targetName"
                        tracker.beginItem(targetName, extractedCount)
                        val docUri = createTargetDocument(destinationTreeUri, dirCache, targetRel)
                        context.contentResolver.openOutputStream(docUri, "w")?.use { rawOut ->
                            if (shouldWrap) {
                                ZlbCodec.writeSingleEntryAsZip(
                                    entryName = originalName,
                                    source = dataStream,
                                    destination = rawOut,
                                    checkActive = { job?.ensureActive() },
                                    onSourceBytes = { tracker.addBytes(it) }
                                )
                            } else {
                                BufferedOutputStream(rawOut, BUFFER_SIZE).use { output ->
                                    copyWithProgressBlocking(dataStream, output, job) {
                                        tracker.addBytes(it)
                                    }
                                    output.flush()
                                }
                            }
                        }
                        extractedCount++
                    }
                }
            }

            ArchiveFormat.GZ, ArchiveFormat.XZ -> {
                val outName = FormatUtils.sanitizeFileName(FormatUtils.stripArchiveExtension(archive.displayName))
                tracker.beginItem(outName, 0)
                val docUri = createTargetDocument(destinationTreeUri, dirCache, outName)
                openSinglePayloadInputStream(archive.localFile, archive.format).use { input ->
                    context.contentResolver.openOutputStream(docUri, "w")?.use { rawOut ->
                        BufferedOutputStream(rawOut, BUFFER_SIZE).use { output ->
                            copyWithProgress(input, output) {
                                tracker.addBytes(it)
                            }
                            output.flush()
                        }
                    }
                }
                extractedCount = 1
            }
        }

        val label = if (rootFolderId != targetTreeRootDocId) "$destFolderName/$subFolderName" else destFolderName
        ExtractionResult(
            archiveName = archive.displayName,
            extractedFileCount = extractedCount,
            extractedBytes = tracker.processedBytes,
            destinationLabel = label,
            elapsedMillis = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L),
            savedCompressedPerFile = archive.format == ArchiveFormat.ZLB
        )
    }

    suspend fun extractSingleEntryToCache(
        archive: OpenedArchiveInfo,
        entry: ArchiveEntryInfo,
        password: String
    ): File = withContext(Dispatchers.IO) {
        val safeRel = FormatUtils.sanitizeRelativePath(entry.path)
            ?: throw IllegalArgumentException("Ruta de archivo no válida")
        val target = File(extractedCacheDir, "${System.currentTimeMillis()}_${safeRel.substringAfterLast('/')}")

        when (archive.format) {
            ArchiveFormat.ZIP, ArchiveFormat.CBZ -> {
                val zip = if (password.isNotEmpty()) ZipFile(archive.localFile, password.toCharArray()) else ZipFile(archive.localFile)
                val header = zip.fileHeaders.firstOrNull {
                    FormatUtils.sanitizeRelativePath(it.fileName) == safeRel
                } ?: throw IllegalStateException("Archivo no encontrado dentro del ZIP")
                try {
                    zip.getInputStream(header).use { input ->
                        BufferedOutputStream(FileOutputStream(target), BUFFER_SIZE).use { output ->
                            input.copyTo(output, BUFFER_SIZE)
                        }
                    }
                } catch (e: ZipException) {
                    target.delete()
                    if (e.type == ZipException.Type.WRONG_PASSWORD) throw WrongPasswordException()
                    throw e
                }
            }

            ArchiveFormat.TAR, ArchiveFormat.TAR_GZ, ArchiveFormat.TAR_XZ, ArchiveFormat.ZLB -> {
                var found = false
                try {
                    openTarPayloadInputStream(archive.localFile, archive.format, password).use { stream ->
                        TarCodec.readEntries(stream) { header, data ->
                            if (!found && !header.isDirectory && FormatUtils.sanitizeRelativePath(header.name) == safeRel) {
                                BufferedOutputStream(FileOutputStream(target), BUFFER_SIZE).use { out ->
                                    data.copyTo(out, BUFFER_SIZE)
                                }
                                found = true
                            }
                        }
                    }
                } catch (e: WrongPasswordException) {
                    target.delete()
                    throw e
                }
                if (!found) {
                    target.delete()
                    throw IllegalStateException("Archivo no encontrado dentro del contenedor")
                }
            }

            ArchiveFormat.GZ, ArchiveFormat.XZ -> {
                openSinglePayloadInputStream(archive.localFile, archive.format).use { input ->
                    BufferedOutputStream(FileOutputStream(target), BUFFER_SIZE).use { output ->
                        input.copyTo(output, BUFFER_SIZE)
                    }
                }
            }
        }
        target
    }

    suspend fun verifyIntegrity(archive: OpenedArchiveInfo, password: String): IntegrityCheckState =
        withContext(Dispatchers.IO) {
            try {
                when (archive.format) {
                    ArchiveFormat.ZIP, ArchiveFormat.CBZ -> {
                        val zip = if (password.isNotEmpty()) {
                            ZipFile(archive.localFile, password.toCharArray())
                        } else {
                            ZipFile(archive.localFile)
                        }
                        if (!zip.isValidZipFile) {
                            return@withContext IntegrityCheckState.Invalid("Estructura ZIP dañada o incompleta.")
                        }
                        val drain = ByteArray(BUFFER_SIZE)
                        var count = 0
                        for (header in zip.fileHeaders) {
                            currentCoroutineContext().ensureActive()
                            if (header.isDirectory) continue
                            zip.getInputStream(header).use { input ->
                                while (input.read(drain) >= 0) {
                                    currentCoroutineContext().ensureActive()
                                }
                            }
                            count++
                        }
                        IntegrityCheckState.Valid(count)
                    }

                    ArchiveFormat.TAR, ArchiveFormat.TAR_GZ, ArchiveFormat.TAR_XZ, ArchiveFormat.ZLB -> {
                        val job = currentCoroutineContext()[Job]
                        val drain = ByteArray(BUFFER_SIZE)
                        var count = 0
                        openTarPayloadInputStream(archive.localFile, archive.format, password).use { tarStream ->
                            TarCodec.readEntries(tarStream) { header, data ->
                                job?.ensureActive()
                                if (!header.isDirectory) {
                                    while (data.read(drain) >= 0) {
                                        job?.ensureActive()
                                    }
                                    count++
                                }
                            }
                        }
                        IntegrityCheckState.Valid(count)
                    }

                    ArchiveFormat.GZ, ArchiveFormat.XZ -> {
                        val drain = ByteArray(BUFFER_SIZE)
                        openSinglePayloadInputStream(archive.localFile, archive.format).use { input ->
                            while (input.read(drain) >= 0) {
                                currentCoroutineContext().ensureActive()
                            }
                        }
                        IntegrityCheckState.Valid(1)
                    }
                }
            } catch (_: WrongPasswordException) {
                IntegrityCheckState.Invalid("Contraseña incorrecta para verificar este archivo.")
            } catch (e: ZipException) {
                if (e.type == ZipException.Type.WRONG_PASSWORD) {
                    IntegrityCheckState.Invalid("Contraseña incorrecta para verificar este ZIP.")
                } else {
                    IntegrityCheckState.Invalid(e.localizedMessage ?: "El archivo ZIP está dañado.")
                }
            } catch (e: Exception) {
                IntegrityCheckState.Invalid(e.localizedMessage ?: "No se pudo verificar el archivo.")
            }
        }

    suspend fun copyFileToUri(sourceFile: File, destinationUri: Uri) = withContext(Dispatchers.IO) {
        context.contentResolver.openOutputStream(destinationUri, "w")?.use { rawOut ->
            BufferedOutputStream(rawOut, BUFFER_SIZE).use { bufferedOut ->
                BufferedInputStream(FileInputStream(sourceFile), BUFFER_SIZE).use { input ->
                    input.copyTo(bufferedOut, BUFFER_SIZE)
                }
                bufferedOut.flush()
            }
        } ?: throw IllegalStateException("No se pudo guardar en la ubicación elegida")
    }

    suspend fun copyVolumesToTree(volumeFiles: List<File>, treeUri: Uri): Int = withContext(Dispatchers.IO) {
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val rootDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
        var saved = 0
        for (file in volumeFiles) {
            currentCoroutineContext().ensureActive()
            val mime = FormatUtils.mediaStoreMimeType(file.name)
            val created = DocumentsContract.createDocument(context.contentResolver, rootDocUri, mime, file.name)
                ?: throw IllegalStateException("No se pudo crear ${file.name}")
            copyFileToUri(file, created)
            saved++
        }
        saved
    }

    private data class SavedPublicInfo(
        val primaryDisplayName: String,
        val displayPath: String,
        val primaryUri: Uri?,
        val savedVolumeCount: Int,
        val totalSavedBytes: Long
    )

    private fun saveVolumesToPublicDownloads(
        volumeFiles: List<File>,
        format: ArchiveFormat
    ): SavedPublicInfo {
        val splitRegex = Regex(".*\\.z\\d{2}$", RegexOption.IGNORE_CASE)
        var primaryName = FormatUtils.ensureExtension(volumeFiles.first().name, format)
        var primaryUri: Uri? = null
        var firstActualPath = "$PUBLIC_DOWNLOAD_PATH_LABEL/$primaryName"
        var hasMainArchive = false
        val savedEntries = mutableListOf<SavedEntry>()
        var totalSavedBytes = 0L

        try {
            volumeFiles.forEach { file ->
                val isSplitPart = splitRegex.matches(file.name)
                val targetName = if (isSplitPart) {
                    file.name
                } else {
                    FormatUtils.ensureExtension(file.name, format)
                }
                val saved = saveFileToPublicDownloads(
                    sourceFile = file,
                    desiredFileName = targetName,
                    subDirectory = ""
                )
                savedEntries.add(saved)
                totalSavedBytes += saved.savedBytes
                if (!isSplitPart && !hasMainArchive) {
                    primaryName = saved.fileName
                    primaryUri = saved.uri
                    firstActualPath = saved.displayPath
                    hasMainArchive = true
                } else if (!hasMainArchive && primaryUri == null) {
                    primaryName = saved.fileName
                    primaryUri = saved.uri
                    firstActualPath = saved.displayPath
                }
            }
        } catch (t: Throwable) {
            // Roll back any already-saved volumes from this batch so originals are never deleted
            // against a partial save and no broken splits remain in Descargas.
            savedEntries.forEach { entry ->
                runCatching {
                    val uri = entry.uri
                    if (uri != null && uri.scheme == "content") {
                        context.contentResolver.delete(uri, null, null)
                    } else if (uri != null && uri.scheme == "file") {
                        uri.path?.let { File(it).delete() }
                    }
                }
            }
            throw t
        }

        val displayPath = if (volumeFiles.size > 1) {
            "$PUBLIC_DOWNLOAD_PATH_LABEL/$primaryName (+${volumeFiles.size - 1} partes)"
        } else {
            firstActualPath
        }
        return SavedPublicInfo(
            primaryDisplayName = primaryName,
            displayPath = displayPath,
            primaryUri = primaryUri,
            savedVolumeCount = savedEntries.size,
            totalSavedBytes = totalSavedBytes
        )
    }

    private data class SavedEntry(
        val fileName: String,
        val displayPath: String,
        val uri: Uri?,
        val savedBytes: Long
    )

    private fun saveFileToPublicDownloads(
        sourceFile: File,
        desiredFileName: String,
        subDirectory: String
    ): SavedEntry {
        val cleanSub = FormatUtils.sanitizeRelativePath(subDirectory).orEmpty()
        val relativeFolder = if (cleanSub.isEmpty()) {
            "$PUBLIC_DOWNLOAD_PATH_LABEL/"
        } else {
            "$PUBLIC_DOWNLOAD_PATH_LABEL/$cleanSub/"
        }

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val mime = FormatUtils.mediaStoreMimeType(desiredFileName)
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, desiredFileName)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, relativeFolder)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val sourceSize = sourceFile.length()
            if (sourceSize <= 0L) {
                throw IllegalStateException("El archivo comprimido quedó vacío antes de guardarse")
            }
            val resolver = context.contentResolver
            val insertedUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("No se pudo guardar $desiredFileName en Descargas")
            try {
                var copiedBytes = 0L
                resolver.openOutputStream(insertedUri, "w")?.use { rawOut ->
                    BufferedOutputStream(rawOut, BUFFER_SIZE).use { bufferedOut ->
                        BufferedInputStream(FileInputStream(sourceFile), BUFFER_SIZE).use { input ->
                            copiedBytes = input.copyTo(bufferedOut, BUFFER_SIZE)
                        }
                        bufferedOut.flush()
                    }
                } ?: throw IllegalStateException("No se pudo abrir flujo de escritura para $desiredFileName")
                if (copiedBytes <= 0L) {
                    throw IllegalStateException("No se escribieron datos al guardar $desiredFileName")
                }
                val doneValues = ContentValues().apply {
                    put(MediaStore.Downloads.IS_PENDING, 0)
                    put(MediaStore.Downloads.SIZE, copiedBytes)
                }
                resolver.update(insertedUri, doneValues, null, null)
                val verified = queryMediaStoreEntry(insertedUri, desiredFileName, relativeFolder)
                SavedEntry(
                    fileName = verified.first,
                    displayPath = "${verified.second.trimEnd('/')}/${verified.first}",
                    uri = insertedUri,
                    savedBytes = copiedBytes
                )
            } catch (t: Throwable) {
                resolver.delete(insertedUri, null, null)
                throw t
            }
        } else {
            val sourceSize = sourceFile.length()
            if (sourceSize <= 0L) {
                throw IllegalStateException("El archivo comprimido quedó vacío antes de guardarse")
            }
            val baseDir = File(
                context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir,
                if (cleanSub.isEmpty()) PUBLIC_DOWNLOAD_SUBDIR else "$PUBLIC_DOWNLOAD_SUBDIR/$cleanSub"
            ).apply { mkdirs() }
            var target = File(baseDir, desiredFileName)
            if (target.exists()) {
                val dot = desiredFileName.indexOf('.')
                val base = if (dot > 0) desiredFileName.substring(0, dot) else desiredFileName
                val ext = if (dot > 0) desiredFileName.substring(dot) else ""
                var i = 1
                while (target.exists()) {
                    target = File(baseDir, "${base}_$i$ext")
                    i++
                }
            }
            try {
                var copiedBytes = 0L
                BufferedInputStream(FileInputStream(sourceFile), BUFFER_SIZE).use { input ->
                    BufferedOutputStream(FileOutputStream(target), BUFFER_SIZE).use { output ->
                        copiedBytes = input.copyTo(output, BUFFER_SIZE)
                        output.flush()
                    }
                }
                if (copiedBytes <= 0L || target.length() != sourceSize) {
                    throw IllegalStateException("No se escribieron todos los datos al guardar $desiredFileName")
                }
                SavedEntry(
                    fileName = target.name,
                    displayPath = target.absolutePath,
                    uri = Uri.fromFile(target),
                    savedBytes = copiedBytes
                )
            } catch (t: Throwable) {
                target.delete()
                throw t
            }
        }
    }

    private fun queryMediaStoreEntry(
        uri: Uri,
        fallbackName: String,
        fallbackRelativePath: String
    ): Pair<String, String> {
        var name = fallbackName
        var rel = fallbackRelativePath
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                context.contentResolver.query(
                    uri,
                    arrayOf(MediaStore.Downloads.DISPLAY_NAME, MediaStore.Downloads.RELATIVE_PATH),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        if (!cursor.isNull(0)) name = cursor.getString(0)
                        if (!cursor.isNull(1)) rel = cursor.getString(1)
                    }
                }
            }
        }
        return name to rel
    }

    private fun writeStreamToPublicDownloads(
        input: InputStream,
        relativeEntryPath: String,
        baseSubFolder: String,
        job: Job?,
        wrapAsCompressedZip: Boolean = false,
        onBytes: (Long) -> Unit
    ) {
        val safeRel = FormatUtils.sanitizeRelativePath(relativeEntryPath) ?: return
        val originalName = safeRel.substringAfterLast('/')
        val shouldWrap = wrapAsCompressedZip && ZlbCodec.shouldWrapAsCompressedFile(originalName)
        val fileName = if (shouldWrap) ZlbCodec.compressedEntryFileName(originalName) else originalName
        val entryDir = safeRel.substringBeforeLast('/', "")
        val combinedSub = listOf(baseSubFolder, entryDir).filter { it.isNotBlank() }.joinToString("/")
        val relativeFolder = if (combinedSub.isEmpty()) {
            "$PUBLIC_DOWNLOAD_PATH_LABEL/"
        } else {
            "$PUBLIC_DOWNLOAD_PATH_LABEL/$combinedSub/"
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val mime = FormatUtils.mediaStoreMimeType(fileName)
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, relativeFolder)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val insertedUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("No se pudo crear $fileName en Descargas")
            try {
                var writtenBytes = 0L
                val rawOut = resolver.openOutputStream(insertedUri, "w")
                    ?: throw IllegalStateException("No se pudo escribir $fileName")
                if (shouldWrap) {
                    writtenBytes = ZlbCodec.writeSingleEntryAsZip(
                        entryName = originalName,
                        source = input,
                        destination = rawOut,
                        checkActive = { job?.ensureActive() },
                        onSourceBytes = onBytes
                    )
                } else {
                    rawOut.use { streamOut ->
                        BufferedOutputStream(streamOut, BUFFER_SIZE).use { bufferedOut ->
                            copyWithProgressBlocking(input, bufferedOut, job) { delta ->
                                writtenBytes += delta
                                onBytes(delta)
                            }
                            bufferedOut.flush()
                        }
                    }
                }
                val doneValues = ContentValues().apply {
                    put(MediaStore.Downloads.IS_PENDING, 0)
                    put(MediaStore.Downloads.SIZE, writtenBytes)
                }
                resolver.update(insertedUri, doneValues, null, null)
            } catch (t: Throwable) {
                resolver.delete(insertedUri, null, null)
                throw t
            }
        } else {
            val baseDir = File(
                context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir,
                if (combinedSub.isEmpty()) PUBLIC_DOWNLOAD_SUBDIR else "$PUBLIC_DOWNLOAD_SUBDIR/$combinedSub"
            ).apply { mkdirs() }
            val target = File(baseDir, fileName)
            try {
                if (shouldWrap) {
                    ZlbCodec.writeSingleEntryAsZip(
                        entryName = originalName,
                        source = input,
                        destination = FileOutputStream(target),
                        checkActive = { job?.ensureActive() },
                        onSourceBytes = onBytes
                    )
                } else {
                    BufferedOutputStream(FileOutputStream(target), BUFFER_SIZE).use { output ->
                        copyWithProgressBlocking(input, output, job, onBytes)
                    }
                }
            } catch (t: Throwable) {
                target.delete()
                throw t
            }
        }
    }

    suspend fun extractToPublicDownloads(
        archive: OpenedArchiveInfo,
        selectedPaths: Set<String>?,
        password: String,
        onProgress: (CompressionProgress) -> Unit
    ): ExtractionResult = withContext(Dispatchers.IO) {
        val startedAt = System.currentTimeMillis()
        val job = currentCoroutineContext()[Job]
        val subFolderName = if ((selectedPaths == null || selectedPaths.size > 1) && archive.fileCount > 1) {
            FormatUtils.sanitizeFileName(FormatUtils.stripArchiveExtension(archive.displayName))
        } else {
            ""
        }
        val filterSet = selectedPaths?.map { it.trimEnd('/') }?.toSet()
        val totalItems = archive.entries.count { !it.isDirectory && shouldExtract(it.path, filterSet) }.coerceAtLeast(1)
        val totalBytes = archive.entries.filter { !it.isDirectory && shouldExtract(it.path, filterSet) }.sumOf { it.sizeBytes }
        val tracker = ProgressTracker(
            title = "Extrayendo en Descargas…",
            totalBytes = totalBytes,
            totalItems = totalItems,
            onProgress = onProgress
        )

        var extractedCount = 0
        when (archive.format) {
            ArchiveFormat.ZIP, ArchiveFormat.CBZ -> {
                val zip = if (password.isNotEmpty()) ZipFile(archive.localFile, password.toCharArray()) else ZipFile(archive.localFile)
                try {
                    for (header in zip.fileHeaders) {
                        job?.ensureActive()
                        if (header.isDirectory) continue
                        val safeRel = FormatUtils.sanitizeRelativePath(header.fileName) ?: continue
                        if (!shouldExtract(safeRel, filterSet)) continue
                        tracker.beginItem(safeRel.substringAfterLast('/'), extractedCount)
                        zip.getInputStream(header).use { input ->
                            writeStreamToPublicDownloads(
                                input = BufferedInputStream(input, BUFFER_SIZE),
                                relativeEntryPath = safeRel,
                                baseSubFolder = subFolderName,
                                job = job,
                                onBytes = { tracker.addBytes(it) }
                            )
                        }
                        extractedCount++
                    }
                } catch (e: ZipException) {
                    if (e.type == ZipException.Type.WRONG_PASSWORD) {
                        throw WrongPasswordException()
                    }
                    throw e
                }
            }

            ArchiveFormat.TAR, ArchiveFormat.TAR_GZ, ArchiveFormat.TAR_XZ, ArchiveFormat.ZLB -> {
                val saveEachAsZip = archive.format == ArchiveFormat.ZLB
                openTarPayloadInputStream(archive.localFile, archive.format, password).use { stream ->
                    TarCodec.readEntries(stream) { header, dataStream ->
                        job?.ensureActive()
                        if (header.isDirectory) return@readEntries
                        val safeRel = FormatUtils.sanitizeRelativePath(header.name) ?: return@readEntries
                        if (!shouldExtract(safeRel, filterSet)) return@readEntries
                        val originalName = safeRel.substringAfterLast('/')
                        val displayItemName = if (saveEachAsZip) ZlbCodec.compressedEntryFileName(originalName) else originalName
                        tracker.beginItem(displayItemName, extractedCount)
                        writeStreamToPublicDownloads(
                            input = dataStream,
                            relativeEntryPath = safeRel,
                            baseSubFolder = subFolderName,
                            job = job,
                            wrapAsCompressedZip = saveEachAsZip,
                            onBytes = { tracker.addBytes(it) }
                        )
                        extractedCount++
                    }
                }
            }

            ArchiveFormat.GZ, ArchiveFormat.XZ -> {
                val outName = FormatUtils.sanitizeFileName(FormatUtils.stripArchiveExtension(archive.displayName))
                tracker.beginItem(outName, 0)
                openSinglePayloadInputStream(archive.localFile, archive.format).use { input ->
                    writeStreamToPublicDownloads(
                        input = input,
                        relativeEntryPath = outName,
                        baseSubFolder = subFolderName,
                        job = job,
                        onBytes = { tracker.addBytes(it) }
                    )
                }
                extractedCount = 1
            }
        }

        val label = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (subFolderName.isEmpty()) PUBLIC_DOWNLOAD_PATH_LABEL else "$PUBLIC_DOWNLOAD_PATH_LABEL/$subFolderName"
        } else {
            val baseDir = File(
                context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir,
                if (subFolderName.isEmpty()) PUBLIC_DOWNLOAD_SUBDIR else "$PUBLIC_DOWNLOAD_SUBDIR/$subFolderName"
            )
            baseDir.absolutePath
        }

        ExtractionResult(
            archiveName = archive.displayName,
            extractedFileCount = extractedCount,
            extractedBytes = tracker.processedBytes,
            destinationLabel = label,
            elapsedMillis = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L),
            savedCompressedPerFile = archive.format == ArchiveFormat.ZLB
        )
    }

    private fun shouldExtract(relativePath: String, filterSet: Set<String>?): Boolean {
        if (filterSet == null) return true
        val norm = relativePath.trimEnd('/')
        return filterSet.any { target -> norm == target || norm.startsWith("$target/") }
    }

    private fun createTargetDocument(
        treeUri: Uri,
        dirCache: MutableMap<String, String>,
        safeRelativePath: String
    ): Uri {
        val parts = safeRelativePath.split('/')
        val fileName = parts.last()
        var currentKey = ""
        var parentId = dirCache.getValue("")

        for (i in 0 until parts.size - 1) {
            val segment = parts[i]
            val nextKey = if (currentKey.isEmpty()) segment else "$currentKey/$segment"
            val cached = dirCache[nextKey]
            parentId = if (cached != null) {
                cached
            } else {
                val created = createOrFindDirectory(treeUri, parentId, segment)
                dirCache[nextKey] = created
                created
            }
            currentKey = nextKey
        }

        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentId)
        val mime = FormatUtils.guessMimeType(fileName)
        return DocumentsContract.createDocument(context.contentResolver, parentUri, mime, fileName)
            ?: throw IllegalStateException("No se pudo crear $fileName")
    }

    private fun createOrFindDirectory(treeUri: Uri, parentDocId: String, name: String): String {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        context.contentResolver.query(
            childrenUri,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE
            ),
            null,
            null,
            null
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val existingName = cursor.getString(1)
                val existingMime = cursor.getString(2)
                if (existingName == name && existingMime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    return cursor.getString(0)
                }
            }
        }
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
        val created = DocumentsContract.createDocument(
            context.contentResolver,
            parentUri,
            DocumentsContract.Document.MIME_TYPE_DIR,
            name
        ) ?: throw IllegalStateException("No se pudo crear la carpeta $name")
        return DocumentsContract.getDocumentId(created)
    }

    private fun deduplicatePaths(items: List<SourceItem>): List<SourceItem> {
        val used = mutableSetOf<String>()
        return items.map { item ->
            val raw = FormatUtils.sanitizeRelativePath(item.relativePath) ?: item.displayName
            if (used.add(raw)) {
                item.copy(relativePath = raw)
            } else {
                val dir = raw.substringBeforeLast('/', "")
                val fileName = raw.substringAfterLast('/')
                val dot = fileName.lastIndexOf('.')
                val base = if (dot > 0) fileName.substring(0, dot) else fileName
                val ext = if (dot > 0) fileName.substring(dot) else ""
                var counter = 1
                var candidate: String
                do {
                    val numbered = "${base}_$counter$ext"
                    candidate = if (dir.isEmpty()) numbered else "$dir/$numbered"
                    counter++
                } while (!used.add(candidate))
                item.copy(relativePath = candidate)
            }
        }
    }

    private fun uniqueOutputFile(fileName: String): File {
        var file = File(archivesDir, fileName)
        if (!file.exists()) return file
        val dot = fileName.indexOf('.')
        val base = if (dot > 0) fileName.substring(0, dot) else fileName
        val ext = if (dot > 0) fileName.substring(dot) else ""
        var i = 1
        while (file.exists()) {
            file = File(archivesDir, "${base}_$i$ext")
            i++
        }
        return file
    }

    private fun queryDisplayMeta(uri: Uri): Pair<String, Long> {
        var name = ""
        var size = 0L
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) name = cursor.getString(nameIdx)
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
                }
            }
        }
        if (name.isBlank()) {
            name = uri.lastPathSegment?.substringAfterLast('/') ?: ""
        }
        return name to size.coerceAtLeast(0L)
    }

    private fun queryDocById(treeUri: Uri, docId: String): Pair<String, Long>? {
        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
        return runCatching {
            context.contentResolver.query(
                docUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val name = if (!cursor.isNull(0)) cursor.getString(0) else ""
                    val size = if (!cursor.isNull(1)) cursor.getLong(1) else 0L
                    name to size
                } else null
            }
        }.getOrNull()
    }

    private fun sniffFormat(uri: Uri): ArchiveFormat? {
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val header = ByteArray(6)
                val n = stream.read(header)
                sniffHeaderBytes(header, n)
            }
        }.getOrNull()
    }

    private fun sniffFormat(file: File): ArchiveFormat? {
        return runCatching {
            FileInputStream(file).use { stream ->
                val header = ByteArray(6)
                val n = stream.read(header)
                sniffHeaderBytes(header, n)
            }
        }.getOrNull()
    }

    private fun sniffHeaderBytes(header: ByteArray, read: Int): ArchiveFormat? {
        if (read >= 4 && ZlbCodec.peekHeader(header)) {
            return ArchiveFormat.ZLB
        }
        if (read >= 2 && header[0] == 0x50.toByte() && header[1] == 0x4B.toByte()) {
            return ArchiveFormat.ZIP
        }
        if (read >= 6 &&
            header[0] == 0xFD.toByte() &&
            header[1] == 0x37.toByte() &&
            header[2] == 0x7A.toByte() &&
            header[3] == 0x58.toByte() &&
            header[4] == 0x5A.toByte() &&
            header[5] == 0x00.toByte()
        ) {
            return ArchiveFormat.TAR_XZ
        }
        if (read >= 2 && header[0] == 0x1F.toByte() && header[1] == 0x8B.toByte()) {
            return ArchiveFormat.TAR_GZ
        }
        return null
    }

    private fun toDeflaterLevel(strength: CompressionStrength): Int = when (strength) {
        CompressionStrength.STORE -> Deflater.NO_COMPRESSION
        CompressionStrength.FAST -> Deflater.BEST_SPEED
        CompressionStrength.NORMAL -> Deflater.DEFAULT_COMPRESSION
        CompressionStrength.MAXIMUM -> Deflater.BEST_COMPRESSION
    }

    private fun toLzma2Options(strength: CompressionStrength): LZMA2Options {
        val preset = when (strength) {
            CompressionStrength.STORE -> 0
            CompressionStrength.FAST -> 1
            CompressionStrength.NORMAL -> 4
            CompressionStrength.MAXIMUM -> 6
        }
        return LZMA2Options(preset)
    }

    private suspend fun copyWithProgress(
        input: InputStream,
        output: OutputStream,
        onBytes: (Long) -> Unit
    ) {
        copyWithProgressBlocking(input, output, currentCoroutineContext()[Job], onBytes)
    }

    private fun copyWithProgressBlocking(
        input: InputStream,
        output: OutputStream,
        job: Job?,
        onBytes: (Long) -> Unit
    ) {
        val buf = ByteArray(BUFFER_SIZE)
        while (true) {
            job?.ensureActive()
            val read = input.read(buf)
            if (read <= 0) break
            output.write(buf, 0, read)
            onBytes(read.toLong())
        }
        output.flush()
    }

    private class LeveledGzipOutputStream(
        out: OutputStream,
        bufferSize: Int,
        level: Int
    ) : GZIPOutputStream(out, bufferSize) {
        init {
            def.setLevel(level)
        }
    }

    private class CountingInputStream(
        delegate: InputStream,
        private val onBytes: (Long) -> Unit
    ) : FilterInputStream(delegate) {
        override fun read(): Int {
            val b = super.read()
            if (b >= 0) onBytes(1L)
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = super.read(b, off, len)
            if (n > 0) onBytes(n.toLong())
            return n
        }
    }

    private class ProgressTracker(
        private val title: String,
        private val totalBytes: Long,
        private val totalItems: Int,
        private val onProgress: (CompressionProgress) -> Unit
    ) {
        private val startMillis = System.currentTimeMillis()
        private var lastEmitMillis = 0L
        private var currentFile = ""
        private var processedItems = 0
        var processedBytes = 0L
            private set

        fun beginItem(fileName: String, index: Int) {
            currentFile = fileName
            processedItems = index + 1
            emit(force = true)
        }

        fun addBytes(delta: Long) {
            processedBytes += delta
            emit(force = false)
        }

        private fun emit(force: Boolean) {
            val now = System.currentTimeMillis()
            if (!force && now - lastEmitMillis < 80L) return
            lastEmitMillis = now
            val elapsedSec = ((now - startMillis).coerceAtLeast(1L)) / 1000.0
            val speed = (processedBytes / elapsedSec).toLong()
            onProgress(
                CompressionProgress(
                    title = title,
                    currentFile = currentFile,
                    processedBytes = processedBytes,
                    totalBytes = totalBytes,
                    processedItems = processedItems,
                    totalItems = totalItems,
                    bytesPerSecond = speed
                )
            )
        }
    }

    companion object {
        private const val BUFFER_SIZE = 64 * 1024
        const val PUBLIC_DOWNLOAD_SUBDIR = "ZipLibre"
        val PUBLIC_DOWNLOAD_PATH_LABEL: String
            get() = "${Environment.DIRECTORY_DOWNLOADS}/$PUBLIC_DOWNLOAD_SUBDIR"
    }
}
