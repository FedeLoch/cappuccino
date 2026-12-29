// Draws the small pictures of the poses and hands that the 3D panel shows. Run model_thumbs.py.
//
// Reads a line per picture, "shape body hand yaw pitch" and then a figure's joints, and writes
// each as width * height premultiplied RGBA.

#include <algorithm>
#include <cstdio>
#include <cstdlib>
#include <iostream>
#include <sstream>
#include <string>

#include "model3d.h"

int main(int argc, char** argv) {
    const int width = argc > 2 ? std::atoi(argv[1]) : 96, height = argc > 2 ? std::atoi(argv[2]) : 120;
    cappuccino::ModelScene scene;
    std::string line;
    while (std::getline(std::cin, line)) {
        std::istringstream words(line);
        int shape, body, hand;
        cappuccino::ModelView view;
        words >> shape >> body >> hand >> view.yaw >> view.pitch;
        scene.setShape(static_cast<cappuccino::ModelShape>(shape));
        scene.setBody(body, static_cast<cappuccino::HandPose>(hand));
        std::vector<float> joints;
        for (float value; words >> value;) joints.push_back(value);
        if (joints.size() == cappuccino::kFigureJoints * 3) scene.setPose(joints.data());
        // Finds the size that fills the picture, then draws it there.
        constexpr int kRoom = 2000;
        view.centerX = view.centerY = kRoom / 2.0f;
        view.size = kRoom / 3.0f;
        int box[4];
        scene.bounds(view, kRoom, kRoom, box);
        const float fit = std::min((width - 4.0f) / (box[2] - box[0]), (height - 4.0f) / (box[3] - box[1]));
        view.centerX = width / 2.0f + (kRoom / 2.0f - (box[0] + box[2]) / 2.0f) * fit;
        view.centerY = height / 2.0f + (kRoom / 2.0f - (box[1] + box[3]) / 2.0f) * fit;
        view.size *= fit;
        std::vector<uint8_t> pixels(static_cast<size_t>(width) * height * 4, 0);
        scene.render(view, width, height, pixels.data());
        std::fwrite(pixels.data(), 1, pixels.size(), stdout);
    }
}
