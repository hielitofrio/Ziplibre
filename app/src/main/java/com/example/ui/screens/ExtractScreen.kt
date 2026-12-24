package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Unarchive
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.archive.ArchiveEntryInfo
import com.example.archive.FormatUtils
import com.example.archive.IntegrityCheckState
import com.example.data.ArchiveHistoryEntity
import com.example.ui.ZipLibreUiState
import com.example.ui.components.FormatBadge
import com.example.ui.components.HistoryItemCard
import com.example.ui.components.fileVisualForName
import com.example.ui.theme.MonoFontFamily

private data class BrowserRow(
    val path: String,
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val compressionPercent: Int,
    val isEncrypted: Boolean,
    val originalEntry: ArchiveEntryInfo?
)

@Composable
fun ExtractScreen(
    state: ZipLibreUiState,
    recentHistory: List<ArchiveHistoryEntity>,
    onPickArchive: () -> Unit,
    onCloseArchive: () -> Unit,
    onNavigateToFolder: (String) -> Unit,
    onNavigateUp: () -> Unit,
    onSearchChange: (String) -> Unit,
    onToggleEntrySelection: (String) -> Unit,
    onClearSelection: () -> Unit,
    onExtractAll: () -> Unit,
    onExtractSelected: () -> Unit,
    onVerifyIntegrity: () -> Unit,
    onShareArchive: () -> Unit,
    onOpenSingleEntry: (ArchiveEntryInfo) -> Unit,
    onUnlockArchive: () -> Unit,
    onOpenHistoryEntry: (ArchiveHistoryEntity) -> Unit,
    onShareHistoryEntry: (ArchiveHistoryEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    val archive = state.openedArchive

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        if (state.isLoadingArchive) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                Spacer(modifier = Modifier.height(12.dp))
                Text("Leyendo archivo…", style = MaterialTheme.typography.bodyMedium)
            }
            return@Box
        }

        if (archive == null) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 760.dp),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                item {
                    Column {
                        Text(
                            text = "Explorar y descomprimir",
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = "Revisa el contenido antes de extraer o verifica si está sano.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(24.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(24.dp))
                                .padding(horizontal = 24.dp, vertical = 28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.img_archive_empty),
                                contentDescription = "Abrir archivo comprimido",
                                modifier = Modifier
                                    .size(width = 168.dp, height = 126.dp)
                                    .clip(RoundedCornerShape(16.dp)),
                                contentScale = ContentScale.Crop
                            )
                            Spacer(modifier = Modifier.height(16.dp))
                            Text(
                                text = "Abre cualquier archivo comprimido",
                                style = MaterialTheme.typography.titleLarge,
                                textAlign = TextAlign.Center
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Compatible con ZIP, ZLB (propio con seguridad opcional), TAR.XZ, TAR.GZ, TAR, CBZ, XZ, GZ y JAR.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                FormatBadge("ZIP")
                                FormatBadge("ZLB")
                                FormatBadge("TAR.XZ")
                                FormatBadge("TAR.GZ")
                                FormatBadge("TAR")
                                FormatBadge("CBZ")
                                FormatBadge("XZ")
                                FormatBadge("GZ")
                            }
                            Spacer(modifier = Modifier.height(20.dp))
                            Button(
                                onClick = onPickArchive,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(52.dp)
                                    .testTag("extract_pick_archive_button"),
                                shape = RoundedCornerShape(16.dp)
                            ) {
                                Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(20.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Elegir archivo comprimido", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                val openableHistory = recentHistory.filter { it.localPath != null }
                if (openableHistory.isNotEmpty()) {
                    item {
                        Text(
                            text = "Abrir uno reciente",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                    }
                    items(openableHistory.take(5), key = { it.id }) { entry ->
                        HistoryItemCard(
                            entry = entry,
                            onOpen = { onOpenHistoryEntry(entry) },
                            onShare = { onShareHistoryEntry(entry) }
                        )
                    }
                }
            }
            return@Box
        }

        // Archive loaded: compute visible rows for current folder or search query
        val visibleRows = remember(archive.entries, state.currentBrowserPath, state.browserSearchQuery) {
            if (state.browserSearchQuery.isNotBlank()) {
                val q = state.browserSearchQuery.trim().lowercase()
                archive.entries
                    .filter { !it.isDirectory && (it.name.lowercase().contains(q) || it.path.lowercase().contains(q)) }
                    .map {
                        BrowserRow(
                            path = it.path,
                            name = it.name,
                            isDirectory = false,
                            sizeBytes = it.sizeBytes,
                            compressionPercent = it.compressionPercent,
                            isEncrypted = it.isEncrypted,
                            originalEntry = it
                        )
                    }
            } else {
                val prefix = if (state.currentBrowserPath.isEmpty()) "" else "${state.currentBrowserPath}/"
                val folders = linkedSetOf<String>()
                val files = mutableListOf<BrowserRow>()
                archive.entries.forEach { entry ->
                    val normalized = entry.path.trimStart('/')
                    if (!normalized.startsWith(prefix)) return@forEach
                    val rest = normalized.removePrefix(prefix).trimEnd('/')
                    if (rest.isEmpty()) return@forEach
                    val slashIdx = rest.indexOf('/')
                    if (slashIdx >= 0) {
                        val folderName = rest.substring(0, slashIdx)
                        folders.add(folderName)
                    } else if (entry.isDirectory) {
                        folders.add(rest)
                    } else {
                        files.add(
                            BrowserRow(
                                path = entry.path,
                                name = rest,
                                isDirectory = false,
                                sizeBytes = entry.sizeBytes,
                                compressionPercent = entry.compressionPercent,
                                isEncrypted = entry.isEncrypted,
                                originalEntry = entry
                            )
                        )
                    }
                }
                val folderRows = folders.sortedBy { it.lowercase() }.map { name ->
                    val fullPath = if (prefix.isEmpty()) name else "$prefix$name"
                    BrowserRow(
                        path = fullPath,
                        name = name,
                        isDirectory = true,
                        sizeBytes = 0L,
                        compressionPercent = 0,
                        isEncrypted = false,
                        originalEntry = null
                    )
                }
                folderRows + files.sortedBy { it.name.lowercase() }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp)
        ) {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Archive Summary Header Card
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(20.dp))
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        FormatBadge(archive.format.label)
                                        if (archive.isEncrypted) {
                                            Surface(
                                                color = MaterialTheme.colorScheme.secondaryContainer,
                                                shape = RoundedCornerShape(8.dp)
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                                ) {
                                                    Icon(
                                                        Icons.Rounded.Lock,
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                                        modifier = Modifier.size(12.dp)
                                                    )
                                                    Text(
                                                        "Protegido",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSecondaryContainer
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = archive.displayName,
                                        style = MaterialTheme.typography.titleMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = buildString {
                                            append("${archive.fileCount} ${if (archive.fileCount == 1) "archivo" else "archivos"}")
                                            append(" · ${FormatUtils.formatBytes(archive.archiveSizeBytes)}")
                                            if (archive.totalUncompressedBytes > archive.archiveSizeBytes) {
                                                append(" (antes ${FormatUtils.formatBytes(archive.totalUncompressedBytes)})")
                                            }
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(
                                    onClick = onCloseArchive,
                                    modifier = Modifier.testTag("close_archive_button")
                                ) {
                                    Icon(Icons.Rounded.Close, contentDescription = "Cerrar archivo")
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = onVerifyIntegrity,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("verify_archive_button"),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Icon(Icons.Rounded.VerifiedUser, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Verificar", maxLines = 1)
                                }
                                OutlinedButton(
                                    onClick = onShareArchive,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("share_opened_archive_button"),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Compartir", maxLines = 1)
                                }
                            }

                            // Integrity feedback banner
                            AnimatedVisibility(visible = state.integrityState != IntegrityCheckState.Idle) {
                                val st = state.integrityState
                                val bg = when (st) {
                                    is IntegrityCheckState.Valid -> MaterialTheme.colorScheme.tertiaryContainer
                                    is IntegrityCheckState.Invalid -> MaterialTheme.colorScheme.errorContainer
                                    else -> MaterialTheme.colorScheme.surfaceVariant
                                }
                                val fg = when (st) {
                                    is IntegrityCheckState.Valid -> MaterialTheme.colorScheme.onTertiaryContainer
                                    is IntegrityCheckState.Invalid -> MaterialTheme.colorScheme.onErrorContainer
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(bg)
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    when (st) {
                                        IntegrityCheckState.Checking -> CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            strokeWidth = 2.dp
                                        )
                                        is IntegrityCheckState.Valid -> Icon(
                                            Icons.Rounded.CheckCircle,
                                            contentDescription = null,
                                            tint = fg,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        is IntegrityCheckState.Invalid -> Icon(
                                            Icons.Rounded.ErrorOutline,
                                            contentDescription = null,
                                            tint = fg,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        IntegrityCheckState.Idle -> {}
                                    }
                                    Text(
                                        text = when (st) {
                                            IntegrityCheckState.Checking -> "Verificando integridad de los datos…"
                                            is IntegrityCheckState.Valid -> "Archivo sano: ${st.checkedEntries} ${if (st.checkedEntries == 1) "archivo comprobado" else "archivos comprobados"} sin errores."
                                            is IntegrityCheckState.Invalid -> st.reason
                                            IntegrityCheckState.Idle -> ""
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = fg
                                    )
                                }
                            }
                        }
                    }
                }

                val isLockedWithoutEntries = archive.isEncrypted && archive.entries.isEmpty()

                if (isLockedWithoutEntries) {
                    item {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(20.dp))
                                    .padding(horizontal = 24.dp, vertical = 28.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(56.dp)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(MaterialTheme.colorScheme.secondaryContainer),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Lock,
                                        contentDescription = "Archivo cifrado",
                                        tint = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier.size(28.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.height(14.dp))
                                Text(
                                    text = "Archivo protegido con contraseña",
                                    style = MaterialTheme.typography.titleMedium,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "Este contenedor .zlb usa cifrado AES-256-GCM. Introduce la contraseña para ver y extraer su contenido.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(modifier = Modifier.height(18.dp))
                                Button(
                                    onClick = onUnlockArchive,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(50.dp)
                                        .testTag("unlock_archive_button"),
                                    shape = RoundedCornerShape(14.dp)
                                ) {
                                    Icon(Icons.Rounded.Lock, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Desbloquear con contraseña", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                } else {
                    // Search bar
                    item {
                        OutlinedTextField(
                            value = state.browserSearchQuery,
                            onValueChange = onSearchChange,
                            placeholder = { Text("Buscar dentro del archivo…") },
                            singleLine = true,
                            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                            trailingIcon = if (state.browserSearchQuery.isNotEmpty()) {
                                {
                                    IconButton(onClick = { onSearchChange("") }) {
                                        Icon(Icons.Rounded.Close, contentDescription = "Limpiar búsqueda")
                                    }
                                }
                            } else null,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("browser_search_input")
                        )
                    }

                    // Breadcrumb bar
                    if (state.browserSearchQuery.isBlank()) {
                        item {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (state.currentBrowserPath.isNotEmpty()) {
                                    IconButton(onClick = onNavigateUp) {
                                        Icon(
                                            Icons.AutoMirrored.Rounded.ArrowBack,
                                            contentDescription = "Subir una carpeta"
                                        )
                                    }
                                }
                                TextButton(onClick = { onNavigateToFolder("") }) {
                                    Text(
                                        text = "Raíz",
                                        fontWeight = if (state.currentBrowserPath.isEmpty()) FontWeight.Bold else FontWeight.Normal
                                    )
                                }
                                if (state.currentBrowserPath.isNotEmpty()) {
                                    val segments = state.currentBrowserPath.split('/')
                                    var acc = ""
                                    segments.forEachIndexed { idx, seg ->
                                        acc = if (acc.isEmpty()) seg else "$acc/$seg"
                                        val target = acc
                                        Icon(
                                            Icons.Rounded.ChevronRight,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        TextButton(onClick = { onNavigateToFolder(target) }) {
                                            Text(
                                                text = seg,
                                                fontWeight = if (idx == segments.lastIndex) FontWeight.Bold else FontWeight.Normal
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (visibleRows.isEmpty()) {
                        item {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 32.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (state.browserSearchQuery.isNotBlank()) "No se encontraron coincidencias."
                                    else "Esta carpeta está vacía.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    } else {
                    items(visibleRows, key = { it.path }) { row ->
                        val isSelected = row.path in state.selectedEntryPaths
                        val visual = fileVisualForName(row.name, row.isDirectory)
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable {
                                    if (row.isDirectory) {
                                        onNavigateToFolder(row.path)
                                    } else {
                                        row.originalEntry?.let(onOpenSingleEntry)
                                    }
                                }
                                .testTag("browser_entry_${row.name}"),
                            color = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                            else MaterialTheme.colorScheme.surface,
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(
                                        1.dp,
                                        if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                        RoundedCornerShape(14.dp)
                                    )
                                    .padding(start = 4.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = isSelected,
                                    onCheckedChange = { onToggleEntrySelection(row.path) }
                                )
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(visual.tint.copy(alpha = 0.14f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = visual.icon,
                                        contentDescription = null,
                                        tint = visual.tint,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = row.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        if (row.isEncrypted) {
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Icon(
                                                Icons.Rounded.Lock,
                                                contentDescription = "Cifrado",
                                                tint = MaterialTheme.colorScheme.secondary,
                                                modifier = Modifier.size(13.dp)
                                            )
                                        }
                                    }
                                    Text(
                                        text = if (row.isDirectory) {
                                            "Carpeta · Toca para abrir"
                                        } else {
                                            buildString {
                                                if (row.sizeBytes > 0L) append(FormatUtils.formatBytes(row.sizeBytes))
                                                else append("Archivo comprimido")
                                                if (row.compressionPercent > 0) append(" · -${row.compressionPercent}%")
                                            }
                                        },
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (row.isDirectory) {
                                    Icon(
                                        Icons.Rounded.ChevronRight,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                    }
                }
            }

            // Sticky Extract Bar
            Surface(color = MaterialTheme.colorScheme.background) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (state.selectedEntryPaths.isNotEmpty()) {
                        OutlinedButton(
                            onClick = onClearSelection,
                            modifier = Modifier.height(52.dp),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text("Limpiar")
                        }
                        Button(
                            onClick = onExtractSelected,
                            modifier = Modifier
                                .weight(1f)
                                .height(52.dp)
                                .testTag("extract_selected_button"),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Icon(Icons.Rounded.Unarchive, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Extraer (${state.selectedEntryPaths.size})", fontWeight = FontWeight.Bold)
                        }
                    } else {
                        Button(
                            onClick = onExtractAll,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .testTag("extract_all_button"),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Icon(Icons.Rounded.Unarchive, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Extraer todo", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}
