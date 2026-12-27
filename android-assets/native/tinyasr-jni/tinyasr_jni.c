#define _GNU_SOURCE

#include <jni.h>
#include <sched.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <android/log.h>

#include "tinyasr.h"

#define LOG_TAG "TinyAsrJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

#define MAX_CPUS 128

typedef struct {
    tinyasr_models *models;
    char lang[32];
    int threads;
    int cluster_cores;
    int cpu_mask_valid;
    cpu_set_t cpu_mask;
    int worker_pinned;
    uint32_t abi_version;
} TinyAsrHandle;

typedef struct {
    char *data;
    size_t len;
    size_t cap;
} StrBuf;

static int sb_reserve(StrBuf *sb, size_t extra) {
    if (!sb) return 0;
    size_t needed = sb->len + extra + 1;
    if (needed <= sb->cap) return 1;
    size_t next_cap = sb->cap ? sb->cap : 512;
    while (next_cap < needed) {
        if (next_cap > (size_t)(16 * 1024 * 1024)) {
            return 0;
        }
        next_cap *= 2;
    }
    char *next = (char *)realloc(sb->data, next_cap);
    if (!next) return 0;
    sb->data = next;
    sb->cap = next_cap;
    return 1;
}

static int sb_append_n(StrBuf *sb, const char *s, size_t n) {
    if (!s || n == 0) return 1;
    if (!sb_reserve(sb, n)) return 0;
    memcpy(sb->data + sb->len, s, n);
    sb->len += n;
    sb->data[sb->len] = '\0';
    return 1;
}

static int sb_append(StrBuf *sb, const char *s) {
    return s ? sb_append_n(sb, s, strlen(s)) : 1;
}

static void sb_free(StrBuf *sb) {
    if (sb && sb->data) {
        free(sb->data);
        sb->data = NULL;
        sb->len = 0;
        sb->cap = 0;
    }
}

/*
 * Safe standard UTF-8 -> UTF-16 JNI String conversion (handles all Unicode planes
 * including 4-byte supplementary codepoints without Android ART Modified-UTF-8 aborts).
 */
static jstring utf8_to_jstring(JNIEnv *env, const char *s, size_t len) {
    if (!s || len == 0) {
        jchar empty = 0;
        return (*env)->NewString(env, &empty, 0);
    }
    jchar *u16 = (jchar *)malloc((len + 1) * sizeof(jchar));
    if (!u16) {
        return (*env)->NewStringUTF(env, "");
    }
    size_t i = 0;
    jsize out_len = 0;
    const unsigned char *p = (const unsigned char *)s;
    while (i < len) {
        unsigned char c = p[i];
        uint32_t cp = 0xFFFD;
        if (c < 0x80) {
            cp = c;
            i += 1;
        } else if ((c & 0xE0) == 0xC0 && i + 1 < len && (p[i + 1] & 0xC0) == 0x80) {
            cp = ((uint32_t)(c & 0x1F) << 6) | (uint32_t)(p[i + 1] & 0x3F);
            i += 2;
        } else if ((c & 0xF0) == 0xE0 && i + 2 < len
                   && (p[i + 1] & 0xC0) == 0x80 && (p[i + 2] & 0xC0) == 0x80) {
            cp = ((uint32_t)(c & 0x0F) << 12)
                 | ((uint32_t)(p[i + 1] & 0x3F) << 6)
                 | (uint32_t)(p[i + 2] & 0x3F);
            i += 3;
        } else if ((c & 0xF8) == 0xF0 && i + 3 < len
                   && (p[i + 1] & 0xC0) == 0x80 && (p[i + 2] & 0xC0) == 0x80 && (p[i + 3] & 0xC0) == 0x80) {
            cp = ((uint32_t)(c & 0x07) << 18)
                 | ((uint32_t)(p[i + 1] & 0x3F) << 12)
                 | ((uint32_t)(p[i + 2] & 0x3F) << 6)
                 | (uint32_t)(p[i + 3] & 0x3F);
            i += 4;
        } else {
            i += 1;
        }
        if (cp <= 0xFFFF) {
            u16[out_len++] = (jchar)cp;
        } else if (cp <= 0x10FFFF) {
            cp -= 0x10000;
            u16[out_len++] = (jchar)(0xD800 | (cp >> 10));
            u16[out_len++] = (jchar)(0xDC00 | (cp & 0x3FF));
        } else {
            u16[out_len++] = (jchar)0xFFFD;
        }
    }
    jstring res = (*env)->NewString(env, u16, out_len);
    free(u16);
    return res;
}

