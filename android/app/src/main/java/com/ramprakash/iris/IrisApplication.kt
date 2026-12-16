package com.ramprakash.iris

import android.app.Application
import com.ramprakash.iris.diagnostics.IrisDiagnostics
import com.ramprakash.iris.runtime.IrisRuntime

/**
 * Application entry point owning the process-wide [IrisRuntime] so glasses, voice, and WebSocket
 * connections outlive MainActivity when swiped from Recents (Module 5 M5.5).
 */
class IrisApplication : Application() {
  lateinit var runtime: IrisRuntime
    private set

  override fun onCreate() {
    super.onCreate()
    IrisDiagnostics.init(this)
    runtime = IrisRuntime(this)
  }
}
