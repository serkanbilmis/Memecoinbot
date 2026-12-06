package com.memebot.gate.core

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

fun interface Http {
    /** method, url, body (POST için), headers -> yanıt gövdesi. Hata kodunda IOException fırlatır. */
    fun request(method: String, url: String, body: String?, headers: Map<String, String>): String
}

class UrlHttp(private val timeoutMs: Int = 15000) : Http {
    override fun request(method: String, url: String, body: String?, headers: Map<String, String>): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = timeoutMs
            c.readTimeout = timeoutMs
            c.setRequestProperty("Accept", "application/json")
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) MemeTerminal/1.7")
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw IOException("HTTP $code $url: ${text.take(300)}")
            return text
        } finally {
            c.disconnect()
        }
    }
}
