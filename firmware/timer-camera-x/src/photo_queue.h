#pragma once

#include <Arduino.h>
#include <vector>

struct QueuedPhoto {
    String path;      // e.g. /q/000042_1797391200.jpg
    String filename;  // e.g. 000042_1797391200.jpg
    uint32_t seq;
    uint32_t epochSec;  // 0 if RTC was unsynced at capture time
    size_t sizeBytes;
};

class PhotoQueue {
   public:
    static bool begin();
    static bool enqueue(const uint8_t* jpgData, size_t jpgLen, uint32_t seq, uint32_t epochSec, String& savedPath);
    static std::vector<QueuedPhoto> list();
    static size_t count();
    static bool remove(const String& path);
    static size_t freeBytes();
    static size_t totalBytes();
    static size_t usedBytes();
    static uint8_t usedPercent();
    static bool wouldEvict(size_t jpgLen);
    static bool isNearFull(size_t upcomingJpgLen = 0);
};