static void throw_runtime_exception(JNIEnv *env, const char *msg) {
    if (!env) return;
    if ((*env)->ExceptionCheck(env)) return;
    jclass ex_cls = (*env)->FindClass(env, "java/lang/RuntimeException");
    if (ex_cls) {
        (*env)->ThrowNew(env, ex_cls, (msg && msg[0]) ? msg : "TinyASR native error");
        (*env)->DeleteLocalRef(env, ex_cls);
    }
}

static int read_sysfs_int(const char *path, long *out_val) {
    FILE *f = fopen(path, "r");
    if (!f) return 0;
    long v = 0;
    int ok = (fscanf(f, "%ld", &v) == 1);
    fclose(f);
    if (ok && out_val) {
        *out_val = v;
    }
    return ok;
}

/*
 * Detects the fastest homogeneous big/prime CPU cluster on Android big.LITTLE SoCs.
 * Mixing fast and slow clusters slows parallel sync barriers in TinyASR; following
 * upstream include/tinyasr.h recommendations, we prefer:
 *  1) Fastest cluster if it has >= 2 cores (e.g. 2x Prime or 4x Big) -> 2..3 threads.
 *  2) Largest secondary performance cluster (>= 55% of max capacity, >= 2 cores) if
 *     there is only 1 prime core -> 2 threads on a shared clock domain.
 *  3) Single prime core (1 thread, zero barrier sync overhead) on 1-big SoCs.
 */
static void detect_big_core_cluster(TinyAsrHandle *h) {
    long metric[MAX_CPUS];
    int total = 0;
    long max_v = 0;

    for (int i = 0; i < MAX_CPUS; i++) {
        char path[96];
        long v = 0;
        snprintf(path, sizeof(path), "/sys/devices/system/cpu/cpu%d/cpu_capacity", i);
        if (!read_sysfs_int(path, &v)) {
            break;
        }
        metric[i] = v;
        if (v > max_v) max_v = v;
        total = i + 1;
    }

    if (total == 0 || max_v <= 0) {
        total = 0;
        max_v = 0;
        for (int i = 0; i < MAX_CPUS; i++) {
            char path[112];
            long v = 0;
            snprintf(path, sizeof(path), "/sys/devices/system/cpu/cpu%d/cpufreq/cpuinfo_max_freq", i);
            if (!read_sysfs_int(path, &v)) {
                break;
            }
            metric[i] = v;
            if (v > max_v) max_v = v;
            total = i + 1;
        }
    }

    CPU_ZERO(&h->cpu_mask);
    h->cpu_mask_valid = 0;
    h->cluster_cores = 1;
    h->threads = 1;

    if (total <= 0 || max_v <= 0) {
        long nprocs = sysconf(_SC_NPROCESSORS_ONLN);
        h->threads = (nprocs >= 4) ? 2 : 1;
        return;
    }

    int top_count = 0;
    for (int i = 0; i < total; i++) {
        if (metric[i] * 10 >= max_v * 9) {
            top_count++;
        }
    }

    if (top_count >= 2) {
        for (int i = 0; i < total; i++) {
            if (metric[i] * 10 >= max_v * 9) {
                CPU_SET(i, &h->cpu_mask);
            }
        }
        h->cluster_cores = top_count;
        h->cpu_mask_valid = (top_count < total) ? 1 : 0;
        h->threads = (top_count >= 3) ? 3 : 2;
        return;
    }

    /* Single prime core (e.g. 1+3+4 or 1+4+3 Snapdragon): check secondary performance cluster */
    long second_max = 0;
    for (int i = 0; i < total; i++) {
        if (metric[i] * 10 < max_v * 9 && metric[i] > second_max) {
            second_max = metric[i];
        }
    }

    if (second_max > 0 && second_max * 100 >= max_v * 55) {
        int perf_count = 0;
        for (int i = 0; i < total; i++) {
            if (metric[i] * 10 < max_v * 9 && metric[i] * 10 >= second_max * 9) {
                perf_count++;
            }
        }
        if (perf_count >= 2) {
            for (int i = 0; i < total; i++) {
                if (metric[i] * 10 < max_v * 9 && metric[i] * 10 >= second_max * 9) {
                    CPU_SET(i, &h->cpu_mask);
                }
            }
            h->cluster_cores = perf_count;
            h->cpu_mask_valid = 1;
            h->threads = (perf_count >= 3) ? 3 : 2;
            return;
        }
    }

    /* Fall back to pinning to the single fastest prime core with 1 thread (zero sync overhead) */
    if (top_count == 1 && total > 1) {
        for (int i = 0; i < total; i++) {
            if (metric[i] * 10 >= max_v * 9) {
                CPU_SET(i, &h->cpu_mask);
            }
        }
        h->cluster_cores = 1;
        h->cpu_mask_valid = 1;
        h->threads = 1;
        return;
    }

    h->cluster_cores = total;
    h->threads = (total >= 4) ? 2 : 1;
}

