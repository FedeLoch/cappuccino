#pragma once

#include <cstdint>
#include <vector>

namespace cappuccino {

constexpr int kPaperSize = 512;
constexpr int kPaperKinds = 8;

// The heights of four surfaces, one in each channel of a tile kPaperSize across. The first set is
// fine sketch paper, cold-press watercolor paper, woven canvas, and rough paper; the second is laid
// charcoal paper, dry paint, plaster, and grunge. Each is spread evenly from 0 to 1, so a brush at
// half pressure covers about half of any of them.
std::vector<uint8_t> paperHeights(int set);

// A picture of paint on a surface, pressed harder toward the right: size x size alphas. Paper 0 is
// none, and 1 to 8 are the surfaces in order.
void paperSwatch(int paper, int size, uint8_t* out);

}  // namespace cappuccino
