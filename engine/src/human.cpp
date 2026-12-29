#include "human.h"

#include <algorithm>
#include <array>
#include <cstring>
#include <unordered_map>

#include "human_data.h"

namespace cappuccino {
namespace {

constexpr float kPi = 3.14159265f;
constexpr float kHeads = 7.5f;  // How many heads tall a figure stands.

// Markers in kHumanMarkerPlaces.
enum HumanJoint {
    kPelvisAt, kSpineLow, kSpineHigh, kNeckAt, kHeadAt, kCrownAt, kClavicleAt, kShoulderAt, kElbowAt, kWristAt,
    kFingerAt,  // Five fingers from the thumb, four points each.
    kHipAt = kFingerAt + 20, kKneeAt, kAnkleAt, kBallAt, kToeAt,
};

// Bones, as bake_human.cpp lists them. A root goes half way with its limb, to round the shoulder
// and hip. Twisting bones have a start, which only swings, and an end,
// which turns all the way with the next joint.
enum HumanBone {
    kPelvis, kLumbar, kChest, kNeck, kHead, kSideBones,
};
enum SideBone {
    kClavicle, kUpperArmRoot, kUpperArm, kUpperArmEnd, kForearm, kForearmEnd, kHand,
    kFingers,  // Five fingers from the thumb, three bones each.
    kThighRoot = kFingers + 15, kThigh, kThighEnd, kShin, kFoot, kToes, kBonesPerSide,
};
constexpr int kBones = kSideBones + kBonesPerSide * 2;

struct Quat {
    float w = 1.0f, x = 0.0f, y = 0.0f, z = 0.0f;
};
Quat operator*(Quat a, Quat b) {
    return {a.w * b.w - a.x * b.x - a.y * b.y - a.z * b.z, a.w * b.x + a.x * b.w + a.y * b.z - a.z * b.y,
            a.w * b.y - a.x * b.z + a.y * b.w + a.z * b.x, a.w * b.z + a.x * b.y - a.y * b.x + a.z * b.w};
}
Quat inverse(Quat q) { return {q.w, -q.x, -q.y, -q.z}; }
Quat unit(Quat q) {
    const float k = 1.0f / std::sqrt(q.w * q.w + q.x * q.x + q.y * q.y + q.z * q.z);
    return {q.w * k, q.x * k, q.y * k, q.z * k};
}
Vec3 turn(Quat q, Vec3 v) {
    const Vec3 u{q.x, q.y, q.z};
    const Vec3 t = cross(u, v) * 2.0f;
    return v + t * q.w + cross(u, t);
}
Quat about(Vec3 axis, float angle) {
    const Vec3 n = normalize(axis) * std::sin(angle * 0.5f);
    return {std::cos(angle * 0.5f), n.x, n.y, n.z};
}
// Part of a turn: 0 is none of it, 1 all of it.
Quat partly(Quat q, float share) {
    if (q.w < 0.0f) q = {-q.w, -q.x, -q.y, -q.z};
    const float angle = 2.0f * std::acos(std::clamp(q.w, -1.0f, 1.0f));
    return angle < 1e-4f ? Quat{} : about({q.x, q.y, q.z}, angle * share);
}
Quat between(Quat a, Quat b, float share) { return partly(b * inverse(a), share) * a; }
float angleOf(Quat q) { return 2.0f * std::acos(std::clamp(std::fabs(q.w), 0.0f, 1.0f)); }
// The shortest turn that takes one direction to another.
Quat swing(Vec3 from, Vec3 to) {
    from = normalize(from);
    to = normalize(to);
    const float d = dot(from, to);
    if (d < -0.9999f) return about(std::fabs(from.x) < 0.9f ? cross(from, {1, 0, 0}) : cross(from, {0, 1, 0}), kPi);
    const Vec3 c = cross(from, to);
    return unit({1.0f + d, c.x, c.y, c.z});
}
// The turn whose axes are x, y, and z, which are square to each other.
Quat fromAxes(Vec3 x, Vec3 y, Vec3 z) {
    const float trace = x.x + y.y + z.z;
    if (trace > 0.0f) {
        const float s = std::sqrt(trace + 1.0f) * 2.0f;
        return unit({s * 0.25f, (y.z - z.y) / s, (z.x - x.z) / s, (x.y - y.x) / s});
    }
    if (x.x > y.y && x.x > z.z) {
        const float s = std::sqrt(1.0f + x.x - y.y - z.z) * 2.0f;
        return unit({(y.z - z.y) / s, s * 0.25f, (y.x + x.y) / s, (z.x + x.z) / s});
    }
    if (y.y > z.z) {
        const float s = std::sqrt(1.0f + y.y - x.x - z.z) * 2.0f;
        return unit({(z.x - x.z) / s, (y.x + x.y) / s, s * 0.25f, (z.y + y.z) / s});
    }
    const float s = std::sqrt(1.0f + z.z - x.x - y.y) * 2.0f;
    return unit({(x.y - y.x) / s, (z.x + x.z) / s, (z.y + y.z) / s, s * 0.25f});
}
Vec3 squared(Vec3 v, Vec3 to) { return normalize(v - to * dot(v, to)); }
// The turn that takes direction a and the side sa to direction b and the side sb.
Quat align(Vec3 a, Vec3 sa, Vec3 b, Vec3 sb) {
    a = normalize(a);
    b = normalize(b);
    sa = squared(sa, a);
    sb = squared(sb, b);
    return fromAxes(sb, b, cross(sb, b)) * inverse(fromAxes(sa, a, cross(sa, a)));
}
float ramp(float low, float high, float v) {
    const float t = std::clamp((v - low) / (high - low), 0.0f, 1.0f);
    return t * t * (3.0f - 2.0f * t);
}

const uint8_t* bytes() { return reinterpret_cast<const uint8_t*>(kHumanData); }
const int16_t* restPoints(int body) {
    return reinterpret_cast<const int16_t*>(bytes()) + static_cast<size_t>(body) * kHumanVertices * 3;
}
const uint16_t* restFaces() { return reinterpret_cast<const uint16_t*>(restPoints(2)); }
const uint8_t* restWeights() { return reinterpret_cast<const uint8_t*>(restFaces() + kHumanFaces * 4); }

struct Skeleton {
    int body;
    std::array<Quat, kBones> turns;   // How far each bone turns from rest.
    std::array<Vec3, kBones> places;  // Where each bone's joint lands.
    std::array<Vec3, kBones> rests;   // Where it starts.

