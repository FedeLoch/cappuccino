#pragma once

#include <cstdint>

namespace cappuccino {

// The baked human models: a female and a male body with one set of faces and weights between them.
constexpr int kHumanVertices = 13524;  // The body, then the eyes.
constexpr int kHumanFaces = 13518;
constexpr int kHumanMarkers = 35;
constexpr float kHumanScale = 1.0f / 3400.0f;

// Where the joints sit in each body, in the order of HumanJoint; left side only.
extern const float kHumanMarkerPlaces[2][kHumanMarkers][3];
// Little-endian: each body's points as three int16, then the faces as four uint16, then each
// point's four bones and their weights out of 255, as uint8.
extern const uint32_t kHumanData[];

}  // namespace cappuccino
