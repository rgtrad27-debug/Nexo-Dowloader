package com.nexodownload.mobile

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.Environment
import androidx.core.app.NotificationCompat
import org.json.JSONArray
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Foreground queue for direct HTTP(S) downloads. Supports byte-range resume when the server does. */
class DownloadService : Service() {
    private val executor = Executors.newSingleThreadExecutor()
    private val controls = mutableMapOf<String, TransferControl>()
    @Volatile private var activeId: String? = null

    private class TransferControl {
        @Volatile var paused = false
        @Volatile var canceled = false
        @Volatile var connection: HttpURLConnection? = null
    }

    override fun onCreate() {
        super.onCreate()
        createChannel()
        // Recover interrupted transfers after process recreation; the .nexo-part file is retained.
        val recovered = readTasks(this).map {
            if (it.status == DownloadTask.RUNNING) it.copy(status = DownloadTask.QUEUED) else it
        }
        writeTasks(this, recovered)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION_ID, notification("NEXO Download pronto"))
        when (intent?.action) {
            ACTION_ENQUEUE -> {
                val url = intent.getStringExtra(EXTRA_URL).orEmpty()
                if (url.startsWith("https://") || url.startsWith("http://")) {
                    val name = safeName(intent.getStringExtra(EXTRA_NAME).orEmpty().ifBlank { "download-${System.currentTimeMillis()}.bin" })
                    val task = DownloadTask(
                        id = UUID.randomUUID().toString(), url = url, filename = name,
                        referer = intent.getStringExtra(EXTRA_REFERER).orEmpty(),
                        userAgent = intent.getStringExtra(EXTRA_UA).orEmpty(),
                        cookie = intent.getStringExtra(EXTRA_COOKIE).orEmpty(),
                        mime = intent.getStringExtra(EXTRA_MIME).orEmpty().ifBlank { "application/octet-stream" }
                    )
                    val all = readTasks(this).toMutableList()
                    all.add(task)
                    writeTasks(this, all)
                    broadcastUpdate()
                    startNext()
                }
            }
            ACTION_PAUSE -> pause(intent.getStringExtra(EXTRA_ID).orEmpty())
            ACTION_RESUME -> resume(intent.getStringExtra(EXTRA_ID).orEmpty())
            ACTION_CANCEL -> cancel(intent.getStringExtra(EXTRA_ID).orEmpty())
            ACTION_RETRY -> resume(intent.getStringExtra(EXTRA_ID).orEmpty(), retry = true)
        }
        if (activeId == null) startNext()
        return START_STICKY
    }

    @Synchronized
    private fun startNext() {
        if (activeId != null) return
        val next = readTasks(this).firstOrNull { it.status == DownloadTask.QUEUED }
        if (next == null) {
            updateNotification("Fila de downloads aguardando")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        activeId = next.id
        val control = controls.getOrPut(next.id) { TransferControl() }
        control.paused = false
        executor.execute {
            perform(next.id, control)
            activeId = null
            broadcastUpdate()
            startNext()
        }
    }

    private fun perform(id: String, control: TransferControl) {
        var task = readTasks(this).firstOrNull { it.id == id } ?: return
        val folder = File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "NEXO").apply { mkdirs() }
        val target = File(folder, task.filename)
        val part = File(folder, task.filename + ".nexo-part")
        var connection: HttpURLConnection? = null
        try {
            task = task.copy(status = DownloadTask.RUNNING, error = "", savedPath = target.absolutePath)
            updateTask(task)
            var offset = if (part.exists()) part.length() else 0L
            var requestUrl = URL(task.url)
            var requestReferer = task.referer
            var sendCookies = true
            var redirects = 0
            var code: Int
            while (true) {
                val currentConnection = (requestUrl.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 20000
                    readTimeout = 30000
                    instanceFollowRedirects = false
                    requestMethod = "GET"
                    if (task.userAgent.isNotBlank()) setRequestProperty("User-Agent", task.userAgent)
                    if (requestReferer.isNotBlank()) setRequestProperty("Referer", requestReferer)
                    if (sendCookies && requestUrl.protocol == "https" && task.cookie.isNotBlank()) setRequestProperty("Cookie", task.cookie)
                    setRequestProperty("Accept", "*/*")
                    if (offset > 0) setRequestProperty("Range", "bytes=$offset-")
                }
                connection = currentConnection
                control.connection = currentConnection
                currentConnection.connect()
                code = currentConnection.responseCode
                if (code !in listOf(301, 302, 303, 307, 308)) break
                if (++redirects > 5) throw IllegalStateException("Muitos redirecionamentos")
                val location = currentConnection.getHeaderField("Location") ?: throw IllegalStateException("Redirecionamento sem destino")
                val nextUrl = URL(requestUrl, location)
                if (nextUrl.protocol != "https" && nextUrl.protocol != "http") throw IllegalStateException("Protocolo de redirecionamento não permitido")
                val sameOrigin = requestUrl.protocol == nextUrl.protocol && requestUrl.host.equals(nextUrl.host, true) && requestUrl.port == nextUrl.port
                if (!sameOrigin) sendCookies = false
                requestReferer = requestUrl.toString()
                currentConnection.disconnect()
                requestUrl = nextUrl
            }
            val finalConnection = connection ?: throw IllegalStateException("Conexão não iniciada")
            if (code !in 200..299) throw IllegalStateException("HTTP $code ${finalConnection.responseMessage ?: ""}".trim())
            // If a server ignores Range and sends 200, restart the partial file instead of corrupting it.
            if (offset > 0 && code != HttpURLConnection.HTTP_PARTIAL) offset = 0L
            val responseLength = finalConnection.getHeaderFieldLong("Content-Length", -1L)
            val total = if (responseLength >= 0) responseLength + offset else -1L
            val contentType = finalConnection.contentType?.substringBefore(';')?.trim().orEmpty().ifBlank { task.mime }
            task = task.copy(received = offset, total = total, mime = contentType)
            updateTask(task)
            val input = finalConnection.inputStream
            RandomAccessFile(part, "rw").use { output ->
                if (offset == 0L) output.setLength(0L) else output.seek(offset)
                val buffer = ByteArray(64 * 1024)
                var lastUpdate = System.currentTimeMillis()
                while (true) {
                    if (control.canceled) throw TransferCanceled()
                    if (control.paused) throw TransferPaused()
                    val n = input.read(buffer)
                    if (n < 0) break
                    output.write(buffer, 0, n)
                    val now = System.currentTimeMillis()
                    if (now - lastUpdate >= 500) {
                        val current = output.filePointer
                        updateTask(task.copy(received = current))
                        updateNotification("Baixando ${task.filename} · ${formatBytes(current)}${if (total > 0) " / ${formatBytes(total)}" else ""}")
                        broadcastUpdate()
                        lastUpdate = now
                    }
                }
                output.fd.sync()
            }
            input.close()
            if (control.canceled) throw TransferCanceled()
            if (control.paused) throw TransferPaused()
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) throw IllegalStateException("Não foi possível finalizar o arquivo")
            updateTask(task.copy(status = DownloadTask.COMPLETE, received = target.length(), total = target.length(), savedPath = target.absolutePath, error = ""))
            updateNotification("Concluído: ${task.filename}")
        } catch (_: TransferPaused) {
            val bytes = if (part.exists()) part.length() else 0L
            updateTask(task.copy(status = DownloadTask.PAUSED, received = bytes, savedPath = target.absolutePath))
            updateNotification("Pausado: ${task.filename}")
        } catch (_: TransferCanceled) {
            part.delete()
            updateTask(task.copy(status = DownloadTask.CANCELED, received = 0L, error = "Cancelado"))
            updateNotification("Download cancelado")
        } catch (e: Exception) {
            val bytes = if (part.exists()) part.length() else 0L
            when {
                control.canceled -> {
                    part.delete()
                    updateTask(task.copy(status = DownloadTask.CANCELED, received = 0L, error = "Cancelado"))
                    updateNotification("Download cancelado")
                }
                control.paused -> {
                    updateTask(task.copy(status = DownloadTask.PAUSED, received = bytes, savedPath = target.absolutePath))
                    updateNotification("Pausado: ${task.filename}")
                }
                else -> {
                    updateTask(task.copy(status = DownloadTask.FAILED, received = bytes, savedPath = target.absolutePath, error = e.message ?: "Falha no download"))
                    updateNotification("Falha: ${e.message ?: "download"}")
                }
            }
        } finally {
            control.connection?.disconnect()
            control.connection = null
            controls.remove(id)
            connection?.disconnect()
        }
    }

    private class TransferPaused : Exception()
    private class TransferCanceled : Exception()

    private fun pause(id: String) {
        controls[id]?.let { it.paused = true; it.connection?.disconnect() }
        val t = readTasks(this).firstOrNull { it.id == id }
        if (t != null && t.status == DownloadTask.QUEUED) updateTask(t.copy(status = DownloadTask.PAUSED))
        broadcastUpdate()
    }

    private fun resume(id: String, retry: Boolean = false) {
        val t = readTasks(this).firstOrNull { it.id == id } ?: return
        if (t.status == DownloadTask.PAUSED || t.status == DownloadTask.FAILED || retry) {
            updateTask(t.copy(status = DownloadTask.QUEUED, error = ""))
            startNext()
        }
    }

    private fun cancel(id: String) {
        controls[id]?.let { it.canceled = true; it.connection?.disconnect() }
        val t = readTasks(this).firstOrNull { it.id == id } ?: return
        if (t.status != DownloadTask.COMPLETE) {
            File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "NEXO/${t.filename}.nexo-part").delete()
            updateTask(t.copy(status = DownloadTask.CANCELED, error = "Cancelado"))
        }
        broadcastUpdate()
    }

    private fun updateTask(task: DownloadTask) {
        val all = readTasks(this).toMutableList()
        val index = all.indexOfFirst { it.id == task.id }
        if (index >= 0) all[index] = task else all.add(task)
        writeTasks(this, all)
        broadcastUpdate()
    }

    private fun broadcastUpdate() {
        sendBroadcast(Intent(ACTION_UPDATED).setPackage(packageName))
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, "NEXO downloads", NotificationManager.IMPORTANCE_LOW))
        }
    }

    private fun notification(message: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("NEXO Download")
            .setContentText(message)
            .setContentIntent(open)
            .setOngoing(activeId != null)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun updateNotification(message: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, notification(message))
    }

    override fun onBind(intent: Intent?): IBinder? = null
    override fun onDestroy() {
        controls.values.forEach { it.paused = true; it.connection?.disconnect() }
        executor.shutdownNow()
        super.onDestroy()
    }

    companion object {
        const val ACTION_ENQUEUE = "com.nexodownload.ENQUEUE"
        const val ACTION_PAUSE = "com.nexodownload.PAUSE"
        const val ACTION_RESUME = "com.nexodownload.RESUME"
        const val ACTION_RETRY = "com.nexodownload.RETRY"
        const val ACTION_CANCEL = "com.nexodownload.CANCEL"
        const val ACTION_UPDATED = "com.nexodownload.UPDATED"
        const val EXTRA_URL = "url"
        const val EXTRA_NAME = "name"
        const val EXTRA_REFERER = "referer"
        const val EXTRA_UA = "ua"
        const val EXTRA_COOKIE = "cookie"
        const val EXTRA_MIME = "mime"
        const val EXTRA_ID = "id"
        private const val PREFS = "nexo_download_engine"
        private const val TASKS = "tasks"
        private const val CHANNEL_ID = "nexo_downloads"
        private const val NOTIFICATION_ID = 4102

        fun enqueue(context: Context, url: String, name: String, referer: String, ua: String, cookie: String, mime: String) {
            val i = Intent(context, DownloadService::class.java).apply {
                action = ACTION_ENQUEUE
                putExtra(EXTRA_URL, url); putExtra(EXTRA_NAME, name)
                putExtra(EXTRA_REFERER, referer); putExtra(EXTRA_UA, ua)
                putExtra(EXTRA_COOKIE, cookie); putExtra(EXTRA_MIME, mime)
            }
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(i) else context.startService(i)
        }

        fun act(context: Context, action: String, id: String) {
            val i = Intent(context, DownloadService::class.java).apply { this.action = action; putExtra(EXTRA_ID, id) }
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(i) else context.startService(i)
        }

        fun readTasks(context: Context): List<DownloadTask> {
            val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(TASKS, "[]") ?: "[]"
            return try {
                val a = JSONArray(raw)
                (0 until a.length()).map { DownloadTask.fromJson(a.getJSONObject(it)) }
            } catch (_: Exception) { emptyList() }
        }

        private fun writeTasks(context: Context, tasks: List<DownloadTask>) {
            val a = JSONArray()
            tasks.takeLast(300).forEach { a.put(it.toJson()) }
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(TASKS, a.toString()).apply()
        }

        private fun safeName(input: String): String {
            val cleaned = input.substringAfterLast('/').substringAfterLast('\\')
                .replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_").trim().take(160)
            return cleaned.ifBlank { "download-${System.currentTimeMillis()}.bin" }
        }

        private fun formatBytes(n: Long): String = when {
            n >= 1024L * 1024 * 1024 -> "%.1f GB".format(n / (1024.0 * 1024 * 1024))
            n >= 1024L * 1024 -> "%.1f MB".format(n / (1024.0 * 1024))
            n >= 1024 -> "%.1f KB".format(n / 1024.0)
            else -> "$n B"
        }
    }
}
