package com.example.archive

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Custom ZipLibre (.zlb) binary container codec (v1):
 * - Fixed 8-byte header: "ZLB1" + version(1) + flags(1) + kdfId(1) + reserved(1)
 * - Optional security block (only when FLAG_ENCRYPTED is set):
 *   salt(16) + iterations(4 BE) + baseNonce(8) + chunked AES-256-GCM framing
 * - Data flow on write: caller (TAR) -> DeflaterOutputStream (if compressed) ->
 *   ChunkedGcmOutputStream (if encrypted) -> disk (compress-then-encrypt).
 * - New encrypted ZLB1 files strictly require PBKDF2WithHmacSHA256 (kdfId = 1).
 *   kdfId = 2 (PBKDF2WithHmacSHA1) is kept read-only solely for legacy archives.
 *
 * Works natively on Android API 26+ (read-only legacy SHA-1 on API 24-25) with ~64 KB RAM overhead.
 */
object ZlbCodec {
    private val MAGIC = byteArrayOf('Z'.code.toByte(), 'L'.code.toByte(), 'B'.code.toByte(), '1'.code.toByte())
    private const val VERSION: Byte = 1
    private const val FLAG_ENCRYPTED: Int = 0x01
    private const val FLAG_COMPRESSED: Int = 0x02

    private const val KDF_NONE: Byte = 0
    private const val KDF_PBKDF2_SHA256: Byte = 1
    private const val KDF_PBKDF2_SHA1: Byte = 2

    private const val SALT_SIZE = 16
    private const val BASE_NONCE_SIZE = 8
    private const val GCM_NONCE_SIZE = 12
    private const val GCM_TAG_BITS = 128
    internal const val DEFAULT_ITERATIONS = 600_000
    private const val CHUNK_SIZE = 64 * 1024
    private val ALREADY_COMPRESSED_EXTENSIONS = setOf(
        "zip", "zlb", "cbz", "gz", "tgz", "xz", "txz", "tar", "rar", "7z", "bz2", "zst"
    )

    fun shouldWrapAsCompressedFile(fileName: String): Boolean {
        val lower = fileName.lowercase()
        if (lower.endsWith(".tar.gz") || lower.endsWith(".tar.xz")) return false
        val ext = lower.substringAfterLast('.', "")
        return ext !in ALREADY_COMPRESSED_EXTENSIONS
    }

    fun compressedEntryFileName(fileName: String): String {
        return if (shouldWrapAsCompressedFile(fileName)) "$fileName.zip" else fileName
    }

    /**
     * Streams a single extracted entry directly into a compressed `.zip` file so each
     * extracted item from a `.zlb` container is saved already compressed with zero temp files.
     * Returns the exact total number of compressed bytes written to [destination].
     */
    fun writeSingleEntryAsZip(
        entryName: String,
        source: InputStream,
        destination: OutputStream,
        compressionLevel: Int = Deflater.DEFAULT_COMPRESSION,
        checkActive: () -> Unit = {},
        onSourceBytes: (Long) -> Unit = {}
    ): Long {
        val countingOut = CountingOutputStream(BufferedOutputStream(destination, CHUNK_SIZE))
        ZipOutputStream(countingOut).use { zos ->
            zos.setLevel(compressionLevel)
            val cleanEntryName = entryName.substringAfterLast('/').ifBlank { "archivo" }
            zos.putNextEntry(ZipEntry(cleanEntryName))
            val buffer = ByteArray(CHUNK_SIZE)
            while (true) {
                checkActive()
                val read = source.read(buffer)
                if (read <= 0) break
                zos.write(buffer, 0, read)
                onSourceBytes(read.toLong())
            }
            zos.closeEntry()
            zos.finish()
        }
        return countingOut.count
    }

    private class CountingOutputStream(private val target: OutputStream) : OutputStream() {
        var count: Long = 0L
            private set

        override fun write(b: Int) {
            target.write(b)
            count++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            target.write(b, off, len)
            count += len.toLong()
        }

        override fun flush() {
            target.flush()
        }

        override fun close() {
            target.close()
        }
    }

    data class ZlbHeader(
        val version: Int,
        val isEncrypted: Boolean,
        val isCompressed: Boolean,
        val kdfId: Byte,
        val rawBytes: ByteArray
    )

    fun isZlbFile(file: File): Boolean = peekHeader(file) != null

    fun peekHeader(bytes: ByteArray): Boolean {
        return bytes.size >= 4 &&
            bytes[0] == MAGIC[0] &&
            bytes[1] == MAGIC[1] &&
            bytes[2] == MAGIC[2] &&
            bytes[3] == MAGIC[3]
    }

    fun peekHeader(file: File): ZlbHeader? {
        return runCatching {
            FileInputStream(file).use { input ->
                readHeader(input)
            }
        }.getOrNull()
    }

