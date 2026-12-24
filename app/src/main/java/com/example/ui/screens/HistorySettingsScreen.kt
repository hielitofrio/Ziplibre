package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.archive.ArchiveFormat
import com.example.archive.CompressionStrength
import com.example.archive.FormatUtils
import com.example.archive.ThemeMode
import com.example.data.ArchiveHistoryEntity
import com.example.data.UserPreferences
import com.example.ui.HistoryFilter
import com.example.ui.components.HistoryItemCard
import com.example.ui.components.SelectablePill
import com.example.ui.theme.MonoFontFamily

@Composable
fun HistorySettingsScreen(
    history: List<ArchiveHistoryEntity>,
    filter: HistoryFilter,
    preferences: UserPreferences,
    onSelectFilter: (HistoryFilter) -> Unit,
    onOpenEntry: (ArchiveHistoryEntity) -> Unit,
    onShareEntry: (ArchiveHistoryEntity) -> Unit,
    onDeleteEntry: (Long) -> Unit,
    onClearAll: () -> Unit,
    onSelectTheme: (ThemeMode) -> Unit,
    onSelectDefaultFormat: (ArchiveFormat) -> Unit,
    onSelectDefaultStrength: (CompressionStrength) -> Unit,
    modifier: Modifier = Modifier
) {
    var confirmClear by remember { mutableStateOf(false) }

    val filtered = remember(history, filter) {
        when (filter) {
            HistoryFilter.ALL -> history
            HistoryFilter.COMPRESSED -> history.filter { it.operationType == ArchiveHistoryEntity.OPERATION_COMPRESSED }
            HistoryFilter.EXTRACTED -> history.filter { it.operationType == ArchiveHistoryEntity.OPERATION_EXTRACTED }
            HistoryFilter.ZIP -> history.filter {
                it.formatName.equals("ZIP", ignoreCase = true) ||
                    it.formatName.equals("CBZ", ignoreCase = true)
            }
            HistoryFilter.ZLB -> history.filter {
                it.formatName.equals("ZLB", ignoreCase = true)
            }
            HistoryFilter.TAR_GZ -> history.filter {
                it.formatName.equals("TAR", ignoreCase = true) ||
                    it.formatName.equals("TAR.GZ", ignoreCase = true) ||
                    it.formatName.equals("TGZ", ignoreCase = true) ||
                    it.formatName.equals("TAR.XZ", ignoreCase = true) ||
                    it.formatName.equals("TXZ", ignoreCase = true) ||
                    it.formatName.equals("XZ", ignoreCase = true) ||
                    it.formatName.equals("GZ", ignoreCase = true)
            }
        }
    }

    val totalSavedBytes = remember(history) { history.sumOf { it.savedBytes } }
    val compressedCount = remember(history) {
        history.count { it.operationType == ArchiveHistoryEntity.OPERATION_COMPRESSED }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("¿Limpiar historial?") },
            text = {
                Text("Solo se borrará la lista de actividad reciente. Tus archivos guardados no se eliminarán.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClear = false
                        onClearAll()
                    },
                    modifier = Modifier.testTag("confirm_clear_history_button")
                ) {
                    Text("Limpiar", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) {
                    Text("Cancelar")
                }
            }
        )
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = "Historial y ajustes",
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = "Tu resumen de espacio ahorrado y preferencias.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (history.isNotEmpty()) {
                        TextButton(
                            onClick = { confirmClear = true },
                            modifier = Modifier.testTag("clear_history_button")
                        ) {
                            Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Limpiar")
                        }
                    }
                }
            }

            // Stats Strip
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(20.dp))
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    StatCell(label = "Operaciones", value = "${history.size}", modifier = Modifier.weight(1f))
                    StatCell(label = "Comprimidos", value = "$compressedCount", modifier = Modifier.weight(1f))
                    StatCell(
                        label = "Ahorrado",
                        value = FormatUtils.formatBytes(totalSavedBytes),
                        highlight = true,
                        modifier = Modifier.weight(1.2f)
                    )
                }
            }

            // Preferences Card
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
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "Preferencias",
                            style = MaterialTheme.typography.titleMedium
                        )

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Apariencia", style = MaterialTheme.typography.titleSmall)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                ThemeMode.entries.forEach { mode ->
                                    SelectablePill(
                                        label = mode.label,
                                        selected = preferences.themeMode == mode,
                                        onClick = { onSelectTheme(mode) },
                                        modifier = Modifier.testTag("theme_${mode.name.lowercase()}")
                                    )
                                }
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Formato predeterminado", style = MaterialTheme.typography.titleSmall)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                ArchiveFormat.entries.forEach { format ->
                                    SelectablePill(
                                        label = format.label,
                                        selected = preferences.defaultFormat == format,
                                        onClick = { onSelectDefaultFormat(format) },
                                        modifier = Modifier.testTag("pref_format_${format.name.lowercase()}")
                                    )
                                }
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Compresión predeterminada", style = MaterialTheme.typography.titleSmall)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                CompressionStrength.entries.forEach { level ->
                                    SelectablePill(
                                        label = level.label,
                                        selected = preferences.defaultStrength == level,
                                        onClick = { onSelectDefaultStrength(level) },
                                        modifier = Modifier.testTag("pref_strength_${level.name.lowercase()}")
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // History filter chips
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Actividad guardada",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        HistoryFilter.entries.forEach { item ->
                            SelectablePill(
                                label = item.label,
                                selected = filter == item,
                                onClick = { onSelectFilter(item) },
                                modifier = Modifier.testTag("filter_${item.name.lowercase()}")
                            )
                        }
                    }
                }
            }

            if (filtered.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "No hay elementos para este filtro.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                items(filtered, key = { it.id }) { entry ->
                    HistoryItemCard(
                        entry = entry,
                        onOpen = { onOpenEntry(entry) },
                        onShare = { onShareEntry(entry) },
                        onDelete = { onDeleteEntry(entry.id) }
                    )
                }
            }

            // About ZipLibre card
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f))
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Shield,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(26.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "ZipLibre · Siempre gratis",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "Sin anuncios, sin compras ocultas y sin subir tus archivos a ningún servidor.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StatCell(
    label: String,
    value: String,
    highlight: Boolean = false,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge.copy(fontFamily = MonoFontFamily),
            fontWeight = FontWeight.Bold,
            color = if (highlight) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurface
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
