#include "clothes.h"

#include <algorithm>
#include <cmath>

#include "shapes.h"

namespace cappuccino {
namespace {

using Form = HumanForm;
using Spot = HumanForm::Spot;

// Cloth as a net of points that fall, hold together, and stop at the body.
struct Cloth {
    int columns, rows;
    bool closed;  // Whether the last column meets the first.
    std::vector<Vec3> points, before;
    std::vector<float> across, down;  // How long each thread is, to the next column and the next row.

    Cloth(int c, int r, bool loop) : columns(c), rows(r), closed(loop), points(c * r), across(c * r), down(c * r) {}
    int at(int c, int r) const { return r * columns + (closed ? (c + columns) % columns : c); }
    bool joined(int c) const { return closed || c + 1 < columns; }
};

// The body as cloth feels it: points with the way out of each, sorted into boxes.
class Obstacle {
public:
    Obstacle(std::vector<Vec3> points, std::vector<Vec3> normals) : points_(std::move(points)), normals_(std::move(normals)) {
        if (points_.empty()) return;
        low_ = points_[0];
        Vec3 high = points_[0];
        for (const Vec3 p : points_) {
            low_ = {std::min(low_.x, p.x), std::min(low_.y, p.y), std::min(low_.z, p.z)};
            high = {std::max(high.x, p.x), std::max(high.y, p.y), std::max(high.z, p.z)};
        }
        const auto count = [](float span) { return std::min(160, static_cast<int>(span / kBox) + 1); };
        size_[0] = count(high.x - low_.x), size_[1] = count(high.y - low_.y), size_[2] = count(high.z - low_.z);
        starts_.assign(static_cast<size_t>(size_[0]) * size_[1] * size_[2] + 1, 0);
        for (const Vec3 p : points_) starts_[box(p) + 1]++;
        for (size_t i = 1; i < starts_.size(); ++i) starts_[i] += starts_[i - 1];
        std::vector<uint32_t> next(starts_.begin(), starts_.end() - 1);
        sorted_.resize(points_.size());
        for (uint32_t i = 0; i < points_.size(); ++i) sorted_[next[box(points_[i])]++] = i;
    }
    // The closest point of the body, or -1 when none is near.
    int near(Vec3 p) const {
        if (points_.empty()) return -1;
        const int x = cell(p.x, low_.x), y = cell(p.y, low_.y), z = cell(p.z, low_.z);
        int found = -1;
        float best = kBox * kBox * 2.2f;
        for (int k = std::max(z - 1, 0); k <= std::min(z + 1, size_[2] - 1); ++k) {
            for (int j = std::max(y - 1, 0); j <= std::min(y + 1, size_[1] - 1); ++j) {
                for (int i = std::max(x - 1, 0); i <= std::min(x + 1, size_[0] - 1); ++i) {
                    const size_t b = (static_cast<size_t>(k) * size_[1] + j) * size_[0] + i;
                    for (uint32_t s = starts_[b]; s < starts_[b + 1]; ++s) {
                        const Vec3 d = points_[sorted_[s]] - p;
                        const float far = dot(d, d);
                        if (far < best) best = far, found = static_cast<int>(sorted_[s]);
                    }
                }
            }
        }
        return found;
    }
    // Puts a point back outside, [gap] away. Says whether it had to.
    bool keepOut(Vec3& p, int from, float gap) const {
        const float deep = gap - dot(p - points_[from], normals_[from]);
        if (deep <= 0.0f) return false;
        p = p + normals_[from] * deep;
        return true;
    }

private:
    static constexpr float kBox = 0.5f;
    int cell(float v, float low) const { return static_cast<int>(std::floor((v - low) / kBox)); }
    size_t box(Vec3 p) const {
        const auto in = [&](float v, float low, int size) { return static_cast<size_t>(std::clamp(cell(v, low), 0, size - 1)); };
        return (in(p.z, low_.z, size_[2]) * size_[1] + in(p.y, low_.y, size_[1])) * size_[0] + in(p.x, low_.x, size_[0]);
    }
    std::vector<Vec3> points_, normals_;
    std::vector<uint32_t> starts_, sorted_;
    Vec3 low_;
    int size_[3] = {1, 1, 1};
};

// A piece of clothing that follows the body: where it covers, how far off it sits, and its folds.
struct Shell {
    std::function<float(const Spot&)> covers;  // Above 0 where there's cloth.
    std::function<float(const Spot&)> ease;    // How far from what's under it.
    float smooth = 0.7f;
    int passes = 10;
    float folds = 1.0f;
    int part = 10;
    float tone = 0.1f;
    float lip = 0.1f;  // How thick its edges look.
    bool hides = true;  // Whether what's under it can go.
};

class Tailor {
public:
    Tailor(const Form& body, const ScenePlan& from, bool on, bool careful)
        : form(body), plan(from), grounded(on), fine(careful), under(body.points.size(), 0.0f), covered(body.points.size(), -1.0f), skin(body.points) {
        size = length(form.joints[Form::kNeck] - form.joints[Form::kPelvis]) / 5.4f;
        armLong = length(form.joints[Form::kElbow] - form.joints[Form::kShoulder]), legLong = length(form.joints[Form::kKnee] - form.joints[Form::kHip]);
        // Cloth hangs over the chest and the back without taking on every detail.
        std::vector<float> soft(skin.size());
        for (size_t i = 0; i < soft.size(); ++i) {
            const Spot& s = form.spots[i];
            soft[i] = 0.85f * ease(0.5f, 0.1f, s.arm) * ease(0.3f, 0.0f, s.head) * ease(joint(Form::kHip).y - 0.3f * size, joint(Form::kHip).y + 0.6f * size, s.rest.y) * ease(joint(Form::kNeck).y + 0.3f * size, joint(Form::kNeck).y - 0.5f * size, s.rest.y);
        }
        humanRelax(skin, soft, 14);
        normals = normalsOf(skin);
        for (size_t i = 0; i < skin.size(); ++i) {
            // Never so much smoother that the body would show through.
            const Spot& s = form.spots[i];
            const bool chest = s.arm < 0.3f && s.rest.z > joint(Form::kPelvis).z && s.rest.y > joint(Form::kRibs).y - 0.5f * size && s.rest.y < joint(Form::kNeck).y - 1.3f * size;
            const float deep = (chest ? -0.2f : -0.04f) * size - dot(skin[i] - form.points[i], normals[i]);
            if (deep > 0) skin[i] = skin[i] + normals[i] * deep;
        }
        floor = form.points[0].y;
        for (const Vec3 p : form.points) floor = std::min(floor, p.y);
        seed = static_cast<uint32_t>(roll(kFourthSeed, 1) * 1e6f);
    }

    HumanMesh make() {
        const int type = plan.type > 0 ? std::min(plan.type, 7) : 1 + std::min(6, static_cast<int>(roll(kThirdSeed, 1) * 7));
        switch (type) {
            case 1: casual(); break;
            case 2: coat(); break;
            case 3: dress(); break;
            case 4: skirt(); break;
            case 5: robe(); break;
            case 6: cape(); break;
            default: sport(); break;
        }
        body();
        return std::move(out);
    }

private:
    const Form& form;
    const ScenePlan& plan;
    bool grounded, fine;
    std::vector<Vec3> normals;
    std::vector<float> under;    // How thick what each point wears already is.
    std::vector<float> covered;  // How far inside a garment each point is.
    std::vector<Vec3> skin;      // The body, a little smoother than it is.
    float size, armLong, legLong, floor;
    uint32_t seed;
    HumanMesh out;
    // The last garment's outside, to sew buttons to.
    std::vector<Vec3> sewn, sewnAt, sewnOut;

    float roll(ScenePart part, int key) const { return sceneRoll(plan.seeds[part], static_cast<uint32_t>(part), static_cast<uint32_t>(key + 7000)); }
    float roll(ScenePart part, int key, float low, float high) const { return mix(low, high, roll(part, key)); }
    bool odds(int key, float chance) const { return roll(kThirdSeed, key) < chance; }
    Vec3 joint(Form::Joint which) const { return form.joints[which]; }

