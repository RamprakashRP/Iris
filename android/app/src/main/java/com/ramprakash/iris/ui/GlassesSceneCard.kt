package com.ramprakash.iris.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.meta.wearable.dat.camera.types.StreamState
import com.ramprakash.iris.runtime.IrisUiState
import kotlin.math.PI
import kotlin.math.sin

enum class GlassesVisualStage(val targetValue: Float, val label: String) {
  IN_CASE(0f, "In Case"),
  REMOVED_FLOATING(1f, "Removed"),
  WEARING(2f, "Wearing"),
}

/**
 * Interactive 3D-perspective Ray-Ban Meta visualizer card (Module 6 M6.4) smoothly animating
 * reversible flight transitions across: Charging Case (0f) <-> Removed/Floating (1f) <->
 * Wearing on Mannequin Face (2f).
 */
@Composable
fun GlassesSceneCard(state: IrisUiState) {
  var previewOverride by remember { mutableStateOf<GlassesVisualStage?>(null) }

  val liveStage =
      when {
        !state.masterEnabled || state.standbySleeping -> GlassesVisualStage.IN_CASE
        state.glasses.mockEnabled -> GlassesVisualStage.WEARING
        state.glasses.hasActiveDevice && state.btAudioConnected -> GlassesVisualStage.WEARING
        state.btAudioConnected -> GlassesVisualStage.REMOVED_FLOATING
        else -> GlassesVisualStage.IN_CASE
      }

  val activeStage = previewOverride ?: liveStage
  val stageProgress by
      animateFloatAsState(
          targetValue = activeStage.targetValue,
          animationSpec = spring(stiffness = 115f, dampingRatio = 0.78f),
          label = "glassesStage",
      )

  val infinite = rememberInfiniteTransition(label = "irisSceneMotion")
  val floatPhase by
      infinite.animateFloat(
          initialValue = 0f,
          targetValue = (2f * PI).toFloat(),
          animationSpec =
              infiniteRepeatable(
                  animation = tween(durationMillis = 3200, easing = FastOutSlowInEasing),
                  repeatMode = RepeatMode.Restart,
              ),
          label = "floatPhase",
      )
  val pulseAlpha by
      infinite.animateFloat(
          initialValue = 0.35f,
          targetValue = 0.95f,
          animationSpec =
              infiniteRepeatable(
                  animation = tween(durationMillis = 1200),
                  repeatMode = RepeatMode.Reverse,
              ),
          label = "ledPulse",
      )

  val statusLabel =
      when {
        previewOverride != null -> "Preview: ${previewOverride!!.label}"
        !state.masterEnabled -> "Glasses Stock Mode"
        state.liveActive -> if (state.liveWithVideo) "Gemini Live · 1fps Video" else "Gemini Live Audio"
        state.glasses.streamState == StreamState.STREAMING -> "Camera Streaming"
        state.audio.isSpeaking -> "Speaking in Glasses"
        state.audio.isListening -> "Listening via Mic"
        liveStage == GlassesVisualStage.WEARING -> "Wearing · Ready"
        liveStage == GlassesVisualStage.REMOVED_FLOATING -> "Outside Case · Ready"
        else -> "Docked in Case · Standby"
      }

  val statusColor =
      when {
        state.liveActive || state.glasses.streamState == StreamState.STREAMING -> Color(0xFFFB7185)
        activeStage == GlassesVisualStage.WEARING -> Color(0xFF34D399)
        activeStage == GlassesVisualStage.REMOVED_FLOATING -> Color(0xFF38BDF8)
        else -> Color(0xFFFBBF24)
      }

  Card(
      colors = CardDefaults.cardColors(containerColor = Color(0xFF070A10)),
      border = BorderStroke(1.dp, Color(0xFF182232)),
      shape = RoundedCornerShape(18.dp),
  ) {
    Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
      ) {
        Column {
          Text("Ray-Ban Meta Live Stage", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
          Text(statusLabel, style = MaterialTheme.typography.bodySmall, color = statusColor)
        }
        Box(
            modifier =
                Modifier.clip(RoundedCornerShape(999.dp))
                    .background(statusColor.copy(alpha = 0.14f))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
          Text(
              text = if (previewOverride != null) "PREVIEW" else "LIVE",
              style = MaterialTheme.typography.labelSmall,
              color = statusColor,
              fontWeight = FontWeight.Bold,
          )
        }
      }

      val isCameraActive =
          state.glasses.streamState == StreamState.STREAMING ||
              state.liveWithVideo ||
              state.isSending
      val audioEnergy =
          maxOf(state.audio.micLevel, state.glasses.pcmRmsLevel, if (state.audio.isSpeaking) 0.65f else 0f)

      Canvas(
          modifier =
              Modifier.fillMaxWidth()
                  .height(210.dp)
                  .clip(RoundedCornerShape(14.dp))
                  .background(
                      Brush.radialGradient(
                          colors = listOf(Color(0xFF0F1A2B), Color(0xFF05070C)),
                      ),
                  ),
      ) {
        val w = size.width
        val h = size.height
        val cx = w / 2f

        // Smooth stage weights
        val wearWeight = (stageProgress - 1f).coerceIn(0f, 1f)
        val caseOpen = stageProgress.coerceIn(0f, 1f)
        val caseVisibility = (1.35f - stageProgress).coerceIn(0f, 1f)

        // Subtle ambient aura behind glasses/head
        drawCircle(
            brush =
                Brush.radialGradient(
                    colors = listOf(statusColor.copy(alpha = 0.16f + audioEnergy * 0.14f), Color.Transparent),
                    center = Offset(cx, h * 0.48f),
                    radius = w * 0.42f,
                ),
            radius = w * 0.42f,
            center = Offset(cx, h * 0.48f),
        )

        // 1) Mannequin Head (visible as stage approaches 2f)
        if (wearWeight > 0.02f) {
          drawMannequinHead(
              cx = cx,
              cy = h * 0.54f + (1f - wearWeight) * 28f,
              scale = w / 420f,
              alpha = wearWeight,
              voiceEnergy = audioEnergy,
              glowColor = statusColor,
          )
        }

        // 2) Charging Case Base & Back Lid (visible as stage approaches 0f)
        val caseCenterY = h * 0.72f + wearWeight * 34f
        if (caseVisibility > 0.02f) {
          drawChargingCaseBackAndCradle(
              cx = cx,
              cy = caseCenterY,
              scale = (w / 420f) * (0.95f + (1f - caseOpen) * 0.06f),
              lidOpenProgress = caseOpen,
              alpha = caseVisibility,
              chargingGlowAlpha = if (stageProgress < 0.4f) pulseAlpha else 0.25f,
          )
        }

        // 3) Flying / Folding / Fitting 3D Ray-Ban Meta Glasses
        // Flight trajectory across 0f (in case) -> 1f (floating above case) -> 2f (on mannequin nose)
        val flightArc =
            if (stageProgress <= 1f) {
              sin(stageProgress * PI.toFloat() * 0.5f)
            } else {
              1f + sin((stageProgress - 1f) * PI.toFloat()) * 0.34f
            }
        val bobOffset = sin(floatPhase) * (1f - wearWeight * 0.72f) * (if (stageProgress > 0.25f) 5.5f else 1f)
        val glassesY =
            lerp3(
                stageProgress,
                h * 0.69f, // tucked inside case cradle
                h * 0.41f, // floating mid-air
                h * 0.44f, // resting on mannequin nose bridge
            ) - (if (stageProgress in 1.02f..1.98f) flightArc * 16f else 0f) + bobOffset

        val glassesScale =
            lerp3(stageProgress, 0.56f, 1.08f, 0.88f) * (w / 420f)
        val templeFold = 1f - stageProgress.coerceIn(0f, 1f)
        val pitchOffset =
            if (stageProgress in 1.01f..1.99f) {
              -sin((stageProgress - 1f) * PI.toFloat()) * 7f
            } else {
              (1f - stageProgress.coerceIn(0f, 1f)) * 5f
            }

        // Floor/mannequin drop shadow underneath floating glasses
        if (stageProgress in 0.45f..1.75f) {
          drawOval(
              color = Color.Black.copy(alpha = 0.35f * (1f - wearWeight * 0.6f)),
              topLeft = Offset(cx - 72f * glassesScale, glassesY + 56f * glassesScale),
              size = Size(144f * glassesScale, 16f * glassesScale),
          )
        }

        drawRayBanMetaGlasses3D(
            cx = cx,
            cy = glassesY,
            scale = glassesScale,
            templeFold = templeFold,
            tiltDegrees = pitchOffset,
            wearDepth = wearWeight,
            cameraLedActive = isCameraActive,
            pulseAlpha = pulseAlpha,
            voiceEnergy = audioEnergy,
            alpha = if (stageProgress < 0.14f) 0.55f + (stageProgress / 0.14f) * 0.45f else 1f,
        )

        // 4) Front leather lip of case closing cleanly over docked glasses when stage < 0.45
        if (caseVisibility > 0.02f && stageProgress < 0.75f) {
          drawChargingCaseFrontLip(
              cx = cx,
              cy = caseCenterY,
              scale = (w / 420f) * (0.95f + (1f - caseOpen) * 0.06f),
              lidClosedFactor = 1f - caseOpen,
              alpha = caseVisibility,
              ledPulse = pulseAlpha,
          )
        }
      }

      Row(
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        FilterChip(
            selected = previewOverride == null,
            onClick = { previewOverride = null },
            label = { Text("Auto (Live)") },
        )
        GlassesVisualStage.entries.forEach { stage ->
          FilterChip(
              selected = previewOverride == stage,
              onClick = { previewOverride = stage },
              label = { Text(stage.label) },
          )
        }
      }
    }
  }
}

