package com.ramprakash.iris.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ramprakash.iris.audio.ListenMode
import com.ramprakash.iris.network.ConnectionState
import com.ramprakash.iris.runtime.ChatMessage
import com.ramprakash.iris.runtime.IrisRuntime
import com.ramprakash.iris.runtime.IrisUiState
import com.ramprakash.iris.runtime.PersonaPreset
import com.ramprakash.iris.runtime.TtsProvider
import com.ramprakash.iris.service.SystemHealthHelper

private val IrisCardBorder = BorderStroke(1.dp, Color(0xFF181E29))

private val IrisDarkColors =
    darkColorScheme(
        primary = Color(0xFF38BDF8),
        onPrimary = Color(0xFF031926),
        secondary = Color(0xFF10B981),
        background = Color(0xFF000000),
        surface = Color(0xFF080B10),
        surfaceVariant = Color(0xFF0E131B),
        outline = Color(0xFF232B38),
        onBackground = Color(0xFFF3F4F6),
        onSurface = Color(0xFFF3F4F6),
    )

@Composable
private fun rememberPressBounce(): Pair<MutableInteractionSource, Modifier> {
  val interaction = remember { MutableInteractionSource() }
  val pressed by interaction.collectIsPressedAsState()
  val scale by animateFloatAsState(
      targetValue = if (pressed) 0.94f else 1f,
      animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
      label = "pressBounce",
  )
  return interaction to Modifier.graphicsLayer {
    scaleX = scale
    scaleY = scale
  }
}

@Composable
private fun ReactiveWaveformBars(level: Float, color: Color) {
  val clamped = level.coerceIn(0.05f, 1f)
  val weights = listOf(0.55f, 0.9f, 1.0f, 0.85f, 0.5f)
  Row(
      horizontalArrangement = Arrangement.spacedBy(3.dp),
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier.height(18.dp),
  ) {
    weights.forEachIndexed { idx, w ->
      val barH by animateFloatAsState(
          targetValue = (4f + clamped * 14f * w).coerceIn(4f, 18f),
          animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
          label = "waveBar$idx",
      )
      Box(
          modifier =
              Modifier.width(3.dp)
                  .height(barH.dp)
                  .clip(RoundedCornerShape(999.dp))
                  .background(color),
      )
    }
  }
}

