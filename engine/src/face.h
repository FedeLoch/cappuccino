#pragma once

#include <cstdint>
#include <vector>

#include "human.h"
#include "vec3.h"

namespace cappuccino {

// Reshapes the head of a body at rest: first its expression, then its features. Fills tones with
// how dark each point is, and gives back what the head wears: eyes, eyebrows, and teeth.
HumanMesh shapeFace(std::vector<Vec3>& points, const uint16_t* faces, int faceCount, int skinCount,
                    const HumanShape& shape, std::vector<float>& tones);

}  // namespace cappuccino