    std::vector<Vec3> normalsOf(const std::vector<Vec3>& points) const {
        std::vector<Vec3> sum(points.size());
        for (const Form::Face& q : form.faces) {
            const Vec3 n = cross(points[q[2]] - points[q[0]], points[q[3]] - points[q[1]]);
            for (const uint32_t i : q) sum[i] = sum[i] + n;
        }
        for (Vec3& n : sum) n = normalize(n);
        return sum;
    }

    // How thick the clothes are at each point, or right beside it, so the next piece clears their folds.
    std::vector<float> thickest() const {
        std::vector<float> most(under);
        for (const Form::Face& q : form.faces) {
            const float high = std::max({under[q[0]], under[q[1]], under[q[2]], under[q[3]]});
            for (const uint32_t i : q) most[i] = std::max(most[i], high);
        }
        return most;
    }

    // --- Cloth on the body -----------------------------------------------------------------------

    // Folds in the cloth: rings where a limb bends or a sleeve piles up, and long ones elsewhere.
    float fold(const Spot& s, float loose) const {
        const Vec3 p = s.rest * (1.0f / size);
        const int which = s.rest.x >= 0 ? 0 : 1;
        const auto ridge = [](float n) { const float r = 1.0f - std::min(1.0f, std::fabs(n) * 1.5f); return r * r; };
        const auto bump = [](float v, float at, float wide) { const float d = (v - at) / wide; return std::exp(-d * d); };
        if (s.arm > 0.5f) {
            const float a = s.alongArm * 3.0f, bend = std::min(form.elbows[which], 2.2f);
            // Across the arm the noise hardly changes, so its ridges run around it.
            const float rings = ridge(noise3({a * 1.9f + p.z * 1.1f + 0.7f * noise3({a * 0.8f, p.z * 1.5f, p.y}, seed + 8), p.y * 0.7f + which * 9.0f, p.z * 1.1f}, seed));
            const float drape = ridge(noise3({a * 0.55f, p.y * 1.5f + which * 5.0f, p.z * 1.7f}, seed + 1));
            return loose * (rings * (0.05f + (0.12f + 0.15f * bend) * bump(s.alongArm, 1.0f, 0.3f) + 0.16f * bump(s.alongArm, 1.85f, 0.25f)) + 0.14f * drape);
        }
        if (s.leg > 0.5f) {
            const float l = s.alongLeg * 4.0f, bend = std::min(form.knees[which], 2.2f);
            const float rings = ridge(noise3({l * 1.5f + p.z * 0.9f + 0.7f * noise3({l * 0.7f, p.z * 1.4f, p.x}, seed + 9), p.x * 0.8f + which * 9.0f, p.z * 0.8f}, seed + 2));
            const float drape = ridge(noise3({l * 0.4f, p.x * 1.3f + which * 5.0f, p.z * 1.4f}, seed + 3));
            return loose * (rings * (0.07f + (0.1f + 0.15f * bend) * bump(s.alongLeg, 1.0f, 0.22f) + 0.3f * bump(s.alongLeg, 1.95f, 0.22f) + 0.16f * bump(s.alongLeg, 0.05f, 0.2f)) + 0.12f * drape);
        }
        // The body: pulls that run down from the shoulders, and soft rolls at the waist.
        const float up = (s.rest.y - joint(Form::kWaist).y) / size;
        const float side = std::fabs(p.x);
        const float pull = ridge(noise3({p.x * 1.25f, p.y * 0.35f + side * 0.6f, p.z * 0.9f}, seed + 4));
        const float rolls = ridge(noise3({p.x * 0.4f, p.y * 1.7f + side * 0.35f, p.z * 0.4f}, seed + 5));
        return loose * (0.16f * pull * (1.0f - 0.6f * bump(up, 2.6f, 1.2f)) + 0.2f * rolls * bump(up, 0.1f, 1.0f));
    }

    void wear(const Shell& shell) {
        const size_t count = form.points.size();
        std::vector<float> soft(count, 0.0f);
        std::vector<Vec3> cloth(skin);
        const std::vector<float> thick = thickest();
        for (size_t i = 0; i < count; ++i) {
            const Spot& s = form.spots[i];
            if (shell.covers(s) < -0.6f * size) continue;
            soft[i] = shell.smooth;
            cloth[i] = skin[i] + normals[i] * (thick[i] + shell.ease(s) * size);
        }
        humanRelax(cloth, soft, shell.passes);
        std::vector<Form::Face> faces;
        for (const Form::Face& q : form.faces) {
            bool any = false;
            for (const uint32_t i : q) any = any || shell.covers(form.spots[i]) > -0.35f * size;
            if (any) faces.push_back(q);
        }
        for (size_t i = 0; i < count; ++i) {
            if (soft[i] == 0.0f) continue;
            // Smoothing must not pull it into what's under.
            const float gap = thick[i] + 0.07f * size, off = dot(cloth[i] - skin[i], normals[i]);
            if (off < gap) cloth[i] = cloth[i] + normals[i] * (gap - off);
        }
        // Everything a point knows rides along as the faces split.
        std::vector<Vec3> rests(count), ways(count), shares(count), ends(count);
        for (size_t i = 0; i < count; ++i) {
            const Spot& s = form.spots[i];
            rests[i] = s.rest, ways[i] = {s.alongArm, s.alongLeg, shell.ease(s)}, shares[i] = {s.arm, s.leg, s.head}, ends[i] = {s.hand, s.foot, 0};
        }
        if (fine) {
            for (std::vector<Vec3>* each : {&rests, &ways, &shares, &ends}) {
                std::vector<Form::Face> same = faces;
                humanSplit(*each, same);
            }
            humanSplit(cloth, faces);
        }
        const auto spot = [&](uint32_t i) { return Spot{rests[i], shares[i].x, ends[i].x, shares[i].y, ends[i].y, shares[i].z, ways[i].x, ways[i].y}; };
        std::vector<Vec3> facing = facesOut(cloth, faces);
        std::vector<float> field(cloth.size(), -1.0f);
        std::vector<char> used(cloth.size(), 0);
        for (const Form::Face& q : faces) for (const uint32_t i : q) used[i] = 1;
        for (uint32_t i = 0; i < cloth.size(); ++i) {
            if (!used[i]) continue;
            const Spot s = spot(i);
            field[i] = shell.covers(s);
            if (shell.folds > 0) cloth[i] = cloth[i] + facing[i] * (size * fold(s, shell.folds * std::min(1.0f, 0.45f + ways[i].z * 2.2f)));
        }
        facing = facesOut(cloth, faces);
        sew(cloth, facing, field, rests, faces, shell);
        for (size_t i = 0; i < count; ++i) {
            const float inside = shell.covers(form.spots[i]);
            if (inside > 0) under[i] = std::max(under[i], dot(cloth[i] - skin[i], normals[i]));
            if (shell.hides) covered[i] = std::max(covered[i], inside);
        }
    }

    static std::vector<Vec3> facesOut(const std::vector<Vec3>& points, const std::vector<Form::Face>& faces) {
        std::vector<Vec3> sum(points.size());
        for (const Form::Face& q : faces) {
            const Vec3 n = cross(points[q[2]] - points[q[0]], points[q[3]] - points[q[1]]);
            for (const uint32_t i : q) sum[i] = sum[i] + n;
        }
        for (Vec3& n : sum) n = normalize(n);
        return sum;
    }

    uint32_t add(Vec3 p, Vec3 n, float tone, int part) {
        out.positions.push_back(p);
        out.normals.push_back(n);
        out.tones.push_back(tone);
        out.parts.push_back(static_cast<uint8_t>(part));
        return static_cast<uint32_t>(out.positions.size()) - 1;
    }

