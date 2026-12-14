# Conversor de Video (Android)

Versión Android del **Conversor de Video** (YouTube + FFmpeg), adaptada para compilar el `.apk` automáticamente en la nube mediante **GitHub Actions**.

## Funciones incluidas

- **Descargar de YouTube** (`yt-dlp` integrado mediante `youtubedl-android`):
  - Formatos: `mp4 (mejor calidad)`, `mp4 Android (compatibilidad maxima)`, `mp3 320k`, `mp3 192k`, `flac`, `mejor disponible`.
  - Recorte por rango (`Completo` / `Cortar` con `Desde` y `Hasta`).
  - Reintento automático con cliente alternativo (`android`) si falla la descarga principal.
  - Botón **Actualizar yt-dlp** directo desde la app.
- **Conversión de video/audio** (`FFmpegKit` GPL con `libx264`, `libmp3lame`, `aac`, `mpeg4`):
  - Formatos: `MP4 (estandar)`, `MKV (Matroska)`, `AVI`, `Android (compatibilidad maxima)`, `MP3 (solo audio)`.
  - Resoluciones: `Original`, `480p`, `720p (HD)`, `1080p (Full HD)`, `1440p (2K)`, `2160p (4K)`.
  - Recorte (`-ss` / `-to`), barra de progreso, log en vivo y botón **Detener**.
- **Guardado**: por defecto exporta los archivos a `Descargas/ConversorVideo` (o a la ruta elegida con el botón **Ruta**).

## Cómo generar el APK en GitHub

1. Crea un repositorio nuevo en GitHub (por ejemplo `conversor-video-android`).
2. Sube el contenido de esta carpeta a la rama `main`:
   ```bash
   cd /home/leandro/conversor-android
   git init -b main
   git add .
   git commit -m "Version inicial Android"
   git remote add origin https://github.com/TU_USUARIO/conversor-video-android.git
   git push -u origin main
   ```
3. Entra a tu repositorio en GitHub → pestaña **Actions**.
4. Verás ejecutándose el workflow **Compilar APK Android** (también puedes lanzarlo manualmente con **Run workflow**).
5. Cuando termine, entra a la ejecución y en la sección **Artifacts** descarga **`ConversorVideo-APK`** (contiene `app-debug.apk` dentro de un `.zip`).
6. Descomprime e instala `app-debug.apk` en tu teléfono Android.
