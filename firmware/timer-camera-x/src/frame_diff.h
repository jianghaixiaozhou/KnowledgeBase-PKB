#pragma once

#include <Arduino.h>
#include <stddef.h>
#include <stdint.h>

struct FrameFingerprint {
    static constexpr size_t kCols = 16;
    static constexpr size_t kRows = 12;
    static constexpr size_t kSize = kCols * kRows;  // 192 bytes

    uint8_t cells[kSize];
    uint8_t meanLuma;
    bool valid;
};

class FrameDiff {
   public:
    // Decode JPEG at 1/8 scale into a 16x12 luminance fingerprint (no full RGB buffer needed).
    static bool computeFromJpeg(const uint8_t* jpgData, size_t jpgLen, FrameFingerprint& out);

    // Exposure-normalized mean absolute difference (0..100 scale) between two fingerprints.
    static uint8_t distance(const FrameFingerprint& a, const FrameFingerprint& b);

    // Persist/load last saved capture fingerprint across 2uA RTC power-off cycles.
    static bool loadLast(FrameFingerprint& out);
    static bool saveLast(const FrameFingerprint& fp);
};