    // Keeps the cloth where its field is above 0, cut clean along the edge, and turns the edge in.
    void sew(const std::vector<Vec3>& points, const std::vector<Vec3>& facing, const std::vector<float>& field, const std::vector<Vec3>& rests, const std::vector<Form::Face>& faces, const Shell& shell) {
        std::vector<uint32_t> named(points.size(), UINT32_MAX);
        sewn.clear(), sewnAt.clear(), sewnOut.clear();
        const auto name = [&](uint32_t i) {
            if (named[i] == UINT32_MAX) {
                named[i] = add(points[i], facing[i], shell.tone, shell.part);
                sewn.push_back(rests[i]), sewnAt.push_back(points[i]), sewnOut.push_back(facing[i]);
            }
            return named[i];
        };
        const auto edge = [&](uint32_t a, uint32_t b, bool inner) {
            const float t = std::clamp(field[a] / (field[a] - field[b]), 0.0f, 1.0f);
            const Vec3 n = normalize(facing[a] * (1 - t) + facing[b] * t), p = points[a] * (1 - t) + points[b] * t;
            return inner ? add(p - n * (shell.lip * size), n, shell.tone + 0.16f, shell.part + 1) : add(p, n, shell.tone, shell.part);
        };
        for (const Form::Face& q : faces) {
            for (int half = 0; half < 2; ++half) {
                uint32_t t[3] = {q[0], q[half + 1], q[half + 2]};
                int in = 0;
                for (const uint32_t i : t) in += field[i] > 0;
                if (in == 0) continue;
                if (in == 3) {
                    out.indices.insert(out.indices.end(), {name(t[0]), name(t[1]), name(t[2])});
                    continue;
                }
                while ((field[t[0]] > 0) != (in == 1) || (field[t[1]] > 0) == (in == 1) || (field[t[2]] > 0) == (in == 1)) std::rotate(t, t + 1, t + 3);
                const bool one = in == 1;
                const auto rim = [&](int k, bool inner) { return one ? edge(t[0], t[k], inner) : edge(t[k], t[0], inner); };
                const uint32_t b = rim(1, false), c = rim(2, false);
                if (one) out.indices.insert(out.indices.end(), {name(t[0]), b, c});
                else out.indices.insert(out.indices.end(), {b, name(t[1]), name(t[2]), b, name(t[2]), c});
                if (shell.lip > 0) {
                    const uint32_t d = rim(1, true), e = rim(2, true);
                    const uint32_t b2 = add(Vec3(out.positions[b]), out.normals[b], shell.tone + 0.05f, shell.part + 1), c2 = add(Vec3(out.positions[c]), out.normals[c], shell.tone + 0.05f, shell.part + 1);
                    out.indices.insert(out.indices.end(), {b2, d, e, b2, e, c2});
                }
            }
        }
    }

    // --- Cloth that hangs ------------------------------------------------------------------------

    struct Ring {
        std::vector<Vec3> at, rest, facing;
    };
    // The body's outline at one height of the rest pose, with [count] points from [from] on around.
    // Turns start at the front and go to the left.
    Ring outline(float height, float from, float to, int count, bool closed, float off, Vec3 middle) const {
        struct Hit { float turn; Vec3 at, rest, facing; };
        std::vector<Hit> hits;
        for (const Form::Face& q : form.faces) {
            for (int k = 0; k < 4; ++k) {
                const uint32_t a = q[k], b = q[(k + 1) % 4];
                if (a > b || form.spots[a].arm > 0.6f || form.spots[b].arm > 0.6f || form.spots[a].head > 0.6f) continue;
                const float ya = form.rests[a].y - height, yb = form.rests[b].y - height;
                if ((ya > 0) == (yb > 0)) continue;
                const float t = ya / (ya - yb);
                const Vec3 rest = form.rests[a] * (1 - t) + form.rests[b] * t, n = normalize(normals[a] * (1 - t) + normals[b] * t);
                hits.push_back({std::atan2(rest.x - middle.x, rest.z - middle.z), skin[a] * (1 - t) + skin[b] * t + n * (mix(under[a], under[b], t) + off * size), rest, n});
            }
        }
        std::sort(hits.begin(), hits.end(), [](const Hit& a, const Hit& b) { return a.turn < b.turn; });
        Ring ring;
        if (hits.size() < 3) return ring;
        for (int i = 0; i < count; ++i) {
            float turn = mix(from, to, static_cast<float>(i) / (closed ? count : count - 1));
            turn = std::remainder(turn, 2 * kPi);
            size_t next = 0;
            while (next < hits.size() && hits[next].turn < turn) ++next;
            const Hit& b = hits[next % hits.size()];
            const Hit& a = hits[(next + hits.size() - 1) % hits.size()];
            float span = b.turn - a.turn, past = turn - a.turn;
            if (span <= 0) span += 2 * kPi;
            if (past < 0) past += 2 * kPi;
            const float t = span > 1e-5f ? std::clamp(past / span, 0.0f, 1.0f) : 0.0f;
            ring.at.push_back(a.at * (1 - t) + b.at * t), ring.rest.push_back(a.rest * (1 - t) + b.rest * t), ring.facing.push_back(normalize(a.facing * (1 - t) + b.facing * t));
        }
        return ring;
    }

    Obstacle obstacle(const std::function<bool(const Spot&)>& counts) const {
        std::vector<Vec3> points, ways;
        const std::vector<float> thick = thickest();
        for (size_t i = 0; i < form.points.size(); ++i) {
            if (!counts(form.spots[i])) continue;
            points.push_back(skin[i] + normals[i] * thick[i]);
            ways.push_back(normals[i]);
        }
        return {std::move(points), std::move(ways)};
    }

    // Lets cloth fall until it rests. Its first row stays where it's sewn.
    void drop(Cloth& cloth, const Obstacle& body, float gap, int steps, Vec3 wind) const {
        std::vector<Vec3>& p = cloth.points;
        cloth.before = p;
        std::vector<int> touching(p.size(), -1);
        std::vector<float> reach(p.size(), 0.0f);
        for (int r = 1; r < cloth.rows; ++r) for (int c = 0; c < cloth.columns; ++c) reach[cloth.at(c, r)] = reach[cloth.at(c, r - 1)] + cloth.down[cloth.at(c, r - 1)];
        const auto hold = [&](int a, int b, float rest, float much, float wa, float wb) {
            const Vec3 d = p[b] - p[a];
            const float far = length(d);
            if (far < 1e-6f) return;
            const Vec3 fix = d * (much * (far - rest) / (far * (wa + wb)));
            p[a] = p[a] + fix * wa, p[b] = p[b] - fix * wb;
        };
        const float pull = 0.011f * size;
        for (int step = 0; step < steps; ++step) {
            // It settles at the end: the wind holds still and nothing swings.
            const float calm = step > steps * 3 / 4 ? 0.8f : 0.965f;
            for (int i = cloth.columns; i < static_cast<int>(p.size()); ++i) {
                const Vec3 was = p[i];
                const float gust = 0.6f + 0.8f * noise3(was * (0.22f / size) + Vec3{0, 0, 0.0f}, seed + 20);
                Vec3 going = (was - cloth.before[i]) * calm;
                // Nothing flies off, however hard a thread pulled.
                const float fast = length(going), most = 0.22f * size;
                if (fast > most) going = going * (most / fast);
                p[i] = was + going + Vec3{wind.x * gust, wind.y * gust - 1.0f, wind.z * gust} * pull;
                cloth.before[i] = was;
            }
            for (int pass = 0; pass < 5; ++pass) {
                for (int r = 1; r < cloth.rows; ++r) {
                    const float top = r == 1 ? 0.0f : 1.0f;
                    for (int c = 0; c < cloth.columns; ++c) {
                        const int i = cloth.at(c, r), above = cloth.at(c, r - 1);
                        hold(above, i, cloth.down[above], 1.0f, top, 1.0f);
                        if (cloth.joined(c)) {
                            hold(i, cloth.at(c + 1, r), cloth.across[i], 0.9f, 1.0f, 1.0f);
                            // Slants keep it from shearing, loosely, as real cloth does.
                            const float slant = std::sqrt(cloth.down[above] * cloth.down[above] + cloth.across[i] * cloth.across[i]);
                            hold(above, cloth.at(c + 1, r), slant, 0.12f, top, 1.0f);
                            hold(cloth.at(c + 1, r - 1), i, slant, 0.12f, top, 1.0f);
                        }
                        if (r >= 2) hold(cloth.at(c, r - 2), i, cloth.down[above] + cloth.down[cloth.at(c, r - 2)], 0.1f, r == 2 ? 0.0f : 1.0f, 1.0f);
                        if (cloth.closed || c + 2 < cloth.columns) hold(i, cloth.at(c + 2, r), cloth.across[i] + cloth.across[cloth.at(c + 1, r)], 0.14f, 1.0f, 1.0f);
                    }
                }
            }
            const bool look = step % 3 == 0;
            for (int r = 1; r < cloth.rows; ++r) {
                for (int c = 0; c < cloth.columns; ++c) {
                    const int i = cloth.at(c, r);
                    // No thread gets longer than the cloth is.
                    const Vec3 from = p[cloth.at(c, 0)], d = p[i] - from;
                    const float far = length(d);
                    if (far > reach[i] * 1.04f) p[i] = from + d * (reach[i] * 1.04f / far);
                    if (look) touching[i] = body.near(p[i]);
                    if (touching[i] >= 0 && body.keepOut(p[i], touching[i], gap)) cloth.before[i] = cloth.before[i] * 0.6f + p[i] * 0.4f;
                    if (grounded && p[i].y < floor + gap * 0.5f) p[i].y = floor + gap * 0.5f, cloth.before[i] = cloth.before[i] * 0.4f + p[i] * 0.6f;
                }
            }
        }
    }

