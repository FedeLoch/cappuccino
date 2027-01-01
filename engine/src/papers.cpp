#include "papers.h"

#include <algorithm>
#include <array>
#include <cmath>
#include <future>

namespace cappuccino {
namespace {

uint32_t tiledHash(int cx, int cy, int cells, uint32_t seed) {
    uint32_t h = static_cast<uint32_t>((cx % cells + cells) % cells) * 374761393u +
                 static_cast<uint32_t>((cy % cells + cells) % cells) * 668265263u + seed * 2246822519u;
    h = (h ^ (h >> 13)) * 1274126177u;
    return h ^ (h >> 16);
}

// Smooth noise around 0.5 that repeats every [cells] cells. It slopes a different way at each
// corner, so no grid shows through.
float latticeNoise(float px, float py, int cells, uint32_t seed) {
    static constexpr float kSlopes[8][2] = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {0.7071f, 0.7071f}, {-0.7071f, 0.7071f}, {0.7071f, -0.7071f}, {-0.7071f, -0.7071f}};
    const int cx = static_cast<int>(std::floor(px)), cy = static_cast<int>(std::floor(py));
    const float dx = px - cx, dy = py - cy;
    const auto corner = [&](int ox, int oy) {
        const float* slope = kSlopes[tiledHash(cx + ox, cy + oy, cells, seed) & 7u];
        return slope[0] * (dx - ox) + slope[1] * (dy - oy);
    };
    const float tx = dx * dx * dx * (dx * (dx * 6.0f - 15.0f) + 10.0f);
    const float ty = dy * dy * dy * (dy * (dy * 6.0f - 15.0f) + 10.0f);
    const float top = corner(0, 0) + (corner(1, 0) - corner(0, 0)) * tx;
    const float bottom = corner(0, 1) + (corner(1, 1) - corner(0, 1)) * tx;
    return 0.5f + (top + (bottom - top) * ty) * 0.8f;
}

// The same, with [cells] of them across the paper.
float tiledNoise(float x, float y, int cells, uint32_t seed) { return latticeNoise(x * cells, y * cells, cells, seed); }

// Rounded bumps of uneven size, one in each cell, highest in their middle.
float tiledBumps(float x, float y, int cells, uint32_t seed) {
    const float px = x * cells, py = y * cells;
    const int cx = static_cast<int>(std::floor(px)), cy = static_cast<int>(std::floor(py));
    float nearest = 4.0f;
    for (int oy = -1; oy <= 1; ++oy) {
        for (int ox = -1; ox <= 1; ++ox) {
            const uint32_t h = tiledHash(cx + ox, cy + oy, cells, seed);
            const float dx = cx + ox + (h & 0xFFu) / 255.0f - px;
            const float dy = cy + oy + ((h >> 8) & 0xFFu) / 255.0f - py;
            nearest = std::min(nearest, dx * dx + dy * dy);
        }
    }
    return 1.0f - std::min(nearest, 1.0f);
}

// Dabs of paint laid roughly one way, each with the streaks its bristles left, running into the
// ones beside it.
float tiledDabs(float x, float y, int cells, uint32_t seed) {
    const float px = x * cells, py = y * cells;
    const int cx = static_cast<int>(std::floor(px)), cy = static_cast<int>(std::floor(py));
    float sum = 0.0f, total = 0.0f;
    for (int oy = -1; oy <= 1; ++oy) {
        for (int ox = -1; ox <= 1; ++ox) {
            const uint32_t h = tiledHash(cx + ox, cy + oy, cells, seed);
            const float dx = px - (cx + ox + (h & 0xFFu) / 255.0f), dy = py - (cy + oy + ((h >> 8) & 0xFFu) / 255.0f);
            const float angle = ((h >> 16) & 0xFFu) / 255.0f * 0.9f - 0.45f;
            const float u = dx * std::cos(angle) + dy * std::sin(angle), v = dy * std::cos(angle) - dx * std::sin(angle);
            const float weight = std::exp(-(u * u * 3.0f + v * v * 12.0f));
            if (weight < 0.002f) continue;
            const float shift = static_cast<float>(h & 0x3FFu);
            const float streaks = latticeNoise(u * 1.3f + shift, v * 15.0f + shift, 4096, seed + 1) * 0.65f +
                                  latticeNoise(u * 3.0f + shift, v * 34.0f + shift, 4096, seed + 2) * 0.5f;
            sum += (streaks + ((h >> 24) & 0xFFu) / 255.0f * 0.25f) * weight;
            total += weight;
        }
    }
    return total > 0.0f ? sum / total : 0.6f;
}

// One surface, from 0 to 7: its heights, spread evenly from 0 to 255.
std::vector<uint8_t> surfaceHeights(int kind) {
    constexpr float kTurn = 6.2831853f;
    constexpr size_t count = static_cast<size_t>(kPaperSize) * kPaperSize;
    std::vector<float> heights(count);
    for (size_t i = 0; i < count; ++i) {
        const float x = static_cast<float>(i % kPaperSize) / kPaperSize;
        const float y = static_cast<float>(i / kPaperSize) / kPaperSize;
        float h = 0.0f;
        if (kind == 0) {
            // Fine tooth in three sizes, with the odd fiber lying across it.
            const float fiber = 1.0f - std::fabs(2.0f * tiledNoise(x, y, 52, 14) - 1.0f);
            h = tiledNoise(x, y, 210, 1) * 0.55f + tiledNoise(x, y, 118, 2) * 0.4f + tiledNoise(x, y, 46, 15) * 0.25f +
                fiber * fiber * fiber * fiber * 0.1f;
        } else if (kind == 1) {
            // Low rounded bumps, pressed a little out of place.
            const float wx = x + (tiledNoise(x, y, 22, 3) - 0.5f) * 0.03f, wy = y + (tiledNoise(x, y, 22, 10) - 0.5f) * 0.03f;
            h = tiledBumps(wx, wy, 62, 4) * 0.35f + tiledNoise(wx, wy, 42, 5) * 0.55f + tiledNoise(x, y, 104, 11) * 0.45f + tiledNoise(x, y, 220, 16) * 0.25f;
        } else if (kind == 2) {
            // Threads that wander, each a little thicker or thinner than the next, with loose fibers.
            constexpr int kThreads = 96;
            const float wx = (x + (tiledNoise(x, y, 9, 17) - 0.5f) * 0.012f + (tiledNoise(x, y, 40, 18) - 0.5f) * 0.006f) * kThreads;
            const float wy = (y + (tiledNoise(x, y, 9, 19) - 0.5f) * 0.012f + (tiledNoise(x, y, 40, 20) - 0.5f) * 0.006f) * kThreads;
            const int column = static_cast<int>(std::floor(wx)), row = static_cast<int>(std::floor(wy));
            const bool over = ((column + row) % 2 + 2) % 2 == 0;
            const float across = over ? wx - column : wy - row;
            const float body = (tiledHash(over ? column : row, over ? 0 : 1, kThreads, 21) & 0xFFu) / 255.0f;
            h = std::pow(std::sin(kTurn * 0.5f * across), 0.6f + body * 0.9f) * (0.4f + body * 0.3f) +
                tiledNoise(x, y, 64, 6) * 0.45f + tiledNoise(x, y, 190, 22) * 0.4f;
        } else if (kind == 3) {
            const float wx = x + (tiledNoise(x, y, 14, 7) - 0.5f) * 0.05f, wy = y + (tiledNoise(x, y, 14, 12) - 0.5f) * 0.05f;
            h = tiledBumps(wx, wy, 34, 8) * 0.4f + tiledNoise(wx, wy, 24, 9) * 0.7f + tiledNoise(x, y, 68, 13) * 0.5f + tiledNoise(x, y, 180, 23) * 0.35f;
        } else if (kind == 4) {
            // Laid paper: close ridges from the mold, a little uneven, under a fine tooth.
            const float wy = (y + (tiledNoise(x, y, 7, 24) - 0.5f) * 0.012f) * 72.0f;
            h = (0.5f + 0.5f * std::cos(kTurn * wy)) * 0.4f + tiledNoise(x, y, 190, 25) * 0.55f + tiledNoise(x, y, 80, 26) * 0.45f;
        } else if (kind == 5) {
            const float wx = x + (tiledNoise(x, y, 12, 27) - 0.5f) * 0.03f, wy = y + (tiledNoise(x, y, 12, 28) - 0.5f) * 0.03f;
            h = tiledDabs(wx, wy, 7, 29) + tiledNoise(x, y, 150, 32) * 0.22f;
        } else if (kind == 6) {
            // Plaster: smooth sweeps with hairline scratches, and small pits that gather in places.
            const float wx = x + (tiledNoise(x, y, 23, 45) - 0.5f) * 0.05f, wy = y + (tiledNoise(x, y, 23, 46) - 0.5f) * 0.05f;
            const float pit = tiledBumps(wx, wy, 38, 33) * std::clamp(tiledNoise(x, y, 11, 47) * 3.0f - 1.0f, 0.0f, 1.0f);
            const float scratch = 1.0f - std::fabs(2.0f * tiledNoise(x, y, 18, 34) - 1.0f);
            h = tiledNoise(x, y, 9, 35) * 0.55f + tiledNoise(x, y, 27, 36) * 0.4f + tiledNoise(x, y, 130, 37) * 0.35f -
                std::pow(pit, 14.0f) * 0.5f - std::pow(scratch, 24.0f) * 0.14f;
        } else {
            // Grunge: worn patches of every size with torn edges.
            const float wx = x + (tiledNoise(x, y, 9, 50) - 0.5f) * 0.045f, wy = y + (tiledNoise(x, y, 9, 51) - 0.5f) * 0.045f;
            h = tiledNoise(wx, wy, 11, 38) * 0.8f + tiledNoise(wx, wy, 29, 39) * 0.6f + tiledNoise(wx, wy, 67, 40) * 0.55f +
                tiledNoise(x, y, 151, 41) * 0.45f - std::pow(tiledBumps(wx, wy, 31, 42), 6.0f) * 0.35f;
        }
        heights[i] = h;
    }
    return spreadEvenly(heights);
}

using Surfaces = std::array<std::vector<uint8_t>, kPaperKinds>;

// Made once, all at the same time where there are threads for it.
const Surfaces& surfaces() {
    static const Surfaces made = [] {
#ifdef __EMSCRIPTEN__
        constexpr auto kPolicy = std::launch::deferred;
#else
        constexpr auto kPolicy = std::launch::async;
#endif
        std::array<std::future<std::vector<uint8_t>>, kPaperKinds> work;
        for (int kind = 0; kind < kPaperKinds; ++kind) work[kind] = std::async(kPolicy, surfaceHeights, kind);
        Surfaces all;
        for (int kind = 0; kind < kPaperKinds; ++kind) all[kind] = work[kind].get();
        return all;
    }();
    return made;
}

}  // namespace

