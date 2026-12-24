package com.example

import com.example.archive.ArchiveFormat
import com.example.archive.FormatUtils
import com.example.archive.TarCodec
import com.example.archive.WrongPasswordException
import com.example.archive.ZlbCodec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.XZInputStream
import org.tukaani.xz.XZOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.Deflater
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipInputStream

class ArchiveCodecTest {

    @Test
    fun tarRoundTripHandlesUtf8AndLongPaths() {
        val longPath = "documentos_muy_importantes/carpeta_respaldo_2026/" +
            "subcarpeta_con_nombre_extremadamente_largo_para_probar_gnu_longlink/" +
            "informe_final_de_ejemplo.txt"
        val entries = listOf(
            "hola.txt" to "¡Hola mundo desde ZipLibre!".toByteArray(Charsets.UTF_8),
            "música/Canción_ñandú.txt" to "Audio de prueba con acentos y ñ".toByteArray(Charsets.UTF_8),
            longPath to ByteArray(1500) { (it % 251).toByte() }
        )

        val tarBytes = ByteArrayOutputStream().apply {
            val writer = TarCodec.TarWriter(this)
            for ((path, data) in entries) {
                writer.addFile(path, data.size.toLong(), 1_700_000_000_000L, ByteArrayInputStream(data))
            }
            writer.finish()
        }.toByteArray()

        val readBack = mutableListOf<Pair<String, ByteArray>>()
        TarCodec.readEntries(ByteArrayInputStream(tarBytes)) { header, stream ->
            readBack.add(header.name to stream.readBytes())
        }

        assertEquals(entries.size, readBack.size)
        for (i in entries.indices) {
            assertEquals(entries[i].first, readBack[i].first)
            assertArrayEquals(entries[i].second, readBack[i].second)
        }
    }

    @Test
    fun tarGzRoundTripPreservesContents() {
        val payload = "ZipLibre comprime rápido y gratis. ".repeat(200).toByteArray(Charsets.UTF_8)
        val tarGzBytes = ByteArrayOutputStream().apply {
            GZIPOutputStream(this).use { gzip ->
                val writer = TarCodec.TarWriter(gzip)
                writer.addFile("texto/grande.txt", payload.size.toLong(), 1_700_000_000_000L, ByteArrayInputStream(payload))
                writer.finish()
            }
        }.toByteArray()

        // Verify GZIP actually shrank repetitive text significantly
        assert(tarGzBytes.size < payload.size / 10) {
            "Expected high compression ratio, got ${tarGzBytes.size} vs ${payload.size}"
        }

        val recovered = mutableMapOf<String, ByteArray>()
        GZIPInputStream(ByteArrayInputStream(tarGzBytes)).use { gzip ->
            TarCodec.readEntries(gzip) { header, stream ->
                recovered[header.name] = stream.readBytes()
            }
        }
        assertArrayEquals(payload, recovered["texto/grande.txt"])
    }

    @Test
    fun sanitizeRelativePathBlocksZipSlip() {
        assertNull(FormatUtils.sanitizeRelativePath("../secreto.txt"))
        assertNull(FormatUtils.sanitizeRelativePath("docs/../../etc/passwd"))
        assertNull(FormatUtils.sanitizeRelativePath("C:\\Windows\\system32\\cmd.exe"))
        assertNull(FormatUtils.sanitizeRelativePath("bad\u0000name.txt"))
        assertEquals("fotos/2026/verano.jpg", FormatUtils.sanitizeRelativePath("/fotos\\2026/./verano.jpg"))
    }