    void drape(const Cloth& cloth, int part, float tone) {
        std::vector<Vec3> facing(cloth.points.size());
        const int spans = cloth.closed ? cloth.columns : cloth.columns - 1;
        for (int r = 0; r + 1 < cloth.rows; ++r) {
            for (int c = 0; c < spans; ++c) {
                const int a = cloth.at(c, r), b = cloth.at(c + 1, r), d = cloth.at(c, r + 1), e = cloth.at(c + 1, r + 1);
                const Vec3 n = cross(cloth.points[d] - cloth.points[b], cloth.points[e] - cloth.points[a]);
                for (const int i : {a, b, d, e}) facing[i] = facing[i] + n;
            }
        }
        for (Vec3& n : facing) n = normalize(n);
        const uint32_t first = static_cast<uint32_t>(out.positions.size());
        for (size_t i = 0; i < facing.size(); ++i) add(cloth.points[i], facing[i], tone, part);
        for (int r = 0; r + 1 < cloth.rows; ++r) {
            for (int c = 0; c < spans; ++c) {
                const uint32_t a = first + cloth.at(c, r), b = first + cloth.at(c + 1, r), d = first + cloth.at(c, r + 1), e = first + cloth.at(c + 1, r + 1);
                out.indices.insert(out.indices.end(), {a, d, e, a, e, b});
            }
        }
        // A hem, so its edge has some body.
        const auto hem = [&](int a, int b) {
            const float thick = 0.07f * size;
            const uint32_t i = add(cloth.points[a], facing[a], tone + 0.06f, part + 1), j = add(cloth.points[b], facing[b], tone + 0.06f, part + 1);
            const uint32_t k = add(cloth.points[a] - facing[a] * thick, facing[a], tone + 0.16f, part + 1), l = add(cloth.points[b] - facing[b] * thick, facing[b], tone + 0.16f, part + 1);
            out.indices.insert(out.indices.end(), {i, k, l, i, l, j});
        };
        for (int c = 0; c < spans; ++c) hem(cloth.at(c, cloth.rows - 1), cloth.at(c + 1, cloth.rows - 1));
        if (cloth.closed) return;
        for (int r = 0; r + 1 < cloth.rows; ++r) hem(cloth.at(0, r), cloth.at(0, r + 1)), hem(cloth.at(cloth.columns - 1, r), cloth.at(cloth.columns - 1, r + 1));
    }

    Vec3 wind(float strength) const {
        const float way = roll(kFourthSeed, 2) * 2 * kPi, much = strength * plan.motion * (1 + 0.6f * plan.fantasy);
        return {std::sin(way) * much, 0.25f * much, std::cos(way) * much};
    }

    struct Skirt {
        float from;          // The height at rest it hangs from.
        float length;
        float flare = 1.5f;  // How far its hem stands out from its waist, as a part of its length.
        float full = 1.0f;   // Extra cloth, which has to fold.
        int pleats = 0;
        float open = 0.0f;   // Half the turn left open at the front.
        int part = 24;
        float tone = 0.08f;
        float off = 0.1f;
    };
    void hang(const Skirt& cut) {
        constexpr int kColumns = 132;
        const int rows = std::clamp(static_cast<int>(cut.length / (0.3f * size)), 12, 40);
        const bool closed = cut.open <= 0.0f;
        const Vec3 middle{0, 0, joint(Form::kPelvis).z};
        const Ring ring = outline(cut.from, cut.open, 2 * kPi - cut.open, kColumns, closed, cut.off, middle);
        if (ring.at.empty()) return;
        Cloth cloth(kColumns, rows, closed);
        const float hip = joint(Form::kHip).y, knee = joint(Form::kKnee).y, wide = std::max(0.3f, joint(Form::kHip).x);
        std::vector<Vec3> rest(cloth.points.size());
        const float step = cut.length / (rows - 1);
        // How far out the body itself goes below the waist, which the cut has to clear.
        float widest = 0.0f;
        for (size_t i = 0; i < form.rests.size(); ++i) {
            const Spot& s = form.spots[i];
            if (s.arm < 0.3f && s.rest.y < cut.from && s.rest.y > hip - legLong * 0.3f) widest = std::max(widest, std::fabs(s.rest.x) + under[i]);
        }
        for (int r = 0; r < rows; ++r) {
            const float t = static_cast<float>(r) / (rows - 1), deep = cut.length * t / std::sqrt(1 + cut.flare * cut.flare);
            for (int c = 0; c < kColumns; ++c) {
                const int i = cloth.at(c, r);
                const Vec3 from = ring.rest[c];
                const float turn = std::atan2(from.x - middle.x, from.z - middle.z), around = length({from.x - middle.x, 0, from.z - middle.z});
                const float hips = ease(0.0f, 0.3f * legLong, deep) * std::max(0.0f, widest * 1.06f - around * 0.96f);
                const float wave = cut.pleats > 0 ? 0.0f : 0.1f * size * std::sin(turn * 9 + seed % 7 + 2 * noise3({std::sin(turn) * 2, 0, std::cos(turn) * 2}, seed + 11)) * t;
                const float reach = around + hips + cut.flare * deep + wave + 0.1f * size;
                rest[i] = {middle.x + std::sin(turn) * reach, from.y - deep, middle.z + std::cos(turn) * reach};
                if (r == 0) { cloth.points[i] = ring.at[c]; continue; }
                // It starts out following the legs, so none of it begins on the wrong side of them.
                const Vec3 p = rest[i];
                const float follow = ease(cut.from, hip - legLong * 0.35f, p.y), left = ease(-wide * 1.1f, wide * 1.1f, p.x), low = ease(knee + legLong * 0.15f, knee - legLong * 0.2f, p.y);
                const auto leg = [&](int side) { return form.placed(Form::kThighBone, side, p) * (1 - low) + form.placed(Form::kShinBone, side, p) * low; };
                cloth.points[i] = form.placed(Form::kHipsBone, 1, p) * (1 - follow) + (leg(1) * left + leg(-1) * (1 - left)) * follow;
            }
        }
        for (int r = 0; r < rows; ++r) {
            const float t = static_cast<float>(r) / (rows - 1);
            for (int c = 0; c < kColumns; ++c) {
                const int i = cloth.at(c, r);
                cloth.down[i] = step;
                if (!cloth.joined(c)) continue;
                const float flat = length(rest[cloth.at(c + 1, r)] - rest[i]);
                cloth.across[i] = std::max(flat * mix(1.0f, cut.full, ease(0, 0.25f, t)), 0.02f * size);
            }
        }
        if (cut.pleats > 0) {
            // Pressed pleats: in and out by turns, sharp at the waist.
            for (int r = 1; r < rows; ++r) {
                for (int c = 0; c < kColumns; ++c) {
                    const int i = cloth.at(c, r), n = kColumns / cut.pleats;
                    const float saw = std::fabs(2 * ((c % n) / static_cast<float>(n)) - 1);
                    cloth.points[i] = cloth.points[i] + ring.facing[c] * (saw * 0.3f * size);
                }
            }
        }
        const Obstacle legs = obstacle([](const Spot& s) { return s.arm < 0.5f && s.head < 0.5f; });
        drop(cloth, legs, 0.1f * size, 84, wind(0.9f));
        drape(cloth, cut.part, cut.tone);
        // What it hides can't be told from here, so the legs stay.
    }