@Composable
fun IrisAppRoot(
    viewModel: IrisViewModel,
    activity: Activity,
) {
  val state by viewModel.uiState.collectAsState()
  var manualPrompt by remember { mutableStateOf("") }
  var showSettings by remember { mutableStateOf(state.homeHost.isBlank() && state.awayHost.isBlank()) }
  val haptics = LocalHapticFeedback.current

  MaterialTheme(colorScheme = IrisDarkColors) {
    Scaffold(
        modifier = Modifier.fillMaxSize().background(IrisDarkColors.background),
        containerColor = IrisDarkColors.background,
    ) { innerPadding ->
      LazyColumn(
          modifier = Modifier.fillMaxSize().padding(innerPadding).statusBarsPadding().padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        item {
          HeaderStatusCard(
              state = state,
              showSettings = showSettings,
              onToggleSettings = {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                showSettings = !showSettings
              },
              onToggleMaster = {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                viewModel.setMasterActive(it)
              },
          )
        }

        item {
          GlassesSceneCard(state = state)
        }

        val err = state.bannerError ?: state.glasses.lastError ?: state.audio.error ?: state.bridge.lastError
        item {
          AnimatedVisibility(
              visible = !err.isNullOrBlank(),
              enter = expandVertically(spring(dampingRatio = Spring.DampingRatioLowBouncy)) + fadeIn(tween(220)),
              exit = shrinkVertically(tween(200)) + fadeOut(tween(150)),
          ) {
            if (!err.isNullOrBlank()) {
              Card(
                  colors = CardDefaults.cardColors(containerColor = Color(0xFF22090D)),
                  border = BorderStroke(1.dp, Color(0xFF5C1A24)),
                  shape = RoundedCornerShape(14.dp),
              ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                  Text(err, color = Color(0xFFFCA5A5), modifier = Modifier.weight(1f))
                  Spacer(Modifier.width(8.dp))
                  val (dismissInt, dismissMod) = rememberPressBounce()
                  OutlinedButton(
                      onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        viewModel.clearError()
                      },
                      interactionSource = dismissInt,
                      modifier = dismissMod,
                  ) { Text("Dismiss") }
                }
              }
            }
          }
        }

        item {
          VoiceActionCard(
              state = state,
              onTalk = {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                viewModel.startTalk(withVision = false)
              },
              onTalkSee = {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                viewModel.startTalk(withVision = true)
              },
              onInterrupt = {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                viewModel.interrupt()
              },
              onStartLiveAudio = {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                viewModel.startLiveSession(withVideo = false)
              },
              onStartLiveVideo = {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                viewModel.startLiveSession(withVideo = true)
              },
              onStopLive = {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                viewModel.stopLiveSession()
              },
              onSelectMode = {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                viewModel.setListenMode(it)
              },
              onToggleDirectAudio = {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                viewModel.toggleDirectAudio()
              },
              onTogglePocket = {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                viewModel.togglePocketService()
              },
              onToggleFollowUp = {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                viewModel.toggleAutoFollowUp()
              },
          )
        }

        item {
          AnimatedVisibility(
              visible = showSettings,
              enter = expandVertically(spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow)) + fadeIn(tween(260)),
              exit = shrinkVertically(tween(220)) + fadeOut(tween(160)),
          ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
              PersonaAndAudioCard(
                  state = state,
                  onSelectTtsProvider = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    viewModel.setTtsProvider(it)
                  },
                  onSelectCloudVoice = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    viewModel.setCloudVoice(it)
                  },
                  onSelectPersona = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    viewModel.setPersonaPreset(it)
                  },
                  onCustomPersonaChange = { viewModel.setCustomPersona(it) },
                  onSpeechRateChange = { viewModel.setSpeechRate(it) },
              )

              GlassesCard(
                  state = state,
                  onConnectGlasses = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    viewModel.connectGlasses(activity)
                  },
                  onDisconnectGlasses = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    viewModel.disconnectGlasses(activity)
                  },
                  onToggleMock = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    viewModel.toggleMockGlasses()
                  },
                  onToggleHardwareButtons = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    viewModel.toggleHardwareButtons()
                  },
                  onToggleNativePcm = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    viewModel.toggleNativePcmAudio()
                  },
                  onToggleAutoWakeBt = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    viewModel.setAutoWakeOnBluetooth(it)
                  },
                  onLinkAutoWake = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    (activity as? com.ramprakash.iris.MainActivity)?.linkGlassesForAutoWake()
                  },
              )

              ServerSettingsCard(
                  state = state,
                  onSave = { home, away, port, token, useTls ->
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    viewModel.updateServerSettings(home, away, port, token, useTls)
                  },
                  onConnect = { viewModel.connectServer() },
                  onDisconnect = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    viewModel.disconnectServer()
                  },
                  onWakeWordChange = { viewModel.updateWakeWord(it) },
              )

              SystemHealthCard(state = state)

              DiagnosticsCard(
                  lines = state.diagnosticsLines,
                  onClear = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    viewModel.clearDiagnostics()
                  },
                  onExport = { viewModel.exportDiagnostics() },
              )
            }
          }
        }

        val previewBitmap = state.glasses.lastCapturedPhoto
        item {
          AnimatedVisibility(
              visible = previewBitmap != null,
              enter = expandVertically(spring(dampingRatio = Spring.DampingRatioLowBouncy)) + fadeIn(tween(240)),
              exit = shrinkVertically(tween(200)) + fadeOut(tween(150)),
          ) {
            if (previewBitmap != null) {
              Card(
                  colors = CardDefaults.cardColors(containerColor = IrisDarkColors.surface),
                  border = IrisCardBorder,
                  shape = RoundedCornerShape(14.dp),
              ) {
                Column(modifier = Modifier.padding(12.dp)) {
                  Text("Last Glasses Snapshot", style = MaterialTheme.typography.labelMedium)
                  Spacer(Modifier.height(8.dp))
                  Image(
                      bitmap = previewBitmap.asImageBitmap(),
                      contentDescription = "Glasses snapshot",
                      modifier = Modifier.fillMaxWidth().height(160.dp).clip(RoundedCornerShape(10.dp)),
                      contentScale = ContentScale.Crop,
                  )
                }
              }
            }
          }
        }

        item {
          Row(
              modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            val chips =
                listOf(
                    "What do I see?" to { viewModel.sendManualPrompt("What am I looking at?", withVision = true) },
                    "Read Text" to { viewModel.sendManualPrompt("Read this", withVision = true) },
                    "Weather" to { viewModel.sendManualPrompt("What's the temperature?", withVision = false) },
                    "Battery" to { viewModel.sendManualPrompt("Check battery", withVision = false) },
                    "Quick Note" to { manualPrompt = "Note to self: " },
                )
            chips.forEach { (chipLabel, action) ->
              val (chipInt, chipMod) = rememberPressBounce()
              AssistChip(
                  onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    action()
                  },
                  interactionSource = chipInt,
                  modifier = chipMod,
                  label = { Text(chipLabel) },
              )
            }
          }
        }

        item {
          Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
          ) {
            OutlinedTextField(
                value = manualPrompt,
                onValueChange = { manualPrompt = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Type a test prompt...") },
                singleLine = true,
            )
            Spacer(Modifier.width(8.dp))
            val (sendInt, sendMod) = rememberPressBounce()
            IconButton(
                onClick = {
                  haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                  viewModel.sendManualPrompt(manualPrompt, withVision = false)
                  manualPrompt = ""
                },
                interactionSource = sendInt,
                modifier = sendMod,
            ) {
              Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
            }
          }
        }

        if (state.messages.isNotEmpty()) {
          item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                  "Conversation (${state.messages.size})",
                  style = MaterialTheme.typography.labelMedium,
                  color = Color(0xFF9CA3AF),
              )
              TextButton(
                  onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    viewModel.clearMessages()
                  },
              ) {
                Icon(Icons.Default.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Clear")
              }
            }
          }
        }

        items(state.messages, key = { it.id }) { msg ->
          MessageBubble(msg, modifier = Modifier.animateItem())
        }
      }
    }
  }
}