private fun lerp3(t: Float, a: Float, b: Float, c: Float): Float =
    if (t <= 1f) {
      val k = t.coerceIn(0f, 1f)
      a + (b - a) * k
    } else {
      val k = (t - 1f).coerceIn(0f, 1f)
      b + (c - b) * k
    }

private fun DrawScope.drawMannequinHead(
    cx: Float,
    cy: Float,
    scale: Float,
    alpha: Float,
    voiceEnergy: Float,
    glowColor: Color,
) {
  withTransform({
    translate(cx, cy)
    scale(scale, scale, pivot = Offset.Zero)
  }) {
    // Ears behind temple lines
    drawOval(
        color = Color(0xFF151E2E).copy(alpha = alpha),
        topLeft = Offset(-86f, -34f),
        size = Size(18f, 36f),
    )
    drawOval(
        color = Color(0xFF151E2E).copy(alpha = alpha),
        topLeft = Offset(68f, -34f),
        size = Size(18f, 36f),
    )

    // Sculpted mannequin head + neck
    val headPath =
        Path().apply {
          moveTo(0f, -104f)
          cubicTo(56f, -104f, 78f, -66f, 74f, -18f)
          cubicTo(71f, 22f, 52f, 52f, 32f, 64f)
          lineTo(28f, 92f)
          cubicTo(52f, 98f, 76f, 108f, 92f, 124f)
          lineTo(-92f, 124f)
          cubicTo(-76f, 108f, -52f, 98f, -28f, 92f)
          lineTo(-32f, 64f)
          cubicTo(-52f, 52f, -71f, 22f, -74f, -18f)
          cubicTo(-78f, -66f, -56f, -104f, 0f, -104f)
          close()
        }
    drawPath(
        path = headPath,
        brush =
            Brush.radialGradient(
                colors =
                    listOf(
                        Color(0xFF28354B).copy(alpha = alpha),
                        Color(0xFF131B28).copy(alpha = alpha),
                        Color(0xFF0A0E16).copy(alpha = alpha),
                    ),
                center = Offset(-12f, -44f),
                radius = 155f,
            ),
    )
    drawPath(
        path = headPath,
        color = Color(0xFF3B4D6B).copy(alpha = 0.55f * alpha),
        style = Stroke(width = 2f),
    )

    // Subtle sculpted nose bridge & mouth expression cue
    val nosePath =
        Path().apply {
          moveTo(0f, -26f)
          lineTo(-4f, 12f)
          quadraticTo(0f, 18f, 6f, 12f)
        }
    drawPath(
        path = nosePath,
        color = Color(0xFF475569).copy(alpha = 0.5f * alpha),
        style = Stroke(width = 2f, cap = StrokeCap.Round),
    )
    val mouthY = 34f
    drawLine(
        color = glowColor.copy(alpha = (0.3f + voiceEnergy * 0.55f) * alpha),
        start = Offset(-16f, mouthY),
        end = Offset(16f, mouthY),
        strokeWidth = 2.4f + voiceEnergy * 2.5f,
        cap = StrokeCap.Round,
    )
  }
}

