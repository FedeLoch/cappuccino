#include "sketch3d.h"

#include <algorithm>
#include <cmath>
#include <cstring>
#include <limits>
#include <map>

namespace cappuccino {

namespace {

constexpr float kPi = 3.14159265f;
constexpr uint32_t kMagic = 0x33444b43;  // "CKD3"
constexpr uint32_t kVersion = 1;

float noise(uint32_t seed, int index) {
    uint32_t h = seed * 374761393u + static_cast<uint32_t>(index) * 668265263u;
    h = (h ^ (h >> 13)) * 1274126177u;
    return static_cast<float>((h ^ (h >> 16)) & 0xffffff) / 16777216.0f;
}

Vec3 mix(Vec3 a, Vec3 b, float t) { return a + (b - a) * t; }

uint8_t toByte(float value) { return static_cast<uint8_t>(std::lround(std::clamp(value, 0.0f, 1.0f) * 255.0f)); }

SketchVertex vertex(Vec3 place, Vec3 normal, float u, float v, float flat, const SketchStroke& stroke, float pressure,
                    SketchPencil kind) {
    return {place.x, place.y, place.z, normal.x, normal.y, normal.z, u, v, flat,
            {toByte(stroke.color[0]), toByte(stroke.color[1]), toByte(stroke.color[2]), toByte(pressure)},
            {static_cast<uint8_t>(kind), 128, 0, 0},
            {static_cast<uint8_t>(stroke.paper), toByte(stroke.paperDepth), toByte(stroke.paperScale / 4.0f), toByte(stroke.rough)}};
}

// A round line through the points, with round ends.
void addTube(const SketchStroke& stroke, SketchPencil kind, int sides, SketchMesh& out) {
    const auto& points = stroke.points;
    const int count = static_cast<int>(points.size());
    const uint32_t first = static_cast<uint32_t>(out.vertices.size());
    int rings = 0;
    const bool flat = kind != SketchPencil::kTube;  // Lit as a solid; the rest look like lines.
    Vec3 side{1.0f, 0.0f, 0.0f};
    const auto ring = [&](const SketchPoint& p, Vec3 along, float back, float share) {
        // Around the line, where back is how much the surface leans toward the line's end.
        Vec3 across = cross(p.normal, along);
        if (length(across) > 1e-3f) side = normalize(across);
        const Vec3 up = normalize(cross(along, side));
        const Vec3 middle = p.place + along * (back * p.size);
        for (int i = 0; i <= sides; ++i) {
            const float angle = 2.0f * kPi * i / sides;
            const Vec3 round = side * std::cos(angle) + up * std::sin(angle);
            const Vec3 normal = normalize(round * share + along * back);
            out.vertices.push_back(vertex(middle + round * (p.size * share), normal, p.along + back * p.size,
                                          angle * p.size, flat ? p.size : 0.0f, stroke, p.pressure, kind));
        }
        ++rings;
    };
    const auto direction = [&](int i) {
        const Vec3 way = points[std::min(i + 1, count - 1)].place - points[std::max(i - 1, 0)].place;
        return length(way) > 1e-7f ? normalize(way) : normalize(cross(points[i].normal, Vec3{0.3f, 1.0f, 0.2f}));
    };
    constexpr float kLean[3] = {1.0f, 0.86f, 0.5f};
    for (const float lean : kLean) ring(points[0], direction(0), -lean, std::sqrt(std::max(0.0f, 1.0f - lean * lean)));
    for (int i = 0; i < count; ++i) ring(points[i], direction(i), 0.0f, 1.0f);
    for (int k = 2; k >= 0; --k) {
        ring(points[count - 1], direction(count - 1), kLean[k], std::sqrt(std::max(0.0f, 1.0f - kLean[k] * kLean[k])));
    }
    const uint32_t row = sides + 1;
    for (int r = 0; r + 1 < rings; ++r) {
        for (int i = 0; i < sides; ++i) {
            const uint32_t a = first + r * row + i;
            const uint32_t b = a + row;
            out.indices.insert(out.indices.end(), {a, b, a + 1, a + 1, b, b + 1});
        }
    }
}

// A flat band that lies on the surface, so it thins as you look at it from the side.
void addRibbon(const SketchStroke& stroke, SketchMesh& out) {
    const auto& points = stroke.points;
    const int count = static_cast<int>(points.size());
    const uint32_t first = static_cast<uint32_t>(out.vertices.size());
    Vec3 side{1.0f, 0.0f, 0.0f};
    for (int i = 0; i < count; ++i) {
        const SketchPoint& p = points[i];
        const Vec3 way = points[std::min(i + 1, count - 1)].place - points[std::max(i - 1, 0)].place;
        const Vec3 across = cross(p.normal, normalize(way));
        if (length(way) > 1e-7f && length(across) > 1e-3f) side = normalize(across);
        for (int k = -1; k <= 1; k += 2) {
            out.vertices.push_back(vertex(p.place + side * (p.size * k), p.normal, p.along, p.size * k, 0.0f, stroke,
                                          p.pressure, stroke.pencil));
            out.vertices.back().kind[1] = k < 0 ? 0 : 255;
        }
        if (i > 0) {
            const uint32_t a = first + (i - 1) * 2;
            out.indices.insert(out.indices.end(), {a, a + 1, a + 2, a + 2, a + 1, a + 3});
        }
    }
}

// Short lines across the stroke, none quite like the next, as a hand shades.
void addHatch(const SketchStroke& stroke, SketchMesh& out) {
    const auto& points = stroke.points;
    for (size_t i = 0; i + 1 < points.size(); ++i) {
        const SketchPoint& a = points[i];
        const SketchPoint& b = points[i + 1];
        const float gap = std::max(a.size * 0.24f, 0.012f);
        const float span = b.along - a.along;
        if (span <= 0.0f) continue;
        for (int n = static_cast<int>(std::ceil(a.along / gap)); n * gap < b.along; ++n) {
            if (noise(stroke.seed, n * 5) < 0.08f) continue;
            const float t = std::clamp((n * gap + (noise(stroke.seed, n * 5 + 1) - 0.5f) * gap * 0.7f - a.along) / span, 0.0f, 1.0f);
            const Vec3 middle = mix(a.place, b.place, t);
            const Vec3 normal = normalize(mix(a.normal, b.normal, t));
            const Vec3 way = normalize(b.place - a.place);
            const Vec3 side = normalize(cross(normal, way));
            const float size = a.size + (b.size - a.size) * t;
            const float lean = 0.32f + (noise(stroke.seed, n * 5 + 2) - 0.5f) * 0.24f;
            const float top = 1.0f - noise(stroke.seed, n * 5 + 3) * 0.3f;
            const float bottom = 1.0f - noise(stroke.seed, n * 5 + 4) * 0.45f;
            const float thick = std::clamp(size * 0.055f, 0.003f, 0.012f) * (0.7f + 0.6f * a.pressure);
            SketchStroke line;
            line.seed = stroke.seed;
            line.paper = stroke.paper;
            line.paperDepth = stroke.paperDepth;
            line.paperScale = stroke.paperScale;
            line.rough = stroke.rough;
            std::copy(std::begin(stroke.color), std::end(stroke.color), std::begin(line.color));
            const Vec3 reach = side + way * lean;
            line.points = {{middle + reach * (size * top), normal, thick, 1.0f, 0.0f},
                           {middle, normal, thick, 1.0f, size},
                           {middle - reach * (size * bottom), normal, thick * 0.6f, 1.0f, size * 2.0f}};
            addTube(line, SketchPencil::kInk, 5, out);
        }
    }
}

template <typename T>
void put(std::vector<uint8_t>& out, const T& value) {
    const uint8_t* bytes = reinterpret_cast<const uint8_t*>(&value);
    out.insert(out.end(), bytes, bytes + sizeof(T));
}

template <typename T>
bool take(const uint8_t*& at, const uint8_t* end, T& value) {
    if (static_cast<size_t>(end - at) < sizeof(T)) return false;
    std::memcpy(&value, at, sizeof(T));
    at += sizeof(T);
    return true;
}

constexpr float kPlace = 4096.0f;  // Steps in one unit of space, which reaches 8 units each way.
constexpr float kSize = 16384.0f;
constexpr size_t kPointBytes = 14;

template <typename T>
T pack(float value, float steps) {
    return static_cast<T>(std::clamp(std::round(value * steps), static_cast<float>(std::numeric_limits<T>::min()),
                                     static_cast<float>(std::numeric_limits<T>::max())));
}

// The nearest place to p on the line from a to b, as a share of the way.
float nearestShare(Vec3 p, Vec3 a, Vec3 b) {
    const Vec3 way = b - a;
    const float size = dot(way, way);
    return size > 1e-12f ? std::clamp(dot(p - a, way) / size, 0.0f, 1.0f) : 0.0f;
}

}  // namespace

Vec3 SketchView::turn(Vec3 p) const {
    const float c = std::cos(yaw), s = std::sin(yaw), cp = std::cos(pitch), sp = std::sin(pitch);
    const float x = p.x * c + p.z * s;
    const float z = -p.x * s + p.z * c;
    return {x, p.y * cp - z * sp, p.y * sp + z * cp};
}

Vec3 SketchView::unturn(Vec3 q) const {
    const float c = std::cos(yaw), s = std::sin(yaw), cp = std::cos(pitch), sp = std::sin(pitch);
    const float y = q.y * cp + q.z * sp;
    const float z = -q.y * sp + q.z * cp;
    return {q.x * c - z * s, y, q.x * s + z * c};
}

SketchView::Spot SketchView::see(Vec3 p) const {
    const Vec3 q = turn(p);
    const float k = unit * kDistance / std::max(kDistance - q.z, 0.05f);
    return {centerX + q.x * k, centerY - q.y * k, q.z, k};
}

void SketchView::ray(float x, float y, Vec3& from, Vec3& along) const {
    from = unturn({0.0f, 0.0f, kDistance});
    const float reach = unit * kDistance;
    along = normalize(unturn({(x - centerX) / reach, -(y - centerY) / reach, -1.0f}));
}

void SketchStroke::build(SketchMesh& out) const {
    if (points.empty()) return;
    switch (pencil) {
        case SketchPencil::kPencil:
        case SketchPencil::kInk:
        case SketchPencil::kCharcoal: addTube(*this, pencil, 8, out); break;
        case SketchPencil::kRibbon:
        case SketchPencil::kDryBrush: addRibbon(*this, out); break;
        case SketchPencil::kTube: addTube(*this, pencil, 16, out); break;
        case SketchPencil::kHatch: addHatch(*this, out); break;
    }
}

std::vector<uint8_t> Sketch::save() const {
    std::vector<uint8_t> out;
    put(out, kMagic);
    put(out, kVersion);
    put(out, static_cast<uint32_t>(strokes.size()));
    for (const auto& stroke : strokes) {
        put(out, static_cast<uint32_t>(stroke->pencil));
        for (const float c : stroke->color) put(out, c);
        put(out, stroke->seed);
        put(out, stroke->paper);
        put(out, stroke->paperDepth);
        put(out, stroke->paperScale);
        put(out, stroke->rough);
        put(out, stroke->raise);
        put(out, static_cast<uint32_t>(stroke->points.size()));
        // Places keep a quarter of a canvas pixel, so an artwork stays small.
        const float start = stroke->points.empty() ? 0.0f : stroke->points[0].along;
        put(out, start);
        int walked = 0;
        for (const SketchPoint& p : stroke->points) {
            for (const float v : {p.place.x, p.place.y, p.place.z}) put(out, pack<int16_t>(v, kPlace));
            for (const float v : {p.normal.x, p.normal.y, p.normal.z}) put(out, pack<int8_t>(v, 127.0f));
            put(out, pack<uint16_t>(p.size, kSize));
            put(out, toByte(p.pressure));
            const int along = static_cast<int>(std::lround((p.along - start) * kPlace));
            const uint16_t step = static_cast<uint16_t>(std::clamp(along - walked, 0, 65535));
            put(out, step);
            walked += step;
        }
    }
    return out;
}

std::shared_ptr<const Sketch> Sketch::load(const uint8_t* bytes, size_t size) {
    const uint8_t* at = bytes;
    const uint8_t* end = bytes + size;
    uint32_t magic = 0, version = 0, count = 0;
    if (!take(at, end, magic) || !take(at, end, version) || !take(at, end, count)) return nullptr;
    if (magic != kMagic || version != kVersion) return nullptr;
    auto sketch = std::make_shared<Sketch>();
    for (uint32_t i = 0; i < count; ++i) {
        auto stroke = std::make_shared<SketchStroke>();
        uint32_t pencil = 0, points = 0;
        bool whole = take(at, end, pencil);
        for (float& c : stroke->color) whole = whole && take(at, end, c);
        whole = whole && take(at, end, stroke->seed) && take(at, end, stroke->paper) && take(at, end, stroke->paperDepth) &&
                take(at, end, stroke->paperScale) && take(at, end, stroke->rough) && take(at, end, stroke->raise) && take(at, end, points);
        if (!whole || pencil >= kSketchPencils || static_cast<size_t>(end - at) / kPointBytes < points) return nullptr;
        stroke->pencil = static_cast<SketchPencil>(pencil);
        stroke->points.resize(points);
        float start = 0.0f;
        int walked = 0;
        if (!take(at, end, start) || !std::isfinite(start) || !std::isfinite(stroke->raise)) return nullptr;
        for (SketchPoint& p : stroke->points) {
            int16_t place[3];
            int8_t normal[3];
            uint16_t thick = 0, step = 0;
            uint8_t pressure = 0;
            if (!take(at, end, place) || !take(at, end, normal) || !take(at, end, thick) || !take(at, end, pressure) || !take(at, end, step)) {
                return nullptr;
            }
            walked += step;
            p.place = {place[0] / kPlace, place[1] / kPlace, place[2] / kPlace};
            p.normal = normalize({normal[0] / 127.0f, normal[1] / 127.0f, normal[2] / 127.0f});
            p.size = thick / kSize;
            p.pressure = pressure / 255.0f;
            p.along = start + walked / kPlace;
        }
        sketch->strokes.push_back(std::move(stroke));
    }
    return sketch;
}

std::shared_ptr<const Sketch> Sketch::with(std::vector<SketchStroke> added) const {
    auto next = std::make_shared<Sketch>(*this);
    for (SketchStroke& stroke : added) {
        if (stroke.points.empty()) continue;
        Vec3 low = stroke.points[0].place, high = low;
        float widest = 0.0f;
        for (const SketchPoint& p : stroke.points) {
            low = {std::min(low.x, p.place.x), std::min(low.y, p.place.y), std::min(low.z, p.place.z)};
            high = {std::max(high.x, p.place.x), std::max(high.y, p.place.y), std::max(high.z, p.place.z)};
            widest = std::max(widest, p.size);
        }
        float under = -1.0f;
        for (const auto& other : next->strokes) {
            if (other->raise <= under) continue;
            for (const SketchPoint& o : other->points) {
                const float reach = o.size + widest + 0.02f;
                if (o.place.x < low.x - reach || o.place.x > high.x + reach || o.place.y < low.y - reach ||
                    o.place.y > high.y + reach || o.place.z < low.z - reach || o.place.z > high.z + reach) {
                    continue;
                }
                const bool touches = std::any_of(stroke.points.begin(), stroke.points.end(), [&](const SketchPoint& p) {
                    const Vec3 gap = p.place - o.place;
                    const float close = p.size + o.size + 0.02f;
                    return dot(gap, gap) < close * close;
                });
                if (touches) {
                    under = other->raise;
                    break;
                }
            }
        }
        // Wide strokes bend away from a curved surface more than thin ones, so they need more room.
        constexpr float kMostRaise = 0.3f;
        if (under >= 0.0f) stroke.raise = std::min(under + 0.0015f + std::min(widest * 0.06f, 0.012f), kMostRaise);
        next->strokes.push_back(std::make_shared<SketchStroke>(std::move(stroke)));
    }
    return next;
}

std::shared_ptr<const Sketch> Sketch::without(const SketchView& view, float fromX, float fromY, float toX, float toY,
                                              float radius) const {
    const Vec3 from{fromX, fromY, 0.0f}, to{toX, toY, 0.0f};
    auto next = std::make_shared<Sketch>();
    next->strokes.reserve(strokes.size());
    bool changed = false;
    for (const auto& stroke : strokes) {
        const auto& points = stroke->points;
        std::vector<bool> gone(points.size());
        bool touched = false;
        for (size_t i = 0; i < points.size(); ++i) {
            const SketchView::Spot spot = view.see(points[i].place);
            const Vec3 at{spot.x, spot.y, 0.0f};
            gone[i] = length(at - mix(from, to, nearestShare(at, from, to))) < radius + points[i].size * spot.unit * 0.5f;
            touched = touched || gone[i];
        }
        if (!touched) {
            next->strokes.push_back(stroke);
            continue;
        }
        changed = true;
        for (size_t i = 0; i < points.size();) {
            if (gone[i]) {
                ++i;
                continue;
            }
            size_t end = i;
            while (end < points.size() && !gone[end]) ++end;
            if (end - i > 1) {
                auto piece = std::make_shared<SketchStroke>(*stroke);
                piece->points.assign(points.begin() + i, points.begin() + end);
                next->strokes.push_back(std::move(piece));
            }
            i = end;
        }
    }
    return changed ? next : nullptr;
}

bool Sketch::rest(Vec3 eye, Vec3& place, Vec3& normal) const {
    const Vec3 toward = normalize(eye - place);
    const Vec3 start = place;
    float most = 0.0f;
    for (const auto& stroke : strokes) {
        if (stroke->pencil != SketchPencil::kTube) continue;
        const auto& points = stroke->points;
        for (size_t i = 0; i < points.size(); ++i) {
            const SketchPoint& a = points[i];
            const SketchPoint& b = points[std::min(i + 1, points.size() - 1)];
            const Vec3 middle = mix(a.place, b.place, nearestShare(start, a.place, b.place));
            const Vec3 gap = start - middle;
            const float ahead = dot(gap, toward);
            const float room = ahead * ahead - dot(gap, gap) + a.size * a.size;
            if (dot(gap, gap) > a.size * a.size || room <= 0.0f) continue;
            const float out = -ahead + std::sqrt(room);
            if (out <= most) continue;
            most = out;
            place = start + toward * out;
            normal = normalize(place - middle);
        }
    }
    return most > 0.0f;
}

void SketchSurface::grid(int rows, int columns, bool around) {
    quads_.clear();
    edges_.clear();
    rim_.clear();
    const auto at = [&](int r, int c) { return r * (columns + 1) + c; };
    for (int r = 0; r < rows; ++r) {
        for (int c = 0; c < columns; ++c) quads_.push_back({at(r, c), at(r, c + 1), at(r + 1, c + 1), at(r + 1, c)});
    }
    const int skipRows = std::max(1, rows / 8), skipColumns = std::max(1, columns / (around ? 16 : 8));
    for (int r = 0; r <= rows; ++r) {
        if (r % skipRows != 0 && r != rows) continue;
        for (int c = 0; c < columns; ++c) {
            edges_.push_back({at(r, c), at(r, c + 1)});
            rim_.push_back(!around && (r == 0 || r == rows));
        }
    }
    for (int c = 0; c <= columns; ++c) {
        if (c % skipColumns != 0 && c != columns) continue;
        if (around && c == columns) continue;
        for (int r = 0; r < rows; ++r) {
            edges_.push_back({at(r, c), at(r + 1, c)});
            rim_.push_back(!around && (c == 0 || c == columns));
        }
    }
    reach_ = 0.0f;
    for (const Vec3& p : points_) reach_ = std::max(reach_, length(p));
}

void SketchSurface::set(SketchShape shape, const SketchView& view, float wide) {
    shape_ = shape;
    center_ = {};
    scale_ = 1.0f;
    points_.clear();
    normals_.clear();
    triangles_.clear();
    constexpr int kAround = 64;
    if (shape == SketchShape::kSheet || shape == SketchShape::kCurve) {
        constexpr int kCells = 8;
        for (int r = 0; r <= kCells; ++r) {
            for (int c = 0; c <= kCells; ++c) {
                points_.push_back(view.unturn({(c * 2.0f / kCells - 1.0f) * 1.1f * wide, (1.0f - r * 2.0f / kCells) * 1.1f, 0.0f}));
                normals_.push_back(view.unturn({0.0f, 0.0f, 1.0f}));
            }
        }
        grid(kCells, kCells, false);
        return;
    }
    if (shape == SketchShape::kBall) {
        constexpr int kRows = 32;
        for (int r = 0; r <= kRows; ++r) {
            for (int c = 0; c <= kAround; ++c) {
                const float down = kPi * r / kRows, turn = 2.0f * kPi * c / kAround;
                const Vec3 out{std::sin(down) * std::cos(turn), std::cos(down), std::sin(down) * std::sin(turn)};
                points_.push_back(out);
                normals_.push_back(out);
            }
        }
        grid(kRows, kAround, true);
        return;
    }
    if (shape == SketchShape::kCylinder) {
        // The lid, the wall and the floor, each with its own normals so the edges stay hard.
        constexpr float kWide = 0.7f, kTall = 1.0f;
        constexpr float kProfile[6][4] = {{0.001f, kTall, 0, 1}, {kWide, kTall, 0, 1}, {kWide, kTall, 1, 0},
                                          {kWide, -kTall, 1, 0}, {kWide, -kTall, 0, -1}, {0.001f, -kTall, 0, -1}};
        for (const auto& row : kProfile) {
            for (int c = 0; c <= kAround; ++c) {
                const float turn = 2.0f * kPi * c / kAround;
                points_.push_back({row[0] * std::cos(turn), row[1], row[0] * std::sin(turn)});
                normals_.push_back({row[2] * std::cos(turn), row[3], row[2] * std::sin(turn)});
            }
        }
        grid(5, kAround, true);
        return;
    }
    // A box: six faces that don't share corners.
    constexpr float kHalf = 0.8f;
    const Vec3 axes[3] = {{1, 0, 0}, {0, 1, 0}, {0, 0, 1}};
    quads_.clear();
    edges_.clear();
    rim_.clear();
    for (int face = 0; face < 6; ++face) {
        const Vec3 out = axes[face / 2] * (face % 2 ? -1.0f : 1.0f);
        const Vec3 u = axes[(face / 2 + 1) % 3], v = axes[(face / 2 + 2) % 3];
        const int first = static_cast<int>(points_.size());
        constexpr int kCells = 4;
        for (int r = 0; r <= kCells; ++r) {
            for (int c = 0; c <= kCells; ++c) {
                points_.push_back((out + u * (c * 2.0f / kCells - 1.0f) + v * (r * 2.0f / kCells - 1.0f)) * kHalf);
                normals_.push_back(out);
            }
        }
        const auto at = [&](int r, int c) { return first + r * (kCells + 1) + c; };
        for (int r = 0; r <= kCells; ++r) {
            for (int c = 0; c < kCells; ++c) {
                if (r < kCells) quads_.push_back({at(r, c), at(r, c + 1), at(r + 1, c + 1), at(r + 1, c)});
                edges_.push_back({at(r, c), at(r, c + 1)});
                edges_.push_back({at(c, r), at(c + 1, r)});
                rim_.insert(rim_.end(), 2, r == 0 || r == kCells);
            }
        }
    }
    reach_ = kHalf * 1.75f;
}

bool SketchSurface::bend(const std::vector<float>& line, const SketchView& view) {
    // Evenly spaced along the line, then eased, so a shaky hand still makes a smooth sheet.
    std::vector<Vec3> path;
    for (size_t i = 0; i + 1 < line.size(); i += 2) {
        path.push_back({(line[i] - view.centerX) / view.unit, -(line[i + 1] - view.centerY) / view.unit, 0.0f});
    }
    float whole = 0.0f;
    for (size_t i = 1; i < path.size(); ++i) whole += length(path[i] - path[i - 1]);
    if (whole < 0.25f) return false;
    const int rows = std::clamp(static_cast<int>(whole / 0.05f), 8, 96);
    std::vector<Vec3> even;
    size_t at = 1;
    float walked = 0.0f;
    for (int i = 0; i <= rows; ++i) {
        const float want = whole * i / rows;
        while (at + 1 < path.size() && walked + length(path[at] - path[at - 1]) < want) {
            walked += length(path[at] - path[at - 1]);
            ++at;
        }
        const float step = length(path[at] - path[at - 1]);
        even.push_back(mix(path[at - 1], path[at], step > 0.0f ? std::clamp((want - walked) / step, 0.0f, 1.0f) : 0.0f));
    }
    for (int pass = 0; pass < 4; ++pass) {
        const std::vector<Vec3> before = even;
        for (int i = 1; i < rows; ++i) even[i] = before[i] * 0.5f + (before[i - 1] + before[i + 1]) * 0.25f;
    }
    Vec3 middle;
    for (const Vec3& p : even) middle = middle + p * (1.0f / even.size());
    shape_ = SketchShape::kCurve;
    scale_ = 1.0f;
    center_ = view.unturn(middle);
    points_.clear();
    normals_.clear();
    triangles_.clear();
    constexpr int kColumns = 8;
    constexpr float kDeep = 1.0f;
    for (int i = 0; i <= rows; ++i) {
        const Vec3 way = normalize(even[std::min(i + 1, rows)] - even[std::max(i - 1, 0)]);
        for (int c = 0; c <= kColumns; ++c) {
            const Vec3 q = even[i] - middle + Vec3{0.0f, 0.0f, (c * 2.0f / kColumns - 1.0f) * kDeep};
            points_.push_back(view.unturn(q));
            normals_.push_back(view.unturn({-way.y, way.x, 0.0f}));
        }
    }
    grid(rows, kColumns, false);
    return true;
}

bool SketchSurface::hit(const SketchView& view, float x, float y, Vec3& place, Vec3& normal) const {
    Vec3 from, along;
    view.ray(x, y, from, along);
    float nearest = 1e9f;
    const auto cut = [&](int ia, int ib, int ic) {
        const Vec3 a = placed(points_[ia]);
        const Vec3 e = placed(points_[ib]) - a, f = placed(points_[ic]) - a;
        const Vec3 h = cross(along, f);
        const float det = dot(e, h);
        if (std::fabs(det) < 1e-10f) return;
        const Vec3 s = from - a;
        const float u = dot(s, h) / det;
        const Vec3 r = cross(s, e);
        const float v = dot(along, r) / det;
        constexpr float kSlack = -1e-4f;
        if (u < kSlack || v < kSlack || u + v > 1.0f - kSlack) return;
        const float t = dot(f, r) / det;
        if (t <= 0.0f || t >= nearest) return;
        nearest = t;
        place = from + along * t;
        normal = normalize(normals_[ia] * (1.0f - u - v) + normals_[ib] * u + normals_[ic] * v);
        if (dot(normal, along) > 0.0f) normal = normal * -1.0f;
    };
    for (const Quad& q : quads_) {
        cut(q.a, q.b, q.c);
        cut(q.a, q.c, q.d);
    }
    for (size_t i = 0; i + 2 < triangles_.size(); i += 3) {
        cut(static_cast<int>(triangles_[i]), static_cast<int>(triangles_[i + 1]), static_cast<int>(triangles_[i + 2]));
    }
    return nearest < 1e9f;
}

std::vector<float> SketchSurface::lines(const SketchView& view) const {
    if (!triangles_.empty()) return meshLines(view);
    std::vector<float> out;
    out.reserve(edges_.size() * 5);
    const Vec3 eye = view.unturn({0.0f, 0.0f, SketchView::kDistance});
    for (size_t i = 0; i < edges_.size(); ++i) {
        const Vec3 a = placed(points_[edges_[i].first]), b = placed(points_[edges_[i].second]);
        const bool away = closed() && dot(normals_[edges_[i].first], eye - a) < 0.0f;
        const SketchView::Spot p = view.see(a), q = view.see(b);
        out.insert(out.end(), {p.x, p.y, q.x, q.y, rim_[i] ? (away ? 0.25f : 0.8f) : (away ? 0.1f : 0.4f)});
    }
    return out;
}

void SketchSurface::setMesh(SketchShape shape, const std::vector<Vec3>& points, const std::vector<Vec3>& normals,
                            const std::vector<uint32_t>& triangles) {
    shape_ = shape;
    center_ = {};
    scale_ = 1.0f;
    const float tall = shape == SketchShape::kHead ? 1.8f : 2.1f;
    points_.clear();
    for (const Vec3& p : points) points_.push_back(p * tall);
    normals_ = normals;
    triangles_ = triangles;
    quads_.clear();
    edges_.clear();
    rim_.clear();
    folds_.clear();
    slices_.clear();
    seen_.clear();
    reach_ = 0.0f;
    for (const Vec3& p : points_) reach_ = std::max(reach_, length(p));
    // Slices across the body, as an artist draws lines around a form, and the edges between triangles.
    const float apart = shape == SketchShape::kHead ? 0.13f : 0.085f;
    std::map<std::pair<int, int>, int> open;
    for (size_t i = 0; i + 2 < triangles_.size(); i += 3) {
        const int corner[3] = {static_cast<int>(triangles_[i]), static_cast<int>(triangles_[i + 1]), static_cast<int>(triangles_[i + 2])};
        const int triangle = static_cast<int>(i / 3);
        // The tip of a round part closes with triangles that have no room.
        if (length(cross(points_[corner[1]] - points_[corner[0]], points_[corner[2]] - points_[corner[0]])) < 1e-8f) continue;
        float low = 1e9f, high = -1e9f;
        for (int k = 0; k < 3; ++k) {
            const int a = corner[k], b = corner[(k + 1) % 3];
            low = std::min(low, points_[a].y);
            high = std::max(high, points_[a].y);
            const std::pair<int, int> key{std::min(a, b), std::max(a, b)};
            const auto found = open.find(key);
            if (found == open.end()) {
                open[key] = triangle;
            } else {
                folds_.push_back({a, b, found->second, triangle});
                open.erase(found);
            }
        }
        for (float y = std::ceil(low / apart) * apart; y < high; y += apart) {
            Vec3 ends[3], ways[3];
            int count = 0;
            for (int k = 0; k < 3; ++k) {
                const int a = corner[k], b = corner[(k + 1) % 3];
                const float from = points_[a].y - y, to = points_[b].y - y;
                if ((from < 0.0f) == (to < 0.0f)) continue;
                const float t = from / (from - to);
                ends[count] = mix(points_[a], points_[b], t);
                ways[count++] = mix(normals_[a], normals_[b], t);
            }
            if (count == 2) slices_.push_back({ends[0], ends[1], normalize(ways[0] + ways[1])});
        }
    }
    // What's built of flat pieces shows by their edges instead, like the corners of a house.
    if (open.size() * 6 < triangles_.size() / 3) return;
    slices_.clear();
    for (const auto& [edge, triangle] : open) slices_.push_back({points_[edge.first], points_[edge.second], normals_[edge.first]});
}

std::vector<float> SketchSurface::meshLines(const SketchView& view) const {
    const float from[9] = {view.yaw, view.pitch, view.centerX, view.centerY, view.unit, center_.x, center_.y, center_.z, scale_};
    if (!seen_.empty() && std::equal(from, from + 9, seenFrom_)) return seen_;
    std::copy(from, from + 9, seenFrom_);
    seen_.clear();
    std::vector<SketchView::Spot> spots;
    spots.reserve(points_.size());
    float left = 1e9f, top = 1e9f, right = -1e9f, bottom = -1e9f;
    for (const Vec3& p : points_) {
        const SketchView::Spot spot = view.see(placed(p));
        spots.push_back(spot);
        left = std::min(left, spot.x);
        right = std::max(right, spot.x);
        top = std::min(top, spot.y);
        bottom = std::max(bottom, spot.y);
    }
    // A small picture of what's nearest, so an arm hides the lines behind it. A nearer place has a bigger unit.
    constexpr int kSide = 256;
    const float cell = std::max({right - left, bottom - top, 1.0f}) / (kSide - 4);
    std::vector<float> nearest(kSide * kSide, 0.0f);
    const auto column = [&](float x) { return (x - left) / cell + 2.0f; };
    const auto row = [&](float y) { return (y - top) / cell + 2.0f; };
    std::vector<bool> faces(triangles_.size() / 3);
    for (size_t i = 0; i + 2 < triangles_.size(); i += 3) {
        const SketchView::Spot &a = spots[triangles_[i]], &b = spots[triangles_[i + 1]], &c = spots[triangles_[i + 2]];
        const float ax = column(a.x), ay = row(a.y), bx = column(b.x), by = row(b.y), cx = column(c.x), cy = row(c.y);
        const float area = (bx - ax) * (cy - ay) - (cx - ax) * (by - ay);
        faces[i / 3] = area < 0.0f;
        if (std::fabs(area) < 1e-9f) continue;
        const int x0 = std::max(0, static_cast<int>(std::ceil(std::min({ax, bx, cx}) - 0.5f)));
        const int x1 = std::min(kSide - 1, static_cast<int>(std::floor(std::max({ax, bx, cx}) - 0.5f)));
        const int y0 = std::max(0, static_cast<int>(std::ceil(std::min({ay, by, cy}) - 0.5f)));
        const int y1 = std::min(kSide - 1, static_cast<int>(std::floor(std::max({ay, by, cy}) - 0.5f)));
        for (int y = y0; y <= y1; ++y) {
            for (int x = x0; x <= x1; ++x) {
                const float px = x + 0.5f - ax, py = y + 0.5f - ay;
                const float u = (px * (cy - ay) - (cx - ax) * py) / area, v = ((bx - ax) * py - px * (by - ay)) / area;
                if (u < 0.0f || v < 0.0f || u + v > 1.0f) continue;
                float& near = nearest[y * kSide + x];
                near = std::max(near, a.unit + (b.unit - a.unit) * u + (c.unit - a.unit) * v);
            }
        }
    }
    const auto shows = [&](const SketchView::Spot& a, const SketchView::Spot& b, float slack) {
        const int x = std::clamp(static_cast<int>(column((a.x + b.x) * 0.5f)), 0, kSide - 1);
        const int y = std::clamp(static_cast<int>(row((a.y + b.y) * 0.5f)), 0, kSide - 1);
        return (a.unit + b.unit) * 0.5f * (1.0f + slack) >= nearest[y * kSide + x];
    };
    // The outline runs beside something farther away, so it shows when it's in front of any place around it.
    const auto outlines = [&](const SketchView::Spot& a, const SketchView::Spot& b) {
        const int x = std::clamp(static_cast<int>(column((a.x + b.x) * 0.5f)), 1, kSide - 2);
        const int y = std::clamp(static_cast<int>(row((a.y + b.y) * 0.5f)), 1, kSide - 2);
        float farthest = 1e9f;
        for (int i = -1; i <= 1; ++i) {
            for (int j = -1; j <= 1; ++j) farthest = std::min(farthest, nearest[(y + i) * kSide + x + j]);
        }
        return (a.unit + b.unit) * 0.5f * 1.003f >= farthest;
    };
    const Vec3 eye = view.unturn({0.0f, 0.0f, SketchView::kDistance});
    for (const Slice& slice : slices_) {
        const Vec3 at = placed(slice.from);
        const float facing = dot(slice.normal, normalize(eye - at));
        if (facing < 0.04f) continue;
        const SketchView::Spot a = view.see(at), b = view.see(placed(slice.to));
        if (shows(a, b, 0.003f)) seen_.insert(seen_.end(), {a.x, a.y, b.x, b.y, 0.34f});
    }
    for (const Fold& fold : folds_) {
        if (faces[fold.left] == faces[fold.right]) continue;
        const SketchView::Spot &a = spots[fold.a], &b = spots[fold.b];
        if (outlines(a, b)) seen_.insert(seen_.end(), {a.x, a.y, b.x, b.y, 0.85f});
    }
    return seen_;
}

void SketchSurface::resize(float factor) { scale_ = std::clamp(scale_ * factor, 0.15f, 3.0f); }

void SketchSurface::handles(const SketchView& view, float size, float right, float* spots) const {
    // One above the other beside the surface, where they don't cover what you draw on.
    float side = -1e9f;
    for (const Vec3& p : points_) side = std::max(side, view.see(placed(p)).x);
    const float middle = view.see(center_).y;
    const float gap = std::max(view.unit * 0.09f, size * 1.4f);
    spots[0] = spots[2] = std::min(side + gap, right - size * 1.3f);
    spots[1] = middle - gap;
    spots[3] = middle + gap;
}

SketchPen::SketchPen(const SketchStroke& fresh, float size) : fresh_(fresh), size_(size) { fresh_.points.clear(); }

bool SketchPen::add(const SketchView& view, const SketchSurface& surface, const Sketch& sketch, float x, float y, float pressure) {
    constexpr float kEase = 0.6f;
    const float ease = down_ ? kEase : 1.0f;
    down_ = true;
    x_ += (x - x_) * ease;
    y_ += (y - y_) * ease;
    pressure_ += (pressure - pressure_) * (ease == 1.0f ? 1.0f : 0.4f);
    SketchPoint point;
    if (!surface.hit(view, x_, y_, point.place, point.normal)) {
        open_ = false;
        return false;
    }
    if (fresh_.pencil != SketchPencil::kTube) sketch.rest(view.unturn({0.0f, 0.0f, SketchView::kDistance}), point.place, point.normal);
    point.pressure = pressure_;
    point.size = size_ * (0.35f + 0.65f * pressure_);
    if (!open_) {
        open_ = true;
        point.along = along_;
        strokes_.push_back(fresh_);
        strokes_.back().points.push_back(point);
        return true;
    }
    std::vector<SketchPoint>& points = strokes_.back().points;
    const SketchPoint last = points.back();
    const float gap = length(point.place - last.place);
    const float step = std::clamp(size_ * 0.5f, 0.012f, 0.05f);
    if (gap < step) return true;
    // A jump to another side of the surface, such as past the edge of a box, starts a new piece.
    if (gap > 0.35f && dot(point.normal, last.normal) < 0.3f) {
        open_ = false;
        return true;
    }
    const int count = std::max(1, static_cast<int>(gap / (step * 2.0f)));
    for (int i = 1; i <= count; ++i) {
        const float t = static_cast<float>(i) / count;
        points.push_back({mix(last.place, point.place, t), normalize(mix(last.normal, point.normal, t)),
                          last.size + (point.size - last.size) * t, last.pressure + (point.pressure - last.pressure) * t,
                          along_ + gap * t});
    }
    along_ += gap;
    return true;
}

std::vector<SketchStroke> SketchPen::finish() {
    std::vector<SketchStroke> done = std::move(strokes_);
    strokes_.clear();
    for (SketchStroke& stroke : done) {
        // A tap leaves a dot, and flat pencils a short touch.
        if (stroke.points.size() > 1) continue;
        SketchPoint next = stroke.points[0];
        const float nudge = fresh_.pencil == SketchPencil::kRibbon || fresh_.pencil == SketchPencil::kDryBrush || fresh_.pencil == SketchPencil::kHatch ? next.size : 0.001f;
        next.place = next.place + normalize(cross(next.normal, Vec3{0.1f, 1.0f, 0.05f})) * nudge;
        next.along += nudge;
        stroke.points.push_back(next);
    }
    return done;
}

}  // namespace cappuccino