@Composable
private fun HeaderStatusCard(
    state: IrisUiState,
    showSettings: Boolean,
    onToggleSettings: () -> Unit,
    onToggleMaster: (Boolean) -> Unit,
) {
  val (setupInt, setupMod) = rememberPressBounce()
  val borderCol by animateColorAsState(
      targetValue = if (state.masterEnabled) Color(0xFF1A2A36) else Color(0xFF2B2214),
      animationSpec = tween(320),
      label = "headerBorder",
  )
  Card(
      colors = CardDefaults.cardColors(containerColor = IrisDarkColors.surface),
      border = BorderStroke(1.dp, borderCol),
      shape = RoundedCornerShape(16.dp),
  ) {
    Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
      Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text("IRIS", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
          AnimatedContent(
              targetState = state.masterEnabled,
              transitionSpec = {
                (fadeIn(tween(220)) + slideInVertically { it / 3 }) togetherWith
                    (fadeOut(tween(160)) + slideOutVertically { -it / 3 })
              },
              label = "masterSubtitle",
          ) { enabled ->
            Text(
                if (enabled) {
                  "Active while open or glasses BT connected"
                } else {
                  "OFF — Glasses in normal stock mode"
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (enabled) Color(0xFF34D399) else Color(0xFFFBBF24),
            )
          }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Switch(checked = state.masterEnabled, onCheckedChange = onToggleMaster)
          OutlinedButton(
              onClick = onToggleSettings,
              interactionSource = setupInt,
              modifier = setupMod,
          ) {
            AnimatedContent(
                targetState = showSettings,
                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
                label = "setupText",
            ) { open ->
              Text(if (open) "Hide" else "Setup")
            }
          }
        }
      }
      Spacer(Modifier.height(12.dp))
      Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        StatusDot(
            label =
                when {
                  !state.masterEnabled -> "Stock Mode"
                  state.glasses.mockEnabled -> "Mock Glasses"
                  state.glasses.hasActiveDevice -> "Glasses Ready"
                  state.glasses.isRegistered -> "Registered (Idle)"
                  else -> "Glasses Disconnected"
                },
            active = state.masterEnabled && (state.glasses.hasActiveDevice || state.glasses.mockEnabled),
        )
        StatusDot(
            label =
                if (state.bridge.state == ConnectionState.CONNECTED) {
                  val proto = if (state.useTls) "wss" else "ws"
                  "Server (${state.bridge.activeEndpointLabel}/$proto)"
                } else {
                  state.bridge.state.label
                },
            active = state.bridge.state == ConnectionState.CONNECTED,
        )
      }
    }
  }
}

