package com.mb.airplay

import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.util.Log
import android.view.Surface
import java.nio.ByteBuffer
import java.security.MessageDigest

/**
 * The AirPlay receiver. The heavy lifting (pairing, decryption, protocol) is done by the native
 * code in libairplayjni; this class announces the TV on the network, decodes the video with
 * MediaCodec and plays the audio with AudioTrack.
 */
class AirPlayCore(private val ctx: Context, private val ui: Listener) {

    interface Listener {
        fun onStatus(text: String)          // short text for the screen
        fun onSession(active: Boolean)      // an iPhone / Mac started or stopped mirroring
        fun onVideoSize(w: Int, h: Int)     // size of the picture, so the screen can keep its shape
        fun askApproval(name: String, model: String, id: String): Boolean   // Allow / Deny on the TV (may wait for the user)
    }

    // ---- native side ----
    external fun nativeFetchPlaylist(url: String): ByteArray?
    private external fun nativeStart(name: String, hw: ByteArray, password: String): Int
    private external fun nativeStop()
    private external fun nativeVideoEvent(state: String)
    companion object {
        private const val TAG = "AirPlay"
        init { System.loadLibrary("airplayjni") }
    }

    private val nsd = ctx.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val listeners = HashMap<Int, NsdManager.RegistrationListener>()
    private var multicastLock: WifiManager.MulticastLock? = null
    @Volatile private var started = false

    /** Name of the device that last asked to mirror (shown in the "Mirroring from..." banner). */
    @Volatile var lastDeviceName: String = ""
        private set

    // The name chosen in Settings (default "AirPlay TV", not the box's own "stc tv": that name is already taken on the network).
    var tvName: String = Prefs.name(ctx)
        private set

    // A fixed fake hardware address for this TV, so iPhones recognise it every time.
    private fun hwAddress(): ByteArray {
        val id = android.provider.Settings.Secure.getString(ctx.contentResolver, "android_id") ?: "airplay-tv"
        val h = MessageDigest.getInstance("SHA-1").digest(("airplay-" + id).toByteArray())
        val b = h.copyOf(6)
        b[0] = ((b[0].toInt() and 0xFE) or 0x02).toByte()   // locally administered, not multicast
        return b
    }

    fun start() {
        if (started) return
        val wifi = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        multicastLock = wifi.createMulticastLock("airplay").apply { setReferenceCounted(false); acquire() }
        tvName = Prefs.name(ctx)
        val port = nativeStart(tvName, hwAddress(), Prefs.password(ctx))
        if (port <= 0) { ui.onStatus("Could not start the AirPlay server (error $port)"); return }
        started = true
        val address = runCatching {
            java.util.Collections.list(java.net.NetworkInterface.getNetworkInterfaces())
                .filter { it.isUp && !it.isLoopback }
                .flatMap { java.util.Collections.list(it.inetAddresses) }
                .firstOrNull { it is java.net.Inet4Address && it.isSiteLocalAddress }?.hostAddress
        }.getOrNull()
        ui.onStatus(address?.let { "For YouTube, open http://$it:$port/youtube on your phone" } ?: "Ready")
    }

    /** Starts again with the newest name / password from Settings. */
    fun restart(done: () -> Unit) {
        Thread {
            stop()
            Thread.sleep(900)       // let the old name leave the network before the new one appears
            start()
            done()
        }.start()
    }

    // ---- video casting (Safari, Photos...): the phone sends a web address and controls the player ----
    @Suppress("unused") fun onVideoPlay(url: String, start: Double, inSeconds: Boolean): Boolean = VideoSession.play(ctx, this, url, start, inSeconds)
    @Suppress("unused") fun onVideoRate(rate: Double) { VideoSession.rate(rate) }
    @Suppress("unused") fun onVideoSeek(seconds: Double) { VideoSession.seek(seconds) }
    @Suppress("unused") fun onVideoStop() { VideoSession.stop() }
    @Suppress("unused") fun onVideoInfo(out: DoubleArray) { VideoSession.info(out) }

    /** Tells the phone what the player is doing: "loading", "playing", "paused" or "stopped". */
    fun sendVideoEvent(state: String) { if (started) nativeVideoEvent(state) }

    // ---- called from native: a device asks to mirror ----
    @Suppress("unused")
    fun onApprove(name: String, model: String, id: String): Boolean {
        lastDeviceName = name
        if (!Prefs.approval(ctx)) return true
        if (id.isNotEmpty() && id in Prefs.approved(ctx)) return true
        return ui.askApproval(name, model, id)
    }

    fun stop() {
        if (!started) return
        started = false
        nativeStop()
        stopVideo(); stopAudio()
        multicastLock?.release(); multicastLock = null
    }

