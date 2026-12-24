package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.NoteAdd
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.archive.ArchiveFormat
import com.example.archive.CompressionStrength
import com.example.archive.FormatUtils
import com.example.archive.SplitOption
import com.example.ui.ZipLibreUiState
import com.example.ui.components.SelectablePill
import com.example.ui.components.fileVisualForName
import com.example.ui.theme.MonoFontFamily

@Composable
fun CompressScreen(
    state: ZipLibreUiState,
    onAddFiles: () -> Unit,
    onAddFolder: () -> Unit,
    onRemoveItem: (String) -> Unit,
    onClearAll: () -> Unit,
    onArchiveNameChange: (String) -> Unit,
    onSelectFormat: (ArchiveFormat) -> Unit,
    onSelectStrength: (CompressionStrength) -> Unit,
    onTogglePassword: (Boolean) -> Unit,
    onPasswordChange: (String) -> Unit,
    onSelectSplit: (SplitOption) -> Unit,
    onToggleDeleteOriginals: (Boolean) -> Unit,
    onToggleAdvanced: () -> Unit,
    onCompress: () -> Unit,
    modifier: Modifier = Modifier
) {
    var passwordVisible by remember { mutableStateOf(false) }
    var confirmDeleteOriginalsDialog by remember { mutableStateOf(false) }

    if (confirmDeleteOriginalsDialog) {
        AlertDialog(
            onDismissRequest = { confirmDeleteOriginalsDialog = false },
            icon = {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary
                )
            },
            title = { Text("¿Eliminar originales tras comprimir?") },
            text = {
                val count = state.selectedItems.size
                Text(
                    text = "Se intentarán borrar ${count} ${if (count == 1) "archivo original" else "archivos originales"} únicamente después de confirmar que el archivo comprimido se guardó correctamente en Descargas.",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmDeleteOriginalsDialog = false
                        onCompress()
                    },
                    modifier = Modifier.testTag("confirm_compress_delete_button")
                ) {
                    Text("Comprimir y borrar")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteOriginalsDialog = false }) {
                    Text("Cancelar")
                }
            }
        )
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp)
        ) {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item {
                    Column {
                        Text(
                            text = "Crear archivo comprimido",
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = "Elige tus archivos, ponle nombre y selecciona el formato.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Step 1: Selected files
                item {
                    SectionCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "1. Archivos seleccionados",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = if (state.selectedItems.isEmpty()) {
                                        "Todavía no has elegido archivos"
                                    } else {
                                        "${state.selectedItems.size} ${if (state.selectedItems.size == 1) "elemento" else "elementos"} · ${FormatUtils.formatBytes(state.totalSelectedBytes)}"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (state.selectedItems.isNotEmpty()) {
                                TextButton(
                                    onClick = onClearAll,
                                    modifier = Modifier.testTag("compress_clear_button")
                                ) {
                                    Icon(
                                        Icons.Rounded.DeleteOutline,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Limpiar")
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = onAddFiles,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("compress_add_files_button"),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Icon(Icons.Rounded.NoteAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Archivos", maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = onAddFolder,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("compress_add_folder_button"),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Icon(Icons.Rounded.CreateNewFolder, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Carpeta", maxLines = 1)
                            }
                        }

                        if (state.selectedItems.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(12.dp))
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Spacer(modifier = Modifier.height(6.dp))
                            val shownItems = state.selectedItems.take(8)
                            shownItems.forEach { item ->
                                val visual = fileVisualForName(item.displayName)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(visual.tint.copy(alpha = 0.14f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = visual.icon,
                                            contentDescription = null,
                                            tint = visual.tint,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = item.displayName,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = if (item.isFromFolder) {
                                                "${item.relativePath.substringBeforeLast('/')} · ${FormatUtils.formatBytes(item.sizeBytes)}"
                                            } else {
                                                FormatUtils.formatBytes(item.sizeBytes)
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    IconButton(
                                        onClick = { onRemoveItem(item.id) },
                                        modifier = Modifier.testTag("remove_item_${item.id}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = "Quitar ${item.displayName}",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                            if (state.selectedItems.size > shownItems.size) {
                                Text(
                                    text = "y ${state.selectedItems.size - shownItems.size} archivos más…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 4.dp, start = 46.dp)
                                )
                            }
                        }
                    }
                }

                // Step 2: Archive Name & Format
                item {
                    SectionCard {
                        Text(
                            text = "2. Nombre y formato",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedTextField(
                            value = state.archiveName,
                            onValueChange = onArchiveNameChange,
                            label = { Text("Nombre del archivo") },
                            singleLine = true,
                            suffix = {
                                Text(
                                    text = ".${state.selectedFormat.extension}",
                                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = MonoFontFamily),
                                    color = MaterialTheme.colorScheme.primary
                                )
                            },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("archive_name_input")
                        )

                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = "Formato",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FormatOptionCard(
                                    format = ArchiveFormat.ZIP,
                                    selected = state.selectedFormat == ArchiveFormat.ZIP,
                                    onClick = { onSelectFormat(ArchiveFormat.ZIP) },
                                    modifier = Modifier.weight(1f)
                                )
                                FormatOptionCard(
                                    format = ArchiveFormat.ZLB,
                                    selected = state.selectedFormat == ArchiveFormat.ZLB,
                                    onClick = { onSelectFormat(ArchiveFormat.ZLB) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FormatOptionCard(
                                    format = ArchiveFormat.TAR_XZ,
                                    selected = state.selectedFormat == ArchiveFormat.TAR_XZ,
                                    onClick = { onSelectFormat(ArchiveFormat.TAR_XZ) },
                                    modifier = Modifier.weight(1f)
                                )
                                FormatOptionCard(
                                    format = ArchiveFormat.TAR_GZ,
                                    selected = state.selectedFormat == ArchiveFormat.TAR_GZ,
                                    onClick = { onSelectFormat(ArchiveFormat.TAR_GZ) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FormatOptionCard(
                                    format = ArchiveFormat.TAR,
                                    selected = state.selectedFormat == ArchiveFormat.TAR,
                                    onClick = { onSelectFormat(ArchiveFormat.TAR) },
                                    modifier = Modifier.weight(1f)
                                )
                                FormatOptionCard(
                                    format = ArchiveFormat.CBZ,
                                    selected = state.selectedFormat == ArchiveFormat.CBZ,
                                    onClick = { onSelectFormat(ArchiveFormat.CBZ) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FormatOptionCard(
                                    format = ArchiveFormat.XZ,
                                    selected = state.selectedFormat == ArchiveFormat.XZ,
                                    onClick = { onSelectFormat(ArchiveFormat.XZ) },
                                    modifier = Modifier.weight(1f)
                                )
                                FormatOptionCard(
                                    format = ArchiveFormat.GZ,
                                    selected = state.selectedFormat == ArchiveFormat.GZ,
                                    onClick = { onSelectFormat(ArchiveFormat.GZ) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }

                        if (!state.selectedFormat.supportsMultiFile && state.selectedItems.size > 1) {
                            val targetLabel = if (state.selectedFormat == ArchiveFormat.XZ) "TAR.XZ" else "TAR.GZ"
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.secondaryContainer)
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.Rounded.Info,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "${state.selectedFormat.label} guarda 1 solo archivo. Como elegiste varios, usaremos $targetLabel automáticamente.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                            }
                        }
                    }
                }

                // Inline optional security selector when custom format ZLB is selected
                item {
                    AnimatedVisibility(
                        visible = state.selectedFormat == ArchiveFormat.ZLB,
                        enter = expandVertically(),
                        exit = shrinkVertically()
                    ) {
                        SectionCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(MaterialTheme.colorScheme.primaryContainer),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Shield,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Seguridad de tu .zlb (opcional)",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "Formato propio de ZipLibre: elige si quieres protegerlo.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                SecurityModeOption(
                                    title = "Sin contraseña",
                                    subtitle = "Abierto y rápido",
                                    icon = Icons.Rounded.LockOpen,
                                    selected = !state.usePassword,
                                    onClick = { onTogglePassword(false) },
                                    testTag = "zlb_security_open",
                                    modifier = Modifier.weight(1f)
                                )
                                SecurityModeOption(
                                    title = "AES-256-GCM",
                                    subtitle = "Con contraseña",
                                    icon = Icons.Rounded.Lock,
                                    selected = state.usePassword,
                                    onClick = { onTogglePassword(true) },
                                    testTag = "zlb_security_encrypted",
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            AnimatedVisibility(visible = state.usePassword) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    OutlinedTextField(
                                        value = state.password,
                                        onValueChange = onPasswordChange,
                                        label = { Text("Contraseña para proteger el .zlb") },
                                        singleLine = true,
                                        shape = RoundedCornerShape(14.dp),
                                        visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                        trailingIcon = {
                                            IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                                Icon(
                                                    imageVector = if (passwordVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                                    contentDescription = if (passwordVisible) "Ocultar contraseña" else "Mostrar contraseña"
                                                )
                                            }
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("zlb_password_input")
                                    )
                                    Text(
                                        text = "Protegido con 600.000 iteraciones PBKDF2 y verificación anti-manipulación. Si olvidas la contraseña no podrá abrirse.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }

                // Always-accessible switch to delete original source files after verified compression
                item {
                    SectionCard {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onToggleDeleteOriginals(!state.deleteOriginalsAfterCompress) }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(
                                        if (state.deleteOriginalsAfterCompress) MaterialTheme.colorScheme.secondaryContainer
                                        else MaterialTheme.colorScheme.surfaceVariant
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = null,
                                    tint = if (state.deleteOriginalsAfterCompress) MaterialTheme.colorScheme.secondary
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Eliminar originales al comprimir",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Libera espacio tras confirmar el guardado",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Switch(
                                checked = state.deleteOriginalsAfterCompress,
                                onCheckedChange = onToggleDeleteOriginals,
                                modifier = Modifier.testTag("delete_originals_switch")
                            )
                        }
                        AnimatedVisibility(visible = state.deleteOriginalsAfterCompress) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 10.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f))
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.Rounded.Info,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Solo se borrarán si el archivo comprimido queda guardado correctamente en Download/ZipLibre.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                            }
                        }
                    }
                }

                // Step 3: Advanced Options Accordion
                item {
                    SectionCard {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(onClick = onToggleAdvanced)
                                .padding(vertical = 4.dp)
                                .testTag("advanced_options_toggle"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Tune,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Opciones avanzadas",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = buildString {
                                        append(state.selectedStrength.label)
                                        if (state.usePassword && state.selectedFormat.supportsPassword) append(" · Con contraseña")
                                        if (state.splitOption != SplitOption.NONE && state.selectedFormat.supportsSplit) append(" · Partes ${state.splitOption.label}")
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Icon(
                                imageVector = if (state.advancedExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                contentDescription = if (state.advancedExpanded) "Ocultar opciones" else "Mostrar opciones"
                            )
                        }

                        AnimatedVisibility(
                            visible = state.advancedExpanded,
                            enter = expandVertically(),
                            exit = shrinkVertically()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                // Compression level
                                if (state.selectedFormat.supportsCompressionLevel) {
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(
                                            text = "Nivel de compresión",
                                            style = MaterialTheme.typography.titleSmall
                                        )
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            CompressionStrength.entries.forEach { level ->
                                                SelectablePill(
                                                    label = level.label,
                                                    selected = state.selectedStrength == level,
                                                    onClick = { onSelectStrength(level) },
                                                    modifier = Modifier.testTag("strength_${level.name.lowercase()}")
                                                )
                                            }
                                        }
                                        Text(
                                            text = state.selectedStrength.description,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }

                                // Password protection (ZIP / CBZ; ZLB uses the inline security card above)
                                if (state.selectedFormat.supportsPassword && state.selectedFormat != ArchiveFormat.ZLB) {
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                Icons.Rounded.Lock,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.secondary,
                                                modifier = Modifier.size(20.dp)
                                            )
                                            Spacer(modifier = Modifier.width(10.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = "Proteger con contraseña",
                                                    style = MaterialTheme.typography.titleSmall
                                                )
                                                Text(
                                                    text = "AES-256 estándar ZIP (para 600.000 iteraciones usa .zlb)",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            Switch(
                                                checked = state.usePassword,
                                                onCheckedChange = onTogglePassword,
                                                modifier = Modifier.testTag("encrypt_switch")
                                            )
                                        }

                                        AnimatedVisibility(visible = state.usePassword) {
                                            OutlinedTextField(
                                                value = state.password,
                                                onValueChange = onPasswordChange,
                                                label = { Text("Contraseña para abrir el ${state.selectedFormat.label}") },
                                                singleLine = true,
                                                shape = RoundedCornerShape(14.dp),
                                                visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                                trailingIcon = {
                                                    IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                                        Icon(
                                                            imageVector = if (passwordVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                                            contentDescription = if (passwordVisible) "Ocultar contraseña" else "Mostrar contraseña"
                                                        )
                                                    }
                                                },
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .testTag("encrypt_password_input")
                                            )
                                        }
                                    }
                                }

                                // Split archive into volumes (ZIP)
                                if (state.selectedFormat.supportsSplit) {
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(
                                            text = "Dividir en partes (para archivos grandes)",
                                            style = MaterialTheme.typography.titleSmall
                                        )
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            SplitOption.entries.forEach { opt ->
                                                SelectablePill(
                                                    label = opt.label,
                                                    selected = state.splitOption == opt,
                                                    onClick = { onSelectSplit(opt) },
                                                    modifier = Modifier.testTag("split_${opt.name.lowercase()}")
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Sticky Bottom CTA Bar
            Surface(
                color = MaterialTheme.colorScheme.background,
                tonalElevation = 0.dp
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    Button(
                        onClick = {
                            if (state.deleteOriginalsAfterCompress) {
                                confirmDeleteOriginalsDialog = true
                            } else {
                                onCompress()
                            }
                        },
                        enabled = state.selectedItems.isNotEmpty(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .testTag("compress_now_button"),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Archive,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (state.selectedItems.isEmpty()) {
                                "Elige archivos para comprimir"
                            } else {
                                "Comprimir en ${state.selectedFormat.label}"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionCard(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(20.dp))
                .padding(16.dp)
        ) {
            content()
        }
    }
}

@Composable
private fun FormatOptionCard(
    format: ArchiveFormat,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
    val border = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    val titleColor = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .border(width = if (selected) 2.dp else 1.dp, color = border, shape = RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp)
            .testTag("format_card_${format.name.lowercase()}"),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = format.label,
                style = MaterialTheme.typography.titleSmall.copy(fontFamily = MonoFontFamily),
                fontWeight = FontWeight.Bold,
                color = titleColor
            )
            if (format.supportsPassword) {
                Icon(
                    imageVector = Icons.Rounded.Lock,
                    contentDescription = "Permite contraseña",
                    tint = titleColor.copy(alpha = 0.7f),
                    modifier = Modifier.size(13.dp)
                )
            }
            if (format.isCustomFormat) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(
                            if (selected) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.secondaryContainer
                        )
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "Propio",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (selected) MaterialTheme.colorScheme.onPrimary
                        else MaterialTheme.colorScheme.onSecondaryContainer,
                        maxLines = 1
                    )
                }
            }
        }
        Text(
            text = format.shortDesc,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2
        )
    }
}

@Composable
private fun SecurityModeOption(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier
) {
    val bg = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
    val border = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    val fg = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface

    Row(
        modifier = modifier
            .height(58.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .border(width = if (selected) 2.dp else 1.dp, color = border, shape = RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
