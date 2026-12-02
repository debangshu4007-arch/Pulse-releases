package com.deb.pulse.render

import org.junit.runner.notification.RunNotifier
import org.robolectric.RobolectricTestRunner

/**
 * Robolectric loads its native graphics runtime before any @Before/Assume runs, and that runtime has no linux-arm64
 * build. Without -Ppulse.render the render tests are reported as skipped here, before the sandbox is created, so a
 * normal test run on any host never touches native graphics.
 */
class RenderRunner(klass: Class<*>) : RobolectricTestRunner(klass) {
    override fun run(notifier: RunNotifier) {
        if (System.getProperty("pulse.render") == null) {
            fun ignore(d: org.junit.runner.Description) { if (d.isTest) notifier.fireTestIgnored(d) else d.children.forEach { ignore(it) } }
            ignore(description); return
        }
        super.run(notifier)
    }
}
