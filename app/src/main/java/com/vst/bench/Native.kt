package com.vst.bench

/** The CPU jobs and the GPU scene, in C++ (bench.h and scene.h in app/src/main/cpp). */
object Native {
    init { System.loadLibrary("bench") }

    /** Units of work per second. -1: a wrong answer, -2: cancelled. [watchAll]: also reads the speed of every core while they work. */
    external fun run(job: Int, threads: Int, millis: Int, watchAll: Boolean): Double
    /** The average speed of every core in MHz during the last run with watchAll. 0: hidden. */
    external fun coreSpeeds(): IntArray
    /** Where the last one-core job ran, three numbers for every core: core, how often it was seen there, MHz (0: not known). Empty: hidden. */
    external fun ranOn(): IntArray
    /** About a second of one core at work, without a score: what ranOn gives, without the first [skip] ms. Up to [most] ms when it wasn't on one of the [fast] cores yet. */
    external fun check(millis: Int, skip: Int, fast: IntArray, most: Int): IntArray
    external fun cancel(cancel: Boolean)

    /** Builds the scene. Returns what went wrong, or nothing. All gpu calls but gpuPreview belong on one thread. */
    external fun gpuOpen(width: Int, height: Int): String
    external fun gpuName(): String
    /** Frames per second. -2: cancelled, -3: the GPU gave up. */
    external fun gpuRun(millis: Int): Double
    /** Difference from the right picture, in color steps. Below zero: too big. */
    external fun gpuCheck(): Double
    external fun gpuSeen(): IntArray
    external fun gpuClose()
    external fun gpuPreview(surface: android.view.Surface?)
}
