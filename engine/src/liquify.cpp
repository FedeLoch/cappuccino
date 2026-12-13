#include "liquify.h"

#include <algorithm>
#include <cmath>

namespace cappuccino {
namespace {

constexpr float kGrowRate = 0.08f;
constexpr float kRestoreRate = 0.25f;

}  // namespace

LiquifyMesh::LiquifyMesh(int width, int height, int cell)
    : width_(width),
      height_(height),
      columns_((width + cell - 1) / cell + 1),
      rows_((height + cell - 1) / cell + 1) {
    vertices_.reserve(static_cast<size_t>(columns_) * rows_ * 4);
    for (int row = 0; row < rows_; ++row) {
        const float y = static_cast<float>(row) / (rows_ - 1);
        for (int column = 0; column < columns_; ++column) {
            const float x = static_cast<float>(column) / (columns_ - 1);
            vertices_.insert(vertices_.end(), {x * width_, y * height_, x, y});
        }
    }
    indices_.reserve(static_cast<size_t>(columns_ - 1) * (rows_ - 1) * 6);
    for (int row = 0; row + 1 < rows_; ++row) {
        for (int column = 0; column + 1 < columns_; ++column) {
            const uint32_t corner = row * columns_ + column;
            indices_.insert(indices_.end(), {corner, corner + 1, corner + columns_, corner + 1,
                                             corner + columns_ + 1, corner + columns_});
        }
    }
}

void LiquifyMesh::warp(const float* box, const float* controls) {
    const float width = std::max(box[2] - box[0], 1.0f);
    const float height = std::max(box[3] - box[1], 1.0f);
    const auto bernstein = [](int i, float t) {
        const float u = 1.0f - t;
        switch (i) {
            case 0: return u * u * u;
            case 1: return 3.0f * t * u * u;
            case 2: return 3.0f * t * t * u;
            default: return t * t * t;
        }
    };
    for (size_t at = 0; at < vertices_.size(); at += 4) {
        const float sourceX = vertices_[at + 2] * width_;
        const float sourceY = vertices_[at + 3] * height_;
        const float s = std::clamp((sourceX - box[0]) / width, 0.0f, 1.0f);
        const float t = std::clamp((sourceY - box[1]) / height, 0.0f, 1.0f);
        // Outside the box, points follow the nearest edge of the surface by the same offset.
        float x = sourceX - (box[0] + s * width);
        float y = sourceY - (box[1] + t * height);
        for (int row = 0; row < 4; ++row) {
            for (int column = 0; column < 4; ++column) {
                const float weight = bernstein(column, s) * bernstein(row, t);
                x += weight * controls[(row * 4 + column) * 2];
                y += weight * controls[(row * 4 + column) * 2 + 1];
            }
        }
        vertices_[at] = x;
        vertices_[at + 1] = y;
    }
}

void LiquifyMesh::dab(float fromX, float fromY, float toX, float toY, float radius, float strength,
                      LiquifyMode mode, const uint8_t* mask) {
    if (radius <= 0.0f) return;
    const float moveX = toX - fromX;
    const float moveY = toY - fromY;
    for (size_t offset = 0; offset < vertices_.size(); offset += 4) {
        float& x = vertices_[offset];
        float& y = vertices_[offset + 1];
        const float awayX = x - fromX;
        const float awayY = y - fromY;
        const float reach = (awayX * awayX + awayY * awayY) / (radius * radius);
        if (reach >= 1.0f) continue;
        const float fade = (1.0f - reach) * (1.0f - reach);
        const float restX = vertices_[offset + 2] * width_;
        const float restY = vertices_[offset + 3] * height_;
        float amount = fade * strength;
        if (mask != nullptr) {
            const int maskX = std::clamp(static_cast<int>(restX), 0, width_ - 1);
            const int maskY = std::clamp(static_cast<int>(restY), 0, height_ - 1);
            amount *= mask[static_cast<size_t>(maskY) * width_ + maskX] / 255.0f;
        }
        switch (mode) {
            case LiquifyMode::kPush:
                x += moveX * amount;
                y += moveY * amount;
                break;
            case LiquifyMode::kGrow:
                x += awayX * kGrowRate * amount;
                y += awayY * kGrowRate * amount;
                break;
            case LiquifyMode::kShrink:
                x -= awayX * kGrowRate * amount;
                y -= awayY * kGrowRate * amount;
                break;
            case LiquifyMode::kRestore:
                x += (restX - x) * kRestoreRate * amount;
                y += (restY - y) * kRestoreRate * amount;
                break;
        }
    }
}

}  // namespace cappuccino
