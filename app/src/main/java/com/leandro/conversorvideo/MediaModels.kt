package com.leandro.conversorvideo

enum class FormatoSalida(
    val etiqueta: String,
    val extension: String,
    val args: List<String>,
    val soloAudio: Boolean = false
) {
    MP4_ESTANDAR(
        etiqueta = "MP4 (estandar)",
        extension = ".mp4",
        args = listOf(
            "-c:v", "libx264", "-preset", "veryfast", "-crf", "23", "-threads", "2",
            "-c:a", "aac", "-b:a", "160k", "-movflags", "+faststart"
        )
    ),
    MKV_MATROSKA(
        etiqueta = "MKV (Matroska)",
        extension = ".mkv",
        args = listOf(
            "-c:v", "libx264", "-preset", "veryfast", "-crf", "23", "-threads", "2",
            "-c:a", "aac", "-b:a", "160k"
        )
    ),
    AVI(
        etiqueta = "AVI",
        extension = ".avi",
        args = listOf(
            "-c:v", "mpeg4", "-qscale:v", "4",
            "-c:a", "libmp3lame", "-b:a", "160k"
        )
    ),
    ANDROID_MAX_COMPAT(
        etiqueta = "Android (compatibilidad maxima)",
        extension = ".mp4",
        args = listOf(
            "-c:v", "libx264", "-profile:v", "baseline", "-level", "3.0",
            "-preset", "veryfast", "-crf", "23", "-pix_fmt", "yuv420p", "-threads", "2",
            "-c:a", "aac", "-b:a", "128k", "-ac", "2",
            "-movflags", "+faststart"
        )
    ),
    MP3_AUDIO(
        etiqueta = "MP3 (solo audio)",
        extension = ".mp3",
        args = listOf("-vn", "-c:a", "libmp3lame", "-b:a", "320k"),
        soloAudio = true
    )
}

enum class Resolucion(
    val etiqueta: String,
    val ancho: Int?,
    val alto: Int?
) {
    ORIGINAL("Original (sin cambios)", null, null),
    P480("480p", 854, 480),
    P720("720p (HD)", 1280, 720),
    P1080("1080p (Full HD)", 1920, 1080),
    P1440("1440p (2K)", 2560, 1440),
    P2160("2160p (4K)", 3840, 2160)
}

enum class FormatoYouTube(val etiqueta: String) {
    MP4_MEJOR("mp4 (mejor calidad)"),
    MP4_ANDROID("mp4 Android (compatibilidad maxima)"),
    MP3_320("mp3 320k"),
    MP3_192("mp3 192k"),
    FLAC("flac"),
    MEJOR_DISPONIBLE("mejor disponible")
}
