package com.naman.anaya.logging

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

enum class LogLevel { INFO, WARN, ERROR, OK }
enum class LogCategory { MIC, SOCKET, GEMINI, AUDIO, TTS, SYSTEM }

data class DiagnosticLog(
    val id: String = UUID.randomUUID().toString(),
    val ts: String = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date()),
    val level: LogLevel,
    val category: LogCategory,
    val event: String,
    val detail: String? = null
)

object AnayaLogger {
    private const val TAG = "ANAYA"
    private const val MAX_LOGS = 250

    private val _logs = MutableStateFlow<List<DiagnosticLog>>(emptyList())
    val logs: StateFlow<List<DiagnosticLog>> = _logs.asStateFlow()

    fun log(level: LogLevel, category: LogCategory, event: String, detail: String? = null) {
        val message = "[${category.name}] $event" + (if (!detail.isNullOrBlank()) " — $detail" else "")
        when (level) {
            LogLevel.ERROR -> Log.e(TAG, message)
            LogLevel.WARN -> Log.w(TAG, message)
            LogLevel.OK, LogLevel.INFO -> Log.i(TAG, message)
        }
        val entry = DiagnosticLog(level = level, category = category, event = event, detail = detail)
        _logs.value = (listOf(entry) + _logs.value).take(MAX_LOGS)
    }

    fun clear() {
        _logs.value = emptyList()
    }
}
