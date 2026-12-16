package com.ramprakash.iris.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import com.meta.wearable.dat.core.types.ChargingState
import com.meta.wearable.dat.core.types.DonState
import com.meta.wearable.dat.core.types.HingeState
import com.ramprakash.iris.runtime.IrisUiState
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class GlassesVisualStage(val targetValue: Float, val label: String) {
  IN_CASE(0f, "In Case"),
  REMOVED_FLOATING(1f, "Removed"),
  WEARING(2f, "Wearing"),
}

private data class Vec3(val x: Float, val y: Float, val z: Float)

private data class ProjectedPt(val offset: Offset, val z: Float)

private fun rotate3D(p: Vec3, yawDeg: Float, pitchDeg: Float, rollDeg: Float = 0f): Vec3 {
  val yr = yawDeg * (PI.toFloat() / 180f)
  val pr = pitchDeg * (PI.toFloat() / 180f)
  val rr = rollDeg * (PI.toFloat() / 180f)

  // Rotate around Y (yaw)
  val x1 = p.x * cos(yr) + p.z * sin(yr)
  val z1 = -p.x * sin(yr) + p.z * cos(yr)
  val y1 = p.y

  // Rotate around X (pitch)
  val y2 = y1 * cos(pr) - z1 * sin(pr)
  val z2 = y1 * sin(pr) + z1 * cos(pr)

  // Rotate around Z (roll)
  val x3 = x1 * cos(rr) - y2 * sin(rr)
  val y3 = x1 * sin(rr) + y2 * cos(rr)
  return Vec3(x3, y3, z2)
}

private fun project3D(
    p: Vec3,
    cx: Float,
    cy: Float,
    scale: Float,
    focal: Float = 420f,
): ProjectedPt {
  val denom = (focal - p.z).coerceAtLeast(80f)
  val k = (focal / denom) * scale
  return ProjectedPt(Offset(cx + p.x * k, cy + p.y * k), p.z)
}

/**
 * Interactive 3D-projected Ray-Ban Meta visualizer (Module 6 M6.4) driven automatically by live
 * Meta DAT sensors (`DonState`, `HingeState`, `ChargingState`) and Bluetooth audio routing.
 * Executes a reversible 360-degree spin + simultaneous hinged temple fold when moving between
 * Removed (1f) and Charging Case (0f), and docks onto a sharp 3/4 anime-editorial portrait when Worn (2f).
 */
