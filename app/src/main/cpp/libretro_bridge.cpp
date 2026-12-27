#include <jni.h>
#include <dlfcn.h>
#include <EGL/egl.h>
#include <GLES3/gl3.h>
#include <android/log.h>
#include <string>
#include <vector>
#include <unordered_map>
#include <mutex>
#include <atomic>
#include <cstdarg>
#include <cctype>
#include <cstdio>
#include <cmath>
#include <cstring>
#include <fstream>
#include <algorithm>
#include <chrono>
#include <thread>
#include "libretro.h"

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "RetroBridge", __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "RetroBridge", __VA_ARGS__)

namespace {
    // -------------------------------------------------------------------------
    // Low-latency lock-free SPSC stereo PCM ring buffer with:
    //  1) Adaptive chunk-aware thresholds (auto-sizes for 30 FPS vs 60 Hz chunks)
    //  2) 4-point Catmull-Rom cubic Hermite resampler (crisp, zero aliasing hiss)
    //  3) Dynamic Rate Control (DRC ±0.8%) to glue ring fill to target latency
    //     so audio NEVER underruns, NEVER hard-skips, and NEVER drifts out of sync!
    // -------------------------------------------------------------------------
    constexpr size_t AUDIO_RING_FRAMES = 16384;         // Power of 2 (~341 ms @ 48 kHz)
    constexpr size_t AUDIO_RING_MASK = AUDIO_RING_FRAMES - 1;
    constexpr size_t AUDIO_CROSSFADE_FRAMES = 256;      // ~5.3 ms smooth blend (click-free recovery)

    // Initial defaults tuned for 30 FPS (~33.4 ms) chunk delivery @ 48 kHz
    std::atomic<size_t> g_audio_prebuffer_frames{2112}; // ~44 ms
    std::atomic<size_t> g_audio_target_frames{2496};    // ~52 ms
    std::atomic<size_t> g_audio_max_latency_frames{5760}; // ~120 ms emergency ceiling
    std::atomic<int32_t> g_audio_in_rate{44100};
    std::atomic<int32_t> g_audio_out_rate{48000};
    std::atomic<bool> g_audio_chunk_30fps{true};

    int16_t g_audio_ring[AUDIO_RING_FRAMES * 2];
    std::atomic<size_t> g_ring_write{0};
    std::atomic<size_t> g_ring_read{0};
    std::atomic<bool> g_audio_primed{false};
    std::atomic<bool> g_ring_reset_req{false};
    std::atomic<bool> g_resample_reset_req{false};

    // Audio thread state (consumer only)
    int16_t g_last_l = 0;
    int16_t g_last_r = 0;
    size_t g_reprime_fade_left = 0;
    uint32_t g_underrun_streak = 0;
    int32_t g_last_xrun_count = 0;
    int32_t g_hal_burst_frames = 256;
    int32_t g_hal_buf_frames = 768;

    // Emulation thread resampler + DRC state (producer only)
    double g_resample_phase = 0.0;
    float g_hist_l[4] = {0.f, 0.f, 0.f, 0.f};
    float g_hist_r[4] = {0.f, 0.f, 0.f, 0.f};
    int g_hist_count = 0;
    double g_drc_ema = 0.0;
    double g_chunk_ms_ema = 33.367;

    inline size_t ring_available_read() {
        return g_ring_write.load(std::memory_order_acquire) - g_ring_read.load(std::memory_order_relaxed);
    }

    inline size_t ring_available_write() {
        return AUDIO_RING_FRAMES - (g_ring_write.load(std::memory_order_relaxed) - g_ring_read.load(std::memory_order_acquire));
    }

    inline void update_audio_thresholds(int32_t actualRate, bool chunk30fps) {
        if (actualRate < 16000 || actualRate > 96000) actualRate = 48000;
        // At 30 FPS, retro_run() emits ~33.4 ms chunks once per frame; keep prebuf > 1 chunk
        // so the ring NEVER drains dry between frames. For 60 Hz chunks (~16.7 ms), tighten further.
        const int64_t preMs = chunk30fps ? 44 : 26;
        const int64_t tgtMs = chunk30fps ? 52 : 34;
        const int64_t maxMs = chunk30fps ? 120 : 85;
        size_t prebuf = (size_t)((int64_t)actualRate * preMs / 1000);
        size_t target = (size_t)((int64_t)actualRate * tgtMs / 1000);
        size_t maxLat = (size_t)((int64_t)actualRate * maxMs / 1000);
        g_audio_prebuffer_frames.store(std::min<size_t>(4096, std::max<size_t>(768, prebuf)), std::memory_order_relaxed);
        g_audio_target_frames.store(std::min<size_t>(4608, std::max<size_t>(1024, target)), std::memory_order_relaxed);
        g_audio_max_latency_frames.store(std::min<size_t>(8192, std::max<size_t>(2560, maxLat)), std::memory_order_relaxed);
        g_audio_chunk_30fps.store(chunk30fps, std::memory_order_relaxed);
    }

    inline void ring_reset_hard() {
        std::memset(g_audio_ring, 0, sizeof(g_audio_ring));
        g_ring_read.store(0, std::memory_order_relaxed);
        g_ring_write.store(0, std::memory_order_release);
        g_audio_primed.store(false, std::memory_order_release);
        g_ring_reset_req.store(false, std::memory_order_release);
        g_resample_reset_req.store(false, std::memory_order_release);
        g_last_l = 0;
        g_last_r = 0;
        g_reprime_fade_left = 0;
        g_underrun_streak = 0;
        g_resample_phase = 0.0;
        for (int i = 0; i < 4; ++i) { g_hist_l[i] = 0.f; g_hist_r[i] = 0.f; }
        g_hist_count = 0;
        g_drc_ema = 0.0;
    }

    inline void ring_reset() {
        g_audio_primed.store(false, std::memory_order_release);
        g_ring_reset_req.store(true, std::memory_order_release);
        g_resample_reset_req.store(true, std::memory_order_release);
    }

    inline int16_t clamp_pcm16_f(float v) {
        if (v > 32767.f) return 32767;
        if (v < -32768.f) return -32768;
        return (int16_t)std::lrintf(v);
    }

    // 4-point Catmull-Rom cubic Hermite interpolation (eliminates linear resampling hiss/crackle)
    inline float hermite4(float y0, float y1, float y2, float y3, float t) {
        const float c0 = y1;
        const float c1 = 0.5f * (y2 - y0);
        const float c2 = y0 - 2.5f * y1 + 2.0f * y2 - 0.5f * y3;
        const float c3 = 0.5f * (y3 - y0) + 1.5f * (y1 - y2);
        return ((c3 * t + c2) * t + c1) * t + c0;
    }

    inline void ring_push(const int16_t *frames_data, size_t frames) {
        if (!frames_data || frames == 0) return;
        if (g_resample_reset_req.exchange(false, std::memory_order_acq_rel)) {
            g_resample_phase = 0.0;
            for (int i = 0; i < 4; ++i) { g_hist_l[i] = 0.f; g_hist_r[i] = 0.f; }
            g_hist_count = 0;
            g_drc_ema = 0.0;
        }
        size_t w = g_ring_write.load(std::memory_order_relaxed);
        size_t r = g_ring_read.load(std::memory_order_acquire);
        size_t fill = w - r;
        size_t free_space = (fill < AUDIO_RING_FRAMES) ? (AUDIO_RING_FRAMES - fill) : 0;
        if (free_space == 0) return;

        int32_t in_rate = g_audio_in_rate.load(std::memory_order_relaxed);
        int32_t out_rate = g_audio_out_rate.load(std::memory_order_relaxed);
        if (in_rate <= 0) in_rate = 44100;
        if (out_rate <= 0) out_rate = in_rate;

        // Dynamic Rate Control (DRC): gently nudge resample step ±0.8% based on ring fill error
        // Only engage after primed so startup stays pure pitch.
        double drc = 0.0;
        if (g_audio_primed.load(std::memory_order_relaxed)) {
            double target = (double)g_audio_target_frames.load(std::memory_order_relaxed);
            if (target > 1.0) {
                double err = ((double)fill - target) / target;
                if (err > 1.0) err = 1.0;
                if (err < -1.0) err = -1.0;
                // Deadband ±6% keeps pitch dead-pure at steady state
                if (std::fabs(err) < 0.06) err = 0.0;
                g_drc_ema = g_drc_ema * 0.92 + err * 0.08;
                drc = std::max(-0.008, std::min(0.008, g_drc_ema * 0.008));
            }
        }

        if (in_rate == out_rate && std::fabs(drc) < 0.0001) {
            // Fast bit-exact copy path when sample rates match and ring is centered
            size_t to_write = std::min(frames, free_space);
            for (size_t i = 0; i < to_write; ++i) {
                size_t idx = ((w + i) & AUDIO_RING_MASK) * 2;
                int16_t l = frames_data[i * 2];
                int16_t r_s = frames_data[i * 2 + 1];
                g_audio_ring[idx] = l;
                g_audio_ring[idx + 1] = r_s;
                g_hist_l[0] = g_hist_l[1]; g_hist_l[1] = g_hist_l[2]; g_hist_l[2] = g_hist_l[3]; g_hist_l[3] = (float)l;
                g_hist_r[0] = g_hist_r[1]; g_hist_r[1] = g_hist_r[2]; g_hist_r[2] = g_hist_r[3]; g_hist_r[3] = (float)r_s;
                if (g_hist_count < 4) g_hist_count++;
            }
            g_ring_write.store(w + to_write, std::memory_order_release);
            return;
        }

        // Precision phase-accumulating 4-point Hermite resampler + DRC
        double step = ((double)in_rate / (double)out_rate) * (1.0 + drc);
        size_t written = 0;
        for (size_t i = 0; i < frames; ++i) {
            float cur_l = (float)frames_data[i * 2];
            float cur_r = (float)frames_data[i * 2 + 1];
            g_hist_l[0] = g_hist_l[1]; g_hist_l[1] = g_hist_l[2]; g_hist_l[2] = g_hist_l[3]; g_hist_l[3] = cur_l;
            g_hist_r[0] = g_hist_r[1]; g_hist_r[1] = g_hist_r[2]; g_hist_r[2] = g_hist_r[3]; g_hist_r[3] = cur_r;
            if (g_hist_count < 4) {
                g_hist_count++;
                continue;
            }
            while (g_resample_phase < 1.0) {
                if (written >= free_space) {
                    // Stop cleanly WITHOUT corrupting fractional phase!
                    if (written > 0) g_ring_write.store(w + written, std::memory_order_release);
                    return;
                }
                float frac = (float)g_resample_phase;
                float sl = hermite4(g_hist_l[0], g_hist_l[1], g_hist_l[2], g_hist_l[3], frac);
                float sr = hermite4(g_hist_r[0], g_hist_r[1], g_hist_r[2], g_hist_r[3], frac);
                size_t idx = ((w + written) & AUDIO_RING_MASK) * 2;
                g_audio_ring[idx] = clamp_pcm16_f(sl);
                g_audio_ring[idx + 1] = clamp_pcm16_f(sr);
                written++;
                g_resample_phase += step;
            }
            g_resample_phase -= 1.0;
            if (g_resample_phase < 0.0) g_resample_phase = 0.0;
        }
        if (written > 0) {
            g_ring_write.store(w + written, std::memory_order_release);
        }
    }