    @Test
    fun ensureExtensionAvoidsDoubleExtensions() {
        assertEquals("respaldo.zip", FormatUtils.ensureExtension("respaldo.tar.gz", ArchiveFormat.ZIP))
        assertEquals("respaldo.tar.gz", FormatUtils.ensureExtension("respaldo.zip", ArchiveFormat.TAR_GZ))
        assertEquals("respaldo.tar", FormatUtils.ensureExtension("respaldo.tgz", ArchiveFormat.TAR))
        assertEquals("nota.gz", FormatUtils.ensureExtension("nota", ArchiveFormat.GZ))
        assertEquals("fotos.zip", FormatUtils.ensureExtension("fotos.TAR.GZ.ZIP..", ArchiveFormat.ZIP))
        assertEquals("datos.tar.gz", FormatUtils.ensureExtension("datos.   ", ArchiveFormat.TAR_GZ))
        assertEquals("application/zip", FormatUtils.mediaStoreMimeType("respaldo.zip"))
        assertEquals("application/x-tar", FormatUtils.mediaStoreMimeType("respaldo.tar"))
        assertEquals("application/gzip", FormatUtils.mediaStoreMimeType("respaldo.tar.gz"))
        assertEquals("application/gzip", FormatUtils.mediaStoreMimeType("nota.gz"))
        assertEquals("application/octet-stream", FormatUtils.mediaStoreMimeType("grande.z01"))
        assertEquals("respaldo.zlb", FormatUtils.ensureExtension("respaldo.zip", ArchiveFormat.ZLB))
        assertEquals("respaldo.tar.xz", FormatUtils.ensureExtension("respaldo.tar.gz", ArchiveFormat.TAR_XZ))
        assertEquals("album.cbz", FormatUtils.ensureExtension("album", ArchiveFormat.CBZ))
        assertEquals("unico.xz", FormatUtils.ensureExtension("unico.gz", ArchiveFormat.XZ))
        assertEquals("application/octet-stream", FormatUtils.mediaStoreMimeType("respaldo.zlb"))
        assertEquals("application/octet-stream", FormatUtils.mediaStoreMimeType("respaldo.tar.xz"))
        assertEquals("application/octet-stream", FormatUtils.mediaStoreMimeType("album.cbz"))
        assertEquals("application/octet-stream", FormatUtils.mediaStoreMimeType("unico.xz"))
        assertEquals("respaldo", FormatUtils.stripArchiveExtension("respaldo.zlb"))
        assertEquals("respaldo", FormatUtils.stripArchiveExtension("respaldo.tar.xz"))
        assertEquals("album", FormatUtils.stripArchiveExtension("album.cbz"))
    }

    @Test
    fun zlbRoundTripWithoutPasswordWorksCompressedAndStored() {
        val payload = "Contenido de prueba ZipLibre ZLB abierto. ".repeat(150).toByteArray(Charsets.UTF_8)

        for (compressed in listOf(true, false)) {
            val zlbFile = File.createTempFile("test_open_", ".zlb")
            try {
                ZlbCodec.createPayloadOutputStream(
                    outFile = zlbFile,
                    deflaterLevel = Deflater.DEFAULT_COMPRESSION,
                    useCompression = compressed,
                    password = ""
                ).use { out ->
                    val writer = TarCodec.TarWriter(out)
                    writer.addFile("docs/nota.txt", payload.size.toLong(), 1_700_000_000_000L, ByteArrayInputStream(payload))
                    writer.finish()
                }

                val header = ZlbCodec.peekHeader(zlbFile)
                assertNotNull(header)
                assertFalse(header!!.isEncrypted)
                assertEquals(compressed, header.isCompressed)

                val recovered = mutableMapOf<String, ByteArray>()
                ZlbCodec.openPayloadInputStream(zlbFile, "").second.use { input ->
                    TarCodec.readEntries(input) { entry, stream ->
                        recovered[entry.name] = stream.readBytes()
                    }
                }
                assertArrayEquals(payload, recovered["docs/nota.txt"])
            } finally {
                zlbFile.delete()
            }
        }
    }