static void maybe_pin_calling_worker(TinyAsrHandle *h) {
    if (!h || h->worker_pinned || !h->cpu_mask_valid) {
        return;
    }
    if (sched_setaffinity(0, sizeof(h->cpu_mask), &h->cpu_mask) == 0) {
        h->worker_pinned = 1;
        LOGI("Pinned TinyASR inference worker to %d big/perf core(s), threads=%d",
             h->cluster_cores, h->threads);
    } else {
        /* Avoid retrying repeatedly if sandbox disallows sched_setaffinity */
        h->worker_pinned = 1;
    }
}

static uint32_t resolve_beam_width(const char *mode) {
    if (!mode || !mode[0]) return 4;
    if (strcmp(mode, "fast") == 0) return 1;      /* Greedy full-context pass (fastest) */
    if (strcmp(mode, "balanced") == 0) return 2;  /* Compact beam search */
    return 4;                                      /* DEFAULT_BEAM = 4 (highest accuracy) */
}

static const char *detect_arch_tag(void) {
#if defined(__aarch64__)
    return "ARM64-NEON";
#elif defined(__arm__)
    return "ARMv7-NEON";
#elif defined(__x86_64__)
    return "x86_64";
#else
    return "CPU";
#endif
}

JNIEXPORT jlong JNICALL
Java_com_streamforge_cloudstream_TinyAsrLocalRecognizer_nativeCreate(
        JNIEnv *env,
        jclass clazz,
        jstring jModelPath,
        jstring jVadPath,
        jstring jDecodeMode) {
    (void)clazz;
    (void)jDecodeMode;

    if (!jModelPath || !jVadPath) {
        throw_runtime_exception(env, "TinyASR modelPath or vadPath is null");
        return 0;
    }

    const char *model_path = (*env)->GetStringUTFChars(env, jModelPath, NULL);
    const char *vad_path = (*env)->GetStringUTFChars(env, jVadPath, NULL);
    if (!model_path || !vad_path) {
        if (model_path) (*env)->ReleaseStringUTFChars(env, jModelPath, model_path);
        if (vad_path) (*env)->ReleaseStringUTFChars(env, jVadPath, vad_path);
        throw_runtime_exception(env, "Failed to read TinyASR model path strings");
        return 0;
    }

    char err[256];
    err[0] = '\0';
    tinyasr_models *models = tinyasr_load_file(model_path, vad_path, err, sizeof(err));

    (*env)->ReleaseStringUTFChars(env, jModelPath, model_path);
    (*env)->ReleaseStringUTFChars(env, jVadPath, vad_path);

    if (!models) {
        LOGE("tinyasr_load_file failed: %s", err[0] ? err : "unknown error");
        throw_runtime_exception(env, err[0] ? err : "tinyasr_load_file failed");
        return 0;
    }

    TinyAsrHandle *h = (TinyAsrHandle *)calloc(1, sizeof(TinyAsrHandle));
    if (!h) {
        tinyasr_free(models);
        throw_runtime_exception(env, "Out of memory allocating TinyAsrHandle");
        return 0;
    }

    h->models = models;
    h->abi_version = tinyasr_version();
    strncpy(h->lang, "ja", sizeof(h->lang) - 1);

    /* Inspect model languages; prefer "ja" if present, otherwise first available language */
    uint32_t lang_count = tinyasr_lang_count(models);
    int found_ja = 0;
    const char *first_lang = NULL;
    for (uint32_t i = 0; i < lang_count; i++) {
        const char *code = tinyasr_lang(models, i);
        if (!code || !code[0]) continue;
        if (!first_lang) first_lang = code;
        if (strcmp(code, "ja") == 0 || strcmp(code, "JA") == 0) {
            strncpy(h->lang, code, sizeof(h->lang) - 1);
            found_ja = 1;
            break;
        }
    }
    if (!found_ja && first_lang) {
        strncpy(h->lang, first_lang, sizeof(h->lang) - 1);
    }

    detect_big_core_cluster(h);
    tinyasr_set_threads(models, (uint32_t)(h->threads > 0 ? h->threads : 1));

    LOGI("Loaded TinyASR v%u lang=%s arch=%s threads=%d cluster=%d",
         h->abi_version, h->lang, detect_arch_tag(), h->threads, h->cluster_cores);

    return (jlong)(intptr_t)h;
}