    private fun readHeader(input: InputStream): ZlbHeader? {
        val buf = ByteArray(8)
        val dis = DataInputStream(input)
        try {
            dis.readFully(buf)
        } catch (_: EOFException) {
            return null
        }
        if (!peekHeader(buf)) return null
        val version = buf[4].toInt() and 0xFF
        if (version != VERSION.toInt()) return null
        val flags = buf[5].toInt() and 0xFF
        return ZlbHeader(
            version = version,
            isEncrypted = (flags and FLAG_ENCRYPTED) != 0,
            isCompressed = (flags and FLAG_COMPRESSED) != 0,
            kdfId = buf[6],
            rawBytes = buf
        )
    }

    fun createPayloadOutputStream(
        outFile: File,
        deflaterLevel: Int,
        useCompression: Boolean,
        password: String
    ): OutputStream {
        val isEncrypted = password.isNotEmpty()
        val kdfId = if (isEncrypted) selectBestKdfId() else KDF_NONE
        var flags = 0
        if (isEncrypted) flags = flags or FLAG_ENCRYPTED
        if (useCompression) flags = flags or FLAG_COMPRESSED

        val headerBytes = ByteArray(8).apply {
            System.arraycopy(MAGIC, 0, this, 0, 4)
            this[4] = VERSION
            this[5] = flags.toByte()
            this[6] = kdfId
            this[7] = 0
        }

        val rawOut = BufferedOutputStream(FileOutputStream(outFile), CHUNK_SIZE)
        return try {
            rawOut.write(headerBytes)
            val framedOut: OutputStream = if (isEncrypted) {
                val random = SecureRandom()
                val salt = ByteArray(SALT_SIZE).also(random::nextBytes)
                val baseNonce = ByteArray(BASE_NONCE_SIZE).also(random::nextBytes)
                val key = deriveKey(password, salt, DEFAULT_ITERATIONS, kdfId)
                val dos = DataOutputStream(rawOut)
                dos.write(salt)
                dos.writeInt(DEFAULT_ITERATIONS)
                dos.write(baseNonce)
                ChunkedGcmOutputStream(rawOut, key, baseNonce, headerBytes)
            } else {
                rawOut
            }
            // Data flows caller -> DeflaterOutputStream (compress) -> framedOut (encrypt) -> rawOut.
            if (useCompression) {
                DeflaterOutputStream(framedOut, Deflater(deflaterLevel, true), CHUNK_SIZE)
            } else {
                framedOut
            }
        } catch (t: Throwable) {
            runCatching { rawOut.close() }
            throw t
        }
    }

    fun openPayloadInputStream(file: File, password: String): Pair<ZlbHeader, InputStream> {
        val rawIn = BufferedInputStream(FileInputStream(file), CHUNK_SIZE)
        return try {
            val header = readHeader(rawIn)
                ?: throw IOException("El archivo .zlb está dañado o no es válido.")
            val dataStream: InputStream = if (header.isEncrypted) {
                if (password.isEmpty()) throw WrongPasswordException()
                val dis = DataInputStream(rawIn)
                val salt = ByteArray(SALT_SIZE)
                dis.readFully(salt)
                val iterations = dis.readInt()
                if (iterations !in 1_000..2_000_000) {
                    throw IOException("Parámetros de seguridad no válidos en .zlb.")
                }
                val baseNonce = ByteArray(BASE_NONCE_SIZE)
                dis.readFully(baseNonce)
                val key = deriveKey(password, salt, iterations, header.kdfId)
                ChunkedGcmInputStream(rawIn, key, baseNonce, header.rawBytes)
            } else {
                rawIn
            }
            val finalStream: InputStream = if (header.isCompressed) {
                InflaterInputStream(dataStream, Inflater(true), CHUNK_SIZE)
            } else {
                dataStream
            }
            header to finalStream
        } catch (t: Throwable) {
            runCatching { rawIn.close() }
            throw t
        }
    }

