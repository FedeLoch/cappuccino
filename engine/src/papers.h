#pragma once

#include <cstdint>
#include <vector>

namespace cappuccino {

constexpr int kPaperSize = 512;
constexpr int kPaperKinds = 8;
constexpr int kOwnPaper = kPaperKinds + 1;  // A brush's own surface, which comes along with it.

// The heights of four surfaces, one in each channel of a tile kPaperSize across. The first set is
// fine sketch paper, cold-press watercolor paper, woven canvas, and rough paper; the second is laid
// charcoal paper, dry paint, plaster, and grunge. Each is spread evenly from 0 to 1, so a brush at
// half pressure covers about half of any of them.
std::vector<uint8_t> paperHeights(int set);

// A picture of paint on a surface, pressed harder toward the right: size x size alphas. Paper 0 is
// none, and 1 to 8 are the surfaces in order.
void paperSwatch(int paper, int size, uint8_t* out);

// The same on a surface of your own, kPaperSize across.
void paperSwatch(const uint8_t* heights, int size, uint8_t* out);

// Turns heights of any range into 0 to 255 with as many of each, so every surface fills in alike.
std::vector<uint8_t> spreadEvenly(const std::vector<float>& heights);

}  // namespace cappuccino
