package com.example.archive

import java.io.BufferedInputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets

/**
 * Lightweight, pure-Kotlin POSIX USTAR TAR reader and writer supporting
 * GNU LongLink (`././@LongLink`, type `'L'`) for paths longer than 100 bytes.
 * Works natively on Android API 24+ without external native dependencies.
 */
object TarCodec {
    private const val BLOCK_SIZE = 512
    private const val TYPE_FILE: Byte = '0'.code.toByte()
    private const val TYPE_FILE_OLD: Byte = 0
    private const val TYPE_DIR: Byte = '5'.code.toByte()
    private const val TYPE_GNU_LONG_NAME: Byte = 'L'.code.toByte()

    data class TarEntryHeader(
        val name: String,
        val size: Long,
        val lastModifiedMillis: Long,
        val isDirectory: Boolean
    )

    class TarWriter(private val out: OutputStream) {
        private val zeroBlock = ByteArray(BLOCK_SIZE)
        private val copyBuffer = ByteArray(64 * 1024)

        fun addFile(
            relativePath: String,
            size: Long,
            lastModifiedMillis: Long,
            source: InputStream,
            onBytesCopied: (Long) -> Unit = {}
        ) {
            val cleanPath = FormatUtils.sanitizeRelativePath(relativePath) ?: return
            val pathBytes = cleanPath.toByteArray(StandardCharsets.UTF_8)
            if (pathBytes.size > 100) {
                writeGnuLongName(pathBytes)
            }
            val header = buildHeader(
                nameBytes = pathBytes,
                size = size,
                modTimeSeconds = (lastModifiedMillis / 1000L).coerceAtLeast(0L),
                typeFlag = TYPE_FILE,
                mode = 0b110_100_100 // 0644
            )
            out.write(header)

            var written = 0L
            while (written < size) {
                val toRead = minOf(copyBuffer.size.toLong(), size - written).toInt()
                val read = source.read(copyBuffer, 0, toRead)
                if (read <= 0) break
                out.write(copyBuffer, 0, read)
                written += read
                onBytesCopied(read.toLong())
            }
            // Pad missing bytes if stream was shorter than reported size
            if (written < size) {
                var remaining = size - written
                while (remaining > 0) {
                    val pad = minOf(zeroBlock.size.toLong(), remaining).toInt()
                    out.write(zeroBlock, 0, pad)
                    remaining -= pad
                }
            }
            val remainder = (size % BLOCK_SIZE).toInt()
            if (remainder != 0) {
                out.write(zeroBlock, 0, BLOCK_SIZE - remainder)
            }
        }

        fun finish() {
            // Standard TAR ends with two 512-byte zero blocks
            out.write(zeroBlock)
            out.write(zeroBlock)
            out.flush()
        }

        private fun writeGnuLongName(fullNameBytes: ByteArray) {
            val payload = fullNameBytes + byteArrayOf(0)
            val header = buildHeader(
                nameBytes = "././@LongLink".toByteArray(StandardCharsets.US_ASCII),
                size = payload.size.toLong(),
                modTimeSeconds = 0L,
                typeFlag = TYPE_GNU_LONG_NAME,
                mode = 0b110_100_100
            )
            out.write(header)
            out.write(payload)
            val remainder = payload.size % BLOCK_SIZE
            if (remainder != 0) {
                out.write(zeroBlock, 0, BLOCK_SIZE - remainder)
            }
        }

        private fun buildHeader(
            nameBytes: ByteArray,
            size: Long,
            modTimeSeconds: Long,
            typeFlag: Byte,
            mode: Int
        ): ByteArray {
            val header = ByteArray(BLOCK_SIZE)
            val nameLen = minOf(nameBytes.size, 100)
            System.arraycopy(nameBytes, 0, header, 0, nameLen)
            writeOctal(mode.toLong(), header, 100, 8)
            writeOctal(0L, header, 108, 8) // uid
            writeOctal(0L, header, 116, 8) // gid
            writeOctal(size, header, 124, 12)
            writeOctal(modTimeSeconds, header, 136, 12)
            // Checksum field filled with ASCII spaces during computation
            for (i in 148 until 156) header[i] = ' '.code.toByte()
            header[156] = typeFlag
            val magic = "ustar\u0000".toByteArray(StandardCharsets.US_ASCII)
            System.arraycopy(magic, 0, header, 257, magic.size)
            val version = "00".toByteArray(StandardCharsets.US_ASCII)
            System.arraycopy(version, 0, header, 263, version.size)

            var checksum = 0L
            for (b in header) checksum += (b.toInt() and 0xFF)
            writeChecksumOctal(checksum, header, 148, 8)
            return header
        }

        private fun writeOctal(value: Long, buffer: ByteArray, offset: Int, length: Int) {
            var v = value.coerceAtLeast(0L)
            var idx = offset + length - 1
            buffer[idx--] = 0
            while (idx >= offset) {
                buffer[idx--] = ('0'.code + (v and 7L).toInt()).toByte()
                v = v ushr 3
            }
        }

