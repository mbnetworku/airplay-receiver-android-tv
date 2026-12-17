package com.mb.airplay

import android.net.Uri
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.IOException

internal class AirPlayDataSource(private val http: DataSource.Factory) : DataSource {
    private var current: DataSource? = null
    private val listeners = mutableListOf<TransferListener>()

    companion object {
        fun isPlaylist(uri: Uri): Boolean =
            uri.scheme !in listOf(null, "http", "https") && uri.path?.endsWith(".m3u8", ignoreCase = true) == true
    }

    override fun open(dataSpec: DataSpec): Long {
        val source = if (isPlaylist(dataSpec.uri)) {
            val bytes = VideoSession.core?.nativeFetchPlaylist(dataSpec.uri.toString())
                ?: throw IOException("The iPhone did not return the requested AirPlay playlist")
            ByteArrayDataSource(bytes)
        } else {
            http.createDataSource()
        }
        current = source
        listeners.forEach(source::addTransferListener)
        return source.open(dataSpec)
    }

    override fun addTransferListener(listener: TransferListener) {
        listeners.add(listener)
        current?.addTransferListener(listener)
    }
    override fun getUri(): Uri? = current?.uri
    override fun getResponseHeaders(): Map<String, List<String>> = current?.responseHeaders ?: emptyMap()
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        requireNotNull(current).read(buffer, offset, length)
    override fun close() {
        try { current?.close() } finally { current = null }
    }
}