    Vec3 marker(int joint, int side = 1) const {
        const float* p = kHumanMarkerPlaces[body][joint];
        return {p[0] * side, p[1], p[2]};
    }
    void set(int bone, Quat q, Vec3 rest, Vec3 place) {
        turns[bone] = q;
        rests[bone] = rest;
        places[bone] = place;
    }
    // Hangs a bone from another at a rest point both share.
    Vec3 hang(int bone, int parent, Vec3 rest, Quat q) {
        const Vec3 place = places[parent] + turn(turns[parent], rest - rests[parent]);
        set(bone, q, rest, place);
        return place;
    }
};

struct Curl {
    float thumb[3];   // Across the palm, then its two bends.
    float finger[4][3];
    float spread;     // How far the fingers fan out, in radians.
};
// Bends in degrees, on top of the hand at rest.
constexpr Curl kCurls[kHandPoses] = {
    {{8, 8, 12}, {{12, 16, 8}, {17, 21, 11}, {22, 25, 13}, {26, 26, 14}}, -0.05f},
    {{-10, -6, -4}, {{-8, -8, -4}, {-6, -8, -4}, {-6, -8, -4}, {-6, -8, -4}}, 0.07f},
    {{34, 30, 44}, {{66, 74, 34}, {66, 76, 36}, {66, 76, 36}, {66, 74, 34}}, -0.13f},
    {{36, 36, 44}, {{-4, -4, 0}, {64, 76, 36}, {66, 76, 36}, {66, 74, 34}}, -0.09f},
    {{26, 6, 16}, {{34, 34, 20}, {38, 38, 22}, {44, 40, 22}, {48, 40, 22}}, -0.03f},
};

void poseHand(Skeleton& bones, int side, HandPose pose) {
    const int base = kSideBones + (side > 0 ? 0 : kBonesPerSide);
    const Curl& curl = kCurls[static_cast<int>(pose)];
    const auto at = [&](int finger, int part) { return bones.marker(kFingerAt + finger * 4 + part, side); };
    const Vec3 wrist = bones.marker(kWristAt, side);
    // The way the palm faces, and across it from the index to the little finger.
    const Vec3 across = normalize(at(4, 0) - at(1, 0));
    const Vec3 along = normalize(at(2, 0) - wrist);
    Vec3 palm = squared(cross(across, along), along);
    Vec3 bend;
    for (int finger = 1; finger < 5; ++finger) {
        bend = bend + normalize(at(finger, 3) - at(finger, 2)) - normalize(at(finger, 1) - at(finger, 0));
    }
    if (dot(bend, palm) < 0.0f) palm = palm * -1.0f;
    constexpr float kDegree = kPi / 180.0f;
    for (int finger = 0; finger < 5; ++finger) {
        Quat q = bones.turns[base + kHand];
        int parent = base + kHand;
        const Vec3 pointing = normalize(at(finger, 3) - at(finger, 0));
        // Fingers bend toward the palm; the thumb bends across it.
        Vec3 hinge = normalize(cross(pointing, palm));
        if (finger == 0) {
            const Vec3 toward = squared(at(3, 0) + palm * 0.55f - at(0, 1), pointing);
            hinge = normalize(cross(pointing, toward));
        } else {
            const float fan = (finger - 2.5f) * curl.spread;
            q = q * about(cross(along, across), fan);
        }
        for (int part = 0; part < 3; ++part) {
            const float bent = finger == 0 ? curl.thumb[part] : curl.finger[finger - 1][part];
            q = q * about(hinge, bent * kDegree);
            const int bone = base + kFingers + finger * 3 + part;
            bones.hang(bone, parent, at(finger, part), q);
            parent = bone;
        }
    }
}

Skeleton atRest(int body) {
    Skeleton bones;
    bones.body = body;
    for (int bone = 0; bone < kBones; ++bone) bones.set(bone, {}, {}, {});
    for (const int side : {1, -1}) {
        const int base = kSideBones + (side > 0 ? 0 : kBonesPerSide);
        const Vec3 wrist = bones.marker(kWristAt, side);
        bones.set(base + kHand, {}, wrist, wrist);
    }
    return bones;
}

// A limb's two bones, from the way they point. The joint between them is a hinge, so its bend
// also says how far the upper bone has rolled.
struct Limb {
    Quat swung, upper, lower;
};
Limb poseLimb(Quat parent, Vec3 upperRest, Vec3 lowerRest, Vec3 hingeRest, Vec3 upper, Vec3 lower) {
    Limb limb;
    limb.swung = swing(turn(parent, upperRest), upper) * parent;
    const Vec3 easy = squared(turn(limb.swung, hingeRest), normalize(upper));
    const Vec3 bent = cross(normalize(upper), normalize(lower));
    const float bend = length(bent);
    // Nearly straight, the hinge can't be told from the bend.
    float sure = ramp(0.12f, 0.45f, bend);
    if (dot(easy, bent) < 0.0f && bend < 0.35f) sure = 0.0f;
    const Vec3 hinge = squared(easy * (1.0f - sure) + normalize(bent) * sure, normalize(upper));
    limb.upper = align(upperRest, hingeRest, upper, hinge);
    limb.lower = align(lowerRest, hingeRest, lower, hinge);
    return limb;
}

Skeleton posed(int body, const float* joints) {
    Skeleton bones = atRest(body);
    const auto joint = [joints](int i) { return Vec3{joints[i * 3], joints[i * 3 + 1], joints[i * 3 + 2]}; };
    const auto frame = [](Vec3 across, Vec3 up) {
        const Vec3 y = normalize(up);
        const Vec3 x = squared(across, y);
        return fromAxes(x, y, cross(x, y));
    };
    const Vec3 spine = joint(2) - joint(9);
    Quat pelvis = frame(joint(10) - joint(13), spine);
    Quat chest = frame(joint(3) - joint(6), spine);
    // Thighs raised high tuck the pelvis under and round the back.
    float raised = 0.0f;
    for (const int hip : {10, 13}) {
        const Vec3 thigh = turn(inverse(pelvis), normalize(joint(hip + 1) - joint(hip)));
        raised += std::atan2(thigh.z, -thigh.y) * 0.5f;
    }
    const float tuck = std::clamp((raised - 0.5f) * 0.32f, 0.0f, 0.5f);
    pelvis = pelvis * about({1, 0, 0}, -tuck);
    chest = chest * about({1, 0, 0}, tuck * 0.55f);

    const Vec3 root = bones.marker(kPelvisAt);
    bones.set(kPelvis, pelvis, root, {});
    bones.hang(kLumbar, kPelvis, bones.marker(kSpineLow), between(pelvis, chest, 0.5f));
    bones.hang(kChest, kLumbar, bones.marker(kSpineHigh), chest);
    const Quat head = frame(turn(chest, {1, 0, 0}), joint(0) - joint(1));
    bones.hang(kNeck, kChest, bones.marker(kNeckAt), between(chest, head, 0.45f));
    bones.hang(kHead, kNeck, bones.marker(kHeadAt), head);

    float ground = 1e9f;
    for (const int ankle : {12, 15}) ground = std::min(ground, joint(ankle).y);
    for (const int side : {1, -1}) {
        const int base = kSideBones + (side > 0 ? 0 : kBonesPerSide);
        const auto rest = [&](int marker) { return bones.marker(marker, side); };
        // The arm. Its shoulder rises with it.
        const int shoulder = side > 0 ? 3 : 6;
        const Vec3 upper = joint(shoulder + 1) - joint(shoulder), lower = joint(shoulder + 2) - joint(shoulder + 1);
        const Vec3 inChest = turn(inverse(chest), normalize(upper));
        const float lift = std::asin(std::clamp(inChest.y, -1.0f, 1.0f));
        const Quat clavicle = chest * about({0, 0, 1}, side * (0.62f * ramp(-0.3f, 1.3f, lift) - 0.03f)) *
                              about({0, 1, 0}, -side * 0.35f * std::clamp(inChest.z, -0.6f, 1.0f) * ramp(-1.5f, -0.3f, lift));
        bones.hang(base + kClavicle, kChest, rest(kClavicleAt), clavicle);
        const Vec3 upperRest = rest(kElbowAt) - rest(kShoulderAt), lowerRest = rest(kWristAt) - rest(kElbowAt);
        const Limb arm = poseLimb(clavicle, upperRest, lowerRest, cross(upperRest, lowerRest), upper, lower);
        bones.hang(base + kUpperArmRoot, base + kClavicle, rest(kShoulderAt), between(clavicle, arm.swung, 0.55f));
        bones.hang(base + kUpperArm, base + kClavicle, rest(kShoulderAt), arm.swung);
        bones.hang(base + kUpperArmEnd, base + kClavicle, rest(kShoulderAt), arm.upper);
        bones.hang(base + kForearm, base + kUpperArmEnd, rest(kElbowAt), arm.lower);
        // The thumb turns forward, as a hand hangs or reaches.
        const Quat hand = about(lower, side * -0.75f) * arm.lower;
        bones.hang(base + kForearmEnd, base + kUpperArmEnd, rest(kElbowAt), hand);
        bones.hang(base + kHand, base + kForearmEnd, rest(kWristAt), hand);
        poseHand(bones, side, HandPose::kRelaxed);

        // The leg. Its foot lies flat when it could be standing on it, and points when it can't.
        const int hip = side > 0 ? 10 : 13;
        const Vec3 thigh = joint(hip + 1) - joint(hip), shin = joint(hip + 2) - joint(hip + 1);
        const Vec3 thighRest = rest(kKneeAt) - rest(kHipAt), shinRest = rest(kAnkleAt) - rest(kKneeAt);
        const Limb leg = poseLimb(pelvis, thighRest, shinRest, {1, 0, 0}, thigh, shin);
        bones.hang(base + kThighRoot, kPelvis, rest(kHipAt), between(pelvis, leg.swung, 0.6f));
        bones.hang(base + kThigh, kPelvis, rest(kHipAt), leg.swung);
        bones.hang(base + kThighEnd, kPelvis, rest(kHipAt), leg.upper);
        bones.hang(base + kShin, base + kThighEnd, rest(kKneeAt), leg.lower);
        const Vec3 down = normalize(shin);
        const Quat level = frame(turn(leg.lower, {1, 0, 0}) - Vec3{0, turn(leg.lower, {1, 0, 0}).y, 0}, {0, 1, 0});
        Quat bent = inverse(leg.lower) * level;
        const float reach = angleOf(bent);
        if (reach > 0.75f) bent = partly(bent, 0.75f / reach);
        const float standing = ramp(0.25f, 0.6f, -down.y) * (1.0f - ramp(0.35f, 0.9f, joint(hip + 2).y - ground));
        const Quat pointed = about({1, 0, 0}, 0.4f + 0.35f * (1.0f - ramp(0.0f, 0.6f, -down.y)));
        const Quat foot = leg.lower * between(pointed, bent, standing);
        bones.hang(base + kFoot, base + kShin, rest(kAnkleAt), foot);
        bones.hang(base + kToes, base + kFoot, rest(kBallAt), foot);
    }
    return bones;
}

// Moves the rest mesh with the bones, blending turns as dual quaternions so joints keep their volume.
std::vector<Vec3> skin(const Skeleton& bones) {
    std::array<Quat, kBones> moves;
    for (int bone = 0; bone < kBones; ++bone) {
        const Quat q = bones.turns[bone];
        const Vec3 t = bones.places[bone] - turn(q, bones.rests[bone]);
        const Quat d = Quat{0, t.x, t.y, t.z} * q;
        moves[bone] = {d.w * 0.5f, d.x * 0.5f, d.y * 0.5f, d.z * 0.5f};
    }
    const int16_t* points = restPoints(bones.body);
    const uint8_t* weights = restWeights();
    std::vector<Vec3> out(kHumanVertices);
    for (int i = 0; i < kHumanVertices; ++i) {
        const Vec3 p = Vec3{static_cast<float>(points[i * 3]), static_cast<float>(points[i * 3 + 1]),
                            static_cast<float>(points[i * 3 + 2])} * kHumanScale;
        const uint8_t* w = weights + i * 8;
        const Quat first = bones.turns[w[0]];
        Quat q{0, 0, 0, 0}, d{0, 0, 0, 0};
        for (int k = 0; k < 4; ++k) {
            const Quat r = bones.turns[w[k]], m = moves[w[k]];
            float share = w[k + 4];
            if (r.w * first.w + r.x * first.x + r.y * first.y + r.z * first.z < 0.0f) share = -share;
            q = {q.w + r.w * share, q.x + r.x * share, q.y + r.y * share, q.z + r.z * share};
            d = {d.w + m.w * share, d.x + m.x * share, d.y + m.y * share, d.z + m.z * share};
        }
        const float size = std::sqrt(q.w * q.w + q.x * q.x + q.y * q.y + q.z * q.z);
        q = {q.w / size, q.x / size, q.y / size, q.z / size};
        d = {d.w / size, d.x / size, d.y / size, d.z / size};
        const Quat t = d * inverse(q);
        out[i] = turn(q, p) + Vec3{t.x, t.y, t.z} * 2.0f;
        // Around the shoulder that swells as the arm goes up, so there it leans toward plain
        // averaging, which draws the skin in instead. The back of a bent knee does too, a little.
        float shoulder = 0.0f, thigh = 0.0f, shin = 0.0f;
        Vec3 plain;
        for (int k = 0; k < 4; ++k) {
            const int bone = w[k], part = bone < kSideBones ? -1 : (bone - kSideBones) % kBonesPerSide;
            const float share = w[k + 4] / 255.0f;
            if (part == kClavicle || part == kUpperArmRoot || part == kUpperArm) shoulder += share;
            if (part == kThigh || part == kThighEnd) thigh += share;
            if (part == kShin) shin += share;
            plain = plain + (bones.places[bone] + turn(bones.turns[bone], p - bones.rests[bone])) * share;
        }
        const float lean = std::max(ramp(0.0f, 0.35f, shoulder) * 0.85f, std::min(thigh, shin) * 1.1f);
        out[i] = out[i] * (1.0f - lean) + plain * lean;
    }
    return out;
}

using Quad = std::array<uint32_t, 4>;

std::vector<Quad> facesWhere(auto keep) {
    std::vector<Quad> faces;
    const uint16_t* all = restFaces();
    for (int f = 0; f < kHumanFaces; ++f) {
        const Quad face{all[f * 4], all[f * 4 + 1], all[f * 4 + 2], all[f * 4 + 3]};
        if (keep(face)) faces.push_back(face);
    }
    return faces;
}

// One round of Catmull-Clark: every face becomes four and the surface rounds off.
void subdivide(std::vector<Vec3>& points, std::vector<Quad>& faces) {
    struct Edge {
        uint32_t a, b;
        Vec3 centers;
        int faces;
    };
    std::vector<Edge> edges;
    std::unordered_map<uint64_t, uint32_t> found;
    found.reserve(faces.size() * 3);
    std::vector<std::array<uint32_t, 4>> sides(faces.size());
    std::vector<Vec3> centers(faces.size());
    struct Around {
        Vec3 centers, middles, rim;
        int faces = 0, edges = 0, rims = 0;
    };
    std::vector<Around> around(points.size());
    for (size_t f = 0; f < faces.size(); ++f) {
        const Quad& q = faces[f];
        centers[f] = (points[q[0]] + points[q[1]] + points[q[2]] + points[q[3]]) * 0.25f;
        for (int k = 0; k < 4; ++k) {
            const uint32_t a = q[k], b = q[(k + 1) % 4];
            const uint64_t key = static_cast<uint64_t>(std::min(a, b)) << 32 | std::max(a, b);
            const auto [it, added] = found.try_emplace(key, static_cast<uint32_t>(edges.size()));
            if (added) edges.push_back({a, b, {}, 0});
            Edge& edge = edges[it->second];
            edge.centers = edge.centers + centers[f];
            edge.faces++;
            sides[f][k] = it->second;
            around[a].centers = around[a].centers + centers[f];
            around[a].faces++;
        }
    }
    const uint32_t firstEdge = static_cast<uint32_t>(points.size());
    const uint32_t firstCenter = firstEdge + static_cast<uint32_t>(edges.size());
    std::vector<Vec3> next(points);
    for (const Edge& edge : edges) {
        const Vec3 middle = (points[edge.a] + points[edge.b]) * 0.5f;
        next.push_back(edge.faces == 2 ? middle * 0.5f + edge.centers * 0.25f : middle);
        for (const uint32_t end : {edge.a, edge.b}) {
            around[end].middles = around[end].middles + middle;
            around[end].edges++;
            if (edge.faces != 2) {
                around[end].rim = around[end].rim + middle;
                around[end].rims++;
            }
        }
    }
    next.insert(next.end(), centers.begin(), centers.end());
    for (size_t i = 0; i < points.size(); ++i) {
        const Around& it = around[i];
        if (it.faces == 0) continue;
        if (it.rims >= 2) {
            next[i] = points[i] * 0.5f + it.rim * (0.5f / it.rims);
        } else {
            const float n = static_cast<float>(it.edges);
            next[i] = (it.centers * (1.0f / it.faces) + it.middles * (2.0f / n) + points[i] * (n - 3.0f)) * (1.0f / n);
        }
    }
    std::vector<Quad> smaller;
    smaller.reserve(faces.size() * 4);
    for (size_t f = 0; f < faces.size(); ++f) {
        for (int k = 0; k < 4; ++k) {
            smaller.push_back({faces[f][k], firstEdge + sides[f][k], firstCenter + static_cast<uint32_t>(f),
                               firstEdge + sides[f][(k + 3) % 4]});
        }
    }
    points = std::move(next);
    faces = std::move(smaller);
}

HumanMesh finish(const std::vector<Vec3>& points, const std::vector<Quad>& faces) {
    HumanMesh mesh;
    std::vector<uint32_t> renamed(points.size(), UINT32_MAX);
    const auto name = [&](uint32_t i) {
        if (renamed[i] == UINT32_MAX) {
            renamed[i] = static_cast<uint32_t>(mesh.positions.size());
            mesh.positions.push_back(points[i]);
        }
        return renamed[i];
    };
    for (const Quad& q : faces) {
        const uint32_t a = name(q[0]), b = name(q[1]), c = name(q[2]), d = name(q[3]);
        mesh.indices.insert(mesh.indices.end(), {a, b, c, a, c, d});
    }
    mesh.normals.resize(mesh.positions.size());
    for (size_t i = 0; i + 2 < mesh.indices.size(); i += 3) {
        const uint32_t a = mesh.indices[i], b = mesh.indices[i + 1], c = mesh.indices[i + 2];
        const Vec3 n = cross(mesh.positions[b] - mesh.positions[a], mesh.positions[c] - mesh.positions[a]);
        for (const uint32_t k : {a, b, c}) mesh.normals[k] = mesh.normals[k] + n;
    }
    for (Vec3& n : mesh.normals) n = normalize(n);
    return mesh;
}

// Cuts away what's below a plane and closes the cut with a flat face.
void cut(HumanMesh& mesh, Vec3 through, Vec3 up) {
    const auto height = [&](uint32_t i) { return dot(mesh.positions[i] - through, up); };
    const auto cross_ = [&](uint32_t in, uint32_t out) {
        const float a = height(in), b = height(out);
        const float t = a / (a - b);
        mesh.positions.push_back(mesh.positions[in] + (mesh.positions[out] - mesh.positions[in]) * t);
        mesh.normals.push_back(normalize(mesh.normals[in] * (1.0f - t) + mesh.normals[out] * t));
        return static_cast<uint32_t>(mesh.positions.size()) - 1;
    };
    std::vector<uint32_t> kept;
    std::vector<std::pair<uint32_t, uint32_t>> rim;
    for (size_t i = 0; i + 2 < mesh.indices.size(); i += 3) {
        uint32_t t[3] = {mesh.indices[i], mesh.indices[i + 1], mesh.indices[i + 2]};
        int inside = 0;
        for (const uint32_t v : t) inside += height(v) >= 0.0f;
        if (inside == 3) kept.insert(kept.end(), {t[0], t[1], t[2]});
        if (inside == 0 || inside == 3) continue;
        // Starts from the corner that's alone on its side.
        while ((height(t[0]) >= 0.0f) != (inside == 1) || (height(t[1]) >= 0.0f) == (inside == 1)
               || (height(t[2]) >= 0.0f) == (inside == 1)) {
            std::rotate(t, t + 1, t + 3);
        }
        if (inside == 1) {
            const uint32_t b = cross_(t[0], t[1]), c = cross_(t[0], t[2]);
            kept.insert(kept.end(), {t[0], b, c});
            rim.push_back({b, c});
        } else {
            const uint32_t b = cross_(t[1], t[0]), c = cross_(t[2], t[0]);
            kept.insert(kept.end(), {b, t[1], t[2], b, t[2], c});
            rim.push_back({c, b});
        }
    }
    if (!rim.empty()) {
        Vec3 middle;
        for (const auto& [a, b] : rim) middle = middle + mesh.positions[a] + mesh.positions[b];
        const uint32_t center = static_cast<uint32_t>(mesh.positions.size());
        const Vec3 flat = up * -1.0f;
        mesh.positions.push_back(middle * (0.5f / rim.size()));
        mesh.normals.push_back(flat);
        for (const auto& [a, b] : rim) {
            const uint32_t base = static_cast<uint32_t>(mesh.positions.size());
            for (const uint32_t k : {a, b}) {
                mesh.positions.push_back(Vec3(mesh.positions[k]));
                mesh.normals.push_back(flat);
            }
            kept.insert(kept.end(), {center, base + 1, base});
        }
    }
    // Leaves out the points that were cut away, so they don't count toward the model's size.
    HumanMesh whole;
    std::vector<uint32_t> renamed(mesh.positions.size(), UINT32_MAX);
    for (const uint32_t i : kept) {
        if (renamed[i] == UINT32_MAX) {
            renamed[i] = static_cast<uint32_t>(whole.positions.size());
            whole.positions.push_back(mesh.positions[i]);
            whole.normals.push_back(mesh.normals[i]);
        }
        whole.indices.push_back(renamed[i]);
    }
    mesh = std::move(whole);
}

}  // namespace

// What brings a body to kHeads heads tall.
static float headUnits(const Skeleton& bones) {
    return kHeads / (bones.marker(kCrownAt).y - bones.marker(kBallAt).y + 0.1f);
}

void humanJoints(int body, const float* joints, Vec3* places) {
    const Skeleton bones = posed(body, joints);
    places[0] = bones.places[kHead] + turn(bones.turns[kHead], bones.marker(kCrownAt) - bones.rests[kHead]);
    places[1] = bones.places[kHead];
    places[2] = bones.places[kNeck];
    places[9] = bones.places[kPelvis];
    for (const int side : {1, -1}) {
        const int base = kSideBones + (side > 0 ? 0 : kBonesPerSide), arm = side > 0 ? 3 : 6, leg = side > 0 ? 10 : 13;
        places[arm] = bones.places[base + kUpperArmRoot];
        places[arm + 1] = bones.places[base + kForearm];
        places[arm + 2] = bones.places[base + kHand];
        places[leg] = bones.places[base + kThighRoot];
        places[leg + 1] = bones.places[base + kShin];
        places[leg + 2] = bones.places[base + kFoot];
    }
    for (int i = 0; i < 16; ++i) places[i] = places[i] * headUnits(bones);
}

HumanMesh humanFigure(int body, const float* joints) {
    const Skeleton bones = posed(body, joints);
    std::vector<Vec3> points = skin(bones);
    for (Vec3& p : points) p = p * headUnits(bones);
    return finish(points, facesWhere([](const Quad&) { return true; }));
}

HumanMesh humanHead(int body) {
    const Skeleton bones = atRest(body);
    std::vector<Vec3> points = skin(bones);
    const Vec3 neck = bones.marker(kNeckAt);
    const float shoulder = bones.marker(kShoulderAt).x;
    std::vector<Quad> faces = facesWhere([&](const Quad& q) {
        const Vec3 p = points[q[0]];
        return p.y > neck.y - 1.0f && std::fabs(p.x) < shoulder;
    });
    subdivide(points, faces);
    HumanMesh mesh = finish(points, faces);
    cut(mesh, neck + Vec3{0, -0.12f, 0}, normalize({0, 1.0f, 0.3f}));
    return mesh;
}

HumanMesh humanHand(int body, HandPose pose) {
    Skeleton bones = atRest(body);
    poseHand(bones, -1, pose);
    std::vector<Vec3> points = skin(bones);
    const uint8_t* weights = restWeights();
    std::vector<Quad> faces = facesWhere([&](const Quad& q) {
        const int bone = weights[q[0] * 8] - kSideBones - kBonesPerSide;
        return bone >= kForearm && bone < kThighRoot;
    });
    subdivide(points, faces);
    HumanMesh mesh = finish(points, faces);
    const Vec3 wrist = bones.marker(kWristAt, -1), elbow = bones.marker(kElbowAt, -1);
    const Vec3 along = normalize(wrist - elbow);
    cut(mesh, wrist - along * 0.75f, along);
    // Stands it up with the palm toward you.
    const Vec3 index = bones.marker(kFingerAt + 4, -1), little = bones.marker(kFingerAt + 16, -1);
    const Quat upright = align(bones.marker(kFingerAt + 8, -1) - wrist, index - little, {0, 1, 0}, {1, 0, 0});
    for (Vec3& p : mesh.positions) p = turn(upright, p - wrist);
    for (Vec3& n : mesh.normals) n = turn(upright, n);
    return mesh;
}

}  // namespace cappuccino
