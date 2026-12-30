#include "face.h"

#include <algorithm>
#include <array>
#include <cmath>
#include <set>

namespace cappuccino {
namespace {

constexpr float kPi = 3.14159265f;
constexpr float kHair = 0.5f, kMouth = 0.66f;

// Points of the baked mesh, on the line down the middle of the face unless it says otherwise.
constexpr int kNoseTip = 297, kNoseBase = 343, kUpperSeam = 520, kLowerSeam = 523, kCornerOfMouth = 7195;
constexpr int kChinFront = 5211, kChinBottom = 747, kCrown = 881, kThroat = 991;
// The mouth's inside runs back in rings of points, numbered 17 apart, from the lips to the throat.
constexpr int kRingStep = 17, kRings = 9;

float mix(float a, float b, float t) { return a + (b - a) * t; }
float ease(float low, float high, float v) {
    const float t = std::clamp((v - low) / (high - low), 0.0f, 1.0f);
    return t * t * (3.0f - 2.0f * t);
}
// 1 at a place, falling off to nothing around it.
float near(Vec3 p, Vec3 at, Vec3 reach) {
    const float x = (p.x - at.x) / reach.x, y = (p.y - at.y) / reach.y, z = (p.z - at.z) / reach.z;
    return std::exp(-(x * x + y * y + z * z));
}

// How the skin is joined, worked out once: how much each point follows the jaw, and which ones are
// inside the mouth. Both baked bodies share it.
struct Skin {
    std::vector<float> jaw;
    std::vector<float> inside;
};

Skin readSkin(const std::vector<Vec3>& p, const uint16_t* faces, int faceCount, int count) {
    std::vector<std::vector<int>> next(count), around(count);
    for (int f = 0; f < faceCount; ++f) {
        for (int k = 0; k < 4; ++k) {
            const int a = faces[f * 4 + k], b = faces[f * 4 + (k + 1) % 4];
            if (a >= count || b >= count) continue;
            around[a].push_back(f);
            for (const auto& [from, to] : {std::pair{a, b}, std::pair{b, a}}) {
                if (std::find(next[from].begin(), next[from].end(), to) == next[from].end()) next[from].push_back(to);
            }
        }
    }
    // Follows a ring of points straight across the faces it crosses.
    const auto ring = [&](int start) {
        std::vector<int> found{start};
        int before = start, at = -1;
        for (const int n : next[start]) if (p[n].x > p[start].x + 0.004f) at = n;
        while (at >= 0 && at != start && found.size() < 80) {
            found.push_back(at);
            int on = -1;
            for (const int n : next[at]) {
                bool shares = n == before;
                for (const int f : around[n]) shares = shares || std::find(around[before].begin(), around[before].end(), f) != around[before].end();
                if (!shares) on = n;
            }
            before = at;
            at = on;
        }
        return found;
    };
    constexpr float kFree = -1.0f;
    std::vector<float> fixed(count, kFree);
    const float seam = p[kUpperSeam].y, chin = p[kChinBottom].y;
    for (int i = 0; i < count; ++i) {
        const Vec3 q = p[i];
        if (q.y > seam + 0.16f || q.y < chin - 0.18f || q.z < 0.4f) fixed[i] = 0.0f;
        else if (std::fabs(q.x) < 0.2f && q.z > p[kChinFront].z - 0.2f && q.y < seam - 0.1f && q.y > chin - 0.02f) fixed[i] = 1.0f;
    }
    Skin skin;
    skin.inside.assign(count, 0.0f);
    // Each ring has the upper lip's half, then the lower's. The corners go half way, on their own.
    const auto split = [&](int top, int bottom) {
        const std::vector<int> all = ring(top);
        const auto turn = std::find(all.begin(), all.end(), bottom);
        if (turn == all.end()) return;
        const int half = static_cast<int>(turn - all.begin());
        const int size = static_cast<int>(all.size());
        const int corner = half * 12 / 19;
        const float wide = p[all[corner]].x;
        for (int k = 0; k < half; ++k) {
            // An open mouth is round, so lips part less toward its corners.
            const float x = std::min(1.0f, p[all[k]].x / wide), part = 0.5f * std::sqrt(1.0f - x * x);
            const float side = k < corner ? 0.5f - part : k == corner ? 0.5f : 0.5f + part;
            fixed[all[k]] = side;
            if (size - k < size && size - k >= 0) fixed[all[(size - k) % size]] = side;
        }
        fixed[bottom] = 1.0f;
    };
    split(509, 513);
    split(467, 495);
    for (int k = 0; k < 6; ++k) split(kUpperSeam + k * kRingStep, kLowerSeam + k * kRingStep);
    skin.jaw.assign(count, 0.0f);
    std::vector<int> free;
    for (int i = 0; i < count; ++i) {
        if (fixed[i] == kFree) free.push_back(i);
        skin.jaw[i] = fixed[i] == kFree ? 0.5f : fixed[i];
    }
    // Everything between settles to the average of what's around it.
    for (int round = 0; round < 260; ++round) {
        for (const int i : free) {
            float sum = 0.0f;
            for (const int n : next[i]) sum += skin.jaw[n];
            skin.jaw[i] = mix(skin.jaw[i], sum / next[i].size(), 1.5f);
        }
    }
    for (const int i : free) skin.jaw[i] = std::clamp(skin.jaw[i], 0.0f, 1.0f);
    // From the throat out to the ring behind the lips.
    std::vector<int> open{kUpperSeam + kRingStep * (kRings - 1)};
    const std::vector<int> stop = ring(kUpperSeam + kRingStep);
    for (const int i : stop) skin.inside[i] = 0.6f;
    skin.inside[open[0]] = 1.0f;
    while (!open.empty()) {
        const int at = open.back();
        open.pop_back();
        for (const int n : next[at]) {
            if (skin.inside[n] > 0.0f) continue;
            skin.inside[n] = 1.0f;
            open.push_back(n);
        }
    }
    return skin;
}

class Face {
public:
    Face(const std::vector<Vec3>& p, const std::vector<Vec3>& eyePoints, const HumanShape& shape)
        : f(shape.features), e(shape.expression) {
        Vec3 low{9, 99, 9}, high{-9, -9, -9};
        for (const Vec3 q : eyePoints) {
            if (q.x < 0) continue;
            low = {std::min(low.x, q.x), std::min(low.y, q.y), std::min(low.z, q.z)};
            high = {std::max(high.x, q.x), std::max(high.y, q.y), std::max(high.z, q.z)};
        }
        eye = (low + high) * 0.5f;
        ball = (high.z - low.z) * 0.5f;
        mouth = (p[kUpperSeam] + p[kLowerSeam]) * 0.5f;
        corner = p[kCornerOfMouth];
        tip = p[kNoseTip];
        noseBase = p[kNoseBase];
        chin = p[kChinFront];
        jawLow = p[kChinBottom].y;
        throat = p[kThroat].y;
        crown = p[kCrown].y;
        unit = eye.y - mouth.y;
        brow = {eye.x, eye.y + unit * 0.38f, eye.z + ball * 1.25f};
        hinge = {0, eye.y - unit * 0.38f, eye.z - unit * 1.05f};
    }

