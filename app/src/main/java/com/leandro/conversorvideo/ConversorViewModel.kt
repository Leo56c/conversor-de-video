package com.leandro.conversorvideo

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFprobeKit
import com.arthenica.ffmpegkit.ReturnCode
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

data class DialogoMensaje(
    val titulo: String,
    val mensaje: String,
    val esError: Boolean = false
)

data class ConversorUiState(
    val urlYt: String = "",
    val formatoYt: FormatoYouTube = FormatoYouTube.MP4_MEJOR,
    val cortar: Boolean = false,
    val trimDesde: String = "",
    val trimHasta: String = "",
    val archivoEntradaNombre: String = "",
    val archivoEntradaLocalPath: String? = null,
    val archivoSalidaNombre: String = "",
    val destinoCustomUri: Uri? = null,
    val formatoSalida: FormatoSalida = FormatoSalida.MP4_ESTANDAR,
    val resolucion: Resolucion = Resolucion.ORIGINAL,
    val progreso: Int = 0,
    val mostrarPorcentaje: Boolean = false,
    val estado: String = "Listo.",
    val logs: String = "",
    val ocupado: Boolean = false,
    val descargando: Boolean = false,
    val actualizando: Boolean = false,
    val dialogo: DialogoMensaje? = null
)

class ConversorViewModel(application: Application) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(ConversorUiState())
    val uiState: StateFlow<ConversorUiState> = _uiState.asStateFlow()

    private val logLines = ArrayDeque<String>()
    private val maxLogLines = 350

    @Volatile
    private var cancelado = false

    @Volatile
    private var activeYtProcessId: String? = null

    @Volatile
    private var activeFfmpegSessionId: Long? = null

    init {
        val crashFile = File(application.filesDir, ConversorApp.CRASH_FILE_NAME)
        if (crashFile.exists()) {
            val crashText = runCatching { crashFile.readText() }.getOrNull()
            runCatching { crashFile.delete() }
            if (!crashText.isNullOrBlank()) {
                val resumen = crashText.lines().take(12).joinToString("\n")
                appendLog("[ÚLTIMO ERROR INESPERADO]\n$crashText")
                _uiState.update {
                    it.copy(
                        estado = "Se recuperó un error anterior.",
                        dialogo = DialogoMensaje("Error en ejecución anterior", resumen, esError = true)
                    )
                }
            }
        }

        ConversorApp.initError?.let { err ->
            appendLog("[AVISO] Error al inicializar librerías nativas: $err")
            _uiState.update {
                it.copy(
                    estado = "Error de inicialización.",
                    dialogo = DialogoMensaje("Error de inicialización", err, esError = true)
                )
            }
        }
    }

    fun onUrlChange(value: String) = _uiState.update { it.copy(urlYt = value) }
    fun onFormatoYtChange(formato: FormatoYouTube) = _uiState.update { it.copy(formatoYt = formato) }
    fun onCortarChange(cortar: Boolean) = _uiState.update { it.copy(cortar = cortar) }
    fun onTrimDesdeChange(value: String) = _uiState.update { it.copy(trimDesde = value) }
    fun onTrimHastaChange(value: String) = _uiState.update { it.copy(trimHasta = value) }
    fun onResolucionChange(res: Resolucion) = _uiState.update { it.copy(resolucion = res) }
    fun onSalidaNombreChange(nombre: String) = _uiState.update {
        it.copy(archivoSalidaNombre = nombre, destinoCustomUri = null)
    }

    fun onFormatoSalidaChange(formato: FormatoSalida) {
        _uiState.update { state ->
            val nuevoNombre = actualizarExtensionNombre(state.archivoSalidaNombre, formato.extension)
            state.copy(
                formatoSalida = formato,
                archivoSalidaNombre = nuevoNombre,
                destinoCustomUri = null
            )
        }
    }

    fun dismissDialog() = _uiState.update { it.copy(dialogo = null) }

    fun onEntradaSeleccionada(uri: Uri) {
        viewModelScope.launch {
            val context = getApplication<Application>()
            _uiState.update { it.copy(estado = "Preparando archivo...", ocupado = true) }
            try {
                val displayName = withContext(Dispatchers.IO) {
                    StorageHelper.getDisplayName(context, uri)
                }
                val safeName = displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                val workInputDir = File(StorageHelper.getWorkDir(context), "inputs").apply {
                    deleteRecursively()
                    mkdirs()
                }
                val localFile = File(workInputDir, safeName)
                withContext(Dispatchers.IO) {
                    StorageHelper.copyUriToFile(context, uri, localFile)
                }
                val baseName = displayName.substringBeforeLast('.', displayName)
                val ext = _uiState.value.formatoSalida.extension
                _uiState.update {
                    it.copy(
                        archivoEntradaNombre = displayName,
                        archivoEntradaLocalPath = localFile.absolutePath,
                        archivoSalidaNombre = "${baseName}_convertido$ext",
                        destinoCustomUri = null,
                        estado = "Listo.",
                        ocupado = false
                    )
                }
                appendLog("Archivo cargado: $displayName")
            } catch (e: Throwable) {
                _uiState.update {
                    it.copy(
                        estado = "Error al abrir archivo.",
                        ocupado = false,
                        dialogo = DialogoMensaje(
                            "Error",
                            e.message ?: "No se pudo leer el archivo seleccionado.",
                            esError = true
                        )
                    )
                }
            }
        }
    }

    fun onDestinoCustomSeleccionado(uri: Uri) {
        val context = getApplication<Application>()
        viewModelScope.launch {
            val name = withContext(Dispatchers.IO) { StorageHelper.getDisplayName(context, uri) }
            _uiState.update {
                it.copy(
                    archivoSalidaNombre = name,
                    destinoCustomUri = uri
                )
            }
        }
    }

    fun actualizarYtDlp() {
        val state = _uiState.value
        if (state.ocupado || state.actualizando) return

        viewModelScope.launch {
            val context = getApplication<Application>()
            clearLogs()
            _uiState.update {
                it.copy(actualizando = true, estado = "Actualizando yt-dlp...")
            }
            appendLog("Buscando la última versión de yt-dlp...")

            try {
                val status = withContext(Dispatchers.IO) {
                    YoutubeDL.getInstance().updateYoutubeDL(context, YoutubeDL.UpdateChannel.STABLE)
                }
                val version = withContext(Dispatchers.IO) {
                    YoutubeDL.getInstance().version(context) ?: "desconocida"
                }
                val textoEstado = when (status) {
                    YoutubeDL.UpdateStatus.DONE -> "yt-dlp actualizado a $version."
                    YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE -> "yt-dlp ya está al día ($version)."
                    else -> "yt-dlp ($version)."
                }
                appendLog("Estado: $status — Versión: $version")
                _uiState.update {
                    it.copy(
                        actualizando = false,
                        estado = textoEstado,
                        dialogo = DialogoMensaje("Listo", "$textoEstado\n\nVersión actual: $version")
                    )
                }
            } catch (e: Throwable) {
                val msg = e.message ?: "Error al actualizar yt-dlp."
                appendLog("[ERROR] $msg")
                _uiState.update {
                    it.copy(
                        actualizando = false,
                        estado = "No se pudo actualizar yt-dlp.",
                        dialogo = DialogoMensaje("Error", msg, esError = true)
                    )
                }
            }
        }
    }

    fun descargarYouTube() {
        val state = _uiState.value
        val url = state.urlYt.trim()
        if (url.isEmpty()) {
            _uiState.update {
                it.copy(dialogo = DialogoMensaje("Error", "Ingresa una URL de YouTube primero.", esError = true))
            }
            return
        }
        if (state.ocupado || state.actualizando) return

        cancelado = false
        clearLogs()
        _uiState.update {
            it.copy(
                ocupado = true,
                descargando = true,
                progreso = 0,
                mostrarPorcentaje = true,
                estado = "Descargando video de YouTube..."
            )
        }

        viewModelScope.launch {
            val context = getApplication<Application>()
            val ytDir = File(StorageHelper.getWorkDir(context), "yt_downloads").apply {
                deleteRecursively()
                mkdirs()
            }

            try {
                val processId = "yt_${UUID.randomUUID()}"
                activeYtProcessId = processId

                val request = buildYoutubeRequest(url, ytDir, state, fallbackAndroid = false)
                appendLog("Iniciando descarga con yt-dlp...")

                var exito = false
                var ultimoError: String? = null

                try {
                    val response = withContext(Dispatchers.IO) {
                        YoutubeDL.getInstance().execute(request, processId) { progress, _, line ->
                            if (line.isNotBlank()) appendLog(line)
                            if (progress >= 0f) {
                                val pct = progress.toInt().coerceIn(0, 100)
                                _uiState.update {
                                    it.copy(progreso = pct, estado = "Descargando... $pct%")
                                }
                            }
                        }
                    }
                    if (response.exitCode == 0) {
                        exito = true
                    } else {
                        ultimoError = response.err.ifBlank { "yt-dlp finalizó con código ${response.exitCode}" }
                    }
                } catch (e: YoutubeDL.CanceledException) {
                    throw e
                } catch (e: Throwable) {
                    ultimoError = e.message
                }

                // Reintento con cliente android + formato 18 si falló y no fue cancelado
                if (!exito && !cancelado) {
                    appendLog("\n[Reintentando con cliente alternativo (android)...]")
                    _uiState.update { it.copy(estado = "Reintentando descarga...") }

                    val retryId = "yt_retry_${UUID.randomUUID()}"
                    activeYtProcessId = retryId
                    val retryReq = buildYoutubeRequest(url, ytDir, state, fallbackAndroid = true)

                    try {
                        val retryResp = withContext(Dispatchers.IO) {
                            YoutubeDL.getInstance().execute(retryReq, retryId) { progress, _, line ->
                                if (line.isNotBlank()) appendLog(line)
                                if (progress >= 0f) {
                                    val pct = progress.toInt().coerceIn(0, 100)
                                    _uiState.update {
                                        it.copy(progreso = pct, estado = "Descargando... $pct%")
                                    }
                                }
                            }
                        }
                        if (retryResp.exitCode == 0) {
                            exito = true
                        } else {
                            ultimoError = retryResp.err.ifBlank { ultimoError ?: "Error en descarga" }
                        }
                    } catch (e: YoutubeDL.CanceledException) {
                        throw e
                    } catch (e: Throwable) {
                        ultimoError = e.message ?: ultimoError
                    }
                }

                if (cancelado) {
                    _uiState.update {
                        it.copy(
                            ocupado = false,
                            descargando = false,
                            mostrarPorcentaje = false,
                            estado = "Descarga detenida por el usuario."
                        )
                    }
                    appendLog("\n[Proceso detenido por el usuario]")
                    return@launch
                }

                val descargado = ytDir.listFiles()
                    ?.filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") }
                    ?.maxByOrNull { it.lastModified() }

                if (exito && descargado != null && descargado.exists()) {
                    val base = descargado.name.substringBeforeLast('.', descargado.name)

                    if (state.formatoYt == FormatoYouTube.MP4_ANDROID) {
                        val outDir = File(StorageHelper.getWorkDir(context), "outputs").apply {
                            deleteRecursively()
                            mkdirs()
                        }
                        val salidaAndroid = File(outDir, "${base}_android.mp4")

                        _uiState.update {
                            it.copy(
                                descargando = false,
                                progreso = 0,
                                mostrarPorcentaje = true,
                                estado = "Convirtiendo a formato Android..."
                            )
                        }
                        appendLog("\n[Convirtiendo descarga a Android (compatibilidad maxima)...]")

                        ejecutarFfmpeg(
                            entradaPath = descargado.absolutePath,
                            salidaTemp = salidaAndroid,
                            formato = FormatoSalida.ANDROID_MAX_COMPAT,
                            resolucion = Resolucion.ORIGINAL,
                            cortar = false,
                            trimDesde = "",
                            trimHasta = ""
                        ) { rc ->
                            handleConversionResult(
                                context = context,
                                rc = rc,
                                salidaTemp = salidaAndroid,
                                customUri = null,
                                customName = salidaAndroid.name,
                                onSaved = { destinoTexto ->
                                    val extSalida = _uiState.value.formatoSalida.extension
                                    _uiState.update {
                                        it.copy(
                                            ocupado = false,
                                            descargando = false,
                                            progreso = 100,
                                            mostrarPorcentaje = false,
                                            estado = "Descarga Android completada.",
                                            archivoEntradaNombre = descargado.name,
                                            archivoEntradaLocalPath = descargado.absolutePath,
                                            archivoSalidaNombre = "${base}_convertido$extSalida",
                                            destinoCustomUri = null,
                                            dialogo = DialogoMensaje(
                                                "Listo",
                                                "Video Android guardado en:\n$destinoTexto"
                                            )
                                        )
                                    }
                                }
                            )
                        }
                        return@launch
                    }

                    val rutaPublica = withContext(Dispatchers.IO) {
                        StorageHelper.exportToPublicDownloads(context, descargado)
                    }
                    val extSalida = _uiState.value.formatoSalida.extension

                    _uiState.update {
                        it.copy(
                            ocupado = false,
                            descargando = false,
                            progreso = 100,
                            mostrarPorcentaje = false,
                            estado = "Descarga completada.",
                            archivoEntradaNombre = descargado.name,
                            archivoEntradaLocalPath = descargado.absolutePath,
                            archivoSalidaNombre = "${base}_convertido$extSalida",
                            destinoCustomUri = null,
                            dialogo = DialogoMensaje(
                                "Listo",
                                "Video descargado en:\n$rutaPublica\n\nYa quedó cargado como origen por si querés convertirlo."
                            )
                        )
                    }
                } else {
                    throw IllegalStateException(ultimoError ?: "No se detectó el archivo descargado.")
                }
            } catch (_: YoutubeDL.CanceledException) {
                appendLog("\n[Proceso detenido por el usuario]")
                _uiState.update {
                    it.copy(
                        ocupado = false,
                        descargando = false,
                        mostrarPorcentaje = false,
                        estado = "Descarga detenida por el usuario."
                    )
                }
            } catch (e: Throwable) {
                val msg = e.message ?: "La descarga falló."
                appendLog("\n[ERROR] $msg")
                _uiState.update {
                    it.copy(
                        ocupado = false,
                        descargando = false,
                        mostrarPorcentaje = false,
                        estado = "La descarga falló.",
                        dialogo = DialogoMensaje("Error", msg, esError = true)
                    )
                }
            } finally {
                activeYtProcessId = null
            }
        }
    }

    private fun buildYoutubeRequest(
        url: String,
        outputDir: File,
        state: ConversorUiState,
        fallbackAndroid: Boolean
    ): YoutubeDLRequest {
        return YoutubeDLRequest(url).apply {
            addOption("--no-playlist")
            addOption("--newline")
            addOption("--no-warnings")

            if (fallbackAndroid) {
                addOption("--extractor-args", "youtube:player_client=android")
            }

            when (state.formatoYt) {
                FormatoYouTube.MP3_320 -> {
                    addOption("-x")
                    addOption("--audio-format", "mp3")
                    addOption("--audio-quality", "0")
                }
                FormatoYouTube.MP3_192 -> {
                    addOption("-x")
                    addOption("--audio-format", "mp3")
                    addOption("--audio-quality", "5")
                }
                FormatoYouTube.FLAC -> {
                    addOption("-x")
                    addOption("--audio-format", "flac")
                }
                FormatoYouTube.MP4_MEJOR -> {
                    if (fallbackAndroid) {
                        addOption("-f", "18")
                    } else {
                        addOption("-f", "bestvideo[ext=mp4]+bestaudio[ext=m4a]/best")
                        addOption("--merge-output-format", "mp4")
                    }
                }
                FormatoYouTube.MP4_ANDROID -> {
                    if (fallbackAndroid) {
                        addOption("-f", "18")
                    } else {
                        addOption(
                            "-f",
                            "bestvideo[vcodec^=avc1][height<=1080][ext=mp4]+bestaudio[ext=m4a]/bestvideo[ext=mp4]+bestaudio[ext=m4a]/best"
                        )
                        addOption("--merge-output-format", "mp4")
                    }
                }
                FormatoYouTube.MEJOR_DISPONIBLE -> {
                    if (fallbackAndroid) {
                        addOption("-f", "18")
                    } else {
                        addOption("-f", "bestvideo+bestaudio/best")
                    }
                }
            }

            if (state.cortar) {
                val desde = state.trimDesde.trim()
                val hasta = state.trimHasta.trim()
                if (desde.isNotEmpty() || hasta.isNotEmpty()) {
                    val section = "*${desde.ifEmpty { "0" }}-${hasta.ifEmpty { "inf" }}"
                    addOption("--download-sections", section)
                    addOption("--force-keyframes-at-cuts")
                }
            }

            addOption("-o", File(outputDir, "%(title)s [%(id)s].%(ext)s").absolutePath)
        }
    }

    fun iniciarConversion() {
        val state = _uiState.value
        val entradaPath = state.archivoEntradaLocalPath

        if (entradaPath.isNullOrBlank() || !File(entradaPath).exists()) {
            _uiState.update {
                it.copy(
                    dialogo = DialogoMensaje(
                        "Falta archivo",
                        "Elegí primero el video a convertir.",
                        esError = true
                    )
                )
            }
            return
        }
        if (state.archivoSalidaNombre.isBlank()) {
            _uiState.update {
                it.copy(
                    dialogo = DialogoMensaje(
                        "Falta destino",
                        "Ingresá un nombre para el archivo de salida.",
                        esError = true
                    )
                )
            }
            return
        }
        if (state.ocupado || state.actualizando) return

        cancelado = false
        clearLogs()
        _uiState.update {
            it.copy(
                ocupado = true,
                descargando = false,
                progreso = 0,
                mostrarPorcentaje = true,
                estado = "Analizando video..."
            )
        }

        viewModelScope.launch {
            val context = getApplication<Application>()
            val outDir = File(StorageHelper.getWorkDir(context), "outputs").apply {
                deleteRecursively()
                mkdirs()
            }
            val safeOutName = ensureExtension(
                state.archivoSalidaNombre.trim().replace(Regex("[/\\\\]"), "_"),
                state.formatoSalida.extension
            )
            val salidaTemp = File(outDir, safeOutName)

            ejecutarFfmpeg(
                entradaPath = entradaPath,
                salidaTemp = salidaTemp,
                formato = state.formatoSalida,
                resolucion = state.resolucion,
                cortar = state.cortar,
                trimDesde = state.trimDesde,
                trimHasta = state.trimHasta
            ) { rc ->
                handleConversionResult(
                    context = context,
                    rc = rc,
                    salidaTemp = salidaTemp,
                    customUri = _uiState.value.destinoCustomUri,
                    customName = state.archivoSalidaNombre,
                    onSaved = { destinoTexto ->
                        _uiState.update {
                            it.copy(
                                ocupado = false,
                                progreso = 100,
                                mostrarPorcentaje = false,
                                estado = "Conversión completada con éxito.",
                                dialogo = DialogoMensaje(
                                    "Listo",
                                    "Video guardado en:\n$destinoTexto"
                                )
                            )
                        }
                    }
                )
            }
        }
    }

    private suspend fun ejecutarFfmpeg(
        entradaPath: String,
        salidaTemp: File,
        formato: FormatoSalida,
        resolucion: Resolucion,
        cortar: Boolean,
        trimDesde: String,
        trimHasta: String,
        onComplete: suspend (ReturnCode?) -> Unit
    ) {
        val duracionTotalMs = AtomicLong(
            withContext(Dispatchers.IO) {
                try {
                    val info = FFprobeKit.getMediaInformation(entradaPath)?.mediaInformation
                    val sec = info?.duration?.toDoubleOrNull()
                    if (sec != null && sec > 0) (sec * 1000.0).toLong() else -1L
                } catch (_: Throwable) {
                    -1L
                }
            }
        )

        val args = mutableListOf("-y")

        if (cortar) {
            val desde = trimDesde.trim()
            if (desde.isNotEmpty()) {
                args += listOf("-ss", desde)
            }
        }

        args += listOf("-i", entradaPath)

        if (cortar) {
            val hasta = trimHasta.trim()
            if (hasta.isNotEmpty()) {
                args += listOf("-to", hasta)
            }
        }

        if (!formato.soloAudio && resolucion.ancho != null && resolucion.alto != null) {
            val w = resolucion.ancho
            val h = resolucion.alto
            args += listOf(
                "-vf",
                "scale=$w:$h:force_original_aspect_ratio=decrease,pad=$w:$h:(ow-iw)/2:(oh-ih)/2"
            )
        }

        args += formato.args
        args += salidaTemp.absolutePath

        appendLog("Comando: ffmpeg ${args.joinToString(" ")}")

        val durationRegex = Regex("""Duration:\s*(\d+):(\d+):(\d+)\.(\d+)""")

        try {
            val session = FFmpegKit.executeWithArgumentsAsync(
                args.toTypedArray(),
                { completedSession ->
                    activeFfmpegSessionId = null
                    val rc = completedSession.returnCode
                    viewModelScope.launch {
                        onComplete(rc)
                    }
                },
                { log ->
                    val text = log.message?.trimEnd() ?: ""
                    if (text.isNotEmpty()) {
                        appendLog(text)
                        if (duracionTotalMs.get() <= 0L) {
                            durationRegex.find(text)?.let { m ->
                                val (h, mnt, s, _) = m.destructured
                                val totalMs = (h.toLong() * 3600 + mnt.toLong() * 60 + s.toLong()) * 1000L
                                if (totalMs > 0) duracionTotalMs.compareAndSet(-1L, totalMs)
                            }
                        }
                    }
                },
                { stats ->
                    val total = duracionTotalMs.get()
                    if (total > 0 && stats.time > 0) {
                        val pct = ((stats.time * 100.0) / total).toInt().coerceIn(0, 100)
                        _uiState.update {
                            it.copy(progreso = pct, estado = "Convirtiendo... $pct%")
                        }
                    }
                }
            )
            activeFfmpegSessionId = session.sessionId
        } catch (e: Throwable) {
            activeFfmpegSessionId = null
            val msg = e.message ?: e::class.java.simpleName
            appendLog("\n[ERROR FFmpegKit] $msg")
            _uiState.update {
                it.copy(
                    ocupado = false,
                    descargando = false,
                    mostrarPorcentaje = false,
                    estado = "No se pudo iniciar FFmpeg.",
                    dialogo = DialogoMensaje("Error al iniciar FFmpeg", msg, esError = true)
                )
            }
        }
    }

    private suspend fun handleConversionResult(
        context: Application,
        rc: ReturnCode?,
        salidaTemp: File,
        customUri: Uri?,
        customName: String,
        onSaved: (String) -> Unit
    ) {
        when {
            cancelado || ReturnCode.isCancel(rc) -> {
                withContext(Dispatchers.IO) { salidaTemp.delete() }
                appendLog("\n[Proceso detenido por el usuario]")
                _uiState.update {
                    it.copy(
                        ocupado = false,
                        descargando = false,
                        mostrarPorcentaje = false,
                        estado = "Conversión detenida por el usuario."
                    )
                }
            }
            ReturnCode.isSuccess(rc) && salidaTemp.exists() -> {
                try {
                    val destinoTexto = withContext(Dispatchers.IO) {
                        if (customUri != null) {
                            StorageHelper.copyFileToUri(context, salidaTemp, customUri)
                            customName
                        } else {
                            StorageHelper.exportToPublicDownloads(context, salidaTemp)
                        }
                    }
                    withContext(Dispatchers.IO) { salidaTemp.delete() }
                    onSaved(destinoTexto)
                } catch (e: Throwable) {
                    val msg = e.message ?: "Error al guardar el archivo convertido."
                    appendLog("\n[ERROR] $msg")
                    _uiState.update {
                        it.copy(
                            ocupado = false,
                            descargando = false,
                            mostrarPorcentaje = false,
                            estado = "Error al guardar archivo.",
                            dialogo = DialogoMensaje("Error", msg, esError = true)
                        )
                    }
                }
            }
            else -> {
                appendLog("\n[ERROR] FFmpeg finalizó con código ${rc?.value ?: -1}")
                _uiState.update {
                    it.copy(
                        ocupado = false,
                        descargando = false,
                        mostrarPorcentaje = false,
                        estado = "La conversión falló. Revisá el detalle.",
                        dialogo = DialogoMensaje(
                            "Error",
                            "ffmpeg finalizó con código ${rc?.value ?: -1}.",
                            esError = true
                        )
                    )
                }
            }
        }
    }

    fun detenerOperacion() {
        val state = _uiState.value
        if (!state.ocupado) return

        cancelado = true
        _uiState.update {
            it.copy(
                estado = if (state.descargando) "Deteniendo descarga..." else "Deteniendo conversión..."
            )
        }

        if (state.descargando) {
            activeYtProcessId?.let { id ->
                viewModelScope.launch(Dispatchers.IO) {
                    YoutubeDL.getInstance().destroyProcessById(id)
                }
            }
        } else {
            activeFfmpegSessionId?.let { id ->
                FFmpegKit.cancel(id)
            }
        }
    }

    private fun clearLogs() {
        synchronized(logLines) {
            logLines.clear()
        }
        _uiState.update { it.copy(logs = "") }
    }

    private fun appendLog(line: String) {
        val joined = synchronized(logLines) {
            for (l in line.split('\n')) {
                if (logLines.size >= maxLogLines) logLines.removeFirst()
                logLines.addLast(l)
            }
            logLines.joinToString("\n")
        }
        _uiState.update { it.copy(logs = joined) }
    }

    private fun actualizarExtensionNombre(nombreActual: String, nuevaExt: String): String {
        if (nombreActual.isBlank()) return ""
        val base = nombreActual.substringBeforeLast('.', nombreActual)
        return "$base$nuevaExt"
    }

    private fun ensureExtension(nombre: String, ext: String): String {
        return if (nombre.endsWith(ext, ignoreCase = true)) nombre else "$nombre$ext"
    }
}
