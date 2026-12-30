// Bakes the human models the app draws into engine/src/human_data.cpp.
//
//   c++ -std=c++20 -O2 engine/tools/bake_human.cpp -o bake && ./bake <folder> > engine/src/human_data.cpp
//
// The folder holds these files from MakeHuman (github.com/makehumancommunity/makehuman, under
// makehuman/data), all released as CC0: 3dobjs/base.obj, and from targets/macrodetails the young
// african, asian, and caucasian targets, universal-*-young-maxmuscle-averageweight, and
// proportions/*-young-averagemuscle-averageweight-idealproportions, for female and male.
// The skeleton's weights are worked out here from the mesh and its joint markers.

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <fstream>
#include <map>
#include <set>
#include <sstream>
#include <string>
#include <vector>

struct V {
    double x = 0, y = 0, z = 0;
};
static V operator+(V a, V b) { return {a.x + b.x, a.y + b.y, a.z + b.z}; }
static V operator-(V a, V b) { return {a.x - b.x, a.y - b.y, a.z - b.z}; }
static V operator*(V a, double k) { return {a.x * k, a.y * k, a.z * k}; }
static double dot(V a, V b) { return a.x * b.x + a.y * b.y + a.z * b.z; }
static double len(V a) { return std::sqrt(dot(a, a)); }

static std::string folder;
static std::vector<V> base;
static std::map<std::string, std::vector<std::vector<int>>> groups;

static void readBase() {
    std::ifstream in(folder + "/base.obj");
    std::string line, group;
    while (std::getline(in, line)) {
        std::istringstream words(line);
        std::string kind;
        words >> kind;
        if (kind == "v") {
            V p;
            words >> p.x >> p.y >> p.z;
            base.push_back(p);
        } else if (kind == "g") {
            words >> group;
        } else if (kind == "f") {
            std::vector<int> face;
            std::string token;
            while (words >> token) face.push_back(std::atoi(token.c_str()) - 1);
            groups[group].push_back(face);
        }
    }
}

static void apply(std::vector<V>& mesh, const std::string& name, double amount) {
    std::ifstream in(folder + "/" + name + ".target");
    if (!in) std::fprintf(stderr, "missing %s\n", name.c_str());
    std::string line;
    while (std::getline(in, line)) {
        if (line.empty() || line[0] == '#') continue;
        std::istringstream words(line);
        int index;
        V d;
        if (words >> index >> d.x >> d.y >> d.z) mesh[index] = mesh[index] + d * amount;
    }
}

static V marker(const std::vector<V>& mesh, const std::string& name) {
    std::set<int> corners;
    for (const auto& face : groups.at("joint-" + name)) corners.insert(face.begin(), face.end());
    V sum;
    for (int i : corners) sum = sum + mesh[i];
    return sum * (1.0 / corners.size());
}

// The markers kept for posing, in the order of HumanJoint in human.h; left side only.
static const char* kMarkers[] = {
    "pelvis", "spine-4", "spine-2", "neck", "head", "head-2", "l-clavicle", "l-shoulder", "l-elbow", "l-hand",
    "l-finger-1-1", "l-finger-1-2", "l-finger-1-3", "l-finger-1-4", "l-finger-2-1", "l-finger-2-2", "l-finger-2-3",
    "l-finger-2-4", "l-finger-3-1", "l-finger-3-2", "l-finger-3-3", "l-finger-3-4", "l-finger-4-1", "l-finger-4-2",
    "l-finger-4-3", "l-finger-4-4", "l-finger-5-1", "l-finger-5-2", "l-finger-5-3", "l-finger-5-4",
    "l-upper-leg", "l-knee", "l-ankle", "l-foot-1", "l-foot-2",
};

constexpr double kPit = 0.8;  // How much of the arm's hold on the armpit goes to the ribs.

struct Bone {
    V from, to;
    double radius;
    int side;  // 0 middle, 1 left, -1 right.
};

static double distanceTo(const Bone& bone, V p, double* along = nullptr) {
    const V d = bone.to - bone.from;
    const double t = std::clamp(dot(p - bone.from, d) / std::max(dot(d, d), 1e-9), 0.0, 1.0);
    if (along) *along = t;
    return len(p - (bone.from + d * t));
}

