#define _GNU_SOURCE

#include <jni.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <android/log.h>

#include "openasr.h"

#define LOG_TAG "OpenAsrJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

typedef struct {
    OpenAsrEngine *engine;
    OpenAsrModel *model;
    char *model_path;
    char default_lang[16];
    int default_threads;
} OpenAsrHandle;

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
    if (!env || (*env)->ExceptionCheck(env)) return;
    jclass ex_cls = (*env)->FindClass(env, "java/lang/RuntimeException");
    if (ex_cls) {
        (*env)->ThrowNew(env, ex_cls, (msg && msg[0]) ? msg : "OpenASR native error");
        (*env)->DeleteLocalRef(env, ex_cls);
    }
}

static const char *detect_arch_tag(void) {
#if defined(__aarch64__)
    return "OASR-ARM64";
#elif defined(__arm__)
    return "OASR-ARMv7";
#elif defined(__x86_64__)
    return "OASR-x86_64";
#else
    return "OASR-CPU";
#endif
}

static int resolve_threads(int requested) {
    if (requested > 0) {
        if (requested > 6) return 6;
        return requested;
    }
    long nprocs = sysconf(_SC_NPROCESSORS_ONLN);
    if (nprocs >= 8) return 4;
    if (nprocs >= 6) return 3;
    return 2;
}

JNIEXPORT jlong JNICALL
Java_com_streamforge_cloudstream_OpenAsrLocalRecognizer_nativeCreate(
        JNIEnv *env,
        jclass clazz,
        jstring jModelPath,
        jstring jLanguage,
        jint jThreads) {
    (void)clazz;
    if (!jModelPath) {
        throw_runtime_exception(env, "OpenASR modelPath is null");
        return 0;
    }

    const char *model_path = (*env)->GetStringUTFChars(env, jModelPath, NULL);
    if (!model_path || !model_path[0]) {
        if (model_path) (*env)->ReleaseStringUTFChars(env, jModelPath, model_path);
        throw_runtime_exception(env, "OpenASR modelPath is empty");
        return 0;
    }

    OpenAsrEngine *engine = NULL;
    OpenAsrStatus st = openasr_engine_create(&engine);
    if (st != OPEN_ASR_STATUS_OK || !engine) {
        const char *err = openasr_last_error_message();
        (*env)->ReleaseStringUTFChars(env, jModelPath, model_path);
        LOGE("openasr_engine_create failed (%d): %s", (int)st, err ? err : "unknown");
        throw_runtime_exception(env, err ? err : "openasr_engine_create failed");
        return 0;
    }

    OpenAsrModel *model = NULL;
    st = openasr_model_open_with_engine(engine, model_path, &model);
    if (st != OPEN_ASR_STATUS_OK || !model) {
        const char *err = openasr_last_error_message();
        openasr_engine_free(engine);
        (*env)->ReleaseStringUTFChars(env, jModelPath, model_path);
        LOGE("openasr_model_open_with_engine failed (%d): %s", (int)st, err ? err : "unknown");
        throw_runtime_exception(env, err ? err : "Failed to open .oasr pack");
        return 0;
    }

    OpenAsrHandle *h = (OpenAsrHandle *)calloc(1, sizeof(OpenAsrHandle));
    if (!h) {
        openasr_model_close(model);
        openasr_engine_free(engine);
        (*env)->ReleaseStringUTFChars(env, jModelPath, model_path);
        throw_runtime_exception(env, "OOM allocating OpenAsrHandle");
        return 0;
    }

    h->engine = engine;
    h->model = model;
    h->model_path = strdup(model_path);
    (*env)->ReleaseStringUTFChars(env, jModelPath, model_path);

    const char *lang_c = jLanguage ? (*env)->GetStringUTFChars(env, jLanguage, NULL) : NULL;
    if (lang_c && lang_c[0]) {
        strncpy(h->default_lang, lang_c, sizeof(h->default_lang) - 1);
    } else {
        strncpy(h->default_lang, "ja", sizeof(h->default_lang) - 1);
    }
    if (lang_c) {
        (*env)->ReleaseStringUTFChars(env, jLanguage, lang_c);
    }
    h->default_threads = resolve_threads((int)jThreads);

    LOGI("Loaded OpenASR v%s arch=%s lang=%s threads=%d",
         openasr_version(), detect_arch_tag(), h->default_lang, h->default_threads);
    return (jlong)(intptr_t)h;
}

