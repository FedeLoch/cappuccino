#include "papers.h"

#include <cmath>
#include <cstdio>
#include <cstdlib>

using namespace cappuccino;

static void check(bool ok, const char* what, int kind) {
    if (ok) return;
    std::fprintf(stderr, "paper %d: %s\n", kind + 1, what);
    std::exit(1);
}

int main(int argc, char** argv) {
    FILE* sheet = argc > 1 ? std::fopen(argv[1], "wb") : nullptr;
    for (int set = 0; set < 2; ++set) {
        const auto heights = paperHeights(set);
        for (int channel = 0; channel < 4; ++channel) {
            const int kind = set * 4 + channel;
            const auto at = [&](int x, int y) { return static_cast<int>(heights[(y * kPaperSize + x) * 4 + channel]); };
            double sum = 0, seam = 0, inside = 0;
            int low = 0;
            for (int y = 0; y < kPaperSize; ++y) {
                for (int x = 0; x < kPaperSize; ++x) {
                    sum += at(x, y);
                    low += at(x, y) < 64;
                }
                seam += std::abs(at(0, y) - at(kPaperSize - 1, y)) + std::abs(at(y, 0) - at(y, kPaperSize - 1));
                inside += std::abs(at(200, y) - at(201, y)) + std::abs(at(y, 200) - at(y, 201));
            }
            const double count = static_cast<double>(kPaperSize) * kPaperSize;
            check(std::fabs(sum / count - 127.5) < 4, "half the surface should be high", kind);
            check(std::fabs(low / count - 0.25) < 0.03, "heights should be spread evenly", kind);
            check(seam < inside * 1.6 + 1000, "the tile's edges should meet", kind);
            if (sheet) for (int y = 0; y < kPaperSize; ++y) for (int x = 0; x < kPaperSize; ++x) std::fputc(at(x, y), sheet);
        }
    }
    if (sheet) std::fclose(sheet);
    std::puts("papers tests passed");
}