@Composable
private fun StatusDot(label: String, active: Boolean) {
  val dotColor by animateColorAsState(
      targetValue = if (active) Color(0xFF34D399) else Color(0xFF6B7280),
      animationSpec = tween(320),
      label = "statusDotColor",
  )
  val dotScale by animateFloatAsState(
      targetValue = if (active) 1f else 0.85f,
      animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
      label = "statusDotScale",
  )
  Row(verticalAlignment = Alignment.CenterVertically) {
    Box(
        modifier =
            Modifier.size(10.dp)
                .graphicsLayer {
                  scaleX = dotScale
                  scaleY = dotScale
                }
                .clip(CircleShape)
                .background(dotColor),
    )
    Spacer(Modifier.width(6.dp))
    Text(label, style = MaterialTheme.typography.labelMedium)
  }
}

@Composable
private fun VoiceActionCard(
    state: IrisUiState,
    onTalk: () -> Unit,
    onTalkSee: () -> Unit,
    onInterrupt: () -> Unit,
    onStartLiveAudio: () -> Unit,
    onStartLiveVideo: () -> Unit,
    onStopLive: () -> Unit,
    onSelectMode: (ListenMode) -> Unit,
    onToggleDirectAudio: () -> Unit,
    onTogglePocket: () -> Unit,
    onToggleFollowUp: () -> Unit,
) {
  val haptics = LocalHapticFeedback.current
  val isVoiceBusy =
      state.audio.isSpeaking || state.audio.isListening || state.audio.isVadArmed || state.liveActive
  val cardBorderColor by animateColorAsState(
      targetValue =
          when {
            state.liveActive -> Color(0xFFFB7185).copy(alpha = 0.55f)
            state.audio.isListening || state.audio.isSpeaking -> IrisDarkColors.primary.copy(alpha = 0.50f)
            state.isSending -> IrisDarkColors.secondary.copy(alpha = 0.45f)
            else -> Color(0xFF181E29)
          },
      animationSpec = tween(300),
      label = "voiceCardBorder",
  )
  val audioLevel = maxOf(state.audio.micLevel, state.glasses.pcmRmsLevel)

  Card(
      colors = CardDefaults.cardColors(containerColor = IrisDarkColors.surface),
      border = BorderStroke(1.dp, cardBorderColor),
      shape = RoundedCornerShape(16.dp),
  ) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(16.dp).animateContentSize(spring(stiffness = Spring.StiffnessMediumLow)),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      if (state.liveActive) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
                state.liveStatus.ifBlank { "Gemini Live active" },
                style = MaterialTheme.typography.bodyMedium,
                color = Color(0xFFFB7185),
                fontWeight = FontWeight.SemiBold,
            )
            ReactiveWaveformBars(level = audioLevel, color = Color(0xFFFB7185))
          }
          if (state.livePartialText.isNotBlank()) {
            Text(
                state.livePartialText,
                style = MaterialTheme.typography.bodySmall,
                color = IrisDarkColors.primary,
            )
          }
          LinearProgressIndicator(
              progress = { audioLevel },
              modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
              color = Color(0xFFFB7185),
              trackColor = Color(0xFF131A24),
          )
        }
      } else if (state.audio.partialTranscript.isNotBlank()) {
        val text = state.audio.partialTranscript
        val isHint = text.startsWith("Say \"")
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
              if (isHint) text else "Hearing: \"$text\"",
              style = MaterialTheme.typography.bodyMedium,
              color = if (isHint) Color(0xFFFBBF24) else IrisDarkColors.primary,
              modifier = Modifier.weight(1f),
          )
          if (!isHint) ReactiveWaveformBars(level = audioLevel, color = IrisDarkColors.primary)
        }
      } else if (state.audio.isFollowUpWindow) {
        Text(
            "Follow-up window open — speak your answer...",
            style = MaterialTheme.typography.bodyMedium,
            color = IrisDarkColors.primary,
        )
      } else if (state.isSending) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
          Text("Thinking...", style = MaterialTheme.typography.bodyMedium, color = IrisDarkColors.secondary)
          ReactiveWaveformBars(level = 0.45f, color = IrisDarkColors.secondary)
        }
      } else if (state.audio.isVadArmed || state.audio.isListening) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
                "Listening (${state.listenMode.label})",
                style = MaterialTheme.typography.labelMedium,
                color = IrisDarkColors.secondary,
            )
            ReactiveWaveformBars(level = audioLevel, color = IrisDarkColors.secondary)
          }
          LinearProgressIndicator(
              progress = { audioLevel },
              modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
              color = IrisDarkColors.secondary,
              trackColor = Color(0xFF131A24),
          )
        }
      }

      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        val (talkInt, talkMod) = rememberPressBounce()
        val (talkSeeInt, talkSeeMod) = rememberPressBounce()
        val (stopInt, stopMod) = rememberPressBounce()

        Button(
            onClick = onTalk,
            enabled = state.masterEnabled && !state.liveActive,
            interactionSource = talkInt,
            modifier = talkMod.weight(1f).height(52.dp),
        ) {
          Icon(Icons.Default.Mic, contentDescription = null)
          Spacer(Modifier.width(6.dp))
          AnimatedContent(
              targetState = state.audio.isListening && !state.liveActive,
              transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
              label = "talkLabel",
          ) { listening ->
            Text(if (listening) "Listening..." else "Talk")
          }
        }

        Button(
            onClick = onTalkSee,
            enabled = state.masterEnabled && !state.liveActive,
            interactionSource = talkSeeInt,
            modifier = talkSeeMod.weight(1f).height(52.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7)),
        ) {
          Icon(Icons.Default.CameraAlt, contentDescription = null)
          Spacer(Modifier.width(6.dp))
          Text("Talk + See")
        }

        AnimatedVisibility(
            visible = isVoiceBusy,
            enter = expandHorizontally(spring(dampingRatio = Spring.DampingRatioLowBouncy)) + fadeIn(tween(180)),
            exit = shrinkHorizontally(tween(180)) + fadeOut(tween(140)),
        ) {
          OutlinedButton(
              onClick = onInterrupt,
              interactionSource = stopInt,
              modifier = stopMod.height(52.dp),
          ) {
            Icon(Icons.Default.Stop, contentDescription = "Stop")
          }
        }
      }

      AnimatedContent(
          targetState = state.liveActive,
          transitionSpec = {
            (fadeIn(tween(220)) + expandVertically()) togetherWith (fadeOut(tween(160)) + shrinkVertically())
          },
          label = "liveButtonsRow",
      ) { live ->
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          if (!live) {
            val (laInt, laMod) = rememberPressBounce()
            val (lvInt, lvMod) = rememberPressBounce()
            OutlinedButton(
                onClick = onStartLiveAudio,
                enabled = state.masterEnabled,
                interactionSource = laInt,
                modifier = laMod.weight(1f),
            ) {
              Icon(Icons.Default.GraphicEq, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text("Live Audio")
            }
            OutlinedButton(
                onClick = onStartLiveVideo,
                enabled = state.masterEnabled,
                interactionSource = lvInt,
                modifier = lvMod.weight(1f),
            ) {
              Icon(Icons.Default.Videocam, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text("Live + Video")
            }
          } else {
            val (stopLiveInt, stopLiveMod) = rememberPressBounce()
            Button(
                onClick = onStopLive,
                interactionSource = stopLiveInt,
                modifier = stopLiveMod.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE11D48)),
            ) {
              Icon(Icons.Default.Stop, contentDescription = null)
              Spacer(Modifier.width(6.dp))
              Text("Stop Gemini Live")
            }
          }
        }
      }

      Row(
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        ListenMode.entries.forEach { mode ->
          val (chipInt, chipMod) = rememberPressBounce()
          FilterChip(
              selected = state.listenMode == mode,
              onClick = { onSelectMode(mode) },
              enabled = !state.liveActive,
              interactionSource = chipInt,
              modifier = chipMod,
              label = { Text(mode.label) },
          )
        }
      }

      Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text("High-Accuracy Direct Audio (M4.1)", style = MaterialTheme.typography.bodyMedium)
          Text(
              "Send raw WAV mic audio to Gemini instead of Android STT",
              style = MaterialTheme.typography.bodySmall,
              color = Color(0xFF9CA3AF),
          )
        }
        Switch(checked = state.directAudioEnabled, onCheckedChange = { onToggleDirectAudio() })
      }

      Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text("Auto Follow-Up (?)", style = MaterialTheme.typography.bodyMedium)
          Text(
              "Re-opens mic automatically when Iris asks a question",
              style = MaterialTheme.typography.bodySmall,
              color = Color(0xFF9CA3AF),
          )
        }
        Switch(checked = state.autoFollowUpEnabled, onCheckedChange = { onToggleFollowUp() })
      }

      Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text("Pocket Mode (Background Service)", style = MaterialTheme.typography.bodyMedium)
          Text(
              "Keeps mic & bridge alive with screen locked",
              style = MaterialTheme.typography.bodySmall,
              color = Color(0xFF9CA3AF),
          )
        }
        Switch(checked = state.pocketServiceEnabled, onCheckedChange = { onTogglePocket() })
      }
    }
  }
}