    Vec3 at(Vec3 p, float jaw) const { return featured(moved(p, jaw)); }

    // The eyeball after its features, and how much it grew.
    Vec3 eyeAt(int side) const { return featured({eye.x * side, eye.y, eye.z}); }
    float growth() const { return 1.0f + f.eyeSize; }

    Vec3 eye, mouth, corner, tip, noseBase, chin, brow, hinge;
    float ball, jawLow, throat, crown, unit;
    const HumanShape::Features& f;
    const HumanShape::Expression& e;

private:
    // How much of each side's expression a place takes, blending across the middle.
    float bySide(const float (&values)[2], float x) const { return mix(values[1], values[0], ease(-unit * 0.22f, unit * 0.22f, x)); }

    Vec3 moved(Vec3 p, float jaw) const {
        const float side = p.x < 0 ? -1.0f : 1.0f, out = ease(0.0f, unit * 0.13f, std::fabs(p.x));
        const Vec3 q{std::fabs(p.x), p.y, p.z};
        const Vec3 from = q;
        Vec3 d;
        const float u = unit;
        // The corners of the mouth, and the cheeks they push up.
        const float smile = bySide(e.smile, p.x);
        const float up = std::max(smile, 0.0f), down = std::max(-smile, 0.0f);
        const float atCorner = near(q, corner, {u * 0.36f, u * 0.27f, u * 0.6f});
        d = d + Vec3{0.12f * up - 0.02f * down, 0.17f * up - 0.16f * down, -0.07f * up - 0.02f * down} * (u * atCorner);
        const Vec3 cheek{eye.x * 1.25f, mix(mouth.y, eye.y, 0.55f), eye.z + u * 0.12f};
        d = d + Vec3{0.02f, 0.11f, 0.075f} * (u * (up + e.squint * 0.5f) * near(q, cheek, {u * 0.34f, u * 0.26f, u * 0.5f}));
        const float atLips = near(q, {0, mouth.y, mouth.z}, {u * 0.42f, u * 0.3f, u * 0.6f});
        if (e.wide >= 0) {
            d = d + Vec3{0.15f * out, 0, -0.05f} * (u * e.wide * atCorner);
        } else {
            // Lips drawn in to the middle and pushed out.
            d.x += q.x * 0.55f * e.wide * atLips;
            d.z += -0.17f * u * e.wide * atLips;
        }
        const float upper = near(q, {u * 0.12f, mouth.y + u * 0.05f, mouth.z}, {u * 0.26f, u * 0.17f, u * 0.5f}) * (1.0f - jaw);
        const float lower = near(q, {u * 0.1f, mouth.y - u * 0.05f, mouth.z}, {u * 0.26f, u * 0.17f, u * 0.5f}) * jaw;
        d.y += u * (0.13f * e.upperLip * upper - 0.13f * e.lowerLip * lower);
        // The nose wings go up with the lip.
        d.y += u * 0.05f * e.upperLip * near(q, {u * 0.2f, noseBase.y + u * 0.05f, noseBase.z}, {u * 0.16f, u * 0.16f, u * 0.4f});
        // The brows, and the skin around them.
        const Vec3 inner{u * 0.2f, brow.y - u * 0.02f, brow.z}, outer{eye.x * 1.5f, brow.y, brow.z - u * 0.1f};
        const Vec3 wide{u * 0.24f, u * 0.24f, u * 0.6f};
        const float in = bySide(e.browIn, p.x), end = bySide(e.browOut, p.x);
        const float atInner = near(q, inner, wide), atOuter = near(q, outer, wide);
        d.y += u * ((in > 0 ? 0.2f : 0.15f) * in * atInner + (end > 0 ? 0.2f : 0.12f) * end * atOuter);
        d.x -= u * 0.09f * e.pinch * out * atInner;
        d.z += u * 0.05f * e.pinch * atInner;
        // Eyelids turn around the eyeball, most at their edge.
        const Vec3 off = q - eye;
        const float far = length(off), hold = 1.0f - ease(ball * 1.35f, ball * 2.1f, far);
        if (hold > 0.0f && off.z > -ball * 0.35f) {
            const float shut = std::clamp(bySide(e.shut, p.x), -1.0f, 1.0f);
            const float across = std::clamp(off.x / (ball * 0.98f), -1.0f, 1.0f);
            const float open = std::sqrt(std::max(0.0f, 1.0f - across * across));
            const float angle = std::atan2(off.y, std::max(off.z, 0.0f) + ball * 0.12f);
            const float top = 0.21f * open, bottom = -0.29f * open - 0.01f, slit = top - bottom;
            const float front = ease(-ball * 0.35f, ball * 0.25f, off.z);
            float turn = 0.0f;
            const float rest = (top + bottom) * 0.5f;
            if (angle > rest) {
                const float fade = 1.0f - ease(0.0f, 1.0f, (angle - top) / 1.0f);
                turn = (shut > 0 ? -0.86f * slit * shut : -0.34f * slit * shut) * fade;
            } else {
                const float fade = 1.0f - ease(0.0f, 1.0f, (bottom - angle) / 0.9f);
                turn = ((shut > 0 ? 0.16f * shut : 0.2f * shut) + 0.24f * std::max(0.0f, e.squint) * (1.0f - std::max(0.0f, shut))) * slit * fade;
            }
            turn *= hold * front;
            const float c = std::cos(turn), s = std::sin(turn);
            d = d + Vec3{0, off.y * c + off.z * s - off.y, off.z * c - off.y * s - off.z};
        }
        Vec3 r = from + d;
        // The jaw swings from in front of the ears, and slides forward a little.
        const float swing = 0.44f * e.open * jaw;
        if (swing != 0.0f) {
            const float c = std::cos(swing), s = std::sin(swing), y = r.y - hinge.y, z = r.z - hinge.z;
            r = {r.x * (1.0f - 0.05f * e.open * jaw), hinge.y + y * c - z * s, hinge.z + z * c + y * s + 0.02f * e.open * jaw};
        }
        return {r.x * side, r.y, r.z};
    }

