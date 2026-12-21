#include "photo_queue.h"

#include <LittleFS.h>
#include <algorithm>

namespace {

constexpr const char* kQueueDir = "/q";
constexpr size_t kMinFreeHeadroom = 128 * 1024;    // Reserve 128KB headroom for LittleFS wear & temp files
constexpr size_t kNearFullFreeBytes = 300 * 1024;  // Trigger automatic BT flush before 1.1MB storage fills up
constexpr uint8_t kNearFullUsedPct = 72;

bool parsePhotoMeta(const String& name, uint32_t& seqOut, uint32_t& epochOut) {
    if (!name.endsWith(".jpg")) return false;
    int sep = name.indexOf('_');
    int dot = name.lastIndexOf('.');
    if (sep <= 0 || dot <= sep) return false;
    seqOut = (uint32_t)strtoul(name.substring(0, sep).c_str(), nullptr, 10);
    epochOut = (uint32_t)strtoul(name.substring(sep + 1, dot).c_str(), nullptr, 10);
    return seqOut > 0;
}

}  // namespace

bool PhotoQueue::begin() {
    if (!LittleFS.begin(true)) {
        return false;
    }
    if (!LittleFS.exists(kQueueDir)) {
        LittleFS.mkdir(kQueueDir);
    }
    return true;
}

size_t PhotoQueue::totalBytes() {
    return LittleFS.totalBytes();
}

size_t PhotoQueue::usedBytes() {
    return LittleFS.usedBytes();
}

size_t PhotoQueue::freeBytes() {
    size_t t = LittleFS.totalBytes();
    size_t u = LittleFS.usedBytes();
    return t > u ? (t - u) : 0;
}

uint8_t PhotoQueue::usedPercent() {
    size_t t = LittleFS.totalBytes();
    if (t == 0) return 0;
    size_t u = LittleFS.usedBytes();
    if (u >= t) return 100;
    return static_cast<uint8_t>((u * 100ULL) / t);
}

bool PhotoQueue::wouldEvict(size_t jpgLen) {
    return freeBytes() < (jpgLen + kMinFreeHeadroom);
}

bool PhotoQueue::isNearFull(size_t upcomingJpgLen) {
    if (wouldEvict(upcomingJpgLen)) return true;
    if (freeBytes() < kNearFullFreeBytes) return true;
    return usedPercent() >= kNearFullUsedPct;
}

std::vector<QueuedPhoto> PhotoQueue::list() {
    std::vector<QueuedPhoto> items;
    File dir = LittleFS.open(kQueueDir);
    if (!dir || !dir.isDirectory()) return items;

    File f = dir.openNextFile();
    while (f) {
        if (!f.isDirectory()) {
            String fullPath = String(f.path());
            String name = String(f.name());
            int slash = name.lastIndexOf('/');
            if (slash >= 0) name = name.substring(slash + 1);
            uint32_t seq = 0;
            uint32_t epoch = 0;
            if (parsePhotoMeta(name, seq, epoch)) {
                QueuedPhoto q;
                q.path = fullPath.startsWith("/") ? fullPath : (String(kQueueDir) + "/" + name);
                q.filename = name;
                q.seq = seq;
                q.epochSec = epoch;
                q.sizeBytes = f.size();
                items.push_back(q);
            }
        }
        f = dir.openNextFile();
    }
    dir.close();

    std::sort(items.begin(), items.end(), [](const QueuedPhoto& a, const QueuedPhoto& b) {
        return a.seq < b.seq;
    });
    return items;
}

size_t PhotoQueue::count() {
    return list().size();
}

bool PhotoQueue::remove(const String& path) {
    if (!LittleFS.exists(path)) return true;
    return LittleFS.remove(path);
}

bool PhotoQueue::enqueue(const uint8_t* jpgData, size_t jpgLen, uint32_t seq, uint32_t epochSec, String& savedPath) {
    if (!jpgData || jpgLen == 0) return false;

    // Ring-buffer eviction: free oldest photos until enough room exists.
    size_t required = jpgLen + kMinFreeHeadroom;
    if (freeBytes() < required) {
        auto items = list();
        for (const auto& old : items) {
            LittleFS.remove(old.path);
            if (freeBytes() >= required) break;
        }
    }

    char nameBuf[48];
    snprintf(nameBuf, sizeof(nameBuf), "%s/%06lu_%lu.jpg", kQueueDir, (unsigned long)seq, (unsigned long)epochSec);
    savedPath = String(nameBuf);

    File f = LittleFS.open(savedPath, "w");
    if (!f) return false;
    size_t written = f.write(jpgData, jpgLen);
    f.close();
    if (written != jpgLen) {
        LittleFS.remove(savedPath);
        return false;
    }
    return true;
}
