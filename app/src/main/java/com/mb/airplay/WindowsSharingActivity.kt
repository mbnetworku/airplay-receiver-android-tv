package com.mb.airplay

import android.app.Activity
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.WindowManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.SocketTimeoutException

class WindowsSharingActivity : Activity() {
    private var player: WebView? = null
    private var discovery: DatagramSocket? = null
    private val discovered = mutableSetOf<String>()
    private val ui = Handler(Looper.getMainLooper())
    private val addressPattern = Regex("""((?:\d{1,3}\.){3}\d{1,3}):8787/([0-9a-f]{12})""")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        showConnectionForm()
    }

    private fun showConnectionForm() {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(0xFF111827.toInt())
            val padding = Ui.dp(this@WindowsSharingActivity, 32)
            setPadding(padding, padding, padding, padding)
        }
        content.addView(TextView(this).apply {
            text = "Windows screen sharing"
            textSize = 30f
            setTextColor(Color.WHITE)
        })
        content.addView(TextView(this).apply {
            text = "Start Windows sharing on your laptop. Select it below when it appears."
            textSize = 18f
            setTextColor(Color.WHITE)
        })
        val nearby = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(nearby)
        content.addView(TextView(this).apply {
            text = "Or enter the laptop address shown in its browser:"
            textSize = 16f
            setTextColor(Color.WHITE)
        })
        startDiscovery(nearby)
        val input = EditText(this).apply {
            hint = "192.168.1.10:8787/0123456789ab"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
        }
        content.addView(input, LinearLayout.LayoutParams(Ui.dp(this, 400), -2))
        content.addView(Button(this).apply {
            text = "Connect"
            setOnClickListener {
                val address = input.text.toString().trim().lowercase()
                val match = addressPattern.matchEntire(address)
                if (match == null || match.groupValues[1].split('.').any { it.toInt() > 255 }) {
                    input.error = "Enter the address and pairing token shown on Windows"
                } else {
                    showPlayer(Uri.parse("http://$address"))
                }
            }
        })
        setContentView(content)
    }

    private fun startDiscovery(nearby: LinearLayout) {
        discovery?.close()
        discovered.clear()
        Thread {
            try {
                val socket = DatagramSocket(8788).also { discovery = it }
                socket.soTimeout = 3000
                while (!socket.isClosed) {
                    val bytes = ByteArray(128)
                    val packet = DatagramPacket(bytes, bytes.size)
                    try { socket.receive(packet) } catch (_: SocketTimeoutException) { continue }
                    val message = String(packet.data, 0, packet.length, Charsets.US_ASCII)
                    val token = message.removePrefix("MB_SCREEN_SHARE_V1|")
                    if (message == "MB_SCREEN_SHARE_V1|$token" && token.matches(Regex("[0-9a-f]{12}"))) {
                        val address = packet.address.hostAddress ?: continue
                        val target = "$address:8787/$token"
                        ui.post {
                            if (!socket.isClosed && discovered.add(target)) {
                                nearby.addView(Button(this).apply {
                                    text = "Connect to Windows laptop ($address)"
                                    setOnClickListener { showPlayer(Uri.parse("http://$target")) }
                                })
                            }
                        }
                    }
                }
            } catch (_: Exception) { }
        }.start()
    }

    private fun showPlayer(url: Uri) {
        discovery?.close()
        discovery = null
        val webView = WebView(this).apply {
            setBackgroundColor(Color.BLACK)
            settings.javaScriptEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                    request.url != url

                @Suppress("DEPRECATION")
                override fun shouldOverrideUrlLoading(view: WebView, target: String): Boolean =
                    target != url.toString()
            }
        }
        player = webView
        setContentView(webView)
        webView.loadUrl(url.toString())
    }

    override fun onStop() {
        super.onStop()
        if (player != null) {
            showConnectionForm()
            player?.destroy()
            player = null
        }
    }

    override fun onDestroy() {
        discovery?.close()
        super.onDestroy()
    }
}
