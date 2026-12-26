package com.naman.anaya.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.naman.anaya.logging.LogLevel
import com.naman.anaya.ui.theme.CalmTeal
import com.naman.anaya.ui.theme.ChalkInk
import com.naman.anaya.ui.theme.MutedSlate
import com.naman.anaya.ui.theme.ObsidianBg
import com.naman.anaya.ui.theme.RoseDanger
import com.naman.anaya.ui.theme.SoftIndigo
import com.naman.anaya.ui.theme.SurfaceDark
import com.naman.anaya.ui.theme.SurfaceElevated
import com.naman.anaya.ui.theme.WarmGold

private enum class AnayaTab { VOICE, CHAT, DIAGNOSTICS }

@Composable
fun AnayaScreen(
    viewModel: AnayaViewModel,
    onRequestMicAndConnect: () -> Unit,
    onRequestCallPermissions: () -> Unit
) {
    val state by viewModel.state.collectAsState()
    val stats by viewModel.stats.collectAsState()
    val messages by viewModel.messages.collectAsState()
    val logs by viewModel.logs.collectAsState()
    val checks by viewModel.checks.collectAsState()
    val ttsStatus by viewModel.ttsStatus.collectAsState()
    val isMuted by viewModel.isMuted.collectAsState()
    val simFailure by viewModel.simulateOutputFailure.collectAsState()
    val error by viewModel.error.collectAsState()
    val pendingCall by viewModel.pendingCall.collectAsState()

    var activeTab by remember { mutableStateOf(AnayaTab.VOICE) }
    var showRationale by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }

    val isLive = stats.wsConnected || stats.geminiConnected || state == AssistantState.CONNECTING

    if (showRationale) {
        AlertDialog(
            onDismissRequest = { showRationale = false },
            containerColor = SurfaceElevated,
            title = { Text("Allow microphone for Anaya", color = ChalkInk) },
            text = {
                Text(
                    "Anaya only listens when you connect a Live voice session. You can mute or stop from the screen or notification anytime.",
                    color = MutedSlate
                )
            },
            confirmButton = {
                Button(onClick = { showRationale = false; onRequestMicAndConnect() }) {
                    Text("Allow & Connect")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRationale = false }) { Text("Not now", color = MutedSlate) }
            }
        )
    }

    pendingCall?.let { pending ->
        AlertDialog(
            onDismissRequest = { viewModel.cancelPendingCall() },
            containerColor = SurfaceElevated,
            title = { Text("Confirm Phone Call", color = ChalkInk) },
            text = {
                Text(
                    text = when {
                        pending.needsContactsPermission ->
                            "To look up \"${pending.displayName}\", allow Contacts & Phone permission — or open the dialer manually."
                        pending.phoneNumber != null ->
                            "Kya main ${pending.displayName} (${pending.phoneNumber}) ko call laga doon, Naman?"
                        else ->
                            "\"${pending.displayName}\" was not found in contacts. Open the phone dialer instead?"
                    },
                    color = MutedSlate
                )
            },
            confirmButton = {
                if (pending.needsContactsPermission) {
                    Button(
                        onClick = { onRequestCallPermissions() },
                        colors = ButtonDefaults.buttonColors(containerColor = WarmGold, contentColor = Color(0xFF111318))
                    ) {
                        Text("Allow Contacts")
                    }
                } else {
                    Button(
                        onClick = { viewModel.confirmPendingCall() },
                        colors = ButtonDefaults.buttonColors(containerColor = WarmGold, contentColor = Color(0xFF111318))
                    ) {
                        Text(if (pending.phoneNumber != null) "Call Now" else "Open Dialer")
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.cancelPendingCall() }) {
                    Text("Cancel", color = MutedSlate)
                }
            }
        )
    }

    Scaffold(
        containerColor = ObsidianBg,
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ObsidianBg)
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("ANAYA", color = ChalkInk, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                Text(if (isLive) "Connected" else "Disconnected", color = MutedSlate, fontSize = 12.sp)
            }
        },
        bottomBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SurfaceDark)
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                listOf(
                    AnayaTab.VOICE to "Voice",
                    AnayaTab.CHAT to "Chat",
                    AnayaTab.DIAGNOSTICS to "Diagnostics"
                ).forEach { (tab, label) ->
                    TextButton(onClick = { activeTab = tab }) {
                        Text(label, color = if (activeTab == tab) WarmGold else MutedSlate, fontSize = 13.sp)
                    }
                }
            }
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (!error.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF251519))
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(error!!, color = Color(0xFFFFD6D9), fontSize = 12.sp, modifier = Modifier.weight(1f))
                    IconButton(onClick = { viewModel.clearError() }) {
                        Icon(Icons.Default.Close, contentDescription = "Dismiss", tint = Color(0xFFFFD6D9))
                    }
                }
            }

            when (activeTab) {
                AnayaTab.VOICE -> {
                    val scale by animateFloatAsState(
                        targetValue = when {
                            state == AssistantState.LISTENING && !isMuted -> 1f + (stats.micRms * 0.2f)
                            state == AssistantState.SPEAKING -> 1.06f
                            else -> 1f
                        },
                        label = "orbScale"
                    )
                    val orbBrush = when {
                        state == AssistantState.ERROR -> Brush.radialGradient(listOf(Color(0xFFFFD4D8), RoseDanger, Color(0xFF2A141A)))
                        state == AssistantState.LISTENING && !isMuted -> Brush.radialGradient(listOf(Color(0xFFD9F6F2), CalmTeal, SoftIndigo))
                        state == AssistantState.SPEAKING -> Brush.radialGradient(listOf(Color(0xFFFFF0D6), WarmGold, SoftIndigo))
                        else -> Brush.radialGradient(listOf(Color(0xFFF4DFC0), Color(0xFFD4A46E), SoftIndigo))
                    }

                    Column(
                        modifier = Modifier.fillMaxSize().padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("Personal voice assistant for Naman", color = MutedSlate, fontSize = 12.sp)
                            Spacer(Modifier.height(4.dp))
                            Text("नमस्ते नमन, मैं अनाया हूँ", color = ChalkInk, fontSize = 24.sp, fontWeight = FontWeight.Medium)
                        }

                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(
                                modifier = Modifier
                                    .size(164.dp)
                                    .scale(scale)
                                    .clip(CircleShape)
                                    .background(orbBrush)
                                    .clickable {
                                        when {
                                            state == AssistantState.SPEAKING -> viewModel.stopSpeaking()
                                            isLive -> viewModel.toggleMute()
                                            else -> showRationale = true
                                        }
                                    }
                            )
                            Spacer(Modifier.height(20.dp))
                            Text(
                                text = when {
                                    state == AssistantState.LISTENING && isMuted -> "Microphone muted"
                                    state == AssistantState.LISTENING -> "Listening to Naman"
                                    state == AssistantState.THINKING -> "Thinking…"
                                    state == AssistantState.SPEAKING -> "Speaking"
                                    state == AssistantState.CONNECTING -> "Connecting…"
                                    state == AssistantState.ERROR -> "Connection interrupted"
                                    else -> "Ready to talk"
                                },
                                color = ChalkInk,
                                fontSize = 19.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "Voice: ${ttsStatus.lockedVoiceName ?: "hi-IN default"}",
                                color = MutedSlate,
                                fontSize = 12.sp
                            )
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (isLive) {
                                Button(
                                    onClick = { viewModel.disconnect() },
                                    colors = ButtonDefaults.buttonColors(containerColor = RoseDanger.copy(alpha = 0.2f), contentColor = Color(0xFFFFD3D6))
                                ) {
                                    Icon(Icons.Default.CallEnd, null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Disconnect")
                                }
                            } else {
                                Button(
                                    onClick = { showRationale = true },
                                    colors = ButtonDefaults.buttonColors(containerColor = WarmGold, contentColor = Color(0xFF111318))
                                ) {
                                    Icon(Icons.Default.Call, null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Connect")
                                }
                            }

                            OutlinedButton(onClick = { if (isLive) viewModel.toggleMute() else showRationale = true }) {
                                Icon(if (isLive && isMuted) Icons.Default.MicOff else Icons.Default.Mic, null, modifier = Modifier.size(18.dp))
                            }

                            OutlinedButton(onClick = { viewModel.runVoiceTest() }) {
                                Icon(Icons.AutoMirrored.Filled.VolumeUp, null, modifier = Modifier.size(18.dp), tint = WarmGold)
                            }

                            if (state == AssistantState.SPEAKING) {
                                OutlinedButton(onClick = { viewModel.stopSpeaking() }) {
                                    Icon(Icons.Default.Stop, null, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }

                AnayaTab.CHAT -> {
                    val quickCommands = listOf(
                        "YouTube Arijit" to "YouTube par Arijit Singh ke gaane search karo",
                        "Open WhatsApp" to "WhatsApp khol do",
                        "Torch On" to "Torch on kar do",
                        "Torch Off" to "Torch off kar do",
                        "Vol 60%" to "Volume 60 percent kar do"
                    )
                    Column(modifier = Modifier.fillMaxSize().imePadding()) {
                        LazyColumn(
                            modifier = Modifier.weight(1f).padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            items(messages, key = { it.id }) { msg ->
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalAlignment = if (msg.isUser) Alignment.End else Alignment.Start
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(if (msg.isUser) Color(0xFF1D2434) else Color.Transparent)
                                            .padding(horizontal = if (msg.isUser) 14.dp else 0.dp, vertical = 8.dp)
                                    ) {
                                        Text(msg.text, color = ChalkInk, fontSize = 15.sp)
                                    }
                                    Text(
                                        text = (if (msg.isUser) "Naman" else "Anaya") +
                                            if (!msg.isUser && msg.spokenVia != VoiceSource.NONE) " · ${msg.spokenVia.name}" else "",
                                        color = MutedSlate,
                                        fontSize = 11.sp
                                    )
                                }
                            }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            quickCommands.forEach { (label, command) ->
                                OutlinedButton(onClick = { viewModel.sendTextMessage(command) }) {
                                    Text(label, color = ChalkInk, fontSize = 12.sp)
                                }
                            }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(SurfaceDark)
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = draft,
                                onValueChange = { draft = it },
                                modifier = Modifier.weight(1f),
                                placeholder = { Text("Hindi ya Hinglish me likho…", color = MutedSlate) },
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = WarmGold,
                                    unfocusedBorderColor = Color.White.copy(alpha = 0.14f),
                                    focusedTextColor = ChalkInk,
                                    unfocusedTextColor = ChalkInk
                                ),
                                singleLine = true
                            )
                            Spacer(Modifier.width(8.dp))
                            IconButton(
                                onClick = {
                                    val msg = draft.trim()
                                    if (msg.isNotEmpty()) {
                                        draft = ""
                                        viewModel.sendTextMessage(msg)
                                    }
                                }
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Send, "Send", tint = WarmGold)
                            }
                        }
                    }
                }

                AnayaTab.DIAGNOSTICS -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        item {
                            Text("Voice pipeline status", color = ChalkInk, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "Mic sent: ${stats.sentChunks} · Audio rx/played: ${stats.receivedAudioChunks}/${stats.playedAudioChunks} · Fallbacks: ${stats.ttsFallbackCount}",
                                color = MutedSlate,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "TTS: init=${ttsStatus.initialized}, hi-IN=${ttsStatus.hindiAvailable}, locked=${ttsStatus.lockedVoiceName ?: "default"}",
                                color = MutedSlate,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace
                            )
                            Spacer(Modifier.height(10.dp))
                            OutlinedButton(
                                onClick = { viewModel.toggleSimulateOutputFailure() },
                                modifier = Modifier.border(
                                    1.dp,
                                    if (simFailure) RoseDanger else Color.White.copy(alpha = 0.15f),
                                    RoundedCornerShape(8.dp)
                                )
                            ) {
                                Text(
                                    if (simFailure) "Test G: Output Failure ON" else "Simulate Output Failure (Test G)",
                                    color = if (simFailure) RoseDanger else ChalkInk,
                                    fontSize = 12.sp
                                )
                            }
                            Spacer(Modifier.height(12.dp))
                            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                        }

                        items(checks, key = { it.id }) { item ->
                            Row(verticalAlignment = Alignment.Top) {
                                Icon(
                                    if (item.passed) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                    null,
                                    tint = if (item.passed) CalmTeal else MutedSlate,
                                    modifier = Modifier.size(18.dp).padding(top = 2.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Column {
                                    Text("${item.id}. ${item.title}", color = ChalkInk, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    Text(item.note ?: item.hint, color = MutedSlate, fontSize = 12.sp)
                                }
                            }
                        }

                        item {
                            Spacer(Modifier.height(8.dp))
                            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                            Spacer(Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Logs (${logs.size})", color = ChalkInk, fontWeight = FontWeight.Medium)
                                TextButton(onClick = { viewModel.clearLogs() }) { Text("Clear", color = MutedSlate) }
                            }
                        }

                        items(logs, key = { it.id }) { log ->
                            Text(
                                text = "[${log.ts}] ${log.category.name}: ${log.event}" + (log.detail?.let { " — $it" } ?: ""),
                                color = when (log.level) {
                                    LogLevel.ERROR -> RoseDanger
                                    LogLevel.WARN -> WarmGold
                                    LogLevel.OK -> CalmTeal
                                    LogLevel.INFO -> MutedSlate
                                },
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            }
        }
    }
}
