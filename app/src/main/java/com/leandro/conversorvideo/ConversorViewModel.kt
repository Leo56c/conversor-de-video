package com.leandro.conversorvideo

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.UUID

data class DialogoMensaje(
    val titulo: String,
    val mensaje: String,
    val esError: Boolean = false
)

data class SolicitudRenombrar(
    val nombreSugerido: String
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
    val dialogo: DialogoMensaje? = null,
    val renombrar: SolicitudRenombrar? = null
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
    private var activeFfmpegProcess: Process? = null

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
                    val response = ejecutarYtDlp(request, processId)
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

                // Reintento con clientes alternativos y selector flexible si falló
                if (!exito && !cancelado) {
                    if (!ultimoError.isNullOrBlank()) {
                        appendLog("[Intento 1 falló] $ultimoError")
                    }
                    appendLog("\n[Reintentando con clientes alternativos...]")
                    _uiState.update { it.copy(estado = "Reintentando descarga...") }

                    val retryId = "yt_retry_${UUID.randomUUID()}"
                    activeYtProcessId = retryId
                    val retryReq = buildYoutubeRequest(url, ytDir, state, fallbackAndroid = true)

                    try {
                        val retryResp = ejecutarYtDlp(retryReq, retryId)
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
                            context = context,
                            entradaPath = descargado.absolutePath,
                            salidaTemp = salidaAndroid,
                            formato = FormatoSalida.ANDROID_MAX_COMPAT,
                            resolucion = Resolucion.ORIGINAL,
                            cortar = false,
                            trimDesde = "",
                            trimHasta = "",
                            onSuccess = { destinoTexto ->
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
                        return@launch
                    }

                    archivoPendiente = descargado
                    _uiState.update {
                        it.copy(
                            ocupado = false,
                            descargando = false,
                            progreso = 100,
                            mostrarPorcentaje = false,
                            estado = "Elegí el nombre del archivo...",
                            renombrar = SolicitudRenombrar(base)
                        )
                    }
                    return@launch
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

    private var archivoPendiente: File? = null

    fun confirmarNombre(nombreElegido: String?) {
        val original = archivoPendiente
        archivoPendiente = null
        if (original == null) {
            _uiState.update { it.copy(renombrar = null) }
            return
        }
        _uiState.update {
            it.copy(renombrar = null, ocupado = true, estado = "Guardando archivo...")
        }

        viewModelScope.launch {
            val context = getApplication<Application>()
            try {
                val limpio = nombreElegido.orEmpty()
                    .filterNot { it in "\\/:*?\"<>|\r\n" }
                    .trim()
                    .trimEnd('.')

                val archivoFinal = withContext(Dispatchers.IO) {
                    if (limpio.isEmpty()) {
                        original
                    } else {
                        val ext = original.extension
                        val nuevoNombre = if (ext.isEmpty()) limpio else "$limpio.$ext"
                        val destino = File(original.parentFile, nuevoNombre)
                        if (destino.absolutePath == original.absolutePath || original.renameTo(destino)) destino else original
                    }
                }

                val rutaPublica = withContext(Dispatchers.IO) {
                    StorageHelper.exportToPublicDownloads(context, archivoFinal)
                }
                val base = archivoFinal.name.substringBeforeLast('.', archivoFinal.name)
                val extSalida = _uiState.value.formatoSalida.extension

                _uiState.update {
                    it.copy(
                        ocupado = false,
                        estado = "Descarga completada.",
                        archivoEntradaNombre = archivoFinal.name,
                        archivoEntradaLocalPath = archivoFinal.absolutePath,
                        archivoSalidaNombre = "${base}_convertido$extSalida",
                        destinoCustomUri = null,
                        dialogo = DialogoMensaje(
                            "Listo",
                            "Video descargado en:\n$rutaPublica\n\nYa quedó cargado como origen por si querés convertirlo."
                        )
                    )
                }
            } catch (e: Throwable) {
                val msg = e.message ?: "No se pudo guardar el archivo."
                appendLog("\n[ERROR] $msg")
                _uiState.update {
                    it.copy(
                        ocupado = false,
                        estado = "No se pudo guardar.",
                        dialogo = DialogoMensaje("Error", msg, esError = true)
                    )
                }
            }
        }
    }

    private suspend fun ejecutarYtDlp(request: YoutubeDLRequest, processId: String) =
        withContext(Dispatchers.IO) {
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

            val libqjs = File(getApplication<Application>().applicationInfo.nativeLibraryDir, "libqjs.so")
            if (libqjs.exists()) {
                addOption("--js-runtimes", "quickjs:${libqjs.absolutePath}")
            }

            if (fallbackAndroid) {
                addOption("--extractor-args", "youtube:player_client=android_vr,android,web_embedded")
            }

            when (state.formatoYt) {
                FormatoYouTube.MP3_320 -> {
                    addOption("-f", "ba/b")
                    addOption("-x")
                    addOption("--audio-format", "mp3")
                    addOption("--audio-quality", "0")
                }
                FormatoYouTube.MP3_192 -> {
                    addOption("-f", "ba/b")
                    addOption("-x")
                    addOption("--audio-format", "mp3")
                    addOption("--audio-quality", "5")
                }
                FormatoYouTube.FLAC -> {
                    addOption("-f", "ba/b")
                    addOption("-x")
                    addOption("--audio-format", "flac")
                }
                FormatoYouTube.MP4_MEJOR -> {
                    if (fallbackAndroid) {
                        addOption("-f", "bv*[ext=mp4]+ba[ext=m4a]/b[ext=mp4]/bv*+ba/b")
                    } else {
                        addOption("-f", "bestvideo[ext=mp4]+bestaudio[ext=m4a]/b[ext=mp4]/bv*+ba/b")
                    }
                    addOption("--merge-output-format", "mp4")
                }
                FormatoYouTube.MP4_ANDROID -> {
                    if (fallbackAndroid) {
                        addOption("-f", "bv*[ext=mp4]+ba[ext=m4a]/b[ext=mp4]/bv*+ba/b")
                    } else {
                        addOption(
                            "-f",
                            "bestvideo[vcodec^=avc1][height<=1080][ext=mp4]+bestaudio[ext=m4a]/bestvideo[ext=mp4]+bestaudio[ext=m4a]/b[ext=mp4]/bv*+ba/b"
                        )
                    }
                    addOption("--merge-output-format", "mp4")
                }
                FormatoYouTube.MEJOR_DISPONIBLE -> {
                    addOption("-f", "bv*+ba/b")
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

            addOption("-o", File(outputDir, "%(title).100s.%(ext)s").absolutePath)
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
                context = context,
                entradaPath = entradaPath,
                salidaTemp = salidaTemp,
                formato = state.formatoSalida,
                resolucion = state.resolucion,
                cortar = state.cortar,
                trimDesde = state.trimDesde,
                trimHasta = state.trimHasta,
                customUri = _uiState.value.destinoCustomUri,
                customName = state.archivoSalidaNombre,
                onSuccess = { destinoTexto ->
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

    private suspend fun ejecutarFfmpeg(
        context: Application,
        entradaPath: String,
        salidaTemp: File,
        formato: FormatoSalida,
        resolucion: Resolucion,
        cortar: Boolean,
        trimDesde: String,
        trimHasta: String,
        customUri: Uri? = null,
        customName: String = salidaTemp.name,
        onSuccess: (String) -> Unit
    ) {
        val nativeLibDir = File(context.applicationInfo.nativeLibraryDir)
        val ffmpegBin = File(nativeLibDir, "libffmpeg.so")

        if (!ffmpegBin.exists()) {
            val msg = "No se encontró libffmpeg.so en ${nativeLibDir.absolutePath}"
            appendLog("\n[ERROR] $msg")
            _uiState.update {
                it.copy(
                    ocupado = false,
                    descargando = false,
                    mostrarPorcentaje = false,
                    estado = "Falta binario FFmpeg.",
                    dialogo = DialogoMensaje("Error", msg, esError = true)
                )
            }
            return
        }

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

        val packagesDir = File(File(context.noBackupFilesDir, "youtubedl-android"), "packages")
        val ffmpegUsrLib = File(packagesDir, "ffmpeg/usr/lib").absolutePath
        val pythonUsrLib = File(packagesDir, "python/usr/lib").absolutePath
        val ldLibraryPath = "$ffmpegUsrLib:$pythonUsrLib:${nativeLibDir.absolutePath}"

        var exitCode = -1
        var lastErrorLine = ""

        try {
            withContext(Dispatchers.IO) {
                FFmpeg.getInstance().init(context)

                val pb = ProcessBuilder(listOf(ffmpegBin.absolutePath) + args).apply {
                    redirectErrorStream(true)
                    environment().apply {
                        put("LD_LIBRARY_PATH", ldLibraryPath)
                        put("TMPDIR", context.cacheDir.absolutePath)
                    }
                }

                val process = pb.start()
                activeFfmpegProcess = process

                val durationRegex = Regex("""Duration:\s*(\d+):(\d+):(\d+)\.(\d+)""")
                val timeRegex = Regex("""time=(\d+):(\d+):(\d+)\.(\d+)""")
                var duracionTotalSeg = 0L

                BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                    var line: String? = reader.readLine()
                    while (line != null) {
                        val texto = line.trimEnd()
                        if (texto.isNotEmpty()) {
                            appendLog(texto)
                            lastErrorLine = texto

                            if (duracionTotalSeg <= 0L) {
                                durationRegex.find(texto)?.let { m ->
                                    val (h, mnt, s, _) = m.destructured
                                    duracionTotalSeg = h.toLong() * 3600 + mnt.toLong() * 60 + s.toLong()
                                }
                            }

                            if (duracionTotalSeg > 0L) {
                                timeRegex.find(texto)?.let { m2 ->
                                    val (h, mnt, s, _) = m2.destructured
                                    val actualSeg = h.toLong() * 3600 + mnt.toLong() * 60 + s.toLong()
                                    val pct = ((actualSeg * 100L) / duracionTotalSeg).toInt().coerceIn(0, 100)
                                    _uiState.update {
                                        it.copy(progreso = pct, estado = "Convirtiendo... $pct%")
                                    }
                                }
                            }
                        }
                        line = reader.readLine()
                    }
                }

                exitCode = process.waitFor()
            }
        } catch (e: Throwable) {
            val msg = e.message ?: e::class.java.simpleName
            lastErrorLine = msg
            appendLog("\n[ERROR FFmpeg] $msg")
        } finally {
            activeFfmpegProcess = null
        }

        handleConversionResult(
            context = context,
            exitCode = exitCode,
            lastErrorLine = lastErrorLine,
            salidaTemp = salidaTemp,
            customUri = customUri,
            customName = customName,
            onSaved = onSuccess
        )
    }

    private suspend fun handleConversionResult(
        context: Application,
        exitCode: Int,
        lastErrorLine: String,
        salidaTemp: File,
        customUri: Uri?,
        customName: String,
        onSaved: (String) -> Unit
    ) {
        when {
            cancelado -> {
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
            exitCode == 0 && salidaTemp.exists() -> {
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
                val detalle = if (lastErrorLine.isNotBlank()) "\n$lastErrorLine" else ""
                appendLog("\n[ERROR] FFmpeg finalizó con código $exitCode")
                _uiState.update {
                    it.copy(
                        ocupado = false,
                        descargando = false,
                        mostrarPorcentaje = false,
                        estado = "La conversión falló. Revisá el detalle.",
                        dialogo = DialogoMensaje(
                            "Error",
                            "ffmpeg finalizó con código $exitCode.$detalle",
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
            activeFfmpegProcess?.let { proc ->
                viewModelScope.launch(Dispatchers.IO) {
                    runCatching { proc.destroy() }
                }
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