int main(int argc, char** argv) {
    if (argc < 2) return 1;
    folder = argv[1];
    readBase();
    const auto& bodyFaces = groups.at("body");
    const int bodyCount = 13380;
    std::vector<std::set<int>> around(bodyCount);
    for (const auto& face : bodyFaces) {
        for (int k = 0; k < 4; ++k) {
            around[face[k]].insert(face[(k + 1) % 4]);
            around[face[(k + 1) % 4]].insert(face[k]);
        }
    }
    std::vector<std::vector<V>> bodies;
    std::vector<int> peaks;
    for (const std::string sex : {"female", "male"}) {
        std::vector<V> mesh = base;
        for (const std::string face : {"african", "asian", "caucasian"}) apply(mesh, face + "-" + sex + "-young", 1.0 / 3);
        apply(mesh, "universal-" + sex + "-young-maxmuscle-averageweight", sex == "male" ? 0.42 : 0.3);
        apply(mesh, sex + "-young-averagemuscle-averageweight-idealproportions", 0.7);
        // A plain studio mannequin: details of the chest and groin are smoothed over, as on a
        // drawing doll. The same points move in both bodies, since they share their faces.
        const auto smooth = [&](V center, double reach, int passes) {
            for (int pass = 0; pass < passes; ++pass) {
                std::vector<std::pair<int, V>> moved;
                for (int i = 0; i < bodyCount; ++i) {
                    const double d = len(mesh[i] - center);
                    if (d > reach) continue;
                    V sum;
                    for (int n : around[i]) sum = sum + mesh[n];
                    const double k = std::min(1.0, (reach - d) / (reach * 0.8)) * 0.7;
                    moved.push_back({i, mesh[i] * (1 - k) + sum * (k / around[i].size())});
                }
                for (auto& [i, p] : moved) mesh[i] = p;
            }
        };
        if (peaks.empty()) {
            const double top = marker(mesh, "neck").y, low = marker(mesh, "spine-2").y - 0.6;
            for (const int side : {1, -1}) {
                int peak = -1;
                for (int i = 0; i < bodyCount; ++i) {
                    const V p = mesh[i];
                    if (p.x * side < 0.45 || p.x * side > 1.7 || p.y > top - 1.2 || p.y < low) continue;
                    if (peak < 0 || p.z > mesh[peak].z) peak = i;
                }
                peaks.push_back(peak);
            }
            int lowest = -1;
            for (int i = 0; i < bodyCount; ++i) {
                if (std::fabs(mesh[i].x) < 0.03 && (lowest < 0 || mesh[i].y < mesh[lowest].y)) lowest = i;
            }
            peaks.push_back(lowest);
        }
        for (const int side : {0, 1}) smooth(mesh[peaks[side]], sex == "male" ? 0.34 : 0.36, 260);
        smooth(mesh[peaks[2]] + V{0, 0.25, 0.35}, 0.75, 160);
        bodies.push_back(mesh);
    }

    std::vector<V> mean(base.size());
    for (size_t i = 0; i < base.size(); ++i) mean[i] = (bodies[0][i] + bodies[1][i]) * 0.5;
    const auto at = [&](const std::string& name) { return marker(mean, name); };

    // Bones in the order of HumanBone in human.h. Long bones that twist are split in two later.
    std::vector<Bone> bones;
    const V hipL = at("l-upper-leg"), hipR = at("r-upper-leg");
    bones.push_back({hipL + V{-0.3, 0.35, 0}, hipR + V{0.3, 0.35, 0}, 0.95, 0});
    bones.push_back({at("spine-4") + V{0, 0.35, 0.2}, at("spine-2") + V{0, -0.1, 0.2}, 0.95, 0});
    bones.push_back({at("spine-2") + V{0, 0.5, 0.2}, at("neck") + V{0, -0.9, 0}, 1.25, 0});
    bones.push_back({at("neck") + V{0, -0.1, 0}, at("head") + V{0, -0.3, -0.1}, 0.55, 0});
    bones.push_back({at("head") + V{0, 0.2, 0.3}, at("head-2") + V{0, -0.7, 0}, 0.85, 0});
    for (const std::string s : {"l", "r"}) {
        const int side = s == "l" ? 1 : -1;
        const auto j = [&](const std::string& name) { return at(s + "-" + name); };
        bones.push_back({j("clavicle") + V{side * 0.3, 0, 0}, j("shoulder") + V{side * -0.35, 0.15, 0}, 0.35, side});
        bones.push_back({{}, {}, -2, side});
        bones.push_back({j("shoulder"), j("elbow"), 0.45, side});
        bones.push_back({{}, {}, -1, side});
        bones.push_back({j("elbow"), j("hand"), 0.32, side});
        bones.push_back({{}, {}, -1, side});
        bones.push_back({j("hand"), (j("finger-2-1") + j("finger-4-1")) * 0.5, 0.22, side});
        for (int finger = 1; finger <= 5; ++finger) {
            for (int part = 1; part <= 3; ++part) {
                const std::string f = "finger-" + std::to_string(finger) + "-";
                bones.push_back({j(f + std::to_string(part)), j(f + std::to_string(part + 1)), 0.09, side});
            }
        }
        bones.push_back({{}, {}, -2, side});
        bones.push_back({j("upper-leg") + V{0, -0.3, 0}, j("knee"), 0.75, side});
        bones.push_back({{}, {}, -1, side});
        bones.push_back({j("knee"), j("ankle"), 0.45, side});
        bones.push_back({j("ankle"), j("foot-1"), 0.35, side});
        bones.push_back({j("foot-1"), j("foot-2"), 0.2, side});
    }
    const int boneCount = static_cast<int>(bones.size());

    // Each point belongs to the bone whose capsule it's nearest, then the ownership spreads over
    // the surface like heat, so skin near a joint follows both sides of it.
    std::vector<int> owner(bodyCount);
    std::vector<double> hold(bodyCount);
    for (int i = 0; i < bodyCount; ++i) {
        double best = 1e9;
        for (int b = 0; b < boneCount; ++b) {
            if (bones[b].radius < 0 || bones[b].side * mean[i].x < -0.02) continue;
            const double d = distanceTo(bones[b], mean[i]) - bones[b].radius;
            if (d < best) {
                best = d;
                owner[i] = b;
            }
        }
        double edge = 0;
        for (int n : around[i]) edge += len(mean[n] - mean[i]);
        edge /= around[i].size();
        // Bigger parts bend over a longer stretch of skin.
        const double spread = bones[owner[i]].radius < 0.15 ? 0.055 : std::clamp(bones[owner[i]].radius, 0.2, 0.42);
        hold[i] = edge * edge / (spread * spread) * around[i].size();
    }
    std::vector<std::vector<float>> weight(boneCount, std::vector<float>(bodyCount, 0));
    for (int b = 0; b < boneCount; ++b) {
        if (bones[b].radius < 0) continue;
        auto& w = weight[b];
        for (int i = 0; i < bodyCount; ++i) w[i] = owner[i] == b;
        for (int pass = 0; pass < 300; ++pass) {
            for (int step = 0; step < bodyCount; ++step) {
                const int i = pass % 2 ? bodyCount - 1 - step : step;
                double sum = owner[i] == b ? hold[i] : 0;
                for (int n : around[i]) sum += w[n];
                w[i] = static_cast<float>(sum / (hold[i] + around[i].size()));
            }
        }
    }
    // The hollow of the armpit is as near to the arm as to the ribs, but it stays with the ribs. If it
    // went up with the arm, it would spread into a wing.
    for (int b = 0; b + 1 < boneCount; ++b) {
        if (b == 0 || bones[b - 1].radius != -2 || bones[b].radius > 0.6) continue;
        const V along = (bones[b].to - bones[b].from) * (1 / len(bones[b].to - bones[b].from));
        const V in = V{-bones[b].side * 1.0, 0, 0} - along * dot(V{-bones[b].side * 1.0, 0, 0}, along);
        const auto ease = [](double low, double high, double v) {
            const double t = std::clamp((v - low) / (high - low), 0.0, 1.0);
            return t * t * (3 - 2 * t);
        };
        for (int i = 0; i < bodyCount; ++i) {
            const V d = mean[i] - bones[b].from;
            const double under = dot(d, in) / len(in), down = dot(d, along);
            const double share = kPit * ease(-0.25, 0.6, under) * (1 - ease(0.55, 1.6, down));
            weight[2][i] += static_cast<float>(weight[b][i] * share);
            weight[b][i] *= static_cast<float>(1 - share);
        }
    }
    // The upper arm, forearm, and thigh twist gradually along their length.
    for (int b = 0; b + 1 < boneCount; ++b) {
        if (bones[b + 1].radius != -1) continue;
        const bool rooted = b > 0 && bones[b - 1].radius == -2;
        for (int i = 0; i < bodyCount; ++i) {
            double t;
            distanceTo(bones[b], mean[i], &t);
            if (rooted) {
                // Skin right at the shoulder and hip follows only part of the way.
                const double near = std::clamp(1.0 - t / 0.42, 0.0, 1.0);
                const double share = near * near * (3 - 2 * near);
                weight[b - 1][i] = static_cast<float>(weight[b][i] * share);
                weight[b][i] *= static_cast<float>(1 - share);
            }
            t = std::clamp((t - 0.05) / 0.85, 0.0, 1.0);
            weight[b + 1][i] = static_cast<float>(weight[b][i] * t);
            weight[b][i] *= static_cast<float>(1 - t);
        }
    }

    std::vector<uint8_t> out;
    const auto put16 = [&](int value) {
        out.push_back(value & 255);
        out.push_back((value >> 8) & 255);
    };
    std::vector<int> kept;
    for (int i = 0; i < bodyCount; ++i) kept.push_back(i);
    for (int i = 14598; i <= 14741; ++i) kept.push_back(i);  // The eyes.
    std::vector<std::vector<int>> faces = bodyFaces;
    for (const std::string eye : {"helper-l-eye", "helper-r-eye"}) {
        for (auto face : groups.at(eye)) {
            for (int& i : face) i = i - 14598 + bodyCount;
            faces.push_back(face);
        }
    }
    constexpr double kScale = 3400;
    for (const auto& mesh : bodies) {
        for (int i : kept) {
            put16(static_cast<int>(std::lround(mesh[i].x * kScale)));
            put16(static_cast<int>(std::lround(mesh[i].y * kScale)));
            put16(static_cast<int>(std::lround(mesh[i].z * kScale)));
        }
    }
    for (const auto& face : faces) {
        for (int i : face) put16(i);
    }
    for (int i : kept) {
        std::vector<std::pair<float, int>> all;
        if (i < bodyCount) {
            for (int b = 0; b < boneCount; ++b) all.push_back({weight[b][i], b});
        } else {
            all.push_back({1.0f, 4});
        }
        std::sort(all.rbegin(), all.rend());
        all.resize(4);
        double total = 0;
        for (auto& [w, b] : all) total += w;
        int left = 255;
        int amounts[4];
        for (int k = 3; k > 0; --k) left -= amounts[k] = static_cast<int>(std::lround(all[k].first / total * 255));
        amounts[0] = left;
        for (int k = 0; k < 4; ++k) out.push_back(amounts[k] ? all[k].second : 0);
        for (int k = 0; k < 4; ++k) out.push_back(amounts[k]);
    }
    while (out.size() % 4) out.push_back(0);

    std::printf("// Made by engine/tools/bake_human.cpp from MakeHuman's CC0 base mesh and targets. Don't edit.\n");
    std::printf("#include \"human_data.h\"\n\nnamespace cappuccino {\n\n");
    std::printf("static_assert(kHumanVertices == %zu && kHumanFaces == %zu && kHumanMarkers == %zu);\n\n", kept.size(),
                faces.size(), std::size(kMarkers));
    std::printf("const float kHumanMarkerPlaces[2][kHumanMarkers][3] = {\n");
    for (const auto& mesh : bodies) {
        std::printf("    {");
        for (const char* name : kMarkers) {
            const V p = marker(mesh, name);
            std::printf("{%.4ff, %.4ff, %.4ff}, ", p.x, p.y, p.z);
        }
        std::printf("},\n");
    }
    std::printf("};\n\nconst uint32_t kHumanData[] = {\n");
    for (size_t i = 0; i < out.size(); i += 4) {
        const uint32_t word = out[i] | out[i + 1] << 8 | out[i + 2] << 16 | static_cast<uint32_t>(out[i + 3]) << 24;
        std::printf("0x%x,%s", word, i / 4 % 12 == 11 ? "\n" : "");
    }
    std::printf("\n};\n\n}  // namespace cappuccino\n");
    std::fprintf(stderr, "%zu vertices, %zu faces, %d bones, %zu bytes\n", kept.size(), faces.size(), boneCount, out.size());
}