    // ---- called from native: announcing the TV ----
    @Suppress("unused")
    fun onRegister(kind: Int, name: String, port: Int, txt: ByteArray) {
        val info = NsdServiceInfo().apply {
            serviceName = name
            serviceType = if (kind == 0) "_raop._tcp" else "_airplay._tcp"
            setPort(port)
            var i = 0
            while (i < txt.size) {
                val l = txt[i].toInt() and 0xFF
                if (i + 1 + l > txt.size) break
                val s = String(txt, i + 1, l, Charsets.UTF_8)
                val eq = s.indexOf('=')
                if (eq > 0) setAttribute(s.substring(0, eq), s.substring(eq + 1))
                i += 1 + l
            }
        }
        val l = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(i: NsdServiceInfo) { Log.i(TAG, "announced ${i.serviceType} as ${i.serviceName} on $port") }
            override fun onRegistrationFailed(i: NsdServiceInfo, code: Int) { Log.e(TAG, "announce failed ${i.serviceType}: $code") }
            override fun onServiceUnregistered(i: NsdServiceInfo) {}
            override fun onUnregistrationFailed(i: NsdServiceInfo, code: Int) {}
        }
        listeners[kind] = l
        nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, l)
    }

    @Suppress("unused")
    fun onUnregister(kind: Int) {
        listeners.remove(kind)?.let { runCatching { nsd.unregisterService(it) } }
    }

    // ---- called from native: a device connected / left ----
    @Suppress("unused") fun onConnect() { ui.onSession(true) }
    @Suppress("unused") fun onDisconnect() { stopVideo(); stopAudio(); ui.onSession(false) }
    @Suppress("unused") fun onFlush() { }

    // ---- video ----
    private val codecLock = Any()
    private var surface: Surface? = null
    private var codec: MediaCodec? = null
    private var sps: ByteArray? = null
    private var pps: ByteArray? = null
    @Volatile private var drain: Thread? = null

    fun setSurface(s: Surface?) {
        synchronized(codecLock) {
            surface = s
            if (s == null) releaseCodec() else startCodecIfReady()
        }
    }

    // data = 00 00 00 01 <SPS> 00 00 00 01 <PPS>
    private fun splitConfig(d: ByteArray) {
        var second = -1
        var i = 4
        while (i + 3 < d.size) {
            if (d[i].toInt() == 0 && d[i + 1].toInt() == 0 && d[i + 2].toInt() == 0 && d[i + 3].toInt() == 1) { second = i; break }
            i++
        }
        if (second < 0) return
        sps = d.copyOfRange(0, second)
        pps = d.copyOfRange(second, d.size)
    }

    @Suppress("unused")
    fun onVideo(buf: ByteBuffer, len: Int, isConfig: Boolean, pts: Long) {
        synchronized(codecLock) {
            if (isConfig) {
                val d = ByteArray(len); buf.position(0); buf.get(d, 0, len)
                splitConfig(d)
                releaseCodec()          // a new SPS/PPS (for example the phone turned) means a new decoder
                startCodecIfReady()
                return
            }
            val c = codec ?: return
            try {
                val idx = c.dequeueInputBuffer(20_000)
                if (idx < 0) return
                val ib = c.getInputBuffer(idx) ?: return
                ib.clear()
                buf.position(0); buf.limit(len)
                ib.put(buf)
                c.queueInputBuffer(idx, 0, len, pts / 1000, 0)
            } catch (e: Exception) { Log.e(TAG, "video feed: $e") }
        }
    }

    private fun startCodecIfReady() {
        val s = surface ?: return
        val a = sps ?: return
        val b = pps ?: return
        if (codec != null) return
        try {
            val f = MediaFormat.createVideoFormat("video/avc", 1920, 1080)
            f.setByteBuffer("csd-0", ByteBuffer.wrap(a))
            f.setByteBuffer("csd-1", ByteBuffer.wrap(b))
            f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 2 * 1024 * 1024)
            val c = MediaCodec.createDecoderByType("video/avc")
            c.configure(f, s, null, 0)
            c.start()
            codec = c
            val t = Thread { drainLoop(c) }
            t.isDaemon = true; t.start(); drain = t
        } catch (e: Exception) { Log.e(TAG, "decoder start: $e"); codec = null }
    }

    // Shows every decoded picture straight away (lowest delay).
    private fun drainLoop(c: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        while (true) {
            try {
                when (val i = c.dequeueOutputBuffer(info, 50_000)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val f = c.outputFormat
                        var w = f.getInteger(MediaFormat.KEY_WIDTH); var h = f.getInteger(MediaFormat.KEY_HEIGHT)
                        if (f.containsKey("crop-right") && f.containsKey("crop-left")) w = f.getInteger("crop-right") - f.getInteger("crop-left") + 1
                        if (f.containsKey("crop-bottom") && f.containsKey("crop-top")) h = f.getInteger("crop-bottom") - f.getInteger("crop-top") + 1
                        ui.onVideoSize(w, h)
                    }
                    MediaCodec.INFO_TRY_AGAIN_LATER -> { if (codec !== c) return }
                    else -> if (i >= 0) c.releaseOutputBuffer(i, true)
                }
            } catch (e: Exception) { return }       // codec was released
        }
    }

    private fun releaseCodec() {
        val c = codec ?: return
        codec = null
        try { c.stop() } catch (_: Exception) {}
        try { c.release() } catch (_: Exception) {}
    }

    private fun stopVideo() { synchronized(codecLock) { releaseCodec(); sps = null; pps = null } }

    // ---- audio ----
    @Volatile private var track: AudioTrack? = null
    @Volatile private var gain = 1f

    @Suppress("unused")
    fun onPcm(buf: ByteBuffer, len: Int) {
        var t = track
        if (t == null) {
            val min = AudioTrack.getMinBufferSize(44100, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
            t = AudioTrack(AudioManager.STREAM_MUSIC, 44100, AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(min * 4, 32768), AudioTrack.MODE_STREAM)
            t.setStereoVolume(gain, gain)
            t.play()
            track = t
        }
        buf.position(0); buf.limit(len)
        t.write(buf, len, AudioTrack.WRITE_BLOCKING)
    }

    // iPhone volume arrives as decibels: -144 = silent, 0 = full.
    @Suppress("unused")
    fun onVolume(db: Float) {
        gain = if (db <= -60f) 0f else Math.pow(10.0, (db / 20f).toDouble()).toFloat().coerceIn(0f, 1f)
        track?.setStereoVolume(gain, gain)
    }

    private fun stopAudio() {
        gain = 1f
        val t = track ?: return
        track = null
        try { t.stop() } catch (_: Exception) {}
        t.release()
    }
}
