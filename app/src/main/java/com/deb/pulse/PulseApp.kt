package com.deb.pulse

import android.app.Application
import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/**
 * v0.8.1: catches any uncaught exception, writes the stack trace to filesDir/last-crash.txt and then lets the system
 * handle it as before. On the next launch [MainActivity] shows "Pulse crashed last time" (with Copy report) before
 * loading anything else. A crash inside the 3D body also turns the live 3D body off for good (baked figure instead).
 */
class PulseApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        // v1.1: a paired chest strap follows live workouts (ble/HrmManager); no-op until one is paired.
        runCatching { com.deb.pulse.ble.HrmManager.init(this) }
    }
}

object CrashLog {
    const val FILE = "last-crash.txt"
    fun file(ctx: Context) = File(ctx.filesDir, FILE)

    fun install(ctx: Context) {
        val app = ctx.applicationContext
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        if (prev is Handler) return
        Thread.setDefaultUncaughtExceptionHandler(Handler(app, prev))
    }

    private class Handler(val app: Context, val prev: Thread.UncaughtExceptionHandler?) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(t: Thread, e: Throwable) {
            runCatching { write(app, t, e) }
            if (prev != null) prev.uncaughtException(t, e) else { android.os.Process.killProcess(android.os.Process.myPid()); System.exit(10) }
        }
    }

    fun report(ctx: Context, t: Thread, e: Throwable): String {
        val sw = StringWriter(); e.printStackTrace(PrintWriter(sw))
        val v = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).let { "${it.versionName} (${if (Build.VERSION.SDK_INT >= 28) it.longVersionCode else 0})" } }.getOrDefault("?")
        return buildString {
            append("Pulse ").append(v).append('\n')
            append("Time: ").append(java.time.ZonedDateTime.now()).append('\n')
            append("Device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append(" · Android ").append(Build.VERSION.RELEASE)
                .append(" (API ").append(Build.VERSION.SDK_INT).append(") · ").append(Build.FINGERPRINT).append('\n')
            append("Thread: ").append(t.name).append("\n\n")
            append(sw.toString())
        }
    }

    fun write(ctx: Context, t: Thread, e: Throwable) {
        val text = report(ctx, t, e)
        file(ctx).writeText(text)
        if (text.contains("filament", ignoreCase = true) || text.contains("sceneview", ignoreCase = true) || text.contains("ui.body.BodyGl"))
            com.deb.pulse.ui.body.BodyAssets.markBroken(ctx)
    }

    fun read(ctx: Context): String? = runCatching { file(ctx).takeIf { it.exists() }?.readText() }.getOrNull()
    fun clear(ctx: Context) { runCatching { file(ctx).delete() } }
}
