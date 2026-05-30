package com.example.jarvis

import android.content.Context
import android.media.MediaPlayer
import android.net.Uri
import java.io.File

class AudioPlaybackLayer(private val context: Context) {

    private var mediaPlayer: MediaPlayer? = null

    fun playAsset(assetName: String, onDone: () -> Unit, onError: (Exception) -> Unit) {
        try {
            stopPlayback()
            val afd = context.assets.openFd(assetName)
            mediaPlayer = MediaPlayer().apply {
                setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                afd.close()
                prepare()
                setOnCompletionListener {
                    release()
                    mediaPlayer = null
                    onDone()
                }
                setOnErrorListener { _, _, extra ->
                    val ex = Exception("MediaPlayer asset error: $extra")
                    onError(ex)
                    true
                }
                start()
            }
        } catch (e: Exception) {
            onError(e)
        }
    }

    fun playFile(file: File, onDone: () -> Unit, onError: (Exception) -> Unit) {
        try {
            stopPlayback()
            mediaPlayer = MediaPlayer().apply {
                setDataSource(context, Uri.fromFile(file))
                prepare()
                setOnCompletionListener {
                    release()
                    mediaPlayer = null
                    onDone()
                }
                setOnErrorListener { _, _, extra ->
                    val ex = Exception("MediaPlayer file error: $extra")
                    onError(ex)
                    true
                }
                start()
            }
        } catch (e: Exception) {
            onError(e)
        }
    }

    fun playStreamUrl(url: String, onDone: () -> Unit, onError: (Exception) -> Unit) {
        try {
            stopPlayback()
            mediaPlayer = MediaPlayer().apply {
                setDataSource(url)
                setOnPreparedListener {
                    start()
                }
                setOnCompletionListener {
                    release()
                    mediaPlayer = null
                    onDone()
                }
                setOnErrorListener { _, _, extra ->
                    val ex = Exception("MediaPlayer stream error: $extra")
                    onError(ex)
                    true
                }
                prepareAsync()
            }
        } catch (e: Exception) {
            onError(e)
        }
    }

    fun stopPlayback() {
        try {
            mediaPlayer?.let {
                if (it.isPlaying) {
                    it.stop()
                }
                it.release()
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        mediaPlayer = null
    }
}