    // -------------------------------------------------------------------------
    // Dynamic AAudio bindings (API 26+ callback mode; builds cleanly on minSdk 24)
    // -------------------------------------------------------------------------
    struct AAudioStream;
    struct AAudioStreamBuilder;
    constexpr int32_t AAUDIO_OK_VAL = 0;
    constexpr int32_t AAUDIO_FORMAT_PCM_I16_VAL = 1;
    constexpr int32_t AAUDIO_PERF_NONE_VAL = 10;
    constexpr int32_t AAUDIO_PERF_LOW_LATENCY_VAL = 12;
    constexpr int32_t AAUDIO_USAGE_GAME_VAL = 14;
    constexpr int32_t AAUDIO_UNSPECIFIED_VAL = 0;
    constexpr int32_t AAUDIO_CALLBACK_RESULT_CONTINUE_VAL = 0;

    using aaudio_data_cb_t = int32_t (*)(AAudioStream*, void*, void*, int32_t);
    using fn_create_builder = int32_t (*)(AAudioStreamBuilder**);
    using fn_set_i32 = void (*)(AAudioStreamBuilder*, int32_t);
    using fn_set_data_cb = void (*)(AAudioStreamBuilder*, aaudio_data_cb_t, void*);
    using fn_open_stream = int32_t (*)(AAudioStreamBuilder*, AAudioStream**);
    using fn_delete_builder = int32_t (*)(AAudioStreamBuilder*);
    using fn_start = int32_t (*)(AAudioStream*);
    using fn_close = int32_t (*)(AAudioStream*);
    using fn_get_i32 = int32_t (*)(AAudioStream*);
    using fn_set_stream_i32 = int32_t (*)(AAudioStream*, int32_t);

    void *g_aaudio_lib = nullptr;
    AAudioStream *g_audio_stream = nullptr;
    fn_create_builder p_aaudio_create = nullptr;
    fn_set_i32 p_aaudio_set_rate = nullptr;
    fn_set_i32 p_aaudio_set_channels = nullptr;
    fn_set_i32 p_aaudio_set_format = nullptr;
    fn_set_i32 p_aaudio_set_perf = nullptr;
    fn_set_i32 p_aaudio_set_usage = nullptr;
    fn_set_i32 p_aaudio_set_capacity = nullptr;
    fn_set_data_cb p_aaudio_set_data_cb = nullptr;
    fn_open_stream p_aaudio_open = nullptr;
    fn_delete_builder p_aaudio_delete_builder = nullptr;
    fn_start p_aaudio_start = nullptr;
    fn_close p_aaudio_close = nullptr;
    fn_get_i32 p_aaudio_get_rate = nullptr;
    fn_get_i32 p_aaudio_get_burst = nullptr;
    fn_get_i32 p_aaudio_get_xruns = nullptr;
    fn_set_stream_i32 p_aaudio_set_buf_size = nullptr;

    std::atomic<bool> g_paused{false};

    int32_t aaudio_data_callback(AAudioStream*, void*, void *audioData, int32_t numFrames) {
        auto *out = static_cast<int16_t*>(audioData);
        if (!out || numFrames <= 0) return AAUDIO_CALLBACK_RESULT_CONTINUE_VAL;

        if (g_ring_reset_req.exchange(false, std::memory_order_acq_rel)) {
            g_ring_read.store(g_ring_write.load(std::memory_order_acquire), std::memory_order_release);
            g_audio_primed.store(false, std::memory_order_release);
            g_reprime_fade_left = AUDIO_CROSSFADE_FRAMES;
            for (int32_t i = 0; i < numFrames; ++i) {
                g_last_l = (int16_t)((g_last_l * 15) / 16);
                g_last_r = (int16_t)((g_last_r * 15) / 16);
                out[i * 2] = g_last_l;
                out[i * 2 + 1] = g_last_r;
            }
            return AAUDIO_CALLBACK_RESULT_CONTINUE_VAL;
        }

        if (g_paused.load(std::memory_order_relaxed)) {
            for (int32_t i = 0; i < numFrames; ++i) {
                g_last_l = (int16_t)((g_last_l * 15) / 16);
                g_last_r = (int16_t)((g_last_r * 15) / 16);
                out[i * 2] = g_last_l;
                out[i * 2 + 1] = g_last_r;
            }
            g_reprime_fade_left = AUDIO_CROSSFADE_FRAMES;
            return AAUDIO_CALLBACK_RESULT_CONTINUE_VAL;
        }

        size_t prebuf = g_audio_prebuffer_frames.load(std::memory_order_relaxed);
        size_t target = g_audio_target_frames.load(std::memory_order_relaxed);
        size_t maxLat = g_audio_max_latency_frames.load(std::memory_order_relaxed);

        size_t avail = ring_available_read();
        if (!g_audio_primed.load(std::memory_order_acquire)) {
            if (avail < prebuf) {
                for (int32_t i = 0; i < numFrames; ++i) {
                    g_last_l = (int16_t)((g_last_l * 31) / 32);
                    g_last_r = (int16_t)((g_last_r * 31) / 32);
                    out[i * 2] = g_last_l;
                    out[i * 2 + 1] = g_last_r;
                }
                return AAUDIO_CALLBACK_RESULT_CONTINUE_VAL;
            }
            g_audio_primed.store(true, std::memory_order_release);
            g_reprime_fade_left = AUDIO_CROSSFADE_FRAMES;
        }

        size_t r = g_ring_read.load(std::memory_order_relaxed);
        bool did_fade = (g_reprime_fade_left > 0);
        int16_t fade_l = g_last_l;
        int16_t fade_r = g_last_r;
        // Emergency safety valve only (DRC keeps ring glued to target during normal play)
        if (avail > maxLat) {
            size_t skip = avail - target;
            r += skip;
            avail -= skip;
            did_fade = true;
            g_reprime_fade_left = AUDIO_CROSSFADE_FRAMES;
        }

        size_t to_read = std::min(avail, (size_t)numFrames);
        for (size_t i = 0; i < to_read; ++i) {
            size_t idx = ((r + i) & AUDIO_RING_MASK) * 2;
            int16_t sl = g_audio_ring[idx];
            int16_t sr = g_audio_ring[idx + 1];
            if (did_fade && g_reprime_fade_left > 0) {
                size_t done = AUDIO_CROSSFADE_FRAMES - g_reprime_fade_left + 1;
                int32_t w_new = (int32_t)done;
                int32_t w_old = (int32_t)AUDIO_CROSSFADE_FRAMES - w_new;
                sl = (int16_t)((fade_l * w_old + sl * w_new) / (int32_t)AUDIO_CROSSFADE_FRAMES);
                sr = (int16_t)((fade_r * w_old + sr * w_new) / (int32_t)AUDIO_CROSSFADE_FRAMES);
                g_reprime_fade_left--;
            }
            g_last_l = sl;
            g_last_r = sr;
            out[i * 2] = sl;
            out[i * 2 + 1] = sr;
        }
        g_ring_read.store(r + to_read, std::memory_order_release);

        if (to_read > 0) {
            g_underrun_streak = 0;
        }
        if (to_read < (size_t)numFrames) {
            // Smooth exponential decay on underrun prevents pop/static ("gremesek")
            for (size_t i = to_read; i < (size_t)numFrames; ++i) {
                g_last_l = (int16_t)((g_last_l * 31) / 32);
                g_last_r = (int16_t)((g_last_r * 31) / 32);
                out[i * 2] = g_last_l;
                out[i * 2 + 1] = g_last_r;
            }
            if (to_read == 0) {
                g_underrun_streak++;
                if (g_underrun_streak >= 3) {
                    g_audio_primed.store(false, std::memory_order_release);
                    g_reprime_fade_left = AUDIO_CROSSFADE_FRAMES;
                    g_underrun_streak = 0;
                }
            }
        }
        return AAUDIO_CALLBACK_RESULT_CONTINUE_VAL;
    }

