// Checks the jobs on a computer. ./native_test print  shows the answers.
#include "../app/src/main/cpp/bench.h"
#include <cstdio>
#include <filesystem>
#include <fstream>
int main(int argc, char **) {
    using namespace bench;
    // ChaCha20 against the official example (RFC 8439, 2.3.2).
    uint32_t key[11], x[64], none[64] = {};
    for (uint32_t i = 0; i < 8; i++) key[i] = 0x03020100u + i * 0x04040404u;
    key[8] = 0x09000000; key[9] = 0x4a000000; key[10] = 0;
    Encrypt::encrypt(key, 1, none, x, 4); // nothing encrypted leaves the bare key stream
    bool ok = x[0] == 0xe4e7f110 && x[1] == 0x15593bd1 && x[15] == 0x4e3c50a2;
    printf("chacha %s\n", ok ? "ok" : "WRONG");
    Compress c; int size = c.pack(); c.unit();
    ok &= c.in == c.out && size < Compress::N * 3 / 4;
    printf("compress %d -> %d %s\n", Compress::N, size, c.in == c.out ? "ok" : "WRONG");
    for (int j = 0; j < 4; j++) {
        auto w = make(j);
        uint64_t a = w->unit(), b = w->unit();
        ok &= a == b && (argc > 1 || a == ANSWERS[j]);
        printf("0x%llxULL%s\n", (unsigned long long)a, a == b ? "" : " NOT REPEATABLE");
        if (argc == 1) {
            double r1 = run(j, 1, 1000), r1b = run(j, 1, 1000), r2 = run(j, 2, 1000);
            printf("  units/s: one %.1f, again %.1f, two threads %.1f\n", r1, r1b, r2);
            ok &= r1 > 0 && r2 > 0 && !ranOn.empty();
            for (auto &s : ranOn) printf("  ran on core %d: seen %d times, %d MHz\n", s.core, s.looks, s.mhz);
        }
    }
    // The speed of every core is read while all of them work, also when it changes. One that the phone hides is 0.
    if (argc == 1) {
        auto dir = std::filesystem::temp_directory_path() / "vst-bench-cpus";
        cpuFiles = (dir / "cpu").string();
        auto set = [&](int core, int khz) {
            auto at = dir / ("cpu" + std::to_string(core)) / "cpufreq";
            std::filesystem::create_directories(at);
            std::ofstream(at / "scaling_cur_freq") << khz << "\n";
        };
        set(0, 3000000); set(1, 1000000);
        std::thread slower([&] { std::this_thread::sleep_for(std::chrono::milliseconds(1000)); set(0, 1000000); });
        double r = run(3, 3, 2000, true); // reads at 0.25, 0.75, 1.25 and 1.75 seconds
        slower.join();
        // The speed check leaves out its first 0.3 seconds.
        for (int c = 0; c < int(std::thread::hardware_concurrency()); c++) set(c, 1000000);
        std::thread faster([&] { std::this_thread::sleep_for(std::chrono::milliseconds(150)); for (int c = 0; c < int(std::thread::hardware_concurrency()); c++) set(c, 4000000); });
        auto seen = check(1000, 300);
        faster.join();
        int looks = 0; bool fast = true;
        for (auto &s : seen) { looks += s.looks; fast &= s.mhz == 4000; }
        printf("speed check: %d looks %s\n", looks, fast && looks >= 8 && looks <= 15 ? "ok" : "WRONG");
        ok &= fast && looks >= 8 && looks <= 15;
        // It waits for a fast core, but not forever. With every core fast it ends on time.
        auto took = [&](const std::vector<int> &fast) { auto t = std::chrono::steady_clock::now(); check(1000, 300, fast, 2000); return std::chrono::duration<double>(std::chrono::steady_clock::now() - t).count(); };
        std::vector<int> every; for (int c = 0; c < 1024; c++) every.push_back(c);
        double never = took({5000}), always = took(every);
        printf("speed check: %.1f s without a fast core, %.1f s with one %s\n", never, always, never > 1.9 && never < 2.5 && always < 1.5 ? "ok" : "WRONG");
        ok &= never > 1.9 && never < 2.5 && always < 1.5;
        std::filesystem::remove_all(dir);
        bool right = r > 0 && coreSpeeds == std::vector<int>{2000, 1000, 0};
        printf("core speeds %d %d %d %s\n", coreSpeeds[0], coreSpeeds[1], coreSpeeds[2], right ? "ok" : "WRONG");
        ok &= right;
    }
    cancelled = true;
    if (argc == 1) ok &= run(0, 2, 5000) == CANCELLED;
    puts(ok ? "ALL OK" : "FAILED");
    return !ok;
}