@Composable
private fun PersonaAndAudioCard(
    state: IrisUiState,
    onSelectTtsProvider: (TtsProvider) -> Unit,
    onSelectCloudVoice: (String) -> Unit,
    onSelectPersona: (PersonaPreset) -> Unit,
    onCustomPersonaChange: (String) -> Unit,
    onSpeechRateChange: (Float) -> Unit,
) {
  var customStyle by remember(state.customPersona) { mutableStateOf(state.customPersona) }
  Card(
      colors = CardDefaults.cardColors(containerColor = IrisDarkColors.surface),
      border = IrisCardBorder,
      shape = RoundedCornerShape(16.dp),
  ) {
    Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Text("Voice, Cloud TTS & Persona (M4.3 / M4.4)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

      Text("TTS Engine", style = MaterialTheme.typography.labelMedium, color = Color(0xFF9CA3AF))
      Row(
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        TtsProvider.entries.forEach { p ->
          FilterChip(
              selected = state.ttsProvider == p,
              onClick = { onSelectTtsProvider(p) },
              label = { Text(p.label) },
          )
        }
      }

      Text("Cloud / Live Voice", style = MaterialTheme.typography.labelMedium, color = Color(0xFF9CA3AF))
      Row(
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        IrisRuntime.CLOUD_VOICES.forEach { v ->
          FilterChip(
              selected = state.cloudVoice == v,
              onClick = { onSelectCloudVoice(v) },
              label = { Text(v) },
          )
        }
      }

      Text("Conversational Persona", style = MaterialTheme.typography.labelMedium, color = Color(0xFF9CA3AF))
      Row(
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        PersonaPreset.entries.forEach { preset ->
          FilterChip(
              selected = state.personaPreset == preset,
              onClick = { onSelectPersona(preset) },
              label = { Text(preset.label) },
          )
        }
      }

      OutlinedTextField(
          value = customStyle,
          onValueChange = {
            customStyle = it
            onCustomPersonaChange(it)
          },
          label = { Text("Custom phrasing instruction (optional)") },
          modifier = Modifier.fillMaxWidth(),
          singleLine = true,
      )

      Column {
        Text(
            "Speech Pace: ${"%.2f".format(state.speechRate)}x",
            style = MaterialTheme.typography.labelMedium,
            color = Color(0xFF9CA3AF),
        )
        Slider(
            value = state.speechRate,
            onValueChange = onSpeechRateChange,
            valueRange = 0.75f..1.4f,
        )
      }
    }
  }
}