        private fun writeChecksumOctal(value: Long, buffer: ByteArray, offset: Int, length: Int) {
            var v = value.coerceAtLeast(0L)
            buffer[offset + length - 1] = ' '.code.toByte()
            buffer[offset + length - 2] = 0
            var idx = offset + length - 3
            while (idx >= offset) {
                buffer[idx--] = ('0'.code + (v and 7L).toInt()).toByte()
                v = v ushr 3
            }
        }
    }

    /**
     * Iterates over entries in a TAR input stream.
     * The lambda receives the header and a bounded InputStream for that entry's data.
     */
    fun readEntries(
        rawStream: InputStream,
        onEntry: (TarEntryHeader, InputStream) -> Unit
    ) {
        val stream = BufferedInputStream(rawStream, 64 * 1024)
        val header = ByteArray(BLOCK_SIZE)
        var pendingLongName: String? = null

        while (true) {
            val readCount = readFully(stream, header, BLOCK_SIZE)
            if (readCount < BLOCK_SIZE || isAllZero(header)) break

            val typeFlag = header[156]
            val size = parseOctal(header, 124, 12)
            val modTimeMillis = parseOctal(header, 136, 12) * 1000L

            if (typeFlag == TYPE_GNU_LONG_NAME) {
                val nameBytes = ByteArray(size.toInt().coerceAtLeast(0))
                readFully(stream, nameBytes, nameBytes.size)
                skipPadding(stream, size)
                val end = nameBytes.indexOf(0).let { if (it >= 0) it else nameBytes.size }
                pendingLongName = String(nameBytes, 0, end, StandardCharsets.UTF_8)
                continue
            }

            val rawName = pendingLongName ?: parseHeaderName(header)
            pendingLongName = null

            val isDirectory = typeFlag == TYPE_DIR || rawName.endsWith("/")
            val entryHeader = TarEntryHeader(
                name = rawName,
                size = size,
                lastModifiedMillis = modTimeMillis,
                isDirectory = isDirectory
            )

            val isSupported = typeFlag == TYPE_FILE || typeFlag == TYPE_FILE_OLD || typeFlag == TYPE_DIR
            val bounded = BoundedInputStream(stream, if (isDirectory) 0L else size)
            if (isSupported && rawName.isNotBlank()) {
                onEntry(entryHeader, bounded)
            }
            // Ensure remaining bytes of this entry are drained before next header
            drainRemaining(bounded)
            if (!isDirectory) {
                skipPadding(stream, size)
            }
        }
    }

    private fun parseHeaderName(header: ByteArray): String {
        val base = extractString(header, 0, 100)
        val prefix = extractString(header, 345, 155)
        return if (prefix.isNotEmpty()) "$prefix/$base" else base
    }

    private fun extractString(buf: ByteArray, offset: Int, length: Int): String {
        var end = offset
        val limit = offset + length
        while (end < limit && buf[end] != 0.toByte()) end++
        return String(buf, offset, end - offset, StandardCharsets.UTF_8)
    }

    private fun parseOctal(buf: ByteArray, offset: Int, length: Int): Long {
        var result = 0L
        val end = offset + length
        var i = offset
        while (i < end && (buf[i] == ' '.code.toByte() || buf[i] == 0.toByte())) i++
        while (i < end) {
            val b = buf[i]
            if (b == 0.toByte() || b == ' '.code.toByte()) break
            val digit = b.toInt() - '0'.code
            if (digit !in 0..7) break
            result = (result shl 3) or digit.toLong()
            i++
        }
        return result
    }

    private fun isAllZero(block: ByteArray): Boolean {
        for (b in block) if (b != 0.toByte()) return false
        return true
    }

    private fun readFully(input: InputStream, buffer: ByteArray, length: Int): Int {
        var total = 0
        while (total < length) {
            val read = input.read(buffer, total, length - total)
            if (read == -1) break
            total += read
        }
        return total
    }

    private fun skipPadding(input: InputStream, size: Long) {
        val rem = (size % BLOCK_SIZE).toInt()
        if (rem != 0) {
            var toSkip = (BLOCK_SIZE - rem).toLong()
            while (toSkip > 0L) {
                val skipped = input.skip(toSkip)
                if (skipped <= 0L) {
                    if (input.read() == -1) break
                    toSkip--
                } else {
                    toSkip -= skipped
                }
            }
        }
    }

    private fun drainRemaining(stream: BoundedInputStream) {
        val skipBuf = ByteArray(8192)
        while (stream.remaining > 0L) {
            val r = stream.read(skipBuf)
            if (r <= 0) break
        }
    }

    private class BoundedInputStream(
        private val delegate: InputStream,
        var remaining: Long
    ) : InputStream() {
        override fun read(): Int {
            if (remaining <= 0L) return -1
            val b = delegate.read()
            if (b >= 0) remaining--
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (remaining <= 0L) return -1
            val toRead = minOf(len.toLong(), remaining).toInt()
            val count = delegate.read(b, off, toRead)
            if (count > 0) remaining -= count
            return count
        }
    }
}