private fun DrawScope.drawRayBanMetaGlasses3D(
    cx: Float,
    cy: Float,
    scale: Float,
    templeFold: Float,
    tiltDegrees: Float,
    wearDepth: Float,
    cameraLedActive: Boolean,
    pulseAlpha: Float,
    voiceEnergy: Float,
    alpha: Float,
) {
  withTransform({
    translate(cx, cy)
    scale(scale, scale, pivot = Offset.Zero)
    rotate(tiltDegrees, pivot = Offset.Zero)
  }) {
    // 3D perspective arms / temples (sweep backward when open, fold inward when docked)
    val openFactor = 1f - templeFold
    val armEndXLeft = -78f * (1f - templeFold * 0.72f)
    val armEndXRight = 78f * (1f - templeFold * 0.72f)
    val armEndY = -12f - openFactor * (14f + wearDepth * 6f) + templeFold * 20f

    if (openFactor > 0.08f) {
      drawLine(
          color = Color(0xFF1E293B).copy(alpha = alpha * openFactor),
          start = Offset(-84f, -16f),
          end = Offset(armEndXLeft, armEndY),
          strokeWidth = 8.5f,
          cap = StrokeCap.Round,
      )
      drawLine(
          color = Color(0xFF1E293B).copy(alpha = alpha * openFactor),
          start = Offset(84f, -16f),
          end = Offset(armEndXRight, armEndY),
          strokeWidth = 8.5f,
          cap = StrokeCap.Round,
      )
    }

    // Main Wayfarer Frame Outer Shell (3D dark obsidian gradient + specular rim)
    val framePath =
        Path().apply {
          moveTo(-92f, -26f)
          quadraticTo(-92f, -34f, -76f, -34f)
          lineTo(-22f, -32f)
          quadraticTo(-11f, -30f, -8f, -22f)
          lineTo(8f, -22f)
          quadraticTo(11f, -30f, 22f, -32f)
          lineTo(76f, -34f)
          quadraticTo(92f, -34f, 92f, -26f)
          lineTo(87f, 12f)
          cubicTo(82f, 34f, 58f, 38f, 32f, 36f)
          cubicTo(14f, 34f, 11f, 8f, 8f, -4f)
          lineTo(-8f, -4f)
          cubicTo(-11f, 8f, -14f, 34f, -32f, 36f)
          cubicTo(-58f, 38f, -82f, 34f, -87f, 12f)
          close()
        }

    drawPath(
        path = framePath,
        brush =
            Brush.verticalGradient(
                colors =
                    listOf(
                        Color(0xFF28313E).copy(alpha = alpha),
                        Color(0xFF0E131A).copy(alpha = alpha),
                    ),
            ),
    )
    drawPath(
        path = framePath,
        color = Color(0xFF475569).copy(alpha = 0.85f * alpha),
        style = Stroke(width = 2.4f, join = StrokeJoin.Round),
    )

    // Left & Right Polarized 3D Tinted Lenses
    drawLens(left = true, alpha = alpha)
    drawLens(left = false, alpha = alpha)

    // Meta Camera Lens Ring (top-left brow) & Status LED (top-right brow)
    drawCircle(
        color = Color(0xFF0F172A).copy(alpha = alpha),
        radius = 6.2f,
        center = Offset(-79f, -22f),
    )
    drawCircle(
        color = if (cameraLedActive) Color(0xFF38BDF8) else Color(0xFF64748B),
        radius = 3.2f,
        center = Offset(-79f, -22f),
        alpha = alpha,
    )
    if (cameraLedActive) {
      drawCircle(
          color = Color(0xFF38BDF8).copy(alpha = pulseAlpha * 0.65f * alpha),
          radius = 11f,
          center = Offset(-79f, -22f),
          style = Stroke(width = 2f),
      )
    }

    // Opposite brow capture / privacy LED
    drawCircle(
        color =
            if (cameraLedActive) Color(0xFFFB7185).copy(alpha = pulseAlpha * alpha)
            else Color(0xFF38BDF8).copy(alpha = 0.65f * alpha),
        radius = 2.8f,
        center = Offset(79f, -22f),
    )

    // Acoustic temple wave arcs when microphone/speaker is active
    if (voiceEnergy > 0.08f) {
      val waveAlpha = (0.3f + voiceEnergy * 0.6f) * alpha
      drawArc(
          color = Color(0xFF34D399).copy(alpha = waveAlpha),
          startAngle = 140f,
          sweepAngle = 80f,
          useCenter = false,
          topLeft = Offset(-112f, -30f),
          size = Size(22f, 34f),
          style = Stroke(width = 2.5f, cap = StrokeCap.Round),
      )
      drawArc(
          color = Color(0xFF34D399).copy(alpha = waveAlpha),
          startAngle = -40f,
          sweepAngle = 80f,
          useCenter = false,
          topLeft = Offset(90f, -30f),
          size = Size(22f, 34f),
          style = Stroke(width = 2.5f, cap = StrokeCap.Round),
      )
    }
  }
}

