package com.deb.pulse.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Pure-JVM tests for the LiveSocket connection/session state machine. */
class LiveSessionMachineTest {

    private val start = SessionSnapshot()

    @Test fun startsIdleWithNoHandle() {
        assertEquals(SessionState.Idle, start.state)
        assertNull(start.resumptionHandle)
    }

    @Test fun happyPathConnectToReady() {
        var s = LiveSessionMachine.reduce(start, SessionEvent.Connect)
        assertEquals(SessionState.Connecting, s.state)
        s = LiveSessionMachine.reduce(s, SessionEvent.Opened)
        assertEquals(SessionState.SettingUp, s.state)
        s = LiveSessionMachine.reduce(s, SessionEvent.SetupComplete)
        assertEquals(SessionState.Ready, s.state)
    }

    @Test fun openedIsIgnoredUnlessConnectingOrReconnecting() {
        assertEquals(SessionState.Idle, LiveSessionMachine.reduce(start, SessionEvent.Opened).state)
    }

    @Test fun setupCompleteIsIgnoredBeforeSetup() {
        assertEquals(SessionState.Idle, LiveSessionMachine.reduce(start, SessionEvent.SetupComplete).state)
    }

    @Test fun resumptionHandleCapturedOnlyWhenResumable() {
        var s = LiveSessionMachine.reduce(start, SessionEvent.Resumption("h-1", true))
        assertEquals("h-1", s.resumptionHandle)
        s = LiveSessionMachine.reduce(s, SessionEvent.Resumption("", false))
        assertEquals("h-1", s.resumptionHandle) // keep the previous handle when not resumable
        s = LiveSessionMachine.reduce(s, SessionEvent.Resumption("h-2", true))
        assertEquals("h-2", s.resumptionHandle)
    }

    @Test fun goAwayThenQuietReconnectResumesWithHandle() {
        var s = LiveSessionMachine.reduce(start, SessionEvent.Connect)
        s = LiveSessionMachine.reduce(s, SessionEvent.Opened)
        s = LiveSessionMachine.reduce(s, SessionEvent.SetupComplete) // Ready
        s = LiveSessionMachine.reduce(s, SessionEvent.Resumption("h-9", true))

        s = LiveSessionMachine.reduce(s, SessionEvent.GoAway)
        assertEquals(SessionState.Reconnecting, s.state)
        assertEquals("h-9", s.resumptionHandle) // handle is carried into the reconnect

        // The expected go-away close must not overwrite Reconnecting (LiveSocket reopens via Connect).
        s = LiveSessionMachine.reduce(s, SessionEvent.Closed)
        assertEquals(SessionState.Reconnecting, s.state)

        s = LiveSessionMachine.reduce(s, SessionEvent.Connect)
        assertEquals(SessionState.Connecting, s.state)
        assertEquals("h-9", s.resumptionHandle)
        s = LiveSessionMachine.reduce(s, SessionEvent.Opened)
        assertEquals(SessionState.SettingUp, s.state)
    }

    @Test fun failureIsTerminalWithReason() {
        val s = LiveSessionMachine.reduce(start, SessionEvent.Failure("no connection"))
        assertEquals(SessionState.Failed("no connection"), s.state)
    }

    @Test fun closedWithoutGoAwayEnds() {
        assertEquals(SessionState.Ended, LiveSessionMachine.reduce(start, SessionEvent.Closed).state)
    }

    @Test fun userEndIsTerminal() {
        assertEquals(SessionState.Ended, LiveSessionMachine.reduce(start, SessionEvent.End).state)
    }

    @Test fun pauseFromListeningAndResumeReturnsToListening() {
        var s = LiveSessionMachine.reduce(start, SessionEvent.Connect)
        s = LiveSessionMachine.reduce(s, SessionEvent.Opened)
        s = LiveSessionMachine.reduce(s, SessionEvent.SetupComplete)
        s = LiveSessionMachine.reduce(s, SessionEvent.StartListening)
        s = LiveSessionMachine.reduce(s, SessionEvent.Pause)
        assertEquals(SessionState.Paused, s.state)
        s = LiveSessionMachine.reduce(s, SessionEvent.Resume)
        assertEquals(SessionState.Listening, s.state)
    }

    @Test fun pauseIsIgnoredWhileConnecting() {
        val s = LiveSessionMachine.reduce(start, SessionEvent.Connect)
        assertEquals(SessionState.Connecting, LiveSessionMachine.reduce(s, SessionEvent.Pause).state)
    }

