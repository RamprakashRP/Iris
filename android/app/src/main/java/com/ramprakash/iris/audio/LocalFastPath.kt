package com.ramprakash.iris.audio

import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import android.provider.AlarmClock
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

sealed interface FastPathResult {
  data object Interrupt : FastPathResult

  data class LocalReply(val text: String) : FastPathResult
}

/**
 * Deterministic on-device command router (Module 3 M3.1) that handles trivial device intents in
 * ~1ms using zero LLM tokens.
 */
object LocalFastPath {
  private val STOP_PHRASES =
      setOf("stop", "cancel", "quiet", "be quiet", "shut up", "stop talking", "never mind", "nevermind")

  private val REPEAT_PHRASES =
      setOf("repeat", "repeat that", "say that again", "what did you say", "come again", "pardon")

  private val TIME_PHRASES =
      setOf(
          "what time is it",
          "what is the time",
          "whats the time",
          "what's the time",
          "tell me the time",
          "current time",
          "time is it",
      )

  private val DATE_PHRASES =
      setOf(
          "what date is it",
          "whats the date",
          "what's the date",
          "whats today's date",
          "what's today's date",
          "what is todays date",
          "what is today's date",
          "what day is it",
          "what day is today",
      )

  private val BATTERY_PHRASES =
      setOf(
          "battery",
          "battery status",
          "phone battery",
          "check battery",
          "check the battery",
          "check my battery",
          "what's my battery",
          "whats my battery",
          "what is my battery",
          "how much battery",
          "battery level",
          "battery percentage",
      )

  private val TIMER_REGEX =
      Regex("""^(?:please\s+)?(?:set|start)\s+(?:a\s+)?timer\s+(?:for\s+)?(.+)$""")

  private val ALARM_REGEX =
      Regex("""^(?:please\s+)?(?:set|create)\s+(?:an?\s+)?alarm\s+(?:for\s+)?(\d{1,2})(?::(\d{2}))?\s*(am|pm|a\.m\.|p\.m\.)?$""")

  fun tryHandle(
      context: Context,
      rawTranscript: String,
      lastAssistantReply: String?,
      forceVision: Boolean,
  ): FastPathResult? {
    if (forceVision) return null
    val normalized =
        rawTranscript
            .lowercase(Locale.US)
            .replace(Regex("""[?.!,;]+$"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
    if (normalized.isEmpty()) return null

    if (normalized in STOP_PHRASES) {
      return FastPathResult.Interrupt
    }

    if (normalized in REPEAT_PHRASES) {
      val text =
          lastAssistantReply?.takeIf { it.isNotBlank() }
              ?: "I haven't said anything to repeat yet."
      return FastPathResult.LocalReply(text)
    }

    if (normalized in TIME_PHRASES) {
      val formatted = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())
      return FastPathResult.LocalReply("It's $formatted.")
    }

    if (normalized in DATE_PHRASES) {
      val formatted = SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.getDefault()).format(Date())
      return FastPathResult.LocalReply("Today is $formatted.")
    }

    if (normalized in BATTERY_PHRASES) {
      val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
      val pct = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
      val charging = bm?.isCharging == true
      if (pct in 0..100) {
        val status = if (charging) " and charging" else ""
        return FastPathResult.LocalReply("Your phone battery is at $pct percent$status.")
      }
      return FastPathResult.LocalReply("I couldn't read your battery level.")
    }

    TIMER_REGEX.matchEntire(normalized)?.let { match ->
      val durationExpr = match.groupValues[1]
      val totalSeconds = parseDurationSeconds(durationExpr)
      if (totalSeconds > 0) {
        val launched =
            runCatching {
                  val intent =
                      Intent(AlarmClock.ACTION_SET_TIMER).apply {
                        putExtra(AlarmClock.EXTRA_LENGTH, totalSeconds)
                        putExtra(AlarmClock.EXTRA_MESSAGE, "Iris Timer")
                        putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                      }
                  context.startActivity(intent)
                  true
                }
                .getOrDefault(false)
        if (launched) {
          return FastPathResult.LocalReply("Started a timer for ${formatDuration(totalSeconds)}.")
        }
      }
    }

    ALARM_REGEX.matchEntire(normalized)?.let { match ->
      var hour = match.groupValues[1].toIntOrNull() ?: -1
      val minute = match.groupValues[2].toIntOrNull() ?: 0
      val meridiem = match.groupValues[3].replace(".", "")
      if (hour in 0..23 && minute in 0..59) {
        if (meridiem == "pm" && hour in 1..11) hour += 12
        if (meridiem == "am" && hour == 12) hour = 0
        val launched =
            runCatching {
                  val intent =
                      Intent(AlarmClock.ACTION_SET_ALARM).apply {
                        putExtra(AlarmClock.EXTRA_HOUR, hour)
                        putExtra(AlarmClock.EXTRA_MINUTES, minute)
                        putExtra(AlarmClock.EXTRA_MESSAGE, "Iris Alarm")
                        putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                      }
                  context.startActivity(intent)
                  true
                }
                .getOrDefault(false)
        if (launched) {
          val displayHour = if (hour % 12 == 0) 12 else hour % 12
          val amPm = if (hour < 12) "AM" else "PM"
          val minStr = minute.toString().padStart(2, '0')
          return FastPathResult.LocalReply("Set an alarm for $displayHour:$minStr $amPm.")
        }
      }
    }

    return null
  }

  private fun parseDurationSeconds(expr: String): Int {
    var total = 0
    val pattern = Regex("""(\d+)\s*(hours?|hrs?|hr|minutes?|mins?|min|seconds?|secs?|sec)""")
    for (m in pattern.findAll(expr)) {
      val amount = m.groupValues[1].toIntOrNull() ?: continue
      val unit = m.groupValues[2]
      total +=
          when {
            unit.startsWith("h") -> amount * 3600
            unit.startsWith("m") -> amount * 60
            else -> amount
          }
    }
    return total
  }

  private fun formatDuration(totalSeconds: Int): String {
    val h = totalSeconds / 3600
    val m = (totalSeconds % 3600) / 60
    val s = totalSeconds % 60
    val parts = buildList {
      if (h > 0) add("$h ${if (h == 1) "hour" else "hours"}")
      if (m > 0) add("$m ${if (m == 1) "minute" else "minutes"}")
      if (s > 0) add("$s ${if (s == 1) "second" else "seconds"}")
    }
    return parts.joinToString(" and ")
  }
}
