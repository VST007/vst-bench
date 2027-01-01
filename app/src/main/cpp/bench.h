// The four CPU jobs. All integer or strictly ordered double/float math, so every phone must get exactly the same answer.
#pragma once
#include <algorithm>
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <map>
#include <memory>
#include <sched.h>
#include <thread>
#include <string>
#include <vector>
#ifdef __aarch64__
#include <arm_neon.h>
#endif

namespace bench {

constexpr uint64_t FNV = 1469598103934665603ULL;
inline uint64_t mix(uint64_t h, uint64_t v) { return (h ^ v) * 1099511628211ULL; }

struct Rng {
    uint32_t s = 2463534242u;
    uint32_t next() { s ^= s << 13; s ^= s >> 17; s ^= s << 5; return s; }
};

struct Job {
    virtual ~Job() = default;
    virtual uint64_t unit() = 0; // one piece of work, always the same; returns its answer
};

// 1. Packs 256 KB of text and unpacks it again (LZ77, like zip).
struct Compress : Job {
    static constexpr int N = 256 * 1024;
    std::vector<uint8_t> in, packed, out;
    std::vector<int32_t> table;
    Compress() : in(N), packed(N * 2), out(N), table(1 << 15) {
        Rng r;
        std::vector<std::vector<uint8_t>> words(2000);
        for (auto &w : words) { w.resize(2 + r.next() % 9); for (auto &c : w) c = 'a' + r.next() % 26; }
        for (int i = 0; i < N;) {
            uint32_t a = r.next() % 2000, b = r.next() % 2000; // common words come up more often
            for (uint8_t c : words[a * b / 2000]) if (i < N) in[i++] = c;
            if (i < N) in[i++] = ' ';
        }
    }
    static uint32_t load(const uint8_t *p) { uint32_t v; memcpy(&v, p, 4); return v; }
    int pack() {
        std::fill(table.begin(), table.end(), -1);
        int o = 0, i = 0, lit = 0;
        auto literals = [&](int end) {
            while (lit < end) {
                int n = std::min(end - lit, 128);
                packed[o++] = uint8_t(n - 1);
                memcpy(&packed[o], &in[lit], n);
                o += n; lit += n;
            }
        };
        while (i + 4 <= N) {
            uint32_t h = (load(&in[i]) * 2654435761u) >> 17;
            int c = table[h];
            table[h] = i;
            if (c >= 0 && i - c < 65536 && load(&in[c]) == load(&in[i])) {
                int n = 4;
                while (i + n < N && n < 131 && in[c + n] == in[i + n]) n++;
                literals(i);
                packed[o++] = uint8_t(128 + n - 4);
                packed[o++] = uint8_t(i - c);
                packed[o++] = uint8_t((i - c) >> 8);
                i += n; lit = i;
            } else i++;
        }
        literals(N);
        return o;
    }
    uint64_t unit() override {
        int size = pack(), o = 0;
        for (int i = 0; i < size;) {
            int t = packed[i++];
            if (t < 128) { memcpy(&out[o], &packed[i], t + 1); i += t + 1; o += t + 1; }
            else {
                int n = t - 128 + 4, d = packed[i] | packed[i + 1] << 8;
                i += 2;
                for (int k = 0; k < n; k++, o++) out[o] = out[o - d];
            }
        }
        uint64_t h = mix(FNV, size);
        for (int i = 0; i < size; i += 61) h = mix(h, packed[i]);
        return mix(h, o == N && memcmp(in.data(), out.data(), N) == 0);
    }
};

// 2. Edits a 768x512 color photo: soft blur, sharpen, contrast curve.
struct Photo : Job {
    static constexpr int W = 768, H = 512;
    std::vector<uint8_t> in, out;
    std::vector<uint16_t> tmp;
    Photo() : in(W * H * 3), out(W * H * 3), tmp(W * H) {
        Rng r;
        for (int c = 0; c < 3; c++) for (int y = 0; y < H; y++) for (int x = 0; x < W; x++)
            in[(c * H + y) * W + x] = uint8_t(((x * (c + 1) / 5) ^ (y / 3)) + (r.next() & 15));
    }
    uint64_t unit() override {
        uint64_t h = FNV;
        for (int c = 0; c < 3; c++) {
            const uint8_t *s = &in[c * W * H];
            uint8_t *d = &out[c * W * H];
            for (int y = 0; y < H; y++) for (int x = 2; x < W - 2; x++) {
                const uint8_t *p = s + y * W + x;
                tmp[y * W + x] = uint16_t(p[-2] + 4 * p[-1] + 6 * p[0] + 4 * p[1] + p[2]);
            }
            uint32_t hist[256] = {};
            for (int y = 2; y < H - 2; y++) {
                for (int x = 2; x < W - 2; x++) {
                    const uint16_t *p = &tmp[y * W + x];
                    int blur = (p[-2 * W] + 4 * p[-W] + 6 * p[0] + 4 * p[W] + p[2 * W]) >> 8;
                    int v = s[y * W + x] * 2 - blur;
                    d[y * W + x] = uint8_t(v < 0 ? 0 : v > 255 ? 255 : v);
                }
                for (int x = 2; x < W - 2; x++) hist[d[y * W + x]]++;
            }
            uint8_t curve[256];
            uint64_t sum = 0;
            for (int i = 0; i < 256; i++) { sum += hist[i]; curve[i] = uint8_t(sum * 255 / ((W - 4) * (H - 4))); }
            for (int y = 2; y < H - 2; y++) for (int x = 2; x < W - 2; x++) d[y * W + x] = curve[d[y * W + x]];
            for (int i = 2 * W + 2; i < W * (H - 2) - 2; i += 97) if (i % W >= 2 && i % W < W - 2) h = mix(h, d[i]);
        }
        return h;
    }
};

// Four numbers that are worked on at once. NEON on every phone; the plain version is only for the emulator and the computer
// test: right answers, but its speed means nothing.
namespace four {
#ifdef __aarch64__
using V = uint32x4_t;
inline V all(uint32_t v) { return vdupq_n_u32(v); }
inline V add(V a, V b) { return vaddq_u32(a, b); }
inline V flip(V a, V b) { return veorq_u32(a, b); }
inline V rot16(V v) { return vreinterpretq_u32_u16(vrev32q_u16(vreinterpretq_u16_u32(v))); }
inline V rot8(V v) {
    static const uint8_t order[16] = {3, 0, 1, 2, 7, 4, 5, 6, 11, 8, 9, 10, 15, 12, 13, 14};
    return vreinterpretq_u32_u8(vqtbl1q_u8(vreinterpretq_u8_u32(v), vld1q_u8(order)));
}
template <int N> inline V rot(V v) { return vsriq_n_u32(vshlq_n_u32(v, N), v, 32 - N); }
inline V load(const uint32_t *p) { return vld1q_u32(p); }
inline void store(uint32_t *p, V v) { vst1q_u32(p, v); }
// From "the same word of four blocks" to "four words of the same block".
inline void turn(V &a, V &b, V &c, V &d) {
    uint64x2_t p = vreinterpretq_u64_u32(vtrn1q_u32(a, b)), q = vreinterpretq_u64_u32(vtrn2q_u32(a, b));
    uint64x2_t r = vreinterpretq_u64_u32(vtrn1q_u32(c, d)), s = vreinterpretq_u64_u32(vtrn2q_u32(c, d));
    a = vreinterpretq_u32_u64(vtrn1q_u64(p, r)); b = vreinterpretq_u32_u64(vtrn1q_u64(q, s));
    c = vreinterpretq_u32_u64(vtrn2q_u64(p, r)); d = vreinterpretq_u32_u64(vtrn2q_u64(q, s));
}
#else
struct V { uint32_t w[4]; };
template <class F> inline V each(F f) { V r; for (int i = 0; i < 4; i++) r.w[i] = f(i); return r; }
inline V all(uint32_t v) { return each([&](int) { return v; }); }
inline V add(V a, V b) { return each([&](int i) { return a.w[i] + b.w[i]; }); }
inline V flip(V a, V b) { return each([&](int i) { return a.w[i] ^ b.w[i]; }); }
template <int N> inline V rot(V v) { return each([&](int i) { return v.w[i] << N | v.w[i] >> (32 - N); }); }
inline V rot16(V v) { return rot<16>(v); }
inline V rot8(V v) { return rot<8>(v); }
inline V load(const uint32_t *p) { V v; memcpy(&v, p, 16); return v; }
inline void store(uint32_t *p, V v) { memcpy(p, &v, 16); }
inline void turn(V &a, V &b, V &c, V &d) {
    V m[4] = {a, b, c, d};
    V *to[4] = {&a, &b, &c, &d};
    for (int i = 0; i < 4; i++) *to[i] = each([&](int j) { return m[j].w[i]; });
}
#endif
}

// 3. Encrypts 256 KB (ChaCha20, as used for secure web pages), four blocks at once with NEON, as real apps do.
// Up to version 0.9.5 this was plain code, and the compiler turned it into vector code of its own for one block at a time. That
// ran far better on Snapdragon than on other chips, so results from then never stand next to newer ones (JOBS_VERSION in Score.kt).
struct Encrypt : Job {
    static constexpr int WORDS = 64 * 1024;
    std::vector<uint32_t> in, out;
    Encrypt() : in(WORDS), out(WORDS) { Rng r; for (auto &w : in) w = r.next(); }
    static void quarter(four::V &a, four::V &b, four::V &c, four::V &d) {
        using namespace four;
        a = add(a, b); d = rot16(flip(d, a)); c = add(c, d); b = rot<12>(flip(b, c));
        a = add(a, b); d = rot8(flip(d, a)); c = add(c, d); b = rot<7>(flip(b, c));
    }
    // Encrypts these blocks (a multiple of four), numbered from counter. key: 8 words of the key, then 3 of the nonce.
    static void encrypt(const uint32_t *key, uint32_t counter, const uint32_t *in, uint32_t *out, int blocks) {
        using namespace four;
        const uint32_t steps[4] = {0, 1, 2, 3};
        V s[16] = {all(0x61707865), all(0x3320646e), all(0x79622d32), all(0x6b206574)};
        for (int i = 0; i < 8; i++) s[4 + i] = all(key[i]);
        for (int i = 0; i < 3; i++) s[13 + i] = all(key[8 + i]);
        for (int b = 0; b < blocks; b += 4, in += 64, out += 64) {
            s[12] = add(all(counter + uint32_t(b)), load(steps));
            V x[16];
            for (int i = 0; i < 16; i++) x[i] = s[i];
            for (int i = 0; i < 10; i++) {
                quarter(x[0], x[4], x[8], x[12]); quarter(x[1], x[5], x[9], x[13]);
                quarter(x[2], x[6], x[10], x[14]); quarter(x[3], x[7], x[11], x[15]);
                quarter(x[0], x[5], x[10], x[15]); quarter(x[1], x[6], x[11], x[12]);
                quarter(x[2], x[7], x[8], x[13]); quarter(x[3], x[4], x[9], x[14]);
            }
            for (int i = 0; i < 16; i++) x[i] = add(x[i], s[i]);
            for (int g = 0; g < 16; g += 4) {
                turn(x[g], x[g + 1], x[g + 2], x[g + 3]);
                for (int k = 0; k < 4; k++) store(out + k * 16 + g, flip(x[g + k], load(in + k * 16 + g)));
            }
        }
    }
    uint64_t unit() override {
        uint32_t key[11];
        for (int i = 0; i < 11; i++) key[i] = 0x01020304u * (i + 1);
        encrypt(key, 0, in.data(), out.data(), WORDS / 16);
        uint64_t h = FNV;
        for (int b = 0; b < WORDS / 16; b++) h = mix(h, out[b * 16 + 7]);
        return h;
    }
};

// 4. Heavy math: multiplies two 128x128 tables, then moves 64 planets.
struct Maths : Job {
    static constexpr int M = 128, B = 64;
    std::vector<float> a, b, c;
    Maths() : a(M * M), b(M * M), c(M * M) {
        Rng r;
        for (auto &v : a) v = float(r.next() % 1000) / 1000;
        for (auto &v : b) v = float(r.next() % 1000) / 1000;
    }
    uint64_t unit() override {
        std::fill(c.begin(), c.end(), 0.f);
        for (int i = 0; i < M; i++) for (int k = 0; k < M; k++) {
            float f = a[i * M + k];
            const float *q = &b[k * M];
            float *o = &c[i * M];
            for (int j = 0; j < M; j++) o[j] += f * q[j];
        }
        uint64_t h = FNV;
        for (int i = 0; i < M * M; i += 37) { uint32_t v; memcpy(&v, &c[i], 4); h = mix(h, v); }
        double p[B][3], v[B][3] = {};
        Rng r;
        for (auto &q : p) for (double &x : q) x = double(r.next() % 1000) / 100;
        for (int step = 0; step < 20; step++) {
            for (int i = 0; i < B; i++) for (int j = i + 1; j < B; j++) {
                double x = p[i][0] - p[j][0], y = p[i][1] - p[j][1], z = p[i][2] - p[j][2];
                double d = x * x + y * y + z * z + 0.01, f = 0.001 / (d * std::sqrt(d));
                v[i][0] -= x * f; v[i][1] -= y * f; v[i][2] -= z * f;
                v[j][0] += x * f; v[j][1] += y * f; v[j][2] += z * f;
            }
            for (int i = 0; i < B; i++) for (int k = 0; k < 3; k++) p[i][k] += v[i][k];
        }
        for (auto &q : p) { uint64_t bits; memcpy(&bits, &q[0], 8); h = mix(h, bits); }
        return h;
    }
};

inline std::unique_ptr<Job> make(int job) {
    switch (job) {
        case 0: return std::make_unique<Compress>();
        case 1: return std::make_unique<Photo>();
        case 2: return std::make_unique<Encrypt>();
        default: return std::make_unique<Maths>();
    }
}

// The right answers. A phone that gets another one is unstable or has a broken build.
constexpr uint64_t ANSWERS[4] = {0x1bfa934d829f6b56ULL, 0xfaaeb0a4498411a7ULL, 0xbf959d33d0fcdc37ULL, 0x265c021f1e9661d5ULL};

constexpr double WRONG = -1, CANCELLED = -2;
inline std::atomic<bool> cancelled{false};

// Which cores a one-core job ran on. Only looks: Android picks the core.
struct Spot { int core, looks, mhz; }; // mhz 0: not known
inline std::vector<Spot> ranOn;        // of the last one-core job, empty when the phone hides it

inline std::string cpuFiles = "/sys/devices/system/cpu/cpu"; // the test on a computer has its own

inline int speed(int core) {
    int khz = 0;
    if (FILE *f = fopen((cpuFiles + std::to_string(core) + "/cpufreq/scaling_cur_freq").c_str(), "r")) { if (fscanf(f, "%d", &khz) != 1) khz = 0; fclose(f); }
    return khz / 1000;
}

// The average speed of every core in MHz while all of them worked, of the last run that watched them. 0: hidden.
inline std::vector<int> coreSpeeds;

class Watch {
    struct Core { int looks = 0; std::vector<int> mhz; };
    std::map<int, Core> cores;
    int count = 0;
    const int every, first;
public:
    explicit Watch(int every = 25, int first = 5) : every(every), first(first) {}
    // 50 times a second, and the speed twice a second: far too little work to change a score.
    int look() {
        int core = sched_getcpu();
        if (core < 0) return core;
        Core &c = cores[core];
        c.looks++;
        if (count++ % every == first) if (int mhz = speed(core)) c.mhz.push_back(mhz);
        return core;
    }
    std::vector<Spot> spots() {
        std::vector<Spot> all;
        for (auto &[core, c] : cores) {
            std::sort(c.mhz.begin(), c.mhz.end());
            all.push_back({core, c.looks, c.mhz.empty() ? 0 : c.mhz[c.mhz.size() / 2]});
        }
        return all;
    }
};

// Runs one job on this many threads for this long. Returns units per second, all threads together.
// [watchAll]: also reads the speed of every core twice a second. The threads that work don't notice: the waiting one reads.
inline double run(int job, int threads, int millis, bool watchAll = false) {
    using Clock = std::chrono::steady_clock;
    std::vector<double> rates(threads);
    std::atomic<int> ready{0};
    std::atomic<bool> go{false}, wrong{false};
    std::vector<std::thread> pool;
    Watch watch; // used by the only thread of a one-core job
    for (int t = 0; t < threads; t++) pool.emplace_back([&, t] {
        auto work = make(job);
        if (work->unit() != ANSWERS[job]) wrong = true; // also warms up the caches
        ready++;
        while (!go) std::this_thread::yield();
        auto start = Clock::now(), now = start, end = start + std::chrono::milliseconds(millis);
        auto look = threads == 1 ? start : Clock::time_point::max();
        int64_t n = 0;
        while (now < end && !cancelled) {
            if (work->unit() != ANSWERS[job]) wrong = true;
            n++;
            now = Clock::now();
            if (now >= look) { watch.look(); look = now + std::chrono::milliseconds(20); }
        }
        rates[t] = double(n) / std::max(1e-9, std::chrono::duration<double>(now - start).count());
    });
    while (ready < threads) std::this_thread::yield();
    go = true;
    if (watchAll) {
        std::vector<int64_t> sum(threads), count(threads);
        auto start = Clock::now(), end = start + std::chrono::milliseconds(millis);
        for (int at = 250; at < millis && !cancelled; at += 500) {
            std::this_thread::sleep_until(start + std::chrono::milliseconds(at));
            std::vector<int> now(threads);
            for (int c = 0; c < threads; c++) now[c] = speed(c);
            if (Clock::now() >= end) break; // too late: the cores may be resting already
            for (int c = 0; c < threads; c++) if (now[c]) { sum[c] += now[c]; count[c]++; }
        }
        coreSpeeds.assign(threads, 0);
        for (int c = 0; c < threads; c++) if (count[c]) coreSpeeds[c] = int(sum[c] / count[c]);
    }
    for (auto &t : pool) t.join();
    if (threads == 1) ranOn = watch.spots();
    if (cancelled) return CANCELLED;
    if (wrong) return WRONG;
    double sum = 0;
    for (double r : rates) sum += r;
    return sum;
}

// How fast a core runs for this app, before the CPU test: about a second of the math job on one core. Never a score.
// Leaves out the first [skip] ms: a job often starts on a smaller core. Goes on for up to [most] ms until it was seen ENOUGH times on
// one of the [fast] cores: on the OPPO a check once stayed on a middle core (1 Jan 2027).
inline std::vector<Spot> check(int millis, int skip, const std::vector<int> &fast = {}, int most = 0) {
    constexpr int ENOUGH = 8;
    using Clock = std::chrono::steady_clock;
    Watch watch(1, 0);
    std::thread([&] {
        auto work = make(3);
        auto now = Clock::now(), look = now + std::chrono::milliseconds(skip), end = now + std::chrono::milliseconds(millis), last = now + std::chrono::milliseconds(most);
        int seen = fast.empty() ? ENOUGH : 0;
        while ((now < end || (seen < ENOUGH && now < last)) && !cancelled) {
            if (work->unit() != ANSWERS[3]) return; // the test itself says what is wrong
            now = Clock::now();
            if (now >= look) {
                int core = watch.look();
                if (std::find(fast.begin(), fast.end(), core) != fast.end()) seen++;
                look = now + std::chrono::milliseconds(50);
            }
        }
    }).join();
    return watch.spots();
}

} // namespace bench
