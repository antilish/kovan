package com.kovan.worker

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class ApiException(val status: Int, message: String) : Exception(message)

data class Task(
    val id: Long,
    val type: String,
    val payload: Map<String, Any?>,
    val leaseId: String,
)

data class ParsedLink(val baseUrl: String?, val code: String?)

object Links {
    private const val DEFAULT_PORT = 8000
    private val CODE_PATTERN = Regex("[#&?]c=([A-Za-z0-9-]+)")

    /** "192.168.1.20", "192.168.1.20:8000" veya tam bir adresten "http://host:port" üretir. */
    fun normalizeBase(input: String): String? {
        var text = input.trim()
        if (text.isEmpty()) return null

        var scheme = "http"
        val schemeEnd = text.indexOf("://")
        if (schemeEnd >= 0) {
            scheme = text.substring(0, schemeEnd).lowercase()
            text = text.substring(schemeEnd + 3)
        }
        if (scheme != "http" && scheme != "https") return null

        val end = text.indexOfFirst { it == '/' || it == '?' || it == '#' }
        val authority = if (end >= 0) text.substring(0, end) else text
        if (authority.isEmpty() || authority.any { it.isWhitespace() } || '@' in authority) {
            return null
        }

        val hasPort = authority.startsWith("[").not() && ':' in authority
        val withPort = if (hasPort) authority else "$authority:$DEFAULT_PORT"
        return "$scheme://$withPort"
    }

    fun parse(text: String): ParsedLink {
        val code = CODE_PATTERN.find(text)?.groupValues?.get(1)
        return ParsedLink(normalizeBase(text), code)
    }
}

class KovanClient(
    baseUrl: String,
    token: String? = null,
    private val timeoutMillis: Int = 15_000,
) {
    val baseUrl: String = baseUrl.trimEnd('/')

    @Volatile
    var token: String? = token

    private class Response(val status: Int, val body: String)

    private fun send(
        method: String,
        path: String,
        body: Any?,
        withToken: Boolean,
    ): Response {
        val connection = URL(baseUrl + path).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = timeoutMillis
            connection.readTimeout = timeoutMillis
            connection.setRequestProperty("Accept", "application/json")
            if (withToken) {
                token?.let { connection.setRequestProperty("X-Device-Token", it) }
            }
            if (body != null) {
                val bytes = Json.stringify(body).toByteArray(Charsets.UTF_8)
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { it.write(bytes) }
            }

            val status = connection.responseCode
            val stream = when {
                status >= 400 -> connection.errorStream
                status == 204 -> null
                else -> connection.inputStream
            }
            val text = stream?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
            return Response(status, text)
        } finally {
            connection.disconnect()
        }
    }

    private fun failure(response: Response): ApiException {
        val detail = try {
            ((Json.parse(response.body) as? Map<*, *>)?.get("detail") as? String)
        } catch (e: JsonException) {
            null
        }
        return ApiException(response.status, detail ?: response.body.take(200))
    }

    /** Eşleştirme kodu ile kaydolur ve cihaz token'ını döndürür. */
    fun pair(code: String, device: Map<String, Any?>): String {
        val response = send(
            "POST", "/workers/pair",
            mapOf("code" to code, "device" to device),
            withToken = false,
        )
        if (response.status != 200) throw failure(response)
        val data = Json.parse(response.body) as? Map<*, *>
            ?: throw ApiException(500, "Beklenmeyen cevap")
        val newToken = data["token"] as? String
            ?: throw ApiException(500, "Cevapta token yok")
        token = newToken
        return newToken
    }

    fun heartbeat(device: Map<String, Any?>) {
        val response = send(
            "POST", "/workers/heartbeat",
            mapOf("device" to device),
            withToken = true,
        )
        if (response.status != 200) throw failure(response)
    }

    /** Görev varsa döndürür, yoksa null. */
    fun claim(): Task? {
        val response = send(
            "POST", "/workers/claim",
            emptyMap<String, Any?>(),
            withToken = true,
        )
        if (response.status == 204) return null
        if (response.status != 200) throw failure(response)

        val data = Json.parse(response.body) as? Map<*, *>
            ?: throw ApiException(500, "Beklenmeyen cevap")
        val id = (data["id"] as? Number)?.toLong()
        val type = data["task_type"] as? String
        val lease = data["lease_id"] as? String
        val payloadRaw = data["payload"] as? Map<*, *>
        if (id == null || type == null || lease == null || payloadRaw == null) {
            throw ApiException(500, "Eksik görev bilgisi")
        }
        val payload = LinkedHashMap<String, Any?>()
        for ((key, value) in payloadRaw) payload[key.toString()] = value
        return Task(id, type, payload, lease)
    }

    /** HTTP durum kodunu döndürür. 409 = süre dolmuş/eski deneme (hata sayılmaz). */
    fun submit(
        task: Task,
        success: Boolean,
        result: Map<String, Any?>?,
        error: String?,
    ): Int {
        val response = send(
            "POST", "/workers/tasks/${task.id}/result",
            mapOf(
                "lease_id" to task.leaseId,
                "success" to success,
                "result" to result,
                "error" to error?.take(1000),
                "retryable" to false,
            ),
            withToken = true,
        )
        if (response.status == 200 || response.status == 409) return response.status
        throw failure(response)
    }
}

internal fun isNetworkError(error: Throwable): Boolean = error is IOException