@Composable
fun GlassesSceneCard(state: IrisUiState) {
  var showDemoControls by remember { mutableStateOf(false) }
  var demoOverride by remember { mutableStateOf<GlassesVisualStage?>(null) }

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

  // Smooth timed tween so 360-degree rotation + temple folding reads clearly in both directions.
  val stageProgress by
      animateFloatAsState(
          targetValue = activeStage.targetValue,
          animationSpec = tween(durationMillis = 1250, easing = FastOutSlowInEasing),
          label = "glasses3dStage",
      )

  val infinite = rememberInfiniteTransition(label = "irisStageMotion")
  val hoverOrbit by
      infinite.animateFloat(
          initialValue = 0f,
          targetValue = (2f * PI).toFloat(),
          animationSpec =
              infiniteRepeatable(
                  animation = tween(durationMillis = 4800, easing = LinearEasing),
                  repeatMode = RepeatMode.Restart,
              ),
          label = "hoverOrbit",
      )
  val pulseAlpha by
      infinite.animateFloat(
          initialValue = 0.35f,
          targetValue = 0.95f,
          animationSpec =
              infiniteRepeatable(
                  animation = tween(durationMillis = 1100),
                  repeatMode = RepeatMode.Reverse,
              ),
          label = "ledPulse",
      )

  val batLabel = if (g.batteryPercent in 0..100) " · ${g.batteryPercent}%" else ""
  val statusLabel =
      when {
        demoOverride != null -> "Demo: ${demoOverride!!.label}"
        !state.masterEnabled -> "Stock Mode"
        state.liveActive -> if (state.liveWithVideo) "Gemini Live · 1fps Video$batLabel" else "Gemini Live Audio$batLabel"
        g.streamState == StreamState.STREAMING -> "Glasses Camera Streaming$batLabel"
        state.audio.isSpeaking -> "Speaking via Glasses$batLabel"
        state.audio.isListening -> "Listening on Mic$batLabel"
        liveStage == GlassesVisualStage.WEARING -> "Wearing · Active$batLabel"
        liveStage == GlassesVisualStage.REMOVED_FLOATING -> "Out of Case · Ready$batLabel"
        else -> "In Charging Case · Standby$batLabel"
      }

  val statusColor =
      when {
        state.liveActive || g.streamState == StreamState.STREAMING -> Color(0xFFFB7185)
        activeStage == GlassesVisualStage.WEARING -> Color(0xFF34D399)
        activeStage == GlassesVisualStage.REMOVED_FLOATING -> Color(0xFF38BDF8)
        else -> Color(0xFFFBBF24)
      }

  Card(
      colors = CardDefaults.cardColors(containerColor = Color(0xFF06090F)),
      border = BorderStroke(1.dp, Color(0xFF192232)),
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
          Text(statusLabel, style = MaterialTheme.typography.bodySmall, color = statusColor)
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
                  Modifier.clip(RoundedCornerShape(999.dp))
                      .background(Color(0xFF131B29))
                      .clickable {
                        showDemoControls = !showDemoControls
                        if (!showDemoControls) demoOverride = null
                      }
                      .padding(horizontal = 10.dp, vertical = 4.dp),
          ) {
            Text(
                text = if (showDemoControls) "Hide Demo" else "Demo",
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFF94A3B8),
            )
          }
        }
      }

      val isCameraActive =
          g.streamState == StreamState.STREAMING || state.liveWithVideo || state.isSending
      val audioEnergy =
          maxOf(state.audio.micLevel, g.pcmRmsLevel, if (state.audio.isSpeaking) 0.65f else 0f)

      Canvas(
          modifier =
              Modifier.fillMaxWidth()
                  .height(225.dp)
                  .clip(RoundedCornerShape(14.dp))
                  .background(
                      Brush.radialGradient(
                          colors = listOf(Color(0xFF101C30), Color(0xFF04060A)),
                      ),
                  ),
      ) {
        val w = size.width
        val h = size.height
        val cx = w * 0.5f

        val wearWeight = (stageProgress - 1f).coerceIn(0f, 1f)
        val caseProgress = stageProgress.coerceIn(0f, 1f) // 0=in case, 1=out of case
        val caseVisibility = (1.28f - stageProgress).coerceIn(0f, 1f)

        // Atmospheric rim halo
        drawCircle(
            brush =
                Brush.radialGradient(
                    colors = listOf(statusColor.copy(alpha = 0.15f + audioEnergy * 0.14f), Color.Transparent),
                    center = Offset(cx, h * 0.46f),
                    radius = w * 0.44f,
                ),
            radius = w * 0.44f,
            center = Offset(cx, h * 0.46f),
        )

        // 1) Sharp Anime-Editorial 3/4 Human Bust (visible during Wearing stage)
        if (wearWeight > 0.02f) {
          drawAnimeEditorialBust(
              cx = cx + 10f * (w / 420f),
              cy = h * 0.56f + (1f - wearWeight) * 26f,
              scale = w / 420f,
              alpha = wearWeight,
              voiceEnergy = audioEnergy,
              accentColor = statusColor,
          )
        }

        // 2) Sculpted 3D Leather Charging Case (back & interior)
        val caseY = h * 0.74f + wearWeight * 40f
        if (caseVisibility > 0.02f) {
          drawMetaChargingCaseBack(
              cx = cx,
              cy = caseY,
              scale = (w / 420f) * (0.98f + (1f - caseProgress) * 0.04f),
              lidOpen = caseProgress,
              alpha = caseVisibility,
              ledPulse = pulseAlpha,
          )
        }

        // 3) True 3D-Projected Ray-Ban Meta Wayfarers:
        //    - Between 0f <-> 1f: full 360-deg Y rotation + simultaneous temple hinge folding (0 -> 88 deg)
        //    - At 1f (Removed): gentle showcase 3/4 turn displaying front + sculpted side temples
        //    - Between 1f -> 2f: curved aerial flight landing cleanly onto the 3/4 anime portrait nose/ear
        val foldFraction =
            if (stageProgress <= 1f) {
              1f - ((stageProgress - 0.1f) / 0.72f).coerceIn(0f, 1f)
            } else {
              0f
            }

        val spinYaw =
            if (stageProgress < 0.99f) {
              // Full 360-degree turn across the 0f <-> 1f dock/undock transition
              (1f - caseProgress) * 360f - 22f
            } else if (wearWeight < 0.98f) {
              val hoverSway = sin(hoverOrbit) * 14f * (1f - wearWeight)
              -22f + hoverSway
            } else {
              -22f
            }

        val pitchDeg =
            if (stageProgress <= 1f) {
              -8f + (1f - caseProgress) * 16f
            } else {
              -8f + sin((stageProgress - 1f) * PI.toFloat()) * -10f + wearWeight * 4f
            }

        val floatBob =
            if (stageProgress in 0.25f..1.85f) {
              sin(hoverOrbit * 1.5f) * 4.5f * (1f - wearWeight * 0.7f)
            } else {
              0f
            }

        val flightArcLift =
            if (stageProgress in 1.01f..1.99f) {
              sin((stageProgress - 1f) * PI.toFloat()) * 20f
            } else {
              0f
            }

        val gx =
            cx +
                if (wearWeight > 0f) (-2f * wearWeight * (w / 420f)) else 0f
        val gy =
            lerp3Stage(
                stageProgress,
                h * 0.70f, // docked inside case
                h * 0.39f, // hovering mid-air above case
                h * 0.45f, // resting cleanly on nose bridge of 3/4 portrait
            ) - flightArcLift + floatBob

        val gScale = lerp3Stage(stageProgress, 0.56f, 1.02f, 0.80f) * (w / 420f)

        // Drop shadow when hovering
        if (stageProgress in 0.4f..1.75f) {
          drawOval(
              color = Color.Black.copy(alpha = 0.36f * (1f - wearWeight * 0.65f)),
              topLeft = Offset(gx - 68f * gScale, gy + 56f * gScale),
              size = Size(136f * gScale, 14f * gScale),
          )
        }

        drawTrue3DRayBanMeta(
            cx = gx,
            cy = gy,
            scale = gScale,
            yawDeg = spinYaw,
            pitchDeg = pitchDeg,
            foldFraction = foldFraction,
            cameraActive = isCameraActive,
            pulseAlpha = pulseAlpha,
            voiceEnergy = audioEnergy,
            alpha = if (stageProgress < 0.14f) 0.45f + (stageProgress / 0.14f) * 0.55f else 1f,
        )

        // 4) Front shell of Charging Case closing over docked glasses
        if (caseVisibility > 0.02f && stageProgress < 0.78f) {
          drawMetaChargingCaseFront(
              cx = cx,
              cy = caseY,
              scale = (w / 420f) * (0.98f + (1f - caseProgress) * 0.04f),
              closedFactor = 1f - caseProgress,
              alpha = caseVisibility,
              ledPulse = pulseAlpha,
          )
        }
      }

      AnimatedVisibility(visible = showDemoControls) {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          FilterChip(
              selected = demoOverride == null,
              onClick = { demoOverride = null },
              label = { Text("Auto (Live)") },
          )
          GlassesVisualStage.entries.forEach { stage ->
            FilterChip(
                selected = demoOverride == stage,
                onClick = { demoOverride = stage },
                label = { Text(stage.label) },
            )
          }
        }
      }
    }
  }
}

