package com.lladlam.melox.ui.messages

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class PrivateMessageDraftTest {
    @Test fun successfulSendClearsOnlyTheUnchangedDraft() {
        val sent = PrivateMessageDraft("  hello  ")
        assertEquals("", sent.afterSuccessfulSend(sent).text)
        assertEquals("", sent.edited(sent.text).afterSuccessfulSend(sent).text)
    }

    @Test fun nextDraftKeepsWhitespaceAndEditsWhileSending() {
        val sent = PrivateMessageDraft("hello")
        val next = sent.edited("  next message  ")
        assertSame(next, next.afterSuccessfulSend(sent))
        assertEquals("  next message  ", next.text)
    }

    @Test fun clearingAndRetypingTheSameMessageIsANewDraft() {
        val sent = PrivateMessageDraft("hello")
        val retyped = sent.edited("").edited("hello")
        assertEquals("hello", retyped.afterSuccessfulSend(sent).text)
    }

    @Test fun whitespaceOnlyEditIsNotLostByTrimmingTheOutgoingText() {
        val sent = PrivateMessageDraft("hello")
        val edited = sent.edited(" hello ")
        assertEquals(" hello ", edited.afterSuccessfulSend(sent).text)
    }
}
