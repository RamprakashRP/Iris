package com.ramprakash.iris.diagnostics

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Thread-safe rotating on-device diagnostics logger (Module 5 M5.3). Keeps the newest 150 lines
 * in memory for instant UI viewing and rotates up to two 256 KB files under `filesDir/logs/`.
 */
object IrisDiagnostics {
  private const val TAG = "IrisDiag"
  private const val MAX_MEM_LINES = 150
  private const val MAX_FILE_BYTES = 256 * 1024L

  private val lock = Any()
  private val dateFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
  private val memoryLines = ArrayDeque<String>(MAX_MEM_LINES)
  private val _lines = MutableStateFlow<List<String>>(emptyList())
  val lines: StateFlow<List<String>> = _lines.asStateFlow()

  private var activeFile: File? = null
  private var backupFile: File? = null

  fun init(context: Context) {
    synchronized(lock) {
      if (activeFile != null) return
      val dir = File(context.applicationContext.filesDir, "logs").apply { mkdirs() }
      activeFile = File(dir, "iris.log")
      backupFile = File(dir, "iris.log.1")
      loadTailFromDisk()
    }
    log("Runtime", "Diagnostics initialized")
  }

  fun log(tag: String, message: String) {
    Log.d("$TAG/$tag", message)
    val stamp = synchronized(lock) { dateFormat.format(Date()) }
    val line = "$stamp [$tag] $message"
    synchronized(lock) {
      if (memoryLines.size >= MAX_MEM_LINES) {
        memoryLines.removeFirst()
      }
      memoryLines.addLast(line)
      _lines.value = memoryLines.toList()
      appendToDiskLocked(line)
    }
  }

  fun exportFullLog(): String {
    synchronized(lock) {
      val sb = StringBuilder()
      backupFile?.takeIf { it.exists() }?.let {
        runCatching { sb.append(it.readText()).append("\n") }
      }
      activeFile?.takeIf { it.exists() }?.let {
        runCatching { sb.append(it.readText()) }
      }
      if (sb.isEmpty()) {
        return memoryLines.joinToString("\n")
      }
      return sb.toString()
    }
  }

  fun clear() {
    synchronized(lock) {
      memoryLines.clear()
      _lines.value = emptyList()
      runCatching { activeFile?.writeText("") }
      runCatching { backupFile?.delete() }
    }
  }

  private fun appendToDiskLocked(line: String) {
    val file = activeFile ?: return
    runCatching {
      if (file.exists() && file.length() >= MAX_FILE_BYTES) {
        val bak = backupFile
        if (bak != null) {
          bak.delete()
          file.renameTo(bak)
        }
      }
      file.appendText(line + "\n")
    }
  }

  private fun loadTailFromDisk() {
    val file = activeFile ?: return
    if (!file.exists()) return
    runCatching {
      val recent = file.readLines().takeLast(MAX_MEM_LINES)
      memoryLines.clear()
      memoryLines.addAll(recent)
      _lines.value = memoryLines.toList()
    }
  }
}
