package com.apex.app

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Single-use affirmative data transfer decision. Missing, denied, expired and revoked scopes fail closed. */
internal class OneFrameConsent {
    private enum class State { PENDING, APPROVED, REJECTED, CONSUMED }
    private var state = State.PENDING
    private val latch = CountDownLatch(1)
    @Synchronized fun pending(): Boolean = state == State.PENDING
    @Synchronized fun decide(approved: Boolean) {
        if (state != State.PENDING) return
        state = if (approved) State.APPROVED else State.REJECTED
        latch.countDown()
    }
    fun awaitTick() { latch.await(100, TimeUnit.MILLISECONDS) }
    @Synchronized fun consume(scopeActive: Boolean): Boolean {
        val result = state == State.APPROVED && scopeActive
        state = State.CONSUMED
        latch.countDown()
        return result
    }
}
