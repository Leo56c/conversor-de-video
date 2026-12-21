package com.leandro.conversorvideo

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.leandro.conversorvideo.ui.theme.AppColors
import com.leandro.conversorvideo.ui.theme.ConversorTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ConversorTheme {
                ConversorScreen()
            }
        }
    }
}

@Composable
fun ConversorScreen(vm: ConversorViewModel = viewModel()) {
    val state by vm.uiState.collectAsState()

    val pickInputLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) vm.onEntradaSeleccionada(uri)
    }

    val createOutputLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(
            StorageHelper.mimeTypeForFilename(state.archivoSalidaNombre.ifBlank { "video.mp4" })
        )
    ) { uri ->
        if (uri != null) vm.onDestinoCustomSeleccionado(uri)
    }

    val pageScroll = rememberScrollState()
    val logScroll = rememberScrollState()

    LaunchedEffect(state.logs) {
        logScroll.animateScrollTo(logScroll.maxValue)
    }

    state.dialogo?.let { dlg ->
        AlertDialog(
            onDismissRequest = { vm.dismissDialog() },
            containerColor = AppColors.Surface,
            titleContentColor = if (dlg.esError) AppColors.Danger else AppColors.Text,
            textContentColor = AppColors.TextSec,
            title = { Text(dlg.titulo, fontWeight = FontWeight.Bold) },
            text = { Text(dlg.mensaje) },
            confirmButton = {
                TextButton(onClick = { vm.dismissDialog() }) {
                    Text("Aceptar", color = AppColors.Accent)
                }
            }
        )
    }

    state.renombrar?.let { req ->
        val nombreEditado = androidx.compose.runtime.remember(req) {
            androidx.compose.runtime.mutableStateOf(req.nombreSugerido)
        }
        AlertDialog(
            onDismissRequest = { },
            containerColor = AppColors.Surface,
            titleContentColor = AppColors.Text,
            textContentColor = AppColors.TextSec,
            title = { Text("Nombre del archivo", fontWeight = FontWeight.Bold) },
            text = {
                androidx.compose.material3.OutlinedTextField(
                    value = nombreEditado.value,
                    onValueChange = { nombreEditado.value = it },
                    label = { Text("Nombre (sin extensión)") },
                    singleLine = true,
                    colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                        focusedTextColor = AppColors.Text,
                        unfocusedTextColor = AppColors.Text,
                        focusedBorderColor = AppColors.Accent,
                        unfocusedBorderColor = AppColors.TextSec,
                        focusedLabelColor = AppColors.Accent,
                        unfocusedLabelColor = AppColors.TextSec,
                        cursorColor = AppColors.Accent
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = { vm.confirmarNombre(nombreEditado.value) }) {
                    Text("Guardar", color = AppColors.Accent)
                }
            },
            dismissButton = {
                TextButton(onClick = { vm.confirmarNombre(null) }) {
                    Text("Nombre original", color = AppColors.TextSec)
                }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AppColors.Bg)
            .safeDrawingPadding()
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        // ── Header ──
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Conversor de Video",
                color = AppColors.Text,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )

            Button(
                onClick = { vm.actualizarYtDlp() },
                enabled = !state.ocupado && !state.actualizando,
                colors = ButtonDefaults.buttonColors(
                    containerColor = AppColors.Purple,
                    contentColor = Color.White,
                    disabledContainerColor = AppColors.SurfaceAlt,
                    disabledContentColor = AppColors.TextDim
                ),
                shape = RoundedCornerShape(6.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (state.actualizando) "Actualizando..." else "Actualizar yt-dlp",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        Spacer(Modifier.height(6.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(if (state.ocupado || state.actualizando) AppColors.Warning else AppColors.Success)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = state.estado,
                color = AppColors.TextSec,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        HorizontalDivider(
            modifier = Modifier.padding(vertical = 10.dp),
            color = AppColors.Border
        )

        // ── Contenido desplazable ──
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(pageScroll),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // ── Card YouTube ──
            SectionCard(title = "DESCARGAR DE YOUTUBE") {
                DarkTextField(
                    value = state.urlYt,
                    onValueChange = vm::onUrlChange,
                    placeholder = "https://youtube.com/watch?v=...",
                    enabled = !state.ocupado
                )

                Spacer(Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        DarkDropdown(
                            selectedLabel = state.formatoYt.etiqueta,
                            items = FormatoYouTube.entries,
                            itemLabel = { it.etiqueta },
                            enabled = !state.ocupado,
                            onSelect = vm::onFormatoYtChange
                        )
                    }

                    Button(
                        onClick = { vm.descargarYouTube() },
                        enabled = !state.ocupado && !state.actualizando,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AppColors.Success,
                            contentColor = Color.White,
                            disabledContainerColor = AppColors.SurfaceAlt,
                            disabledContentColor = AppColors.TextDim
                        ),
                        shape = RoundedCornerShape(6.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Download,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Descargar", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }

                Spacer(Modifier.height(8.dp))

                // Recorte (Completo / Cortar)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioOption(
                        label = "Completo",
                        selected = !state.cortar,
                        enabled = !state.ocupado,
                        onClick = { vm.onCortarChange(false) }
                    )
                    Spacer(Modifier.width(12.dp))
                    RadioOption(
                        label = "Cortar",
                        selected = state.cortar,
                        enabled = !state.ocupado,
                        onClick = { vm.onCortarChange(true) }
                    )
                }

                if (state.cortar) {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            DarkTextField(
                                value = state.trimDesde,
                                onValueChange = vm::onTrimDesdeChange,
                                placeholder = "Desde (00:00:00)",
                                enabled = !state.ocupado
                            )
                        }
                        Box(modifier = Modifier.weight(1f)) {
                            DarkTextField(
                                value = state.trimHasta,
                                onValueChange = vm::onTrimHastaChange,
                                placeholder = "Hasta (00:01:30)",
                                enabled = !state.ocupado
                            )
                        }
                    }
                }
            }

            // ── Card Archivos ──
            SectionCard(title = "ARCHIVOS") {
                Text("Origen", color = AppColors.TextSec, fontSize = 12.sp)
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        DarkTextField(
                            value = state.archivoEntradaNombre,
                            onValueChange = {},
                            placeholder = "Elegí un video del dispositivo...",
                            readOnly = true
                        )
                    }
                    Button(
                        onClick = { pickInputLauncher.launch(arrayOf("video/*", "audio/*")) },
                        enabled = !state.ocupado,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AppColors.Warning,
                            contentColor = Color.White,
                            disabledContainerColor = AppColors.SurfaceAlt,
                            disabledContentColor = AppColors.TextDim
                        ),
                        shape = RoundedCornerShape(6.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.FolderOpen,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Elegir", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }

                Spacer(Modifier.height(10.dp))

                Text(
                    "Destino (por defecto se guarda en Descargas/ConversorVideo)",
                    color = AppColors.TextSec,
                    fontSize = 12.sp
                )
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        DarkTextField(
                            value = state.archivoSalidaNombre,
                            onValueChange = vm::onSalidaNombreChange,
                            placeholder = "video_convertido.mp4",
                            enabled = !state.ocupado
                        )
                    }
                    Button(
                        onClick = {
                            val suggested = state.archivoSalidaNombre
                                .ifBlank { "video_convertido${state.formatoSalida.extension}" }
                            createOutputLauncher.launch(suggested)
                        },
                        enabled = !state.ocupado,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AppColors.Warning,
                            contentColor = Color.White,
                            disabledContainerColor = AppColors.SurfaceAlt,
                            disabledContentColor = AppColors.TextDim
                        ),
                        shape = RoundedCornerShape(6.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Save,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Ruta", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            // ── Card Opciones de Conversión ──
            SectionCard(title = "OPCIONES DE CONVERSIÓN") {
                Text("Formato", color = AppColors.TextSec, fontSize = 12.sp)
                Spacer(Modifier.height(4.dp))
                DarkDropdown(
                    selectedLabel = state.formatoSalida.etiqueta,
                    items = FormatoSalida.entries,
                    itemLabel = { it.etiqueta },
                    enabled = !state.ocupado,
                    onSelect = vm::onFormatoSalidaChange
                )

                Spacer(Modifier.height(10.dp))

                Text("Resolución", color = AppColors.TextSec, fontSize = 12.sp)
                Spacer(Modifier.height(4.dp))
                DarkDropdown(
                    selectedLabel = if (state.formatoSalida.soloAudio) {
                        "No aplica (solo audio)"
                    } else {
                        state.resolucion.etiqueta
                    },
                    items = Resolucion.entries,
                    itemLabel = { it.etiqueta },
                    enabled = !state.ocupado && !state.formatoSalida.soloAudio,
                    onSelect = vm::onResolucionChange
                )
            }

            // ── Progreso ──
            Column(modifier = Modifier.fillMaxWidth()) {
                LinearProgressIndicator(
                    progress = { (state.progreso / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp)),
                    color = AppColors.Accent,
                    trackColor = AppColors.ProgressBg
                )
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = state.estado,
                        color = AppColors.TextSec,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (state.mostrarPorcentaje) {
                        Text(
                            text = "${state.progreso}%",
                            color = AppColors.TextDim,
                            fontSize = 12.sp
                        )
                    }
                }
            }

            // ── Detalle (Log) ──
            Column(modifier = Modifier.fillMaxWidth()) {
                Text("DETALLE", color = AppColors.TextDim, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 4.dp),
                    color = AppColors.Border
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp)
                        .background(AppColors.Surface, RoundedCornerShape(6.dp))
                        .border(1.dp, AppColors.Border, RoundedCornerShape(6.dp))
                        .padding(10.dp)
                        .verticalScroll(logScroll)
                ) {
                    Text(
                        text = state.logs.ifEmpty { "Esperando acción..." },
                        color = AppColors.TextSec,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // ── Botones inferiores ──
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Button(
                onClick = { vm.detenerOperacion() },
                enabled = state.ocupado,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(
                    containerColor = AppColors.Danger,
                    contentColor = Color.White,
                    disabledContainerColor = AppColors.SurfaceAlt,
                    disabledContentColor = AppColors.TextDim
                ),
                shape = RoundedCornerShape(6.dp),
                contentPadding = PaddingValues(vertical = 12.dp)
            ) {
                Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Detener", fontWeight = FontWeight.Bold, fontSize = 14.sp)
            }

            Button(
                onClick = { vm.iniciarConversion() },
                enabled = !state.ocupado && !state.actualizando,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(
                    containerColor = AppColors.Accent,
                    contentColor = Color.White,
                    disabledContainerColor = AppColors.SurfaceAlt,
                    disabledContentColor = AppColors.TextDim
                ),
                shape = RoundedCornerShape(6.dp),
                contentPadding = PaddingValues(vertical = 12.dp)
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Convertir", fontWeight = FontWeight.Bold, fontSize = 14.sp)
            }
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = AppColors.Surface,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, AppColors.Border)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(AppColors.Accent)
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Text(
                    text = title,
                    color = AppColors.Accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(8.dp))
                content()
            }
        }
    }
}

