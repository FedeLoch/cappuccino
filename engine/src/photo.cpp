#include "photo.h"

#include "papers.h"

#include <algorithm>
#include <cmath>

namespace cappuccino {
namespace {

constexpr int kTip = 128;  // kTipSize, without the renderer.
constexpr int kOverlap = kPhotoSize - kPaperSize;

// Averages each pixel with the ones within radius of it, in a square field. Near the edges it
// averages only what's there.
void blur(std::vector<float>& field, int size, int radius) {
    std::vector<double> sums(size + 1);
    std::vector<float> turned(field.size());
    // Two turns bring rows and columns back where they were.
    for (int pass = 0; pass < 2; ++pass) {
        for (int y = 0; y < size; ++y) {
            for (int x = 0; x < size; ++x) sums[x + 1] = sums[x] + field[y * size + x];
            for (int x = 0; x < size; ++x) {
                const int from = std::max(0, x - radius), to = std::min(size, x + radius + 1);
                turned[x * size + y] = static_cast<float>((sums[to] - sums[from]) / (to - from));
            }
        }
        field.swap(turned);
    }
}

// The cheapest path down a strip kOverlap wide, where each step moves at most one across. Starts
// and ends at the same place when closed, so the path itself repeats.
std::vector<int> cheapestPath(const std::vector<float>& cost, int length, bool closed) {
    constexpr int kMargin = 8;
    constexpr float kFar = 1e30f;
    std::vector<float> total(cost.size());
    const auto run = [&](int start) {
        for (int x = 0; x < kOverlap; ++x) {
            const bool open = x >= kMargin && x < kOverlap - kMargin && (start < 0 || x == start);
            total[x] = open ? cost[x] : kFar;
        }
        for (int y = 1; y < length; ++y) {
            for (int x = 0; x < kOverlap; ++x) {
                float best = kFar;
                if (x >= kMargin && x < kOverlap - kMargin) {
                    for (int from = x - 1; from <= x + 1; ++from) best = std::min(best, total[(y - 1) * kOverlap + from]);
                }
                total[y * kOverlap + x] = best >= kFar ? kFar : best + cost[y * kOverlap + x];
            }
        }
    };
    const auto trace = [&](int end) {
        std::vector<int> path(length);
        path[length - 1] = end;
        for (int y = length - 2; y >= 0; --y) {
            const int x = path[y + 1];
            path[y] = x;
            for (int from = x - 1; from <= x + 1; from += 2) {
                if (total[y * kOverlap + from] < total[y * kOverlap + path[y]]) path[y] = from;
            }
        }
        return path;
    };
    run(-1);
    const float* last = &total[static_cast<size_t>(length - 1) * kOverlap];
    const int end = static_cast<int>(std::min_element(last, last + kOverlap) - last);
    std::vector<int> path = trace(end);
    if (!closed) return path;
    const int start = path[length / 2];
    run(start);
    return trace(start);
}

// Joins the far side of a field to its near side along the path where they differ least, and turns
// it on its side: width x height in, height x (width - kOverlap) out.
std::vector<float> joined(const std::vector<float>& field, int width, int height, bool closed) {
    constexpr float kFeather = 3.0f;
    const int kept = width - kOverlap;
    std::vector<float> cost(static_cast<size_t>(height) * kOverlap);
    for (int y = 0; y < height; ++y) {
        for (int x = 0; x < kOverlap; ++x) {
            const float gap = field[y * width + x] - field[y * width + x + kept];
            cost[y * kOverlap + x] = gap * gap;
        }
    }
    const std::vector<int> path = cheapestPath(cost, height, closed);
    std::vector<float> out(static_cast<size_t>(height) * kept);
    for (int y = 0; y < height; ++y) {
        for (int x = 0; x < kept; ++x) {
            float value = field[y * width + x];
            if (x < kOverlap) {
                const float near = std::clamp((x - path[y] + kFeather) / (2.0f * kFeather), 0.0f, 1.0f);
                value = field[y * width + x + kept] * (1.0f - near) + value * near;
            }
            out[x * height + y] = value;
        }
    }
    return out;
}

uint32_t scramble(uint32_t h) {
    h = (h ^ (h >> 16)) * 0x45d9f3bu;
    h = (h ^ (h >> 16)) * 0x45d9f3bu;
    return h ^ (h >> 16);
}

float chance(uint32_t& seed) { return (scramble(++seed) & 0xFFFFu) / 65535.0f; }

float smooth(float low, float high, float value) {
    const float t = std::clamp((value - low) / (high - low), 0.0f, 1.0f);
    return t * t * (3.0f - 2.0f * t);
}

}  // namespace

std::vector<uint8_t> photoPaper(const uint8_t* rgba, bool darkPaints) {
    constexpr size_t count = static_cast<size_t>(kPhotoSize) * kPhotoSize;
    std::vector<float> field(count);
    for (size_t i = 0; i < count; ++i) {
        // Clear parts of an image count as white paper.
        const float light = (rgba[i * 4] * 0.299f + rgba[i * 4 + 1] * 0.587f + rgba[i * 4 + 2] * 0.114f) / 255.0f;
        const float alpha = rgba[i * 4 + 3] / 255.0f;
        // Light multiplies what it falls on, so in logarithms a shadow only takes some away.
        field[i] = std::log(light * alpha + 1.0f - alpha + 0.03f);
    }
    // Shadows and lamps are wider than any grain: take away the light around each spot, and even
    // out how strong the grain is from one part to the next.
    std::vector<float> around = field;
    for (int pass = 0; pass < 2; ++pass) blur(around, kPhotoSize, 26);
    std::vector<float> strength(count);
    double whole = 0.0;
    for (size_t i = 0; i < count; ++i) {
        field[i] -= around[i];
        strength[i] = field[i] * field[i];
        whole += strength[i];
    }
    const float typical = static_cast<float>(std::sqrt(whole / count));
    for (int pass = 0; pass < 2; ++pass) blur(strength, kPhotoSize, 70);
    for (size_t i = 0; i < count; ++i) {
        field[i] /= std::sqrt(strength[i]) + typical * 0.5f + 1e-4f;
        // A touch of dust, so flat and burnt-out parts still have a tooth.
        field[i] += ((scramble(static_cast<uint32_t>(i)) & 0xFFFFu) / 65535.0f - 0.5f) * 0.08f;
        if (darkPaints) field[i] = -field[i];
    }
    const std::vector<float> across = joined(field, kPhotoSize, kPhotoSize, false);
    return spreadEvenly(joined(across, kPhotoSize, kPaperSize, true));
}

std::vector<uint8_t> photoTip(const std::vector<uint8_t>& paper, bool stamp) {
    std::vector<uint8_t> tip(kTip * kTip);
    // Two pixels of the paper to each of the tip's, from its middle.
    const auto height = [&](int x, int y) {
        const int px = kPaperSize / 4 + x * 2, py = kPaperSize / 4 + y * 2;
        const auto at = [&](int ox, int oy) { return paper[(py + oy) * kPaperSize + px + ox]; };
        return (at(0, 0) + at(1, 0) + at(0, 1) + at(1, 1)) / 1020.0f;
    };
    for (int y = 0; y < kTip; ++y) {
        for (int x = 0; x < kTip; ++x) {
            const float dx = (x + 0.5f - kTip / 2) / (0.42f * kTip), dy = (y + 0.5f - kTip / 2) / (0.42f * kTip);
            const float out = std::sqrt(dx * dx + dy * dy);
            // A slow wander, so the outline is a lump and not a circle.
            const float turn = std::atan2(dy, dx);
            const float lump = 0.07f * std::sin(turn * 2.0f + 0.9f) + 0.05f * std::sin(turn * 3.0f + 2.3f) + 0.035f * std::sin(turn * 5.0f);
            const float h = height(x, y);
            const float fade = smooth(1.05f, 0.3f, out + lump);
            const float value = stamp ? smooth(0.5f, 0.72f, h * 0.75f + fade * 0.5f - 0.05f) * smooth(1.0f, 0.9f, out)
                                      : smooth(0.42f, 0.62f, h * 0.45f + fade * 0.8f) * smooth(1.08f, 0.98f, out);
            tip[y * kTip + x] = static_cast<uint8_t>(value * 255.0f);
        }
    }
    return tip;
}

void strokePicture(const std::vector<uint8_t>& tip, const std::vector<uint8_t>& paper, const StrokePicture& brush, int width, int height, uint8_t* out) {
    std::vector<float> paint(static_cast<size_t>(width) * height, 0.0f);
    uint32_t seed = 7;
    const float reach = brush.diameter / 2.0f;
    const float left = reach * 1.3f, right = width - reach * 1.3f;
    const float swing = std::max(0.0f, height / 2.0f - reach * (1.1f + brush.scatter * 0.7f));
    for (float x = left; x < right;) {
        const float t = (x - left) / (right - left);
        const float press = std::min(1.0f, 0.25f + 0.6f * std::sin(t * 3.14159f));
        const float size = reach * (brush.minScale + (1.0f - brush.minScale) * press) * (1.0f - brush.sizeJitter * 0.5f * chance(seed));
        const float cx = x + (chance(seed) - 0.5f) * brush.scatter * brush.diameter;
        const float cy = height / 2.0f + swing * std::sin(t * 6.2832f) + (chance(seed) - 0.5f) * brush.scatter * brush.diameter;
        const float angle = (chance(seed) - 0.5f) * brush.angleJitter * 6.2832f;
        const float ca = std::cos(angle), sa = std::sin(angle);
        const int edge = static_cast<int>(size * 1.2f) + 1;
        for (int py = std::max(0, static_cast<int>(cy) - edge); py < std::min(height, static_cast<int>(cy) + edge); ++py) {
            for (int px = std::max(0, static_cast<int>(cx) - edge); px < std::min(width, static_cast<int>(cx) + edge); ++px) {
                const float dx = (px + 0.5f - cx) / size, dy = (py + 0.5f - cy) / size;
                const int tx = static_cast<int>(((dx * ca + dy * sa) * 0.42f + 0.5f) * kTip);
                const int ty = static_cast<int>(((dy * ca - dx * sa) * 0.42f + 0.5f) * kTip);
                if (tx < 0 || ty < 0 || tx >= kTip || ty >= kTip) continue;
                float alpha = brush.flow * tip[ty * kTip + tx] / 255.0f;
                // The same catch as the stamp shader's.
                if (brush.depth > 0.0f) {
                    const float step = kPaperSize / (768.0f * std::max(brush.scale, 0.25f));
                    const float tall = paper[(static_cast<int>(py * step) % kPaperSize) * kPaperSize + static_cast<int>(px * step) % kPaperSize] / 255.0f;
                    const float filled = 1.2f + (0.12f + 0.95f * press - 1.2f) * brush.depth;
                    const float caught = smooth(tall - 0.13f, tall + 0.13f, filled);
                    if (caught < 0.999f) alpha *= 1.0f - std::pow(1.0f - caught, std::clamp(brush.spacing * 3.0f, 0.05f, 1.0f));
                }
                float& spot = paint[py * width + px];
                spot += (1.0f - spot) * alpha;
            }
        }
        x += std::max(0.5f, size * 2.0f * brush.spacing);
    }
    for (size_t i = 0; i < paint.size(); ++i) out[i] = static_cast<uint8_t>(paint[i] * 255.0f + 0.5f);
}

}  // namespace cappuccino