private fun lerp3Stage(t: Float, a: Float, b: Float, c: Float): Float =
    if (t <= 1f) {
      val k = t.coerceIn(0f, 1f)
      a + (b - a) * k
    } else {
      val k = (t - 1f).coerceIn(0f, 1f)
      b + (c - b) * k
    }

/**
 * Crisp 3/4 Anime / Cyber-Editorial bust portrait aligned with the `-22 deg` camera yaw so
 * glasses rest naturally along the nose bridge & left ear temple.
 */
private fun DrawScope.drawAnimeEditorialBust(
    cx: Float,
    cy: Float,
    scale: Float,
    alpha: Float,
    voiceEnergy: Float,
    accentColor: Color,
) {
  withTransform({
    translate(cx, cy)
    scale(scale, scale, pivot = Offset.Zero)
  }) {
    // Neck & collar contour
    val neckPath =
        Path().apply {
          moveTo(-16f, 44f)
          lineTo(-14f, 82f)
          cubicTo(-38f, 90f, -68f, 102f, -86f, 118f)
          lineTo(74f, 118f)
          cubicTo(58f, 102f, 36f, 92f, 22f, 84f)
          lineTo(24f, 36f)
          close()
        }
    drawPath(
        path = neckPath,
        brush =
            Brush.verticalGradient(
                colors =
                    listOf(
                        Color(0xFF192233).copy(alpha = alpha),
                        Color(0xFF0A0F18).copy(alpha = alpha),
                    ),
            ),
    )

    // Back hair lock behind ear
    val earPath =
        Path().apply {
          moveTo(46f, -28f)
          cubicTo(60f, -32f, 64f, -8f, 52f, 8f)
          quadraticTo(45f, 12f, 42f, -4f)
          close()
        }
    drawPath(earPath, color = Color(0xFF1D283A).copy(alpha = alpha))

    // Angular 3/4 anime face & sharp jawline pointing slightly left (-22 deg yaw)
    val facePath =
        Path().apply {
          moveTo(-56f, -54f) // left brow corner
          cubicTo(-58f, -20f, -54f, 10f, -40f, 32f) // left cheek taper
          lineTo(-16f, 52f) // sharp pointed anime chin
          lineTo(28f, 38f) // crisp right jawline toward ear
          cubicTo(48f, 16f, 54f, -26f, 46f, -62f)
          cubicTo(24f, -96f, -34f, -94f, -56f, -54f)
          close()
        }
    drawPath(
        path = facePath,
        brush =
            Brush.linearGradient(
                colors =
                    listOf(
                        Color(0xFF28364C).copy(alpha = alpha),
                        Color(0xFF131B29).copy(alpha = alpha),
                    ),
                start = Offset(-46f, -50f),
                end = Offset(44f, 46f),
            ),
    )
    drawPath(
        path = facePath,
        color = Color(0xFF475569).copy(alpha = 0.65f * alpha),
        style = Stroke(width = 1.8f, join = StrokeJoin.Round),
    )

    // Sleek layered cyber-anime hair bangs & crown
    val hairPath =
        Path().apply {
          moveTo(-60f, -48f)
          cubicTo(-64f, -94f, -24f, -118f, 22f, -110f)
          cubicTo(62f, -102f, 70f, -52f, 58f, -14f)
          lineTo(48f, -32f)
          lineTo(36f, -56f)
          lineTo(24f, -42f)
          lineTo(8f, -62f)
          lineTo(-14f, -40f)
          lineTo(-32f, -58f)
          lineTo(-48f, -36f)
          close()
        }
    drawPath(
        path = hairPath,
        brush =
            Brush.verticalGradient(
                colors =
                    listOf(
                        Color(0xFF0E1626).copy(alpha = alpha),
                        Color(0xFF1A263D).copy(alpha = alpha),
                    ),
            ),
    )
    // Cyber rim highlight along bangs
    drawPath(
        path = hairPath,
        color = accentColor.copy(alpha = 0.42f * alpha),
        style = Stroke(width = 1.6f, join = StrokeJoin.Round),
    )

    // Sharp 3/4 nose shadow & subtle calm lip line
    val noseShadow =
        Path().apply {
          moveTo(-26f, -18f)
          lineTo(-32f, 8f)
          lineTo(-22f, 12f)
        }
    drawPath(
        path = noseShadow,
        color = Color(0xFF64748B).copy(alpha = 0.55f * alpha),
        style = Stroke(width = 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
    drawLine(
        color = accentColor.copy(alpha = (0.35f + voiceEnergy * 0.6f) * alpha),
        start = Offset(-28f, 27f),
        end = Offset(-10f, 28f),
        strokeWidth = 2f + voiceEnergy * 1.8f,
        cap = StrokeCap.Round,
    )
  }
}

/**
 * True 3D-projected Ray-Ban Meta Wayfarer renderer with depth-sorted front rim, sculpted
 * dual-rivet browline, camera/LED modules, and hinged folding side arms (temples).
 */
private fun DrawScope.drawTrue3DRayBanMeta(
    cx: Float,
    cy: Float,
    scale: Float,
    yawDeg: Float,
    pitchDeg: Float,
    foldFraction: Float,
    cameraActive: Boolean,
    pulseAlpha: Float,
    voiceEnergy: Float,
    alpha: Float,
) {
  fun xform(pt: Vec3): ProjectedPt = project3D(rotate3D(pt, yawDeg, pitchDeg), cx, cy, scale)

  // Hinged temple arm geometry rotated cleanly around hinge pivot in local glasses coordinates
  fun buildTemple(isLeft: Boolean): Pair<Float, () -> Unit> {
    val sign = if (isLeft) -1f else 1f
    val hinge = Vec3(86f * sign, -17f, -4f)
    // Stagger folded depth slightly so left & right arms fold naturally without z-fighting
    val foldMaxDeg = if (isLeft) 88f else 84f
    val theta = foldFraction * (foldMaxDeg * PI.toFloat() / 180f)
    val armDirX = -sign * sin(theta)
    val armDirZ = -cos(theta)
    val armLen = 108f

    fun armPt(along: Float, yOff: Float, thickOff: Float = 0f): Vec3 {
      val x = hinge.x + along * armDirX + thickOff * sign * cos(theta)
      val z = hinge.z + along * armDirZ - thickOff * sin(theta)
      return Vec3(x, hinge.y + yOff, z)
    }

    val p0Top = xform(armPt(0f, -8f))
    val p0Bot = xform(armPt(0f, 8f))
    val pMidTop = xform(armPt(armLen * 0.62f, -6f))
    val pMidBot = xform(armPt(armLen * 0.62f, 5f))
    val pTipTop = xform(armPt(armLen, 4f))
    val pTipBot = xform(armPt(armLen, 16f))
    val badgeCenter = xform(armPt(26f, 0f, 1.5f))
    val avgZ = (p0Top.z + pTipTop.z) * 0.5f

    return avgZ to {
      val armPath =
          Path().apply {
            moveTo(p0Top.offset.x, p0Top.offset.y)
            lineTo(pMidTop.offset.x, pMidTop.offset.y)
            quadraticTo(pTipTop.offset.x, pTipTop.offset.y, pTipBot.offset.x, pTipBot.offset.y)
            lineTo(pMidBot.offset.x, pMidBot.offset.y)
            lineTo(p0Bot.offset.x, p0Bot.offset.y)
            close()
          }
      drawPath(
          path = armPath,
          brush =
              Brush.verticalGradient(
                  colors =
                      listOf(
                          Color(0xFF283344).copy(alpha = alpha),
                          Color(0xFF101620).copy(alpha = alpha),
                      ),
              ),
      )
      drawPath(
          path = armPath,
          color = Color(0xFF64748B).copy(alpha = 0.72f * alpha),
          style = Stroke(width = 1.6f * scale.coerceAtLeast(0.7f), join = StrokeJoin.Round),
      )
      // Characteristic silver Meta hinge bar + touch temple cue
      drawCircle(
          color = Color(0xFFCBD5E1).copy(alpha = 0.85f * alpha),
          radius = 2.6f * scale,
          center = badgeCenter.offset,
      )
      if (voiceEnergy > 0.08f && foldFraction < 0.25f) {
        drawCircle(
            color = Color(0xFF34D399).copy(alpha = (0.28f + voiceEnergy * 0.5f) * alpha),
            radius = (7f + voiceEnergy * 6f) * scale,
            center = badgeCenter.offset,
            style = Stroke(width = 1.6f),
        )
      }
    }
  }

  // Front Wayfarer outer rim (z = +2) + thickness rim back (z = -4)
  val frontOuterPts =
      listOf(
              Vec3(-91f, -26f, 2f),
              Vec3(-76f, -33f, 2f),
              Vec3(-22f, -30f, 2f),
              Vec3(-9f, -21f, 2f),
              Vec3(9f, -21f, 2f),
              Vec3(22f, -30f, 2f),
              Vec3(76f, -33f, 2f),
              Vec3(91f, -26f, 2f),
              Vec3(85f, 11f, 2f),
              Vec3(62f, 33f, 2f),
              Vec3(26f, 32f, 2f),
              Vec3(10f, -1f, 2f),
              Vec3(-10f, -1f, 2f),
              Vec3(-26f, 32f, 2f),
              Vec3(-62f, 33f, 2f),
              Vec3(-85f, 11f, 2f),
          )
          .map(::xform)
  val frontAvgZ = frontOuterPts.map { it.z }.average().toFloat()

  val drawFrontFrame: () -> Unit = {
    val framePath =
        Path().apply {
          moveTo(frontOuterPts.first().offset.x, frontOuterPts.first().offset.y)
          for (i in 1 until frontOuterPts.size) {
            lineTo(frontOuterPts[i].offset.x, frontOuterPts[i].offset.y)
          }
          close()
        }
    drawPath(
        path = framePath,
        brush =
            Brush.linearGradient(
                colors =
                    listOf(
                        Color(0xFF2B3544).copy(alpha = alpha),
                        Color(0xFF0E141D).copy(alpha = alpha),
                    ),
            ),
    )
    drawPath(
        path = framePath,
        color = Color(0xFF64748B).copy(alpha = 0.85f * alpha),
        style = Stroke(width = 2.0f * scale.coerceAtLeast(0.75f), join = StrokeJoin.Round),
    )

    // Left & Right 3D lenses
    for (sign in listOf(-1f, 1f)) {
      val lensPts =
          listOf(
                  Vec3(16f * sign, -19f, 2.5f),
                  Vec3(75f * sign, -24f, 2.5f),
                  Vec3(71f * sign, 10f, 2.5f),
                  Vec3(55f * sign, 25f, 2.5f),
                  Vec3(29f * sign, 24f, 2.5f),
                  Vec3(16f * sign, 4f, 2.5f),
              )
              .map(::xform)
      val lp =
          Path().apply {
            moveTo(lensPts[0].offset.x, lensPts[0].offset.y)
            for (i in 1 until lensPts.size) lineTo(lensPts[i].offset.x, lensPts[i].offset.y)
            close()
          }
      drawPath(
          path = lp,
          brush =
              Brush.linearGradient(
                  colors =
                      listOf(
                          Color(0xFF09233A).copy(alpha = 0.9f * alpha),
                          Color(0xFF040A12).copy(alpha = 0.96f * alpha),
                      ),
              ),
      )
      val glintA = xform(Vec3(32f * sign, -14f, 3f)).offset
      val glintB = xform(Vec3(56f * sign, 14f, 3f)).offset
      drawLine(
          color = Color(0xFF7DD3FC).copy(alpha = 0.28f * alpha),
          start = glintA,
          end = glintB,
          strokeWidth = 3.2f * scale,
          cap = StrokeCap.Round,
      )
    }

    // Ray-Ban Meta Left Camera Lens Module + Right Privacy LED Module
    val camPos = xform(Vec3(-79f, -22f, 3.2f)).offset
    val ledPos = xform(Vec3(79f, -22f, 3.2f)).offset
    drawCircle(color = Color(0xFF94A3B8).copy(alpha = alpha), radius = 5.4f * scale, center = camPos)
    drawCircle(color = Color(0xFF090E16).copy(alpha = alpha), radius = 3.8f * scale, center = camPos)
    drawCircle(
        color = if (cameraActive) Color(0xFF38BDF8) else Color(0xFF1E3A5F),
        radius = 2.0f * scale,
        center = camPos,
        alpha = alpha,
    )
    if (cameraActive) {
      drawCircle(
          color = Color(0xFF38BDF8).copy(alpha = pulseAlpha * 0.7f * alpha),
          radius = 9.5f * scale,
          center = camPos,
          style = Stroke(width = 1.8f),
      )
    }

    drawCircle(color = Color(0xFF94A3B8).copy(alpha = alpha), radius = 4.2f * scale, center = ledPos)
    drawCircle(
        color =
            if (cameraActive) Color(0xFFFB7185).copy(alpha = pulseAlpha * alpha)
            else Color(0xFF38BDF8).copy(alpha = 0.65f * alpha),
        radius = 2.3f * scale,
        center = ledPos,
    )
  }

  val leftArm = buildTemple(isLeft = true)
  val rightArm = buildTemple(isLeft = false)

  // Depth-sort far -> near along camera Z axis (smaller Z is further in our focal - z projection)
  val drawList =
      listOf(
              leftArm.first to leftArm.second,
              rightArm.first to rightArm.second,
              frontAvgZ to drawFrontFrame,
          )
          .sortedBy { it.first }
  for ((_, drawer) in drawList) {
    drawer()
  }
}

private fun DrawScope.drawMetaChargingCaseBack(
    cx: Float,
    cy: Float,
    scale: Float,
    lidOpen: Float,
    alpha: Float,
    ledPulse: Float,
) {
  withTransform({
    translate(cx, cy)
    scale(scale, scale, pivot = Offset.Zero)
  }) {
    drawOval(
        color = Color.Black.copy(alpha = 0.48f * alpha),
        topLeft = Offset(-112f, 34f),
        size = Size(224f, 20f),
    )

    // Upper hinged leather lid opening upward
    val lidH = 42f * (0.5f + lidOpen * 0.5f)
    val lidTop = -36f - lidOpen * 32f
    drawRoundRect(
        brush =
            Brush.verticalGradient(
                colors = listOf(Color(0xFF382820).copy(alpha = alpha), Color(0xFF1C1410).copy(alpha = alpha)),
            ),
        topLeft = Offset(-100f, lidTop),
        size = Size(200f, lidH),
        cornerRadius = CornerRadius(24f, 24f),
    )

    // Interior recessed dark cradle
    drawRoundRect(
        color = Color(0xFF0A0D13).copy(alpha = alpha),
        topLeft = Offset(-94f, -12f),
        size = Size(188f, 46f),
        cornerRadius = CornerRadius(20f, 20f),
    )
    drawCircle(
        color = Color(0xFFF59E0B).copy(alpha = ledPulse * 0.35f * alpha),
        radius = 9f,
        center = Offset(0f, 10f),
    )
  }
}

private fun DrawScope.drawMetaChargingCaseFront(
    cx: Float,
    cy: Float,
    scale: Float,
    closedFactor: Float,
    alpha: Float,
    ledPulse: Float,
) {
  withTransform({
    translate(cx, cy)
    scale(scale, scale, pivot = Offset.Zero)
  }) {
    val topY = -30f * closedFactor + (1f - closedFactor) * 4f
    val shellH = 44f + closedFactor * 26f
    drawRoundRect(
        brush =
            Brush.verticalGradient(
                colors =
                    listOf(
                        Color(0xFF3B2B22).copy(alpha = alpha * (0.42f + closedFactor * 0.58f)),
                        Color(0xFF1A120E).copy(alpha = alpha),
                    ),
            ),
        topLeft = Offset(-101f, topY),
        size = Size(202f, shellH),
        cornerRadius = CornerRadius(22f, 22f),
    )
    drawRoundRect(
        color = Color(0xFF6B5344).copy(alpha = 0.65f * alpha),
        topLeft = Offset(-101f, topY),
        size = Size(202f, shellH),
        cornerRadius = CornerRadius(22f, 22f),
        style = Stroke(width = 1.8f),
    )
    // Pill clasp LED indicator on Ray-Ban Meta charging case
    drawCircle(
        color = Color(0xFFFBBF24).copy(alpha = ledPulse * alpha),
        radius = 3.8f,
        center = Offset(0f, topY + shellH * 0.48f),
    )
  }
}
