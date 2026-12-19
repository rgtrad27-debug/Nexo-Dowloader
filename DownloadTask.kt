package com.nexodownload.mobile

import org.json.JSONObject

/** Persistent description of a direct HTTP(S) transfer. */
data class DownloadTask(
    val id: String,
    val url: String,
    val filename: String,
    val referer: String = "",
    val userAgent: String = "",
    val cookie: String = "",
    val mime: String = "application/octet-stream",
    val status: String = QUEUED,
    val received: Long = 0L,
    val total: Long = -1L,
    val savedPath: String = "",
    val error: String = ""
) {
    fun toJson() = JSONObject().apply {
        put("id", id); put("url", url); put("filename", filename)
        put("referer", referer); put("userAgent", userAgent); put("cookie", cookie)
        put("mime", mime); put("status", status); put("received", received)
        put("total", total); put("savedPath", savedPath); put("error", error)
    }

    companion object {
        const val QUEUED = "queued"
        const val RUNNING = "running"
        const val PAUSED = "paused"
        const val COMPLETE = "complete"
        const val FAILED = "failed"
        const val CANCELED = "canceled"

        fun fromJson(o: JSONObject) = DownloadTask(
            id = o.optString("id"), url = o.optString("url"),
            filename = o.optString("filename", "download.bin"),
            referer = o.optString("referer"), userAgent = o.optString("userAgent"),
            cookie = o.optString("cookie"), mime = o.optString("mime", "application/octet-stream"),
            status = o.optString("status", QUEUED), received = o.optLong("received"),
            total = o.optLong("total", -1L), savedPath = o.optString("savedPath"),
            error = o.optString("error")
        )
    }
}
