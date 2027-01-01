package com.apex.app

import org.junit.Assert.assertEquals
import org.junit.Test

class MessageActions703Test {
    @Test fun sharedTextIsTrimmedAndBounded() {
        assertEquals("merhaba",messageShareText("  merhaba \n"))
        assertEquals(MESSAGE_SHARE_LIMIT,messageShareText("a".repeat(MESSAGE_SHARE_LIMIT+50)).length)
    }
}