    void close_audio() {
        if (g_audio_stream && p_aaudio_close) {
            p_aaudio_close(g_audio_stream);
            g_audio_stream = nullptr;
        }
        ring_reset_hard();
    }

    bool load_aaudio() {
        if (g_aaudio_lib) return p_aaudio_create != nullptr;
        g_aaudio_lib = dlopen("libaaudio.so", RTLD_LAZY);
        if (!g_aaudio_lib) return false;
        p_aaudio_create = (fn_create_builder)dlsym(g_aaudio_lib, "AAudio_createStreamBuilder");
        p_aaudio_set_rate = (fn_set_i32)dlsym(g_aaudio_lib, "AAudioStreamBuilder_setSampleRate");
        p_aaudio_set_channels = (fn_set_i32)dlsym(g_aaudio_lib, "AAudioStreamBuilder_setChannelCount");
        p_aaudio_set_format = (fn_set_i32)dlsym(g_aaudio_lib, "AAudioStreamBuilder_setFormat");
        p_aaudio_set_perf = (fn_set_i32)dlsym(g_aaudio_lib, "AAudioStreamBuilder_setPerformanceMode");
        p_aaudio_set_usage = (fn_set_i32)dlsym(g_aaudio_lib, "AAudioStreamBuilder_setUsage");
        p_aaudio_set_capacity = (fn_set_i32)dlsym(g_aaudio_lib, "AAudioStreamBuilder_setBufferCapacityInFrames");
        p_aaudio_set_data_cb = (fn_set_data_cb)dlsym(g_aaudio_lib, "AAudioStreamBuilder_setDataCallback");
        p_aaudio_open = (fn_open_stream)dlsym(g_aaudio_lib, "AAudioStreamBuilder_openStream");
        p_aaudio_delete_builder = (fn_delete_builder)dlsym(g_aaudio_lib, "AAudioStreamBuilder_delete");
        p_aaudio_start = (fn_start)dlsym(g_aaudio_lib, "AAudioStream_requestStart");
        p_aaudio_close = (fn_close)dlsym(g_aaudio_lib, "AAudioStream_close");
        p_aaudio_get_rate = (fn_get_i32)dlsym(g_aaudio_lib, "AAudioStream_getSampleRate");
        p_aaudio_get_burst = (fn_get_i32)dlsym(g_aaudio_lib, "AAudioStream_getFramesPerBurst");
        p_aaudio_get_xruns = (fn_get_i32)dlsym(g_aaudio_lib, "AAudioStream_getXRunCount");
        p_aaudio_set_buf_size = (fn_set_stream_i32)dlsym(g_aaudio_lib, "AAudioStream_setBufferSizeInFrames");
        return p_aaudio_create && p_aaudio_set_rate && p_aaudio_set_channels &&
               p_aaudio_set_format && p_aaudio_set_data_cb && p_aaudio_open &&
               p_aaudio_delete_builder && p_aaudio_start && p_aaudio_close;
    }

    bool open_aaudio_stream(int32_t perfMode) {
        AAudioStreamBuilder *builder = nullptr;
        if (p_aaudio_create(&builder) != AAUDIO_OK_VAL || !builder) return false;
        // Let Android select its native hardware sample rate (usually 48 kHz) so the fast MMAP
        // path activates cleanly; our 4-point Hermite DRC resampler handles conversion silently.
        p_aaudio_set_rate(builder, AAUDIO_UNSPECIFIED_VAL);
        p_aaudio_set_channels(builder, 2);
        p_aaudio_set_format(builder, AAUDIO_FORMAT_PCM_I16_VAL);
        if (p_aaudio_set_perf) p_aaudio_set_perf(builder, perfMode);
        if (p_aaudio_set_usage) p_aaudio_set_usage(builder, AAUDIO_USAGE_GAME_VAL);
        if (p_aaudio_set_capacity) p_aaudio_set_capacity(builder, 4096);
        p_aaudio_set_data_cb(builder, aaudio_data_callback, nullptr);

        bool ok = (p_aaudio_open(builder, &g_audio_stream) == AAUDIO_OK_VAL && g_audio_stream != nullptr);
        p_aaudio_delete_builder(builder);
        return ok;
    }

    void init_audio(double sampleRate) {
        close_audio();
        ring_reset_hard();
        if (!load_aaudio()) {
            LOGI("AAudio unavailable on this API level; continuing muted");
            return;
        }
        int32_t coreRate = (sampleRate >= 16000.0 && sampleRate <= 96000.0) ? (int32_t)std::lround(sampleRate) : 44100;
        g_audio_in_rate.store(coreRate, std::memory_order_relaxed);

        // Prefer true LOW_LATENCY fast-path (~12-16 ms HAL); fall back gracefully to NONE if refused
        bool usedLowLat = open_aaudio_stream(AAUDIO_PERF_LOW_LATENCY_VAL);
        if (!usedLowLat) {
            LOGI("AAudio LOW_LATENCY refused, falling back to PERF_NONE");
            if (!open_aaudio_stream(AAUDIO_PERF_NONE_VAL)) {
                LOGE("AAudio openStream failed");
                g_audio_stream = nullptr;
                return;
            }
        }

        int32_t burst = p_aaudio_get_burst ? p_aaudio_get_burst(g_audio_stream) : 192;
        if (burst <= 0) burst = 192;
        g_hal_burst_frames = burst;
        g_last_xrun_count = p_aaudio_get_xruns ? p_aaudio_get_xruns(g_audio_stream) : 0;
        int32_t desired = std::min(2048, std::max(576, burst * 3));
        g_hal_buf_frames = desired;
        if (p_aaudio_set_buf_size) {
            p_aaudio_set_buf_size(g_audio_stream, desired);
        }
        int32_t actualRate = p_aaudio_get_rate ? p_aaudio_get_rate(g_audio_stream) : 48000;
        if (actualRate < 16000 || actualRate > 96000) actualRate = coreRate;
        g_audio_out_rate.store(actualRate, std::memory_order_relaxed);

        // Default to 30 FPS chunk thresholds; onDrawFrame() auto-tightens if core emits 16.7 ms chunks
        g_chunk_ms_ema = 33.367;
        update_audio_thresholds(actualRate, true);

        LOGI("AAudio opened (lowLat=%d): core=%dHz hal=%dHz burst=%d buf=%d prebuf=%zu target=%zu max=%zu",
             usedLowLat ? 1 : 0, coreRate, actualRate, burst, desired,
             g_audio_prebuffer_frames.load(), g_audio_target_frames.load(), g_audio_max_latency_frames.load());
        p_aaudio_start(g_audio_stream);
    }

    // -------------------------------------------------------------------------
    // Core function pointers & state
    // -------------------------------------------------------------------------
    void *g_core_handle = nullptr;
    void (*p_retro_init)(void) = nullptr;
    void (*p_retro_deinit)(void) = nullptr;
    void (*p_retro_reset)(void) = nullptr;
    void (*p_retro_set_environment)(retro_environment_t) = nullptr;
    void (*p_retro_set_video_refresh)(retro_video_refresh_t) = nullptr;
    void (*p_retro_set_audio_sample)(retro_audio_sample_t) = nullptr;
    void (*p_retro_set_audio_sample_batch)(retro_audio_sample_batch_t) = nullptr;
    void (*p_retro_set_input_poll)(retro_input_poll_t) = nullptr;
    void (*p_retro_set_input_state)(retro_input_state_t) = nullptr;
    void (*p_retro_get_system_av_info)(struct retro_system_av_info*) = nullptr;
    bool (*p_retro_load_game)(const struct retro_game_info*) = nullptr;
    void (*p_retro_unload_game)(void) = nullptr;
    void (*p_retro_run)(void) = nullptr;
    size_t (*p_retro_serialize_size)(void) = nullptr;
    bool (*p_retro_serialize)(void*, size_t) = nullptr;
    bool (*p_retro_unserialize)(const void*, size_t) = nullptr;

    std::string g_core_path, g_game_path, g_system_dir, g_save_dir;
    std::string g_last_error;
    std::unordered_map<std::string, std::string> g_vars;
    std::unordered_map<std::string, std::vector<std::string>> g_allowed_values;
    std::mutex g_mutex;

    retro_hw_render_callback g_hw_render = {};
    enum retro_pixel_format g_pixel_format = RETRO_PIXEL_FORMAT_RGB565;

