// Draws the GPU scene on a computer without a graphics card, checks it and saves the picture.
// "scene_test 2560 reference" writes a new right picture after the scene was changed on purpose.
#include <cstdlib>
#include <fstream>
#include <iostream>
#include "../app/src/main/cpp/scene.h"

int main(int argc, char **argv) {
    int w = argc > 1 ? atoi(argv[1]) : 640, h = w * 9 / 16;
    scene::Scene s;
    if (!s.open(w, h)) { std::cerr << "FAILED: " << s.error << "\n"; return 1; }
    double off = s.check();
    std::cout << s.gpu << "\ndifference from the right picture: " << off << ", worst tile " << s.worst << "\n";
    if (argc > 2) {
        std::ofstream f("app/src/main/cpp/scene_reference.h");
        f << "// Made by ci/scene_test.cpp: the average color of 16x9 tiles of the right picture.\n#pragma once\n#include <cstdint>\nnamespace scene {\ninline constexpr uint8_t REFERENCE[16 * 9 * 3] = {";
        for (size_t i = 0; i < sizeof s.seen; i++) f << (i % 24 ? "" : "\n    ") << int(s.seen[i]) << ",";
        f << "\n};\n}\n";
    }
    for (int t : {5, 25, 45, 65}) {
        auto start = std::chrono::steady_clock::now();
        auto p = s.photo(float(t));
        std::cout << t << " s: " << std::chrono::duration<double>(std::chrono::steady_clock::now() - start).count() << " s to draw\n";
        std::ofstream f("/tmp/scene-" + std::to_string(t) + ".ppm", std::ios::binary);
        f << "P6 " << w << " " << h << " 255\n";
        for (int y = h - 1; y >= 0; y--) for (int x = 0; x < w; x++) f.write(reinterpret_cast<char *>(&p[(size_t(y) * w + x) * 4]), 3);
    }
    double rate = s.run(1000);
    std::cout << rate << " frames per second\n";
    return argc < 3 && (!s.right(off) || rate <= 0);
}
