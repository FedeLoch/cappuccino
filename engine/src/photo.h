#pragma once

#include <cstdint>
#include <vector>

namespace cappuccino {

// A photo comes in as a square of RGBA this many pixels across: a paper's width, and a little more
// to hide the joins in.
constexpr int kPhotoSize = 640;

// The surface in a photo as a paper, kPaperSize across: its heights, spread evenly, with the
// photo's uneven light taken out and edges that meet when it repeats. Light parts are the high ones
// that catch paint, or the dark ones with darkPaints.
std::vector<uint8_t> photoPaper(const uint8_t* rgba, bool darkPaints);

// A brush tip, kTipSize across, cut from such a paper. With stamp, it's a piece of the surface
// itself; without it, a full shape whose edge breaks where the surface is low.
std::vector<uint8_t> photoTip(const std::vector<uint8_t>& paper, bool stamp);

// How a brush paints, for a picture of its stroke. As in BrushShape and BrushParams.
struct StrokePicture {
    float diameter = 40.0f;
    float minScale = 0.4f;
    float spacing = 0.08f;
    float flow = 1.0f;
    float scatter = 0.0f;
    float sizeJitter = 0.0f;
    float angleJitter = 0.0f;
    float depth = 0.8f;
    float scale = 1.0f;
};

// Paints a wave that starts light, presses harder, and lifts, without the GPU: width x height alphas.
void strokePicture(const std::vector<uint8_t>& tip, const std::vector<uint8_t>& paper, const StrokePicture& brush, int width, int height, uint8_t* out);

}  // namespace cappuccino