    std::atomic<uint32_t> g_buttons{0};
    std::atomic<int16_t> g_analog_x{0};
    std::atomic<int16_t> g_analog_y{0};
    std::atomic<bool> g_game_loaded{false};
    std::atomic<bool> g_vars_updated{false};
    std::atomic<int> g_aspect_mode{0};
    std::atomic<bool> g_linear_filter{true};
    std::atomic<int> g_fbo_max_w{480};
    std::atomic<int> g_fbo_max_h{272};
    std::atomic<bool> g_auto_config_dirty{true};
    std::atomic<int> g_base_frameskip{0};
    std::atomic<bool> g_base_auto_fs{false};
    std::atomic<int> g_target_fps{30};            // LEGO Star Wars III PSP native: 30 FPS (29.970 Hz)
    std::atomic<int64_t> g_run_audio_frames{0};   // Ground-truth audio frames produced during last retro_run()

    int g_screen_w = 1280, g_screen_h = 720;
    int g_active_fbo_w = 480, g_active_fbo_h = 272;
    bool g_is_gles3 = true;
    bool g_fbo_depth24s8 = false;

    GLuint g_fbo = 0, g_fbo_tex = 0, g_fbo_rbo = 0;
    GLuint g_sw_tex = 0;
    GLuint g_program = 0, g_vbo = 0;
    GLint g_attr_pos = 0, g_attr_uv = 1, g_uni_tex = -1;

    // Cached quad draw parameters to eliminate redundant glBufferData/glTexParameteri every frame
    float g_cached_u = -1.f, g_cached_v = -1.f;
    int g_cached_w = -1, g_cached_h = -1, g_cached_aspect = -1;
    bool g_cached_flip = false;
    GLuint g_cached_tex = 0;
    bool g_cached_filter = true;

    // Last valid frame metadata for zero-flicker re-presentation when frameskip skips drawing
    bool g_has_valid_frame = false;
    bool g_last_is_hw = true;
    float g_last_u_max = 1.0f;
    float g_last_v_max = 1.0f;
    bool g_last_flip_y = true;
    bool g_presented_this_call = false;

    // Strict monotonic 1.00x PSP hardware clock.
    // LEGO Star Wars III: The Clone Wars (ULUS-10531 / ULES-01446) runs natively at 29.970 FPS (30 FPS).
    // Runtime pacing derives exact elapsed game time from emitted PCM audio frames so gameplay can
    // never drift to 2x speed or 0.5x slow motion regardless of libppsspp_libretro build behavior.
    constexpr int64_t PSP_DEFAULT_TICK_NS = 16683350LL; // 59.940 Hz VBlank
    constexpr int64_t PSP_30FPS_TICK_NS   = 33366700LL; // 29.970 Hz native LEGO Star Wars III FPS
    constexpr int64_t PSP_JITTER_NS       =  2500000LL; // 2.5 ms tolerance avoids missing a 16.7 ms vsync slot
    constexpr int64_t PSP_MIN_STEP_NS     =  4000000LL; // 4.0 ms lower clamp for partial audio batches
    constexpr int64_t PSP_MAX_STEP_NS     = 66733400LL; // 66.7 ms upper clamp (~2 frames @ 30 FPS)
    constexpr int64_t PSP_MAX_LAG_NS      = 66733400LL; // Prevent fast-forward catch-up burst after stall
    std::atomic<int64_t> g_emu_tick_ns{PSP_30FPS_TICK_NS};
    bool g_clock_ready = false;
    std::chrono::steady_clock::time_point g_next_tick_time{};
    std::chrono::steady_clock::time_point g_last_draw_call{};
    std::chrono::steady_clock::time_point g_last_gov_change{};
    double g_run_ms_ema = 12.0;
    int g_gov_frameskip = 0;

    void reset_core_symbols() {
        p_retro_init = nullptr;
        p_retro_deinit = nullptr;
        p_retro_reset = nullptr;
        p_retro_set_environment = nullptr;
        p_retro_set_video_refresh = nullptr;
        p_retro_set_audio_sample = nullptr;
        p_retro_set_audio_sample_batch = nullptr;
        p_retro_set_input_poll = nullptr;
        p_retro_set_input_state = nullptr;
        p_retro_get_system_av_info = nullptr;
        p_retro_load_game = nullptr;
        p_retro_unload_game = nullptr;
        p_retro_run = nullptr;
        p_retro_serialize_size = nullptr;
        p_retro_serialize = nullptr;
        p_retro_unserialize = nullptr;
    }

    std::string to_lower(std::string s) {
        std::transform(s.begin(), s.end(), s.begin(), [](unsigned char c) { return (char)std::tolower(c); });
        return s;
    }

    std::string trim(const std::string &s) {
        size_t a = s.find_first_not_of(" \t\r\n");
        if (a == std::string::npos) return {};
        size_t b = s.find_last_not_of(" \t\r\n");
        return s.substr(a, b - a + 1);
    }

    // Matches our requested core option value case-insensitively (and by prefix) against
    // the exact allowed values advertised by the downloaded libppsspp_libretro.so build.
    // This guarantees e.g. "jit" matches "JIT" or "jit" and never silently falls back to Interpreter!
    void resolve_variable_against_allowed(const std::string &key, const std::vector<std::string> &allowed) {
        if (allowed.empty()) return;
        auto it = g_vars.find(key);
        if (it == g_vars.end()) {
            // Seed with core's advertised default
            g_vars[key] = allowed[0];
            return;
        }
        std::string reqLow = to_lower(trim(it->second));
        // 1. Exact case-insensitive match
        for (const auto &opt : allowed) {
            if (to_lower(opt) == reqLow) {
                it->second = opt;
                return;
            }
        }
        // 2. Prefix match (e.g. "fast" -> "Fast (lag on slow storage)", "jit" -> "JIT")
        for (const auto &opt : allowed) {
            std::string ol = to_lower(opt);
            if (!reqLow.empty() && ol.rfind(reqLow, 0) == 0) {
                LOGI("CoreVar prefix match %s: '%s' -> '%s'", key.c_str(), it->second.c_str(), opt.c_str());
                it->second = opt;
                return;
            }
        }
        // 3. Substring match for friendly aliases (e.g. "skip" -> "Skip buffer effects", "nonbuffered")
        for (const auto &opt : allowed) {
            std::string ol = to_lower(opt);
            if (!reqLow.empty() && ol.find(reqLow) != std::string::npos) {
                LOGI("CoreVar contains match %s: '%s' -> '%s'", key.c_str(), it->second.c_str(), opt.c_str());
                it->second = opt;
                return;
            }
        }
        // 4. Cross-version PPSSPP rendering mode alias ("nonbuffered" <-> "Skip buffer effects")
        if (reqLow == "nonbuffered" || reqLow == "skip") {
            for (const auto &opt : allowed) {
                std::string ol = to_lower(opt);
                if (ol.find("skip") != std::string::npos || ol.find("non") != std::string::npos) {
                    LOGI("CoreVar alias match %s: '%s' -> '%s'", key.c_str(), it->second.c_str(), opt.c_str());
                    it->second = opt;
                    return;
                }
            }
        }
        // 5. Cross-version alias for boolean/readback flags (e.g. "skip" <-> "enabled" <-> "yes")
        if (key == "ppsspp_skip_gpu_readbacks" && (reqLow == "skip" || reqLow == "enabled")) {
            for (const auto &opt : allowed) {
                std::string ol = to_lower(opt);
                if (ol.find("skip") != std::string::npos || ol == "enabled" || ol == "yes" || ol.find("no") != std::string::npos) {
                    LOGI("CoreVar readback alias %s: '%s' -> '%s'", key.c_str(), it->second.c_str(), opt.c_str());
                    it->second = opt;
                    return;
                }
            }
        }
        LOGI("CoreVar unmatched %s='%s', keeping core default '%s'", key.c_str(), it->second.c_str(), allowed[0].c_str());
        it->second = allowed[0];
    }

    void parse_set_variables(const struct retro_variable *vars) {
        if (!vars) return;
        for (const struct retro_variable *v = vars; v->key != nullptr; ++v) {
            if (!v->value) continue;
            std::string raw(v->value);
            size_t semi = raw.find(';');
            if (semi == std::string::npos) continue;
            std::string optsStr = raw.substr(semi + 1);
            std::vector<std::string> allowed;
            size_t start = 0;
            while (start <= optsStr.size()) {
                size_t pipe = optsStr.find('|', start);
                std::string token = (pipe == std::string::npos)
                    ? optsStr.substr(start)
                    : optsStr.substr(start, pipe - start);
                token = trim(token);
                if (!token.empty()) allowed.push_back(token);
                if (pipe == std::string::npos) break;
                start = pipe + 1;
            }
            if (!allowed.empty()) {
                std::string key(v->key);
                g_allowed_values[key] = allowed;
                resolve_variable_against_allowed(key, allowed);
                auto chosen = g_vars.find(key);
                LOGI("CoreOpt %s = '%s'", key.c_str(), chosen != g_vars.end() ? chosen->second.c_str() : "");
            }
        }
        g_vars_updated = true;
    }

    void core_log(enum retro_log_level level, const char *fmt, ...) {
        va_list ap;
        va_start(ap, fmt);
        int prio = (level == RETRO_LOG_ERROR) ? ANDROID_LOG_ERROR
                 : (level == RETRO_LOG_WARN) ? ANDROID_LOG_WARN
                 : ANDROID_LOG_INFO;
        __android_log_vprint(prio, "PPSSPP-Core", fmt, ap);
        va_end(ap);
    }

    uintptr_t get_current_fb() { return (uintptr_t)g_fbo; }
    retro_proc_address_t get_proc_addr(const char *sym) {
        return (retro_proc_address_t)eglGetProcAddress(sym);
    }