JNIEXPORT jstring JNICALL
Java_com_streamforge_cloudstream_OpenAsrLocalRecognizer_nativeTranscribePcm16(
        JNIEnv *env,
        jclass clazz,
        jlong handlePtr,
        jfloatArray jPcm16k,
        jstring jLanguage,
        jint jThreads) {
    (void)clazz;
    OpenAsrHandle *h = (OpenAsrHandle *)(intptr_t)handlePtr;
    if (!h || !h->engine || !h->model || !jPcm16k) {
        return utf8_to_jstring(env, "", 0);
    }

    jsize n_samples = (*env)->GetArrayLength(env, jPcm16k);
    if (n_samples <= 0) {
        return utf8_to_jstring(env, "", 0);
    }

    const size_t pad_head = 1280;
    const size_t pad_tail = 2560;
    const size_t total = pad_head + (size_t)n_samples + pad_tail;
    float *padded = (float *)calloc(total, sizeof(float));
    if (!padded) {
        return utf8_to_jstring(env, "", 0);
    }
    (*env)->GetFloatArrayRegion(env, jPcm16k, 0, n_samples, padded + pad_head);
    if ((*env)->ExceptionCheck(env)) {
        free(padded);
        return NULL;
    }

    char lang_buf[16];
    lang_buf[0] = '\0';
    const char *lang_c = jLanguage ? (*env)->GetStringUTFChars(env, jLanguage, NULL) : NULL;
    if (lang_c && lang_c[0]) {
        strncpy(lang_buf, lang_c, sizeof(lang_buf) - 1);
        lang_buf[sizeof(lang_buf) - 1] = '\0';
    } else {
        strncpy(lang_buf, h->default_lang, sizeof(lang_buf) - 1);
        lang_buf[sizeof(lang_buf) - 1] = '\0';
    }
    if (lang_c) {
        (*env)->ReleaseStringUTFChars(env, jLanguage, lang_c);
    }

    int threads = (jThreads > 0) ? resolve_threads((int)jThreads) : h->default_threads;
    bool use_auto_lang = (strcmp(lang_buf, "auto") == 0 || lang_buf[0] == '\0');

    OpenAsrResult *result = NULL;
    OpenAsrStatus st = OPEN_ASR_STATUS_TRANSCRIBE_FAILED;

    // Prefer streaming session with shared engine cache when language hint or explicit thread cap is set
    if (h->model_path && h->model_path[0]) {
        OpenAsrStreamingConfig cfg;
        memset(&cfg, 0, sizeof(cfg));
        cfg.partial_results = false;
        cfg.word_timestamps = false;
        cfg.enable_vad = false;
        cfg.language = use_auto_lang ? NULL : lang_buf;
        cfg.hardware_target = OPEN_ASR_HARDWARE_TARGET_CPU;
        cfg.inference_threads = (uint16_t)(threads > 0 ? threads : 0);
        cfg.partial_poll_interval_ms = 0;

        OpenAsrStreamingSession *session = NULL;
        st = openasr_streaming_session_open_with_engine(h->engine, h->model_path, &cfg, &session);
        if (st == OPEN_ASR_STATUS_OK && session) {
            OpenAsrStreamingEvents *events = NULL;
            st = openasr_streaming_feed(session, padded, (uintptr_t)total, &events);
            if (events) {
                openasr_streaming_events_free(events);
            }
            if (st == OPEN_ASR_STATUS_OK) {
                st = openasr_streaming_finish(session, &result);
            } else {
                openasr_streaming_free(session);
            }
        }
    }

    // Fallback to direct offline PCM call if streaming session open failed
    if (st != OPEN_ASR_STATUS_OK || !result) {
        st = openasr_transcribe_pcm(
                h->model,
                padded,
                (uintptr_t)total,
                OPEN_ASR_PCM_FORMAT_F32,
                16000,
                false,
                &result
        );
    }

    free(padded);

    if (st != OPEN_ASR_STATUS_OK || !result) {
        const char *err = openasr_last_error_message();
        LOGW("OpenASR transcribe failed (%d): %s", (int)st, err ? err : "unknown");
        return utf8_to_jstring(env, "", 0);
    }

    const char *text = openasr_result_text(result);
    jstring jres = (text && text[0])
            ? utf8_to_jstring(env, text, strlen(text))
            : utf8_to_jstring(env, "", 0);
    openasr_result_free(result);
    return jres;
}

JNIEXPORT jstring JNICALL
Java_com_streamforge_cloudstream_OpenAsrLocalRecognizer_nativeGetRuntimeInfo(
        JNIEnv *env,
        jclass clazz,
        jlong handlePtr) {
    (void)clazz;
    OpenAsrHandle *h = (OpenAsrHandle *)(intptr_t)handlePtr;
    char buf[160];
    if (!h || !h->model) {
        snprintf(buf, sizeof(buf), "%s|0|v%s", detect_arch_tag(), openasr_version());
    } else {
        snprintf(buf, sizeof(buf), "%s|%d|v%s",
                 detect_arch_tag(),
                 h->default_threads > 0 ? h->default_threads : 2,
                 openasr_version());
    }
    return (*env)->NewStringUTF(env, buf);
}

JNIEXPORT void JNICALL
Java_com_streamforge_cloudstream_OpenAsrLocalRecognizer_nativeRelease(
        JNIEnv *env,
        jclass clazz,
        jlong handlePtr) {
    (void)env;
    (void)clazz;
    OpenAsrHandle *h = (OpenAsrHandle *)(intptr_t)handlePtr;
    if (!h) return;
    if (h->model) {
        openasr_model_close(h->model);
        h->model = NULL;
    }
    if (h->engine) {
        openasr_engine_free(h->engine);
        h->engine = NULL;
    }
    if (h->model_path) {
        free(h->model_path);
        h->model_path = NULL;
    }
    free(h);
}
