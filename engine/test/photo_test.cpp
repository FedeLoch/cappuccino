#include "papers.h"
#include "photo.h"

#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <string>

using namespace cappuccino;

static void check(bool ok, const char* what, const std::string& which) {
    if (ok) return;
    std::fprintf(stderr, "photo of %s: %s\n", which.c_str(), what);
    std::exit(1);
}

// Made-up photos, lit from one side: planks, a weave, spatter, and a blank wall.
static std::vector<uint8_t> photoOf(const std::string& what) {
    std::vector<uint8_t> out(static_cast<size_t>(kPhotoSize) * kPhotoSize * 4);
    uint32_t seed = 3;
    for (int y = 0; y < kPhotoSize; ++y) {
        for (int x = 0; x < kPhotoSize; ++x) {
            seed = seed * 1664525u + 1013904223u;
            const float noise = (seed >> 24) / 255.0f;
            float h = 0.5f;
            if (what == "planks") h = 0.5f + 0.25f * std::sin((x + 20 * std::sin(y * 0.02f)) * 0.17f) + 0.1f * noise;
            if (what == "weave") h = 0.5f + 0.2f * std::sin(x * 0.35f) * std::sin(y * 0.35f) + 0.1f * noise;
            if (what == "spatter") h = std::sin(x * 0.08f) * std::cos(y * 0.11f + x * 0.03f) > 0.6f ? 0.15f : 0.85f;
            const float lit = h * (0.3f + 0.7f * x / kPhotoSize);
            uint8_t* pixel = &out[(static_cast<size_t>(y) * kPhotoSize + x) * 4];
            pixel[0] = static_cast<uint8_t>(lit * 255);
            pixel[1] = static_cast<uint8_t>(lit * 220);
            pixel[2] = static_cast<uint8_t>(lit * 180);
            pixel[3] = 255;
        }
    }
    return out;
}

int main() {
    for (const std::string what : {"planks", "weave", "spatter", "wall"}) {
        const std::vector<uint8_t> photo = photoOf(what);
        const auto started = std::chrono::steady_clock::now();
        const std::vector<uint8_t> paper = photoPaper(photo.data(), false);
        const double took = std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - started).count();
        check(took < 2000, "should be made quickly", what);
        const auto at = [&](int x, int y) { return static_cast<int>(paper[y * kPaperSize + x]); };
        double sum = 0, left = 0, right = 0, seam = 0, inside = 0;
        for (int y = 0; y < kPaperSize; ++y) {
            for (int x = 0; x < kPaperSize; ++x) {
                sum += at(x, y);
                (x < kPaperSize / 2 ? left : right) += at(x, y);
            }
            seam += std::abs(at(0, y) - at(kPaperSize - 1, y)) + std::abs(at(y, 0) - at(y, kPaperSize - 1));
            for (const int k : {150, 250, 350, 450}) inside += (std::abs(at(k, y) - at(k + 1, y)) + std::abs(at(y, k) - at(y, k + 1))) / 4.0;
        }
        const double count = static_cast<double>(kPaperSize) * kPaperSize;
        check(std::fabs(sum / count - 127.5) < 5, "half the surface should be high", what);
        if (std::getenv("SHOW")) std::printf("%s: %.0f ms, sides %.1f, seam %.0f inside %.0f\n", what.c_str(), took, (left - right) / count, seam, inside);
        check(std::fabs(left - right) / count < 12, "the light from one side should be gone", what);
        check(seam < inside * (what == "wall" ? 2.0 : 1.5) + 2000, "the edges should meet", what);

        const std::vector<uint8_t> other = photoPaper(photo.data(), true);
        double together = 0;
        for (size_t i = 0; i < paper.size(); ++i) together += (paper[i] - 127.5) * (other[i] - 127.5);
        if (what != "wall") check(together < 0, "dark parts should be the high ones when they paint", what);

        for (const bool stamp : {false, true}) {
            const std::vector<uint8_t> tip = photoTip(paper, stamp);
            check(tip.size() == 128 * 128, "the tip should be the engine's size", what);
            double painted = 0;
            for (const uint8_t alpha : tip) painted += alpha / 255.0;
            check(painted > 128 * 128 * 0.1 && painted < 128 * 128 * 0.62, "the tip should paint, and leave a margin", what);
            for (int i = 0; i < 128; ++i) check(tip[i] == 0 && tip[i * 128] == 0 && tip[127 * 128 + i] == 0 && tip[i * 128 + 127] == 0, "the tip shouldn't be cut by its square", what);
            std::vector<uint8_t> picture(300 * 64);
            strokePicture(tip, paper, {}, 300, 64, picture.data());
            double stroke = 0;
            for (const uint8_t alpha : picture) stroke += alpha / 255.0;
            check(stroke > 1500, "the picture should show a stroke", what);
            check(picture[0] == 0 && picture.back() == 0, "the picture's corners should stay clear", what);
        }
    }
    std::puts("photo tests passed");
}