    Vec3 featured(Vec3 p) const {
        const float side = p.x < 0 ? -1.0f : 1.0f;
        Vec3 q{std::fabs(p.x), p.y, p.z};
        const float u = unit, out = ease(0.0f, u * 0.2f, q.x);
        Vec3 d;
        // The nose.
        const float bridge = near(q, {0, mix(eye.y, tip.y, 0.55f), tip.z}, {u * 0.2f, u * 0.36f, u * 0.42f});
        const float ball_ = near(q, {0, mix(tip.y, noseBase.y, 0.4f), tip.z - u * 0.06f}, {u * 0.27f, u * 0.2f, u * 0.36f});
        d.z += u * f.noseOut * (0.34f * ball_ + 0.16f * bridge);
        d.y -= u * f.noseLong * 0.3f * ball_;
        d.x += q.x * f.noseWide * (0.9f * ball_ + 0.35f * bridge);
        // The mouth and lips.
        const float lips = near(q, {0, mouth.y, mouth.z}, {u * 0.44f, u * 0.2f, u * 0.4f});
        d.x += q.x * f.mouthWide * 0.8f * near(q, {0, mouth.y, mouth.z}, {u * 0.55f, u * 0.3f, u * 0.6f});
        d.y += (q.y - mouth.y) * f.lips * 0.7f * lips;
        d.z += u * f.lips * 0.07f * lips;
        // The chin and jaw.
        const float atChin = near(q, {0, chin.y, chin.z}, {u * 0.42f, u * 0.32f, u * 0.55f});
        d.z += u * f.chinOut * 0.3f * atChin;
        const float jaw = near(q, {q.x, mix(jawLow, mouth.y, 0.45f), q.z}, {1, u * 0.5f, 1}) * ease(eye.z - u * 1.3f, eye.z - u * 0.4f, q.z);
        d.x += q.x * f.jawWide * 0.42f * jaw;
        d.x += u * 0.15f * f.cheeks * out * near(q, {eye.x * 1.7f, mix(eye.y, mouth.y, 0.42f), eye.z - u * 0.1f}, {u * 0.36f, u * 0.28f, u * 0.6f});
        d.z += u * 0.06f * f.cheeks * near(q, {eye.x * 1.4f, mix(eye.y, mouth.y, 0.42f), eye.z}, {u * 0.36f, u * 0.28f, u * 0.6f});
        d.z += u * 0.13f * f.browOut * near(q, {eye.x * 0.8f, brow.y - u * 0.05f, brow.z}, {u * 0.55f, u * 0.17f, u * 0.4f});
        // The skull.
        const float above = ease(brow.y - u * 0.2f, crown, q.y);
        d.y += above * u * 0.62f * f.skullTall;
        d.x += q.x * f.skullWide * 0.4f * ease(eye.y - u * 0.1f, brow.y + u * 0.6f, q.y);
        // Ears.
        const float ear = ease(eye.x * 2.35f, eye.x * 2.65f, q.x) * near(q, {q.x, eye.y - u * 0.12f, eye.z - u * 1.15f}, {1, u * 0.75f, u * 0.6f});
        d = d + Vec3{0.35f, (q.y - (eye.y - u * 0.15f)) / u * 0.8f, -0.16f} * (u * f.ears * ear * 0.8f);
        const float point = ear * ease(eye.y - u * 0.05f, eye.y + u * 0.22f, q.y);
        d = d + Vec3{0.1f, 0.5f, -0.25f} * (u * f.earTip * point);
        // The eyes grow around their own middle, and carry the lids along.
        const Vec3 off = q - eye;
        const float far = length(Vec3{off.x, off.y, std::min(off.z, 0.0f) * 1.5f});
        const float hold = 1.0f - ease(ball * 1.2f, ball * 3.7f, far);
        const float growing = f.eyeSize * hold;
        d = d + Vec3{off.x * growing * (off.x < 0 ? out : 1.0f - 0.8f * ease(ball * 1.1f, ball * 2.6f, off.x)), off.y * growing, 0};
        // Bigger eyeballs sit deeper, so the lids stay about where they were.
        const float inner = 1.0f - ease(ball * 1.1f, ball * 1.9f, length(off));
        d.z += (off.z * f.eyeSize - ball * 0.72f * f.eyeSize) * inner;
        d.x += u * (0.16f * f.eyeGap + 0.12f * std::max(0.0f, f.eyeSize)) * hold * out;
        d.y += off.x * f.eyeTilt * 0.5f * hold;
        q = q + d;
        // Last, how long the face is, down to the chin, with the neck taking up the rest.
        const float below = std::max(0.0f, eye.y - ball - q.y), face = eye.y - ball - jawLow;
        const float whole = 0.3f * f.faceLong * face;
        const float longer = 0.32f * u * f.chinLong * ease(mouth.y, jawLow, q.y);
        q.y -= (whole * std::min(below / face, 1.0f) + longer) * ease(throat - u * 1.4f, throat, q.y);
        return {q.x * side, q.y, q.z};
    }
};

// What the head wears, in patches of their own.
struct Wear {
    HumanMesh mesh;

