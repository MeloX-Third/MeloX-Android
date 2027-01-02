// Exercise the same packet scheduler and ring used in the Android JNI library.
#include "../../main/cpp/usb_audio.cpp"
#include <cassert>
#include <cstdio>

static void testSchedule(int rate, int period, int frameSize) {
    Stream stream(STDIN_FILENO, 1, rate, 1024, period, frameSize);
    Transfer transfer(stream.maximum * stream.packets, stream.packets);
    int frames = 0;
    for (int batch = 0; batch < 125; ++batch) {
        stream.fill(transfer);
        for (int i = 0; i < stream.packets; ++i) {
            const auto length = transfer.urb->iso_frame_desc[i].length;
            assert(length <= 1024 && length % frameSize == 0);
            frames += length / frameSize;
        }
    }
    assert(frames == rate);
    assert(stream.fractional == 0);
}

int main() {
    Stream async(STDIN_FILENO, 1, 48000, 196, 1000, 4);
    const unsigned char fs[] = {0,0,12};
    const unsigned char hs[] = {0,0,6,0};
    const unsigned char bad[] = {255,255,255,255};
    assert(async.acceptFeedback(fs, 3));
    assert(!async.acceptFeedback(bad, 4));
    assert(!async.acceptFeedback(fs, 2));
    async.busFrames = 8000;
    assert(async.acceptFeedback(hs, 4));
    assert(async.rateQ16 == 48000LL * 65536);
    const unsigned char drift[] = {64,0,6,0};
    assert(async.acceptFeedback(drift, 4));
    Transfer batch(async.maximum * async.packets, async.packets);
    int total = 0;
    for (int i = 0; i < 125; ++i) {
        async.fill(batch);
        for (int j = 0; j < async.packets; ++j) {
            assert(batch.urb->iso_frame_desc[j].length <= 196);
            total += batch.urb->iso_frame_desc[j].length / 4;
        }
    }
    assert(total == 48007);
    async.maximum = 192;
    assert(!async.acceptFeedback(drift, 4));
    for (int period : {1000, 2000, 4000, 8000}) {
        for (int frame : {4, 6, 8}) {
            testSchedule(44100, period, frame);
            testSchedule(48000, period, frame);
        }
    }
    auto stream = std::make_shared<Stream>(STDIN_FILENO, 1, 48000, 192, 1000, 4);
    registry.emplace(123, stream);
    stream->ring[0] = 1; stream->ring[1] = 2; stream->ring[2] = 3; stream->ring[3] = 4;
    stream->count = 4;
    Transfer transfer(stream->maximum * stream->packets, stream->packets);
    Java_com_lladlam_melox_usb_UsbAudioNative_setPaused(nullptr, nullptr, 123, true);
    stream->fill(transfer);
    assert(stream->count == 4 && transfer.bytes[0] == 0);
    Java_com_lladlam_melox_usb_UsbAudioNative_setPaused(nullptr, nullptr, 123, false);
    stream->fill(transfer);
    assert(stream->count == 0 && transfer.bytes[0] == 1 && transfer.bytes[3] == 4);
    stream->count = 4;
    Java_com_lladlam_melox_usb_UsbAudioNative_flush(nullptr, nullptr, 123);
    assert(stream->count == 0 && stream->read == 0);
    Java_com_lladlam_melox_usb_UsbAudioNative_stop(nullptr, nullptr, 123);
    assert(Java_com_lladlam_melox_usb_UsbAudioNative_open(nullptr, nullptr, -1, 1, 48000, 24, 1000, 4, 0, 0, 1000) == 0);
    std::puts("USB packet scheduler and pause/seek tests passed");
}
