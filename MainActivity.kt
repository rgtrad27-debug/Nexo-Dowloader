package com.nexodownload.mobile

import android.app.Activity
import android.Manifest
import android.content.pm.PackageManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ActivityNotFoundException
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import androidx.core.content.FileProvider
import android.webkit.DownloadListener
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONTokener

class MainActivity : Activity() {
    private lateinit var address: EditText
    private lateinit var browser: WebView
    private lateinit var content: LinearLayout
    private lateinit var status: TextView
    private var currentPage = "https://www.google.com"
    private var receiverRegistered = false

    private val updates = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == DownloadService.ACTION_UPDATED && content.tag == "downloads") showDownloads()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 4103)
        }
        handleIncomingIntent(intent)
        if (savedInstanceState == null && currentPage == "https://www.google.com") browser.loadUrl(currentPage)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        if (!receiverRegistered) {
            val filter = IntentFilter(DownloadService.ACTION_UPDATED)
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(updates, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                registerReceiver(updates, filter)
            }
            receiverRegistered = true
        }
    }

    override fun onPause() {
        if (receiverRegistered) {
            unregisterReceiver(updates)
            receiverRegistered = false
        }
        super.onPause()
    }

    private fun handleIncomingIntent(i: Intent?) {
        val incoming = when (i?.action) {
            Intent.ACTION_VIEW -> i.dataString
            Intent.ACTION_SEND -> i.getStringExtra(Intent.EXTRA_TEXT)
            else -> null
        }
        val candidate = incoming?.trim()?.lineSequence()?.firstOrNull { it.startsWith("http://") || it.startsWith("https://") }
        if (!candidate.isNullOrBlank() && ::browser.isInitialized) {
            currentPage = candidate
            address.setText(candidate)
            showBrowser()
            browser.loadUrl(candidate)
        }
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(8, 13, 25))
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        root.addView(TextView(this).apply {
            text = "NEXO DOWNLOAD"
            textSize = 21f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(84, 218, 255))
            gravity = Gravity.CENTER_VERTICAL
        }, LinearLayout.LayoutParams(-1, dp(42)))

        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        address = EditText(this).apply {
            setSingleLine(true); hint = "Cole um link ou endereço do site"
            textSize = 14f; setTextColor(Color.WHITE); setHintTextColor(Color.LTGRAY)
            setBackgroundColor(Color.rgb(28, 36, 55)); setPadding(dp(9), 0, dp(9), 0)
            inputType = android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        bar.addView(address, LinearLayout.LayoutParams(0, dp(46), 1f))
        bar.addView(button("IR") { navigate() }, LinearLayout.LayoutParams(dp(62), dp(46)))
        root.addView(bar)

        status = TextView(this).apply {
            text = "Navegue e use MÍDIAS para localizar arquivos expostos pela página."
            textSize = 11f; setTextColor(Color.LTGRAY); setPadding(dp(4), dp(5), dp(4), dp(5))
        }
        root.addView(status)
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))

        browser = WebView(this).apply {
            setBackgroundColor(Color.WHITE)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.loadsImagesAutomatically = true
            settings.mediaPlaybackRequiresUserGesture = true
            settings.javaScriptCanOpenWindowsAutomatically = false
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val u = request?.url ?: return false
                    if (u.scheme == "http" || u.scheme == "https") return false
                    return true
                }
                override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                    if (!url.isNullOrBlank()) { currentPage = url; address.setText(url) }
                    status.text = "Carregando página…"
                }
                override fun onPageFinished(view: WebView?, url: String?) {
                    status.text = "Página pronta · MÍDIAS analisa recursos detectáveis nesta página."
                }
            }
            webChromeClient = WebChromeClient()
            setDownloadListener(DownloadListener { url, userAgent, disposition, mimeType, _ ->
                enqueue(url, userAgent, disposition, mimeType)
            })
        }
        showBrowser()

        val nav = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(7), 0, 0) }
        nav.addView(button("NAVEGAR") { showBrowser() }, LinearLayout.LayoutParams(0, dp(48), 1f))
        nav.addView(button("MÍDIAS") { scanMedia() }, LinearLayout.LayoutParams(0, dp(48), 1f))
        nav.addView(button("DOWNLOADS") { showDownloads() }, LinearLayout.LayoutParams(0, dp(48), 1f))
        root.addView(nav)
        setContentView(root)
    }

    private fun button(title: String, action: () -> Unit) = Button(this).apply {
        text = title; textSize = 11f; isAllCaps = false; setTextColor(Color.WHITE)
        setBackgroundColor(Color.rgb(20, 103, 145)); setOnClickListener { action() }
    }

    private fun navigate() {
        var value = address.text.toString().trim()
        if (value.isBlank()) return
        if (!value.startsWith("http://") && !value.startsWith("https://")) value = "https://$value"
        currentPage = value; showBrowser(); browser.loadUrl(value)
    }

    private fun showBrowser() {
        content.tag = "browser"
        content.removeAllViews()
        (browser.parent as? ViewGroup)?.removeView(browser)
        content.addView(browser, LinearLayout.LayoutParams(-1, -1))
    }

    private fun scanMedia() {
        showPanel("Procurando vídeos, áudios, imagens e links de arquivos…")
        val script = """
          (function(){
            const out=[], seen=new Set();
            function add(raw,kind,label){
              try {
                const u=new URL(raw,location.href);
                if(!/^https?:$/.test(u.protocol)||seen.has(u.href)) return;
                seen.add(u.href);
                const path=u.pathname.toLowerCase();
                const stream=/\.(m3u8|mpd)$/.test(path);
                const segment=/\.(m4s|ts)$/.test(path);
                out.push({url:u.href,kind:stream?'manifest':(segment?'segment':kind),label:(label||path.split('/').pop()||u.hostname).slice(0,130),stream:stream});
              }catch(e){}
            }
            document.querySelectorAll('video,audio').forEach(el=>{
              add(el.currentSrc||el.src,el.tagName.toLowerCase(),el.getAttribute('title')||el.getAttribute('aria-label'));
              el.querySelectorAll('source').forEach(s=>add(s.src,el.tagName.toLowerCase(),s.type));
            });
            document.querySelectorAll('a[href]').forEach(a=>{
              if(/\.(mp4|webm|mov|m4v|mp3|m4a|aac|wav|ogg|flac|pdf|zip|rar|7z|apk|jpg|jpeg|png|gif|webp|m3u8|mpd)(?:$|[?#])/i.test(a.href)) add(a.href,'arquivo',a.textContent.trim());
            });
            document.querySelectorAll('img[src]').forEach(i=>add(i.currentSrc||i.src,'imagem',i.alt));
            try { performance.getEntriesByType('resource').forEach(e=>{
              if(/\.(mp4|webm|m4a|mp3|m3u8|mpd|m4s|ts)(?:$|[?#])/i.test(e.name)) add(e.name,'recurso','Recurso carregado pelo player');
            }); } catch(e){}
            return JSON.stringify(out.slice(0,300));
          })();
        """.trimIndent()
        browser.evaluateJavascript(script) { raw ->
            try {
                val decoded = JSONTokener(raw).nextValue() as? String ?: "[]"
                renderMedia(JSONArray(decoded))
            } catch (_: Exception) {
                showPanel("Não foi possível interpretar os recursos. Alguns sites restringem a inspeção da página.")
            }
        }
    }

    private fun renderMedia(items: JSONArray) {
        content.tag = "media"
        content.removeAllViews()
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(4), dp(4), dp(4), dp(12)) }
        list.addView(label("${items.length()} recurso(s) detectado(s). A detecção não garante que o site permita salvar o conteúdo."))
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val url = item.optString("url")
            val kind = item.optString("kind")
            val name = item.optString("label").ifBlank { url }
            val isStream = item.optBoolean("stream")
            val card = card()
            card.addView(label("${kind.uppercase()} · $name"))
            card.addView(label(url, 10f))
            if (isStream) {
                card.addView(label("Manifesto de transmissão detectado. A versão atual não converte playlists HLS/DASH em arquivo final; não tenta contornar DRM ou restrições do site.", 11f))
            } else if (kind == "segment") {
                card.addView(label("Segmento individual de uma transmissão; não é o vídeo completo.", 11f))
            } else {
                card.addView(button("ADICIONAR À FILA") {
                    enqueue(url, browser.settings.userAgentString, null, mimeFromUrl(url))
                })
            }
            list.addView(card, marginBottom())
        }
        val scroll = ScrollView(this).apply { addView(list) }
        content.addView(scroll, LinearLayout.LayoutParams(-1, -1))
        status.text = "Varredura DOM + recursos de rede visíveis ao WebView concluída."
    }

    private fun enqueue(url: String, userAgent: String?, disposition: String?, mime: String?) {
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            Toast.makeText(this, "Este endereço não é um download HTTP/HTTPS direto.", Toast.LENGTH_LONG).show(); return
        }
        val name = URLUtil.guessFileName(url, disposition, mime).ifBlank { "download-${System.currentTimeMillis()}.bin" }
        val cookie = try { CookieManager.getInstance().getCookie(url).orEmpty() } catch (_: Exception) { "" }
        DownloadService.enqueue(this, url, name, currentPage, userAgent.orEmpty(), cookie, mime.orEmpty())
        Toast.makeText(this, "Adicionado à fila NEXO.", Toast.LENGTH_SHORT).show()
    }

    private fun showDownloads() {
        content.tag = "downloads"
        content.removeAllViews()
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(4), dp(4), dp(4), dp(12)) }
        val tasks = DownloadService.readTasks(this).reversed()
        list.addView(label("GERENCIADOR DE DOWNLOADS · ${tasks.size} item(ns)"))
        list.addView(button("ATUALIZAR") { showDownloads() })
        if (tasks.isEmpty()) list.addView(label("Sua fila está vazia. Navegue até um site e adicione arquivos detectados."))
        tasks.forEach { task ->
            val card = card()
            card.addView(label(task.filename))
            val percent = if (task.total > 0) (task.received * 100 / task.total).toInt().coerceIn(0, 100) else 0
            val state = when (task.status) {
                DownloadTask.QUEUED -> "Na fila"
                DownloadTask.RUNNING -> "Baixando · $percent%"
                DownloadTask.PAUSED -> "Pausado"
                DownloadTask.COMPLETE -> "Concluído"
                DownloadTask.FAILED -> "Falhou: ${task.error}"
                DownloadTask.CANCELED -> "Cancelado"
                else -> task.status
            }
            card.addView(label("$state · ${formatBytes(task.received)}${if (task.total > 0) " / ${formatBytes(task.total)}" else ""}", 11f))
            if (task.status == DownloadTask.RUNNING || task.status == DownloadTask.QUEUED) {
                val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                    max = 100; this.progress = percent
                }
                card.addView(progress, LinearLayout.LayoutParams(-1, dp(7)))
            }
            val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            when (task.status) {
                DownloadTask.RUNNING, DownloadTask.QUEUED -> actions.addView(button("PAUSAR") { DownloadService.act(this@MainActivity, DownloadService.ACTION_PAUSE, task.id); showDownloads() }, LinearLayout.LayoutParams(0, dp(44), 1f))
                DownloadTask.PAUSED -> actions.addView(button("RETOMAR") { DownloadService.act(this@MainActivity, DownloadService.ACTION_RESUME, task.id); showDownloads() }, LinearLayout.LayoutParams(0, dp(44), 1f))
                DownloadTask.FAILED -> actions.addView(button("TENTAR NOVAMENTE") { DownloadService.act(this@MainActivity, DownloadService.ACTION_RETRY, task.id); showDownloads() }, LinearLayout.LayoutParams(0, dp(44), 1f))
                DownloadTask.COMPLETE -> actions.addView(button("ABRIR ARQUIVO") { openCompleted(task) }, LinearLayout.LayoutParams(0, dp(44), 1f))
            }
            if (task.status != DownloadTask.COMPLETE && task.status != DownloadTask.CANCELED) {
                actions.addView(button("CANCELAR") { DownloadService.act(this@MainActivity, DownloadService.ACTION_CANCEL, task.id); showDownloads() }, LinearLayout.LayoutParams(0, dp(44), 1f))
            }
            card.addView(actions)
            list.addView(card, marginBottom())
        }
        content.addView(ScrollView(this).apply { addView(list) }, LinearLayout.LayoutParams(-1, -1))
        status.text = "Downloads executados em serviço de primeiro plano. Retomada depende do suporte HTTP Range do servidor."
    }


    private fun openCompleted(task: DownloadTask) {
        try {
            val file = java.io.File(task.savedPath)
            if (!file.exists()) {
                Toast.makeText(this, "Arquivo não encontrado no armazenamento do aplicativo.", Toast.LENGTH_LONG).show()
                return
            }
            val uri = FileProvider.getUriForFile(this, "$packageName.provider", file)
            val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, task.mime.ifBlank { "*/*" })
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(view)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "Não há aplicativo compatível para abrir este tipo de arquivo.", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Não foi possível abrir: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun showPanel(message: String) {
        content.tag = "panel"; content.removeAllViews(); content.addView(label(message))
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(8), dp(10), dp(8))
        setBackgroundColor(Color.rgb(27, 36, 55))
    }
    private fun marginBottom() = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(7) }
    private fun label(text: String, size: Float = 13f) = TextView(this).apply {
        this.text = text; textSize = size; setTextColor(Color.WHITE); setPadding(dp(5), dp(5), dp(5), dp(5))
    }
    private fun mimeFromUrl(url: String): String = when (url.substringBefore('?').substringAfterLast('.').lowercase()) {
        "mp4" -> "video/mp4"; "webm" -> "video/webm"; "mp3" -> "audio/mpeg"
        "m4a" -> "audio/mp4"; "pdf" -> "application/pdf"; "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"; "zip" -> "application/zip"; else -> "application/octet-stream"
    }
    private fun formatBytes(n: Long): String = when {
        n >= 1024L * 1024 * 1024 -> "%.1f GB".format(n / (1024.0 * 1024 * 1024))
        n >= 1024L * 1024 -> "%.1f MB".format(n / (1024.0 * 1024))
        n >= 1024 -> "%.1f KB".format(n / 1024.0)
        else -> "$n B"
    }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onBackPressed() {
        if (::browser.isInitialized && browser.parent != null && browser.canGoBack()) browser.goBack()
        else super.onBackPressed()
    }
}
