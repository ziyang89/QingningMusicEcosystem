package com.qingning.eco.client

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class CastStopTest {

    @Test
    fun stop_success_within_timeout_reports_stopped() = runBlocking {
        val out = stopCastWithTimeout(500L) { delay(10L) }
        assertEquals(CastStopOutcome.Stopped, out)
    }

    @Test
    fun stop_error_reports_failed() = runBlocking {
        val out = stopCastWithTimeout(500L) { throw RuntimeException("network down") }
        assertEquals(CastStopOutcome.Failed, out)
    }

    @Test
    fun stop_slower_than_timeout_reports_timeout_not_failure() = runBlocking {
        val out = stopCastWithTimeout(60L) { delay(5_000L) }
        assertEquals(CastStopOutcome.Timeout, out)
    }
}