@Composable
private fun GlassesCard(
    state: IrisUiState,
    onConnectGlasses: () -> Unit,
    onDisconnectGlasses: () -> Unit,
    onToggleMock: () -> Unit,
    onToggleHardwareButtons: () -> Unit,
    onToggleNativePcm: () -> Unit,
    onToggleAutoWakeBt: (Boolean) -> Unit,
    onLinkAutoWake: () -> Unit,
) {
  Card(
      colors = CardDefaults.cardColors(containerColor = IrisDarkColors.surface),
      border = IrisCardBorder,
      shape = RoundedCornerShape(16.dp),
  ) {
    Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Text("Meta Ray-Ban Glasses", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
      Text(
          "Registration: ${state.glasses.registrationState} • Devices: ${state.glasses.devices.size} • Inputs: ${state.glasses.inputsStatus}",
          style = MaterialTheme.typography.bodySmall,
          color = Color(0xFF9CA3AF),
      )
      Row(
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        if (!state.glasses.isRegistered) {
          Button(onClick = onConnectGlasses) { Text("Connect via Meta AI") }
        } else {
          OutlinedButton(onClick = onDisconnectGlasses) { Text("Disconnect Glasses") }
        }
        OutlinedButton(onClick = onLinkAutoWake) { Text("Link BT Auto-Wake") }
        OutlinedButton(onClick = onToggleMock) {
          Text(if (state.glasses.mockEnabled) "Disable Mock" else "Mock Glasses")
        }
      }
      Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text("Auto-Sleep When Glasses Off", style = MaterialTheme.typography.bodyMedium)
          Text(
              "Shuts down when closed & glasses disconnect; wakes when glasses BT connects",
              style = MaterialTheme.typography.bodySmall,
              color = Color(0xFF9CA3AF),
          )
        }
        Switch(checked = state.autoWakeOnBluetooth, onCheckedChange = onToggleAutoWakeBt)
      }
      Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text("Glasses Capture Button (M2.1)", style = MaterialTheme.typography.bodyMedium)
          Text(
              "1x press = Talk, 2x press = Talk + See (requires Dev Center Inputs)",
              style = MaterialTheme.typography.bodySmall,
              color = Color(0xFF9CA3AF),
          )
        }
        Switch(checked = state.hardwareButtonsEnabled, onCheckedChange = { onToggleHardwareButtons() })
      }
      Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text("Native 16kHz PCM Audio (M2.2)", style = MaterialTheme.typography.bodyMedium)
          Text(
              "Experimental DAT audioStream (requires Dev Center Audio Streaming)",
              style = MaterialTheme.typography.bodySmall,
              color = Color(0xFF9CA3AF),
          )
        }
        Switch(checked = state.nativePcmAudioEnabled, onCheckedChange = { onToggleNativePcm() })
      }
    }
  }
}