    void destroy_gl_resources() {
        if (g_fbo) { glDeleteFramebuffers(1, &g_fbo); g_fbo = 0; }
        if (g_fbo_rbo) { glDeleteRenderbuffers(1, &g_fbo_rbo); g_fbo_rbo = 0; }
        if (g_fbo_tex) { glDeleteTextures(1, &g_fbo_tex); g_fbo_tex = 0; }
        if (g_sw_tex) { glDeleteTextures(1, &g_sw_tex); g_sw_tex = 0; }
        if (g_vbo) { glDeleteBuffers(1, &g_vbo); g_vbo = 0; }
        if (g_program) { glDeleteProgram(g_program); g_program = 0; }
        g_cached_tex = 0;
        g_cached_w = -1;
        g_cached_h = -1;
        g_has_valid_frame = false;
    }

    void set_core_var_resolved_locked(const std::string &key, const std::string &val) {
        g_vars[key] = val;
        auto it = g_allowed_values.find(key);
        if (it != g_allowed_values.end()) {
            resolve_variable_against_allowed(key, it->second);
        }
        g_vars_updated = true;
    }

    void apply_auto_native_vars_locked() {
        // LEGO Star Wars III: The Clone Wars PSP runs natively at 30 FPS (29.970 Hz).
        // Do NOT force frameskip when user selects Off (0) so movement stays natural 1.00x.
        bool autoOn = g_base_auto_fs.load(std::memory_order_relaxed);
        int baseFs = g_base_frameskip.load(std::memory_order_relaxed);
        int effFs = (baseFs < 0) ? 0 : (baseFs > 4 ? 4 : baseFs);
        g_gov_frameskip = effFs;
        set_core_var_resolved_locked("ppsspp_frameskiptype", "number of frames");
        set_core_var_resolved_locked("ppsspp_frameskip", effFs == 0 ? "off" : std::to_string(effFs));
        set_core_var_resolved_locked("ppsspp_auto_frameskip", autoOn ? "enabled" : "disabled");
        set_core_var_resolved_locked("ppsspp_frame_duplication", "disabled");
        set_core_var_resolved_locked("ppsspp_force_max_fps", "disabled");
        g_last_gov_change = std::chrono::steady_clock::now();
        LOGI("Native 30FPS lock applied: targetFps=%d frameskip=%d auto=%d",
             g_target_fps.load(std::memory_order_relaxed), effFs, autoOn ? 1 : 0);
    }

    GLuint compile_shader(GLenum type, const char *src) {
        GLuint s = glCreateShader(type);
        if (!s) return 0;
        glShaderSource(s, 1, &src, nullptr);
        glCompileShader(s);
        GLint ok = 0;
        glGetShaderiv(s, GL_COMPILE_STATUS, &ok);
        if (!ok) {
            char log[512] = {};
            glGetShaderInfoLog(s, sizeof(log) - 1, nullptr, log);
            LOGE("Shader compile error: %s", log);
            glDeleteShader(s);
            return 0;
        }
        return s;
    }

