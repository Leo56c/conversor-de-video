package com.leandro.conversorvideo

import android.app.Application
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLException

class ConversorApp : Application() {

    companion object {
        @Volatile
        var initError: String? = null
            private set
    }

    override fun onCreate() {
        super.onCreate()
        try {
            YoutubeDL.getInstance().init(this)
            FFmpeg.getInstance().init(this)
        } catch (e: YoutubeDLException) {
            initError = e.message ?: "Error al inicializar youtubedl-android"
        } catch (e: Throwable) {
            initError = e.message ?: "Error inesperado al inicializar librerías nativas"
        }
    }
}