@Composable
private fun ServerSettingsCard(
    state: IrisUiState,
    onSave: (String, String, String, String, Boolean) -> Unit,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onWakeWordChange: (String) -> Unit,
) {
  var homeHost by remember(state.homeHost) { mutableStateOf(state.homeHost) }
  var awayHost by remember(state.awayHost) { mutableStateOf(state.awayHost) }
  var port by remember(state.port) { mutableStateOf(state.port) }
  var token by remember(state.token) { mutableStateOf(state.token) }
  var wakeWord by remember(state.wakeWord) { mutableStateOf(state.wakeWord) }
  var useTls by remember(state.useTls) { mutableStateOf(state.useTls) }

  Card(
      colors = CardDefaults.cardColors(containerColor = IrisDarkColors.surface),
      border = IrisCardBorder,
      shape = RoundedCornerShape(16.dp),
  ) {
    Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text("AI Server Bridge", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
      OutlinedTextField(
          value = homeHost,
          onValueChange = { homeHost = it },
          label = { Text("Home PC IP (e.g. 192.168.1.50)") },
          modifier = Modifier.fillMaxWidth(),
          singleLine = true,
      )
      OutlinedTextField(
          value = awayHost,
          onValueChange = { awayHost = it },
          label = { Text("Away Tailscale Host (optional)") },
          modifier = Modifier.fillMaxWidth(),
          singleLine = true,
      )
      Row(
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        OutlinedTextField(
            value = port,
            onValueChange = { port = it },
            label = { Text("Port") },
            modifier = Modifier.weight(1f),
            singleLine = true,
        )
        OutlinedTextField(
            value = wakeWord,
            onValueChange = {
              wakeWord = it
              onWakeWordChange(it)
            },
            label = { Text("Wake Word") },
            modifier = Modifier.weight(1.5f),
            singleLine = true,
        )
      }
      OutlinedTextField(
          value = token,
          onValueChange = { token = it },
          label = { Text("Bridge Token (optional)") },
          modifier = Modifier.fillMaxWidth(),
          singleLine = true,
      )
      Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text("Use TLS (wss://) (M5.2)", style = MaterialTheme.typography.bodyMedium)
          Text(
              "Enable when bridge uses IRIS_TLS_CERT / IRIS_TLS_KEY outside Tailscale",
              style = MaterialTheme.typography.bodySmall,
              color = Color(0xFF9CA3AF),
          )
        }
        Switch(checked = useTls, onCheckedChange = { useTls = it })
      }
      Row(
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Button(
            onClick = {
              onSave(homeHost, awayHost, port, token, useTls)
              onConnect()
            },
        ) {
          Text("Save & Connect")
        }
        if (state.bridge.state != ConnectionState.DISCONNECTED) {
          OutlinedButton(onClick = onDisconnect) { Text("Disconnect") }
        }
      }
    }
  }
}

