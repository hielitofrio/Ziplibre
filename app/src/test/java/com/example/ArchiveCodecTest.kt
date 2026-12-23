package com.example

import com.example.archive.ArchiveFormat
import com.example.archive.FormatUtils
import com.example.archive.TarCodec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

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
    }
}
