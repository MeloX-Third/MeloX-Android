package com.lladlam.melox.ui.messages

// Each edit has its own identity: retyping a sent message is still a new draft.
internal class PrivateMessageDraft(val text: String = "") {
    fun edited(value: String): PrivateMessageDraft =
        if (value == text) this else PrivateMessageDraft(value)

    fun afterSuccessfulSend(sent: PrivateMessageDraft): PrivateMessageDraft =
        if (this === sent) PrivateMessageDraft() else this
}