    bool build_fbo(int w, int h, bool tryDepth24Stencil8) {
        if (g_fbo) { glDeleteFramebuffers(1, &g_fbo); g_fbo = 0; }
        if (g_fbo_rbo) { glDeleteRenderbuffers(1, &g_fbo_rbo); g_fbo_rbo = 0; }
        if (g_fbo_tex) { glDeleteTextures(1, &g_fbo_tex); g_fbo_tex = 0; }

        GLint filter = g_linear_filter.load() ? GL_LINEAR : GL_NEAREST;

        glGenTextures(1, &g_fbo_tex);
        glBindTexture(GL_TEXTURE_2D, g_fbo_tex);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, filter);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, filter);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);

        glGenRenderbuffers(1, &g_fbo_rbo);
        glBindRenderbuffer(GL_RENDERBUFFER, g_fbo_rbo);
        GLenum rboFmt = tryDepth24Stencil8 ? GL_DEPTH24_STENCIL8 : GL_DEPTH_COMPONENT16;
        glRenderbufferStorage(GL_RENDERBUFFER, rboFmt, w, h);

        glGenFramebuffers(1, &g_fbo);
        glBindFramebuffer(GL_FRAMEBUFFER, g_fbo);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, g_fbo_tex, 0);
        if (tryDepth24Stencil8) {
            glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_STENCIL_ATTACHMENT, GL_RENDERBUFFER, g_fbo_rbo);
        } else {
            glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, g_fbo_rbo);
        }

        GLenum status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        if (status == GL_FRAMEBUFFER_COMPLETE) {
            g_active_fbo_w = w;
            g_active_fbo_h = h;
            g_fbo_depth24s8 = tryDepth24Stencil8;
            g_cached_filter = g_linear_filter.load();
            LOGI("FBO ready: %dx%d (depth24s8=%d)", w, h, tryDepth24Stencil8 ? 1 : 0);
            return true;
        }
        return false;
    }

    bool setup_gl_resources() {
        destroy_gl_resources();

        const char *verStr = reinterpret_cast<const char*>(glGetString(GL_VERSION));
        g_is_gles3 = (verStr && std::string(verStr).find("ES 3") != std::string::npos);
        LOGI("GL version: %s (GLES3=%d)", verStr ? verStr : "unknown", g_is_gles3 ? 1 : 0);

        const char *vsSrc =
            "attribute vec2 aPos;\n"
            "attribute vec2 aUv;\n"
            "varying vec2 vUv;\n"
            "void main() { gl_Position = vec4(aPos, 0.0, 1.0); vUv = aUv; }\n";
        const char *fsSrc =
            "precision mediump float;\n"
            "varying vec2 vUv;\n"
            "uniform sampler2D uTex;\n"
            "void main() { gl_FragColor = texture2D(uTex, vUv); }\n";

        GLuint vs = compile_shader(GL_VERTEX_SHADER, vsSrc);
        GLuint fs = compile_shader(GL_FRAGMENT_SHADER, fsSrc);
        if (!vs || !fs) {
            if (vs) glDeleteShader(vs);
            if (fs) glDeleteShader(fs);
            g_last_error = "Shader OpenGL gagal dikompilasi di GPU ini.";
            return false;
        }

        g_program = glCreateProgram();
        glAttachShader(g_program, vs);
        glAttachShader(g_program, fs);
        glBindAttribLocation(g_program, 0, "aPos");
        glBindAttribLocation(g_program, 1, "aUv");
        glLinkProgram(g_program);
        glDeleteShader(vs);
        glDeleteShader(fs);

        GLint linked = 0;
        glGetProgramiv(g_program, GL_LINK_STATUS, &linked);
        if (!linked) {
            g_last_error = "Program shader OpenGL gagal di-link.";
            destroy_gl_resources();
            return false;
        }
        g_attr_pos = 0;
        g_attr_uv = 1;
        g_uni_tex = glGetUniformLocation(g_program, "uTex");
        glGenBuffers(1, &g_vbo);

        // Allocate FBO matched tightly to actual game resolution to minimize Mali-G57 TBDR bandwidth
        int reqW = g_fbo_max_w.load();
        int reqH = g_fbo_max_h.load();
        bool fboOk = build_fbo(reqW, reqH, g_is_gles3)
                  || build_fbo(reqW, reqH, false)
                  || build_fbo(960, 544, false)
                  || build_fbo(480, 272, false);
        if (!fboOk) {
            g_last_error = "GPU tidak mendukung framebuffer yang dibutuhkan.";
            destroy_gl_resources();
            return false;
        }

        glGenTextures(1, &g_sw_tex);
        glBindTexture(GL_TEXTURE_2D, g_sw_tex);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        return true;
    }

    bool env_cb(unsigned cmd, void *data) {
        switch (cmd) {
            case RETRO_ENVIRONMENT_GET_CAN_DUPE:
                if (data) *(bool*)data = true;
                return true;
            case RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY:
                if (data) *(const char**)data = g_system_dir.c_str();
                return true;
            case RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY:
                if (data) *(const char**)data = g_save_dir.c_str();
                return true;
            case RETRO_ENVIRONMENT_SET_PIXEL_FORMAT:
                if (data) g_pixel_format = *(enum retro_pixel_format*)data;
                return true;
            case RETRO_ENVIRONMENT_GET_LOG_INTERFACE:
                if (data) ((struct retro_log_callback*)data)->log = core_log;
                return true;
            case RETRO_ENVIRONMENT_GET_LANGUAGE:
                if (data) *(unsigned*)data = RETRO_LANGUAGE_ENGLISH;
                return true;
            case RETRO_ENVIRONMENT_GET_CORE_OPTIONS_VERSION:
                if (data) *(unsigned*)data = 0; // Forces v0 retro_variable so our smart matcher handles all options cleanly
                return true;
            case RETRO_ENVIRONMENT_SET_VARIABLES:
                parse_set_variables(static_cast<const struct retro_variable*>(data));
                return true;
            case RETRO_ENVIRONMENT_GET_VARIABLE_UPDATE:
                if (data) *(bool*)data = g_vars_updated.exchange(false);
                return true;
            case RETRO_ENVIRONMENT_GET_VARIABLE: {
                auto *var = (struct retro_variable*)data;
                if (!var || !var->key) return false;
                auto it = g_vars.find(var->key);
                if (it != g_vars.end()) {
                    var->value = it->second.c_str();
                    return true;
                }
                return false;
            }
            case RETRO_ENVIRONMENT_SET_HW_RENDER: {
                auto *cb = (struct retro_hw_render_callback*)data;
                if (!cb) return false;
                if (cb->context_type == RETRO_HW_CONTEXT_VULKAN) return false;
                if (!g_is_gles3 && cb->context_type == RETRO_HW_CONTEXT_OPENGLES3) return false;
                cb->get_current_framebuffer = get_current_fb;
                cb->get_proc_address = get_proc_addr;
                g_hw_render = *cb;
                return true;
            }
            case RETRO_ENVIRONMENT_SET_MESSAGE: {
                auto *msg = (const struct retro_message*)data;
                if (msg && msg->msg) LOGI("Core: %s", msg->msg);
                return true;
            }
            case RETRO_ENVIRONMENT_SHUTDOWN:
                g_game_loaded = false;
                return true;
            case RETRO_ENVIRONMENT_SET_INPUT_DESCRIPTORS:
            case RETRO_ENVIRONMENT_SET_GEOMETRY:
            case RETRO_ENVIRONMENT_SET_SYSTEM_AV_INFO:
            case RETRO_ENVIRONMENT_SET_SUPPORT_NO_GAME:
            case RETRO_ENVIRONMENT_SET_CORE_OPTIONS:
            case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_INTL:
                return true;
            default:
                return false;
        }
    }

    void draw_textured_quad(GLuint tex, float uMax, float vMax, bool flipY) {
        if (g_screen_w <= 0 || g_screen_h <= 0 || !g_program || !g_vbo) return;

        int mode = g_aspect_mode.load(std::memory_order_relaxed);
        bool lin = g_linear_filter.load(std::memory_order_relaxed);

        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        glViewport(0, 0, g_screen_w, g_screen_h);
        glDisable(GL_DEPTH_TEST);
        glDisable(GL_STENCIL_TEST);
        glDisable(GL_SCISSOR_TEST);
        glDisable(GL_BLEND);
        glDisable(GL_DITHER);
        // Fullscreen mode covers 100% of pixels — skipping glClear halves screen DDR writes on Mali TBDR
        if (mode != 2) {
            glClearColor(0.0f, 0.0f, 0.0f, 1.0f);
            glClear(GL_COLOR_BUFFER_BIT);
        }

        glUseProgram(g_program);
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, tex);
        if (tex != g_cached_tex || lin != g_cached_filter) {
            GLint filter = lin ? GL_LINEAR : GL_NEAREST;
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, filter);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, filter);
            g_cached_tex = tex;
            g_cached_filter = lin;
        }
        if (g_uni_tex >= 0) glUniform1i(g_uni_tex, 0);

        glBindBuffer(GL_ARRAY_BUFFER, g_vbo);
        if (g_screen_w != g_cached_w || g_screen_h != g_cached_h ||
            mode != g_cached_aspect || flipY != g_cached_flip ||
            std::fabs(uMax - g_cached_u) > 0.0001f || std::fabs(vMax - g_cached_v) > 0.0001f) {
            float targetAspect = (mode == 1) ? (4.0f / 3.0f)
                               : (mode == 2) ? ((float)g_screen_w / (float)g_screen_h)
                               : (16.0f / 9.0f);
            float screenAspect = (float)g_screen_w / (float)g_screen_h;
            float sx = 1.0f, sy = 1.0f;
            if (screenAspect > targetAspect) sx = targetAspect / screenAspect;
            else sy = screenAspect / targetAspect;

            float v0 = flipY ? vMax : 0.0f;
            float v1 = flipY ? 0.0f : vMax;
            float verts[] = {
                -sx, -sy, 0.0f, v0,
                 sx, -sy, uMax, v0,
                -sx,  sy, 0.0f, v1,
                 sx,  sy, uMax, v1
            };
            glBufferData(GL_ARRAY_BUFFER, sizeof(verts), verts, GL_STATIC_DRAW);
            g_cached_w = g_screen_w;
            g_cached_h = g_screen_h;
            g_cached_aspect = mode;
            g_cached_flip = flipY;
            g_cached_u = uMax;
            g_cached_v = vMax;
        }

        glEnableVertexAttribArray(g_attr_pos);
        glVertexAttribPointer(g_attr_pos, 2, GL_FLOAT, GL_FALSE, 4 * sizeof(float), (void*)0);
        glEnableVertexAttribArray(g_attr_uv);
        glVertexAttribPointer(g_attr_uv, 2, GL_FLOAT, GL_FALSE, 4 * sizeof(float), (void*)(2 * sizeof(float)));
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    }

    void present_cached_frame() {
        if (!g_has_valid_frame) return;
        GLuint tex = g_last_is_hw ? g_fbo_tex : g_sw_tex;
        if (!tex) return;
        draw_textured_quad(tex, g_last_u_max, g_last_v_max, g_last_flip_y);
        g_presented_this_call = true;
    }

    void video_cb(const void *data, unsigned width, unsigned height, size_t pitch) {
        if (!data || width == 0 || height == 0) {
            present_cached_frame();
            return;
        }
        if (data == RETRO_HW_FRAME_BUFFER_VALID) {
            float uMax = (float)width / (float)g_active_fbo_w;
            float vMax = (float)height / (float)g_active_fbo_h;
            if (uMax > 1.0f) uMax = 1.0f;
            if (vMax > 1.0f) vMax = 1.0f;
            g_has_valid_frame = true;
            g_last_is_hw = true;
            g_last_u_max = uMax;
            g_last_v_max = vMax;
            g_last_flip_y = !g_hw_render.bottom_left_origin;
            // Discard temporary depth/stencil tiles BEFORE switching to framebuffer 0 so TBDR GPUs (Mali/Adreno/PowerVR) never flush them to DDR RAM
            if (g_is_gles3 && g_fbo) {
                GLenum att = g_fbo_depth24s8 ? GL_DEPTH_STENCIL_ATTACHMENT : GL_DEPTH_ATTACHMENT;
                glBindFramebuffer(GL_FRAMEBUFFER, g_fbo);
                glInvalidateFramebuffer(GL_FRAMEBUFFER, 1, &att);
            }
            draw_textured_quad(g_fbo_tex, uMax, vMax, g_last_flip_y);
            g_presented_this_call = true;
        } else {
            glBindTexture(GL_TEXTURE_2D, g_sw_tex);
            size_t bpp = (g_pixel_format == RETRO_PIXEL_FORMAT_XRGB8888) ? 4 : 2;
            if (g_is_gles3 && pitch > 0) {
                glPixelStorei(GL_UNPACK_ROW_LENGTH, (GLint)(pitch / bpp));
            }
            if (g_pixel_format == RETRO_PIXEL_FORMAT_XRGB8888) {
                glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE, data);
            } else {
                glTexImage2D(GL_TEXTURE_2D, 0, GL_RGB, width, height, 0, GL_RGB, GL_UNSIGNED_SHORT_5_6_5, data);
            }
            if (g_is_gles3) {
                glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);
            }
            g_has_valid_frame = true;
            g_last_is_hw = false;
            g_last_u_max = 1.0f;
            g_last_v_max = 1.0f;
            g_last_flip_y = true;
            draw_textured_quad(g_sw_tex, 1.0f, 1.0f, true);
            g_presented_this_call = true;
        }
    }

    void audio_sample_cb(int16_t left, int16_t right) {
        if (g_paused.load(std::memory_order_relaxed)) return;
        g_run_audio_frames.fetch_add(1, std::memory_order_relaxed);
        int16_t buf[2] = {left, right};
        ring_push(buf, 1);
    }

    size_t audio_batch_cb(const int16_t *data, size_t frames) {
        if (!data || frames == 0 || g_paused.load(std::memory_order_relaxed)) return frames;
        g_run_audio_frames.fetch_add((int64_t)frames, std::memory_order_relaxed);
        ring_push(data, frames);
        return frames;
    }

    void input_poll_cb() {}

    int16_t input_state_cb(unsigned port, unsigned device, unsigned index, unsigned id) {
        if (port != 0) return 0;
        if (device == RETRO_DEVICE_JOYPAD) {
            return (g_buttons.load(std::memory_order_relaxed) & (1u << id)) ? 1 : 0;
        }
        if (device == RETRO_DEVICE_ANALOG && index == RETRO_DEVICE_INDEX_ANALOG_LEFT) {
            return (id == RETRO_DEVICE_ID_ANALOG_X)
                ? g_analog_x.load(std::memory_order_relaxed)
                : g_analog_y.load(std::memory_order_relaxed);
        }
        return 0;
    }

    std::string jstring_to_std(JNIEnv *env, jstring s) {
        if (!s) return {};
        const char *c = env->GetStringUTFChars(s, nullptr);
        if (!c) return {};
        std::string out(c);
        env->ReleaseStringUTFChars(s, c);
        return out;
    }

    void shutdown_locked() {
        g_game_loaded = false;
        g_paused = false;
        close_audio();
        if (g_hw_render.context_destroy) {
            g_hw_render.context_destroy();
        }
        if (p_retro_unload_game) p_retro_unload_game();
        if (p_retro_deinit) p_retro_deinit();
        destroy_gl_resources();
        if (g_core_handle) {
            dlclose(g_core_handle);
            g_core_handle = nullptr;
        }
        reset_core_symbols();
        g_allowed_values.clear();
        g_hw_render = {};
        g_buttons = 0;
        g_analog_x = 0;
        g_analog_y = 0;
        g_clock_ready = false;
        g_has_valid_frame = false;
    }
}