private fun DrawScope.drawLens(left: Boolean, alpha: Float) {
  val sign = if (left) -1f else 1f
  val innerX = 14f * sign
  val outerX = 76f * sign
  val midX = (innerX + outerX) / 2f
  val lensPath =
      Path().apply {
        moveTo(innerX, -20f)
        lineTo(outerX, -24f)
        lineTo(73f * sign, 11f)
        quadraticTo(midX, 31f, 18f * sign, 24f)
        close()
      }
  drawPath(
      path = lensPath,
      brush =
          Brush.linearGradient(
              colors =
                  listOf(
                      Color(0xFF0A2239).copy(alpha = 0.88f * alpha),
                      Color(0xFF050B14).copy(alpha = 0.94f * alpha),
                  ),
              start = Offset(midX - 24f, -24f),
              end = Offset(midX + 24f, 30f),
          ),
  )
  // Specular cyan lens glint
  drawLine(
      color = Color(0xFF7DD3FC).copy(alpha = 0.34f * alpha),
      start = Offset(midX - 16f, -14f),
      end = Offset(midX + 6f, 14f),
      strokeWidth = 4.5f,
      cap = StrokeCap.Round,
  )
}

private fun DrawScope.drawChargingCaseBackAndCradle(
    cx: Float,
    cy: Float,
    scale: Float,
    lidOpenProgress: Float,
    alpha: Float,
    chargingGlowAlpha: Float,
) {
  withTransform({
    translate(cx, cy)
    scale(scale, scale, pivot = Offset.Zero)
  }) {
    // Ground shadow
    drawOval(
        color = Color.Black.copy(alpha = 0.45f * alpha),
        topLeft = Offset(-110f, 34f),
        size = Size(220f, 20f),
    )

    // Swinging leather top lid (folds upward in 3D when lidOpenProgress -> 1)
    val lidHeight = 38f * (0.45f + lidOpenProgress * 0.55f)
    val lidOffsetY = -lidOpenProgress * 32f
    drawRoundRect(
        brush =
            Brush.verticalGradient(
                colors =
                    listOf(
                        Color(0xFF2B211B).copy(alpha = alpha),
                        Color(0xFF1B1410).copy(alpha = alpha),
                    ),
            ),
        topLeft = Offset(-98f, -34f + lidOffsetY),
        size = Size(196f, lidHeight),
        cornerRadius = CornerRadius(24f, 24f),
    )

    // Felt interior recess where glasses sit
    drawRoundRect(
        color = Color(0xFF0B0E14).copy(alpha = alpha),
        topLeft = Offset(-94f, -14f),
        size = Size(188f, 48f),
        cornerRadius = CornerRadius(20f, 20f),
    )
    drawRoundRect(
        color = Color(0xFF3E2E24).copy(alpha = 0.7f * alpha),
        topLeft = Offset(-98f, -14f),
        size = Size(196f, 52f),
        cornerRadius = CornerRadius(22f, 22f),
        style = Stroke(width = 2.5f),
    )

    // Subtle charging pin glow inside cradle
    drawCircle(
        color = Color(0xFFF59E0B).copy(alpha = chargingGlowAlpha * 0.45f * alpha),
        radius = 8f,
        center = Offset(0f, 10f),
    )
  }
}

