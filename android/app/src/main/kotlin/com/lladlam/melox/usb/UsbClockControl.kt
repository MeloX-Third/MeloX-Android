package com.lladlam.melox.usb

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** UAC2 clock frequency: four-byte little-endian CUR, never UAC1 endpoint SET_CUR. */
internal fun UsbClock.configure(rate: Int, transfer: (Int, Int, ByteArray) -> Int): Boolean {
    val index = (id shl 8) or control
    fun read(): Int? {
        val bytes = ByteArray(4)
        if (transfer(0xa1, index, bytes) != 4) return null
        return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).int
    }
    val current = read() ?: return false
    if (current == rate) return true
    if (!writable) return false
    val bytes = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(rate).array()
    return transfer(0x21, index, bytes) == 4 && read() == rate
}