    void cloak(float long_, float full, int part) {
        constexpr int kColumns = 96;
        const int rows = std::clamp(static_cast<int>(long_ / (0.32f * size)), 16, 46);
        const Vec3 neck = joint(Form::kNeck);
        const Ring ring = outline(neck.y - 0.4f * size, 0.42f * kPi, 1.58f * kPi, kColumns, false, 0.16f, {0, 0, neck.z});
        if (ring.at.empty()) return;
        Cloth cloth(kColumns, rows, false);
        const float step = long_ / (rows - 1);
        const Vec3 origin = form.placed(Form::kChestBone, 1, {0, 0, 0});
        for (int c = 0; c < kColumns; ++c) {
            const Vec3 from = ring.rest[c];
            const float turn = std::atan2(from.x, from.z - neck.z);
            Vec3 p = ring.at[c];
            cloth.points[cloth.at(c, 0)] = p;
            for (int r = 1; r < rows; ++r) {
                // Out over the shoulder first, then back, floating behind whoever wears it.
                const float s = (r - 0.5f) * step, out_ = 1 - ease(1.4f * size, 3.2f * size, s);
                const Vec3 way = normalize(Vec3{std::sin(turn) * mix(0.14f * full, 1.0f, out_), 0.12f, mix(-1.0f, std::cos(turn), out_)});
                p = p + (form.placed(Form::kChestBone, 1, way) - origin) * step;
                cloth.points[cloth.at(c, r)] = p + Vec3{0, 0.03f * size * noise3({c * 0.3f, r * 0.2f, 0}, seed + 12), 0};
            }
        }
        for (int r = 0; r < rows; ++r) {
            for (int c = 0; c < kColumns; ++c) {
                const int i = cloth.at(c, r);
                cloth.down[i] = step;
                if (cloth.joined(c)) cloth.across[i] = length(cloth.points[cloth.at(c + 1, r)] - cloth.points[i]) * mix(1.0f, 1.12f, std::min(1.0f, r / 6.0f));
            }
        }
        const Obstacle back = obstacle([](const Spot& s) { return s.hand < 0.5f && s.head < 0.5f && !(s.arm > 0.5f && s.alongArm > 1.3f); });
        drop(cloth, back, 0.13f * size, 110, wind(1.5f) + (form.placed(Form::kChestBone, 1, {0, 0, -1}) - origin) * (1.3f * plan.motion));
        drape(cloth, part, 0.12f);
    }

    // --- Patterns --------------------------------------------------------------------------------

    enum class Neck { kCrew, kVee, kScoop, kHigh };
    // How far below the edge of a neckline a point is.
    float below(const Spot& s, Neck neck, float deep) const {
        const Vec3 at = joint(Form::kNeck), p = s.rest;
        const float front = ease(-0.25f * size, 0.55f * size, p.z - at.z), side = std::min(1.0f, std::fabs(p.x) / (size * (neck == Neck::kScoop ? 1.25f : 0.95f)));
        float edge = at.y + (neck == Neck::kHigh ? 0.75f : 0.12f) * size;
        if (neck == Neck::kCrew) edge -= front * size * 0.75f * std::sqrt(1 - side * side * 0.9f);
        if (neck == Neck::kScoop) edge -= front * size * deep * std::sqrt(std::max(0.0f, 1 - side * side));
        if (neck == Neck::kVee) edge -= front * size * deep * (1 - side);
        return edge - p.y;
    }
    struct Top {
        Neck neck = Neck::kCrew;
        float deep = 1.2f;
        float sleeve = 0.55f;   // Where it ends along the arm, or below 0 for none.
        float hem = 0.0f;       // Its height at rest.
        float loose = 0.14f;
        float cuff = 0.0f;      // How much wider it gets by the wrist.
        float open = -1.0f;     // Half the gap down its front, in heads' tenths; below 0 it's closed.
        float lapel = 0.0f;     // How much further that gap opens up to the neck.
    };
    Shell top(const Top& t, int part, float tone) const {
        Shell shell;
        const float pit = joint(Form::kShoulder).y - 1.25f * size, strap = joint(Form::kShoulder).x * 0.86f;
        const float ribs = joint(Form::kRibs).y;
        shell.covers = [=, this](const Spot& s) {
            if (s.head > 0.5f || s.hand > 0.6f) return -size;
            if (s.arm > 0.5f && t.sleeve >= 0) return std::min((t.sleeve - s.alongArm) * armLong, 1.5f * size);
            float in = std::min(s.rest.y - t.hem, below(s, t.neck, t.deep));
            if (s.leg > 0.9f) in = std::min(in, s.rest.y - t.hem);
            if (t.sleeve < 0) in = std::min(in, (0.5f - s.arm) * 2.5f * size), in = std::min(in, strap - std::fabs(s.rest.x) + 2.0f * std::max(0.0f, pit - s.rest.y));
            if (t.open >= 0 && s.rest.z > joint(Form::kNeck).z - 0.2f * size) in = std::min(in, std::fabs(s.rest.x) - size * (t.open + t.lapel * std::max(0.0f, (s.rest.y - ribs + 0.6f * size) / (4 * size))));
            return in;
        };
        shell.ease = [=, this](const Spot& s) {
            if (s.arm > 0.5f) return t.loose * (0.8f + 0.3f * s.alongArm) + t.cuff * ease(0.7f, 2.0f, s.alongArm);
            // It hangs from the chest rather than following the waist in.
            const float waist = (s.rest.y - joint(Form::kWaist).y) / (1.6f * size);
            return t.loose * (1 + 0.9f * std::exp(-waist * waist)) * (1 - 0.6f * ease(0.5f, -0.3f, (joint(Form::kNeck).y - s.rest.y) / size));
        };
        shell.smooth = t.loose > 0.1f ? 0.8f : 0.55f;
        shell.passes = t.loose > 0.1f ? 22 : 9;
        shell.folds = std::min(1.5f, 0.35f + t.loose * 4.0f);
        shell.part = part, shell.tone = tone;
        return shell;
    }
    Shell trousers(float waist, float to, float loose, float flare, int part, float tone) const {
        Shell shell;
        shell.covers = [=, this](const Spot& s) {
            if (s.arm > 0.4f || s.head > 0.5f) return -size;
            const float up = waist - s.rest.y;
            return s.leg > 0.5f ? std::min(up, (to - s.alongLeg) * legLong) : up;
        };
        shell.ease = [=](const Spot& s) { return loose * (0.55f + 0.45f * ease(0.0f, 0.8f, s.alongLeg)) + flare * ease(0.9f, 2.0f, s.alongLeg); };
        shell.smooth = 0.75f, shell.passes = loose > 0.1f ? 18 : 8;
        shell.folds = std::min(1.5f, 0.4f + loose * 4.0f);
        shell.part = part, shell.tone = tone;
        return shell;
    }
    // A strip around the body between two heights: a belt, or a collar.
    void band(float low, float high, float thick, int part, float tone) {
        Shell shell;
        shell.covers = [=, this](const Spot& s) { return s.arm > 0.4f || s.head > 0.7f ? -size : std::min(s.rest.y - low, high - s.rest.y); };
        shell.ease = [=](const Spot&) { return thick; };
        shell.smooth = 0.5f, shell.passes = 4, shell.folds = 0, shell.part = part, shell.tone = tone;
        wear(shell);
    }
    void collar(float high, float flare, float gap, int part, float tone) {
        const Vec3 neck = joint(Form::kNeck);
        Shell shell;
        shell.covers = [=, this](const Spot& s) {
            if (s.arm > 0.4f || s.head > 0.8f) return -size;
            const float front = ease(-0.2f * size, 0.6f * size, s.rest.z - neck.z), across = std::fabs(s.rest.x) / size, tip = front * size * (0.5f + 0.45f * std::exp(-std::pow((across - gap - 0.3f) / 0.3f, 2.0f)));
            const float in = std::min({s.rest.y - (neck.y - 0.05f * size - tip), neck.y + high * size - front * 0.55f * size - s.rest.y, (1.0f + 0.3f * front - across) * size});
            return s.rest.z > neck.z ? std::min(in, std::fabs(s.rest.x) - gap * size) : in;
        };
        shell.ease = [=, this](const Spot& s) { return 0.07f + flare * ease(neck.y - 0.5f * size, neck.y + high * size, s.rest.y); };
        shell.smooth = 0.6f, shell.passes = 8, shell.folds = 0, shell.part = part, shell.tone = tone;
        shell.hides = false;
        wear(shell);
    }
    void cuffs(float from, float to, float thick, int part, float tone) {
        Shell shell;
        shell.covers = [=, this](const Spot& s) { return s.arm < 0.5f ? -size : std::min(s.alongArm - from, to - s.alongArm) * armLong; };
        shell.ease = [=](const Spot&) { return thick; };
        shell.smooth = 0.5f, shell.passes = 4, shell.folds = 0, shell.part = part, shell.tone = tone;
        wear(shell);
    }
    void pocket(float x, float y, float wide, float high, int part, float tone) {
        Shell shell;
        const float front = joint(Form::kPelvis).z;
        shell.covers = [=, this](const Spot& s) { return s.arm > 0.4f || s.rest.z < front ? -size : std::min(wide - std::fabs(std::fabs(s.rest.x) - x), high - std::fabs(s.rest.y - y)); };
        shell.ease = [](const Spot&) { return 0.11f; };
        shell.smooth = 0.5f, shell.passes = 5, shell.folds = 0, shell.part = part, shell.tone = tone, shell.lip = 0.06f;
        wear(shell);
    }
    void button(const std::vector<Vec3>& rests, const std::vector<Vec3>& at, const std::vector<Vec3>& ways, float x, float y, float wide, int part) {
        float best = 0.5f * size * size;
        int found = -1;
        for (size_t i = 0; i < rests.size(); ++i) {
            const float dx = rests[i].x - x, dy = rests[i].y - y, far = dx * dx + dy * dy;
            if (rests[i].z > joint(Form::kPelvis).z && far < best) best = far, found = static_cast<int>(i);
        }
        if (found < 0) return;
        const Frame f = standing(at[found], ways[found]);
        constexpr int kSides = 16;
        const float rings[][2] = {{1, 0}, {1, 0.05f}, {0.7f, 0.085f}, {0, 0.07f}};
        const uint32_t first = static_cast<uint32_t>(out.positions.size());
        for (const auto& [r, h] : rings) {
            for (int i = 0; i < kSides; ++i) {
                const float a = 2 * kPi * i / kSides;
                add(f.at({std::sin(a) * r * wide, h * size, std::cos(a) * r * wide}), normalize(f.along({std::sin(a) * (h < 0.06f ? 1.0f : 0.2f), 1, std::cos(a) * (h < 0.06f ? 1.0f : 0.2f)})), 0.24f, part);
            }
        }
        for (uint32_t k = 0; k < 3; ++k) {
            for (uint32_t i = 0; i < kSides; ++i) {
                const uint32_t a = first + k * kSides + i, b = first + k * kSides + (i + 1) % kSides;
                out.indices.insert(out.indices.end(), {a, b, b + kSides, a, b + kSides, a + kSides});
            }
        }
    }