private fun DrawScope.drawChargingCaseFrontLip(
    cx: Float,
    cy: Float,
    scale: Float,
    lidClosedFactor: Float,
    alpha: Float,
    ledPulse: Float,
) {
  withTransform({
    translate(cx, cy)
    scale(scale, scale, pivot = Offset.Zero)
  }) {
    // Front leather shell covering the bottom half / full shell when closed
    val topY = -30f * lidClosedFactor + (1f - lidClosedFactor) * 4f
    val shellH = 44f + lidClosedFactor * 26f
    drawRoundRect(
        brush =
            Brush.verticalGradient(
                colors =
                    listOf(
                        Color(0xFF33261F).copy(alpha = alpha * (0.4f + lidClosedFactor * 0.6f)),
                        Color(0xFF1A130F).copy(alpha = alpha),
                    ),
            ),
        topLeft = Offset(-99f, topY),
        size = Size(198f, shellH),
        cornerRadius = CornerRadius(22f, 22f),
    )
    drawRoundRect(
        color = Color(0xFF574438).copy(alpha = 0.65f * alpha),
        topLeft = Offset(-99f, topY),
        size = Size(198f, shellH),
        cornerRadius = CornerRadius(22f, 22f),
        style = Stroke(width = 2f),
    )
    // Charging case front status LED (amber pulse)
    drawCircle(
        color = Color(0xFFFBBF24).copy(alpha = ledPulse * alpha),
        radius = 3.8f,
        center = Offset(0f, topY + shellH * 0.48f),
    )
  }
}