JNIEXPORT jstring JNICALL
Java_com_streamforge_cloudstream_TinyAsrLocalRecognizer_nativeTranscribePcm16(
        JNIEnv *env,
        jclass clazz,
        jlong handlePtr,
        jfloatArray jPcm16k,
        jstring jDecodeMode) {
    (void)clazz;

    TinyAsrHandle *h = (TinyAsrHandle *)(intptr_t)handlePtr;
    if (!h || !h->models || !jPcm16k) {
        return (*env)->NewStringUTF(env, "");
    }

    jsize n_samples = (*env)->GetArrayLength(env, jPcm16k);
    if (n_samples <= 0) {
        return (*env)->NewStringUTF(env, "");
    }

    /* Pin calling worker thread before the first parallel step so TinyASR's extra threads inherit big-core affinity */
    maybe_pin_calling_worker(h);

    const char *mode_c = NULL;
    if (jDecodeMode) {
        mode_c = (*env)->GetStringUTFChars(env, jDecodeMode, NULL);
    }
    uint32_t beam = resolve_beam_width(mode_c);
    if (mode_c) {
        (*env)->ReleaseStringUTFChars(env, jDecodeMode, mode_c);
    }

    /* Add 160ms leading + 300ms trailing silence so Silero VAD & end-of-turn head see clean onset/offset */
    const size_t pre_pad = 2560;
    const size_t post_pad = 4800;
    const size_t total_samples = pre_pad + (size_t)n_samples + post_pad;

    float *padded = (float *)calloc(total_samples, sizeof(float));
    if (!padded) {
        LOGE("OOM allocating %zu float samples", total_samples);
        return (*env)->NewStringUTF(env, "");
    }

    (*env)->GetFloatArrayRegion(env, jPcm16k, 0, n_samples, padded + pre_pad);
    if ((*env)->ExceptionCheck(env)) {
        free(padded);
        return NULL;
    }

    char err[256];
    err[0] = '\0';
    tinyasr_file *f = tinyasr_file_new(h->models, h->lang, beam, err, sizeof(err));
    if (!f) {
        LOGW("tinyasr_file_new failed: %s", err[0] ? err : "unknown");
        free(padded);
        return (*env)->NewStringUTF(env, "");
    }

    tinyasr_file_push(f, padded, total_samples);
    tinyasr_file_finish(f);

    StrBuf out = {0};
    int piece_count = 0;
    sb_append(&out, "[");
    for (;;) {
        const char *piece = tinyasr_file_next(f);
        if (!piece) break;
        if (!piece[0]) continue;
        if (piece_count > 0) {
            if (!sb_append(&out, ",")) break;
        }
        if (!sb_append(&out, piece)) break;
        piece_count++;
    }
    sb_append(&out, "]");

    tinyasr_file_free(f);
    free(padded);

    jstring result = (piece_count > 0 && out.data && out.len > 0)
            ? utf8_to_jstring(env, out.data, out.len)
            : utf8_to_jstring(env, "", 0);
    sb_free(&out);
    return result;
}

JNIEXPORT jstring JNICALL
Java_com_streamforge_cloudstream_TinyAsrLocalRecognizer_nativeGetRuntimeInfo(
        JNIEnv *env,
        jclass clazz,
        jlong handlePtr) {
    (void)clazz;
    TinyAsrHandle *h = (TinyAsrHandle *)(intptr_t)handlePtr;
    char buf[160];
    if (!h || !h->models) {
        snprintf(buf, sizeof(buf), "%s|0||v%u", detect_arch_tag(), tinyasr_version());
    } else {
        snprintf(buf, sizeof(buf), "%s|%d|%s|v%u",
                 detect_arch_tag(),
                 h->threads > 0 ? h->threads : 1,
                 h->lang,
                 h->abi_version);
    }
    return (*env)->NewStringUTF(env, buf);
}

JNIEXPORT void JNICALL
Java_com_streamforge_cloudstream_TinyAsrLocalRecognizer_nativeRelease(
        JNIEnv *env,
        jclass clazz,
        jlong handlePtr) {
    (void)env;
    (void)clazz;
    TinyAsrHandle *h = (TinyAsrHandle *)(intptr_t)handlePtr;
    if (!h) return;
    if (h->models) {
        tinyasr_free(h->models);
        h->models = NULL;
    }
    free(h);
}