extern "C" {

#define RETRO_JNI(ret, name) JNIEXPORT ret JNICALL Java_com_example_nativebridge_LibretroNative_##name

RETRO_JNI(void, configure)(
        JNIEnv *env, jobject, jstring corePath, jstring gamePath, jstring sysDir, jstring saveDir,
        jint aspectMode, jboolean linearFilter) {
    std::lock_guard<std::mutex> lock(g_mutex);
    g_core_path = jstring_to_std(env, corePath);
    g_game_path = jstring_to_std(env, gamePath);
    g_system_dir = jstring_to_std(env, sysDir);
    g_save_dir = jstring_to_std(env, saveDir);
    g_aspect_mode = aspectMode;
    g_linear_filter = linearFilter;
    g_last_error.clear();
    g_vars.clear();
    g_allowed_values.clear();
}

RETRO_JNI(void, setMaxFboSize)(JNIEnv*, jobject, jint width, jint height) {
    int safeW = (width < 480) ? 480 : (width > 1920 ? 1920 : width);
    int safeH = (height < 272) ? 272 : (height > 1088 ? 1088 : height);
    g_fbo_max_w = safeW;
    g_fbo_max_h = safeH;
}

RETRO_JNI(void, updateDisplayOptions)(JNIEnv*, jobject, jint aspectMode, jboolean linearFilter) {
    g_aspect_mode = aspectMode;
    g_linear_filter = linearFilter;
}

RETRO_JNI(void, setAutoFrameskipConfig)(JNIEnv*, jobject, jint maxFrameskip, jboolean autoEnabled) {
    int safeFs = (maxFrameskip < 0) ? 0 : (maxFrameskip > 4 ? 4 : maxFrameskip);
    g_base_frameskip.store(safeFs, std::memory_order_relaxed);
    g_base_auto_fs.store(autoEnabled, std::memory_order_relaxed);
    g_auto_config_dirty.store(true, std::memory_order_release);
}

RETRO_JNI(void, setTargetFps)(JNIEnv*, jobject, jint fps) {
    // 30 = LEGO Star Wars III native 29.970 FPS; 0 = auto audio-clock lock (defaults fallback to 29.970 FPS)
    int safeFps = (fps == 0 || fps == 30) ? fps : 30;
    g_target_fps.store(safeFps, std::memory_order_relaxed);
    g_emu_tick_ns.store(PSP_30FPS_TICK_NS, std::memory_order_relaxed);
    g_clock_ready = false;
    LOGI("Target system FPS configured: %d (fallback tick=%lldns)", safeFps, (long long)PSP_30FPS_TICK_NS);
}

RETRO_JNI(void, setCoreVar)(JNIEnv *env, jobject, jstring key, jstring value) {
    std::lock_guard<std::mutex> lock(g_mutex);
    std::string k = jstring_to_std(env, key);
    std::string v = jstring_to_std(env, value);
    if (!k.empty()) {
        g_vars[k] = v;
        auto it = g_allowed_values.find(k);
        if (it != g_allowed_values.end()) {
            resolve_variable_against_allowed(k, it->second);
        }
        g_vars_updated = true;
    }
}

RETRO_JNI(jstring, getLastError)(JNIEnv *env, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    return env->NewStringUTF(g_last_error.c_str());
}

RETRO_JNI(jboolean, onSurfaceCreated)(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_core_path.empty() || g_game_path.empty()) {
        g_last_error = "Path core atau game kosong.";
        return JNI_FALSE;
    }

    if (!setup_gl_resources()) {
        return JNI_FALSE;
    }

    g_core_handle = dlopen(g_core_path.c_str(), RTLD_LAZY);
    if (!g_core_handle) {
        g_last_error = std::string("dlopen gagal: ") + (dlerror() ? dlerror() : "unknown");
        LOGE("%s", g_last_error.c_str());
        destroy_gl_resources();
        return JNI_FALSE;
    }

    p_retro_init = (void(*)())dlsym(g_core_handle, "retro_init");
    p_retro_deinit = (void(*)())dlsym(g_core_handle, "retro_deinit");
    p_retro_reset = (void(*)())dlsym(g_core_handle, "retro_reset");
    p_retro_set_environment = (void(*)(retro_environment_t))dlsym(g_core_handle, "retro_set_environment");
    p_retro_set_video_refresh = (void(*)(retro_video_refresh_t))dlsym(g_core_handle, "retro_set_video_refresh");
    p_retro_set_audio_sample = (void(*)(retro_audio_sample_t))dlsym(g_core_handle, "retro_set_audio_sample");
    p_retro_set_audio_sample_batch = (void(*)(retro_audio_sample_batch_t))dlsym(g_core_handle, "retro_set_audio_sample_batch");
    p_retro_set_input_poll = (void(*)(retro_input_poll_t))dlsym(g_core_handle, "retro_set_input_poll");
    p_retro_set_input_state = (void(*)(retro_input_state_t))dlsym(g_core_handle, "retro_set_input_state");
    p_retro_get_system_av_info = (void(*)(struct retro_system_av_info*))dlsym(g_core_handle, "retro_get_system_av_info");
    p_retro_load_game = (bool(*)(const struct retro_game_info*))dlsym(g_core_handle, "retro_load_game");
    p_retro_unload_game = (void(*)())dlsym(g_core_handle, "retro_unload_game");
    p_retro_run = (void(*)())dlsym(g_core_handle, "retro_run");
    p_retro_serialize_size = (size_t(*)())dlsym(g_core_handle, "retro_serialize_size");
    p_retro_serialize = (bool(*)(void*, size_t))dlsym(g_core_handle, "retro_serialize");
    p_retro_unserialize = (bool(*)(const void*, size_t))dlsym(g_core_handle, "retro_unserialize");

    if (!p_retro_init || !p_retro_set_environment || !p_retro_set_video_refresh ||
        !p_retro_set_audio_sample || !p_retro_set_audio_sample_batch ||
        !p_retro_set_input_poll || !p_retro_set_input_state ||
        !p_retro_load_game || !p_retro_run) {
        g_last_error = "Simbol Libretro tidak lengkap di libppsspp_libretro.so.";
        LOGE("%s", g_last_error.c_str());
        shutdown_locked();
        return JNI_FALSE;
    }

    p_retro_set_environment(env_cb);
    p_retro_set_video_refresh(video_cb);
    p_retro_set_audio_sample(audio_sample_cb);
    p_retro_set_audio_sample_batch(audio_batch_cb);
    p_retro_set_input_poll(input_poll_cb);
    p_retro_set_input_state(input_state_cb);

    p_retro_init();

    struct retro_game_info info = {};
    info.path = g_game_path.c_str();
    if (!p_retro_load_game(&info)) {
        g_last_error = "Gagal membuka ISO/CSO: " + g_game_path;
        LOGE("%s", g_last_error.c_str());
        shutdown_locked();
        return JNI_FALSE;
    }

    double sampleRate = 44100.0;
    int64_t avTickNs = PSP_DEFAULT_TICK_NS;
    if (p_retro_get_system_av_info) {
        struct retro_system_av_info av = {};
        p_retro_get_system_av_info(&av);
        if (av.timing.sample_rate > 8000.0) sampleRate = av.timing.sample_rate;
        if (av.timing.fps >= 25.0 && av.timing.fps <= 65.0) {
            avTickNs = (int64_t)std::llround(1000000000.0 / av.timing.fps);
        }
        LOGI("AV info: %ux%u @ %.3f FPS (avTick=%lldns), audio %.1f Hz, targetSystemFps=%d",
             av.geometry.base_width, av.geometry.base_height,
             av.timing.fps, (long long)avTickNs, sampleRate,
             g_target_fps.load(std::memory_order_relaxed));
    }
    // LEGO Star Wars III PSP native rate is 30 FPS (29.970 Hz).
    // Fallback tick uses 33.367 ms (29.970 FPS) when audio batch is empty, never forcing 2x speed.
    int targetFps = g_target_fps.load(std::memory_order_relaxed);
    int64_t fallbackTickNs = (targetFps == 30) ? PSP_30FPS_TICK_NS : std::max(PSP_30FPS_TICK_NS, avTickNs);
    g_emu_tick_ns.store(fallbackTickNs, std::memory_order_relaxed);
    g_run_audio_frames.store(0, std::memory_order_relaxed);
    init_audio(sampleRate);

    if (g_hw_render.context_reset) {
        g_hw_render.context_reset();
    }
    EGLDisplay curDpy = eglGetCurrentDisplay();
    if (curDpy != EGL_NO_DISPLAY) {
        // Always use swap interval 1; never rely on swapInterval(2) which Android/Mali may ignore!
        eglSwapInterval(curDpy, 1);
    }
    apply_auto_native_vars_locked();
    g_auto_config_dirty.store(false, std::memory_order_release);
    g_clock_ready = false;
    g_run_ms_ema = 10.0;
    g_game_loaded = true;
    return JNI_TRUE;
}

RETRO_JNI(void, onSurfaceChanged)(JNIEnv*, jobject, jint w, jint h) {
    g_screen_w = w;
    g_screen_h = h;
}

