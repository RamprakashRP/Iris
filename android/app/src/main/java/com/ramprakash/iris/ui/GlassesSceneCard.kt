package com.ramprakash.iris.ui

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewAssetLoader
import com.meta.wearable.dat.camera.types.StreamState
import com.meta.wearable.dat.core.types.ChargingState
import com.meta.wearable.dat.core.types.DonState
import com.meta.wearable.dat.core.types.HingeState
import com.ramprakash.iris.runtime.IrisUiState
import org.json.JSONObject

enum class GlassesVisualStage(val targetValue: Int, val label: String) {
  IN_CASE(0, "In Case"),
  REMOVED_FLOATING(1, "Out / Unworn"),
  WEARING(2, "Wearing"),
}

/**
 * Interactive 3D WebGL2 PBR hardware stage (Module 6 M6.4) powered by locally bundled Three.js,
 * rendering realistic piano-black Wayfarer geometry, hinged side temples, sculpted studio bust,
 * and leather charging case synced automatically to live Meta DAT sensors & Bluetooth audio.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun GlassesSceneCard(state: IrisUiState) {
  var showDemoControls by remember { mutableStateOf(false) }
  var demoOverride by remember { mutableStateOf<GlassesVisualStage?>(null) }
  var webViewRef by remember { mutableStateOf<WebView?>(null) }
  var pageReady by remember { mutableStateOf(false) }

  val g = state.glasses
  val liveStage =
      when {
        !state.masterEnabled || state.standbySleeping -> GlassesVisualStage.IN_CASE
        g.mockEnabled -> GlassesVisualStage.WEARING
        g.chargingState == ChargingState.CHARGING -> GlassesVisualStage.IN_CASE
        g.donState == DonState.DONNED -> GlassesVisualStage.WEARING
        g.donState == DonState.DOFFED &&
            (g.hingeState == HingeState.OPEN || state.btAudioConnected) ->
          GlassesVisualStage.REMOVED_FLOATING
        g.hingeState == HingeState.CLOSED && !state.btAudioConnected -> GlassesVisualStage.IN_CASE
        g.hasActiveDevice && state.btAudioConnected -> GlassesVisualStage.WEARING
        state.btAudioConnected -> GlassesVisualStage.REMOVED_FLOATING
        else -> GlassesVisualStage.IN_CASE
      }

  val activeStage = demoOverride ?: liveStage
  val isCameraActive =
      g.streamState == StreamState.STREAMING || state.liveWithVideo || state.isSending
  val audioEnergy =
      maxOf(state.audio.micLevel, g.pcmRmsLevel, if (state.audio.isSpeaking) 0.65f else 0f)

  val batLabel = if (g.batteryPercent in 0..100) " · ${g.batteryPercent}%" else ""
  val statusLabel =
      when {
        demoOverride != null -> "Demo: ${demoOverride!!.label}"
        !state.masterEnabled -> "Stock Mode"
        state.liveActive -> if (state.liveWithVideo) "Gemini Live · 1fps Video$batLabel" else "Gemini Live Audio$batLabel"
        g.streamState == StreamState.STREAMING -> "Camera Streaming$batLabel"
        state.audio.isSpeaking -> "Speaking in Glasses$batLabel"
        state.audio.isListening -> "Listening via Mic$batLabel"
        liveStage == GlassesVisualStage.WEARING -> "Wearing · Active$batLabel"
        liveStage == GlassesVisualStage.REMOVED_FLOATING -> "Out of Case · Ready$batLabel"
        else -> "In Charging Case · Standby$batLabel"
      }

  val haptics = LocalHapticFeedback.current
  val targetStatusColor =
      when {
        state.liveActive || g.streamState == StreamState.STREAMING -> Color(0xFFFB7185)
        activeStage == GlassesVisualStage.WEARING -> Color(0xFF34D399)
        activeStage == GlassesVisualStage.REMOVED_FLOATING -> Color(0xFF38BDF8)
        else -> Color(0xFFFBBF24)
      }
  val statusColor by animateColorAsState(
      targetValue = targetStatusColor,
      animationSpec = tween(durationMillis = 320),
      label = "sceneStatusColor",
  )
  val borderColor by animateColorAsState(
      targetValue =
          if (isCameraActive || state.audio.isListening || state.audio.isSpeaking) {
            targetStatusColor.copy(alpha = 0.45f)
          } else {
            Color(0xFF192232)
          },
      animationSpec = tween(durationMillis = 320),
      label = "sceneBorderColor",
  )

  fun pushStateToWebView(wv: WebView?) {
    if (wv == null) return
    val payload =
        JSONObject().apply {
          put("stage", activeStage.targetValue)
          put("cameraActive", isCameraActive)
          put("audioLevel", audioEnergy.toDouble())
          put("speaking", state.audio.isSpeaking)
        }
    wv.evaluateJavascript("window.irisStage && window.irisStage.update($payload);", null)
  }

  LaunchedEffect(pageReady, activeStage, isCameraActive, audioEnergy, state.audio.isSpeaking) {
    if (pageReady) {
      pushStateToWebView(webViewRef)
    }
  }

  val demoInteraction = remember { MutableInteractionSource() }
  val demoPressed by demoInteraction.collectIsPressedAsState()
  val demoScale by animateFloatAsState(
      targetValue = if (demoPressed) 0.92f else 1f,
      animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
      label = "demoBtnScale",
  )

  Card(
      colors = CardDefaults.cardColors(containerColor = Color(0xFF05070C)),
      border = BorderStroke(1.dp, borderColor),
      shape = RoundedCornerShape(18.dp),
  ) {
    Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
              "Ray-Ban Meta Gen 2",
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.SemiBold,
          )
          AnimatedContent(
              targetState = statusLabel,
              transitionSpec = {
                (fadeIn(tween(220)) + slideInVertically { it / 3 }) togetherWith
                    (fadeOut(tween(160)) + slideOutVertically { -it / 3 })
              },
              label = "sceneStatusLabel",
          ) { label ->
            Text(label, style = MaterialTheme.typography.bodySmall, color = statusColor)
          }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
          Box(
              modifier =
                  Modifier.clip(RoundedCornerShape(999.dp))
                      .background(statusColor.copy(alpha = 0.14f))
                      .padding(horizontal = 10.dp, vertical = 4.dp),
          ) {
            Text(
                text = if (demoOverride != null) "DEMO" else "AUTO LIVE",
                style = MaterialTheme.typography.labelSmall,
                color = statusColor,
                fontWeight = FontWeight.Bold,
            )
          }
          Box(
              modifier =
                  Modifier.graphicsLayer {
                        scaleX = demoScale
                        scaleY = demoScale
                      }
                      .clip(RoundedCornerShape(999.dp))
                      .background(if (showDemoControls) Color(0xFF1E293B) else Color(0xFF131B29))
                      .clickable(interactionSource = demoInteraction, indication = null) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        showDemoControls = !showDemoControls
                        if (!showDemoControls) demoOverride = null
                      }
                      .padding(horizontal = 10.dp, vertical = 4.dp),
          ) {
            Text(
                text = if (showDemoControls) "Hide Demo" else "Demo",
                style = MaterialTheme.typography.labelSmall,
                color = if (showDemoControls) Color(0xFFE2E8F0) else Color(0xFF94A3B8),
            )
          }
        }
      }

      Box(
          modifier =
              Modifier.fillMaxWidth()
                  .height(240.dp)
                  .clip(RoundedCornerShape(14.dp))
                  .background(Color(0xFF05070C)),
      ) {
        AndroidView(
            modifier = Modifier.matchParentSize(),
            factory = { ctx ->
              val assetLoader =
                  WebViewAssetLoader.Builder()
                      .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(ctx))
                      .build()

              WebView(ctx).apply {
                layoutParams =
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                setLayerType(View.LAYER_TYPE_HARDWARE, null)
                setBackgroundColor(AndroidColor.parseColor("#05070C"))
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                isVerticalScrollBarEnabled = false
                isHorizontalScrollBarEnabled = false
                webChromeClient =
                    object : WebChromeClient() {
                      override fun onConsoleMessage(msg: ConsoleMessage): Boolean {
                        android.util.Log.d("IrisWebGL", "${msg.messageLevel()}: ${msg.message()}")
                        return true
                      }
                    }
                webViewClient =
                    object : WebViewClient() {
                      override fun shouldInterceptRequest(
                          view: WebView,
                          request: WebResourceRequest,
                      ): WebResourceResponse? = assetLoader.shouldInterceptRequest(request.url)

                      override fun onPageFinished(view: WebView, url: String) {
                        pageReady = true
                        pushStateToWebView(view)
                      }
                    }
                loadUrl("https://appassets.androidplatform.net/assets/glasses_stage.html")
                webViewRef = this
              }
            },
            onRelease = { wv -> wv.destroy() },
        )
      }

      AnimatedVisibility(
          visible = showDemoControls,
          enter = expandVertically(spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow)) + fadeIn(tween(220)),
          exit = shrinkVertically(tween(200)) + fadeOut(tween(150)),
      ) {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          FilterChip(
              selected = demoOverride == null,
              onClick = {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                demoOverride = null
              },
              label = { Text("Auto (Live)") },
          )
          GlassesVisualStage.entries.forEach { stage ->
            FilterChip(
                selected = demoOverride == stage,
                onClick = {
                  haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                  demoOverride = stage
                },
                label = { Text(stage.label) },
            )
          }
        }
      }
    }
  }
}
