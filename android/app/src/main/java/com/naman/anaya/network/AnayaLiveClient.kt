package com.naman.anaya.network

import com.naman.anaya.BuildConfig
import com.naman.anaya.actions.ParsedDeviceIntent
import com.naman.anaya.logging.AnayaLogger
import com.naman.anaya.logging.LogCategory
import com.naman.anaya.logging.LogLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

interface LiveEventListener {
    fun onSocketOpened()
    fun onGeminiConnected(model: String, voice: String)
    fun onInputTranscript(text: String)
    fun onOutputTranscript(text: String)
    fun onTextPart(text: String)
    fun onAudioChunk(base64Pcm: String)
    fun onInterrupted()
    fun onTurnComplete()
    fun onError(code: String, message: String)
    fun onClosed(reason: String)
}

/**
 * Connects securely to ANAYA's server-side Gemini Live WebSocket proxy and REST routes.
 * No GEMINI_API_KEY is ever embedded inside the Android APK.
 */
class AnayaLiveClient(private val listener: LiveEventListener) {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private var webSocket: WebSocket? = null
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    fun connect(wsUrl: String = BuildConfig.BACKEND_WS_URL) {
        disconnect("reconnecting")
        AnayaLogger.log(LogLevel.INFO, LogCategory.SOCKET, "Connecting WebSocket", wsUrl)

        val request = Request.Builder().url(wsUrl).build()
        webSocket = httpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                AnayaLogger.log(LogLevel.OK, LogCategory.SOCKET, "WebSocket opened")
                listener.onSocketOpened()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val obj = JSONObject(text)
                    when (obj.optString("type")) {
                        "status" -> {
                            val stage = obj.optString("stage")
                            if (stage == "gemini_connected") {
                                val model = obj.optString("model", "gemini-4-live")
                                val voice = obj.optString("voice", BuildConfig.ANAYA_LOCKED_VOICE)
                                AnayaLogger.log(LogLevel.OK, LogCategory.GEMINI, "Gemini Live connected", "$model · $voice")
                                listener.onGeminiConnected(model, voice)
                            } else {
                                AnayaLogger.log(LogLevel.INFO, LogCategory.GEMINI, "Status: $stage", obj.optString("message"))
                            }
                        }
                        "input_transcript" -> {
                            val t = obj.optString("text")
                            if (t.isNotEmpty()) listener.onInputTranscript(t)
                        }
                        "output_transcript" -> {
                            val t = obj.optString("text")
                            if (t.isNotEmpty()) listener.onOutputTranscript(t)
                        }
                        "text_part" -> {
                            val t = obj.optString("text")
                            if (t.isNotEmpty()) listener.onTextPart(t)
                        }
                        "audio_chunk" -> {
                            val b64 = obj.optString("data")
                            if (b64.isNotEmpty()) listener.onAudioChunk(b64)
                        }
                        "interrupted" -> {
                            AnayaLogger.log(LogLevel.INFO, LogCategory.GEMINI, "Model interrupted")
                            listener.onInterrupted()
                        }
                        "turn_complete" -> listener.onTurnComplete()
                        "error" -> {
                            val code = obj.optString("code", "ERROR")
                            val msg = obj.optString("message", "Unknown server error")
                            AnayaLogger.log(LogLevel.ERROR, LogCategory.GEMINI, "Error ($code)", msg)
                            listener.onError(code, msg)
                        }
                    }
                } catch (e: Exception) {
                    AnayaLogger.log(LogLevel.WARN, LogCategory.SOCKET, "Malformed frame ignored", e.message)
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, reason)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                AnayaLogger.log(LogLevel.INFO, LogCategory.SOCKET, "WebSocket closed", "code=$code reason=$reason")
                listener.onClosed(reason.ifBlank { "Closed ($code)" })
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val msg = t.message ?: "Network failure"
                AnayaLogger.log(LogLevel.ERROR, LogCategory.SOCKET, "WebSocket failure", msg)
                listener.onError("SOCKET_FAILURE", msg)
                listener.onClosed(msg)
            }
        })
    }

    fun sendPcmAudio(base64Pcm16: String): Boolean {
        val ws = webSocket ?: return false
        val payload = JSONObject().put("type", "audio").put("data", base64Pcm16).toString()
        return ws.send(payload)
    }

    fun sendLiveText(text: String): Boolean {
        val ws = webSocket ?: return false
        val payload = JSONObject().put("type", "text").put("text", text).toString()
        return ws.send(payload)
    }

    fun disconnect(reason: String = "user_disconnect") {
        webSocket?.let { ws ->
            try {
                ws.close(1000, reason)
            } catch (_: Exception) {}
        }
        webSocket = null
    }

    suspend fun sendChatMessage(
        message: String,
        previousInteractionId: String?,
        history: List<Pair<Boolean, String>>
    ): Result<Pair<String, String?>> = withContext(Dispatchers.IO) {
        try {
            val histArr = JSONArray()
            history.takeLast(16).forEach { (isUser, txt) ->
                histArr.put(
                    JSONObject()
                        .put("role", if (isUser) "user" else "assistant")
                        .put("text", txt)
                )
            }
            val bodyJson = JSONObject()
                .put("message", message)
                .put("history", histArr)
            if (!previousInteractionId.isNullOrBlank()) {
                bodyJson.put("previousInteractionId", previousInteractionId)
            }

            val req = Request.Builder()
                .url("${BuildConfig.BACKEND_HTTP_URL.trimEnd('/')}/api/chat")
                .post(bodyJson.toString().toRequestBody(jsonType))
                .build()

            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val json = JSONObject(raw.ifBlank { "{}" })
                if (!resp.isSuccessful) {
                    val err = json.optString("error", "HTTP ${resp.code}")
                    return@withContext Result.failure(Exception(err))
                }
                val reply = json.optString("text").trim()
                if (reply.isEmpty()) {
                    return@withContext Result.failure(Exception("Empty response from server."))
                }
                val nextId = if (json.isNull("interactionId")) null else json.optString("interactionId")
                Result.success(reply to nextId)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun parseDeviceIntent(text: String): ParsedDeviceIntent = withContext(Dispatchers.IO) {
        try {
            val bodyJson = JSONObject().put("text", text.take(600))
            val req = Request.Builder()
                .url("${BuildConfig.BACKEND_HTTP_URL.trimEnd('/')}/api/intent")
                .post(bodyJson.toString().toRequestBody(jsonType))
                .build()

            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext ParsedDeviceIntent()
                val raw = resp.body?.string().orEmpty()
                val json = JSONObject(raw.ifBlank { "{}" })
                ParsedDeviceIntent(
                    action = json.optString("action", "none"),
                    query = json.optString("query", ""),
                    appName = json.optString("appName", ""),
                    target = json.optString("target", ""),
                    enabled = json.optBoolean("enabled", false),
                    volumeAction = json.optString("volumeAction", ""),
                    volumePercent = if (json.isNull("volumePercent")) null else json.optInt("volumePercent"),
                    spokenReply = json.optString("spokenReply", "")
                )
            }
        } catch (_: Exception) {
            ParsedDeviceIntent()
        }
    }
}