@Composable
private fun SystemHealthCard(state: IrisUiState) {
  val context = LocalContext.current
  val h = state.systemHealth
  Card(
      colors = CardDefaults.cardColors(containerColor = IrisDarkColors.surface),
      border = IrisCardBorder,
      shape = RoundedCornerShape(16.dp),
  ) {
    Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text("Samsung One UI Health & Battery (M5.4)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
      Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        StatusDot(
            label = if (h.batteryUnrestricted) "Battery: Unrestricted" else "Battery: Optimized!",
            active = h.batteryUnrestricted,
        )
        StatusDot(label = "Mic", active = h.recordAudioGranted)
        StatusDot(label = "Bluetooth", active = h.bluetoothConnectGranted)
        StatusDot(label = "Notifications", active = h.notificationsGranted)
      }
      if (!h.batteryUnrestricted) {
        Text(
            "One UI may kill Iris when swiped from Recents unless Battery is set to Unrestricted.",
            style = MaterialTheme.typography.bodySmall,
            color = Color(0xFFFBBF24),
        )
      }
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { SystemHealthHelper.openBatteryUnrestrictedSettings(context) }) {
          Text(if (h.batteryUnrestricted) "Battery Settings" else "Set Unrestricted Battery")
        }
        OutlinedButton(onClick = { SystemHealthHelper.openAppDetails(context) }) {
          Text("App Info")
        }
      }
    }
  }
}

@Composable
private fun DiagnosticsCard(
    lines: List<String>,
    onClear: () -> Unit,
    onExport: () -> String,
) {
  val context = LocalContext.current
  var expanded by remember { mutableStateOf(false) }

  Card(
      colors = CardDefaults.cardColors(containerColor = IrisDarkColors.surface),
      border = IrisCardBorder,
      shape = RoundedCornerShape(16.dp),
  ) {
    Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
      ) {
        Text("Diagnostics Log (${lines.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        OutlinedButton(onClick = { expanded = !expanded }) {
          Text(if (expanded) "Hide" else "View")
        }
      }
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = {
              val cm = context.getSystemService(ClipboardManager::class.java)
              cm?.setPrimaryClip(ClipData.newPlainText("Iris Log", onExport()))
              Toast.makeText(context, "Diagnostics log copied", Toast.LENGTH_SHORT).show()
            },
        ) {
          Text("Copy Log")
        }
        OutlinedButton(
            onClick = {
              val shareIntent =
                  Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "Iris Diagnostics Log")
                    putExtra(Intent.EXTRA_TEXT, onExport())
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                  }
              runCatching {
                context.startActivity(Intent.createChooser(shareIntent, "Export Iris Log").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
              }
            },
        ) {
          Text("Share")
        }
        OutlinedButton(onClick = onClear) {
          Text("Clear")
        }
      }
      AnimatedVisibility(
          visible = expanded,
          enter = expandVertically(spring(dampingRatio = Spring.DampingRatioLowBouncy)) + fadeIn(tween(220)),
          exit = shrinkVertically(tween(200)) + fadeOut(tween(150)),
      ) {
        val recentText =
            lines.takeLast(25).joinToString("\n").ifBlank { "No diagnostic events logged yet." }
        Text(
            recentText,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            color = Color(0xFF94A3B8),
            lineHeight = 15.sp,
        )
      }
    }
  }
}

@Composable
private fun MessageBubble(msg: ChatMessage, modifier: Modifier = Modifier) {
  Row(
      modifier = modifier.fillMaxWidth(),
      horizontalArrangement = if (msg.fromUser) Arrangement.End else Arrangement.Start,
  ) {
    Card(
        colors =
            CardDefaults.cardColors(
                containerColor = if (msg.fromUser) Color(0xFF06283D) else IrisDarkColors.surface,
            ),
        border = IrisCardBorder,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(0.88f),
    ) {
      Column(modifier = Modifier.padding(12.dp)) {
        Text(
            if (msg.fromUser) {
              if (msg.hadImage) "You (with Glasses Cam)" else "You"
            } else {
              if (!msg.metaLabel.isNullOrBlank()) "Iris · ${msg.metaLabel}" else "Iris"
            },
            style = MaterialTheme.typography.labelSmall,
            color = Color(0xFF93C5FD),
        )
        Spacer(Modifier.height(4.dp))
        Text(msg.text, style = MaterialTheme.typography.bodyMedium)
      }
    }
  }
}
