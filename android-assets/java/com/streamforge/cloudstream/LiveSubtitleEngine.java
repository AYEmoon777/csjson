package com.streamforge.cloudstream;

import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.util.Base64;

import androidx.media3.common.C;
import androidx.media3.common.audio.BaseAudioProcessor;
import androidx.media3.common.util.UnstableApi;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

/**
 * Dual-engine real-time Japanese speech recognition & Chinese subtitle engine
 * for Media3 ExoPlayer supporting BOTH Android 11/12 AND Android 13+.
 *
 * Engine Modes (user-selectable + OS-aware Auto):
 * - "auto":
 *     * Android 13+ (API 33+): Prefers hardware/NPU on-device SpeechRecognizer
 *       (0 MB download, ~250ms streaming partials, lowest heat), seamlessly
 *       falling back to Local SenseVoice-Small (if downloaded), Cloud Low-Heat
 *       ASR (if backend configured), or system speech service.
 *     * Android 11/12 (API < 33): Uses Local SenseVoice-Small INT8 if already
 *       downloaded, otherwise Cloud Low-Heat ASR if backend URL is configured,
 *       otherwise guides 1-tap offline model download and auto-starts on finish.
 * - "local":
 *     * Android 11/12: Local Sherpa-ONNX SenseVoice-Small INT8 (numThreads=2,
 *       cool thermals, 100% offline ASR + free cached JP->ZH translation).
 *     * Android 13+: Local SenseVoice-Small if downloaded, otherwise System NPU
 *       on-device SpeechRecognizer (or guides SenseVoice download if ROM lacks NPU).
 * - "cloud":
 *     * Android 11+ & 13+: VAD-gated 16kHz WAV speech chunks (1.0s-3.0s, pure
 *       silence skipped, concurrency=1) -> configured backend `/api/subtitle/transcribe-ja`.
 *       Zero device CPU/heat.
 */
@UnstableApi
public class LiveSubtitleEngine {
    public static final String PREF_AUTO = "auto";
    public static final String PREF_LOCAL = "local";
    public static final String PREF_CLOUD = "cloud";

    public static final String CLOUD_PROVIDER_FREE = "free_cloud";
    public static final String CLOUD_PROVIDER_CUSTOM = "custom_backend";

    public static final String ENGINE_NONE = "none";
    public static final String ENGINE_SYSTEM_LOCAL = "system_local";
    public static final String ENGINE_SHERPA_LOCAL = "sherpa_local";
    public static final String ENGINE_CLOUD = "cloud";

    public static final String LOCAL_MODEL_SENSEVOICE = "sensevoice";
    public static final String LOCAL_MODEL_SENSEVOICE_ANIME_JA = "sensevoice_anime_ja";
    public static final String LOCAL_MODEL_SENSEVOICE_ANIME = LOCAL_MODEL_SENSEVOICE_ANIME_JA;
    public static final String LOCAL_MODEL_STREAMING_SENSEVOICE = "streaming_sensevoice";
    public static final String LOCAL_MODEL_OPENASR = "openasr";
    public static final String LOCAL_MODEL_TINYASR = "tinyasr";

    public static final String SYNC_STRATEGY_AUTO = "auto";
    public static final String SYNC_STRATEGY_LOW_LATENCY = "low_latency";
    public static final String SYNC_STRATEGY_BALANCED = "balanced";
    public static final String SYNC_STRATEGY_HIGH_ACCURACY = "high_accuracy";

    public static final String VAD_MODE_STANDARD = "standard";
    public static final String VAD_MODE_ANIME_BGM = "anime_bgm";
    public static final String VAD_MODE_SENSITIVE = "sensitive";

    public static final class SyncProfile {
        public final int minSpeechMs;
        public final int softSplitMs;
        public final int maxSpeechMs;
        public final int pauseFlushMs;
        public final int baseLeadMs;
        public final int minLeadMs;
        public final int maxLeadMs;
        public final int safetyMarginMs;
        public final int preDisplayLeadMs;
        public final int holdAfterMs;
        public final boolean streamingWindow;

        SyncProfile(
                int minSpeechMs,
                int softSplitMs,
                int maxSpeechMs,
                int pauseFlushMs,
                int baseLeadMs,
                int minLeadMs,
                int maxLeadMs,
                int safetyMarginMs,
                int preDisplayLeadMs,
                int holdAfterMs,
                boolean streamingWindow
        ) {
            this.minSpeechMs = minSpeechMs;
            this.softSplitMs = softSplitMs;
            this.maxSpeechMs = maxSpeechMs;
            this.pauseFlushMs = pauseFlushMs;
            this.baseLeadMs = baseLeadMs;
            this.minLeadMs = minLeadMs;
            this.maxLeadMs = maxLeadMs;
            this.safetyMarginMs = safetyMarginMs;
            this.preDisplayLeadMs = preDisplayLeadMs;
            this.holdAfterMs = holdAfterMs;
            this.streamingWindow = streamingWindow;
        }
    }

    public interface Listener {
        void onSubtitleUpdate(
                String jaText,
                String zhText,
                boolean isFinal,
                String statusText,
                String engineLabel,
                String activeEngineId
        );
    }

    public interface SyncListener {
        void onSyncCueReady(long cueStartMs, long cueEndMs, int measuredLatencyMs, int targetLeadMs);
    }

    public static final class ActiveSubtitleFrame {
        public final String ja;
        public final String zh;
        public final long cueStartMs;
        public final long cueEndMs;
        public final int litCount;
        public final int activeCharIndex;
        public final float activeCharFraction;
        public final float progress;
        public final boolean hasCue;
        public final boolean isLookAheadCue;
        public final String statusText;
        public final String engineLabel;

        ActiveSubtitleFrame(
                String ja,
                String zh,
                long cueStartMs,
                long cueEndMs,
                int litCount,
                int activeCharIndex,
                float activeCharFraction,
                float progress,
                boolean hasCue,
                boolean isLookAheadCue,
                String statusText,
                String engineLabel
        ) {
            this.ja = ja != null ? ja : "";
            this.zh = zh != null ? zh : "";
            this.cueStartMs = cueStartMs;
            this.cueEndMs = cueEndMs;
            this.litCount = litCount;
            this.activeCharIndex = activeCharIndex;
            this.activeCharFraction = activeCharFraction;
            this.progress = progress;
            this.hasCue = hasCue;
            this.isLookAheadCue = isLookAheadCue;
            this.statusText = statusText != null ? statusText : "";
            this.engineLabel = engineLabel != null ? engineLabel : "";
        }
    }

    private static final class PcmFrame {
        final byte[] pcm;
        final double rms;
        final long tsMs;
        final long mediaPosMs;

        PcmFrame(byte[] pcm, double rms, long tsMs, long mediaPosMs) {
            this.pcm = pcm;
            this.rms = rms;
            this.tsMs = tsMs;
            this.mediaPosMs = mediaPosMs;
        }
    }

    private static final class SpeechChunk {
        final byte[] pcm;
        final long startMediaMs;
        final long endMediaMs;
        final float[] energyCurve;

        SpeechChunk(byte[] pcm, long startMediaMs, long endMediaMs, float[] energyCurve) {
            this.pcm = pcm;
            this.startMediaMs = startMediaMs;
            this.endMediaMs = endMediaMs;
            this.energyCurve = energyCurve;
        }
    }

    private static final class SubtitleCue {
        final long startMs;
        final long endMs;
        final String ja;
        volatile String zh;
        final float[] energyCurve;
        final String engineLabel;

        SubtitleCue(long startMs, long endMs, String ja, String zh, float[] energyCurve, String engineLabel) {
            this.startMs = startMs;
            this.endMs = endMs;
            this.ja = ja != null ? ja : "";
            this.zh = zh != null ? zh : "";
            this.energyCurve = energyCurve;
            this.engineLabel = engineLabel != null ? engineLabel : "";
        }
    }

    private static final int TARGET_SAMPLE_RATE = 16000;
    private static final int BYTES_PER_SEC = TARGET_SAMPLE_RATE * 2;
    private static final int PCM_QUEUE_CAPACITY = 96;
    private static final double VAD_RMS_THRESHOLD = 185.0;
    private static final double CHUNK_SPEECH_RMS = 195.0;
    private static final long VAD_HANGOVER_MS = 1800L;
    private static final long PARTIAL_TRANSLATE_INTERVAL_MS = 520L;
    private static final int TRANSLATE_CACHE_SIZE = 160;

    // Adaptive VAD speech segmenter thresholds for Sherpa-ONNX & Cloud modes
    // Fast INT8 keeps crisp low-latency chunks; heavy FP32 (894MB) or high RTF widens chunks 2x-3x
    // to slash RAM weight sweeps and improve SenseVoice sentence context accuracy.
    private static final int PRE_ROLL_BYTES = (BYTES_PER_SEC * 200) / 1000; // 200ms pre-roll
    private static final int MIN_SPEECH_BYTES = (BYTES_PER_SEC * 800) / 1000; // 0.80s minimum
    private static final int SOFT_SPLIT_BYTES = (BYTES_PER_SEC * 1350) / 1000; // 1.35s soft-split gate
    private static final int MAX_SPEECH_BYTES = (BYTES_PER_SEC * 24) / 10; // 2.4s max chunk (INT8/cloud)
    private static final long PAUSE_FLUSH_MS = 310L; // crisp sentence end flush
    private static final long SOFT_DIP_FLUSH_MS = 110L; // natural mid-sentence breath dip split
    private static final double SOFT_DIP_RMS = CHUNK_SPEECH_RMS * 1.28;

    private static final int HEAVY_MIN_SPEECH_BYTES = (BYTES_PER_SEC * 1300) / 1000; // 1.30s min
    private static final int HEAVY_SOFT_SPLIT_BYTES = (BYTES_PER_SEC * 2600) / 1000; // 2.60s soft split
    private static final int HEAVY_MAX_SPEECH_BYTES = (BYTES_PER_SEC * 44) / 10; // 4.4s max chunk (FP32 / high RTF)
    private static final long HEAVY_PAUSE_FLUSH_MS = 360L;

    // 3-tier free public Gradio cloud ASR cascade (zero API key, zero backend needed)
    private static final String[] FREE_CLOUD_HOSTS = new String[]{
            "https://funaudiollm-sensevoice.hf.space",
            "https://funaudiollm-sensevoice.hf.space",
            "https://hf-audio-whisper-large-v3.hf.space"
    };
    private static final String[] FREE_CLOUD_ENDPOINTS = new String[]{
            "recognize_cpu",
            "model_inference",
            "transcribe"
    };
    private static final String[] FREE_CLOUD_LABELS = new String[]{
            "免费云端 SenseVoice",
            "免费云端 GPU 备用",
            "免费云端 Whisper"
    };
    private static final long QUOTA_COOLDOWN_MS = 10L * 60L * 1000L;
    private static final long TRANSIENT_COOLDOWN_MS = 45L * 1000L;
    private static final Pattern SENSEVOICE_TAG_PATTERN = Pattern.compile("<\\|[^|>]*\\|>");
    private static final Pattern NON_CONTENT_PUNCT_PATTERN =
            Pattern.compile("[\\p{P}\\p{Z}\\p{S}。、！？「」『』（）…・〜ー]+");

    private final Context appContext;
    private final Listener listener;
    private volatile SyncListener syncListener;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final TapAudioProcessor audioProcessor = new TapAudioProcessor();
    private final TapAudioProcessor lookAheadAudioProcessor = new TapAudioProcessor();
    private final ArrayBlockingQueue<PcmFrame> pcmQueue = new ArrayBlockingQueue<>(PCM_QUEUE_CAPACITY);
    private final ArrayBlockingQueue<SpeechChunk> speechChunkQueue = new ArrayBlockingQueue<>(8);
    private final ArrayList<SubtitleCue> cueQueue = new ArrayList<>(48);
    private final AtomicInteger translateSeq = new AtomicInteger(0);
    private final AtomicInteger chunkGen = new AtomicInteger(0);
    private final SherpaLocalRecognizer sherpaRecognizer = new SherpaLocalRecognizer();
    private final TinyAsrLocalRecognizer tinyAsrRecognizer = new TinyAsrLocalRecognizer();
    private final OpenAsrLocalRecognizer openAsrRecognizer = new OpenAsrLocalRecognizer();
    private final long[] freeTierCooldownUntilMs = new long[]{0L, 0L, 0L};