@Composable
private fun DarkTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    enabled: Boolean = true,
    readOnly: Boolean = false
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(AppColors.Bg, RoundedCornerShape(6.dp))
            .border(1.dp, AppColors.Border, RoundedCornerShape(6.dp))
            .padding(horizontal = 10.dp, vertical = 10.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        if (value.isEmpty()) {
            Text(
                text = placeholder,
                color = AppColors.TextDim,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            readOnly = readOnly,
            singleLine = true,
            textStyle = TextStyle(
                color = if (enabled) AppColors.Text else AppColors.TextDim,
                fontSize = 13.sp
            ),
            cursorBrush = SolidColor(AppColors.Accent),
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun <T> DarkDropdown(
    selectedLabel: String,
    items: List<T>,
    itemLabel: (T) -> String,
    enabled: Boolean,
    onSelect: (T) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(AppColors.Bg, RoundedCornerShape(6.dp))
                .border(1.dp, AppColors.Border, RoundedCornerShape(6.dp))
                .clickable(enabled = enabled) { expanded = true }
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = selectedLabel,
                color = if (enabled) AppColors.Text else AppColors.TextDim,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = Icons.Default.ArrowDropDown,
                contentDescription = null,
                tint = AppColors.TextSec,
                modifier = Modifier.size(18.dp)
            )
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.background(AppColors.SurfaceAlt)
        ) {
            items.forEach { item ->
                DropdownMenuItem(
                    text = {
                        Text(
                            text = itemLabel(item),
                            color = AppColors.Text,
                            fontSize = 13.sp
                        )
                    },
                    onClick = {
                        expanded = false
                        onSelect(item)
                    }
                )
            }
        }
    }
}

@Composable
private fun RadioOption(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.clickable(enabled = enabled, onClick = onClick)
    ) {
        RadioButton(
            selected = selected,
            onClick = if (enabled) onClick else null,
            colors = RadioButtonDefaults.colors(
                selectedColor = AppColors.Accent,
                unselectedColor = AppColors.TextSec,
                disabledSelectedColor = AppColors.TextDim,
                disabledUnselectedColor = AppColors.TextDim
            ),
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            color = if (enabled) AppColors.TextSec else AppColors.TextDim,
            fontSize = 13.sp
        )
    }
}
