package com.nuvio.tv.livetv.startup

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class StartupWindowTest {
    @Test fun olderActivityCannotReleaseNewLaunch() = runTest {
        val gate = StartupWindow()
        val old = Any()
        val current = Any()
        gate.begin(old)
        gate.begin(current)
        val waiting = async(start = CoroutineStart.UNDISPATCHED) { gate.awaitReveal(3_000) }
        gate.finish(old)
        testScheduler.runCurrent()
        check(!waiting.isCompleted)
        gate.finish(current)
        testScheduler.runCurrent()
        check(waiting.isCompleted)
    }

    @Test fun boundedWithoutAWindowCallback() = runTest {
        val gate = StartupWindow()
        gate.awaitReveal(5_000)
        check(testScheduler.currentTime == 0L)
        gate.begin(Any())
        gate.awaitReveal(750)
        check(testScheduler.currentTime == 750L)
    }
}
