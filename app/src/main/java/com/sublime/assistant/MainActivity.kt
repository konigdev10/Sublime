package com.sublime.assistant

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.webkit.WebViewAssetLoader
import java.util.Locale

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private lateinit var webView: WebView
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    private var folderCb: ((Uri?) -> Unit)? = null
    private var listenCb: ((String?, String?) -> Unit)? = null
    private var notifCb: ((Boolean) -> Unit)? = null
    private var permCb: ((Boolean) -> Unit)? = null

    private val folderLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            val cb = folderCb
            folderCb = null
            cb?.invoke(uri)
        }

    private val listenLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val cb = listenCb
            listenCb = null
            if (cb != null) {
                if (result.resultCode == RESULT_OK) {
                    val heard = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
                    if (heard.isNullOrBlank()) cb(null, "Je n'ai rien entendu.") else cb(heard, null)
                } else {
                    cb(null, "Écoute annulée.")
                }
            }
        }

    private val notifLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val cb = notifCb
            notifCb = null
            cb?.invoke(granted)
        }

    private val permLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val cb = permCb
            permCb = null
            cb?.invoke(granted)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        webView = WebView(this)
        webView.setBackgroundColor(Color.parseColor("#131314"))
        setContentView(webView)
        tts = TextToSpeech(this, this)
        setupWebView()
    }

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    private fun setupWebView() {
        val s = webView.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.allowFileAccess = false
        s.allowContentAccess = false
        s.setSupportZoom(false)

        // La page est servie depuis les ressources de l'application, jamais depuis Internet.
        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()
        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                return loader.shouldInterceptRequest(request.url)
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                return request.url.host != "appassets.androidplatform.net"
            }
        }
        webView.addJavascriptInterface(Bridge(this, webView), "SublimeNative")
        webView.loadUrl("https://appassets.androidplatform.net/assets/web/index.html")
    }

    /* ---------- services demandés par le pont ---------- */

    fun pickFolder(cb: (Uri?) -> Unit) {
        folderCb = cb
        runOnUiThread {
            try {
                folderLauncher.launch(null)
            } catch (e: Exception) {
                val c = folderCb
                folderCb = null
                c?.invoke(null)
            }
        }
    }

    fun listen(cb: (String?, String?) -> Unit) {
        listenCb = cb
        runOnUiThread {
            try {
                val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "fr-FR")
                    .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                    .putExtra(RecognizerIntent.EXTRA_PROMPT, "Parle, je t'écoute")
                listenLauncher.launch(i)
            } catch (e: Exception) {
                val c = listenCb
                listenCb = null
                c?.invoke(null, "La reconnaissance vocale n'est pas disponible sur cet appareil.")
            }
        }
    }

    fun ensurePermission(permission: String, cb: (Boolean) -> Unit) {
        runOnUiThread {
            if (ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED) {
                cb(true)
            } else {
                permCb = cb
                try {
                    permLauncher.launch(permission)
                } catch (e: Exception) {
                    permCb = null
                    cb(false)
                }
            }
        }
    }

    fun ensureNotifications(cb: (Boolean) -> Unit) {
        runOnUiThread {
            if (Build.VERSION.SDK_INT < 33 ||
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            ) {
                cb(true)
            } else {
                notifCb = cb
                try {
                    notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } catch (e: Exception) {
                    notifCb = null
                    cb(false)
                }
            }
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val r = tts?.setLanguage(Locale.FRENCH)
            ttsReady = r != null && r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED
        }
    }

    /** Renvoie un message d'erreur, ou null si la lecture a démarré. */
    fun speak(text: String): String? {
        val t = tts
        if (t == null || !ttsReady) {
            return "La voix française n'est pas disponible. Installe-la dans Paramètres > Synthèse vocale."
        }
        if (text.isBlank()) return null
        t.speak(text.take(3000), TextToSpeech.QUEUE_FLUSH, null, "sublime")
        return null
    }

    fun stopSpeaking() {
        try {
            tts?.stop()
        } catch (e: Exception) {
            // sans importance
        }
    }

    override fun onDestroy() {
        try {
            tts?.shutdown()
        } catch (e: Exception) {
            // sans importance
        }
        super.onDestroy()
    }
}
