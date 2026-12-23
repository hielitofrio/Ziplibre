package com.example.archive

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

object ShareHelper {
    private fun authority(context: Context): String = "${context.packageName}.fileprovider"

    fun shareFiles(context: Context, files: List<File>, title: String = "Compartir archivo comprimido") {
        val validFiles = files.filter { it.exists() }
        if (validFiles.isEmpty()) return

        val uris = ArrayList(validFiles.map { file ->
            FileProvider.getUriForFile(context, authority(context), file)
        })

        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = FormatUtils.guessMimeType(validFiles.first().name)
                putExtra(Intent.EXTRA_STREAM, uris.first())
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "*/*"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        val chooser = Intent.createChooser(intent, title).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    fun openFile(context: Context, file: File) {
        if (!file.exists()) return
        val uri = FileProvider.getUriForFile(context, authority(context), file)
        val mime = FormatUtils.guessMimeType(file.name)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching {
            context.startActivity(Intent.createChooser(intent, "Abrir con…"))
        }.onFailure {
            shareFiles(context, listOf(file), "Abrir o compartir archivo")
        }
    }
}
