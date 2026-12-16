#include "frame_diff.h"

#include <LittleFS.h>
#include <esp_jpg_decode.h>

namespace {

constexpr const char* kLastFpPath = "/last_fp.bin";

struct DecodeCtx {
    const uint8_t* jpg;
    size_t len;
    uint16_t width;
    uint16_t height;
    uint32_t sum[FrameFingerprint::kSize];
    uint32_t cnt[FrameFingerprint::kSize];
};

size_t jpgReadCb(void* arg, size_t index, uint8_t* buf, size_t len) {
    auto* ctx = static_cast<DecodeCtx*>(arg);
    if (index >= ctx->len) return 0;
    size_t avail = ctx->len - index;
    size_t toCopy = len < avail ? len : avail;
    if (buf) {
        memcpy(buf, ctx->jpg + index, toCopy);
    }
    return toCopy;
}

bool jpgWriteCb(void* arg, uint16_t x, uint16_t y, uint16_t w, uint16_t h, uint8_t* data) {
    auto* ctx = static_cast<DecodeCtx*>(arg);
    if (!data) {
        // First metadata callback carries decoded image width & height.
        ctx->width = w;
        ctx->height = h;
        return true;
    }
    if (ctx->width == 0 || ctx->height == 0) return true;

    // Sample RGB888 block (3 bytes per pixel) into 16x12 buckets.
    const uint8_t* p = data;
    for (uint16_t dy = 0; dy < h; ++dy) {
        uint16_t py = y + dy;
        size_t row = (size_t)py * FrameFingerprint::kRows / ctx->height;
        if (row >= FrameFingerprint::kRows) row = FrameFingerprint::kRows - 1;
        size_t rowOffset = row * FrameFingerprint::kCols;

        for (uint16_t dx = 0; dx < w; ++dx) {
            uint16_t px = x + dx;
            uint8_t r = p[0];
            uint8_t g = p[1];
            uint8_t b = p[2];
            p += 3;

            // Fast Rec.601 integer luma approximation
            uint32_t luma = (77u * r + 150u * g + 29u * b) >> 8;
            size_t col = (size_t)px * FrameFingerprint::kCols / ctx->width;
            if (col >= FrameFingerprint::kCols) col = FrameFingerprint::kCols - 1;
            size_t idx = rowOffset + col;
            ctx->sum[idx] += luma;
            ctx->cnt[idx] += 1;
        }
    }
    return true;
}

}  // namespace

bool FrameDiff::computeFromJpeg(const uint8_t* jpgData, size_t jpgLen, FrameFingerprint& out) {
    memset(&out, 0, sizeof(out));
    if (!jpgData || jpgLen < 64) return false;

    DecodeCtx ctx;
    memset(&ctx, 0, sizeof(ctx));
    ctx.jpg = jpgData;
    ctx.len = jpgLen;

    esp_err_t err = esp_jpg_decode(jpgLen, JPG_SCALE_8X, jpgReadCb, jpgWriteCb, &ctx);
    if (err != ESP_OK || ctx.width == 0 || ctx.height == 0) {
        return false;
    }

    uint32_t totalLuma = 0;
    uint32_t validCells = 0;
    for (size_t i = 0; i < FrameFingerprint::kSize; ++i) {
        if (ctx.cnt[i] > 0) {
            uint8_t avg = (uint8_t)(ctx.sum[i] / ctx.cnt[i]);
            out.cells[i] = avg;
            totalLuma += avg;
            validCells++;
        } else {
            out.cells[i] = 0;
        }
    }
    if (validCells == 0) return false;
    out.meanLuma = (uint8_t)(totalLuma / validCells);
    out.valid = true;
    return true;
}

uint8_t FrameDiff::distance(const FrameFingerprint& a, const FrameFingerprint& b) {
    if (!a.valid || !b.valid) return 100;

    // Subtract per-frame mean brightness so mild auto-exposure drift doesn't trigger false diffs,
    // while still blending 30% of raw brightness delta to catch entering/leaving dark rooms.
    uint32_t sumNormDiff = 0;
    for (size_t i = 0; i < FrameFingerprint::kSize; ++i) {
        int va = (int)a.cells[i] - (int)a.meanLuma;
        int vb = (int)b.cells[i] - (int)b.meanLuma;
        int d = va - vb;
        if (d < 0) d = -d;
        sumNormDiff += (uint32_t)d;
    }
    int meanDelta = (int)a.meanLuma - (int)b.meanLuma;
    if (meanDelta < 0) meanDelta = -meanDelta;

    float avgCellDiff = (float)sumNormDiff / (float)FrameFingerprint::kSize;
    float combined = avgCellDiff + 0.30f * (float)meanDelta;
    float pct = (combined / 255.0f) * 100.0f;
    if (pct > 100.0f) pct = 100.0f;
    return (uint8_t)(pct + 0.5f);
}

bool FrameDiff::loadLast(FrameFingerprint& out) {
    memset(&out, 0, sizeof(out));
    if (!LittleFS.exists(kLastFpPath)) return false;
    File f = LittleFS.open(kLastFpPath, "r");
    if (!f) return false;
    size_t readBytes = f.read(reinterpret_cast<uint8_t*>(&out), sizeof(FrameFingerprint));
    f.close();
    if (readBytes != sizeof(FrameFingerprint)) {
        out.valid = false;
        return false;
    }
    return out.valid;
}

bool FrameDiff::saveLast(const FrameFingerprint& fp) {
    if (!fp.valid) return false;
    File f = LittleFS.open(kLastFpPath, "w");
    if (!f) return false;
    size_t written = f.write(reinterpret_cast<const uint8_t*>(&fp), sizeof(FrameFingerprint));
    f.close();
    return written == sizeof(FrameFingerprint);
}