    @Test
    fun zlbEncryptedMultiChunkRoundTripAndTamperRejection() {
        // Pseudo-random data > 150 KB so compression still produces multiple 64 KB AES-GCM chunks.
        val payload = ByteArray(150 * 1024) { idx -> ((idx * 37 + idx / 13) and 0xFF).toByte() }
        val password = "ClaveSegura2026!ñ"
        val zlbFile = File.createTempFile("test_enc_", ".zlb")
        try {
            ZlbCodec.createPayloadOutputStream(
                outFile = zlbFile,
                deflaterLevel = Deflater.DEFAULT_COMPRESSION,
                useCompression = true,
                password = password
            ).use { out ->
                val writer = TarCodec.TarWriter(out)
                writer.addFile("privado/datos.bin", payload.size.toLong(), 1_700_000_000_000L, ByteArrayInputStream(payload))
                writer.finish()
            }

            val header = ZlbCodec.peekHeader(zlbFile)
            assertNotNull(header)
            assertTrue(header!!.isEncrypted)
            assertTrue(header.isCompressed)

            // Verify header strictly uses kdfId = 1 (PBKDF2WithHmacSHA256) and >= 600,000 iterations
            assertTrue("Expected >= 600,000 default iterations", ZlbCodec.DEFAULT_ITERATIONS >= 600_000)
            val rawHeader = zlbFile.readBytes()
            assertEquals("Expected KDF_PBKDF2_SHA256 (1)", 1, rawHeader[6].toInt())
            val storedIterations = java.nio.ByteBuffer.wrap(rawHeader, 24, 4).int
            assertEquals(600_000, storedIterations)

            // Valid password recovers exact bytes (and record JVM timing for visibility)
            val t0 = System.nanoTime()
            val recovered = mutableMapOf<String, ByteArray>()
            ZlbCodec.openPayloadInputStream(zlbFile, password).second.use { input ->
                TarCodec.readEntries(input) { entry, stream ->
                    recovered[entry.name] = stream.readBytes()
                }
            }
            val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
            println("ZLB PBKDF2-SHA256 (600,000 iters) + decrypt + inflate took ${elapsedMs} ms on JVM")
            assertArrayEquals(payload, recovered["privado/datos.bin"])

            // Wrong password throws WrongPasswordException
            var wrongPasswordThrown = false
            try {
                ZlbCodec.openPayloadInputStream(zlbFile, "OtraClave").second.use { it.readBytes() }
            } catch (_: WrongPasswordException) {
                wrongPasswordThrown = true
            }
            assertTrue("Expected WrongPasswordException for wrong password", wrongPasswordThrown)

            // Flipping a byte inside the encrypted ciphertext triggers AEAD verification failure
            val tampered = zlbFile.readBytes()
            tampered[tampered.size - 10] = (tampered[tampered.size - 10].toInt() xor 0xFF).toByte()
            zlbFile.writeBytes(tampered)

            var tamperThrown = false
            try {
                ZlbCodec.openPayloadInputStream(zlbFile, password).second.use { it.readBytes() }
            } catch (_: WrongPasswordException) {
                tamperThrown = true
            }
            assertTrue("Expected WrongPasswordException for tampered ciphertext", tamperThrown)
        } finally {
            zlbFile.delete()
        }
    }

    @Test
    fun tarXzRoundTripCompressesAndRestores() {
        val payload = "ZipLibre soporte TAR.XZ con LZMA2. ".repeat(250).toByteArray(Charsets.UTF_8)
        val tarXzBytes = ByteArrayOutputStream().apply {
            XZOutputStream(this, LZMA2Options(4)).use { xz ->
                val writer = TarCodec.TarWriter(xz)
                writer.addFile("archivo/grande.txt", payload.size.toLong(), 1_700_000_000_000L, ByteArrayInputStream(payload))
                writer.finish()
            }
        }.toByteArray()

        assertTrue("Expected XZ high compression", tarXzBytes.size < payload.size / 10)

        val recovered = mutableMapOf<String, ByteArray>()
        XZInputStream(ByteArrayInputStream(tarXzBytes)).use { xz ->
            TarCodec.readEntries(xz) { header, stream ->
                recovered[header.name] = stream.readBytes()
            }
        }
        assertArrayEquals(payload, recovered["archivo/grande.txt"])
    }

    @Test
    fun zlbSingleEntryCompressionSavesValidZipAndSkipsArchives() {
        assertEquals("nota.txt.zip", ZlbCodec.compressedEntryFileName("nota.txt"))
        assertEquals("foto.jpg.zip", ZlbCodec.compressedEntryFileName("foto.jpg"))
        assertEquals("paquete.zip", ZlbCodec.compressedEntryFileName("paquete.zip"))
        assertEquals("backup.tar.gz", ZlbCodec.compressedEntryFileName("backup.tar.gz"))
        assertEquals("secreto.zlb", ZlbCodec.compressedEntryFileName("secreto.zlb"))

        val payload = "Documento extraído de un archivo .zlb ya comprimido. ".repeat(120).toByteArray(Charsets.UTF_8)
        val zipOut = ByteArrayOutputStream()
        val written = ZlbCodec.writeSingleEntryAsZip(
            entryName = "docs/informe.txt",
            source = ByteArrayInputStream(payload),
            destination = zipOut
        )
        val zipBytes = zipOut.toByteArray()
        assertEquals(zipBytes.size.toLong(), written)
        assertTrue("Expected compressed zip smaller than payload", zipBytes.size < payload.size / 4)

        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            val entry = zis.nextEntry
            assertNotNull(entry)
            assertEquals("informe.txt", entry!!.name)
            assertArrayEquals(payload, zis.readBytes())
        }
    }
}
