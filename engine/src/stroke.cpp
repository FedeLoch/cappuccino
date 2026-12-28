#include "stroke.h"

#include <algorithm>
#include <cmath>

namespace cappuccino {
namespace {

constexpr float kMinSpacing = 0.5f;
constexpr float kTiltStart = 0.5f;
constexpr float kMaxTiltWiden = 3.0f;
constexpr int kCurveSteps = 16;
constexpr int kRadialCopies = 8;
constexpr float kPi = 3.14159265f;

Sample lerp(const Sample& a, const Sample& b, float t) {
    return {
        a.x + (b.x - a.x) * t,
        a.y + (b.y - a.y) * t,
        a.pressure + (b.pressure - a.pressure) * t,
        a.tilt + (b.tilt - a.tilt) * t,
        // Azimuth wraps around, so it follows the newer sample instead of blending.
        b.azimuth,
    };
}

Sample quadratic(const Sample& a, const Sample& b, const Sample& c, float t) {
    return lerp(lerp(a, b, t), lerp(b, c, t), t);
}

}  // namespace

std::vector<Mirror> symmetryMirrors(int mode, float centerX, float centerY) {
    const Mirror flipX{-1, 0, 2 * centerX, 0, 1, 0};
    const Mirror flipY{1, 0, 0, 0, -1, 2 * centerY};
    const Mirror flipBoth{-1, 0, 2 * centerX, 0, -1, 2 * centerY};
    switch (mode) {
        case 1: return {flipX};
        case 2: return {flipY};
        case 3: return {flipX, flipY, flipBoth};
        case 4: {
            std::vector<Mirror> turns;
            for (int copy = 1; copy < kRadialCopies; ++copy) {
                const float angle = copy * 2.0f * kPi / kRadialCopies;
                const float cosine = std::cos(angle);
                const float sine = std::sin(angle);
                turns.push_back({cosine, -sine, centerX - cosine * centerX + sine * centerY, sine,
                                 cosine, centerY - sine * centerX - cosine * centerY});
            }
            return turns;
        }
        default: return {};
    }
}

void mirrorStamps(std::vector<Stamp>& stamps, const std::vector<Mirror>& mirrors) {
    const size_t count = stamps.size();
    stamps.reserve(count * (mirrors.size() + 1));
    for (const Mirror& mirror : mirrors) {
        for (size_t i = 0; i < count; ++i) {
            Stamp copy = stamps[i];
            const float cosine = std::cos(copy.angle);
            const float sine = std::sin(copy.angle);
            copy.x = mirror.a * stamps[i].x + mirror.b * stamps[i].y + mirror.c;
            copy.y = mirror.d * stamps[i].x + mirror.e * stamps[i].y + mirror.f;
            copy.angle = std::atan2(mirror.d * cosine + mirror.e * sine,
                                    mirror.a * cosine + mirror.b * sine);
            stamps.push_back(copy);
        }
    }
}

float pressureToScale(float pressure, float minScale, float gamma) {
    const float clamped = std::clamp(pressure, 0.0f, 1.0f);
    return minScale + (1.0f - minScale) * std::pow(clamped, gamma);
}

StrokeBuilder::StrokeBuilder(float diameter, const BrushShape& shape)
    : diameter_(diameter), shape_(shape) {}

float StrokeBuilder::spacingFor(float pressure) const {
    return std::max(kMinSpacing,
                    diameter_ * pressureToScale(pressure, shape_.minScale, shape_.pressureGamma) *
                        shape_.spacingRatio);
}

float StrokeBuilder::nextRandom() {
    random_ ^= random_ << 13;
    random_ ^= random_ >> 17;
    random_ ^= random_ << 5;
    return static_cast<float>(random_ >> 8) / 8388607.5f - 1.0f;
}

void StrokeBuilder::place(const Sample& sample, std::vector<Stamp>& out, float along) {
    const float taper = taperScale(along, diameter_, shape_.taper);
    const float radius = taper *
        diameter_ * pressureToScale(sample.pressure, shape_.minScale, shape_.pressureGamma) * 0.5f *
        (1.0f + shape_.sizeJitter * nextRandom() * 0.8f);
    const float pressure = std::clamp(sample.pressure, 0.0f, 1.0f);
    const float alpha = shape_.flow * (1.0f - shape_.pressureFlow * (1.0f - pressure));
    const float lean = std::clamp((sample.tilt - kTiltStart) / (1.05f - kTiltStart), 0.0f, 1.0f);
    const float offset = diameter_ * shape_.scatter;
    out.push_back({
        sample.x + offset * nextRandom(),
        sample.y + offset * nextRandom(),
        radius * (1.0f + (kMaxTiltWiden - 1.0f) * lean),
        radius,
        (shape_.followStroke ? heading_ : sample.azimuth) + kPi * shape_.angleJitter * nextRandom(),
        alpha,
        1.0f + shape_.shadeJitter * nextRandom(),
        shape_.hueJitter * kMaxHueTurn * nextRandom(),
        pressure,
    });
}

namespace {
constexpr float kTaperDiameters = 5.0f;  // A full taper runs this many brush widths.
constexpr float kTaperPoint = 0.12f;     // The thinnest a tapered end gets, as a share of full size.
constexpr float kTaperShare = 0.4f;      // A short stroke tapers over at most this share of it.
}  // namespace

float taperScale(float distance, float diameter, float taper) {
    if (taper <= 0.0f) return 1.0f;
    const float length = std::max(diameter * kTaperDiameters * taper, 1.0f);
    const float t = std::clamp(distance / length, 0.0f, 1.0f);
    return kTaperPoint + (1.0f - kTaperPoint) * t * t * (3.0f - 2.0f * t);
}

void taperEnd(std::vector<Stamp>& stamps, float diameter, float taper) {
    if (taper <= 0.0f || stamps.size() < 2) return;
    std::vector<float> along(stamps.size(), 0.0f);
    for (size_t i = 1; i < stamps.size(); ++i) {
        along[i] = along[i - 1] + std::hypot(stamps[i].x - stamps[i - 1].x, stamps[i].y - stamps[i - 1].y);
    }
    const float total = along.back();
    // A short stroke can't spend more than a share of itself thinning out.
    const float reach = std::min(diameter * kTaperDiameters * taper, total * kTaperShare);
    for (size_t i = 0; i < stamps.size(); ++i) {
        const float left = total - along[i];
        if (left >= reach) continue;
        const float scale = taperScale(left, reach / kTaperDiameters, 1.0f);
        stamps[i].radiusX *= scale;
        stamps[i].radiusY *= scale;
    }
}

void StrokeBuilder::walkQuadratic(const Sample& from, const Sample& control, const Sample& to,
                                  std::vector<Stamp>& out) {
    Sample segmentStart = from;
    for (int step = 1; step <= kCurveSteps; ++step) {
        const Sample segmentEnd =
            quadratic(from, control, to, static_cast<float>(step) / kCurveSteps);
        const float length =
            std::hypot(segmentEnd.x - segmentStart.x, segmentEnd.y - segmentStart.y);
        float walked = 0.0f;
        const float segmentStartsAt = travelled_;
        if (length > 0.0f) heading_ = std::atan2(segmentEnd.y - segmentStart.y, segmentEnd.x - segmentStart.x);
        while (length > 0.0f && length - walked >= untilNextStamp_) {
            walked += untilNextStamp_;
            const Sample sample = lerp(segmentStart, segmentEnd, walked / length);
            place(sample, out, segmentStartsAt + walked);
            untilNextStamp_ = spacingFor(sample.pressure);
        }
        travelled_ = segmentStartsAt + length;
        untilNextStamp_ -= length - walked;
        segmentStart = segmentEnd;
    }
}

void StrokeBuilder::add(const Sample& sample, std::vector<Stamp>& out) {
    if (count_ == 0) {
        place(sample, out);
        untilNextStamp_ = spacingFor(sample.pressure);
        lastMid_ = sample;
    } else {
        const Sample mid = lerp(previous_, sample, 0.5f);
        walkQuadratic(lastMid_, previous_, mid, out);
        lastMid_ = mid;
    }
    previous_ = sample;
    lastPoint_ = sample;
    ++count_;
}

void StrokeBuilder::finish(std::vector<Stamp>& out) {
    if (count_ > 1) {
        walkQuadratic(lastMid_, lerp(lastMid_, lastPoint_, 0.5f), lastPoint_, out);
    }
}

}  // namespace cappuccino