    // A shoe drawn around the foot as it is at rest, with a sole.
    void shoes(float shaft) {
        if (shaft > 0) {
            Shell shell;
            shell.covers = [=, this](const Spot& s) { return s.leg < 0.5f || (s.foot > 0.3f && s.rest.z > joint(Form::kAnkle).z + 0.75f * size) ? -size : std::min(s.alongLeg - 2 + shaft, 2.05f - s.alongLeg) * legLong; };
            shell.ease = [=](const Spot& s) { return 0.12f + 0.07f * ease(1.9f, 2 - shaft, s.alongLeg); };
            shell.smooth = 0.7f, shell.passes = 12, shell.folds = 0.55f, shell.part = 46, shell.tone = 0.26f;
            wear(shell);
        }
        const Vec3 ankle = joint(Form::kAnkle), toe = joint(Form::kToe);
        const Vec3 ahead = normalize({toe.x - ankle.x, 0, toe.z - ankle.z}), side{ahead.z, 0, -ahead.x};
        float back = 1e9f, tip = -1e9f, bottom = 1e9f;
        std::vector<Vec3> foot;  // Along it, across it, and up.
        for (const Spot& s : form.spots) {
            if (s.leg < 0.5f || s.rest.x < 0 || s.rest.y > ankle.y + 0.1f * size) continue;
            const Vec3 d = s.rest - ankle;
            const Vec3 p{dot(d, ahead), dot(d, side), s.rest.y};
            foot.push_back(p);
            back = std::min(back, p.x), tip = std::max(tip, p.x), bottom = std::min(bottom, p.z);
        }
        if (foot.empty()) return;
        const float pad = 0.09f * size, pointed = roll(kThirdSeed, 90), sole = 0.14f * size;
        constexpr int kSlices = 26, kSides = 30;
        float low[kSlices], high[kSlices], up[kSlices];
        const float from = back - pad * 2.6f, to = tip + pad * (1.2f + 2.5f * pointed), most = ankle.y + 0.2f * size;
        for (int i = 0; i < kSlices; ++i) {
            const float x = mix(from, to, static_cast<float>(i) / (kSlices - 1));
            low[i] = 1e9f, high[i] = -1e9f, up[i] = bottom;
            float reach = (to - from) / kSlices * 1.6f;
            for (int k = 0; k < 6 && high[i] < low[i]; ++k, reach *= 2) {
                for (const Vec3& p : foot) {
                    if (std::fabs(p.x - x) > reach) continue;
                    low[i] = std::min(low[i], p.y), high[i] = std::max(high[i], p.y), up[i] = std::max(up[i], std::min(p.z, most));
                }
            }
        }
        for (int pass = 0; pass < 4; ++pass) {
            for (float* line : {low, high, up}) {
                float last = line[0];
                for (int i = 1; i + 1 < kSlices; ++i) {
                    const float now = line[i];
                    line[i] = (last + now * 2 + line[i + 1]) * 0.25f, last = now;
                }
            }
        }
        for (const int which : {1, -1}) {
            const auto put = [&](Vec3 p) {
                const Vec3 rest = ankle + ahead * p.x + side * p.y;
                return form.placed(Form::kFootBone, which, {rest.x * which, p.z, rest.z});
            };
            const auto loft = [&](const auto& point, int rows, int part, float tone) {
                const uint32_t first = static_cast<uint32_t>(out.positions.size());
                for (int r = 0; r < rows; ++r) for (int c = 0; c <= kSides; ++c) add(put(point(r, 2 * kPi * (c % kSides) / kSides)), {}, tone, part);
                std::vector<Vec3> sum(out.positions.size() - first);
                for (int r = 0; r + 1 < rows; ++r) {
                    for (int c = 0; c < kSides; ++c) {
                        const uint32_t a = r * (kSides + 1) + c, b = a + 1, d = a + kSides + 1, e = d + 1;
                        Vec3 n = cross(out.positions[first + e] - out.positions[first + a], out.positions[first + d] - out.positions[first + b]) * static_cast<float>(-which);
                        for (const uint32_t i : {a, b, d, e}) sum[i] = sum[i] + n;
                        if (which > 0) out.indices.insert(out.indices.end(), {first + a, first + b, first + e, first + a, first + e, first + d});
                        else out.indices.insert(out.indices.end(), {first + a, first + e, first + b, first + a, first + d, first + e});
                    }
                }
                for (int r = 0; r < rows; ++r) sum[r * (kSides + 1)] = sum[r * (kSides + 1) + kSides] = sum[r * (kSides + 1)] + sum[r * (kSides + 1) + kSides];
                for (size_t i = 0; i < sum.size(); ++i) out.normals[first + i] = normalize(sum[i]);
            };
            const auto round = [&](int r) { const float t = static_cast<float>(r) / (kSlices - 1); return std::pow(std::max(0.0f, 1 - std::pow(std::fabs(2 * t - 1), t > 0.5f ? 5.0f - 2.4f * pointed : 7.0f)), 0.5f); };
            const auto power = [](float v, float k) { return v < 0 ? -std::pow(-v, k) : std::pow(v, k); };
            loft([&](int r, float a) {
                const float t = static_cast<float>(r) / (kSlices - 1), open = round(r), half = ((high[r] - low[r]) * 0.5f + pad) * open, tall = (up[r] - bottom + pad) * mix(0.35f, 1.0f, open);
                const float s = power(std::sin(a), 0.75f), c = std::cos(a);
                return Vec3{mix(from, to, t), (low[r] + high[r]) * 0.5f + s * half * (c > 0 ? 1 - 0.25f * c * c : 1.0f), bottom + std::max(0.0f, tall * (0.3f + 0.7f * power(c, 0.8f)))};
            }, kSlices, 48, 0.24f);
            loft([&](int r, float a) {
                const float t = static_cast<float>(r) / (kSlices - 1), open = round(r), half = ((high[r] - low[r]) * 0.5f + pad * 1.5f) * open;
                const float heel = t < 0.34f ? 0.5f : 0.0f;
                const float c = power(std::cos(a), 0.3f);
                return Vec3{mix(from - pad * 0.4f, to + pad * 0.4f, t), (low[r] + high[r]) * 0.5f + power(std::sin(a), 0.5f) * half, bottom + (c > 0 ? c * 0.5f : c * (0.5f + heel)) * sole};
            }, kSlices, 50, 0.36f);
        }
        for (size_t i = 0; i < form.spots.size(); ++i) {
            const Spot& s = form.spots[i];
            if (s.leg > 0.5f && s.rest.y < ankle.y + 0.05f * size) covered[i] = size;
        }
    }