    private final Map<String, String> translationCache = Collections.synchronizedMap(
            new LinkedHashMap<String, String>(TRANSLATE_CACHE_SIZE, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                    return size() > TRANSLATE_CACHE_SIZE;
                }
            }
    );

    private volatile boolean enabled = false;
    private volatile boolean released = false;
    private volatile boolean lookAheadActive = false;
    private volatile boolean heavyLocalMode = false;
    private volatile long latestMainPlayPosMs = -1L;
    private volatile int measuredLatencyMs = 0;
    private volatile int measuredAsrMs = 0;
    private volatile int measuredTranslateMs = 0;
    private volatile float measuredRtf = 0f;
    private volatile int targetLeadMs = 3600;
    private volatile long directCueStartWallMs = 0L;
    private volatile long directCueDurationMs = 2000L;
    private volatile float[] directCueEnergyCurve = null;
    private volatile String enginePreference = PREF_AUTO;
    private volatile String cloudProvider = CLOUD_PROVIDER_FREE;
    private volatile String cloudEndpoint = "";
    private volatile String localModel = LOCAL_MODEL_SENSEVOICE;
    private volatile String senseVoicePrecision = SherpaLocalRecognizer.PRECISION_INT8;
    private volatile String tinyAsrDecodeMode = TinyAsrLocalRecognizer.DECODE_ACCURATE;
    private volatile String openAsrQuant = OpenAsrLocalRecognizer.QUANT_Q4_K;
    private volatile String asrLanguage = "ja";
    private volatile boolean asrUseItn = false;
    private volatile int asrThreads = 0;
    private volatile String vadMode = VAD_MODE_STANDARD;
    private volatile int streamingChunkMs = 900;
    private volatile int streamingOverlapMs = 320;
    private volatile String syncStrategy = SYNC_STRATEGY_AUTO;
    private volatile int syncOffsetMs = 0;
    private volatile String lastStreamingCommittedText = "";
    private volatile String activeEngineId = ENGINE_NONE;
    private volatile boolean onDeviceFallbackUsed = false;
    private volatile int consecutiveChineseSysResults = 0;
    private volatile long lastSpeechAtMs = 0L;
    private volatile long lastPartialTranslateAtMs = 0L;
    private volatile String lastJaText = "";
    private volatile String lastZhText = "";
    private volatile String lastTranslatedJa = "";
    private volatile String currentStatus = "";
    private volatile String currentEngineLabel = "";
    private volatile long sessionGeneration = 0L;

    private SpeechRecognizer speechRecognizer;
    private ParcelFileDescriptor pipeReadFd;
    private ParcelFileDescriptor pipeWriteFd;
    private Thread pipeWriterThread;
    private Thread vadCollectorThread;
    private Thread chunkWorkerThread;
    private Thread[] cloudWorkerThreads;
    private ExecutorService translateExecutor;
    private Runnable restartRunnable;

    private final SherpaLocalRecognizer.DownloadListener modelDownloadListener = new SherpaLocalRecognizer.DownloadListener() {
        @Override
        public void onDownloadStateChanged(
                final boolean downloading,
                final int progress,
                final boolean downloaded,
                final String statusMessage
        ) {
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    if (released || !enabled) return;
                    if (downloading) {
                        if (ENGINE_SHERPA_LOCAL.equals(activeEngineId) || ENGINE_NONE.equals(activeEngineId)) {
                            currentStatus = (statusMessage != null && !statusMessage.isEmpty())
                                    ? statusMessage
                                    : ("下载离线日语模型 " + progress + "%");
                            dispatchUpdate(lastJaText, lastZhText, false, currentStatus, currentEngineLabel);
                        }
                    } else if (downloaded) {
                        // Model just finished downloading! Hot-start local Sherpa-ONNX immediately if desired.
                        if (PREF_LOCAL.equals(enginePreference)
                                || (PREF_AUTO.equals(enginePreference) && !ENGINE_SYSTEM_LOCAL.equals(activeEngineId))) {
                            startRecognitionSession();
                        }
                    } else if (statusMessage != null && !statusMessage.isEmpty()
                            && (ENGINE_SHERPA_LOCAL.equals(activeEngineId) || ENGINE_NONE.equals(activeEngineId))) {
                        currentStatus = statusMessage;
                        dispatchUpdate(lastJaText, lastZhText, true, currentStatus, currentEngineLabel);
                    }
                }
            });
        }
    };

    private final TinyAsrLocalRecognizer.DownloadListener tinyModelDownloadListener = new TinyAsrLocalRecognizer.DownloadListener() {
        @Override
        public void onDownloadStateChanged(
                final boolean downloading,
                final int progress,
                final boolean downloaded,
                final String statusMessage
        ) {
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    if (released || !enabled) return;
                    if (!LOCAL_MODEL_TINYASR.equals(localModel)) return;
                    if (downloading) {
                        if (ENGINE_SHERPA_LOCAL.equals(activeEngineId) || ENGINE_NONE.equals(activeEngineId)) {
                            currentStatus = (statusMessage != null && !statusMessage.isEmpty())
                                    ? statusMessage
                                    : ("下载 TinyASR 模型 " + progress + "%");
                            dispatchUpdate(lastJaText, lastZhText, false, currentStatus, currentEngineLabel);
                        }
                    } else if (downloaded) {
                        if (PREF_LOCAL.equals(enginePreference) || PREF_AUTO.equals(enginePreference)) {
                            startRecognitionSession();
                        }
                    } else if (statusMessage != null && !statusMessage.isEmpty()
                            && (ENGINE_SHERPA_LOCAL.equals(activeEngineId) || ENGINE_NONE.equals(activeEngineId))) {
                        currentStatus = statusMessage;
                        dispatchUpdate(lastJaText, lastZhText, true, currentStatus, currentEngineLabel);
                    }
                }
            });
        }
    };

    private final OpenAsrLocalRecognizer.DownloadListener openAsrDownloadListener = new OpenAsrLocalRecognizer.DownloadListener() {
        @Override
        public void onDownloadStateChanged(
                final boolean downloading,
                final int progress,
                final boolean downloaded,
                final String statusMessage
        ) {
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    if (released || !enabled) return;
                    if (!LOCAL_MODEL_OPENASR.equals(localModel)) return;
                    if (downloading) {
                        if (ENGINE_SHERPA_LOCAL.equals(activeEngineId) || ENGINE_NONE.equals(activeEngineId)) {
                            currentStatus = (statusMessage != null && !statusMessage.isEmpty())
                                    ? statusMessage
                                    : ("下载 OpenASR 模型 " + progress + "%");
                            dispatchUpdate(lastJaText, lastZhText, false, currentStatus, currentEngineLabel);
                        }
                    } else if (downloaded) {
                        if (PREF_LOCAL.equals(enginePreference) || PREF_AUTO.equals(enginePreference)) {
                            startRecognitionSession();
                        }
                    } else if (statusMessage != null && !statusMessage.isEmpty()
                            && (ENGINE_SHERPA_LOCAL.equals(activeEngineId) || ENGINE_NONE.equals(activeEngineId))) {
                        currentStatus = statusMessage;
                        dispatchUpdate(lastJaText, lastZhText, true, currentStatus, currentEngineLabel);
                    }
                }
            });
        }
    };

    public LiveSubtitleEngine(Context context, Listener listener) {
        this.appContext = context.getApplicationContext();
        this.listener = listener;
        SherpaLocalRecognizer.addDownloadListener(modelDownloadListener);
        TinyAsrLocalRecognizer.addDownloadListener(tinyModelDownloadListener);
        OpenAsrLocalRecognizer.addDownloadListener(openAsrDownloadListener);
    }

    public TapAudioProcessor getAudioProcessor() {
        return audioProcessor;
    }

    public TapAudioProcessor getLookAheadAudioProcessor() {
        return lookAheadAudioProcessor;
    }

    public void setSyncListener(SyncListener l) {
        this.syncListener = l;
    }

    public boolean isLookAheadActive() {
        return lookAheadActive;
    }

    public boolean isChunkedEngineActive() {
        return ENGINE_CLOUD.equals(activeEngineId) || ENGINE_SHERPA_LOCAL.equals(activeEngineId);
    }

    public int getTargetLeadMs() {
        return targetLeadMs;
    }

    public int getMeasuredLatencyMs() {
        return measuredLatencyMs;
    }

    public int getMeasuredAsrMs() {
        return measuredAsrMs;
    }

    public int getMeasuredTranslateMs() {
        return measuredTranslateMs;
    }

    public float getMeasuredRtf() {
        return measuredRtf;
    }

    public int getSyncOffsetMs() {
        return syncOffsetMs;
    }

    public void setLookAheadActive(boolean active) {
        if (this.lookAheadActive == active) {
            audioProcessor.setCaptureEnabled(enabled && !active);
            lookAheadAudioProcessor.setCaptureEnabled(enabled && active);
            return;
        }
        this.lookAheadActive = active;
        audioProcessor.setCaptureEnabled(enabled && !active);
        lookAheadAudioProcessor.setCaptureEnabled(enabled && active);
        pcmQueue.clear();
        speechChunkQueue.clear();
        chunkGen.incrementAndGet();
        clearCueQueue();
    }

    public boolean hasQueuedCueNear(long mainPosMs, long maxAheadMs) {
        synchronized (cueQueue) {
            for (int i = 0; i < cueQueue.size(); i++) {
                SubtitleCue c = cueQueue.get(i);
                if (c.endMs >= mainPosMs - 250L && c.startMs <= mainPosMs + maxAheadMs) {
                    return true;
                }
            }
            return false;
        }
    }

    private void clearCueQueue() {
        synchronized (cueQueue) {
            cueQueue.clear();
        }
    }

    public boolean isEnabled() {
        return enabled;
    }

    public String getEnginePreference() {
        return enginePreference;
    }

    public String getCloudProvider() {
        return cloudProvider;
    }

    public String getActiveEngineId() {
        return activeEngineId;
    }

    public String getLastJaText() {
        return lastJaText;
    }

    public String getLastZhText() {
        return lastZhText;
    }

    public String getStatusText() {
        return currentStatus;
    }

    public String getEngineLabel() {
        return currentEngineLabel;
    }

    public static String normalizeEnginePreference(String raw) {
        if (PREF_LOCAL.equalsIgnoreCase(raw)) return PREF_LOCAL;
        if (PREF_CLOUD.equalsIgnoreCase(raw)) return PREF_CLOUD;
        return PREF_AUTO;
    }

    public static String normalizeCloudProvider(String raw) {
        if (CLOUD_PROVIDER_CUSTOM.equalsIgnoreCase(raw)) return CLOUD_PROVIDER_CUSTOM;
        return CLOUD_PROVIDER_FREE;
    }

    public static String normalizeLocalModel(String raw) {
        if (LOCAL_MODEL_TINYASR.equalsIgnoreCase(raw)) return LOCAL_MODEL_TINYASR;
        if (LOCAL_MODEL_SENSEVOICE_ANIME.equalsIgnoreCase(raw)) return LOCAL_MODEL_SENSEVOICE_ANIME;
        if (LOCAL_MODEL_STREAMING_SENSEVOICE.equalsIgnoreCase(raw)) return LOCAL_MODEL_STREAMING_SENSEVOICE;
        if (LOCAL_MODEL_OPENASR.equalsIgnoreCase(raw)) return LOCAL_MODEL_OPENASR;
        return LOCAL_MODEL_SENSEVOICE;
    }

    public static String normalizeSyncStrategy(String raw) {
        if (SYNC_STRATEGY_LOW_LATENCY.equalsIgnoreCase(raw)) return SYNC_STRATEGY_LOW_LATENCY;
        if (SYNC_STRATEGY_BALANCED.equalsIgnoreCase(raw)) return SYNC_STRATEGY_BALANCED;
        if (SYNC_STRATEGY_HIGH_ACCURACY.equalsIgnoreCase(raw)) return SYNC_STRATEGY_HIGH_ACCURACY;
        return SYNC_STRATEGY_AUTO;
    }

    public static String normalizeVadMode(String raw) {
        if (VAD_MODE_ANIME_BGM.equalsIgnoreCase(raw)) return VAD_MODE_ANIME_BGM;
        if (VAD_MODE_SENSITIVE.equalsIgnoreCase(raw)) return VAD_MODE_SENSITIVE;
        return VAD_MODE_STANDARD;
    }

    public static int clampSyncOffsetMs(int raw) {
        return Math.max(-3000, Math.min(3000, raw));
    }

    public static int clampStreamingChunkMs(int raw) {
        if (raw <= 750) return 600;
        if (raw >= 1050) return 1200;
        return 900;
    }

    public static int clampStreamingOverlapMs(int raw) {
        if (raw <= 280) return 240;
        if (raw >= 360) return 400;
        return 320;
    }

    public void setEngineConfig(final String pref, final String provider, final String endpoint) {
        setEngineConfig(pref, provider, endpoint, localModel, senseVoicePrecision, tinyAsrDecodeMode);
    }

    public void setEngineConfig(
            final String pref,
            final String provider,
            final String endpoint,
            final String nextLocalModelRaw,
            final String nextSvPrecisionRaw,
            final String nextTinyDecodeModeRaw
    ) {
        setEngineConfig(
                pref,
                provider,
                endpoint,
                nextLocalModelRaw,
                nextSvPrecisionRaw,
                nextTinyDecodeModeRaw,
                openAsrQuant,
                asrLanguage,
                asrUseItn,
                asrThreads,
                vadMode,
                streamingChunkMs,
                streamingOverlapMs,
                syncStrategy,
                syncOffsetMs
        );
    }

    public void setEngineConfig(
            final String pref,
            final String provider,
            final String endpoint,
            final String nextLocalModelRaw,
            final String nextSvPrecisionRaw,
            final String nextTinyDecodeModeRaw,
            final String nextOpenAsrQuantRaw,
            final String nextAsrLanguageRaw,
            final boolean nextAsrUseItn,
            final int nextAsrThreadsRaw,
            final String nextVadModeRaw,
            final int nextStreamingChunkMsRaw,
            final int nextStreamingOverlapMsRaw,
            final String nextSyncStrategyRaw,
            final int nextSyncOffsetMsRaw
    ) {
        if (released) return;
        final String nextPref = normalizeEnginePreference(pref);
        final String nextProvider = normalizeCloudProvider(provider);
        final String nextEndpoint = sanitizeEndpoint(endpoint);
        final String nextLocalModel = normalizeLocalModel(nextLocalModelRaw);
        final String nextSvPrecision = SherpaLocalRecognizer.normalizePrecision(nextSvPrecisionRaw);
        final String nextTinyDecodeMode = TinyAsrLocalRecognizer.normalizeDecodeMode(nextTinyDecodeModeRaw);
        final String nextOpenAsrQuant = OpenAsrLocalRecognizer.normalizeQuant(nextOpenAsrQuantRaw);
        final String nextLang = SherpaLocalRecognizer.normalizeLanguage(nextAsrLanguageRaw);
        final int nextThreads = Math.max(0, Math.min(6, nextAsrThreadsRaw));
        final String nextVadMode = normalizeVadMode(nextVadModeRaw);
        final int nextStreamChunk = clampStreamingChunkMs(nextStreamingChunkMsRaw);
        final int nextStreamOverlap = clampStreamingOverlapMs(nextStreamingOverlapMsRaw);
        final String nextSyncStrategy = normalizeSyncStrategy(nextSyncStrategyRaw);
        final int nextSyncOffset = clampSyncOffsetMs(nextSyncOffsetMsRaw);

        // Live lip-sync offset updates immediately without touching audio pipeline or reloading models
        syncOffsetMs = nextSyncOffset;

        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                try {
                    if (released) return;
                    boolean onlyLiveTuningChanged =
                            nextPref.equals(enginePreference)
                                    && nextProvider.equals(cloudProvider)
                                    && nextEndpoint.equals(cloudEndpoint)
                                    && nextLocalModel.equals(localModel)
                                    && nextSvPrecision.equals(senseVoicePrecision)
                                    && nextOpenAsrQuant.equals(openAsrQuant)
                                    && nextLang.equals(asrLanguage)
                                    && nextAsrUseItn == asrUseItn
                                    && nextThreads == asrThreads;

                    boolean tinyDecodeChanged = !nextTinyDecodeMode.equals(tinyAsrDecodeMode);
                    boolean syncOrVadChanged = !nextVadMode.equals(vadMode)
                            || nextStreamChunk != streamingChunkMs
                            || nextStreamOverlap != streamingOverlapMs
                            || !nextSyncStrategy.equals(syncStrategy);

                    boolean requiresReload = !onlyLiveTuningChanged;

                    enginePreference = nextPref;
                    cloudProvider = nextProvider;
                    cloudEndpoint = nextEndpoint;
                    localModel = nextLocalModel;
                    senseVoicePrecision = nextSvPrecision;
                    tinyAsrDecodeMode = nextTinyDecodeMode;
                    openAsrQuant = nextOpenAsrQuant;
                    asrLanguage = nextLang;
                    asrUseItn = nextAsrUseItn;
                    asrThreads = nextThreads;
                    vadMode = nextVadMode;
                    streamingChunkMs = nextStreamChunk;
                    streamingOverlapMs = nextStreamOverlap;
                    syncStrategy = nextSyncStrategy;

                    tinyAsrRecognizer.setDecodeMode(nextTinyDecodeMode);
                    openAsrRecognizer.setDecodeParams(nextLang, nextThreads);

                    if (syncOrVadChanged || requiresReload) {
                        SyncProfile profile = getActiveSyncProfile();
                        targetLeadMs = profile.baseLeadMs;
                    }

                    if (!requiresReload) {
                        if (tinyDecodeChanged && enabled
                                && LOCAL_MODEL_TINYASR.equals(localModel)
                                && ENGINE_SHERPA_LOCAL.equals(activeEngineId)
                                && tinyAsrRecognizer.isInitialized()) {
                            String modeLabel = TinyAsrLocalRecognizer.getDecodeModeLabel(nextTinyDecodeMode);
                            currentEngineLabel = "TinyASR INT4 · " + modeLabel;
                            String arch = tinyAsrRecognizer.getActiveArch();
                            int th = tinyAsrRecognizer.getActiveThreads();
                            String hwTag = (!arch.isEmpty() && th > 0) ? (" · " + arch + "×" + th) : "";
                            currentStatus = "TinyASR 离线监听中（" + modeLabel + hwTag + "）";
                            dispatchUpdate(lastJaText, lastZhText, false, currentStatus, currentEngineLabel);
                        }
                        return;
                    }

                    Arrays.fill(freeTierCooldownUntilMs, 0L);
                    if (enabled) {
                        onDeviceFallbackUsed = false;
                        consecutiveChineseSysResults = 0;
                        lastJaText = "";
                        lastZhText = "";
                        lastTranslatedJa = "";
                        lastStreamingCommittedText = "";
                        startRecognitionSession();
                    }
                } catch (Throwable t) {
                    CrashLogManager.recordThrowable(appContext, "subtitle_engine", "error", "setEngineConfig", t, Thread.currentThread().getName());
                    currentStatus = "字幕配置应用异常：" + (t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName());
                    dispatchUpdate(lastJaText, lastZhText, true, currentStatus, currentEngineLabel);
                }
            }
        });
    }

    public void setEnabled(final boolean enable) {
        if (released) return;
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                try {
                    if (released) return;
                    if (enabled == enable) return;
                    enabled = enable;
                    if (enable) {
                        audioProcessor.setCaptureEnabled(!lookAheadActive);
                        lookAheadAudioProcessor.setCaptureEnabled(lookAheadActive);
                        onDeviceFallbackUsed = false;
                        consecutiveChineseSysResults = 0;
                        lastJaText = "";
                        lastZhText = "";
                        lastTranslatedJa = "";
                        directCueStartWallMs = 0L;
                        directCueEnergyCurve = null;
                        clearCueQueue();
                        ensureTranslateExecutor();
                        startRecognitionSession();
                    } else {
                        lookAheadActive = false;
                        audioProcessor.setCaptureEnabled(false);
                        lookAheadAudioProcessor.setCaptureEnabled(false);
                        stopRecognitionSession(true);
                        clearCueQueue();
                        activeEngineId = ENGINE_NONE;
                        currentStatus = "";
                        currentEngineLabel = "";
                        lastJaText = "";
                        lastZhText = "";
                        lastTranslatedJa = "";
                        directCueStartWallMs = 0L;
                        directCueEnergyCurve = null;
                        dispatchUpdate("", "", true, "", "");
                    }
                } catch (Throwable t) {
                    CrashLogManager.recordThrowable(appContext, "subtitle_engine", "error", "setEnabled", t, Thread.currentThread().getName());
                    enabled = false;
                    lookAheadActive = false;
                    try {
                        audioProcessor.setCaptureEnabled(false);
                        lookAheadAudioProcessor.setCaptureEnabled(false);
                        stopRecognitionSession(true);
                    } catch (Throwable ignored) {
                    }
                    currentStatus = "实时翻译启动异常：" + (t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName());
                    dispatchUpdate("", "", true, currentStatus, currentEngineLabel);
                }
            }
        });
    }

    public void onSeek() {
        pcmQueue.clear();
        speechChunkQueue.clear();
        chunkGen.incrementAndGet();
        clearCueQueue();
        if (!enabled || released) return;
        translateSeq.incrementAndGet();
        lastJaText = "";
        lastZhText = "";
        lastTranslatedJa = "";
        lastStreamingCommittedText = "";
        directCueStartWallMs = 0L;
        directCueEnergyCurve = null;
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (!enabled || released) return;
                dispatchUpdate("", "", true, currentStatus, currentEngineLabel);
            }
        });
    }

    public void release() {
        released = true;
        enabled = false;
        lookAheadActive = false;
        audioProcessor.setCaptureEnabled(false);
        lookAheadAudioProcessor.setCaptureEnabled(false);
        clearCueQueue();
        SherpaLocalRecognizer.removeDownloadListener(modelDownloadListener);
        TinyAsrLocalRecognizer.removeDownloadListener(tinyModelDownloadListener);
        OpenAsrLocalRecognizer.removeDownloadListener(openAsrDownloadListener);
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                stopRecognitionSession(true);
            }
        });
        sherpaRecognizer.release();
        tinyAsrRecognizer.release();
        openAsrRecognizer.release();
        ExecutorService exec = translateExecutor;
        translateExecutor = null;
        if (exec != null) {
            exec.shutdownNow();
        }
    }

    private static String sanitizeEndpoint(String raw) {
        if (raw == null) return "";
        String t = raw.trim();
        if (t.isEmpty()) return "";
        String low = t.toLowerCase(Locale.ROOT);
        if (!low.startsWith("http://") && !low.startsWith("https://")) return "";
        return t;
    }

    private boolean hasCloudEndpoint() {
        return cloudEndpoint != null && !cloudEndpoint.isEmpty();
    }

    private boolean isCloudReady() {
        return CLOUD_PROVIDER_FREE.equals(cloudProvider) || hasCloudEndpoint();
    }

    private synchronized void ensureTranslateExecutor() {
        if (translateExecutor == null || translateExecutor.isShutdown()) {
            translateExecutor = Executors.newFixedThreadPool(2);
        }
    }

    public SyncProfile getActiveSyncProfile() {
        return computeSyncProfile(
                activeEngineId,
                localModel,
                senseVoicePrecision,
                tinyAsrDecodeMode,
                openAsrQuant,
                streamingChunkMs,
                syncStrategy,
                heavyLocalMode
        );
    }

    /**
     * Computes a tailored per-model, per-quantization, and per-strategy audio-video sync profile.
     * Different models and quantizations have very different inference speeds (RTF) and acoustic
     * context needs; unifying them under a single fixed look-ahead window causes subtitles to either
     * arrive late (FP32/FP16) or feel sluggish (Streaming/Q4_K/TinyASR).
     */
    public static SyncProfile computeSyncProfile(
            String activeEngine,
            String modelRaw,
            String svPrecisionRaw,
            String tinyDecodeRaw,
            String openAsrQuantRaw,
            int streamChunkMsRaw,
            String strategyRaw,
            boolean heavyRtf
    ) {
        String model = normalizeLocalModel(modelRaw);
        String svPrec = SherpaLocalRecognizer.normalizePrecision(svPrecisionRaw);
        String tinyMode = TinyAsrLocalRecognizer.normalizeDecodeMode(tinyDecodeRaw);
        String oasrQuant = OpenAsrLocalRecognizer.normalizeQuant(openAsrQuantRaw);
        String strat = normalizeSyncStrategy(strategyRaw);
        int streamWin = clampStreamingChunkMs(streamChunkMsRaw);

        int minMs = 800;
        int softMs = 1350;
        int maxMs = 2400;
        int pauseMs = 310;
        int baseLead = 3400;
        int minLead = 2600;
        int maxLead = 7200;
        int margin = 680;
        int preDisp = 200;
        int holdAfter = 560;
        boolean streaming = false;

        if (ENGINE_CLOUD.equals(activeEngine)) {
            minMs = 850;
            softMs = 1450;
            maxMs = 2600;
            pauseMs = 320;
            baseLead = 4200;
            minLead = 3200;
            maxLead = 8600;
            margin = 820;
            preDisp = 220;
            holdAfter = 620;
        } else if (LOCAL_MODEL_STREAMING_SENSEVOICE.equals(model)) {
            streaming = true;
            minMs = Math.max(450, streamWin - 200);
            softMs = streamWin;
            maxMs = streamWin + 250;
            pauseMs = 220;
            baseLead = streamWin + 1150;
            minLead = 1500;
            maxLead = 4800;
            margin = 420;
            preDisp = 140;
            holdAfter = 460;
        } else if (LOCAL_MODEL_TINYASR.equals(model)) {
            if (TinyAsrLocalRecognizer.DECODE_FAST.equals(tinyMode)) {
                minMs = 700; softMs = 1200; maxMs = 2000; pauseMs = 260;
                baseLead = 2400; minLead = 1900; maxLead = 5400; margin = 480;
                preDisp = 160; holdAfter = 500;
            } else if (TinyAsrLocalRecognizer.DECODE_BALANCED.equals(tinyMode)) {
                minMs = 800; softMs = 1350; maxMs = 2300; pauseMs = 290;
                baseLead = 2900; minLead = 2300; maxLead = 6200; margin = 560;
                preDisp = 180; holdAfter = 540;
            } else {
                minMs = 900; softMs = 1500; maxMs = 2600; pauseMs = 310;
                baseLead = 3400; minLead = 2600; maxLead = 6800; margin = 640;
                preDisp = 200; holdAfter = 560;
            }
        } else if (LOCAL_MODEL_OPENASR.equals(model)) {
            if (OpenAsrLocalRecognizer.QUANT_Q4_K.equals(oasrQuant)) {
                minMs = 750; softMs = 1250; maxMs = 2150; pauseMs = 280;
                baseLead = 2600; minLead = 2000; maxLead = 5800; margin = 520;
                preDisp = 170; holdAfter = 520;
            } else if (OpenAsrLocalRecognizer.QUANT_FP16.equals(oasrQuant)) {
                minMs = 1100; softMs = 2100; maxMs = 3600; pauseMs = 340;
                baseLead = 4400; minLead = 3400; maxLead = 8800; margin = 780;
                preDisp = 220; holdAfter = 620;
            } else {
                minMs = 850; softMs = 1450; maxMs = 2500; pauseMs = 300;
                baseLead = 3200; minLead = 2500; maxLead = 6800; margin = 620;
                preDisp = 190; holdAfter = 560;
            }
        } else {
            // SenseVoice Official & Anime-JA (Sherpa-ONNX)
            boolean isFp32 = SherpaLocalRecognizer.PRECISION_FP32.equals(svPrec);
            if (isFp32) {
                minMs = 1250; softMs = 2500; maxMs = 4200; pauseMs = 360;
                baseLead = 5000; minLead = 3900; maxLead = 9600; margin = 900;
                preDisp = 240; holdAfter = 650;
            } else {
                minMs = 800; softMs = 1350; maxMs = 2400; pauseMs = 300;
                baseLead = 3200; minLead = 2500; maxLead = 6800; margin = 640;
                preDisp = 200; holdAfter = 560;
            }
        }

        if (heavyRtf && !streaming) {
            minMs = Math.max(minMs, 1150);
            softMs = Math.max(softMs, 2200);
            maxMs = Math.max(maxMs, 3800);
            pauseMs = Math.max(pauseMs, 350);
            baseLead = Math.max(baseLead, 4600);
            minLead = Math.max(minLead, 3500);
            maxLead = Math.max(maxLead, 9600);
            margin += 280;
        }

        if (SYNC_STRATEGY_LOW_LATENCY.equals(strat)) {
            if (!streaming) {
                minMs = Math.max(600, Math.round(minMs * 0.80f));
                softMs = Math.max(minMs + 300, Math.round(softMs * 0.78f));
                maxMs = Math.max(softMs + 400, Math.round(maxMs * 0.78f));
            }
            pauseMs = Math.max(200, Math.round(pauseMs * 0.82f));
            margin = Math.max(320, margin - 220);
            baseLead = Math.max(1500, Math.round(baseLead * 0.82f));
            minLead = Math.max(1400, Math.round(minLead * 0.82f));
            preDisp = Math.max(110, preDisp - 50);
        } else if (SYNC_STRATEGY_HIGH_ACCURACY.equals(strat)) {
            if (!streaming) {
                minMs = Math.round(minMs * 1.18f);
                softMs = Math.round(softMs * 1.22f);
                maxMs = Math.min(4800, Math.round(maxMs * 1.25f));
            }
            pauseMs = Math.min(450, pauseMs + 60);
            margin += 360;
            baseLead = Math.min(9600, baseLead + 700);
            maxLead = Math.min(10500, maxLead + 1000);
            preDisp += 40;
            holdAfter += 120;
        }

        return new SyncProfile(
                minMs, softMs, maxMs, pauseMs, baseLead, minLead, maxLead, margin, preDisp, holdAfter, streaming
        );
    }

    /**
     * Merges overlapping sliding-window streaming transcript text by finding the longest matching
     * suffix-prefix boundary (up to 12 characters) so overlapping left-context frames never repeat words.
     */
    public static String stitchStreamingOverlap(String prevCommitted, String nextWindowText) {
        if (nextWindowText == null) return "";
        String next = nextWindowText.trim();
        if (next.isEmpty()) return "";
        if (prevCommitted == null || prevCommitted.trim().isEmpty()) return next;
        String prev = prevCommitted.trim();
        if (prev.equals(next) || prev.endsWith(next)) return "";
        int maxOverlap = Math.min(14, Math.min(prev.length(), next.length()));
        for (int len = maxOverlap; len >= 2; len--) {
            String suffix = prev.substring(prev.length() - len);
            if (next.startsWith(suffix)) {
                return next.substring(len).trim();
            }
        }
        // Tolerate 1-char jitter at boundary inside the first 3 chars of next
        if (prev.length() >= 4 && next.length() >= 5) {
            String prevTail = prev.substring(prev.length() - Math.min(8, prev.length()));
            for (int shift = 1; shift <= 2; shift++) {
                String probe = next.substring(shift, Math.min(next.length(), shift + 4));
                int idx = prevTail.indexOf(probe);
                if (idx >= 0) {
                    int cut = shift + (prevTail.length() - idx);
                    if (cut < next.length()) {
                        return next.substring(cut).trim();
                    }
                    return "";
                }
            }
        }
        return next;
    }

    private boolean isAnyLocalModelReady() {
        boolean sherpaLibReady = SherpaLocalRecognizer.isLibraryAvailable();
        boolean sherpaOfficialReady = sherpaLibReady && SherpaLocalRecognizer.isModelDownloaded(appContext);
        boolean sherpaAnimeReady = sherpaLibReady && SherpaLocalRecognizer.isAnyVariantModelDownloaded(appContext, SherpaLocalRecognizer.VARIANT_ANIME_JA);
        boolean tinyReady = TinyAsrLocalRecognizer.isModelDownloaded(appContext) && TinyAsrLocalRecognizer.isLibraryAvailable(appContext);
        boolean openAsrReady = OpenAsrLocalRecognizer.isAnyModelDownloaded(appContext) && OpenAsrLocalRecognizer.isLibraryAvailable(appContext);

        if (LOCAL_MODEL_TINYASR.equals(localModel)) {
            return tinyReady || sherpaOfficialReady;
        }
        if (LOCAL_MODEL_OPENASR.equals(localModel)) {
            return openAsrReady || sherpaOfficialReady;
        }
        if (LOCAL_MODEL_SENSEVOICE_ANIME.equals(localModel)) {
            return sherpaAnimeReady || sherpaOfficialReady;
        }
        if (LOCAL_MODEL_STREAMING_SENSEVOICE.equals(localModel)) {
            return sherpaOfficialReady || sherpaAnimeReady;
        }
        return sherpaOfficialReady || sherpaAnimeReady;
    }

    private boolean isOnDeviceSpeechAvailableSafe() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false;
        try {
            return SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext);
        } catch (Throwable t) {
            CrashLogManager.recordThrowable(appContext, "subtitle_engine", "warn", "isOnDeviceRecognitionAvailable", t, Thread.currentThread().getName());
            return false;
        }
    }

    private boolean isSpeechAvailableSafe() {
        try {
            return SpeechRecognizer.isRecognitionAvailable(appContext);
        } catch (Throwable t) {
            CrashLogManager.recordThrowable(appContext, "subtitle_engine", "warn", "isRecognitionAvailable", t, Thread.currentThread().getName());
            return false;
        }
    }

    private String resolveTargetEngine() {
        boolean isApi33Plus = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU;
        boolean localModelReady = isAnyLocalModelReady();
        boolean cloudReady = isCloudReady();
        boolean sysOnDeviceReady = isApi33Plus && !onDeviceFallbackUsed && isOnDeviceSpeechAvailableSafe();
        boolean sysAnyReady = isApi33Plus && isSpeechAvailableSafe();

        if (PREF_CLOUD.equals(enginePreference)) {
            return ENGINE_CLOUD;
        }

        if (PREF_LOCAL.equals(enginePreference)) {
            if (localModelReady) return ENGINE_SHERPA_LOCAL;
            if (sysOnDeviceReady) return ENGINE_SYSTEM_LOCAL;
            return ENGINE_SHERPA_LOCAL;
        }

        // PREF_AUTO: automatic OS-version-aware engine selection
        if (isApi33Plus) {
            if (localModelReady) return ENGINE_SHERPA_LOCAL;
            if (sysOnDeviceReady) return ENGINE_SYSTEM_LOCAL;
            if (cloudReady) return ENGINE_CLOUD;
            if (sysAnyReady) return ENGINE_SYSTEM_LOCAL;
            return ENGINE_SHERPA_LOCAL;
        } else {
            // Android 11 / 12 (API 30-32): never rely on API 33 EXTRA_AUDIO_SOURCE!
            if (localModelReady) return ENGINE_SHERPA_LOCAL;
            if (cloudReady) return ENGINE_CLOUD;
            return ENGINE_SHERPA_LOCAL;
        }
    }

    private void startRecognitionSession() {
        if (!enabled || released) return;
        try {
            stopRecognitionSession(false);

            String target = resolveTargetEngine();
            if (ENGINE_SYSTEM_LOCAL.equals(target)) {
                startSystemSpeechSession();
            } else if (ENGINE_CLOUD.equals(target)) {
                startCloudChunkSession();
            } else {
                startSherpaLocalSession();
            }
        } catch (Throwable t) {
            CrashLogManager.recordThrowable(appContext, "subtitle_engine", "error", "startRecognitionSession", t, Thread.currentThread().getName());
            activeEngineId = ENGINE_NONE;
            currentStatus = "字幕引擎启动失败：" + (t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName());
            dispatchUpdate(lastJaText, lastZhText, true, currentStatus, currentEngineLabel);
        }
    }

    private String osPrefix() {
        return "Android " + Build.VERSION.RELEASE;
    }

    private void startSherpaLocalSession() {
        activeEngineId = ENGINE_SHERPA_LOCAL;
        final String selectedModel = normalizeLocalModel(localModel);
        final String requestedPrecision = SherpaLocalRecognizer.normalizePrecision(senseVoicePrecision);
        final String requestedDecodeMode = TinyAsrLocalRecognizer.normalizeDecodeMode(tinyAsrDecodeMode);
        final String requestedOpenAsrQuant = OpenAsrLocalRecognizer.normalizeQuant(openAsrQuant);
        final String reqLang = SherpaLocalRecognizer.normalizeLanguage(asrLanguage);
        final boolean reqItn = asrUseItn;
        final int reqThreads = Math.max(0, Math.min(6, asrThreads));

        final boolean tinyModelReady = TinyAsrLocalRecognizer.isModelDownloaded(appContext);
        final boolean tinyLibReady = tinyModelReady
                ? TinyAsrLocalRecognizer.isLibraryAvailable(appContext)
                : TinyAsrLocalRecognizer.isLibraryPackaged(appContext);
        final boolean openAsrModelReady = OpenAsrLocalRecognizer.isAnyModelDownloaded(appContext);
        final boolean openAsrLibReady = openAsrModelReady
                ? OpenAsrLocalRecognizer.isLibraryAvailable(appContext)
                : OpenAsrLocalRecognizer.isLibraryPackaged(appContext);
        final boolean sherpaLibReady = SherpaLocalRecognizer.isLibraryAvailable();
        final boolean sherpaOfficialReady = sherpaLibReady && SherpaLocalRecognizer.isModelDownloaded(appContext);
        final boolean sherpaAnimeReady = sherpaLibReady && SherpaLocalRecognizer.isAnyVariantModelDownloaded(appContext, SherpaLocalRecognizer.VARIANT_ANIME_JA);
        final boolean sherpaAnyReady = sherpaOfficialReady || sherpaAnimeReady;

        final boolean wantsTiny = LOCAL_MODEL_TINYASR.equals(selectedModel);
        final boolean wantsOpenAsr = LOCAL_MODEL_OPENASR.equals(selectedModel);
        final boolean wantsAnime = LOCAL_MODEL_SENSEVOICE_ANIME.equals(selectedModel);
        final boolean wantsStreaming = LOCAL_MODEL_STREAMING_SENSEVOICE.equals(selectedModel);

        final boolean useTiny = wantsTiny && tinyLibReady && tinyModelReady;
        final boolean useOpenAsr = wantsOpenAsr && openAsrLibReady && openAsrModelReady;

        if (wantsTiny && !useTiny && !sherpaAnyReady) {
            currentEngineLabel = "TinyASR INT4 · " + TinyAsrLocalRecognizer.getDecodeModeLabel(requestedDecodeMode);
            if (!tinyLibReady) {
                currentStatus = "当前安装包未打包 TinyASR 原生库 (libtinyasr_jni.so)，可切换 SenseVoice 或云端";
            } else if (TinyAsrLocalRecognizer.isDownloading()) {
                int pct = TinyAsrLocalRecognizer.getDownloadProgress();
                String dlMsg = TinyAsrLocalRecognizer.getDownloadStatus();
                currentStatus = !dlMsg.isEmpty() ? dlMsg : ("下载 TinyASR 模型中 " + pct + "%");
            } else {
                currentStatus = "尚未下载 TinyASR 日语模型 (~39MB INT4)，请点击下方「下载模型」";
            }
            dispatchUpdate("", "", true, currentStatus, currentEngineLabel);
            return;
        }

        if (wantsOpenAsr && !useOpenAsr && !sherpaAnyReady) {
            String qLabel = OpenAsrLocalRecognizer.getQuantLabel(requestedOpenAsrQuant);
            currentEngineLabel = "OpenASR " + qLabel;
            if (!openAsrLibReady) {
                currentStatus = "当前安装包未内置 OpenASR 原生库 (仅支持 arm64-v8a)，可切换 SenseVoice 或云端";
            } else if (OpenAsrLocalRecognizer.isDownloading()) {
                int pct = OpenAsrLocalRecognizer.getDownloadProgress();
                String dlMsg = OpenAsrLocalRecognizer.getDownloadStatus();
                currentStatus = !dlMsg.isEmpty() ? dlMsg : ("下载 OpenASR 模型中 " + pct + "%");
            } else {
                currentStatus = "尚未下载 OpenASR " + qLabel + " 模型包，请点击下方「下载」";
            }
            dispatchUpdate("", "", true, currentStatus, currentEngineLabel);
            return;
        }

        if (!useTiny && !useOpenAsr) {
            if (!sherpaLibReady) {
                currentEngineLabel = "本地原版 SenseVoice";
                currentStatus = "当前安装包未内置 Sherpa-ONNX 离线库，请更新 APK 或切换「云端」引擎";
                dispatchUpdate("", "", true, currentStatus, currentEngineLabel);
                return;
            }
            if (!sherpaAnyReady) {
                boolean isFp32 = SherpaLocalRecognizer.PRECISION_FP32.equals(requestedPrecision);
                if (wantsAnime) {
                    currentEngineLabel = "Anime-JA " + (isFp32 ? "FP32" : "INT8");
                } else if (wantsStreaming) {
                    currentEngineLabel = "流式 SenseVoice " + (isFp32 ? "FP32" : "INT8");
                } else {
                    currentEngineLabel = isFp32 ? "本地 SenseVoice FP32" : "本地 SenseVoice INT8";
                }
                if (SherpaLocalRecognizer.isDownloading()) {
                    int pct = SherpaLocalRecognizer.getDownloadProgress();
                    String dlMsg = SherpaLocalRecognizer.getDownloadStatus();
                    currentStatus = !dlMsg.isEmpty() ? dlMsg : ("下载离线日语模型中 " + pct + "%");
                } else {
                    currentStatus = wantsAnime
                            ? "尚未下载 SenseVoice Anime-JA 模型，可在下方配置 Release/链接下载或先下载原版 INT8"
                            : (isFp32
                            ? "本地离线需下载 SenseVoice FP32 (~894MB) 或 INT8 (~228MB)，点下方即可下载"
                            : "本地离线需下载原版日语模型 (~228MB，与云端同源)，点下方「下载离线模型」即可");
                }
                dispatchUpdate("", "", true, currentStatus, currentEngineLabel);
                return;
            }
        }

        final boolean fellBackFromTiny = wantsTiny && !useTiny;
        final boolean fellBackFromOpenAsr = wantsOpenAsr && !useOpenAsr;
        final String sherpaVariant;
        if (wantsAnime) {
            sherpaVariant = sherpaAnimeReady ? SherpaLocalRecognizer.VARIANT_ANIME_JA : SherpaLocalRecognizer.VARIANT_OFFICIAL;
        } else if (wantsStreaming) {
            sherpaVariant = sherpaOfficialReady ? SherpaLocalRecognizer.VARIANT_OFFICIAL : SherpaLocalRecognizer.VARIANT_ANIME_JA;
        } else {
            sherpaVariant = sherpaOfficialReady ? SherpaLocalRecognizer.VARIANT_OFFICIAL : SherpaLocalRecognizer.VARIANT_ANIME_JA;
        }
        final boolean fellBackFromAnime = wantsAnime && !SherpaLocalRecognizer.VARIANT_ANIME_JA.equals(sherpaVariant);

        if (useTiny) {
            currentEngineLabel = "TinyASR INT4 · " + TinyAsrLocalRecognizer.getDecodeModeLabel(requestedDecodeMode);
        } else if (useOpenAsr) {
            currentEngineLabel = "OpenASR " + OpenAsrLocalRecognizer.getQuantLabel(requestedOpenAsrQuant);
        } else {
            boolean willUseFp32 = SherpaLocalRecognizer.isModelDownloaded(appContext, requestedPrecision, sherpaVariant)
                    ? SherpaLocalRecognizer.PRECISION_FP32.equals(requestedPrecision)
                    : SherpaLocalRecognizer.isModelDownloaded(appContext, SherpaLocalRecognizer.PRECISION_FP32, sherpaVariant);
            String precTag = willUseFp32 ? "FP32" : "INT8";
            if (wantsStreaming) {
                currentEngineLabel = "流式 SenseVoice " + precTag;
            } else if (SherpaLocalRecognizer.VARIANT_ANIME_JA.equals(sherpaVariant)) {
                currentEngineLabel = "Anime-JA " + precTag;
            } else {
                currentEngineLabel = "本地 SenseVoice " + precTag;
            }
        }

        SyncProfile initProfile = getActiveSyncProfile();
        targetLeadMs = initProfile.baseLeadMs;
        lastStreamingCommittedText = "";

        final long gen = ++sessionGeneration;
        chunkGen.incrementAndGet();
        speechChunkQueue.clear();
        if (useTiny) {
            currentStatus = tinyAsrRecognizer.isInitialized() ? "TinyASR 离线监听中..." : "正在加载 TinyASR 日语模型...";
        } else if (useOpenAsr) {
            currentStatus = openAsrRecognizer.isInitialized() ? "OpenASR 离线监听中..." : "正在加载 OpenASR 模型包...";
        } else if (fellBackFromTiny) {
            currentStatus = !tinyLibReady
                    ? "未打包 TinyASR 原生库，已自动切换 SenseVoice..."
                    : "未下载 TinyASR 模型，已自动切换 SenseVoice...";
        } else if (fellBackFromOpenAsr) {
            currentStatus = !openAsrLibReady
                    ? "当前设备未内置 OpenASR 原生库，已自动切换 SenseVoice..."
                    : "未下载 OpenASR 模型包，已自动切换 SenseVoice...";
        } else if (fellBackFromAnime) {
            currentStatus = "Anime-JA 尚未下载，已自动启用原版 SenseVoice + 抗BGM 策略...";
        } else {
            currentStatus = sherpaRecognizer.isInitialized()
                    ? (wantsStreaming ? "流式 SenseVoice 低延迟监听中..." : "本地离线监听日语中...")
                    : "正在加载离线日语模型...";
        }
        dispatchUpdate(lastJaText, lastZhText, false, currentStatus, currentEngineLabel);

        startVadCollectorThread(gen);

        Thread worker = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    try {
                        Process.setThreadPriority(Process.THREAD_PRIORITY_MORE_FAVORABLE);
                    } catch (Throwable ignored) {
                    }

                    if (useTiny) {
                        heavyLocalMode = false;
                        if (!tinyAsrRecognizer.initIfReady(appContext, requestedDecodeMode)) {
                            if (gen == sessionGeneration && enabled && !released) {
                                String err = tinyAsrRecognizer.getLastInitError();
                                currentStatus = "TinyASR 模型加载失败：" + (err.isEmpty() ? "未知错误" : err);
                                dispatchUpdate(lastJaText, lastZhText, true, currentStatus, currentEngineLabel);
                            }
                            return;
                        }
                        if (gen == sessionGeneration && enabled && !released) {
                            String arch = tinyAsrRecognizer.getActiveArch();
                            int th = tinyAsrRecognizer.getActiveThreads();
                            String hwTag = (!arch.isEmpty() && th > 0) ? (" · " + arch + "×" + th) : "";
                            currentStatus = "TinyASR 离线监听中（" + TinyAsrLocalRecognizer.getDecodeModeLabel(requestedDecodeMode) + hwTag + "）";
                            dispatchUpdate(lastJaText, lastZhText, false, currentStatus, currentEngineLabel);
                        }
                    } else if (useOpenAsr) {
                        boolean isFp16 = OpenAsrLocalRecognizer.QUANT_FP16.equals(requestedOpenAsrQuant)
                                && OpenAsrLocalRecognizer.isModelDownloaded(appContext, OpenAsrLocalRecognizer.QUANT_FP16);
                        heavyLocalMode = isFp16;
                        if (!openAsrRecognizer.initIfReady(appContext, requestedOpenAsrQuant, reqLang, reqThreads)) {
                            if (gen == sessionGeneration && enabled && !released) {
                                String err = openAsrRecognizer.getLastInitError();
                                currentStatus = "OpenASR 加载失败：" + (err.isEmpty() ? "未知错误" : err);
                                dispatchUpdate(lastJaText, lastZhText, true, currentStatus, currentEngineLabel);
                            }
                            return;
                        }
                        String qAct = openAsrRecognizer.getInitializedQuant();
                        heavyLocalMode = OpenAsrLocalRecognizer.QUANT_FP16.equals(qAct);
                        String qLabel = OpenAsrLocalRecognizer.getQuantLabel(qAct);
                        currentEngineLabel = "OpenASR " + qLabel;
                        if (gen == sessionGeneration && enabled && !released) {
                            String arch = openAsrRecognizer.getActiveArch();
                            int th = openAsrRecognizer.getActiveThreads();
                            String hwTag = (!arch.isEmpty() && th > 0) ? (" · " + arch + "×" + th) : "";
                            currentStatus = "OpenASR 离线监听中（" + qLabel + hwTag + "）";
                            dispatchUpdate(lastJaText, lastZhText, false, currentStatus, currentEngineLabel);
                        }
                    } else {
                        boolean requestedFp32 = SherpaLocalRecognizer.PRECISION_FP32.equals(requestedPrecision)
                                && SherpaLocalRecognizer.isModelDownloaded(appContext, SherpaLocalRecognizer.PRECISION_FP32, sherpaVariant);
                        heavyLocalMode = requestedFp32;
                        if (!sherpaRecognizer.initIfReady(appContext, requestedPrecision, sherpaVariant, reqLang, reqItn, reqThreads, "auto")) {
                            if (gen == sessionGeneration && enabled && !released) {
                                String err = sherpaRecognizer.getLastInitError();
                                currentStatus = "本地离线模型加载失败：" + (err.isEmpty() ? "未知错误" : err);
                                dispatchUpdate(lastJaText, lastZhText, true, currentStatus, currentEngineLabel);
                            }
                            return;
                        }
                        String activePrec = sherpaRecognizer.getInitializedPrecision();
                        String activeVar = sherpaRecognizer.getInitializedVariant();
                        final boolean isFp32 = SherpaLocalRecognizer.PRECISION_FP32.equals(activePrec);
                        heavyLocalMode = isFp32 && !wantsStreaming;
                        String provTag = sherpaRecognizer.getActiveProvider().toUpperCase(Locale.US)
                                + "×" + sherpaRecognizer.getActiveThreads();
                        boolean lowRamWarn = isFp32 && SherpaLocalRecognizer.isLowRamForFp32(appContext);
                        String precTag = isFp32 ? "FP32" : "INT8";
                        if (wantsStreaming) {
                            currentEngineLabel = "流式 SenseVoice " + precTag;
                        } else if (SherpaLocalRecognizer.VARIANT_ANIME_JA.equals(activeVar)) {
                            currentEngineLabel = "Anime-JA " + precTag;
                        } else {
                            currentEngineLabel = "本地 SenseVoice " + precTag;
                        }
                        if (gen == sessionGeneration && enabled && !released) {
                            if (fellBackFromTiny) {
                                currentStatus = "TinyASR 未启用，正使用 SenseVoice " + precTag + " · " + provTag;
                            } else if (fellBackFromOpenAsr) {
                                currentStatus = "OpenASR 未启用，正使用 SenseVoice " + precTag + " · " + provTag;
                            } else if (fellBackFromAnime) {
                                currentStatus = "Anime-JA 未下载，已启用原版 " + precTag + " + 抗BGM (" + provTag + ")";
                            } else if (lowRamWarn) {
                                currentStatus = "FP32 已启动 (" + provTag + ")，当前可用内存偏紧，若卡顿建议切 INT8";
                            } else if (wantsStreaming) {
                                currentStatus = "流式低延迟监听中（" + streamingChunkMs + "ms 窗口 · " + provTag + "）";
                            } else {
                                currentStatus = (SherpaLocalRecognizer.VARIANT_ANIME_JA.equals(activeVar) ? "Anime-JA " : "本地离线")
                                        + "监听中（" + precTag + " · " + provTag + "）";
                            }
                            dispatchUpdate(lastJaText, lastZhText, false, currentStatus, currentEngineLabel);
                        }
                    }

                    while (enabled && !released && gen == sessionGeneration) {
                        SpeechChunk chunk = takeNextSpeechChunk(gen);
                        if (chunk == null || gen != sessionGeneration || !enabled || released) continue;
                        long livePos = latestMainPlayPosMs;
                        if (lookAheadActive && livePos >= 0L && chunk.endMediaMs >= 0L && chunk.endMediaMs < livePos - 450L) {
                            continue;
                        }
                        int activeChunkGen = chunkGen.get();
                        long reqStartMs = System.currentTimeMillis();
                        String ja;
                        float liveRtf;
                        if (useTiny) {
                            ja = tinyAsrRecognizer.transcribe16kPcm16(chunk.pcm);
                            liveRtf = tinyAsrRecognizer.getAvgRtf();
                            heavyLocalMode = liveRtf > 0.58f;
                        } else if (useOpenAsr) {
                            ja = openAsrRecognizer.transcribe16kPcm16(chunk.pcm, reqItn);
                            liveRtf = openAsrRecognizer.getAvgRtf();
                            heavyLocalMode = OpenAsrLocalRecognizer.QUANT_FP16.equals(openAsrRecognizer.getInitializedQuant()) || liveRtf > 0.58f;
                        } else {
                            ja = sherpaRecognizer.transcribe16kPcm16(chunk.pcm);
                            liveRtf = sherpaRecognizer.getAvgRtf();
                            boolean isFp32Now = SherpaLocalRecognizer.PRECISION_FP32.equals(sherpaRecognizer.getInitializedPrecision());
                            heavyLocalMode = !wantsStreaming && (isFp32Now || liveRtf > 0.55f);
                        }
                        int asrElapsedMs = (int) Math.max(20L, Math.min(10000L, System.currentTimeMillis() - reqStartMs));
                        measuredAsrMs = measuredAsrMs > 0
                                ? Math.round(measuredAsrMs * 0.65f + asrElapsedMs * 0.35f)
                                : asrElapsedMs;
                        measuredRtf = liveRtf;

                        if (gen != sessionGeneration || !enabled || released || activeChunkGen != chunkGen.get()) {
                            continue;
                        }
                        if (ja != null && !ja.isEmpty()) {
                            if (wantsStreaming && !useTiny && !useOpenAsr) {
                                String stitched = stitchStreamingOverlap(lastStreamingCommittedText, ja);
                                if (stitched.isEmpty()) {
                                    continue;
                                }
                                lastStreamingCommittedText = ja;
                                ja = stitched;
                            }
                            processRecognizedChunk(chunk, ja, "", reqStartMs, currentEngineLabel);
                        }
                    }
                } catch (Throwable t) {
                    CrashLogManager.recordThrowable(appContext, "subtitle_engine", "error", "localAsrWorker", t, Thread.currentThread().getName());
                    if (gen == sessionGeneration && enabled && !released) {
                        boolean isOom = t instanceof OutOfMemoryError;
                        currentStatus = isOom
                                ? "内存不足无法加载当前离线模型，建议切换 TinyASR / INT8 或云端"
                                : ("本地离线识别异常：" + (t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName()));
                        dispatchUpdate(lastJaText, lastZhText, true, currentStatus, currentEngineLabel);
                    }
                }
            }
        }, useTiny ? "sf-subtitle-tinyasr-worker" : (useOpenAsr ? "sf-subtitle-openasr-worker" : "sf-subtitle-sherpa-worker"));
        worker.setDaemon(true);
        worker.setPriority(Thread.NORM_PRIORITY);
        chunkWorkerThread = worker;
        worker.start();
    }

    private void startCloudChunkSession() {
        activeEngineId = ENGINE_CLOUD;
        final boolean autoMode = PREF_AUTO.equals(enginePreference);
        final boolean useFreeCloud = CLOUD_PROVIDER_FREE.equals(cloudProvider);

        if (!useFreeCloud && !hasCloudEndpoint()) {
            currentEngineLabel = autoMode ? ("自建云端 · " + osPrefix()) : "自建云端日语";
            currentStatus = "未配置自建后端地址，点下方「云端设置」可一键切回免费公益云端或填入后端地址";
            dispatchUpdate("", "", true, currentStatus, currentEngineLabel);
            return;
        }

        if (useFreeCloud) {
            currentEngineLabel = autoMode ? ("免费云端 · " + osPrefix()) : FREE_CLOUD_LABELS[0];
            currentStatus = "免费云端监听日语中（零配置·低发热）...";
        } else {
            currentEngineLabel = autoMode ? ("自建云端 · " + osPrefix()) : "自建云端日语";
            currentStatus = "自建云端监听日语中...";
        }

        final long gen = ++sessionGeneration;
        chunkGen.incrementAndGet();
        speechChunkQueue.clear();
        dispatchUpdate(lastJaText, lastZhText, false, currentStatus, currentEngineLabel);

        startVadCollectorThread(gen);

        final String endpoint = cloudEndpoint;
        int workerCount = 2;
        Thread[] workers = new Thread[workerCount];
        for (int w = 0; w < workerCount; w++) {
            final int workerIdx = w;
            Thread worker = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        while (enabled && !released && gen == sessionGeneration) {
                            SpeechChunk chunk = takeNextSpeechChunk(gen);
                            if (chunk == null || gen != sessionGeneration || !enabled || released) continue;
                            int activeChunkGen = chunkGen.get();
                            long reqStartMs = System.currentTimeMillis();
                            CloudResult res = useFreeCloud
                                    ? transcribeViaFreeCloudCascade(chunk.pcm)
                                    : postCloudTranscribe(endpoint, chunk.pcm, lastJaText);
                            if (gen != sessionGeneration || !enabled || released || activeChunkGen != chunkGen.get()) {
                                continue;
                            }
                            if (res == null) {
                                currentStatus = useFreeCloud
                                        ? "免费云端通道暂忙，正在自动重试（也可点「本地」下载离线模型）"
                                        : "自建云端字幕接口暂不可达，请检查后端地址或一键切回免费云端";
                                dispatchUpdate(lastJaText, lastZhText, false, currentStatus, currentEngineLabel);
                                sleepQuietly(useFreeCloud ? 2200L : 1600L);
                                continue;
                            }
                            if (res.error != null && !res.error.isEmpty()) {
                                currentStatus = res.error;
                                dispatchUpdate(lastJaText, lastZhText, false, currentStatus, currentEngineLabel);
                                sleepQuietly(2400L);
                                continue;
                            }
                            if (res.tierLabel != null && !res.tierLabel.isEmpty()) {
                                currentEngineLabel = res.tierLabel;
                            }
                            if (!res.ja.isEmpty() || !res.zh.isEmpty()) {
                                processRecognizedChunk(chunk, res.ja, res.zh, reqStartMs, currentEngineLabel);
                            }
                        }
                    } catch (Throwable t) {
                        CrashLogManager.recordThrowable(appContext, "subtitle_engine", "error", "cloudWorker", t, Thread.currentThread().getName());
                        if (gen == sessionGeneration && enabled && !released) {
                            currentStatus = "云端字幕识别异常：" + (t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName());
                            dispatchUpdate(lastJaText, lastZhText, true, currentStatus, currentEngineLabel);
                        }
                    }
                }
            }, "sf-subtitle-cloud-worker-" + workerIdx);
            worker.setDaemon(true);
            worker.setPriority(Thread.NORM_PRIORITY - 1);
            workers[w] = worker;
            worker.start();
        }
        cloudWorkerThreads = workers;
        chunkWorkerThread = workers[0];
    }

    private void processRecognizedChunk(
            SpeechChunk chunk,
            String ja,
            String zh,
            long reqStartMs,
            String engineLabel
    ) {
        String cleanJa = asrUseItn
                ? SherpaLocalRecognizer.cleanKeepPunctuation(ja)
                : SherpaLocalRecognizer.stripSubtitlePunctuation(ja);
        String cleanZh = asrUseItn
                ? SherpaLocalRecognizer.cleanKeepPunctuation(zh)
                : SherpaLocalRecognizer.stripSubtitlePunctuation(zh);
        if (cleanJa.isEmpty() && cleanZh.isEmpty()) return;

        int chunkDurMs = Math.max(450, (int) (((long) chunk.pcm.length * 1000L) / BYTES_PER_SEC));

        if (lookAheadActive && chunk.startMediaMs >= 0L) {
            boolean needsAsyncTranslate = false;
            if (cleanZh.isEmpty() && !cleanJa.isEmpty()) {
                String cached = translationCache.get(cleanJa);
                if (cached != null) {
                    cleanZh = cached;
                } else {
                    needsAsyncTranslate = true;
                }
            } else if (!cleanJa.isEmpty() && !cleanZh.isEmpty()) {
                translationCache.put(cleanJa, cleanZh);
            }

            long startMs = chunk.startMediaMs;
            long endMs = Math.max(startMs + 500L, chunk.endMediaMs > startMs ? chunk.endMediaMs : (startMs + chunkDurMs));
            final SubtitleCue cue = new SubtitleCue(startMs, endMs, cleanJa, cleanZh, chunk.energyCurve, engineLabel);
            enqueueSubtitleCue(cue);
            currentStatus = "";
            if (!cleanJa.isEmpty()) lastJaText = cleanJa;
            if (!cleanZh.isEmpty()) lastZhText = cleanZh;

            if (needsAsyncTranslate) {
                // Non-blocking translation: ASR worker immediately starts the next speech chunk
                // while the 2-thread translation pool fills `cue.zh` well before the playhead arrives.
                ensureTranslateExecutor();
                final String jaToTranslate = cleanJa;
                final long startRef = reqStartMs;
                final int chunkDurRef = chunkDurMs;
                final int genSnap = chunkGen.get();
                ExecutorService exec = translateExecutor;
                if (exec != null && !exec.isShutdown()) {
                    exec.submit(new Runnable() {
                        @Override
                        public void run() {
                            if (!enabled || released || genSnap != chunkGen.get()) return;
                            long trStart = System.currentTimeMillis();
                            String translated = translateJaToZh(jaToTranslate);
                            int trElapsed = (int) Math.max(10L, Math.min(8000L, System.currentTimeMillis() - trStart));
                            measuredTranslateMs = measuredTranslateMs > 0
                                    ? Math.round(measuredTranslateMs * 0.65f + trElapsed * 0.35f)
                                    : trElapsed;
                            if (!enabled || released || genSnap != chunkGen.get()) return;
                            if (translated != null && !translated.isEmpty()) {
                                cue.zh = translated;
                                translationCache.put(jaToTranslate, translated);
                                lastZhText = translated;
                            }
                            recordLookAheadLatencyAndNotify(cue.startMs, cue.endMs, startRef, chunkDurRef);
                        }
                    });
                } else {
                    recordLookAheadLatencyAndNotify(startMs, endMs, reqStartMs, chunkDurMs);
                }
            } else {
                recordLookAheadLatencyAndNotify(startMs, endMs, reqStartMs, chunkDurMs);
            }
            return;
        }

        // Direct live / non-lookahead mode
        int directRttMs = (int) Math.max(180L, Math.min(12000L, System.currentTimeMillis() - reqStartMs));
        measuredLatencyMs = measuredLatencyMs > 0
                ? Math.round(measuredLatencyMs * 0.6f + directRttMs * 0.4f)
                : directRttMs;
        directCueStartWallMs = System.currentTimeMillis();
        directCueDurationMs = Math.max(950L, chunkDurMs);
        directCueEnergyCurve = chunk.energyCurve;

        currentStatus = "";
        if (!cleanJa.isEmpty()) lastJaText = cleanJa;
        if (!cleanZh.isEmpty()) {
            lastZhText = cleanZh;
            if (!cleanJa.isEmpty()) {
                translationCache.put(cleanJa, cleanZh);
            }
        }
        if (cleanZh.isEmpty() && !cleanJa.isEmpty()) {
            handleRecognizedJapanese(cleanJa, true);
        } else {
            dispatchUpdate(lastJaText, lastZhText, true, "", engineLabel);
        }
    }

    private void recordLookAheadLatencyAndNotify(long startMs, long endMs, long reqStartMs, int chunkDurMs) {
        int totalRttMs = (int) Math.max(150L, Math.min(12000L, System.currentTimeMillis() - reqStartMs));
        int prevLat = measuredLatencyMs;
        int nextLat = prevLat > 0 ? Math.round(prevLat * 0.6f + totalRttMs * 0.4f) : totalRttMs;
        measuredLatencyMs = nextLat;
        SyncProfile prof = getActiveSyncProfile();
        int nextLead = computeOptimalLeadMs(nextLat, chunkDurMs, targetLeadMs, prof);
        targetLeadMs = nextLead;

        SyncListener sl = syncListener;
        if (sl != null) {
            sl.onSyncCueReady(startMs, endMs, nextLat, nextLead);
        }
    }

    private void enqueueSubtitleCue(SubtitleCue cue) {
        synchronized (cueQueue) {
            int insertAt = cueQueue.size();
            for (int i = cueQueue.size() - 1; i >= 0; i--) {
                if (cueQueue.get(i).startMs <= cue.startMs) {
                    insertAt = i + 1;
                    break;
                }
                insertAt = i;
            }
            cueQueue.add(insertAt, cue);
            while (cueQueue.size() > 48) {
                cueQueue.remove(0);
            }
        }
    }

    private static boolean isLikelySpeechChunk(ArrayList<Double> rmsList, double dynamicThreshold) {
        return isLikelySpeechChunk(rmsList, dynamicThreshold, 0.08);
    }

    private static boolean isLikelySpeechChunk(ArrayList<Double> rmsList, double dynamicThreshold, double minCvGate) {
        if (rmsList == null || rmsList.size() < 3) return false;
        int n = rmsList.size();
        int activeCount = 0;
        double sum = 0.0;
        double sumSq = 0.0;
        double maxRms = 0.0;
        double gate = Math.max(125.0, dynamicThreshold * 0.94);
        for (int i = 0; i < n; i++) {
            double r = Math.max(0.0, rmsList.get(i));
            sum += r;
            sumSq += r * r;
            if (r > maxRms) maxRms = r;
            if (r >= gate) activeCount++;
        }
        double mean = sum / n;
        if (mean < gate * 0.44 && maxRms < gate * 1.42) {
            return false;
        }
        // Require at least 24% active frames above dynamic speech threshold
        if (activeCount * 4 < n) {
            return false;
        }
        // Reject steady-state background hum / anime OST drone with flat syllabic modulation
        double variance = Math.max(0.0, (sumSq / n) - (mean * mean));
        double cv = Math.sqrt(variance) / Math.max(1.0, mean);
        if (mean > 210.0 && cv < minCvGate && n >= 12) {
            return false;
        }
        return true;
    }

    private void startVadCollectorThread(final long gen) {
        Thread collector = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                ByteArrayOutputStream preRoll = new ByteArrayOutputStream(PRE_ROLL_BYTES + 4096);
                ByteArrayOutputStream speechBuf = new ByteArrayOutputStream(HEAVY_MAX_SPEECH_BYTES + 8192);
                ArrayList<Double> speechRmsList = new ArrayList<>(192);
                double noiseFloorEma = 95.0;
                long lastVoiceAt = 0L;
                long speechStartAt = 0L;
                long softDipStartAt = 0L;
                long speechStartMediaMs = -1L;
                long speechEndMediaMs = -1L;
                int seenChunkGen = chunkGen.get();

                while (enabled && !released && gen == sessionGeneration) {
                    int curGen = chunkGen.get();
                    if (curGen != seenChunkGen) {
                        seenChunkGen = curGen;
                        preRoll.reset();
                        speechBuf.reset();
                        speechRmsList.clear();
                        lastVoiceAt = 0L;
                        speechStartAt = 0L;
                        softDipStartAt = 0L;
                        speechStartMediaMs = -1L;
                        speechEndMediaMs = -1L;
                    }
                    SyncProfile prof = getActiveSyncProfile();
                    int minSpeechBytes = Math.max(14400, (int) (((long) prof.minSpeechMs * BYTES_PER_SEC) / 1000L));
                    int softSplitBytes = Math.max(minSpeechBytes + 3200, (int) (((long) prof.softSplitMs * BYTES_PER_SEC) / 1000L));
                    int maxSpeechBytes = Math.max(softSplitBytes + 3200, (int) (((long) prof.maxSpeechMs * BYTES_PER_SEC) / 1000L));
                    long pauseFlushMs = prof.pauseFlushMs;
                    long maxWallMs = prof.maxSpeechMs + 280L;
                    boolean isStreamingWin = prof.streamingWindow && ENGINE_SHERPA_LOCAL.equals(activeEngineId);
                    int streamStepBytes = Math.max(19200, (int) (((long) streamingChunkMs * BYTES_PER_SEC) / 1000L));
                    int streamOverlapBytes = Math.max(6400, Math.min(streamStepBytes / 2, (int) (((long) streamingOverlapMs * BYTES_PER_SEC) / 1000L)));
                    // Keep overlap 2-byte aligned for 16-bit PCM
                    streamOverlapBytes &= ~1;

                    String effectiveVad = vadMode;
                    if (VAD_MODE_STANDARD.equals(effectiveVad)
                            && ENGINE_SHERPA_LOCAL.equals(activeEngineId)
                            && LOCAL_MODEL_SENSEVOICE_ANIME_JA.equals(localModel)) {
                        effectiveVad = VAD_MODE_ANIME_BGM;
                    }
                    double baseThresh;
                    double noiseMult;
                    double capThresh;
                    double alphaUp;
                    double cvGate;
                    if (VAD_MODE_ANIME_BGM.equals(effectiveVad)) {
                        baseThresh = 210.0;
                        noiseMult = 2.25;
                        capThresh = 640.0;
                        alphaUp = 0.045;
                        cvGate = 0.11;
                    } else if (VAD_MODE_SENSITIVE.equals(effectiveVad)) {
                        baseThresh = 135.0;
                        noiseMult = 1.65;
                        capThresh = 360.0;
                        alphaUp = 0.012;
                        cvGate = 0.06;
                    } else {
                        baseThresh = CHUNK_SPEECH_RMS;
                        noiseMult = 1.95;
                        capThresh = 480.0;
                        alphaUp = 0.015;
                        cvGate = 0.08;
                    }

                    PcmFrame frame;
                    try {
                        frame = pcmQueue.poll(55, TimeUnit.MILLISECONDS);
                    } catch (InterruptedException ignored) {
                        break;
                    }
                    long now = System.currentTimeMillis();
                    double dynamicVoiceThresh = Math.max(baseThresh, Math.min(capThresh, noiseFloorEma * noiseMult));
                    if (frame != null && frame.pcm != null && frame.pcm.length > 0) {
                        long frameDurMs = Math.max(1L, ((long) frame.pcm.length * 1000L) / BYTES_PER_SEC);
                        boolean isVoice = frame.rms >= dynamicVoiceThresh;
                        if (!isVoice && frame.rms > 10.0) {
                            double alpha = frame.rms < noiseFloorEma ? 0.08 : alphaUp;
                            noiseFloorEma = noiseFloorEma * (1.0 - alpha) + frame.rms * alpha;
                        } else if (isVoice && VAD_MODE_ANIME_BGM.equals(effectiveVad) && speechBuf.size() > maxSpeechBytes / 2) {
                            // Slowly lift noise floor during prolonged loud anime BGM so OST never locks VAD open
                            noiseFloorEma = noiseFloorEma * 0.992 + frame.rms * 0.008;
                        }
                        if (isVoice) {
                            if (speechBuf.size() == 0) {
                                byte[] pre = preRoll.toByteArray();
                                long preDurMs = 0L;
                                if (pre.length > 0) {
                                    int start = Math.max(0, pre.length - PRE_ROLL_BYTES);
                                    int preLen = pre.length - start;
                                    speechBuf.write(pre, start, preLen);
                                    preDurMs = ((long) preLen * 1000L) / BYTES_PER_SEC;
                                    int preBins = Math.max(1, Math.min(8, (int) (preDurMs / 35L)));
                                    for (int b = 0; b < preBins; b++) {
                                        speechRmsList.add(70.0);
                                    }
                                }
                                preRoll.reset();
                                speechStartAt = now;
                                softDipStartAt = 0L;
                                speechStartMediaMs = frame.mediaPosMs >= 0L
                                        ? Math.max(0L, frame.mediaPosMs - preDurMs)
                                        : -1L;
                            }
                            speechBuf.write(frame.pcm, 0, frame.pcm.length);
                            speechRmsList.add(frame.rms);
                            if (frame.mediaPosMs >= 0L) {
                                speechEndMediaMs = frame.mediaPosMs + frameDurMs;
                            }
                            lastVoiceAt = now;
                            if (frame.rms < Math.max(SOFT_DIP_RMS, dynamicVoiceThresh * 1.18)) {
                                if (softDipStartAt == 0L) softDipStartAt = now;
                            } else {
                                softDipStartAt = 0L;
                            }
                        } else if (speechBuf.size() > 0) {
                            if (softDipStartAt == 0L) softDipStartAt = now;
                            if (now - lastVoiceAt < pauseFlushMs) {
                                speechBuf.write(frame.pcm, 0, frame.pcm.length);
                                speechRmsList.add(frame.rms);
                                if (frame.mediaPosMs >= 0L) {
                                    speechEndMediaMs = frame.mediaPosMs + frameDurMs;
                                }
                            }
                        } else {
                            if (isStreamingWin && lastVoiceAt > 0L && (now - lastVoiceAt >= pauseFlushMs + 500L)) {
                                lastStreamingCommittedText = "";
                            }
                            preRoll.write(frame.pcm, 0, frame.pcm.length);
                            if (preRoll.size() > PRE_ROLL_BYTES * 2) {
                                byte[] all = preRoll.toByteArray();
                                preRoll.reset();
                                preRoll.write(all, all.length - PRE_ROLL_BYTES, PRE_ROLL_BYTES);
                            }
                        }
                    }

                    int buffered = speechBuf.size();
                    boolean enoughAndPaused = buffered >= minSpeechBytes
                            && lastVoiceAt > 0L
                            && (now - lastVoiceAt >= pauseFlushMs);
                    boolean softBreathSplit = !isStreamingWin
                            && buffered >= softSplitBytes
                            && softDipStartAt > 0L
                            && (now - softDipStartAt >= SOFT_DIP_FLUSH_MS);
                    boolean streamStepReady = isStreamingWin && buffered >= streamStepBytes;
                    boolean reachedMax = buffered >= maxSpeechBytes
                            || (speechStartAt > 0L && buffered >= minSpeechBytes && (now - speechStartAt >= maxWallMs));
                    boolean staleTail = buffered > 0
                            && buffered < minSpeechBytes
                            && lastVoiceAt > 0L
                            && (now - lastVoiceAt >= 1000L);

                    if (enoughAndPaused || softBreathSplit || streamStepReady || reachedMax) {
                        byte[] readyChunk = speechBuf.toByteArray();
                        boolean validSpeech = isLikelySpeechChunk(speechRmsList, dynamicVoiceThresh, cvGate);
                        if (validSpeech) {
                            long durMs = Math.max(450L, ((long) readyChunk.length * 1000L) / BYTES_PER_SEC);
                            long chunkStart = speechStartMediaMs;
                            long chunkEnd = (chunkStart >= 0L)
                                    ? (speechEndMediaMs > chunkStart + 300L ? speechEndMediaMs : (chunkStart + durMs))
                                    : -1L;
                            float[] curve = buildNormalizedEnergyCurve(speechRmsList, 32);
                            publishSpeechChunk(new SpeechChunk(readyChunk, chunkStart, chunkEnd, curve));
                        }

                        if (isStreamingWin && streamStepReady && !enoughAndPaused && readyChunk.length > streamOverlapBytes) {
                            // Keep sliding-window left overlap context so continuous speech never chops syllables
                            int tailStart = readyChunk.length - streamOverlapBytes;
                            speechBuf.reset();
                            speechBuf.write(readyChunk, tailStart, streamOverlapBytes);
                            int keepRms = Math.max(2, (speechRmsList.size() * streamOverlapBytes) / Math.max(1, readyChunk.length));
                            if (speechRmsList.size() > keepRms) {
                                ArrayList<Double> tailRms = new ArrayList<>(speechRmsList.subList(speechRmsList.size() - keepRms, speechRmsList.size()));
                                speechRmsList.clear();
                                speechRmsList.addAll(tailRms);
                            }
                            long advancedMs = ((long) tailStart * 1000L) / BYTES_PER_SEC;
                            if (speechStartMediaMs >= 0L) {
                                speechStartMediaMs += advancedMs;
                            }
                            speechStartAt = now - ((long) streamOverlapBytes * 1000L) / BYTES_PER_SEC;
                            softDipStartAt = 0L;
                        } else {
                            speechBuf.reset();
                            speechRmsList.clear();
                            if (enoughAndPaused && isStreamingWin) {
                                lastStreamingCommittedText = "";
                            }
                            lastVoiceAt = 0L;
                            speechStartAt = 0L;
                            softDipStartAt = 0L;
                            speechStartMediaMs = -1L;
                            speechEndMediaMs = -1L;
                        }
                    } else if (staleTail) {
                        // Discard very short noise spikes so we never burn CPU/API on clicks or sighs
                        speechBuf.reset();
                        speechRmsList.clear();
                        lastVoiceAt = 0L;
                        speechStartAt = 0L;
                        softDipStartAt = 0L;
                        speechStartMediaMs = -1L;
                        speechEndMediaMs = -1L;
                    }
                }
                } catch (Throwable t) {
                    CrashLogManager.recordThrowable(appContext, "subtitle_engine", "error", "vadCollector", t, Thread.currentThread().getName());
                }
            }
        }, "sf-subtitle-vad-collector");
        collector.setDaemon(true);
        collector.setPriority(Thread.NORM_PRIORITY - 1);
        vadCollectorThread = collector;
        collector.start();
    }

    private void publishSpeechChunk(SpeechChunk chunk) {
        int minAllowedBytes = (int) ((450L * BYTES_PER_SEC) / 1000L);
        if (chunk == null || chunk.pcm == null || chunk.pcm.length < minAllowedBytes) return;
        if (!lookAheadActive) {
            speechChunkQueue.clear();
        } else if (ENGINE_SHERPA_LOCAL.equals(activeEngineId) && speechChunkQueue.size() >= 3) {
            // Keep local queue compact so stale chunks never pile up during heavy FP32 scenes
            speechChunkQueue.poll();
        }
        if (!speechChunkQueue.offer(chunk)) {
            speechChunkQueue.poll();
            speechChunkQueue.offer(chunk);
        }
    }

    private SpeechChunk takeNextSpeechChunk(long gen) {
        while (enabled && !released && gen == sessionGeneration) {
            try {
                SpeechChunk got = speechChunkQueue.poll(250L, TimeUnit.MILLISECONDS);
                if (got == null) continue;
                long livePos = latestMainPlayPosMs;
                if (lookAheadActive && livePos >= 0L && got.endMediaMs >= 0L && got.endMediaMs < livePos - 450L) {
                    continue;
                }
                return got;
            } catch (InterruptedException ignored) {
                return null;
            }
        }
        return null;
    }

    public static int computeOptimalLeadMs(int measuredRttMs, int chunkDurationMs, int prevLeadMs) {
        return computeOptimalLeadMs(measuredRttMs, chunkDurationMs, prevLeadMs, null);
    }

    public static int computeOptimalLeadMs(int measuredRttMs, int chunkDurationMs, int prevLeadMs, SyncProfile profile) {
        int safeRtt = Math.max(150, Math.min(10000, measuredRttMs));
        if (profile == null) {
            int safeChunk = Math.max(2100, Math.min(2600, chunkDurationMs));
            int rawTarget = safeChunk + (int) PAUSE_FLUSH_MS + safeRtt + 750;
            int clamped = Math.max(3200, Math.min(8200, rawTarget));
            if (prevLeadMs > 0) {
                return Math.max(3200, Math.min(8200, Math.round(prevLeadMs * 0.65f + clamped * 0.35f)));
            }
            return clamped;
        }
        int expectedChunk = profile.streamingWindow
                ? Math.max(profile.minSpeechMs, Math.min(profile.softSplitMs + 300, chunkDurationMs))
                : Math.max(profile.softSplitMs, Math.min(profile.maxSpeechMs, chunkDurationMs));
        int rawTarget = expectedChunk + (int) profile.pauseFlushMs + safeRtt + profile.safetyMarginMs;
        int clamped = Math.max(profile.minLeadMs, Math.min(profile.maxLeadMs, rawTarget));
        if (prevLeadMs > 0) {
            return Math.max(profile.minLeadMs, Math.min(profile.maxLeadMs, Math.round(prevLeadMs * 0.65f + clamped * 0.35f)));
        }
        return clamped;
    }

    private static float[] buildNormalizedEnergyCurve(ArrayList<Double> rmsList, int bins) {
        int safeBins = Math.max(4, Math.min(64, bins));
        float[] curve = new float[safeBins];
        if (rmsList == null || rmsList.isEmpty()) {
            for (int i = 0; i < safeBins; i++) {
                curve[i] = (float) (i + 1) / (float) safeBins;
            }
            return curve;
        }
        int n = rmsList.size();
        double[] binEnergy = new double[safeBins];
        double total = 0.0;
        for (int b = 0; b < safeBins; b++) {
            int start = (int) Math.floor((b * (double) n) / safeBins);
            int end = Math.max(start + 1, (int) Math.floor(((b + 1) * (double) n) / safeBins));
            double sum = 0.0;
            int cnt = 0;
            for (int i = start; i < Math.min(n, end); i++) {
                double r = Math.max(0.0, rmsList.get(i));
                // Subtract low noise floor (~180 on 16-bit PCM scale) so breaths/pauses hold karaoke still
                double vocal = Math.max(0.0, r - 180.0);
                sum += vocal;
                cnt++;
            }
            double avg = cnt > 0 ? (sum / cnt) : 0.0;
            double weighted = 0.06 + Math.pow(avg, 0.85);
            binEnergy[b] = weighted;
            total += weighted;
        }
        if (total <= 1e-6) {
            for (int i = 0; i < safeBins; i++) {
                curve[i] = (float) (i + 1) / (float) safeBins;
            }
            return curve;
        }
        double acc = 0.0;
        for (int b = 0; b < safeBins; b++) {
            acc += binEnergy[b];
            curve[b] = (float) Math.max(0.0, Math.min(1.0, acc / total));
        }
        curve[safeBins - 1] = 1.0f;
        return curve;
    }

    private static float sampleEnergyCurve(float[] curve, float normalizedTime) {
        float t = Math.max(0f, Math.min(1f, normalizedTime));
        if (curve == null || curve.length < 2) return t;
        int n = curve.length;
        float pos = t * n;
        int idx = (int) Math.floor(pos);
        if (idx <= 0) return curve[0] * pos;
        if (idx >= n) return 1.0f;
        float prev = curve[idx - 1];
        float next = curve[idx];
        float frac = pos - idx;
        return Math.max(0f, Math.min(1f, prev + (next - prev) * frac));
    }

    private static float japaneseCharWeight(char ch) {
        if (Character.isWhitespace(ch)) return 0.25f;
        if (ch == '、' || ch == '，' || ch == ',' || ch == '…' || ch == '・') return 0.72f;
        if (ch == '。' || ch == '！' || ch == '？' || ch == '!' || ch == '?' || ch == '「' || ch == '」'
                || ch == '『' || ch == '』' || ch == '（' || ch == '）' || ch == '(' || ch == ')') {
            return 0.30f;
        }
        // Small kana (sokuon / yoon)
        if ("ぁぃぅぇぉゃゅょっゎァィゥェォャュョッヮ".indexOf(ch) >= 0) return 0.45f;
        // Long vowel mark
        if (ch == 'ー' || ch == '〜' || ch == '~') return 0.85f;
        // CJK Kanji (typically 1.5–2 morae)
        if (ch >= '\u4E00' && ch <= '\u9FFF') return 1.65f;
        // Hiragana / Katakana
        if ((ch >= '\u3040' && ch <= '\u309F') || (ch >= '\u30A0' && ch <= '\u30FF')) return 1.0f;
        return 0.9f;
    }

    public ActiveSubtitleFrame sampleActiveCue(long mainPlayPosMs) {
        if (mainPlayPosMs >= 0L) {
            latestMainPlayPosMs = mainPlayPosMs;
        }
        if (!enabled || released) {
            return new ActiveSubtitleFrame("", "", 0L, 0L, 0, -1, 0f, 0f, false, false, "", "");
        }

        if (lookAheadActive) {
            SyncProfile prof = getActiveSyncProfile();
            long effectivePosMs = Math.max(0L, mainPlayPosMs + syncOffsetMs);
            SubtitleCue chosen = null;
            long preDisplayLeadMs = prof.preDisplayLeadMs;
            long handoffLeadMs = Math.min(140L, Math.max(80L, preDisplayLeadMs / 2L));
            long holdAfterMs = prof.holdAfterMs;
            synchronized (cueQueue) {
                // Prune cues far behind current playhead
                while (!cueQueue.isEmpty() && cueQueue.get(0).endMs < effectivePosMs - 15000L) {
                    cueQueue.remove(0);
                }
                // 1) Prefer a cue actively speaking right now, seamlessly handing off before the next cue begins
                for (int i = 0; i < cueQueue.size(); i++) {
                    SubtitleCue c = cueQueue.get(i);
                    if (effectivePosMs >= c.startMs - handoffLeadMs && effectivePosMs <= c.endMs) {
                        chosen = c;
                    }
                }
                // 2) Otherwise pre-display an upcoming cue early so the eye scans it before the first syllable
                if (chosen == null) {
                    for (int i = 0; i < cueQueue.size(); i++) {
                        SubtitleCue c = cueQueue.get(i);
                        if (effectivePosMs >= c.startMs - preDisplayLeadMs && effectivePosMs <= c.endMs) {
                            chosen = c;
                            break;
                        }
                    }
                }
                // 3) Otherwise gently hold the just-finished cue during natural pauses for comfortable reading
                if (chosen == null) {
                    for (int i = cueQueue.size() - 1; i >= 0; i--) {
                        SubtitleCue c = cueQueue.get(i);
                        if (effectivePosMs > c.endMs && effectivePosMs - c.endMs <= holdAfterMs) {
                            chosen = c;
                            break;
                        }
                    }
                }
            }
            if (chosen == null) {
                return new ActiveSubtitleFrame(
                        "", "", 0L, 0L, 0, -1, 0f, 0f, false, true, "", currentEngineLabel
                );
            }
            float dur = (float) Math.max(400L, chosen.endMs - chosen.startMs);
            float normT = Math.max(0f, Math.min(1f, (float) (effectivePosMs - chosen.startMs) / dur));
            return buildKaraokeFrame(
                    chosen.ja,
                    chosen.zh,
                    chosen.startMs,
                    chosen.endMs,
                    normT,
                    chosen.energyCurve,
                    true,
                    "",
                    !chosen.engineLabel.isEmpty() ? chosen.engineLabel : currentEngineLabel
            );
        }

        // Direct mode (live stream or System NPU streaming)
        String ja = lastJaText != null ? lastJaText : "";
        String zh = lastZhText != null ? lastZhText : "";
        if (ja.isEmpty() && zh.isEmpty()) {
            return new ActiveSubtitleFrame(
                    "", "", 0L, 0L, 0, -1, 0f, 0f, false, false, currentStatus, currentEngineLabel
            );
        }
        float normT = 1.0f;
        long startWall = directCueStartWallMs;
        if (startWall > 0L) {
            long durMs = Math.max(900L, directCueDurationMs);
            normT = Math.max(0f, Math.min(1f, (float) (System.currentTimeMillis() - startWall) / (float) durMs));
        }
        return buildKaraokeFrame(
                ja, zh, 0L, 0L, normT, directCueEnergyCurve, false, currentStatus, currentEngineLabel
        );
    }

    private static ActiveSubtitleFrame buildKaraokeFrame(
            String ja,
            String zh,
            long startMs,
            long endMs,
            float normT,
            float[] energyCurve,
            boolean isLookAhead,
            String statusText,
            String engineLabel
    ) {
        int len = ja != null ? ja.length() : 0;
        if (len == 0) {
            return new ActiveSubtitleFrame(
                    ja, zh, startMs, endMs, 0, -1, 0f, 0f, true, isLookAhead, statusText, engineLabel
            );
        }
        float progress = sampleEnergyCurve(energyCurve, normT);
        float totalW = 0f;
        float[] weights = new float[len];
        for (int i = 0; i < len; i++) {
            float w = japaneseCharWeight(ja.charAt(i));
            weights[i] = w;
            totalW += w;
        }
        if (totalW <= 1e-4f) {
            return new ActiveSubtitleFrame(
                    ja, zh, startMs, endMs, len, -1, 0f, 1f, true, isLookAhead, statusText, engineLabel
            );
        }
        float targetW = progress * totalW;
        float acc = 0f;
        int litCount = 0;
        int activeIdx = -1;
        float activeFrac = 0f;
        for (int i = 0; i < len; i++) {
            float w = weights[i];
            if (targetW >= acc + w - 1e-4f) {
                litCount = i + 1;
            } else {
                activeIdx = i;
                activeFrac = Math.max(0f, Math.min(1f, (targetW - acc) / Math.max(0.01f, w)));
                break;
            }
            acc += w;
        }
        return new ActiveSubtitleFrame(
                ja, zh, startMs, endMs, litCount, activeIdx, activeFrac, progress, true, isLookAhead, statusText, engineLabel
        );
    }

    private void startSystemSpeechSession() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            // Safety guard: Android 11/12 never enters SpeechRecognizer pipe
            if (isCloudReady()) {
                startCloudChunkSession();
            } else {
                startSherpaLocalSession();
            }
            return;
        }

        boolean useOnDevice = !onDeviceFallbackUsed && isOnDeviceSpeechAvailableSafe();
        boolean canSystemOnline = isSpeechAvailableSafe();

        if (!useOnDevice && !canSystemOnline) {
            if (SherpaLocalRecognizer.isModelDownloaded(appContext)) {
                startSherpaLocalSession();
                return;
            }
            if (PREF_AUTO.equals(enginePreference) && isCloudReady()) {
                startCloudChunkSession();
                return;
            }
            startSherpaLocalSession();
            return;
        }

        try {
            ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
            pipeReadFd = pipe[0];
            pipeWriteFd = pipe[1];

            final long gen = ++sessionGeneration;
            activeEngineId = ENGINE_SYSTEM_LOCAL;
            speechRecognizer = useOnDevice
                    ? SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext)
                    : SpeechRecognizer.createSpeechRecognizer(appContext);
            currentEngineLabel = useOnDevice
                    ? (PREF_AUTO.equals(enginePreference) ? ("系统 NPU · " + osPrefix()) : "本地 NPU 离线日语")
                    : "系统低耗日语引擎";
            currentStatus = useOnDevice ? "本地 NPU 监听日语中..." : "正在实时识别日语...";
            dispatchUpdate(lastJaText, lastZhText, false, currentStatus, currentEngineLabel);

            final boolean startedOnDevice = useOnDevice;
            speechRecognizer.setRecognitionListener(new RecognitionListener() {
                @Override
                public void onReadyForSpeech(Bundle params) {
                    if (gen != sessionGeneration || !enabled) return;
                    currentStatus = startedOnDevice ? "本地 NPU 监听中" : "实时监听中";
                    dispatchUpdate(lastJaText, lastZhText, false, currentStatus, currentEngineLabel);
                }

                @Override
                public void onBeginningOfSpeech() {
                }

                @Override
                public void onRmsChanged(float rmsdB) {
                }

                @Override
                public void onBufferReceived(byte[] buffer) {
                }

                @Override
                public void onEndOfSpeech() {
                }

                @Override
                public void onError(int error) {
                    if (gen != sessionGeneration || !enabled || released) return;
                    if (error == 12 || error == 13) {
                        // ERROR_LANGUAGE_NOT_SUPPORTED (12) / ERROR_LANGUAGE_UNAVAILABLE (13)
                        if (startedOnDevice && !onDeviceFallbackUsed) {
                            onDeviceFallbackUsed = true;
                            if (SherpaLocalRecognizer.isModelDownloaded(appContext)) {
                                currentStatus = "系统未装日语离线包，已自动切换本地 SenseVoice 模型";
                                dispatchUpdate(lastJaText, lastZhText, false, currentStatus, "本地离线 SenseVoice");
                                scheduleSessionRestart(220L);
                                return;
                            }
                            if (PREF_AUTO.equals(enginePreference) && isCloudReady()) {
                                currentStatus = "系统未装日语离线包，已自动切换免费云端低耗识别";
                                dispatchUpdate(lastJaText, lastZhText, false, currentStatus, FREE_CLOUD_LABELS[0]);
                                scheduleSessionRestart(220L);
                                return;
                            }
                            if (isSpeechAvailableSafe()) {
                                currentStatus = "未检测到系统日语离线包，已自动切换系统低耗识别...";
                                dispatchUpdate(lastJaText, lastZhText, false, currentStatus, "系统低耗日语引擎");
                                scheduleSessionRestart(300L);
                                return;
                            }
                        }
                        // Fallback guidance: user can download self-contained SenseVoice model in 1 tap
                        startSherpaLocalSession();
                        return;
                    }
                    if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                        onDeviceFallbackUsed = true;
                        startSherpaLocalSession();
                        return;
                    }
                    long backoff = (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) ? 650L : 260L;
                    scheduleSessionRestart(backoff);
                }

                @Override
                public void onResults(Bundle results) {
                    if (gen != sessionGeneration || !enabled || released) return;
                    handleRecognitionBundle(results, true);
                    scheduleSessionRestart(120L);
                }

                @Override
                public void onSegmentResults(Bundle segmentResults) {
                    if (gen != sessionGeneration || !enabled || released) return;
                    handleRecognitionBundle(segmentResults, true);
                }

                @Override
                public void onEndOfSegmentedSession() {
                    if (gen != sessionGeneration || !enabled || released) return;
                    scheduleSessionRestart(120L);
                }

                @Override
                public void onPartialResults(Bundle partialResults) {
                    if (gen != sessionGeneration || !enabled || released) return;
                    handleRecognitionBundle(partialResults, false);
                }

                @Override
                public void onEvent(int eventType, Bundle params) {
                }
            });

            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ja-JP");
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "ja-JP");
            intent.putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, true);
            intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
            intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
            if (useOnDevice) {
                intent.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
            }
            intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pipeReadFd);
            intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1);
            intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, android.media.AudioFormat.ENCODING_PCM_16BIT);
            intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, TARGET_SAMPLE_RATE);
            intent.putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE);

            ParcelFileDescriptor writeFdHandOff = pipeWriteFd;
            pipeWriteFd = null;
            startPipeWriterThread(writeFdHandOff, gen);
            speechRecognizer.startListening(intent);
        } catch (Throwable t) {
            CrashLogManager.recordThrowable(appContext, "subtitle_engine", "error", "startSystemSpeechSession", t, Thread.currentThread().getName());
            String msg = t.getMessage() != null ? t.getMessage() : "启动失败";
            currentStatus = "实时字幕启动异常：" + msg;
            dispatchUpdate(lastJaText, lastZhText, true, currentStatus, currentEngineLabel);
            stopRecognitionSession(false);
        }
    }

    private void startPipeWriterThread(final ParcelFileDescriptor writeFd, final long gen) {
        if (writeFd == null) return;
        final byte[] silentFrame = new byte[640]; // 20ms of 16kHz 16-bit mono silence
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                OutputStream os = null;
                try {
                    os = new ParcelFileDescriptor.AutoCloseOutputStream(writeFd);
                    while (enabled && !released && gen == sessionGeneration) {
                        PcmFrame frame = pcmQueue.poll(60, TimeUnit.MILLISECONDS);
                        if (frame != null && frame.pcm != null && frame.pcm.length > 0) {
                            os.write(frame.pcm);
                        } else {
                            os.write(silentFrame);
                        }
                    }
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                } catch (IOException ignored) {
                    // Pipe closed when session recycles
                } catch (Throwable err) {
                    CrashLogManager.recordThrowable(appContext, "subtitle_engine", "warn", "pipeWriter", err, Thread.currentThread().getName());
                } finally {
                    if (os != null) {
                        try {
                            os.close();
                        } catch (Throwable ignored) {
                        }
                    } else {
                        try {
                            writeFd.close();
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }
        }, "sf-subtitle-pcm-pipe");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY - 1);
        pipeWriterThread = t;
        t.start();
    }

    private void scheduleSessionRestart(long delayMs) {
        if (!enabled || released) return;
        if (restartRunnable != null) {
            mainHandler.removeCallbacks(restartRunnable);
        }
        restartRunnable = new Runnable() {
            @Override
            public void run() {
                restartRunnable = null;
                if (enabled && !released) {
                    startRecognitionSession();
                }
            }
        };
        mainHandler.postDelayed(restartRunnable, Math.max(80L, delayMs));
    }

    private void stopRecognitionSession(boolean clearQueue) {
        sessionGeneration++;
        chunkGen.incrementAndGet();
        speechChunkQueue.clear();
        if (restartRunnable != null) {
            mainHandler.removeCallbacks(restartRunnable);
            restartRunnable = null;
        }
        if (speechRecognizer != null) {
            try {
                speechRecognizer.cancel();
            } catch (Exception ignored) {
            }
            try {
                speechRecognizer.destroy();
            } catch (Exception ignored) {
            }
            speechRecognizer = null;
        }
        Thread writer = pipeWriterThread;
        pipeWriterThread = null;
        if (writer != null) {
            writer.interrupt();
        }
        Thread collector = vadCollectorThread;
        vadCollectorThread = null;
        if (collector != null) {
            collector.interrupt();
        }
        Thread worker = chunkWorkerThread;
        chunkWorkerThread = null;
        if (worker != null) {
            worker.interrupt();
        }
        Thread[] cloudWorkers = cloudWorkerThreads;
        cloudWorkerThreads = null;
        if (cloudWorkers != null) {
            for (Thread cw : cloudWorkers) {
                if (cw != null) {
                    cw.interrupt();
                }
            }
        }
        if (pipeWriteFd != null) {
            try {
                pipeWriteFd.close();
            } catch (Exception ignored) {
            }
            pipeWriteFd = null;
        }
        if (pipeReadFd != null) {
            try {
                pipeReadFd.close();
            } catch (Exception ignored) {
            }
            pipeReadFd = null;
        }
        if (clearQueue) {
            pcmQueue.clear();
        }
    }

    private static final String SIMPLIFIED_CHINESE_ONLY_CHARS =
            "这那吗呢吧了的是在我你他们没说会走把被给让就都很也啊哦嗯啥咋咱哪谁别对错还再刚已从向跟和或并却但而只才又更最挺真太";

    private static boolean looksLikeChineseRomFallback(String text) {
        if (text == null || text.isEmpty()) return false;
        int kanaCount = 0;
        int hanCount = 0;
        int zhHintCount = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if ((c >= '\u3040' && c <= '\u309F') || (c >= '\u30A0' && c <= '\u30FF')) {
                kanaCount++;
            } else if (c >= '\u4E00' && c <= '\u9FFF') {
                hanCount++;
                if (SIMPLIFIED_CHINESE_ONLY_CHARS.indexOf(c) >= 0) {
                    zhHintCount++;
                }
            }
        }
        if (kanaCount > 0) return false;
        return zhHintCount >= 1 || hanCount >= 3;
    }

    private void handleRecognitionBundle(Bundle bundle, boolean isFinal) {
        if (bundle == null) return;
        ArrayList<String> matches = bundle.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (matches == null || matches.isEmpty()) return;
        String raw = matches.get(0);
        if (raw == null) return;
        String cleanJa = SherpaLocalRecognizer.stripSubtitlePunctuation(raw);
        if (cleanJa.isEmpty()) return;

        // Guard against Chinese Android 13/14+ ROMs whose built-in SpeechRecognizer ignores ja-JP and outputs Chinese
        if (ENGINE_SYSTEM_LOCAL.equals(activeEngineId)) {
            if (looksLikeChineseRomFallback(cleanJa)) {
                if (isFinal) {
                    consecutiveChineseSysResults++;
                    if (consecutiveChineseSysResults >= 2) {
                        onDeviceFallbackUsed = true;
                        consecutiveChineseSysResults = 0;
                        if (SherpaLocalRecognizer.isModelDownloaded(appContext)) {
                            currentStatus = "系统语音引擎忽略日语设置，已自动切换原版离线 SenseVoice";
                            dispatchUpdate("", "", true, currentStatus, "本地原版 SenseVoice");
                            scheduleSessionRestart(180L);
                        } else if (PREF_AUTO.equals(enginePreference) && isCloudReady()) {
                            currentStatus = "系统语音引擎无日语包，已自动切换免费云端日语识别";
                            dispatchUpdate("", "", true, currentStatus, FREE_CLOUD_LABELS[0]);
                            scheduleSessionRestart(180L);
                        } else {
                            startSherpaLocalSession();
                        }
                    }
                }
                return;
            } else if (isFinal) {
                consecutiveChineseSysResults = 0;
            }
        }

        handleRecognizedJapanese(cleanJa, isFinal);
    }

    private void handleRecognizedJapanese(String rawJa, boolean isFinal) {
        String cleanJa = SherpaLocalRecognizer.stripSubtitlePunctuation(rawJa);
        if (cleanJa.isEmpty()) return;
        lastJaText = cleanJa;
        currentStatus = "";

        String cached = translationCache.get(cleanJa);
        if (cached != null) {
            lastZhText = cached;
            lastTranslatedJa = cleanJa;
            dispatchUpdate(cleanJa, cached, isFinal, "", currentEngineLabel);
            return;
        }

        // Emit Japanese immediately (0ms UI wait!) while Chinese translates asynchronously
        dispatchUpdate(cleanJa, lastZhText, isFinal, "", currentEngineLabel);

        long now = System.currentTimeMillis();
        boolean shouldTranslate = isFinal
                || (!cleanJa.equals(lastTranslatedJa)
                && (now - lastPartialTranslateAtMs >= PARTIAL_TRANSLATE_INTERVAL_MS));
        if (!shouldTranslate) return;

        lastPartialTranslateAtMs = now;
        lastTranslatedJa = cleanJa;
        requestTranslationAsync(cleanJa, isFinal);
    }

    private void requestTranslationAsync(final String jaText, final boolean isFinal) {
        ensureTranslateExecutor();
        final int seq = translateSeq.incrementAndGet();
        ExecutorService exec = translateExecutor;
        if (exec == null || exec.isShutdown()) return;
        exec.submit(new Runnable() {
            @Override
            public void run() {
                try {
                    if (!enabled || released || seq != translateSeq.get()) return;
                    String zh = translateJaToZh(jaText);
                    if (!enabled || released) return;
                    if (zh != null && !zh.isEmpty()) {
                        translationCache.put(jaText, zh);
                        if (seq == translateSeq.get() || jaText.equals(lastJaText)) {
                            lastZhText = zh;
                            dispatchUpdate(lastJaText.isEmpty() ? jaText : lastJaText, zh, isFinal, "", currentEngineLabel);
                        }
                    }
                } catch (Throwable t) {
                    CrashLogManager.recordThrowable(appContext, "subtitle_engine", "warn", "translateAsync", t, Thread.currentThread().getName());
                }
            }
        });
    }

    private void dispatchUpdate(
            final String jaText,
            final String zhText,
            final boolean isFinal,
            final String statusText,
            final String engineLabel
    ) {
        final Listener l = listener;
        if (l == null) return;
        final String engId = activeEngineId != null ? activeEngineId : ENGINE_NONE;
        if (Looper.myLooper() == Looper.getMainLooper()) {
            try {
                l.onSubtitleUpdate(jaText, zhText, isFinal, statusText, engineLabel, engId);
            } catch (Throwable t) {
                CrashLogManager.recordThrowable(appContext, "subtitle_engine", "warn", "dispatchUpdate", t, Thread.currentThread().getName());
            }
        } else {
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    try {
                        l.onSubtitleUpdate(jaText, zhText, isFinal, statusText, engineLabel, engId);
                    } catch (Throwable t) {
                        CrashLogManager.recordThrowable(appContext, "subtitle_engine", "warn", "dispatchUpdatePost", t, Thread.currentThread().getName());
                    }
                }
            });
        }
    }

    private static final class CloudResult {
        final String ja;
        final String zh;
        final String error;
        final String tierLabel;

        CloudResult(String ja, String zh, String error, String tierLabel) {
            this.ja = ja != null ? ja : "";
            this.zh = zh != null ? zh : "";
            this.error = error != null ? error : "";
            this.tierLabel = tierLabel != null ? tierLabel : "";
        }
    }

    private static final class GradioAsrResponse {
        final boolean ok;
        final String text;
        final boolean quotaExceeded;

        GradioAsrResponse(boolean ok, String text, boolean quotaExceeded) {
            this.ok = ok;
            this.text = text != null ? text : "";
            this.quotaExceeded = quotaExceeded;
        }
    }

    /**
     * 3-tier free public cloud Japanese ASR cascade (zero API key, zero backend):
     * 1) SenseVoice-Small CPU (always-on, ~420ms, no ZeroGPU quota burn)
     * 2) SenseVoice-Small ZeroGPU A10G (daily free GPU quota backup)
     * 3) Whisper Large v3 ZeroGPU A10G (daily free GPU quota backup)
     */
    private CloudResult transcribeViaFreeCloudCascade(byte[] pcm16Le) {
        byte[] wav = wrapPcm16AsWav(pcm16Le, TARGET_SAMPLE_RATE);
        long now = System.currentTimeMillis();
        boolean sawQuota = false;

        for (int tier = 0; tier < FREE_CLOUD_HOSTS.length; tier++) {
            if (!enabled || released) return null;
            if (now < freeTierCooldownUntilMs[tier]) {
                if (freeTierCooldownUntilMs[tier] - now > TRANSIENT_COOLDOWN_MS) {
                    sawQuota = true;
                }
                continue;
            }
            boolean isWhisper = (tier == 2);
            GradioAsrResponse resp = callGradioSpaceAsr(
                    FREE_CLOUD_HOSTS[tier],
                    FREE_CLOUD_ENDPOINTS[tier],
                    wav,
                    isWhisper
            );
            if (resp.ok) {
                String cleanJa = cleanCloudAsrJapanese(resp.text);
                return new CloudResult(cleanJa, "", "", FREE_CLOUD_LABELS[tier]);
            }
            if (resp.quotaExceeded) {
                sawQuota = true;
                freeTierCooldownUntilMs[tier] = System.currentTimeMillis() + QUOTA_COOLDOWN_MS;
            } else {
                freeTierCooldownUntilMs[tier] = System.currentTimeMillis() + TRANSIENT_COOLDOWN_MS;
            }
        }

        if (sawQuota) {
            return new CloudResult(
                    "",
                    "",
                    "免费公益云端时段额度已满，可点「本地」下载离线模型或稍后自动恢复",
                    ""
            );
        }
        return null;
    }

    private static final long[] sStaticFreeTierCooldownUntilMs = new long[]{0L, 0L, 0L};
    private static volatile SherpaLocalRecognizer sStaticSherpa = null;
    private static volatile TinyAsrLocalRecognizer sStaticTinyAsr = null;
    private static volatile OpenAsrLocalRecognizer sStaticOpenAsr = null;
    private static final Object sStaticSherpaLock = new Object();

    /**
     * Backward-compatible 6-arg overload for single-chunk PCM16 transcription.
     */
    public static JSONObject transcribeSinglePcm16Static(
            Context context,
            byte[] pcm16Le,
            String enginePref,
            String cloudProvider,
            String cloudEndpoint,
            String prevContext
    ) {
        return transcribeSinglePcm16Static(
                context,
                pcm16Le,
                enginePref,
                cloudProvider,
                cloudEndpoint,
                prevContext,
                LOCAL_MODEL_SENSEVOICE,
                SherpaLocalRecognizer.PRECISION_INT8,
                TinyAsrLocalRecognizer.DECODE_ACCURATE
        );
    }

    /**
     * Backward-compatible 9-arg overload for single-chunk PCM16 transcription.
     */
    public static JSONObject transcribeSinglePcm16Static(
            Context context,
            byte[] pcm16Le,
            String enginePref,
            String cloudProvider,
            String cloudEndpoint,
            String prevContext,
            String localModelRaw,
            String svPrecisionRaw,
            String tinyDecodeModeRaw
    ) {
        return transcribeSinglePcm16Static(
                context,
                pcm16Le,
                enginePref,
                cloudProvider,
                cloudEndpoint,
                prevContext,
                localModelRaw,
                svPrecisionRaw,
                tinyDecodeModeRaw,
                OpenAsrLocalRecognizer.QUANT_Q4_K,
                "ja",
                false,
                0
        );
    }

    /**
     * Stateless single-chunk 16kHz Int16 LE PCM transcription & Japanese->Chinese translation.
     * Supports all 5 local offline engines (Sherpa SenseVoice Official, Anime-JA, Streaming,
     * OpenASR Q4_K/Q8_0/FP16, and TinyASR INT4), plus 3-tier free cloud ASR and custom backend.
     */
    public static JSONObject transcribeSinglePcm16Static(
            Context context,
            byte[] pcm16Le,
            String enginePref,
            String cloudProvider,
            String cloudEndpoint,
            String prevContext,
            String localModelRaw,
            String svPrecisionRaw,
            String tinyDecodeModeRaw,
            String openAsrQuantRaw,
            String asrLanguageRaw,
            boolean asrUseItnFlag,
            int asrThreadsRaw
    ) {
        JSONObject out = new JSONObject();
        try {
            if (pcm16Le == null || pcm16Le.length < 3200) {
                out.put("ja", "");
                out.put("zh", "");
                out.put("engine", "");
                return out;
            }
            if (context != null) {
                ProxyRouter.init(context);
            }
            String pref = normalizeEnginePreference(enginePref);
            String provider = normalizeCloudProvider(cloudProvider);
            String endpoint = cloudEndpoint != null ? cloudEndpoint.trim() : "";
            String targetLocalModel = normalizeLocalModel(localModelRaw);
            String svPrecision = SherpaLocalRecognizer.normalizePrecision(svPrecisionRaw);
            String tinyMode = TinyAsrLocalRecognizer.normalizeDecodeMode(tinyDecodeModeRaw);
            String openQuant = OpenAsrLocalRecognizer.normalizeQuant(openAsrQuantRaw);
            String lang = SherpaLocalRecognizer.normalizeLanguage(asrLanguageRaw);
            int threads = Math.max(0, Math.min(8, asrThreadsRaw));

            boolean tinyReady = context != null
                    && TinyAsrLocalRecognizer.isModelDownloaded(context)
                    && TinyAsrLocalRecognizer.isLibraryAvailable(context);
            boolean openAsrReady = context != null
                    && OpenAsrLocalRecognizer.isAnyModelDownloaded(context)
                    && OpenAsrLocalRecognizer.isLibraryAvailable(context);
            boolean sherpaOfficialReady = context != null
                    && SherpaLocalRecognizer.isLibraryAvailable()
                    && SherpaLocalRecognizer.isModelDownloaded(context, SherpaLocalRecognizer.PRECISION_INT8, SherpaLocalRecognizer.VARIANT_OFFICIAL)
                    || (context != null && SherpaLocalRecognizer.isLibraryAvailable()
                    && SherpaLocalRecognizer.isModelDownloaded(context, SherpaLocalRecognizer.PRECISION_FP32, SherpaLocalRecognizer.VARIANT_OFFICIAL));
            boolean sherpaAnimeReady = context != null
                    && SherpaLocalRecognizer.isLibraryAvailable()
                    && (SherpaLocalRecognizer.isModelDownloaded(context, SherpaLocalRecognizer.PRECISION_INT8, SherpaLocalRecognizer.VARIANT_ANIME_JA)
                    || SherpaLocalRecognizer.isModelDownloaded(context, SherpaLocalRecognizer.PRECISION_FP32, SherpaLocalRecognizer.VARIANT_ANIME_JA));
            boolean sherpaReady = sherpaOfficialReady || sherpaAnimeReady;
            boolean anyLocalReady = (LOCAL_MODEL_TINYASR.equals(targetLocalModel) && tinyReady)
                    || (LOCAL_MODEL_OPENASR.equals(targetLocalModel) && openAsrReady)
                    || sherpaReady;

            boolean preferLocal = PREF_LOCAL.equals(pref)
                    || (PREF_AUTO.equals(pref) && anyLocalReady);

            if (preferLocal && LOCAL_MODEL_TINYASR.equals(targetLocalModel) && tinyReady) {
                try {
                    TinyAsrLocalRecognizer tiny;
                    synchronized (sStaticSherpaLock) {
                        if (sStaticTinyAsr == null) {
                            sStaticTinyAsr = new TinyAsrLocalRecognizer();
                        }
                        tiny = sStaticTinyAsr;
                        tiny.initIfReady(context, tinyMode);
                    }
                    if (tiny.isInitialized()) {
                        String rawJa = tiny.transcribe16kPcm16(pcm16Le);
                        String cleanJa = asrUseItnFlag ? SherpaLocalRecognizer.cleanKeepPunctuation(rawJa) : cleanCloudAsrJapanese(rawJa);
                        String zh = cleanJa.isEmpty() ? "" : translateJaToZh(cleanJa);
                        out.put("ja", cleanJa);
                        out.put("zh", zh);
                        out.put("engine", "本地 TinyASR INT4 · " + TinyAsrLocalRecognizer.getDecodeModeLabel(tinyMode));
                        return out;
                    }
                } catch (Throwable t) {
                    CrashLogManager.recordThrowable(context, "subtitle_engine", "warn", "staticTinyAsr", t, Thread.currentThread().getName());
                    // Fall through to SenseVoice or cloud if TinyASR fails
                }
            }

            if (preferLocal && LOCAL_MODEL_OPENASR.equals(targetLocalModel) && openAsrReady) {
                try {
                    OpenAsrLocalRecognizer oasr;
                    synchronized (sStaticSherpaLock) {
                        if (sStaticOpenAsr == null) {
                            sStaticOpenAsr = new OpenAsrLocalRecognizer();
                        }
                        oasr = sStaticOpenAsr;
                        oasr.initIfReady(context, openQuant, lang, threads);
                    }
                    if (oasr.isInitialized()) {
                        String rawJa = oasr.transcribe16kPcm16(pcm16Le, asrUseItnFlag);
                        String cleanJa = asrUseItnFlag ? SherpaLocalRecognizer.cleanKeepPunctuation(rawJa) : cleanCloudAsrJapanese(rawJa);
                        String zh = cleanJa.isEmpty() ? "" : translateJaToZh(cleanJa);
                        out.put("ja", cleanJa);
                        out.put("zh", zh);
                        out.put("engine", "OpenASR " + OpenAsrLocalRecognizer.getQuantLabel(oasr.getInitializedQuant()));
                        return out;
                    }
                } catch (Throwable t) {
                    CrashLogManager.recordThrowable(context, "subtitle_engine", "warn", "staticOpenAsr", t, Thread.currentThread().getName());
                    // Fall through to Sherpa or cloud if OpenASR fails
                }
            }

            if (preferLocal && sherpaReady) {
                try {
                    String variant = (LOCAL_MODEL_SENSEVOICE_ANIME_JA.equals(targetLocalModel) && sherpaAnimeReady)
                            ? SherpaLocalRecognizer.VARIANT_ANIME_JA
                            : (sherpaOfficialReady ? SherpaLocalRecognizer.VARIANT_OFFICIAL : SherpaLocalRecognizer.VARIANT_ANIME_JA);
                    SherpaLocalRecognizer rec;
                    synchronized (sStaticSherpaLock) {
                        if (sStaticSherpa == null) {
                            sStaticSherpa = new SherpaLocalRecognizer();
                        }
                        rec = sStaticSherpa;
                        rec.initIfReady(context, svPrecision, variant, lang, asrUseItnFlag, threads, "auto");
                    }
                    if (rec.isInitialized()) {
                        String rawJa = rec.transcribe16kPcm16(pcm16Le);
                        String cleanJa = asrUseItnFlag ? SherpaLocalRecognizer.cleanKeepPunctuation(rawJa) : cleanCloudAsrJapanese(rawJa);
                        String zh = cleanJa.isEmpty() ? "" : translateJaToZh(cleanJa);
                        boolean isFp32 = SherpaLocalRecognizer.PRECISION_FP32.equals(rec.getInitializedPrecision());
                        String precTag = isFp32 ? "FP32" : "INT8";
                        String label = LOCAL_MODEL_STREAMING_SENSEVOICE.equals(targetLocalModel)
                                ? ("流式 SenseVoice " + precTag)
                                : (SherpaLocalRecognizer.VARIANT_ANIME_JA.equals(rec.getInitializedVariant())
                                ? ("Anime-JA " + precTag)
                                : ("本地 SenseVoice " + precTag));
                        out.put("ja", cleanJa);
                        out.put("zh", zh);
                        out.put("engine", label);
                        return out;
                    }
                } catch (Throwable t) {
                    CrashLogManager.recordThrowable(context, "subtitle_engine", "warn", "staticSherpa", t, Thread.currentThread().getName());
                    // Fall through to cloud if local model fails to initialize
                }
            }

            if (CLOUD_PROVIDER_CUSTOM.equals(provider) && !endpoint.isEmpty()) {
                CloudResult res = postCloudTranscribe(endpoint, pcm16Le, prevContext);
                if (res != null) {
                    String ja = res.ja != null ? res.ja : "";
                    String zh = res.zh != null ? res.zh : "";
                    if (!ja.isEmpty() && zh.isEmpty()) {
                        zh = translateJaToZh(ja);
                    }
                    out.put("ja", ja);
                    out.put("zh", zh);
                    out.put("engine", "自建云端字幕");
                    if (res.error != null && !res.error.isEmpty()) {
                        out.put("error", res.error);
                    }
                    return out;
                }
            }

            // 3-tier Free Public Cloud ASR cascade (zero API key, zero backend)
            byte[] wav = wrapPcm16AsWav(pcm16Le, TARGET_SAMPLE_RATE);
            long now = System.currentTimeMillis();
            boolean sawQuota = false;
            for (int tier = 0; tier < FREE_CLOUD_HOSTS.length; tier++) {
                if (now < sStaticFreeTierCooldownUntilMs[tier]) {
                    if (sStaticFreeTierCooldownUntilMs[tier] - now > TRANSIENT_COOLDOWN_MS) {
                        sawQuota = true;
                    }
                    continue;
                }
                boolean isWhisper = (tier == 2);
                GradioAsrResponse resp = callGradioSpaceAsr(
                        FREE_CLOUD_HOSTS[tier],
                        FREE_CLOUD_ENDPOINTS[tier],
                        wav,
                        isWhisper
                );
                if (resp.ok) {
                    String cleanJa = cleanCloudAsrJapanese(resp.text);
                    String zh = cleanJa.isEmpty() ? "" : translateJaToZh(cleanJa);
                    out.put("ja", cleanJa);
                    out.put("zh", zh);
                    out.put("engine", FREE_CLOUD_LABELS[tier]);
                    return out;
                }
                if (resp.quotaExceeded) {
                    sawQuota = true;
                    sStaticFreeTierCooldownUntilMs[tier] = System.currentTimeMillis() + QUOTA_COOLDOWN_MS;
                } else {
                    sStaticFreeTierCooldownUntilMs[tier] = System.currentTimeMillis() + TRANSIENT_COOLDOWN_MS;
                }
            }
            if (sawQuota) {
                out.put("error", "免费公益云端时段额度已满，可点「本地」下载离线模型或稍后自动恢复");
            } else {
                out.put("error", "免费云端识别暂时繁忙，正在自动重试");
            }
        } catch (Throwable e) {
            CrashLogManager.recordThrowable(context, "subtitle_engine", "error", "transcribeSinglePcm16Static", e, Thread.currentThread().getName());
            try {
                out.put("error", "识别异常：" + (e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName()));
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    private static GradioAsrResponse callGradioSpaceAsr(
            String host,
            String endpointName,
            byte[] wavBytes,
            boolean isWhisper
    ) {
        String remotePath = uploadWavToGradio(host, wavBytes);
        if (remotePath == null || remotePath.isEmpty()) {
            return new GradioAsrResponse(false, "", false);
        }

        HttpURLConnection callConn = null;
        String eventId = "";
        try {
            JSONObject fileObj = new JSONObject();
            fileObj.put("path", remotePath);
            fileObj.put("orig_name", "chunk.wav");
            fileObj.put("mime_type", "audio/wav");
            JSONObject meta = new JSONObject();
            meta.put("_type", "gradio.FileData");
            fileObj.put("meta", meta);

            JSONArray dataArr = new JSONArray();
            dataArr.put(fileObj);
            dataArr.put(isWhisper ? "transcribe" : "ja");
            JSONObject reqObj = new JSONObject();
            reqObj.put("data", dataArr);
            byte[] reqBytes = reqObj.toString().getBytes(StandardCharsets.UTF_8);

            URL callUrl = new URL(host + "/gradio_api/call/" + endpointName);
            callConn = ProxyRouter.openConnection(callUrl, true);
            callConn.setConnectTimeout(5000);
            callConn.setReadTimeout(8000);
            callConn.setRequestMethod("POST");
            callConn.setDoOutput(true);
            callConn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            callConn.setRequestProperty("Accept", "application/json");
            callConn.setFixedLengthStreamingMode(reqBytes.length);
            OutputStream os = callConn.getOutputStream();
            try {
                os.write(reqBytes);
                os.flush();
            } finally {
                os.close();
            }

            int callCode = callConn.getResponseCode();
            if (callCode == 429) {
                return new GradioAsrResponse(false, "", true);
            }
            if (callCode < 200 || callCode >= 300) {
                return new GradioAsrResponse(false, "", false);
            }
            String callResp = readStreamUtf8(callConn.getInputStream(), 16384);
            JSONObject callJson = new JSONObject(callResp);
            eventId = callJson.optString("event_id", "").trim();
            if (eventId.isEmpty()) {
                return new GradioAsrResponse(false, "", false);
            }
        } catch (Exception ignored) {
            return new GradioAsrResponse(false, "", false);
        } finally {
            if (callConn != null) callConn.disconnect();
        }

        HttpURLConnection sseConn = null;
        try {
            URL sseUrl = new URL(host + "/gradio_api/call/" + endpointName + "/" + eventId);
            sseConn = ProxyRouter.openConnection(sseUrl, true);
            sseConn.setConnectTimeout(5000);
            sseConn.setReadTimeout(14000);
            sseConn.setRequestMethod("GET");
            sseConn.setRequestProperty("Accept", "text/event-stream");

            int sseCode = sseConn.getResponseCode();
            if (sseCode == 429) {
                return new GradioAsrResponse(false, "", true);
            }
            if (sseCode < 200 || sseCode >= 300) {
                return new GradioAsrResponse(false, "", false);
            }

            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(sseConn.getInputStream(), StandardCharsets.UTF_8)
            );
            try {
                String lastEvent = "";
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.startsWith("event:")) {
                        lastEvent = line.substring(6).trim();
                    } else if (line.startsWith("data:")) {
                        String payload = line.substring(5).trim();
                        if ("complete".equals(lastEvent)) {
                            if (payload.startsWith("[")) {
                                JSONArray arr = new JSONArray(payload);
                                String text = arr.length() > 0 ? arr.optString(0, "") : "";
                                return new GradioAsrResponse(true, text, false);
                            }
                            return new GradioAsrResponse(true, payload, false);
                        } else if ("error".equals(lastEvent)) {
                            String low = payload.toLowerCase(Locale.ROOT);
                            boolean quota = low.contains("quota")
                                    || low.contains("exceeded")
                                    || low.contains("rate")
                                    || low.contains("429")
                                    || low.contains("limit")
                                    || low.contains("gpu");
                            return new GradioAsrResponse(false, "", quota);
                        }
                    }
                }
            } finally {
                reader.close();
            }
        } catch (Exception ignored) {
            return new GradioAsrResponse(false, "", false);
        } finally {
            if (sseConn != null) sseConn.disconnect();
        }
        return new GradioAsrResponse(false, "", false);
    }

    private static String uploadWavToGradio(String host, byte[] wavBytes) {
        HttpURLConnection conn = null;
        try {
            String boundary = "----StreamForgeWav" + System.currentTimeMillis();
            byte[] headerPart = ("--" + boundary + "\r\n"
                    + "Content-Disposition: form-data; name=\"files\"; filename=\"chunk.wav\"\r\n"
                    + "Content-Type: audio/wav\r\n\r\n").getBytes(StandardCharsets.UTF_8);
            byte[] footerPart = ("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8);

            URL url = new URL(host + "/gradio_api/upload");
            conn = ProxyRouter.openConnection(url, true);
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(8000);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
            conn.setRequestProperty("Accept", "application/json");
            conn.setFixedLengthStreamingMode(headerPart.length + wavBytes.length + footerPart.length);

            OutputStream os = conn.getOutputStream();
            try {
                os.write(headerPart);
                os.write(wavBytes);
                os.write(footerPart);
                os.flush();
            } finally {
                os.close();
            }

            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) return null;
            String body = readStreamUtf8(conn.getInputStream(), 16384).trim();
            if (!body.startsWith("[")) return null;
            JSONArray arr = new JSONArray(body);
            return arr.length() > 0 ? arr.optString(0, "").trim() : null;
        } catch (Exception ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String cleanCloudAsrJapanese(String raw) {
        String text = SherpaLocalRecognizer.stripSubtitlePunctuation(raw);
        if (text.isEmpty()) return "";

        String low = text.toLowerCase(Locale.ROOT);
        if (low.contains("subtitles by")
                || low.contains("amara")
                || low.contains("thank you for watching")
                || low.contains("thanks for watching")
                || text.contains("ご視聴ありがとう")
                || text.contains("チャンネル登録")) {
            return "";
        }

        String meaningful = NON_CONTENT_PUNCT_PATTERN.matcher(text).replaceAll("");
        if (meaningful.length() <= 1) {
            return "";
        }
        return text;
    }

    private static CloudResult postCloudTranscribe(String endpoint, byte[] pcm16Le, String prevContext) {
        HttpURLConnection conn = null;
        try {
            byte[] wav = wrapPcm16AsWav(pcm16Le, TARGET_SAMPLE_RATE);
            String b64 = Base64.encodeToString(wav, Base64.NO_WRAP);
            JSONObject payload = new JSONObject();
            payload.put("audioBase64", b64);
            payload.put("mimeType", "audio/wav");
            if (prevContext != null && !prevContext.isEmpty()) {
                payload.put("prevContext", prevContext.length() > 80 ? prevContext.substring(0, 80) : prevContext);
            }
            byte[] bodyBytes = payload.toString().getBytes(StandardCharsets.UTF_8);

            URL url = new URL(endpoint);
            conn = ProxyRouter.openConnection(url, true);
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(12000);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("Accept", "application/json");
            conn.setFixedLengthStreamingMode(bodyBytes.length);
            OutputStream os = conn.getOutputStream();
            try {
                os.write(bodyBytes);
                os.flush();
            } finally {
                os.close();
            }

            int code = conn.getResponseCode();
            InputStream stream = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            String respText = readStreamUtf8(stream, 65536);
            JSONObject obj = respText.trim().startsWith("{") ? new JSONObject(respText) : new JSONObject();
            if (code < 200 || code >= 300) {
                String err = obj.optString("error", "云端字幕服务异常 (HTTP " + code + ")");
                return new CloudResult("", "", err, "");
            }
            String ja = cleanCloudAsrJapanese(obj.optString("ja", ""));
            String zh = SherpaLocalRecognizer.stripSubtitlePunctuation(obj.optString("zh", ""));
            return new CloudResult(ja, zh, "", "");
        } catch (Exception ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static byte[] wrapPcm16AsWav(byte[] pcm16Le, int sampleRate) {
        int dataLen = pcm16Le.length;
        int totalLen = 44 + dataLen;
        byte[] wav = new byte[totalLen];
        ByteBuffer header = ByteBuffer.wrap(wav, 0, 44).order(ByteOrder.LITTLE_ENDIAN);
        header.put((byte) 'R').put((byte) 'I').put((byte) 'F').put((byte) 'F');
        header.putInt(36 + dataLen);
        header.put((byte) 'W').put((byte) 'A').put((byte) 'V').put((byte) 'E');
        header.put((byte) 'f').put((byte) 'm').put((byte) 't').put((byte) ' ');
        header.putInt(16); // PCM subchunk size
        header.putShort((short) 1); // PCM format
        header.putShort((short) 1); // Mono
        header.putInt(sampleRate);
        header.putInt(sampleRate * 2); // ByteRate
        header.putShort((short) 2); // BlockAlign
        header.putShort((short) 16); // BitsPerSample
        header.put((byte) 'd').put((byte) 'a').put((byte) 't').put((byte) 'a');
        header.putInt(dataLen);
        System.arraycopy(pcm16Le, 0, wav, 44, dataLen);
        return wav;
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    public static final String TRANSLATE_MODE_AUTO = "auto";
    public static final String TRANSLATE_MODE_MYMEMORY = "mymemory";
    public static final String TRANSLATE_MODE_CUSTOM = "custom";

    private static volatile String translateProviderMode = TRANSLATE_MODE_AUTO;
    private static volatile String customTranslateEndpoint = "";
    private static volatile String customTranslateApiKey = "";

    public static void setTranslationConfig(String mode, String customEndpoint, String apiKey) {
        if (TRANSLATE_MODE_MYMEMORY.equalsIgnoreCase(mode)) {
            translateProviderMode = TRANSLATE_MODE_MYMEMORY;
        } else if (TRANSLATE_MODE_CUSTOM.equalsIgnoreCase(mode)) {
            translateProviderMode = TRANSLATE_MODE_CUSTOM;
        } else {
            translateProviderMode = TRANSLATE_MODE_AUTO;
        }
        customTranslateEndpoint = customEndpoint != null ? customEndpoint.trim() : "";
        customTranslateApiKey = apiKey != null ? apiKey.trim() : "";
    }

    public static String getTranslationProviderMode() {
        return translateProviderMode;
    }

    public static String testCloudTranslation(String sampleJa) {
        if (sampleJa == null || sampleJa.trim().isEmpty()) return "";
        return translateJaToZh(sampleJa.trim());
    }

    private static String translateJaToZh(String jaText) {
        if (jaText == null || jaText.trim().isEmpty()) return "";
        String mode = translateProviderMode;
        if (TRANSLATE_MODE_CUSTOM.equals(mode) && !customTranslateEndpoint.isEmpty()) {
            String customRes = translateViaCustomApi(jaText, customTranslateEndpoint, customTranslateApiKey);
            if (customRes != null && !customRes.isEmpty()) {
                return SherpaLocalRecognizer.stripSubtitlePunctuation(customRes);
            }
        }
        if (TRANSLATE_MODE_MYMEMORY.equals(mode)) {
            String mm = translateViaMyMemory(jaText);
            if (mm != null && !mm.isEmpty()) {
                return SherpaLocalRecognizer.stripSubtitlePunctuation(mm);
            }
            String gtxFallback = translateViaGoogleGtx(jaText);
            return gtxFallback != null ? SherpaLocalRecognizer.stripSubtitlePunctuation(gtxFallback) : "";
        }
        String gtx = translateViaGoogleGtx(jaText);
        if (gtx != null && !gtx.isEmpty()) {
            return SherpaLocalRecognizer.stripSubtitlePunctuation(gtx);
        }
        String mm = translateViaMyMemory(jaText);
        return mm != null ? SherpaLocalRecognizer.stripSubtitlePunctuation(mm) : "";
    }

    private static String translateViaCustomApi(String jaText, String endpoint, String apiKey) {
        HttpURLConnection conn = null;
        try {
            if (!endpoint.startsWith("http://") && !endpoint.startsWith("https://")) return null;
            URL url = new URL(endpoint);
            conn = ProxyRouter.openConnection(url, true);
            conn.setConnectTimeout(4000);
            conn.setReadTimeout(6000);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setRequestProperty("Accept", "application/json");
            if (apiKey != null && !apiKey.isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + apiKey);
            }
            JSONObject payload = new JSONObject();
            payload.put("q", jaText);
            payload.put("text", jaText);
            payload.put("source", "ja");
            payload.put("target", "zh");
            payload.put("format", "text");
            if (apiKey != null && !apiKey.isEmpty()) {
                payload.put("api_key", apiKey);
            }
            byte[] bytes = payload.toString().getBytes(StandardCharsets.UTF_8);
            java.io.OutputStream os = conn.getOutputStream();
            os.write(bytes);
            os.flush();
            os.close();
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) return null;
            String body = readStreamUtf8(conn.getInputStream(), 65536);
            JSONObject obj = new JSONObject(body);
            String res = obj.optString("translatedText", "");
            if (res.isEmpty()) res = obj.optString("translation", "");
            if (res.isEmpty()) res = obj.optString("result", "");
            if (res.isEmpty()) res = obj.optString("text", "");
            if (res.isEmpty()) {
                JSONArray arr = obj.optJSONArray("translations");
                if (arr != null && arr.length() > 0) {
                    JSONObject first = arr.optJSONObject(0);
                    if (first != null) res = first.optString("text", "");
                }
            }
            return res.trim().isEmpty() ? null : res.trim();
        } catch (Exception ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String translateViaGoogleGtx(String jaText) {
        HttpURLConnection conn = null;
        try {
            String q = URLEncoder.encode(jaText, "UTF-8");
            URL url = new URL("https://translate.googleapis.com/translate_a/single?client=gtx&sl=ja&tl=zh-CN&dt=t&q=" + q);
            conn = ProxyRouter.openConnection(url, true);
            conn.setConnectTimeout(3500);
            conn.setReadTimeout(4500);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36");
            conn.setRequestProperty("Accept", "application/json,*/*");
            if (conn.getResponseCode() != 200) return null;
            String body = readStreamUtf8(conn.getInputStream(), 65536);
            JSONArray root = new JSONArray(body);
            JSONArray sentences = root.optJSONArray(0);
            if (sentences == null) return null;
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < sentences.length(); i++) {
                JSONArray seg = sentences.optJSONArray(i);
                if (seg != null) {
                    String piece = seg.optString(0, "");
                    if (!piece.isEmpty()) out.append(piece);
                }
            }
            return out.toString().trim();
        } catch (Exception ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String translateViaMyMemory(String jaText) {
        HttpURLConnection conn = null;
        try {
            String q = URLEncoder.encode(jaText, "UTF-8");
            URL url = new URL("https://api.mymemory.translated.net/get?q=" + q + "&langpair=ja|zh-CN");
            conn = ProxyRouter.openConnection(url, true);
            conn.setConnectTimeout(3500);
            conn.setReadTimeout(4500);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("Accept", "application/json");
            if (conn.getResponseCode() != 200) return null;
            String body = readStreamUtf8(conn.getInputStream(), 65536);
            JSONObject obj = new JSONObject(body);
            JSONObject rd = obj.optJSONObject("responseData");
            if (rd == null) return null;
            String translated = rd.optString("translatedText", "").trim();
            if (translated.isEmpty() || translated.toUpperCase(Locale.US).contains("MYMEMORY WARNING")) {
                return null;
            }
            return translated;
        } catch (Exception ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String readStreamUtf8(InputStream is, int maxBytes) throws IOException {
        if (is == null) return "";
        BufferedInputStream bis = new BufferedInputStream(is);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[2048];
        int total = 0;
        int n;
        while (total < maxBytes && (n = bis.read(buf, 0, Math.min(buf.length, maxBytes - total))) != -1) {
            bos.write(buf, 0, n);
            total += n;
        }
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    /**
     * Pass-through Media3 AudioProcessor that taps ExoPlayer's decoded 16-bit PCM
     * stream without altering playback audio, blocking, or opening the microphone.
     * Downsamples to 16kHz mono on-the-fly ONLY when captureEnabled == true.
     */
    @UnstableApi
    public final class TapAudioProcessor extends BaseAudioProcessor {
        private volatile boolean captureEnabled = false;
        private volatile long anchorMediaPosMs = -1L;
        private volatile long anchorWallMs = 0L;
        private volatile boolean anchorPlaying = false;
        private double cursorMediaPosMs = -1.0;
        private int inSampleRate = 48000;
        private int inChannels = 2;
        private double resamplePos = 0.0;

        public void setCaptureEnabled(boolean on) {
            this.captureEnabled = on;
            if (!on) {
                pcmQueue.clear();
                cursorMediaPosMs = -1.0;
            }
        }

        public void updateMediaClockAnchor(long posMs, boolean playing) {
            if (posMs >= 0L) {
                this.anchorMediaPosMs = posMs;
                this.anchorWallMs = System.currentTimeMillis();
                this.anchorPlaying = playing;
            }
        }

        @Override
        protected AudioFormat onConfigure(AudioFormat inputAudioFormat) throws UnhandledAudioFormatException {
            if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
                throw new UnhandledAudioFormatException(inputAudioFormat);
            }
            inSampleRate = inputAudioFormat.sampleRate > 0 ? inputAudioFormat.sampleRate : 48000;
            inChannels = Math.max(1, inputAudioFormat.channelCount);
            resamplePos = 0.0;
            cursorMediaPosMs = -1.0;
            return inputAudioFormat;
        }

        @Override
        public void queueInput(ByteBuffer inputBuffer) {
            int remaining = inputBuffer.remaining();
            if (remaining <= 0) return;

            if (captureEnabled && enabled && !released) {
                try {
                    tapDownsample16kMono(inputBuffer.duplicate());
                } catch (Throwable ignored) {
                    // Never disrupt ExoPlayer's audio render thread
                }
            }

            ByteBuffer out = replaceOutputBuffer(remaining);
            out.put(inputBuffer);
            out.flip();
        }

        @Override
        protected void onFlush() {
            resamplePos = 0.0;
            cursorMediaPosMs = -1.0;
        }

        @Override
        protected void onReset() {
            resamplePos = 0.0;
            cursorMediaPosMs = -1.0;
        }

        private void tapDownsample16kMono(ByteBuffer dup) {
            dup.order(ByteOrder.LITTLE_ENDIAN);
            int bytesPerFrame = inChannels * 2;
            int totalFrames = dup.remaining() / bytesPerFrame;
            if (totalFrames <= 0) return;

            int basePos = dup.position();
            byte[] outBytes;
            int outByteIdx = 0;
            double sumSq = 0.0;
            int sampleCount = 0;

            // Fast integer 3:1 anti-aliased decimation path for standard 48kHz video streams
            if (inSampleRate == 48000 && (inChannels == 2 || inChannels == 1)) {
                int outSamples = totalFrames / 3;
                if (outSamples <= 0) return;
                outBytes = new byte[outSamples * 2];
                if (inChannels == 2) {
                    for (int s = 0; s < outSamples; s++) {
                        int off = basePos + (s * 12);
                        int sum = dup.getShort(off) + dup.getShort(off + 2)
                                + dup.getShort(off + 4) + dup.getShort(off + 6)
                                + dup.getShort(off + 8) + dup.getShort(off + 10);
                        int mono = sum / 6;
                        if (mono > 32767) mono = 32767;
                        else if (mono < -32768) mono = -32768;
                        outBytes[outByteIdx++] = (byte) (mono & 0xFF);
                        outBytes[outByteIdx++] = (byte) ((mono >> 8) & 0xFF);
                        sumSq += (double) mono * (double) mono;
                        sampleCount++;
                    }
                } else {
                    for (int s = 0; s < outSamples; s++) {
                        int off = basePos + (s * 6);
                        int mono = (dup.getShort(off) + dup.getShort(off + 2) + dup.getShort(off + 4)) / 3;
                        if (mono > 32767) mono = 32767;
                        else if (mono < -32768) mono = -32768;
                        outBytes[outByteIdx++] = (byte) (mono & 0xFF);
                        outBytes[outByteIdx++] = (byte) ((mono >> 8) & 0xFF);
                        sumSq += (double) mono * (double) mono;
                        sampleCount++;
                    }
                }
                resamplePos = 0.0;
            } else {
                double step = (double) inSampleRate / (double) TARGET_SAMPLE_RATE;
                if (step <= 0.0) step = 1.0;

                int estimatedOut = Math.max(1, (int) Math.ceil(totalFrames / step) + 2);
                outBytes = new byte[estimatedOut * 2];

                double pos = resamplePos;
                while (pos < totalFrames) {
                    int startFrame = (int) pos;
                    int endFrame = Math.min(totalFrames, Math.max(startFrame + 1, (int) Math.floor(pos + step)));
                    long acc = 0L;
                    int count = 0;
                    for (int f = startFrame; f < endFrame; f++) {
                        int offset = basePos + f * bytesPerFrame;
                        int mixed = 0;
                        for (int ch = 0; ch < inChannels; ch++) {
                            mixed += dup.getShort(offset + ch * 2);
                        }
                        acc += (mixed / inChannels);
                        count++;
                    }
                    int mono = count > 0 ? (int) (acc / count) : 0;
                    if (mono > 32767) mono = 32767;
                    else if (mono < -32768) mono = -32768;

                    if (outByteIdx + 1 < outBytes.length) {
                        outBytes[outByteIdx++] = (byte) (mono & 0xFF);
                        outBytes[outByteIdx++] = (byte) ((mono >> 8) & 0xFF);
                    }
                    sumSq += (double) mono * (double) mono;
                    sampleCount++;
                    pos += step;
                }
                resamplePos = pos - totalFrames;
                if (resamplePos < 0.0) resamplePos = 0.0;
            }

            if (outByteIdx <= 0 || sampleCount <= 0) return;

            double rms = Math.sqrt(sumSq / sampleCount);
            long now = System.currentTimeMillis();
            if (rms >= VAD_RMS_THRESHOLD) {
                lastSpeechAtMs = now;
            }

            long anchorPos = this.anchorMediaPosMs;
            long estAnchorPos = anchorPos;
            if (anchorPos >= 0L && this.anchorPlaying) {
                long elapsed = Math.max(0L, now - this.anchorWallMs);
                if (elapsed < 1200L) {
                    estAnchorPos = anchorPos + elapsed;
                }
            }
            if (cursorMediaPosMs < 0.0 && estAnchorPos >= 0L) {
                cursorMediaPosMs = estAnchorPos;
            } else if (estAnchorPos >= 0L && Math.abs(cursorMediaPosMs - estAnchorPos) > 420.0) {
                cursorMediaPosMs = estAnchorPos;
            }
            long frameMediaPosMs = cursorMediaPosMs >= 0.0 ? Math.round(cursorMediaPosMs) : -1L;
            double frameDurMs = ((double) totalFrames * 1000.0) / (double) Math.max(8000, inSampleRate);
            if (cursorMediaPosMs >= 0.0) {
                cursorMediaPosMs += frameDurMs;
            }

            byte[] exact = (outByteIdx == outBytes.length) ? outBytes : new byte[outByteIdx];
            if (exact != outBytes) {
                System.arraycopy(outBytes, 0, exact, 0, outByteIdx);
            }
            // Gate extended low-energy background hum to pure silence to lower NPU/CPU load & avoid hallucinations
            if (rms < VAD_RMS_THRESHOLD && (now - lastSpeechAtMs) > VAD_HANGOVER_MS) {
                Arrays.fill(exact, (byte) 0);
            }

            PcmFrame frame = new PcmFrame(exact, rms, now, frameMediaPosMs);
            // Never block ExoPlayer audio thread: drop oldest stale frame if queue fills
            if (!pcmQueue.offer(frame)) {
                pcmQueue.poll();
                pcmQueue.offer(frame);
            }
        }
    }
}
