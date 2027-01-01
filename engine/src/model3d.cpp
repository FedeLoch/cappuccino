#include "model3d.h"

#include <algorithm>
#include <cmath>
#include <cstdlib>
#include <sstream>

namespace cappuccino {
namespace {

constexpr float kPi = 3.14159265f;
// A standing figure seven and a half heads tall, feet at zero.
constexpr float kStandard[kFigureJoints * 3] = {
    0.0f,   7.5f,  0.0f,    // head top
    0.0f,   6.5f,  0.05f,   // chin
    0.0f,   6.2f,  0.0f,    // neck
    0.9f,   6.0f,  0.0f,    // left shoulder
    1.0f,   4.6f,  -0.05f,  // left elbow
    1.05f,  3.45f, 0.05f,   // left wrist
    -0.9f,  6.0f,  0.0f,    // right shoulder
    -1.0f,  4.6f,  -0.05f,  // right elbow
    -1.05f, 3.45f, 0.05f,   // right wrist
    0.0f,   3.75f, 0.0f,    // pelvis
    0.5f,   3.6f,  0.0f,    // left hip
    0.52f,  1.8f,  0.05f,   // left knee
    0.5f,   0.25f, -0.05f,  // left ankle
    -0.5f,  3.6f,  0.0f,    // right hip
    -0.52f, 1.8f,  0.05f,   // right knee
    -0.5f,  0.25f, -0.05f,  // right ankle
};
// The figure's height in head units with its feet, so a figure keeps its size as it's posed.
constexpr float kFigureHeight = 7.6f;
constexpr size_t kMaxTriangles = 400000;
// Pixels worked on at once, so memory stays small however big the canvas is.
constexpr int kStripPixels = 1 << 20;

// Plaster under a studio light: warm where it's lit, a cool gray in shadow.
constexpr float kLit[3] = {0.985f, 0.965f, 0.93f};
constexpr float kShadow[3] = {0.52f, 0.53f, 0.595f};
constexpr float kDeep[3] = {0.25f, 0.235f, 0.27f};
constexpr float kLine[3] = {0.2f, 0.17f, 0.157f};
constexpr float kGuide[3] = {0.847f, 0.353f, 0.188f};

float ramp(float low, float high, float v) {
    const float t = std::clamp((v - low) / (high - low), 0.0f, 1.0f);
    return t * t * (3.0f - 2.0f * t);
}

// Turns points to face a view, puts them on screen, and goes back.
struct Camera {
    explicit Camera(const ModelView& from) : view(from) {
        cosYaw = std::cos(view.yaw), sinYaw = std::sin(view.yaw);
        cosPitch = std::cos(view.pitch), sinPitch = std::sin(view.pitch);
        const float flat = 1.0f - std::clamp(view.lens, 0.0f, 1.0f);
        distance = 1.4f + flat * flat * 30.0f;
    }
    Vec3 turn(Vec3 p) const {
        const float x = p.x * cosYaw + p.z * sinYaw, z = -p.x * sinYaw + p.z * cosYaw;
        return {x, p.y * cosPitch - z * sinPitch, p.y * sinPitch + z * cosPitch};
    }
    Vec3 back(Vec3 p) const {
        const float y = p.y * cosPitch + p.z * sinPitch, z = -p.y * sinPitch + p.z * cosPitch;
        return {p.x * cosYaw - z * sinYaw, y, p.x * sinYaw + z * cosYaw};
    }
    float near(float depth) const { return distance / std::max(distance - depth, 0.1f); }
    float screenX(Vec3 p) const { return view.centerX + view.size * p.x * near(p.z); }
    float screenY(Vec3 p) const { return view.centerY - view.size * p.y * near(p.z); }
    // The turned point that shows at a spot, at a given depth.
    Vec3 under(float x, float y, float depth) const {
        const float size = view.size * near(depth);
        return {(x - view.centerX) / size, (view.centerY - y) / size, depth};
    }
    ModelView view;
    float cosYaw, sinYaw, cosPitch, sinPitch, distance;
};

Vec3 rotated(Vec3 v, Vec3 axis, float angle) {
    const float c = std::cos(angle), s = std::sin(angle);
    return v * c + cross(axis, v) * s + axis * (dot(axis, v) * (1.0f - c));
}
// Turns v the way that brings one direction onto another.
Vec3 swung(Vec3 v, Vec3 from, Vec3 to) {
    from = normalize(from);
    to = normalize(to);
    const Vec3 axis = cross(from, to);
    const float size = length(axis), angle = std::atan2(size, dot(from, to));
    if (size < 1e-5f) return dot(from, to) > 0.0f ? v : v * -1.0f;
    return rotated(v, axis * (1.0f / size), angle);
}
// A bone pointing so its end shows as near a spot as its length lets it. Foreshortened, it leans
// toward you unless it already leans away.
Vec3 leaned(Vec3 now, Vec3 want) {
    const float size = length(now), flat = std::hypot(want.x, want.y);
    if (flat >= size) return Vec3{want.x, want.y, 0} * (size / flat);
    const float depth = std::sqrt(size * size - flat * flat);
    return {want.x, want.y, now.z < -0.18f * size ? -depth : depth};
}

bool isHuman(ModelShape shape) {
    return shape == ModelShape::kFigure || shape == ModelShape::kHead || shape == ModelShape::kHand;
}
// Whether one side of it can shade another.
bool castsOnItself(ModelShape shape) { return isHuman(shape) || shape == ModelShape::kImported || shape == ModelShape::kScene; }

// Fills a square map with the nearest of the triangles, seen along one direction.
void nearestAlong(const std::vector<Vec3>& points, const std::vector<uint32_t>& indices, int size, float reach,
                  Vec3 across, Vec3 up, Vec3 toward, std::vector<float>& map) {
    map.assign(static_cast<size_t>(size) * size, -1e9f);
    std::vector<Vec3> seen(points.size());
    const float scale = size * 0.5f / reach;
    for (size_t i = 0; i < points.size(); ++i) {
        seen[i] = {dot(points[i], across) * scale + size * 0.5f, dot(points[i], up) * scale + size * 0.5f,
                   dot(points[i], toward)};
    }
    for (size_t i = 0; i + 2 < indices.size(); i += 3) {
        const Vec3 a = seen[indices[i]], b = seen[indices[i + 1]], c = seen[indices[i + 2]];
        const float area = (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x);
        if (std::fabs(area) < 1e-9f) continue;
        const int x0 = std::max(0, static_cast<int>(std::ceil(std::min({a.x, b.x, c.x}) - 0.5f)));
        const int x1 = std::min(size - 1, static_cast<int>(std::floor(std::max({a.x, b.x, c.x}) - 0.5f)));
        const int y0 = std::max(0, static_cast<int>(std::ceil(std::min({a.y, b.y, c.y}) - 0.5f)));
        const int y1 = std::min(size - 1, static_cast<int>(std::floor(std::max({a.y, b.y, c.y}) - 0.5f)));
        for (int y = y0; y <= y1; ++y) {
            for (int x = x0; x <= x1; ++x) {
                const float px = x + 0.5f, py = y + 0.5f;
                const float w0 = ((b.x - px) * (c.y - py) - (b.y - py) * (c.x - px)) / area;
                const float w1 = ((c.x - px) * (a.y - py) - (c.y - py) * (a.x - px)) / area;
                const float w2 = 1.0f - w0 - w1;
                if (w0 < 0.0f || w1 < 0.0f || w2 < 0.0f) continue;
                float& spot = map[static_cast<size_t>(y) * size + x];
                spot = std::max(spot, a.z * w0 + b.z * w1 + c.z * w2);
            }
        }
    }
}

void axesFor(Vec3 toward, Vec3& across, Vec3& up) {
    across = normalize(cross(std::fabs(toward.y) < 0.9f ? Vec3{0, 1, 0} : Vec3{1, 0, 0}, toward));
    up = cross(toward, across);
}

int parseIndex(const std::string& token, size_t count) {
    const int value = std::atoi(token.c_str());
    if (value > 0) return value - 1;
    if (value < 0) return static_cast<int>(count) + value;
    return -1;
}

}  // namespace

bool ModelScene::fleshy() const { return isHuman(shape_) || (shape_ == ModelShape::kScene && isPeople(plan_.kind)); }

const float* standardPose() { return kStandard; }

ModelScene::ModelScene() {
    std::copy(kStandard, kStandard + kFigureJoints * 3, joints_);
    stale_ = true;
}

void ModelScene::setShape(ModelShape shape) {
    if (shape == shape_ || (shape == ModelShape::kImported && importedIndices_.empty())) return;
    shape_ = shape;
    stale_ = true;
}

void ModelScene::setBody(int body, HandPose hand) {
    body = std::clamp(body, 0, 1);
    hand = static_cast<HandPose>(std::clamp(static_cast<int>(hand), 0, kHandPoses - 1));
    if (isHuman(shape_) && (body != body_ || hand != hand_)) stale_ = true;
    body_ = body;
    hand_ = hand;
}

void ModelScene::setPlan(const ScenePlan& plan) {
    plan_ = plan;
    rough_ = true;  // Quick while a slider moves, until refine().
    if (shape_ == ModelShape::kScene) stale_ = true;
}

ModelScene ModelScene::toDrawOn(ModelShape shape) const {
    ModelScene scene = *this;
    scene.setShape(shape);
    // Light enough to follow a pencil.
    if (shape == ModelShape::kScene) scene.setPlan(plan_);
    return scene;
}

void ModelScene::setPose(const float* joints) {
    if (std::equal(joints, joints + kFigureJoints * 3, joints_)) return;
    std::copy(joints, joints + kFigureJoints * 3, joints_);
    pinned_ = false;
    if (shape_ == ModelShape::kFigure) stale_ = true;
}

void ModelScene::savePose(float* values) {
    if (stale_) rebuild();
    std::copy(joints_, joints_ + kFigureJoints * 3, values);
    values[kFigureJoints * 3] = middle_.x;
    values[kFigureJoints * 3 + 1] = middle_.y;
    values[kFigureJoints * 3 + 2] = middle_.z;
}

void ModelScene::restorePose(const float* values) {
    std::copy(values, values + kFigureJoints * 3, joints_);
    middle_ = {values[kFigureJoints * 3], values[kFigureJoints * 3 + 1], values[kFigureJoints * 3 + 2]};
    pinned_ = true;
    if (shape_ == ModelShape::kFigure) stale_ = true;
}

void ModelScene::jointSpots(const ModelView& view, float* spots) {
    if (stale_) rebuild();
    Vec3 places[kFigureJoints];
    humanJoints(body_, joints_, places);
    const Camera camera(view);
    for (int i = 0; i < kFigureJoints; ++i) {
        const Vec3 p = camera.turn((places[i] - middle_) * (1.0f / kFigureHeight));
        spots[i * 2] = camera.screenX(p);
        spots[i * 2 + 1] = camera.screenY(p);
    }
}

void ModelScene::refine() {
    if (rough_ && (isHuman(shape_) || shape_ == ModelShape::kScene)) stale_ = true;
    rough_ = false;
}

void ModelScene::dragJoint(const ModelView& view, int joint, float x, float y) {
    if (shape_ != ModelShape::kFigure || joint < 0 || joint >= kFigureJoints) return;
    if (stale_) rebuild();
    const Camera camera(view);
    const auto get = [&](int i) { return Vec3{joints_[i * 3], joints_[i * 3 + 1], joints_[i * 3 + 2]}; };
    const auto put = [&](int i, Vec3 p) {
        joints_[i * 3] = p.x;
        joints_[i * 3 + 1] = p.y;
        joints_[i * 3 + 2] = p.z;
    };
    // The shoulders ride along as an arm lifts, so it settles over a few rounds.
    for (int round = 0; round < 4; ++round) {
        Vec3 at[kFigureJoints];
        humanJoints(body_, joints_, at);
        for (Vec3& p : at) p = camera.turn((p - middle_) * (1.0f / kFigureHeight));
        const Vec3 want = camera.under(x, y, at[joint].z);
        // Turns a bone of the pose the way its place on screen turned.
        const auto follow = [&](int root, int end, Vec3 from, Vec3 to) {
            return swung(get(end) - get(root), camera.back(from), camera.back(to));
        };
        if (joint == 5 || joint == 8 || joint == 12 || joint == 15) {
            const int root = joint - 2, middle = joint - 1;
            const Vec3 upper = at[middle] - at[root], lower = at[joint] - at[middle], before = at[joint] - at[root];
            const float high = length(upper), low = length(lower);
            const float far = (high + low) * 0.999f, close = std::fabs(high - low) + high * 0.25f;
            Vec3 reach = want - at[root];
            const float flat = std::hypot(reach.x, reach.y);
            if (flat >= far) {
                reach = Vec3{reach.x, reach.y, 0} * (far / flat);
            } else if (length(reach) > far) {
                reach.z = std::copysign(std::sqrt(far * far - flat * flat), reach.z);
            } else if (length(reach) < close) {
                reach.z = std::copysign(std::sqrt(close * close - flat * flat), reach.z + 1e-4f);
            }
            const Vec3 way = normalize(reach);
            const float span = length(reach);
            // It keeps bending to the side it did. Straight, elbows go down and back, and knees forward.
            const Vec3 line = normalize(before);
            Vec3 side = upper - line * dot(upper, line);
            side = length(side) < high * 0.06f ? camera.turn(joint < 9 ? Vec3{0, -0.35f, -1} : Vec3{0, 0, 1}) : swung(side, before, reach);
            side = normalize(side - way * dot(side, way));
            const float along = (high * high - low * low + span * span) / (2.0f * span);
            const Vec3 bend = way * along + side * std::sqrt(std::max(high * high - along * along, 0.0f));
            const Vec3 first = follow(root, middle, upper, bend), second = follow(middle, joint, lower, reach - bend);
            put(middle, get(root) + first);
            put(joint, get(middle) + second);
        } else if (joint == 4 || joint == 7 || joint == 11 || joint == 14) {
            const Vec3 bone = at[joint] - at[joint - 1], tail = get(joint + 1) - get(joint);
            put(joint, get(joint - 1) + follow(joint - 1, joint, bone, leaned(bone, want - at[joint - 1])));
            put(joint + 1, get(joint) + tail);
        } else if (joint == 0) {
            const Vec3 head = at[0] - at[1];
            put(0, get(1) + follow(1, 0, head, leaned(head, want - at[1])));
        } else if (joint == 2) {
            const Vec3 spine = at[2] - at[9], next = leaned(spine, want - at[9]), hips = get(9);
            for (int i = 0; i < 9; ++i) put(i, hips + swung(get(i) - hips, camera.back(spine), camera.back(next)));
        } else if (joint == 3 || joint == 6) {
            const Vec3 axis = normalize(at[2] - at[9]), arm = at[joint] - at[9];
            const Vec3 path = cross(axis, arm - axis * dot(arm, axis));
            const Vec3 miss = want - at[joint];
            float angle = (miss.x * path.x + miss.y * path.y) /
                          (path.x * path.x + path.y * path.y + 0.05f * dot(path, path) + 1e-9f);
            // A torso only twists so far over the hips.
            const Vec3 hipLine = at[10] - at[13], line = at[3] - at[6];
            const float twist = std::atan2(dot(cross(hipLine, line), axis), dot(hipLine - axis * dot(hipLine, axis), line));
            angle = std::clamp(twist + std::clamp(angle, -0.5f, 0.5f), -1.0f, 1.0f) - twist;
            const Vec3 hips = get(9), around = camera.back(axis);
            for (int i = 3; i < 9; ++i) put(i, hips + rotated(get(i) - hips, around, angle));
        } else {
            return;
        }
    }
    pinned_ = true;
    rough_ = true;
    stale_ = true;
}

bool ModelScene::loadObj(const std::string& text) {
    std::vector<Vec3> positions;
    std::vector<uint32_t> indices;
    std::istringstream lines(text);
    std::string line;
    while (std::getline(lines, line) && indices.size() / 3 < kMaxTriangles) {
        std::istringstream words(line);
        std::string kind;
        words >> kind;
        if (kind == "v") {
            Vec3 point;
            words >> point.x >> point.y >> point.z;
            positions.push_back(point);
        } else if (kind == "f") {
            std::vector<int> face;
            std::string token;
            while (words >> token) {
                const int index = parseIndex(token.substr(0, token.find('/')), positions.size());
                if (index >= 0 && index < static_cast<int>(positions.size())) face.push_back(index);
            }
            // Faces with more corners become a fan of triangles.
            for (size_t i = 2; i < face.size(); ++i) {
                indices.insert(indices.end(), {static_cast<uint32_t>(face[0]), static_cast<uint32_t>(face[i - 1]),
                                               static_cast<uint32_t>(face[i])});
            }
        }
    }
    if (indices.empty()) return false;
    importedPositions_ = std::move(positions);
    importedIndices_ = std::move(indices);
    shape_ = ModelShape::kImported;
    stale_ = true;
    return true;
}

void ModelScene::addPoint(Vec3 position, Vec3 normal, Vec3 local, int part) {
    positions_.push_back(position);
    normals_.push_back(normal);
    local_.push_back(local);
    part_.push_back(static_cast<uint8_t>(part));
}

void ModelScene::addHuman(HumanMesh mesh) {
    positions_ = std::move(mesh.positions);
    normals_ = std::move(mesh.normals);
    indices_ = std::move(mesh.indices);
    local_.assign(positions_.size(), {});
    part_.assign(positions_.size(), 0);
}

void ModelScene::addScene(SceneMesh mesh) {
    positions_ = std::move(mesh.positions);
    normals_ = std::move(mesh.normals);
    indices_ = std::move(mesh.indices);
    part_ = std::move(mesh.parts);
    for (const float tone : mesh.tones) local_.push_back({tone, 0, 0});
}

void ModelScene::addSphere() {
    constexpr int kRings = 48, kSegments = 80;
    for (int ring = 0; ring <= kRings; ++ring) {
        const float theta = kPi * ring / kRings;
        for (int segment = 0; segment <= kSegments; ++segment) {
            const float phi = 2.0f * kPi * segment / kSegments;
            const Vec3 unit{std::sin(theta) * std::sin(phi), std::cos(theta), std::sin(theta) * std::cos(phi)};
            addPoint(unit * 0.5f, unit, unit, 0);
            if (ring == kRings || segment == kSegments) continue;
            const uint32_t a = ring * (kSegments + 1) + segment, b = a + kSegments + 1;
            indices_.insert(indices_.end(), {a, b, a + 1, a + 1, b, b + 1});
        }
    }
}

void ModelScene::addBox(Vec3 half, float bevel) {
    // Points across a face: close together over the rounded edges, none needed between.
    std::vector<float> steps;
    constexpr int kBevelSteps = 4;
    for (int i = 0; i <= kBevelSteps; ++i) steps.push_back(-std::tan(kPi / 4 * (kBevelSteps - i) / kBevelSteps));
    for (int i = 0; i <= kBevelSteps; ++i) steps.push_back(std::tan(kPi / 4 * i / kBevelSteps));
    const int count = static_cast<int>(steps.size());
    const Vec3 faces[6][3] = {
        {{1, 0, 0}, {0, 1, 0}, {0, 0, 1}},  {{-1, 0, 0}, {0, 0, 1}, {0, 1, 0}}, {{0, 1, 0}, {0, 0, 1}, {1, 0, 0}},
        {{0, -1, 0}, {1, 0, 0}, {0, 0, 1}}, {{0, 0, 1}, {1, 0, 0}, {0, 1, 0}},  {{0, 0, -1}, {0, 1, 0}, {1, 0, 0}},
    };
    const Vec3 inner{half.x - bevel, half.y - bevel, half.z - bevel};
    int part = 0;
    for (const auto& face : faces) {
        const uint32_t base = static_cast<uint32_t>(positions_.size());
        for (int i = 0; i < count; ++i) {
            for (int j = 0; j < count; ++j) {
                const Vec3 lean = normalize(face[0] + face[1] * steps[i] + face[2] * steps[j]);
                const Vec3 corner = face[0] + face[1] * (i > kBevelSteps ? 1.0f : -1.0f) + face[2] * (j > kBevelSteps ? 1.0f : -1.0f);
                addPoint(Vec3{corner.x * inner.x, corner.y * inner.y, corner.z * inner.z} + lean * bevel, lean, corner, part);
                if (i + 1 == count || j + 1 == count) continue;
                const uint32_t a = base + i * count + j;
                indices_.insert(indices_.end(), {a, a + count, a + count + 1, a, a + count + 1, a + 1});
            }
        }
        ++part;
    }
}

void ModelScene::addTurned(const std::vector<std::vector<Vec3>>& pieces) {
    constexpr int kSides = 96;
    int part = 0;
    for (const auto& piece : pieces) {
        const uint32_t base = static_cast<uint32_t>(positions_.size());
        const int count = static_cast<int>(piece.size());
        for (int i = 0; i < count; ++i) {
            // Square to the profile, from the way it runs at this point.
            const Vec3 run = piece[std::min(i + 1, count - 1)] - piece[std::max(i - 1, 0)];
            const Vec3 out = normalize({-run.y, run.x, 0});
            for (int side = 0; side <= kSides; ++side) {
                const float angle = 2.0f * kPi * side / kSides;
                const float s = std::sin(angle), c = std::cos(angle);
                addPoint({piece[i].x * s, piece[i].y, piece[i].x * c}, {out.x * s, out.y, out.x * c}, {}, part);
                if (i + 1 == count || side == kSides) continue;
                const uint32_t a = base + i * (kSides + 1) + side, b = a + kSides + 1;
                indices_.insert(indices_.end(), {a, b, a + 1, a + 1, b, b + 1});
            }
        }
        ++part;
    }
}

void ModelScene::addImported() {
    // Each corner is smoothed only with the faces around it that meet at a gentle angle, so a
    // low-poly model keeps its hard edges and a dense one stays round.
    const size_t triangles = importedIndices_.size() / 3;
    std::vector<Vec3> faces(triangles);
    std::vector<std::vector<uint32_t>> around(importedPositions_.size());
    for (size_t t = 0; t < triangles; ++t) {
        const Vec3 a = importedPositions_[importedIndices_[t * 3]];
        const Vec3 b = importedPositions_[importedIndices_[t * 3 + 1]];
        const Vec3 c = importedPositions_[importedIndices_[t * 3 + 2]];
        faces[t] = normalize(cross(b - a, c - a));
        for (int k = 0; k < 3; ++k) around[importedIndices_[t * 3 + k]].push_back(static_cast<uint32_t>(t));
    }
    constexpr float kSmoothCosine = 0.75f;
    for (size_t t = 0; t < triangles; ++t) {
        for (int k = 0; k < 3; ++k) {
            const uint32_t vertex = importedIndices_[t * 3 + k];
            Vec3 sum;
            for (const uint32_t other : around[vertex]) {
                if (dot(faces[other], faces[t]) > kSmoothCosine) sum = sum + faces[other];
            }
            indices_.push_back(static_cast<uint32_t>(positions_.size()));
            addPoint(importedPositions_[vertex], normalize(sum), {}, 0);
        }
    }
}

void ModelScene::rebuild() {
    stale_ = false;
    positions_.clear();
    normals_.clear();
    local_.clear();
    part_.clear();
    indices_.clear();
    // A quarter turn around a hard edge, so it catches the light as a real one does.
    const auto rounded = [](Vec3 center, float radius, float from, float to) {
        std::vector<Vec3> arc;
        for (int i = 0; i <= 5; ++i) {
            const float angle = from + (to - from) * i / 5;
            arc.push_back(center + Vec3{std::cos(angle), std::sin(angle), 0} * radius);
        }
        return arc;
    };
    const auto joined = [](std::vector<Vec3> a, const std::vector<Vec3>& b) {
        a.insert(a.end(), b.begin(), b.end());
        return a;
    };
    constexpr float kBevel = 0.012f;
    switch (shape_) {
        case ModelShape::kFigure:
            addHuman(humanFigure(body_, joints_));
            break;
        case ModelShape::kHead:
            addHuman(humanHead(body_));
            break;
        case ModelShape::kHand:
            addHuman(humanHand(body_, hand_));
            break;
        case ModelShape::kBox:
            addBox({0.5f, 0.5f, 0.5f}, kBevel);
            break;
        case ModelShape::kSphere:
            addSphere();
            break;
        case ModelShape::kCylinder: {
            const Vec3 top{0.35f - kBevel, 0.5f - kBevel, 0}, bottom{0.35f - kBevel, kBevel - 0.5f, 0};
            addTurned({joined({{0, 0.5f, 0}, {top.x * 0.98f, 0.5f, 0}}, rounded(top, kBevel, kPi / 2, kPi / 4)),
                       joined(rounded(top, kBevel, kPi / 4, 0), rounded(bottom, kBevel, 0, -kPi / 4)),
                       joined(rounded(bottom, kBevel, -kPi / 4, -kPi / 2), {{bottom.x * 0.98f, -0.5f, 0}, {0, -0.5f, 0}})});
            break;
        }
        case ModelShape::kCone: {
            const float slope = std::atan2(0.42f, 1.0f);  // How far its side leans out.
            const Vec3 bottom{0.42f - kBevel * 1.6f, kBevel - 0.5f, 0};
            addTurned({joined(rounded({0, 0.5f - kBevel, 0}, kBevel, kPi / 2, slope), rounded(bottom, kBevel, slope, -kPi / 4)),
                       joined(rounded(bottom, kBevel, -kPi / 4, -kPi / 2), {{bottom.x * 0.98f, -0.5f, 0}, {0, -0.5f, 0}})});
            break;
        }
        case ModelShape::kImported:
            addImported();
            break;
        case ModelShape::kScene:
            addScene(buildScene(plan_, !rough_));
            break;
    }
    fit();
    findOpenness();
}

void ModelScene::fit() {
    if (positions_.empty()) return;
    Vec3 low = positions_[0], high = positions_[0];
    for (const Vec3& point : positions_) {
        low = {std::min(low.x, point.x), std::min(low.y, point.y), std::min(low.z, point.z)};
        high = {std::max(high.x, point.x), std::max(high.y, point.y), std::max(high.z, point.z)};
    }
    if (!pinned_ || shape_ != ModelShape::kFigure) middle_ = (low + high) * 0.5f;
    const Vec3 extent = high - low;
    // The figure keeps one scale as it's posed; anything else fills its size.
    const float scale = shape_ == ModelShape::kFigure ? 1.0f / kFigureHeight
                                                       : 1.0f / std::max({extent.x, extent.y, extent.z, 1e-6f});
    for (Vec3& point : positions_) point = (point - middle_) * scale;
}

// Looks at the model from all around and counts, for each point, how often something is in the way.
// Creases and the places where parts nearly touch come out darker, whatever the light.
void ModelScene::findOpenness() {
    open_.assign(positions_.size(), 1.0f);
    if (!castsOnItself(shape_)) return;
    const int views = rough_ ? 8 : indices_.size() > 300000 ? 14 : 36;
    const int kSize = shape_ != ModelShape::kScene ? 224 : rough_ ? 256 : 448;
    constexpr float kNear = 0.006f;
    float reach = 0.0f;
    for (const Vec3& point : positions_) reach = std::max(reach, length(point));
    reach *= 1.02f;
    std::vector<float> seen(positions_.size(), 0.0f), possible(positions_.size(), 1e-4f);
    std::vector<float> map;
    for (int view = 0; view < views; ++view) {
        // Directions spread evenly over a ball.
        const float height = 1.0f - 2.0f * (view + 0.5f) / views;
        const float turn = view * 2.39996f;
        const float flat = std::sqrt(1.0f - height * height);
        const Vec3 toward{flat * std::cos(turn), height, flat * std::sin(turn)};
        Vec3 across, up;
        axesFor(toward, across, up);
        nearestAlong(positions_, indices_, kSize, reach, across, up, toward, map);
        const float scale = kSize * 0.5f / reach;
        for (size_t i = 0; i < positions_.size(); ++i) {
            const float facing = dot(normals_[i], toward);
            if (facing <= 0.05f) continue;
            const Vec3 p = positions_[i] + normals_[i] * (reach * 0.012f);
            const int x = std::clamp(static_cast<int>(dot(p, across) * scale + kSize * 0.5f), 0, kSize - 1);
            const int y = std::clamp(static_cast<int>(dot(p, up) * scale + kSize * 0.5f), 0, kSize - 1);
            possible[i] += facing;
            const float over = map[static_cast<size_t>(y) * kSize + x] - dot(p, toward);
            // Something far off hides less light than something close.
            seen[i] += facing * (over < kNear ? 1.0f : std::min(1.0f, over * 1.6f));
        }
    }
    for (size_t i = 0; i < positions_.size(); ++i) open_[i] = possible[i] < 0.5f ? 1.0f : seen[i] / possible[i];
}

void ModelScene::project(const ModelView& view, float scale, float offsetX, float offsetY,
                         std::vector<Projected>& out) const {
    const Camera camera(view);
    out.resize(positions_.size());
    for (size_t i = 0; i < positions_.size(); ++i) {
        const Vec3 p = camera.turn(positions_[i]);
        out[i] = {camera.screenX(p) * scale - offsetX, camera.screenY(p) * scale - offsetY,
                  p.z, p, camera.turn(normals_[i]), local_[i], open_[i]};
    }
}

static float lineWidth(const ModelView& view) {
    return view.style == 0 ? std::max(1.0f, view.size * 0.0016f) : std::max(1.3f, view.size * 0.0026f);
}

ModelScene::ShadowMap ModelScene::shadowFrom(const std::vector<Projected>& points, Vec3 light, int size) const {
    ShadowMap map;
    map.size = size;
    map.toward = light;
    axesFor(light, map.across, map.up);
    std::vector<Vec3> places(points.size());
    float reach = 0.0f;
    for (size_t i = 0; i < points.size(); ++i) {
        places[i] = points[i].place;
        reach = std::max(reach, length(places[i]));
    }
    map.reach = reach * 1.02f;
    nearestAlong(places, indices_, size, map.reach, map.across, map.up, light, map.nearest);
    return map;
}

// 1 where the light reaches, 0 in shadow, and between the two along a soft edge.
float ModelScene::ShadowMap::litAt(Vec3 place, Vec3 normal) const {
    if (size == 0) return 1.0f;
    const float texel = 2.0f * reach / size;
    const float graze = 1.0f - std::clamp(dot(normal, toward), 0.0f, 1.0f);
    const Vec3 p = place + normal * (texel * (1.5f + 2.5f * graze));
    const float x = dot(p, across) / texel + size * 0.5f - 0.5f, y = dot(p, up) / texel + size * 0.5f - 0.5f;
    const float depth = dot(p, toward) + texel;
    const int x0 = static_cast<int>(std::floor(x)), y0 = static_cast<int>(std::floor(y));
    const float fx = x - x0, fy = y - y0;
    float lit = 0.0f, total = 0.0f;
    constexpr int kSoft = 2;
    for (int dy = -kSoft; dy <= kSoft + 1; ++dy) {
        for (int dx = -kSoft; dx <= kSoft + 1; ++dx) {
            const float share = std::max(0.0f, kSoft + 1 - std::fabs(dx - fx)) * std::max(0.0f, kSoft + 1 - std::fabs(dy - fy));
            const int sx = x0 + dx, sy = y0 + dy;
            total += share;
            if (sx < 0 || sy < 0 || sx >= size || sy >= size || nearest[static_cast<size_t>(sy) * size + sx] <= depth) lit += share;
        }
    }
    return lit / total;
}

void ModelScene::bounds(const ModelView& view, int width, int height, int* box) {
    if (stale_) rebuild();
    std::vector<Projected> points;
    project(view, 1.0f, 0.0f, 0.0f, points);
    float left = 1e9f, top = 1e9f, right = -1e9f, bottom = -1e9f;
    for (const Projected& point : points) {
        left = std::min(left, point.x);
        top = std::min(top, point.y);
        right = std::max(right, point.x);
        bottom = std::max(bottom, point.y);
    }
    const float pad = lineWidth(view) + 2.0f;
    box[0] = std::clamp(static_cast<int>(std::floor(left - pad)), 0, width);
    box[1] = std::clamp(static_cast<int>(std::floor(top - pad)), 0, height);
    box[2] = std::clamp(static_cast<int>(std::ceil(right + pad)), 0, width);
    box[3] = std::clamp(static_cast<int>(std::ceil(bottom + pad)), 0, height);
    if (points.empty()) box[0] = box[1] = box[2] = box[3] = 0;
}

static Vec3 lightOf(const ModelView& view) {
    return normalize({std::cos(view.lightElevation) * std::cos(view.lightAzimuth),
                      std::cos(view.lightElevation) * std::sin(view.lightAzimuth), std::sin(view.lightElevation)});
}

void ModelScene::render(const ModelView& view, int width, int height, uint8_t* rgba) {
    if (stale_) rebuild();
    int box[4];
    bounds(view, width, height, box);
    const int boxWidth = box[2] - box[0];
    const int boxHeight = box[3] - box[1];
    if (boxWidth <= 0 || boxHeight <= 0) return;
    // Drawn at twice the size and averaged down for smooth edges, unless that's very large.
    const int scale = static_cast<int64_t>(boxWidth) * boxHeight <= 6'000'000 ? 2 : 1;
    ShadowMap shadow;
    if (view.style == 0 && castsOnItself(shape_)) {
        std::vector<Projected> points;
        project(view, 1.0f, 0.0f, 0.0f, points);
        shadow = shadowFrom(points, lightOf(view), std::clamp(static_cast<int>(view.size * 1.3f), 384, shape_ == ModelShape::kScene ? 2048 : 1400));
    }
    const int rows = std::max(8, kStripPixels / (boxWidth * scale * scale));
    for (int top = box[1]; top < box[3]; top += rows) {
        renderStrip(view, scale, shadow, rgba, width, box[0], top, box[2], std::min(top + rows, box[3]));
    }
}

void ModelScene::renderStrip(const ModelView& view, int scale, const ShadowMap& shadow, uint8_t* rgba, int width,
                             int left, int top, int right, int bottom) const {
    const float line = lineWidth(view) * scale;
    const int reach = std::max(1, static_cast<int>(std::lround(line * 0.5f)));
    const int margin = reach + 1;
    const int innerWidth = (right - left) * scale + margin * 2;
    const int innerHeight = (bottom - top) * scale + margin * 2;
    const size_t count = static_cast<size_t>(innerWidth) * innerHeight;
    // The triangle in front at each pixel, and where on it, so only what shows is shaded.
    std::vector<float> depth(count, -1e9f);
    std::vector<int32_t> front(count, -1);
    std::vector<Vec3> normal(count);

    std::vector<Projected> points;
    project(view, static_cast<float>(scale), static_cast<float>(left * scale - margin),
            static_cast<float>(top * scale - margin), points);
    const Vec3 light = lightOf(view);
    const bool imported = shape_ == ModelShape::kImported;
    const bool human = fleshy(), scene = shape_ == ModelShape::kScene, town = built();

    struct Spot {
        float w0, w1, w2;
    };
    const auto spotAt = [&](size_t triangle, int x, int y) {
        const Projected& a = points[indices_[triangle]];
        const Projected& b = points[indices_[triangle + 1]];
        const Projected& c = points[indices_[triangle + 2]];
        const float area = (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x);
        const float px = x + 0.5f, py = y + 0.5f;
        const float w0 = ((b.x - px) * (c.y - py) - (b.y - py) * (c.x - px)) / area;
        const float w1 = ((c.x - px) * (a.y - py) - (c.y - py) * (a.x - px)) / area;
        return Spot{w0, w1, 1.0f - w0 - w1};
    };

    for (size_t i = 0; i + 2 < indices_.size(); i += 3) {
        const Projected& a = points[indices_[i]];
        const Projected& b = points[indices_[i + 1]];
        const Projected& c = points[indices_[i + 2]];
        const float area = (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x);
        if (std::fabs(area) < 1e-9f) continue;
        const int x0 = std::max(0, static_cast<int>(std::floor(std::min({a.x, b.x, c.x}))));
        const int x1 = std::min(innerWidth - 1, static_cast<int>(std::ceil(std::max({a.x, b.x, c.x}))));
        const int y0 = std::max(0, static_cast<int>(std::floor(std::min({a.y, b.y, c.y}))));
        const int y1 = std::min(innerHeight - 1, static_cast<int>(std::ceil(std::max({a.y, b.y, c.y}))));
        for (int y = y0; y <= y1; ++y) {
            for (int x = x0; x <= x1; ++x) {
                const Spot at = spotAt(i, x, y);
                if (at.w0 < 0.0f || at.w1 < 0.0f || at.w2 < 0.0f) continue;
                const float z = a.depth * at.w0 + b.depth * at.w1 + c.depth * at.w2;
                const size_t index = static_cast<size_t>(y) * innerWidth + x;
                if (z <= depth[index]) continue;
                depth[index] = z;
                front[index] = static_cast<int32_t>(i);
                Vec3 n = normalize(a.normal * at.w0 + b.normal * at.w1 + c.normal * at.w2);
                // Imported faces may wind either way, so a normal facing away is turned around.
                if (imported && n.z < 0.0f) n = n * -1.0f;
                // Leaves and cloth are thin, so they show their other side too.
                if (scene && n.z < -0.15f) n = n * -1.0f;
                normal[index] = n;
            }
        }
    }

    // How strongly a line shows: 1 around the outside and where one part passes in front of
    // another, less along a fold or a hard edge.
    constexpr int kAcross[4][2] = {{1, 0}, {0, 1}, {1, 1}, {1, -1}};
    const float step = human ? 0.012f : 0.02f;
    const auto edge = [&](int x, int y) {
        const size_t index = static_cast<size_t>(y) * innerWidth + x;
        const bool covered = front[index] >= 0;
        float strength = 0.0f;
        for (const auto& way : kAcross) {
            size_t sides[2];
            int inside = 0;
            for (int k = 0; k < 2; ++k) {
                const int sign = k == 0 ? 1 : -1;
                const int nx = std::clamp(x + way[0] * reach * sign, 0, innerWidth - 1);
                const int ny = std::clamp(y + way[1] * reach * sign, 0, innerHeight - 1);
                sides[k] = static_cast<size_t>(ny) * innerWidth + nx;
                inside += front[sides[k]] >= 0;
            }
            if (covered ? inside < 2 : inside > 0) return 1.0f;
            if (!covered) continue;
            // A slope changes depth evenly to both sides; a step doesn't.
            const float jump = std::fabs(depth[sides[0]] + depth[sides[1]] - 2.0f * depth[index]);
            strength = std::max(strength, ramp(step * 0.6f, step * 1.4f, jump));
            for (const size_t side : sides) {
                if (part_[indices_[front[side]]] != part_[indices_[front[index]]]) strength = std::max(strength, view.style == 0 ? 0.3f : 1.0f);
            }
            const float fold = 1.0f - dot(normal[sides[0]], normal[sides[1]]);
            if (imported || town) strength = std::max(strength, ramp(0.25f, 0.45f, fold) * (view.style == 0 ? 0.5f : 1.0f));
            if (human && shape_ != ModelShape::kFigure && view.style == 1 && normal[index].z > 0.35f) strength = std::max(strength, 0.8f * ramp(0.2f, 0.6f, fold));
        }
        return strength;
    };

    const float area = static_cast<float>(scale * scale);
    const float band = line * 0.7f / std::max(view.size * scale * 0.5f, 1.0f);
    for (int y = top; y < bottom; ++y) {
        for (int x = left; x < right; ++x) {
            float total[4] = {0, 0, 0, 0};
            for (int sy = 0; sy < scale; ++sy) {
                for (int sx = 0; sx < scale; ++sx) {
                    const int ix = (x - left) * scale + sx + margin;
                    const int iy = (y - top) * scale + sy + margin;
                    const size_t index = static_cast<size_t>(iy) * innerWidth + ix;
                    float color[3] = {0, 0, 0};  // Premultiplied.
                    float alpha = 0.0f;
                    if (front[index] >= 0 && (view.style == 0 || shape_ == ModelShape::kSphere)) {
                        const size_t triangle = static_cast<size_t>(front[index]);
                        const Spot at = spotAt(triangle, ix, iy);
                        const Projected& a = points[indices_[triangle]];
                        const Projected& b = points[indices_[triangle + 1]];
                        const Projected& c = points[indices_[triangle + 2]];
                        const Vec3 n = normal[index];
                        if (view.style == 0) {
                            const float facing = dot(n, light);
                            float lit = std::max(0.0f, facing);
                            if (lit > 0.0f && shadow.size > 0) {
                                lit *= shadow.litAt(a.place * at.w0 + b.place * at.w1 + c.place * at.w2, n);
                            }
                            const float open = std::clamp(a.open * at.w0 + b.open * at.w1 + c.open * at.w2, 0.0f, 1.0f);
                            // The room's soft light comes from above, and a little bounces back
                            // into the shadow from the side the light doesn't reach.
                            const float room = 0.62f + 0.24f * n.y + 0.2f * std::max(0.0f, -facing) * (0.4f + 0.6f * std::max(0.0f, -n.y));
                            const float fill = std::clamp(room * (0.25f + 0.75f * open * open) * 1.25f, 0.0f, 1.0f);
                            const float key = std::pow(lit, 0.62f) * (0.8f + 0.2f * open);
                            const float shine = 0.06f * std::pow(std::max(0.0f, 2.0f * facing * n.z - light.z), 18.0f) * lit;
                            for (int k = 0; k < 3; ++k) {
                                const float shade = kDeep[k] + (kShadow[k] - kDeep[k]) * fill;
                                color[k] = std::min(1.0f, shade + (kLit[k] - shade) * key + shine);
                            }
                            if (scene) {
                                const float tone = 1.0f - (a.local.x * at.w0 + b.local.x * at.w1 + c.local.x * at.w2);
                                for (float& value : color) value = std::min(1.0f, value * tone);
                            }
                            alpha = 1.0f;
                        }
                        if (shape_ == ModelShape::kSphere) {
                            // The lines around a ball, front half only.
                            const Vec3 local = a.local * at.w0 + b.local * at.w1 + c.local * at.w2;
                            const float close = std::min({std::fabs(local.x), std::fabs(local.y)});
                            const float ink = 0.75f * (1.0f - ramp(band * 0.6f, band * 1.4f, close));
                            for (int k = 0; k < 3; ++k) color[k] = color[k] * (1.0f - ink) + kGuide[k] * ink;
                            alpha = alpha * (1.0f - ink) + ink;
                        }
                    }
                    const float ink = edge(ix, iy) * (view.style == 0 ? 0.7f : 1.0f);
                    for (int k = 0; k < 3; ++k) color[k] = color[k] * (1.0f - ink) + kLine[k] * ink;
                    alpha = alpha * (1.0f - ink) + ink;
                    for (int k = 0; k < 3; ++k) total[k] += color[k];
                    total[3] += alpha;
                }
            }
            uint8_t* out = rgba + (static_cast<size_t>(y) * width + x) * 4;
            for (int k = 0; k < 4; ++k) {
                out[k] = static_cast<uint8_t>(std::clamp(total[k] / area * 255.0f + 0.5f, 0.0f, 255.0f));
            }
        }
    }
}

}  // namespace cappuccino