    // --- Outfits ---------------------------------------------------------------------------------

    float waist() const { return joint(Form::kWaist).y; }
    float hips() const { return joint(Form::kHip).y; }

    void plainTrousers() {
        const float loose = roll(kThirdSeed, 10, 0.06f, 0.24f) * (1 + 0.8f * plan.fantasy), flare = odds(11, 0.35f) ? roll(kThirdSeed, 12, 0.1f, 0.42f) * (1 + plan.fantasy) : 0.0f;
        wear(trousers(waist() - 0.15f * size, 1.97f, loose, flare, 12, 0.2f));
    }
    void row(float from, float to, int count, float x, float wide) {
        const std::vector<Vec3> rests = sewn, at = sewnAt, ways = sewnOut;
        for (int i = 0; i < count; ++i) {
            const float y = mix(from, to, count > 1 ? static_cast<float>(i) / (count - 1) : 0.5f);
            button(rests, at, ways, x, y, wide * size, 52);
            if (x > 0.2f * size) button(rests, at, ways, -x, y, wide * size, 52);
        }
    }

    void casual() {
        if (odds(20, 0.25f)) wear(trousers(waist() - 0.15f * size, roll(kThirdSeed, 21, 0.55f, 1.05f), 0.2f, 0.12f, 12, 0.2f));
        else plainTrousers();
        shoes(odds(22, 0.25f) ? 0.35f : 0.0f);
        const int look = static_cast<int>(roll(kThirdSeed, 23) * 4);  // A T-shirt, a shirt, a sweater, and a hoodie's cut.
        Top t;
        t.neck = look == 0 ? (odds(24, 0.3f) ? Neck::kVee : Neck::kCrew) : look == 2 && odds(25, 0.45f) ? Neck::kHigh : Neck::kCrew;
        t.sleeve = look == 0 ? roll(kThirdSeed, 26, 0.45f, 0.85f) : roll(kThirdSeed, 27) < 0.3f ? roll(kThirdSeed, 28, 1.1f, 1.45f) : 1.94f;
        t.hem = mix(waist() - 0.5f * size, hips() - 0.5f * size, roll(kThirdSeed, 29));
        t.loose = roll(kThirdSeed, 30, 0.1f, 0.26f) * (1 + 0.8f * plan.fantasy);
        wear(top(t, 14, 0.04f));
        if (look == 1) {
            row(joint(Form::kNeck).y - 1.2f * size, t.hem + 0.5f * size, 6, 0, 0.075f);
            collar(0.42f, 0.16f, 0.14f, 16, 0.02f);
            if (t.sleeve > 1.5f) cuffs(t.sleeve - 0.2f, t.sleeve + 0.02f, 0.03f, 18, 0.02f);
        } else if (look >= 2) {
            band(t.hem - 0.02f * size, t.hem + 0.42f * size, 0.07f, 20, 0.08f);
            cuffs(t.sleeve - 0.17f, t.sleeve + 0.02f, 0.05f, 18, 0.08f);
            if (t.neck != Neck::kHigh) collar(look == 3 ? 0.65f : 0.3f, look == 3 ? 0.42f : 0.05f, 0.0f, 16, 0.08f);
            if (look == 3) pocket(0.0f, waist() + 0.1f * size, 1.0f * size, 0.55f * size, 22, 0.06f);
        }
    }

    void coat() {
        plainTrousers();
        shoes(odds(40, 0.5f) ? roll(kThirdSeed, 41, 0.3f, 0.75f) : 0.0f);
        Top shirt;
        shirt.sleeve = -1, shirt.hem = waist() - 0.3f * size, shirt.loose = 0.07f, shirt.neck = odds(42, 0.5f) ? Neck::kHigh : Neck::kCrew;
        wear(top(shirt, 14, 0.0f));
        const float belt = waist() - 0.1f * size;
        Top t;
        t.neck = Neck::kCrew, t.sleeve = 1.92f, t.hem = belt, t.loose = roll(kThirdSeed, 43, 0.15f, 0.26f) * (1 + 0.6f * plan.fantasy), t.cuff = roll(kThirdSeed, 44, 0.0f, 0.18f);
        t.open = roll(kThirdSeed, 45, 0.02f, 0.5f), t.lapel = roll(kThirdSeed, 46, 0.6f, 1.5f);
        wear(top(t, 26, 0.13f));
        if (t.open < 0.25f) row(belt + 0.5f * size, joint(Form::kRibs).y + 0.3f * size, 3, odds(47, 0.5f) ? 0.55f * size : t.open * size + 0.28f * size, 0.1f);
        collar(roll(kThirdSeed, 48, 0.5f, 1.0f), roll(kThirdSeed, 49, 0.2f, 0.5f), 0.45f, 28, 0.16f);
        cuffs(1.7f, 1.94f, 0.05f, 18, 0.16f);
        Skirt tail;
        tail.from = belt, tail.length = mix(1.2f, 7.6f, roll(kThirdSeed, 50)) * 0.9f * size, tail.flare = roll(kThirdSeed, 51, 0.12f, 0.4f) * (1 + plan.fantasy), tail.full = roll(kThirdSeed, 52, 1.0f, 1.2f);
        tail.open = 0.05f + t.open * 0.28f, tail.part = 24, tail.tone = 0.13f, tail.off = t.loose * 1.1f;
        hang(tail);
        if (odds(53, 0.6f)) band(belt - 0.16f * size, belt + 0.22f * size, 0.13f, 30, 0.3f);
    }