std::vector<uint8_t> spreadEvenly(const std::vector<float>& heights) {
    const size_t count = heights.size();
    constexpr int kBins = 4096;
    const auto [least, most] = std::minmax_element(heights.begin(), heights.end());
    const float low = *least;
    const float scale = (kBins - 1) / std::max(*most - low, 1e-6f);
    std::vector<uint32_t> below(kBins, 0);
    for (const float h : heights) ++below[static_cast<int>((h - low) * scale)];
    for (int i = 1; i < kBins; ++i) below[i] += below[i - 1];
    std::vector<uint8_t> out(count);
    for (size_t i = 0; i < count; ++i) {
        out[i] = static_cast<uint8_t>(below[static_cast<int>((heights[i] - low) * scale)] * 255.0f / count);
    }
    return out;
}

std::vector<uint8_t> paperHeights(int set) {
    std::vector<uint8_t> out(static_cast<size_t>(kPaperSize) * kPaperSize * 4);
    for (int channel = 0; channel < 4; ++channel) {
        const std::vector<uint8_t>& heights = surfaces()[set * 4 + channel];
        for (size_t i = 0; i < heights.size(); ++i) out[i * 4 + channel] = heights[i];
    }
    return out;
}

void paperSwatch(const uint8_t* heights, int size, uint8_t* out) {
    for (int y = 0; y < size; ++y) {
        for (int x = 0; x < size; ++x) {
            const float height = heights ? heights[(y % kPaperSize) * kPaperSize + x % kPaperSize] / 255.0f : 1.0f;
            const float press = 0.25f + 0.6f * x / size;
            out[y * size + x] = static_cast<uint8_t>(std::clamp((height + press - 1.0f) * 4.0f + 0.5f, 0.0f, 1.0f) * 255.0f);
        }
    }
}

void paperSwatch(int paper, int size, uint8_t* out) {
    paperSwatch(paper > 0 && paper <= kPaperKinds ? surfaces()[paper - 1].data() : nullptr, size, out);
}

}  // namespace cappuccino