    /**
     * New encrypted ZLB1 files strictly require PBKDF2WithHmacSHA256 — no silent
     * downgrade to SHA-1 is permitted on write.
     */
    private fun selectBestKdfId(): Byte {
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            KDF_PBKDF2_SHA256
        } catch (e: Exception) {
            throw IOException(
                "Este dispositivo no ofrece PBKDF2WithHmacSHA256 para crear archivos .zlb cifrados.",
                e
            )
        }
    }

    private fun deriveKey(password: String, salt: ByteArray, iterations: Int, kdfId: Byte): SecretKeySpec {
        val algo = when (kdfId) {
            KDF_PBKDF2_SHA256 -> "PBKDF2WithHmacSHA256"
            KDF_PBKDF2_SHA1 -> "PBKDF2WithHmacSHA1"
            else -> throw IOException("Algoritmo de seguridad .zlb no compatible.")
        }
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, 256)
        val factory = SecretKeyFactory.getInstance(algo)
        val keyBytes = factory.generateSecret(spec).encoded
        spec.clearPassword()
        return SecretKeySpec(keyBytes, "AES")
    }

    private fun buildNonce(baseNonce: ByteArray, chunkIndex: Int): ByteArray {
        return ByteBuffer.allocate(GCM_NONCE_SIZE)
            .put(baseNonce)
            .putInt(chunkIndex)
            .array()
    }

    private fun buildAad(headerBytes: ByteArray, chunkIndex: Int, isLast: Boolean): ByteArray {
        return ByteBuffer.allocate(headerBytes.size + 5)
            .put(headerBytes)
            .putInt(chunkIndex)
            .put(if (isLast) 1.toByte() else 0.toByte())
            .array()
    }

    private class ChunkedGcmOutputStream(
        private val target: OutputStream,
        private val key: SecretKeySpec,
        private val baseNonce: ByteArray,
        private val headerBytes: ByteArray
    ) : OutputStream() {
        private val buffer = ByteArray(CHUNK_SIZE)
        private var pos = 0
        private var chunkIndex = 0
        private var closed = false
        private val dos = DataOutputStream(target)

        override fun write(b: Int) {
            if (pos >= buffer.size) flushChunk(isLast = false)
            buffer[pos++] = b.toByte()
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            var offset = off
            var remaining = len
            while (remaining > 0) {
                if (pos >= buffer.size) flushChunk(isLast = false)
                val toCopy = minOf(remaining, buffer.size - pos)
                System.arraycopy(b, offset, buffer, pos, toCopy)
                pos += toCopy
                offset += toCopy
                remaining -= toCopy
            }
        }

        override fun flush() {
            // Keep chunks full until close() so isLast flag stays strictly on the final frame.
        }

        override fun close() {
            if (closed) return
            closed = true
            flushChunk(isLast = true)
            dos.flush()
            target.close()
        }

        private fun flushChunk(isLast: Boolean) {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            val spec = GCMParameterSpec(GCM_TAG_BITS, buildNonce(baseNonce, chunkIndex))
            cipher.init(Cipher.ENCRYPT_MODE, key, spec)
            cipher.updateAAD(buildAad(headerBytes, chunkIndex, isLast))
            val encrypted = cipher.doFinal(buffer, 0, pos)
            dos.writeByte(if (isLast) 1 else 0)
            dos.writeInt(encrypted.size)
            dos.write(encrypted)
            pos = 0
            chunkIndex++
        }
    }

    private class ChunkedGcmInputStream(
        private val source: InputStream,
        private val key: SecretKeySpec,
        private val baseNonce: ByteArray,
        private val headerBytes: ByteArray
    ) : InputStream() {
        private val dis = DataInputStream(source)
        private var plainChunk = ByteArray(0)
        private var pos = 0
        private var chunkIndex = 0
        private var sawLast = false

        override fun read(): Int {
            if (pos >= plainChunk.size && !readNextChunk()) return -1
            return plainChunk[pos++].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (pos >= plainChunk.size && !readNextChunk()) return -1
            val avail = minOf(len, plainChunk.size - pos)
            System.arraycopy(plainChunk, pos, b, off, avail)
            pos += avail
            return avail
        }

        override fun close() {
            source.close()
        }

        private fun readNextChunk(): Boolean {
            if (sawLast) return false
            val flag = try {
                dis.readUnsignedByte()
            } catch (_: EOFException) {
                throw IOException("El archivo .zlb está truncado o incompleto.")
            }
            val isLast = flag == 1
            if (flag != 0 && flag != 1) {
                throw IOException("Estructura de cifrado .zlb dañada.")
            }
            val encLen = dis.readInt()
            if (encLen !in 16..(CHUNK_SIZE + 1024)) {
                throw IOException("Tamaño de bloque .zlb no válido.")
            }
            val encrypted = ByteArray(encLen)
            try {
                dis.readFully(encrypted)
            } catch (_: EOFException) {
                throw IOException("El archivo .zlb está truncado.")
            }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            val spec = GCMParameterSpec(GCM_TAG_BITS, buildNonce(baseNonce, chunkIndex))
            cipher.init(Cipher.DECRYPT_MODE, key, spec)
            cipher.updateAAD(buildAad(headerBytes, chunkIndex, isLast))
            plainChunk = try {
                cipher.doFinal(encrypted)
            } catch (_: AEADBadTagException) {
                throw WrongPasswordException()
            }
            pos = 0
            chunkIndex++
            sawLast = isLast
            return plainChunk.isNotEmpty() || !isLast
        }
    }
}