    template <typename Place>
    void sheet(int across, int down, int part, Place place) {
        const uint32_t base = static_cast<uint32_t>(mesh.positions.size());
        for (int j = 0; j <= down; ++j) {
            for (int i = 0; i <= across; ++i) {
                float tone = 0.0f;
                mesh.positions.push_back(place(i, j, tone));
                mesh.normals.push_back({});
                mesh.tones.push_back(tone);
                mesh.parts.push_back(static_cast<uint8_t>(part));
                if (i == across || j == down) continue;
                const uint32_t a = base + j * (across + 1) + i, b = a + across + 1;
                mesh.indices.insert(mesh.indices.end(), {a, b, b + 1, a, b + 1, a + 1});
            }
        }
    }
};

}  // namespace

HumanMesh shapeFace(std::vector<Vec3>& points, const uint16_t* faces, int faceCount, int skinCount,
                    const HumanShape& shape, std::vector<float>& tones) {
    static const Skin skin = readSkin(points, faces, faceCount, skinCount);
    const std::vector<Vec3> eyes(points.begin() + skinCount, points.end());
    const std::vector<Vec3> rest(points);
    const Face face(rest, eyes, shape);
    const float u = face.unit;
    tones.assign(points.size(), 0.0f);

    Wear wear;
    // Eyebrows lie on the skin as it was at rest, then go wherever the skin goes.
    std::vector<int> brows;
    for (int f = 0; f < faceCount; ++f) {
        const Vec3 p = rest[faces[f * 4]];
        if (faces[f * 4] < skinCount && std::fabs(p.y - face.brow.y) < u * 0.6f && p.z > face.eye.z - u * 0.6f && p.x > -u * 0.2f) brows.push_back(f);
    }
    const auto onSkin = [&](float x, float y) {
        float z = -1e9f;
        for (const int f : brows) {
            const Vec3 a = rest[faces[f * 4]];
            for (int k = 1; k < 3; ++k) {
                const Vec3 b = rest[faces[f * 4 + k]], c = rest[faces[f * 4 + k + 1]];
                const float area = (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x);
                if (std::fabs(area) < 1e-9f) continue;
                const float w0 = ((b.x - x) * (c.y - y) - (b.y - y) * (c.x - x)) / area;
                const float w1 = ((c.x - x) * (a.y - y) - (c.y - y) * (a.x - x)) / area, w2 = 1.0f - w0 - w1;
                if (w0 < -1e-3f || w1 < -1e-3f || w2 < -1e-3f) continue;
                z = std::max(z, a.z * w0 + b.z * w1 + c.z * w2);
            }
        }
        return z < -1e8f ? face.brow.z : z;
    };
    constexpr int kLong = 20, kRound = 6;
    std::array<Vec3, (kLong + 1) * (kRound + 1)> lash;
    const float thick = u * 0.05f * (1.0f + 0.9f * shape.features.browThick);
    for (int j = 0; j <= kLong; ++j) {
        const float t = static_cast<float>(j) / kLong;
        const float x = mix(u * 0.17f, face.eye.x * 1.72f, t);
        const float y = face.brow.y + u * (0.13f * std::sin(std::min(1.0f, t * 1.25f) * kPi * 0.62f) - 0.1f * t * t - 0.03f);
        const float wide = thick * (0.72f + 0.6f * std::sin(std::min(1.0f, t * 1.7f) * kPi * 0.5f)) * std::sqrt(std::max(0.0f, 1.0f - std::pow(t, 3.0f)));
        for (int i = 0; i <= kRound; ++i) {
            const float s = static_cast<float>(i) / kRound * 2.0f - 1.0f;
            const float ay = y + s * wide;
            lash[j * (kRound + 1) + i] = {x, ay, onSkin(x, ay) + u * 0.035f * (1.0f - s * s) * std::sqrt(std::max(0.0f, 1.0f - t * t * t)) - u * 0.004f};
        }
    }
    for (const int side : {1, -1}) {
        wear.sheet(kRound, kLong, 1, [&](int i, int j, float& tone) {
            tone = kHair;
            const Vec3 p = lash[j * (kRound + 1) + (side > 0 ? kRound - i : i)];
            return face.at({p.x * side, p.y, p.z}, 0.0f);
        });
    }

    // Eyes, turned to where they look. Rings that share a place keep the iris crisp.
    constexpr float kRingsAt[] = {0.0f, 0.1f, 0.2f, 0.2f, 0.32f, 0.44f, 0.44f, 0.5f, 0.5f, 0.7f, 0.95f, 1.25f, 1.6f, 2.0f};
    constexpr float kRingTones[] = {0.86f, 0.86f, 0.86f, 0.42f, 0.4f, 0.5f, 0.72f, 0.72f, -0.03f, -0.03f, -0.03f, 0.0f, 0.05f, 0.1f};
    constexpr int kEyeRings = static_cast<int>(std::size(kRingsAt)) - 1, kSides = 28;
    for (const int side : {1, -1}) {
        const Vec3 center = face.eyeAt(side);
        const float grown = face.ball * face.growth() * 0.985f;
        const float iris = 1.0f + 0.12f * std::max(0.0f, shape.features.eyeSize);
        const float cy = std::cos(shape.expression.lookX), sy = std::sin(shape.expression.lookX);
        const float cp = std::cos(shape.expression.lookY), sp = std::sin(shape.expression.lookY);
        wear.sheet(kSides, kEyeRings, 2, [&](int i, int j, float& tone) {
            tone = kRingTones[j];
            const float angle = kRingsAt[j] * (kRingsAt[j] < 0.6f ? iris : 1.0f), turn = 2.0f * kPi * i / kSides;
            // The clear front of the eye stands out a little.
            const float r = grown * (1.0f + 0.035f * (1.0f - ease(0.2f, 0.62f, angle)));
            const Vec3 q{std::sin(angle) * std::sin(turn), std::sin(angle) * std::cos(turn), std::cos(angle)};
            const Vec3 v{q.x, q.y * cp + q.z * sp, q.z * cp - q.y * sp};
            return center + Vec3{v.x * cy + v.z * sy, v.y, v.z * cy - v.x * sy} * r;
        });
    }

    if (shape.expression.open > 0.03f || shape.expression.upperLip > 0.1f || shape.expression.lowerLip > 0.1f || shape.expression.smile[0] > 0.5f) {
        const float bite = face.mouth.y;
        const auto teeth = [&](float top, float bottom, float back, float jaw) {
            constexpr int kTeeth = 40;
            wear.sheet(kTeeth, 5, jaw > 0 ? 4 : 3, [&](int i, int j, float& tone) {
                const float s = static_cast<float>(i) / kTeeth * 2.0f - 1.0f, t = j / 5.0f;
                // Eight teeth across the front, with a groove between them.
                const float groove = std::pow(std::fabs(std::cos((s + 1.0f) * 5.0f * kPi)), 10.0f);
                tone = -0.18f + 0.26f * groove;
                const float x = s * u * 0.36f;
                return face.at({x, mix(top, bottom, t), face.mouth.z - u * (0.1f + back + 0.012f * groove) - 1.75f * x * x}, jaw);
            });
        };
        teeth(bite + u * 0.22f, bite - u * 0.08f, 0.0f, 0.0f);
        teeth(bite - u * 0.03f, bite - u * 0.19f, 0.06f, 1.0f);
        wear.sheet(16, 12, 5, [&](int i, int j, float& tone) {
            tone = 0.3f;
            const float turn = 2.0f * kPi * i / 16, up = j / 12.0f * kPi;
            return face.at({std::sin(up) * std::sin(turn) * u * 0.27f, bite - u * 0.17f + std::cos(up) * u * 0.1f,
                            face.mouth.z - u * 0.55f + std::sin(up) * std::cos(turn) * u * 0.38f}, 0.96f);
        });
    }

    for (int i = 0; i < skinCount; ++i) {
        if (rest[i].y < face.throat - u * 1.5f) continue;
        points[i] = face.at(rest[i], skin.jaw[i]);
        // A lash line along the upper lid.
        const Vec3 off = Vec3{std::fabs(rest[i].x), rest[i].y, rest[i].z} - face.eye;
        const float far = length(off) / face.ball;
        float lash = 0.0f;
        if (far < 1.3f && off.z > -face.ball * 0.1f && off.y > -face.ball * 0.05f) {
            const float across = std::clamp(off.x / face.ball, -1.0f, 1.0f);
            const float edge = 0.23f * std::sqrt(1.0f - across * across);
            lash = 0.6f * (1.0f - ease(0.02f, 0.13f, std::atan2(off.y, off.z) - edge));
        }
        tones[i] = std::max(skin.inside[i] * kMouth, lash);
    }
    // Normals from the faces, now that everything is in place.
    HumanMesh& mesh = wear.mesh;
    for (size_t i = 0; i + 2 < mesh.indices.size(); i += 3) {
        const uint32_t a = mesh.indices[i], b = mesh.indices[i + 1], c = mesh.indices[i + 2];
        const Vec3 n = cross(mesh.positions[b] - mesh.positions[a], mesh.positions[c] - mesh.positions[a]);
        for (const uint32_t k : {a, b, c}) mesh.normals[k] = mesh.normals[k] + n;
    }
    for (Vec3& n : mesh.normals) n = normalize(n);
    return std::move(wear.mesh);
}

}  // namespace cappuccino
