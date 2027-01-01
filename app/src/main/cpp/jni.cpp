#include <android/native_window_jni.h>
#include <jni.h>
#include <memory>
#include "bench.h"
#include "scene.h"

static std::unique_ptr<scene::Scene> gpu; // only used on the test's own thread

extern "C" JNIEXPORT jdouble JNICALL
Java_com_vst_bench_Native_run(JNIEnv *, jobject, jint job, jint threads, jint millis, jboolean watchAll) {
    return bench::run(job, threads, millis, watchAll);
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_vst_bench_Native_coreSpeeds(JNIEnv *env, jobject) {
    std::vector<jint> v(bench::coreSpeeds.begin(), bench::coreSpeeds.end());
    jintArray a = env->NewIntArray(jsize(v.size()));
    env->SetIntArrayRegion(a, 0, jsize(v.size()), v.data());
    return a;
}

static jintArray spots(JNIEnv *env, const std::vector<bench::Spot> &all) {
    std::vector<jint> v;
    for (auto &s : all) v.insert(v.end(), {s.core, s.looks, s.mhz});
    jintArray a = env->NewIntArray(jsize(v.size()));
    env->SetIntArrayRegion(a, 0, jsize(v.size()), v.data());
    return a;
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_vst_bench_Native_ranOn(JNIEnv *env, jobject) { return spots(env, bench::ranOn); }

extern "C" JNIEXPORT jintArray JNICALL
Java_com_vst_bench_Native_check(JNIEnv *env, jobject, jint millis, jint skip, jintArray fast, jint most) {
    std::vector<jint> f(env->GetArrayLength(fast));
    env->GetIntArrayRegion(fast, 0, jsize(f.size()), f.data());
    return spots(env, bench::check(millis, skip, {f.begin(), f.end()}, most));
}

extern "C" JNIEXPORT void JNICALL
Java_com_vst_bench_Native_cancel(JNIEnv *, jobject, jboolean cancel) {
    bench::cancelled = cancel;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_vst_bench_Native_gpuOpen(JNIEnv *env, jobject, jint width, jint height) {
    gpu = std::make_unique<scene::Scene>();
    return env->NewStringUTF(gpu->open(width, height) ? "" : gpu->error.c_str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_vst_bench_Native_gpuName(JNIEnv *env, jobject) {
    return env->NewStringUTF(gpu ? gpu->gpu.c_str() : "");
}

extern "C" JNIEXPORT jdouble JNICALL
Java_com_vst_bench_Native_gpuRun(JNIEnv *, jobject, jint millis) {
    return gpu->run(millis);
}

extern "C" JNIEXPORT jdouble JNICALL
Java_com_vst_bench_Native_gpuCheck(JNIEnv *, jobject) {
    double off = gpu->check();
    return gpu->right(off) ? off : -off;
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_vst_bench_Native_gpuSeen(JNIEnv *env, jobject) {
    jint v[sizeof gpu->seen];
    std::copy(std::begin(gpu->seen), std::end(gpu->seen), v);
    jintArray a = env->NewIntArray(sizeof gpu->seen);
    env->SetIntArrayRegion(a, 0, sizeof gpu->seen, v);
    return a;
}

extern "C" JNIEXPORT void JNICALL
Java_com_vst_bench_Native_gpuClose(JNIEnv *, jobject) {
    gpu.reset();
}

// From the screen's thread. After this returns, the old window isn't drawn into any more.
extern "C" JNIEXPORT void JNICALL
Java_com_vst_bench_Native_gpuPreview(JNIEnv *env, jobject, jobject surface) {
    std::lock_guard<std::mutex> hold(scene::previewLock);
    if (scene::previewWindow) ANativeWindow_release(scene::previewWindow);
    scene::previewWindow = surface ? ANativeWindow_fromSurface(env, surface) : nullptr;
    scene::previewVersion++;
}