    void dress() {
        shoes(0);
        const float from = odds(60, 0.3f) ? joint(Form::kRibs).y - 0.2f * size : waist() + roll(kThirdSeed, 61, -0.25f, 0.2f) * size;
        Top t;
        t.neck = static_cast<Neck>(std::min(3, static_cast<int>(roll(kThirdSeed, 62) * 4))), t.deep = roll(kThirdSeed, 63, 1.2f, 2.3f);
        t.sleeve = odds(64, 0.4f) ? -1.0f : odds(65, 0.5f) ? roll(kThirdSeed, 66, 0.3f, 0.7f) : 1.9f;
        t.cuff = t.sleeve > 1 && odds(67, 0.4f) ? roll(kThirdSeed, 68, 0.2f, 0.6f) : 0.0f;
        t.hem = from, t.loose = 0.07f;
        wear(top(t, 14, 0.06f));
        Skirt skirt_;
        skirt_.from = from, skirt_.length = mix(3.6f, 9.4f, roll(kThirdSeed, 69)) * legLong / 4.2f, skirt_.flare = roll(kThirdSeed, 70, 0.1f, 0.75f) * (1 + 0.6f * plan.fantasy), skirt_.full = roll(kThirdSeed, 71, 1.0f, 1.35f);
        skirt_.tone = 0.06f;
        hang(skirt_);
        if (odds(72, 0.5f)) band(from - 0.1f * size, from + roll(kThirdSeed, 73, 0.15f, 0.5f) * size, 0.1f, 30, 0.22f);
    }

    void skirt() {
        shoes(odds(80, 0.45f) ? roll(kThirdSeed, 81, 0.35f, 0.85f) : 0.0f);
        const float from = waist() - 0.1f * size;
        Top t;
        t.neck = static_cast<Neck>(std::min(3, static_cast<int>(roll(kThirdSeed, 82) * 4))), t.deep = 1.4f;
        t.sleeve = odds(83, 0.2f) ? -1.0f : odds(84, 0.5f) ? roll(kThirdSeed, 85, 0.35f, 0.8f) : 1.92f;
        t.loose = roll(kThirdSeed, 86, 0.07f, 0.2f), t.hem = from - 0.25f * size;
        wear(top(t, 14, 0.02f));
        Skirt cut;
        cut.from = from, cut.length = mix(2.8f, 8.0f, roll(kThirdSeed, 87)) * legLong / 4.2f, cut.flare = roll(kThirdSeed, 88, 0.12f, 0.8f) * (1 + 0.6f * plan.fantasy);
        cut.pleats = odds(89, 0.4f) ? 22 : 0, cut.full = cut.pleats > 0 ? 1.5f : roll(kThirdSeed, 91, 1.0f, 1.3f), cut.tone = 0.18f;
        hang(cut);
        band(from - 0.12f * size, from + 0.3f * size, 0.13f, 30, 0.24f);
    }

    void robe() {
        wear(trousers(waist(), 1.9f, 0.1f, 0.0f, 12, 0.22f));
        shoes(odds(100, 0.5f) ? 0.4f : 0.0f);
        const float from = waist() + 0.1f * size;
        Top inner;
        inner.sleeve = -1, inner.hem = from, inner.loose = 0.06f;
        wear(top(inner, 14, 0.0f));
        Top t;
        t.neck = Neck::kVee, t.deep = roll(kThirdSeed, 101, 1.6f, 3.0f), t.sleeve = roll(kThirdSeed, 102, 1.55f, 1.95f), t.cuff = roll(kThirdSeed, 103, 0.35f, 1.0f) * (1 + 0.6f * plan.fantasy), t.loose = 0.17f, t.hem = from;
        wear(top(t, 26, 0.1f));
        Skirt cut;
        cut.from = from, cut.length = mix(5.0f, 9.7f, roll(kThirdSeed, 104)) * legLong / 4.2f, cut.flare = roll(kThirdSeed, 105, 0.12f, 0.4f) * (1 + plan.fantasy), cut.full = roll(kThirdSeed, 106, 1.05f, 1.25f), cut.tone = 0.1f, cut.off = 0.2f;
        cut.open = odds(107, 0.4f) ? 0.06f : 0.0f;
        hang(cut);
        band(from - 0.35f * size, from + roll(kThirdSeed, 108, 0.1f, 0.65f) * size, 0.14f, 30, 0.26f);
        if (odds(109, 0.35f)) cloak(roll(kThirdSeed, 110, 3.5f, 8.0f) * size, 2.5f, 34);
    }

    void cape() {
        plainTrousers();
        shoes(odds(120, 0.75f) ? roll(kThirdSeed, 121, 0.45f, 0.95f) : 0.0f);
        Top t;
        t.neck = Neck::kCrew, t.sleeve = 1.92f, t.hem = hips() - roll(kThirdSeed, 122, -0.4f, 0.9f) * size, t.loose = roll(kThirdSeed, 123, 0.07f, 0.18f);
        wear(top(t, 14, 0.06f));
        if (odds(124, 0.6f)) cuffs(1.3f, 1.95f, 0.08f, 18, 0.26f);
        band(waist() - 0.25f * size, waist() + 0.2f * size, 0.13f, 30, 0.3f);
        cloak(mix(6.0f, 12.5f, roll(kThirdSeed, 125)) * size * (1 + 0.3f * plan.fantasy), roll(kThirdSeed, 126, 2.0f, 5.0f), 24);
        collar(roll(kThirdSeed, 127, 0.3f, 1.0f), roll(kThirdSeed, 128, 0.1f, 0.5f), 0.1f, 28, 0.18f);
    }

    void sport() {
        wear(trousers(waist() - 0.2f * size, odds(140, 0.65f) ? roll(kThirdSeed, 141, 0.35f, 0.85f) : 1.9f, roll(kThirdSeed, 142, 0.04f, 0.24f), odds(143, 0.5f) ? 0.12f : 0.0f, 12, 0.22f));
        shoes(odds(144, 0.3f) ? 0.3f : 0.0f);
        Top t;
        t.neck = odds(145, 0.5f) ? Neck::kScoop : Neck::kCrew, t.deep = roll(kThirdSeed, 146, 1.2f, 1.9f), t.sleeve = odds(147, 0.7f) ? -1.0f : 0.5f;
        t.hem = odds(148, 0.3f) ? joint(Form::kRibs).y - 0.1f * size : waist() - 0.7f * size, t.loose = roll(kThirdSeed, 149, 0.05f, 0.16f);
        wear(top(t, 14, 0.03f));
        band(waist() - 0.5f * size, waist() - 0.1f * size, 0.02f, 30, 0.26f);
        if (odds(150, 0.4f)) cuffs(1.75f, 1.95f, 0.05f, 18, 0.02f);
    }

    // The skin that still shows, drawn after the clothes are on.
    void body() {
        std::vector<Form::Face> faces;
        for (const Form::Face& q : form.faces) {
            bool hidden = true;
            for (const uint32_t i : q) hidden = hidden && covered[i] > 0.3f * size;
            if (!hidden) faces.push_back(q);
        }
        std::vector<Vec3> points = form.points, tones(points.size());
        for (size_t i = 0; i < tones.size(); ++i) tones[i].x = form.tones[i];
        if (fine) {
            std::vector<Form::Face> same = faces;
            humanSplit(tones, same);
            humanSplit(points, faces);
        }
        const std::vector<Vec3> facing = facesOut(points, faces);
        std::vector<uint32_t> named(points.size(), UINT32_MAX);
        for (const Form::Face& q : faces) {
            uint32_t n[4];
            for (int k = 0; k < 4; ++k) {
                if (named[q[k]] == UINT32_MAX) named[q[k]] = add(points[q[k]], facing[q[k]], tones[q[k]].x, 0);
                n[k] = named[q[k]];
            }
            out.indices.insert(out.indices.end(), {n[0], n[1], n[2], n[0], n[2], n[3]});
        }
        const uint32_t base = static_cast<uint32_t>(out.positions.size());
        const HumanMesh& worn = form.worn;
        for (size_t i = 0; i < worn.positions.size(); ++i) add(worn.positions[i], worn.normals[i], worn.tones[i], worn.parts[i]);
        for (const uint32_t i : worn.indices) out.indices.push_back(base + i);
    }
};

}  // namespace

HumanMesh dressed(const HumanForm& form, const ScenePlan& plan, bool grounded, bool fine) { return Tailor(form, plan, grounded, fine).make(); }

}  // namespace cappuccino