    @Test fun setupCompleteDoesNotUnpauseASession() {
        var s = LiveSessionMachine.reduce(start, SessionEvent.Connect)
        s = LiveSessionMachine.reduce(s, SessionEvent.Opened)
        s = LiveSessionMachine.reduce(s, SessionEvent.SetupComplete)
        s = LiveSessionMachine.reduce(s, SessionEvent.StartListening)
        s = LiveSessionMachine.reduce(s, SessionEvent.Pause)
        assertEquals(SessionState.Paused, LiveSessionMachine.reduce(s, SessionEvent.StartListening).state)
    }

    @Test fun resetReturnsToIdleSoRetryWorks() {
        var s = LiveSessionMachine.reduce(start, SessionEvent.Failure("boom"))
        s = LiveSessionMachine.reduce(s, SessionEvent.Reset)
        assertEquals(SessionState.Idle, s.state)
        s = LiveSessionMachine.reduce(s, SessionEvent.Connect)
        assertEquals(SessionState.Connecting, s.state)
    }

    // ---- Phase 2: key / permission gating, listening ⇄ speaking, ending -------------------------------

    @Test fun requireKeyAndPermissionGate() {
        assertEquals(SessionState.NeedsKey, LiveSessionMachine.reduce(start, SessionEvent.RequireKey).state)
        assertEquals(SessionState.NeedsPermission, LiveSessionMachine.reduce(start, SessionEvent.RequirePermission).state)
    }

    @Test fun permissionGrantedMovesToConnecting() {
        val s = LiveSessionMachine.reduce(start, SessionEvent.RequirePermission)
        assertEquals(SessionState.Connecting, LiveSessionMachine.reduce(s, SessionEvent.PermissionGranted).state)
    }

    @Test fun permissionDeniedIsAReasonedFailure() {
        val s = LiveSessionMachine.reduce(start, SessionEvent.RequirePermission)
        assertEquals(SessionState.Failed("Microphone permission denied"),
            LiveSessionMachine.reduce(s, SessionEvent.PermissionDenied).state)
    }

    @Test fun listeningSpeakingLoop() {
        var s = LiveSessionMachine.reduce(start, SessionEvent.Connect)
        s = LiveSessionMachine.reduce(s, SessionEvent.Opened)
        s = LiveSessionMachine.reduce(s, SessionEvent.SetupComplete) // Ready
        s = LiveSessionMachine.reduce(s, SessionEvent.StartListening)
        assertEquals(SessionState.Listening, s.state)
        s = LiveSessionMachine.reduce(s, SessionEvent.ModelAudio)
        assertEquals(SessionState.Speaking, s.state)
        s = LiveSessionMachine.reduce(s, SessionEvent.TurnEnd) // interrupted / turnComplete
        assertEquals(SessionState.Listening, s.state)
        s = LiveSessionMachine.reduce(s, SessionEvent.ModelAudio)
        assertEquals(SessionState.Speaking, s.state)
        s = LiveSessionMachine.reduce(s, SessionEvent.TurnEnd)
        assertEquals(SessionState.Listening, s.state)
    }

    @Test fun modelAudioIsIgnoredWhileGating() {
        val s = LiveSessionMachine.reduce(start, SessionEvent.RequireKey)
        assertEquals(SessionState.NeedsKey, LiveSessionMachine.reduce(s, SessionEvent.ModelAudio).state)
    }

    @Test fun endSessionMovesToEnding() {
        assertEquals(SessionState.Ending, LiveSessionMachine.reduce(start, SessionEvent.EndSession).state)
    }

    @Test fun fullPhase2PathFromPermissionToEnding() {
        var s = LiveSessionMachine.reduce(start, SessionEvent.RequirePermission)
        s = LiveSessionMachine.reduce(s, SessionEvent.PermissionGranted)
        assertEquals(SessionState.Connecting, s.state)
        s = LiveSessionMachine.reduce(s, SessionEvent.Opened)
        s = LiveSessionMachine.reduce(s, SessionEvent.SetupComplete)
        s = LiveSessionMachine.reduce(s, SessionEvent.StartListening)
        assertEquals(SessionState.Listening, s.state)
        s = LiveSessionMachine.reduce(s, SessionEvent.ModelAudio)
        s = LiveSessionMachine.reduce(s, SessionEvent.TurnEnd)
        assertEquals(SessionState.Listening, s.state)
        s = LiveSessionMachine.reduce(s, SessionEvent.EndSession)
        assertEquals(SessionState.Ending, s.state)
    }
}