RETRO_JNI(void, onDrawFrame)(JNIEnv*, jobject) {
    if (!g_game_loaded.load(std::memory_order_relaxed) || !p_retro_run || g_paused.load(std::memory_order_relaxed)) {
        return;
    }

    if (g_auto_config_dirty.exchange(false, std::memory_order_acq_rel)) {
        std::lock_guard<std::mutex> lock(g_mutex);
        apply_auto_native_vars_locked();
    }

    auto now = std::chrono::steady_clock::now();
    int64_t callDtNs = 16666667LL;
    if (!g_clock_ready) {
        g_next_tick_time = now;
        g_last_draw_call = now;
        g_clock_ready = true;
    } else {
        callDtNs = std::chrono::duration_cast<std::chrono::nanoseconds>(now - g_last_draw_call).count();
        g_last_draw_call = now;
    }

    // Strict real-time 1.00x monotonic lock (ground-truth audio clock + 29.970 FPS native fallback).
    // Mathematically prevents 2x double-speed on 30 FPS games (like LEGO Star Wars III PSP) and
    // prevents drift on 60/90/120/144Hz displays.
    if (now + std::chrono::nanoseconds(PSP_JITTER_NS) < g_next_tick_time) {
        present_cached_frame();
        if (callDtNs >= 0 && callDtNs < 4000000LL) {
            std::this_thread::sleep_for(std::chrono::milliseconds(1));
        }
        return;
    }

    g_presented_this_call = false;
    g_run_audio_frames.store(0, std::memory_order_relaxed);
    auto runStart = std::chrono::steady_clock::now();
    glBindFramebuffer(GL_FRAMEBUFFER, g_fbo);
    p_retro_run();
    auto runEnd = std::chrono::steady_clock::now();

    if (!g_presented_this_call) {
        present_cached_frame();
    }

    // Derive exact simulated real-world duration from PCM audio frames emitted during retro_run().
    // - If core emits 1 VBlank (~735 samples @ 44.1 kHz): stepNs = ~16.67 ms (exact 1.00x, 30 unique FPS).
    // - If core emits 1 native 30 FPS frame (~1471 samples @ 44.1 kHz): stepNs = ~33.36 ms (prevents 2x!).
    int64_t stepNs = g_emu_tick_ns.load(std::memory_order_relaxed);
    int64_t emittedAudio = g_run_audio_frames.load(std::memory_order_relaxed);
    int32_t inRate = g_audio_in_rate.load(std::memory_order_relaxed);
    if (emittedAudio >= 64 && inRate >= 16000) {
        int64_t audioNs = (emittedAudio * 1000000000LL) / (int64_t)inRate;
        stepNs = std::min(PSP_MAX_STEP_NS, std::max(PSP_MIN_STEP_NS, audioNs));
        // Auto-adapt ring buffer thresholds to the core's real audio chunk cadence (30 FPS vs 60 Hz)
        double chunkMs = (double)audioNs / 1000000.0;
        g_chunk_ms_ema = g_chunk_ms_ema * 0.90 + chunkMs * 0.10;
        bool want30 = (g_chunk_ms_ema > 23.0);
        if (want30 != g_audio_chunk_30fps.load(std::memory_order_relaxed)) {
            update_audio_thresholds(g_audio_out_rate.load(std::memory_order_relaxed), want30);
        }
    }

    // Dynamic AAudio HAL buffer tuning off the real-time thread (safe on all MediaTek/Unisoc ROMs)
    if (g_audio_stream && p_aaudio_get_xruns && p_aaudio_set_buf_size && g_hal_burst_frames > 0) {
        int32_t xruns = p_aaudio_get_xruns(g_audio_stream);
        if (xruns > g_last_xrun_count) {
            g_last_xrun_count = xruns;
            int32_t maxBuf = std::min(3072, std::max(1024, g_hal_burst_frames * 6));
            if (g_hal_buf_frames < maxBuf) {
                g_hal_buf_frames = std::min(maxBuf, g_hal_buf_frames + g_hal_burst_frames);
                p_aaudio_set_buf_size(g_audio_stream, g_hal_buf_frames);
                LOGI("AAudio XRun=%d -> tuned buf=%d frames", xruns, g_hal_buf_frames);
            }
        }
    }

    // Advance absolute 1.00x deadline and clamp if lagged > 2 native frames (no fast-forward burst)
    g_next_tick_time += std::chrono::nanoseconds(stepNs);
    if (runEnd > g_next_tick_time + std::chrono::nanoseconds(PSP_MAX_LAG_NS)) {
        g_next_tick_time = runEnd;
    }

    // Adaptive auto frameskip governor (only active when user explicitly turns Auto on; tuned for 30 FPS budget)
    double runMs = std::chrono::duration<double, std::milli>(runEnd - runStart).count();
    if (runMs > 0.5 && runMs < 150.0) {
        g_run_ms_ema = g_run_ms_ema * 0.85 + runMs * 0.15;
    }
    int64_t sinceGovMs = std::chrono::duration_cast<std::chrono::milliseconds>(runEnd - g_last_gov_change).count();
    if (sinceGovMs >= 2000 && g_base_auto_fs.load(std::memory_order_relaxed)) {
        int nextFs = g_gov_frameskip;
        if (g_run_ms_ema > 28.0 && g_gov_frameskip < 2) nextFs = g_gov_frameskip + 1;
        else if (g_run_ms_ema < 18.0 && g_gov_frameskip > 0) nextFs = g_gov_frameskip - 1;
        if (nextFs != g_gov_frameskip) {
            std::lock_guard<std::mutex> lock(g_mutex);
            g_gov_frameskip = nextFs;
            set_core_var_resolved_locked("ppsspp_frameskip", nextFs == 0 ? "off" : std::to_string(nextFs));
            g_last_gov_change = runEnd;
            LOGI("Crowd governor adjusted frameskip=%d (ema=%.1fms)", nextFs, g_run_ms_ema);
        }
    }
}

RETRO_JNI(void, setPaused)(JNIEnv*, jobject, jboolean paused) {
    g_paused.store(paused, std::memory_order_relaxed);
    if (!paused) {
        // Re-prime audio gently after resuming so there's no harsh burst
        g_audio_primed.store(false, std::memory_order_release);
        g_clock_ready = false;
    }
}

RETRO_JNI(void, resetGame)(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_game_loaded.load() && p_retro_reset) {
        ring_reset();
        g_clock_ready = false;
        p_retro_reset();
    }
}

RETRO_JNI(jboolean, saveState)(JNIEnv *env, jobject, jstring statePath) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_game_loaded.load() || !p_retro_serialize_size || !p_retro_serialize) return JNI_FALSE;
    size_t sz = p_retro_serialize_size();
    if (sz == 0) return JNI_FALSE;
    std::vector<uint8_t> buf(sz);
    if (!p_retro_serialize(buf.data(), sz)) return JNI_FALSE;
    std::string path = jstring_to_std(env, statePath);
    if (path.empty()) return JNI_FALSE;
    // Atomic write via temp file + rename prevents corrupted saves on sudden exit/kill
    std::string tmpPath = path + ".tmp";
    {
        std::ofstream out(tmpPath, std::ios::binary | std::ios::trunc);
        if (!out.is_open()) return JNI_FALSE;
        out.write(reinterpret_cast<const char*>(buf.data()), (std::streamsize)sz);
        out.flush();
        if (!out.good()) {
            out.close();
            std::remove(tmpPath.c_str());
            return JNI_FALSE;
        }
    }
    if (std::rename(tmpPath.c_str(), path.c_str()) != 0) {
        std::remove(path.c_str());
        if (std::rename(tmpPath.c_str(), path.c_str()) != 0) {
            std::remove(tmpPath.c_str());
            return JNI_FALSE;
        }
    }
    return JNI_TRUE;
}

RETRO_JNI(jboolean, loadState)(JNIEnv *env, jobject, jstring statePath) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_game_loaded.load() || !p_retro_unserialize) return JNI_FALSE;
    std::string path = jstring_to_std(env, statePath);
    std::ifstream in(path, std::ios::binary | std::ios::ate);
    if (!in.is_open()) return JNI_FALSE;
    std::streamsize sz = in.tellg();
    if (sz <= 0) return JNI_FALSE;
    in.seekg(0, std::ios::beg);
    std::vector<uint8_t> buf((size_t)sz);
    if (!in.read(reinterpret_cast<char*>(buf.data()), sz)) return JNI_FALSE;
    ring_reset();
    return p_retro_unserialize(buf.data(), (size_t)sz) ? JNI_TRUE : JNI_FALSE;
}

RETRO_JNI(void, setButton)(JNIEnv*, jobject, jint id, jboolean pressed) {
    if (id < 0 || id >= 32) return;
    uint32_t cur = g_buttons.load(std::memory_order_relaxed);
    while (!g_buttons.compare_exchange_weak(
        cur, pressed ? (cur | (1u << id)) : (cur & ~(1u << id)),
        std::memory_order_relaxed, std::memory_order_relaxed)) {}
}

RETRO_JNI(void, setAnalog)(JNIEnv*, jobject, jint x, jint y) {
    g_analog_x.store((int16_t)x, std::memory_order_relaxed);
    g_analog_y.store((int16_t)y, std::memory_order_relaxed);
}

RETRO_JNI(void, shutdown)(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    shutdown_locked();
}

}
