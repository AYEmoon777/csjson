import {
  forwardRef,
  useCallback,
  useEffect,
  useImperativeHandle,
  useLayoutEffect,
  useRef,
  useState,
  type ReactNode,
} from 'react';
import { createPortal } from 'react-dom';
import Hls from 'hls.js';
import {
  Activity,
  AlertTriangle,
  AppWindow,
  Captions,
  Check,
  ChevronDown,
  Cloud,
  Copy,
  Cpu,
  Download,
  ExternalLink,
  FastForward,
  Layers,
  Loader2,
  Lock,
  Maximize2,
  Minimize2,
  Music2,
  Pause,
  Play,
  Rewind,
  RotateCw,
  ScrollText,
  Settings2,
  Sparkles,
  Timer,
  Trash2,
  Unlock,
  Volume2,
  VolumeX,
  Wifi,
  X,
  Zap,
} from 'lucide-react';
import { apiUrl, clearApiBaseUrl, getApiBaseUrl, setApiBaseUrl } from '../lib/api';
import {
  createCapacitorHlsLoaderClass,
  getNativeHttpClient,
} from '../lib/hlsNativeBridge';
import {
  appendSubtitleHistory,
  loadSubtitlePrefs,
  normalizeSubtitleLine,
  resolveAutoSubtitlePlan,
  saveSubtitlePrefs,
  startWebVideoSubtitleTap,
  type AsrLanguage,
  type AsrSyncStrategy,
  type AsrVadMode,
  type IngestedMediaSegment,
  type OpenAsrQuant,
  type SenseVoicePrecision,
  type SubtitleActiveEngine,
  type SubtitleCloudProvider,
  type SubtitleDisplayMode,
  type SubtitleEnginePref,
  type SubtitleEntry,
  type SubtitleFontSize,
  type SubtitleLocalModel,
  type TinyAsrDecodeMode,
  type WebSubtitleTapController,
} from '../lib/liveSubtitle';
import {
  ASR_LANGUAGE_OPTIONS,
  ASR_SYNC_STRATEGY_OPTIONS,
  ASR_VAD_OPTIONS,
  LOCAL_ASR_MODEL_CATALOG,
  OPENASR_QUANT_OPTIONS,
  STREAMING_CHUNK_OPTIONS,
  STREAMING_OVERLAP_OPTIONS,
  computeSyncProfilePreview,
  formatSyncOffsetLabel,
} from '../lib/asrModels';
import {
  createSolidSubtitleOverlayStore,
  type SolidSubtitleOverlayStore,
} from '../solid/subtitleOverlayIsland';
import {
  createSolidSyncTelemetryStore,
  type SolidSyncTelemetryStore,
} from '../solid/telemetryStripIsland';
import { SolidSubtitleOverlayHost, SolidSyncTelemetryHost } from '../solid/SolidIsland';
import {
  PlayerNetworkStatsHud,
  type NetworkHealthLevel,
} from './PlayerNetworkStatsHud';
import {
  controlNativeFloatingPip,
  getNativeOverlayStatus,
  isNativeAsrControlAvailable,
  isNativeFloatingPipAvailable,
  isNativeLocalProxyAvailable,
  isNativeSeamlessDockAvailable,
  isNativeSubtitleTranscribeAvailable,
  manageNativeSubtitleModel,
  openNativeAsrControlPanel,
  openNativeBrowser,
  proxyAwareFetch,
  registerLocalStreamProxy,
  revealNativeFloatingPip,
  setNativeFloatingPipMode,
  setNativeFloatingPipMuted,
  setNativeFloatingPipSubtitle,
  setNativeScreenOrientation,
  startNativeFloatingPip,
  stopNativeFloatingPip,
  updateNativeFloatingPipBounds,
  type NativeDockRect,
} from '../lib/nativeBrowser';
import { loadSavedUpdateRepo } from '../lib/appUpdater';
import { inferPlaybackStreamType } from '../lib/streamLinkProfile';
import {
  buildWebViewDecodeErrorMessage,
  formatContainerDisplayLabel,
  formatHumanFileSize,
  isWebViewUnsupportedContainer,
  probeLoopbackStreamContainer,
  shouldProactivelySniffStreamContainer,
  type StreamContainerType,
} from '../lib/streamContainer';
import {
  applyRubberBandRect,
  clamp01,
  clampPipRect,
  computeCompanionListMotion,
  computePortraitFullscreenFrame,
  computeYoutubeTransitionFrame,
  formatAspectRatioLabel,
  getDefaultPipRect,
  getMiniPipBounds,
  getTopBarBottomOffset,
  getYoutubeExpandedRect,
  hasPlayerCrossedScreenCenter,
  sanitizeAspectRatio,
  stepDampedSpring,
  type PipRect,
} from '../lib/pipGeometry';
import type { CapturedStreamHeaders } from '../types/cloudstream';

export interface PlaybackPreviewPlayerHandle {
  setPortraitPullProgress: (progress: number) => void;
  releasePortraitPull: (velocityYPerMs: number) => void;
  enterFullscreen: (mode?: 'landscape_fs' | 'portrait_fs') => void;
  exitFullscreen: () => void;
  minimize: () => void;
  expand: () => void;
}

export interface YoutubeCinemaBackdropStyle {
  backdropOpacity: number;
  sheetTranslateY: number;
  sheetScale: number;
  sheetOpacity: number;
  sheetPointerEvents: 'auto' | 'none';
  topCurtainOffset: number;
  topPx: number;
  portraitProgress: number;
}

interface PlaybackPreviewPlayerProps {
  src: string;
  rawUrl?: string;
  streamType: 'hls' | 'mp4' | 'dash';
  title: string;
  requestHeaders?: CapturedStreamHeaders;
  embedUrl?: string;
  pageUrl?: string;
  useProxy?: boolean;
  globalProxyEnabled?: boolean;
  initialSeekSeconds?: number;
  forceFloating?: boolean;
  pinnedFloating?: boolean;
  onFloatingChange?: (floating: boolean, source: 'user' | 'auto') => void;
  onInlineHeightChange?: (heightPx: number) => void;
  dockSyncKey?: string;
  onExitAutoFloating?: () => void;
  youtubeMode?: boolean;
  youtubeMinimized?: boolean;
  youtubeTopOffset?: number;
  youtubeEnterNonce?: number;
  youtubeOriginRect?: { x: number; y: number; width: number; height: number } | null;
  onYoutubeMinimizedChange?: (minimized: boolean) => void;
  onYoutubeCompanionStyle?: (style: {
    translateY: number;
    opacity: number;
    pointerEvents: 'auto' | 'none';
    topPx: number;
    progress: number;
    liveBottomPx?: number;
    expandedBottomPx?: number;
  }) => void;
  onYoutubeCinemaBackdrop?: (style: YoutubeCinemaBackdropStyle) => void;
  onViewModeChange?: (mode: 'docked' | 'mini' | 'portrait_fs' | 'landscape_fs') => void;
  onPlaybackProgress?: (info: {
    currentTimeSeconds: number;
    durationSeconds: number;
    videoWidth?: number;
    videoHeight?: number;
  }) => void;
  onPlaybackReady?: (info: {
    durationSeconds: number;
    videoWidth?: number;
    videoHeight?: number;
  }) => void;
  onPlaybackError?: (errorMessage: string) => void;
  onReSniff?: () => void;
  onOpenEmbed?: () => void;
  pendingMode?: boolean;
  pendingPhase?: 'sniffing' | 'verifying' | 'error';
  pendingStatusText?: string;
  pendingPosterUrl?: string;
  pendingPosterNode?: ReactNode;
  onPendingRetry?: () => void;
  onPendingOpenBrowser?: () => void;
  onClose: () => void;
}

const PIP_WIDTH_STORAGE_KEY = 'sf_pip_preferred_width';

function loadPreferredPipWidth(): number | null {
  try {
    const raw = window.localStorage.getItem(PIP_WIDTH_STORAGE_KEY);
    if (!raw) return null;
    const n = Number(raw);
    return Number.isFinite(n) && n >= 160 ? n : null;
  } catch {
    return null;
  }
}

function savePreferredPipWidth(width: number): void {
  try {
    window.localStorage.setItem(PIP_WIDTH_STORAGE_KEY, String(Math.round(width)));
  } catch {
    // ignore storage quota errors
  }
}

function getViewportSize() {
  return {
    width: typeof window !== 'undefined' ? window.innerWidth : 390,
    height: typeof window !== 'undefined' ? window.innerHeight : 844,
  };
}

function formatDurationMs(ms: number): string {
  const totalSec = Math.max(0, Math.floor(ms / 1000));
  const h = Math.floor(totalSec / 3600);
  const m = Math.floor((totalSec % 3600) / 60);
  const s = totalSec % 60;
  const pad = (n: number) => String(n).padStart(2, '0');
  return h > 0 ? `${h}:${pad(m)}:${pad(s)}` : `${pad(m)}:${pad(s)}`;
}

export const PlaybackPreviewPlayer = forwardRef<
  PlaybackPreviewPlayerHandle,
  PlaybackPreviewPlayerProps
>(function PlaybackPreviewPlayer(
  {
    src,
    rawUrl,
    streamType,
    title,
    requestHeaders,
    embedUrl,
    pageUrl,
    useProxy = true,
    globalProxyEnabled = false,
    initialSeekSeconds,
    forceFloating,
    pinnedFloating = false,
    onFloatingChange,
    onInlineHeightChange,
    dockSyncKey,
    onExitAutoFloating,
    youtubeMode = false,
    youtubeMinimized = false,
    youtubeTopOffset,
    youtubeEnterNonce,
    youtubeOriginRect,
    onYoutubeMinimizedChange,
    onYoutubeCompanionStyle,
    onYoutubeCinemaBackdrop,
    onViewModeChange,
    onPlaybackProgress,
    onPlaybackReady,
    onPlaybackError,
    onReSniff,
    onOpenEmbed,
    pendingMode = false,
    pendingPhase = 'sniffing',
    pendingStatusText,
    pendingPosterUrl,
    pendingPosterNode,
    onPendingRetry,
    onPendingOpenBrowser,
    onClose,
  },
  ref
) {
  const cardRef = useRef<HTMLDivElement | null>(null);
  const fullscreenStageRef = useRef<HTMLDivElement | null>(null);
  const videoWrapRef = useRef<HTMLDivElement | null>(null);
  const videoRef = useRef<HTMLVideoElement | null>(null);

  const [status, setStatus] = useState<'loading' | 'ready' | 'error'>('loading');
  const [errorMsg, setErrorMsg] = useState<string | null>(null);
  const [copiedInfo, setCopiedInfo] = useState(false);
  const [retryNonce, setRetryNonce] = useState(0);

  const [isMuted, setIsMuted] = useState(false);
  const [isPlaying, setIsPlaying] = useState(false);
  const [isFloating, setIsFloating] = useState(Boolean(forceFloating));
  const [isFullscreen, setIsFullscreen] = useState(false);
  const [orientationMode, setOrientationMode] = useState<'auto' | 'landscape' | 'portrait'>('auto');
  const [isSystemPip, setIsSystemPip] = useState(false);
  const [isPhoneOverlayActive, setIsPhoneOverlayActive] = useState(false);
  const [phoneOverlayStarting, setPhoneOverlayStarting] = useState(false);
  const [overlayHint, setOverlayHint] = useState<string | null>(null);
  const [videoDims, setVideoDims] = useState<{ w: number; h: number }>({ w: 0, h: 0 });
  const [resizeIndicator, setResizeIndicator] = useState<string | null>(null);
  const [nativeOverlayPerm, setNativeOverlayPerm] = useState<boolean | null>(null);
  const [nativePosMs, setNativePosMs] = useState(0);
  const [nativeDurMs, setNativeDurMs] = useState(0);
  const [nativeSeeking, setNativeSeeking] = useState(false);
  const [nativeBuffering, setNativeBuffering] = useState(false);
  const [webPosSec, setWebPosSec] = useState(0);
  const [webDurSec, setWebDurSec] = useState(0);
  const [webIsLive, setWebIsLive] = useState(false);
  const [isWebBuffering, setIsWebBuffering] = useState(false);
  const [webFirstFrameReady, setWebFirstFrameReady] = useState(false);
  const [controlsVisible, setControlsVisible] = useState(false);
  const [seekFeedback, setSeekFeedback] = useState<{
    side: 'left' | 'right';
    totalDelta: number;
    pulseId: number;
  } | null>(null);
  const [usingWebViewRelay, setUsingWebViewRelay] = useState(false);

  const seekComboRef = useRef<{
    side: 'left' | 'right';
    baseSec: number;
    totalDelta: number;
    commitTimer: number | null;
    fadeTimer: number | null;
  } | null>(null);
  const miniTapTimerRef = useRef<number | null>(null);
  const zoneTapRef = useRef<{
    timer: number | null;
    lastTime: number;
    lastZone: 'left' | 'center' | 'right' | null;
  }>({ timer: null, lastTime: 0, lastZone: null });
  const lastHandledEnterNonceRef = useRef<number>(0);

  // Real-time Japanese -> Chinese dual subtitle state
  const [subtitleEnabled, setSubtitleEnabled] = useState(false);
  const [showSubtitlePanel, setShowSubtitlePanel] = useState(false);
  const [subtitleMode, setSubtitleMode] = useState<SubtitleDisplayMode>(
    () => loadSubtitlePrefs().mode
  );
  const [subtitleFontSize, setSubtitleFontSize] = useState<SubtitleFontSize>(
    () => loadSubtitlePrefs().fontSize
  );
  const [subtitleEnginePref, setSubtitleEnginePref] = useState<SubtitleEnginePref>(
    () => loadSubtitlePrefs().enginePref
  );
  const [subtitleCloudProvider, setSubtitleCloudProvider] = useState<SubtitleCloudProvider>(
    () => loadSubtitlePrefs().cloudProvider
  );
  const [subtitleSyncEnabled, setSubtitleSyncEnabled] = useState<boolean>(
    () => loadSubtitlePrefs().syncEnabled
  );
  const [subtitleKaraokeEnabled, setSubtitleKaraokeEnabled] = useState<boolean>(
    () => loadSubtitlePrefs().karaokeEnabled
  );
  const [subtitleLocalModel, setSubtitleLocalModel] = useState<SubtitleLocalModel>(
    () => loadSubtitlePrefs().localModel
  );
  const [senseVoicePrecision, setSenseVoicePrecision] = useState<SenseVoicePrecision>(
    () => loadSubtitlePrefs().senseVoicePrecision
  );
  const [tinyAsrDecodeMode, setTinyAsrDecodeMode] = useState<TinyAsrDecodeMode>(
    () => loadSubtitlePrefs().tinyAsrDecodeMode
  );
  const [openAsrQuant, setOpenAsrQuant] = useState<OpenAsrQuant>(
    () => loadSubtitlePrefs().openAsrQuant
  );
  const [asrLanguage, setAsrLanguage] = useState<AsrLanguage>(
    () => loadSubtitlePrefs().asrLanguage
  );
  const [asrUseItn, setAsrUseItn] = useState<boolean>(
    () => loadSubtitlePrefs().asrUseItn
  );
  const [asrThreads, setAsrThreads] = useState<number>(
    () => loadSubtitlePrefs().asrThreads
  );
  const [vadMode, setVadMode] = useState<AsrVadMode>(
    () => loadSubtitlePrefs().vadMode
  );
  const [streamingChunkMs, setStreamingChunkMs] = useState<number>(
    () => loadSubtitlePrefs().streamingChunkMs
  );
  const [streamingOverlapMs, setStreamingOverlapMs] = useState<number>(
    () => loadSubtitlePrefs().streamingOverlapMs
  );
  const [syncStrategy, setSyncStrategy] = useState<AsrSyncStrategy>(
    () => loadSubtitlePrefs().syncStrategy
  );
  const [syncOffsetMs, setSyncOffsetMs] = useState<number>(
    () => loadSubtitlePrefs().syncOffsetMs
  );
  const [animeCustomUrl, setAnimeCustomUrl] = useState<string>(
    () => loadSubtitlePrefs().animeCustomUrl
  );
  const [animeActionNotice, setAnimeActionNotice] = useState<{
    tone: 'info' | 'warn' | 'ok';
    text: string;
    actionUrl?: string;
  } | null>(null);
  const [animeExporting, setAnimeExporting] = useState(false);
  const animeExportPollRef = useRef<number | null>(null);
  const [showAdvancedAsrTuning, setShowAdvancedAsrTuning] = useState(false);
  const [subtitleSyncLeadMs, setSubtitleSyncLeadMs] = useState(4800);
  const [subtitleMeasuredLatencyMs, setSubtitleMeasuredLatencyMs] = useState(0);
  const [subtitleMeasuredAsrMs, setSubtitleMeasuredAsrMs] = useState(0);
  const [subtitleMeasuredTranslateMs, setSubtitleMeasuredTranslateMs] = useState(0);
  const [subtitleMeasuredRtf, setSubtitleMeasuredRtf] = useState(0);
  // Fine-grained SolidJS reactive stores for 60fps KTV karaoke overlay & live ASR telemetry
  // (avoids re-rendering this large player component on every karaoke animation tick)
  const solidSubtitleStoreRef = useRef<SolidSubtitleOverlayStore | null>(null);
  if (!solidSubtitleStoreRef.current) {
    solidSubtitleStoreRef.current = createSolidSubtitleOverlayStore();
  }
  const solidTelemetryStoreRef = useRef<SolidSyncTelemetryStore | null>(null);
  if (!solidTelemetryStoreRef.current) {
    solidTelemetryStoreRef.current = createSolidSyncTelemetryStore();
  }
  const [subtitleActiveEngine, setSubtitleActiveEngine] = useState<SubtitleActiveEngine>('none');
  const [showCloudSettings, setShowCloudSettings] = useState(false);
  const [cloudBackendInput, setCloudBackendInput] = useState(() => getApiBaseUrl());
  const [cloudBackendVersion, setCloudBackendVersion] = useState(0);
  const [cloudBackendHint, setCloudBackendHint] = useState<{ ok: boolean; text: string } | null>(
    null
  );
  const [cloudTesting, setCloudTesting] = useState(false);
  const [nativeAndroidSdk, setNativeAndroidSdk] = useState(0);
  const [nativeAndroidRelease, setNativeAndroidRelease] = useState('');
  const [subtitleModelState, setSubtitleModelState] = useState({
    sherpaAvailable: true,
    downloaded: false,
    downloading: false,
    progress: 0,
    status: '',
    sizeBytes: 0,
    int8Downloaded: false,
    fp32Downloaded: false,
    int8SizeBytes: 0,
    fp32SizeBytes: 0,
    downloadingPrecision: '' as 'int8' | 'fp32' | '',
    downloadingVariant: '' as 'official' | 'anime_ja' | '',
    animeInt8Downloaded: false,
    animeFp32Downloaded: false,
    animeInt8SizeBytes: 0,
    animeFp32SizeBytes: 0,
    openAsrAvailable: false,
    openAsrLoadError: '',
    openAsrDownloaded: false,
    openAsrQ4kDownloaded: false,
    openAsrQ80Downloaded: false,
    openAsrFp16Downloaded: false,
    openAsrQ4kSizeBytes: 0,
    openAsrQ80SizeBytes: 0,
    openAsrFp16SizeBytes: 0,
    openAsrDownloading: false,
    openAsrProgress: 0,
    openAsrStatus: '',
    openAsrDownloadingQuant: '' as OpenAsrQuant | '',
    openAsrSizeBytes: 0,
    openAsrArch: '',
    openAsrThreads: 0,
    openAsrLastInferMs: 0,
    openAsrLastAvgRtf: 0,
    tinyAsrAvailable: false,
    tinyAsrDownloaded: false,
    tinyAsrDownloading: false,
    tinyAsrProgress: 0,
    tinyAsrStatus: '',
    tinyAsrSizeBytes: 0,
    tinyAsrArch: '',
    tinyAsrThreads: 0,
    tinyAsrLastInferMs: 0,
    tinyAsrLastAvgRtf: 0,
    activeProvider: '',
    activeThreads: 0,
    lastInferMs: 0,
    lastAvgRtf: 0,
    deviceRamMb: 0,
    lowRamForFp32: false,
  });
  const [confirmDeleteTarget, setConfirmDeleteTarget] = useState<string | null>(null);
  const [subtitleJa, setSubtitleJa] = useState('');
  const [subtitleZh, setSubtitleZh] = useState('');
  const [subtitleStatus, setSubtitleStatus] = useState('');
  const [subtitleEngine, setSubtitleEngine] = useState('');
  const [subtitleVisible, setSubtitleVisible] = useState(false);
  const [subtitleHistory, setSubtitleHistory] = useState<SubtitleEntry[]>([]);
  const [showSubtitleHistory, setShowSubtitleHistory] = useState(false);
  const [copiedTranscript, setCopiedTranscript] = useState(false);
  const [showNetworkStats, setShowNetworkStats] = useState(false);
  const [networkHealthLevel, setNetworkHealthLevel] = useState<NetworkHealthLevel>('probing');

  const aspectRatioRef = useRef(16 / 9);
  const prevForceFloatingRef = useRef<boolean | undefined>(forceFloating);
  const nativeFsEnteredRef = useRef(false);
  const pipRectRef = useRef<PipRect | null>(null);
  const flipPrevRectRef = useRef<DOMRect | null>(null);
  const warmupAttemptIdRef = useRef(0);
  const hlsRef = useRef<Hls | null>(null);
  const hlsInitSegmentRef = useRef<Uint8Array | null>(null);
  const hlsSegmentCacheRef = useRef<IngestedMediaSegment[]>([]);
  const localMp4ProxyUrlRef = useRef<string | null>(null);
  const isPhoneOverlayActiveRef = useRef(false);
  const suppressNativeMuteEchoRef = useRef(false);
  const nativeDockedStartedRef = useRef(false);
  const boundsRafRef = useRef<number | null>(null);
  const syncBurstRafRef = useRef<number | null>(null);
  const lastSentDockKeyRef = useRef<string>('');
  const lastReportedInlineHRef = useRef(0);
  const nativeSeekingRef = useRef(false);
  const nativeSeekHoldUntilRef = useRef(0);
  const suppressBufferingUiUntilRef = useRef(0);
  const webRebufferTimerRef = useRef<number | null>(null);
  const nativeBufferingTimerRef = useRef<number | null>(null);
  const lastPlayedPosMsRef = useRef(0);
  const lastStreamKeyRef = useRef('');
  const lastReportedPosSecRef = useRef(0);
  const lastReportedDurSecRef = useRef(0);
  const lastReportedDimsRef = useRef<{ w: number; h: number }>({ w: 0, h: 0 });
  const lastReportAtMsRef = useRef(0);
  const onPlaybackProgressRef = useRef(onPlaybackProgress);
  const onPlaybackReadyRef = useRef(onPlaybackReady);
  const onPlaybackErrorRef = useRef(onPlaybackError);
  onPlaybackProgressRef.current = onPlaybackProgress;
  onPlaybackReadyRef.current = onPlaybackReady;
  onPlaybackErrorRef.current = onPlaybackError;
  const initialSeekSecondsRef = useRef(initialSeekSeconds);
  initialSeekSecondsRef.current = initialSeekSeconds;
  const srcRef = useRef(src);
  srcRef.current = src;
  const appliedSeekKeyRef = useRef<string | null>(null);
  const tapSeekDebounceRef = useRef<number | null>(null);
  const webSubtitleTapRef = useRef<WebSubtitleTapController | null>(null);
  const subtitleFadeTimerRef = useRef<number | null>(null);
  const lastNativeSubtitleSeqRef = useRef(-1);
  const subtitleEnabledRef = useRef(false);
  const subtitleModeRef = useRef<SubtitleDisplayMode>(subtitleMode);
  const subtitleFontSizeRef = useRef<SubtitleFontSize>(subtitleFontSize);
  const subtitleEnginePrefRef = useRef<SubtitleEnginePref>(subtitleEnginePref);
  const subtitleCloudProviderRef = useRef<SubtitleCloudProvider>(subtitleCloudProvider);
  const subtitleSyncEnabledRef = useRef<boolean>(subtitleSyncEnabled);
  const subtitleKaraokeEnabledRef = useRef<boolean>(subtitleKaraokeEnabled);
  const subtitleLocalModelRef = useRef<SubtitleLocalModel>(subtitleLocalModel);
  const senseVoicePrecisionRef = useRef<SenseVoicePrecision>(senseVoicePrecision);
  const tinyAsrDecodeModeRef = useRef<TinyAsrDecodeMode>(tinyAsrDecodeMode);
  const openAsrQuantRef = useRef<OpenAsrQuant>(openAsrQuant);
  const asrLanguageRef = useRef<AsrLanguage>(asrLanguage);
  const asrUseItnRef = useRef<boolean>(asrUseItn);
  const asrThreadsRef = useRef<number>(asrThreads);
  const vadModeRef = useRef<AsrVadMode>(vadMode);
  const streamingChunkMsRef = useRef<number>(streamingChunkMs);
  const streamingOverlapMsRef = useRef<number>(streamingOverlapMs);
  const syncStrategyRef = useRef<AsrSyncStrategy>(syncStrategy);
  const syncOffsetMsRef = useRef<number>(syncOffsetMs);
  const dragStateRef = useRef<{
    pointerId: number;
    startX: number;
    startY: number;
    lastX: number;
    lastY: number;
    lastTime: number;
    vx: number;
    vy: number;
    startTime: number;
    moved: boolean;
    source: 'header' | 'video';
    startRect: PipRect;
  } | null>(null);
  const ytDragRef = useRef<{
    pointerId: number;
    startX: number;
    startY: number;
    lastY: number;
    lastTime: number;
    vy: number;
    active: boolean;
    source: 'header' | 'video';
    startProgress: number;
  } | null>(null);
  const ytProgressRef = useRef<number>(youtubeMinimized ? 1 : 0);
  const ytCustomMiniRectRef = useRef<PipRect | null>(null);
  const ytAnimRafRef = useRef<number | null>(null);
  const springRafRef = useRef<number | null>(null);
  const ytVideoSuppressClickRef = useRef(false);
  const ytCompanionStyleRef = useRef(onYoutubeCompanionStyle);
  const ytMinimizedChangeRef = useRef(onYoutubeMinimizedChange);
  const ytCinemaBackdropRef = useRef(onYoutubeCinemaBackdrop);
  const onViewModeChangeRef = useRef(onViewModeChange);
  ytCompanionStyleRef.current = onYoutubeCompanionStyle;
  ytMinimizedChangeRef.current = onYoutubeMinimizedChange;
  ytCinemaBackdropRef.current = onYoutubeCinemaBackdrop;
  onViewModeChangeRef.current = onViewModeChange;
  const ytTopOffsetRef = useRef(youtubeTopOffset);
  ytTopOffsetRef.current = youtubeTopOffset;
  const ytModeRef = useRef(youtubeMode);
  ytModeRef.current = youtubeMode;
  const miniProgressBarRef = useRef<HTMLDivElement | null>(null);
  const edgeScrubTrackRef = useRef<HTMLDivElement | null>(null);
  const edgeScrubThumbRef = useRef<HTMLDivElement | null>(null);
  const edgeScrubBubbleRef = useRef<HTMLDivElement | null>(null);
  const edgeScrubDragRef = useRef<{
    pointerId: number;
    rectLeft: number;
    rectWidth: number;
    durSec: number;
    ratio: number;
    lastCommitAt: number;
  } | null>(null);
  const [edgeScrubbing, setEdgeScrubbing] = useState(false);
  const [isSpeedBoost2x, setIsSpeedBoost2x] = useState(false);
  const isSpeedBoost2xRef = useRef(false);
  const speedBoostTimerRef = useRef<number | null>(null);
  const prevPlaybackRateRef = useRef<number>(1);
  const pausedBeforeBoostRef = useRef<boolean>(false);
  const controlsBeforeBoostRef = useRef<boolean>(false);
  const ytOriginRectRef = useRef(youtubeOriginRect);
  ytOriginRectRef.current = youtubeOriginRect;
  const pendingModeRef = useRef(pendingMode);
  pendingModeRef.current = pendingMode;
  const prevPendingModeRef = useRef(pendingMode);
  const ytEnterAnimRafRef = useRef<number | null>(null);
  const controlsHideTimerRef = useRef<number | null>(null);
  const controlsVisibleRef = useRef(false);
  const isDraggingRef = useRef(false);
  const statusPollInFlightRef = useRef(false);
  const pendingNativeRectRef = useRef<NativeDockRect | null>(null);
  const nativeRectRafRef = useRef<number | null>(null);
  const ytBaseRectRef = useRef<{ x: number; y: number; width: number; height: number } | null>(null);
  const detachWindowDragRef = useRef<(() => void) | null>(null);
  const webSeekingRef = useRef(false);
  const portraitProgressRef = useRef(0);
  const portraitAnimRafRef = useRef<number | null>(null);
  const fullscreenKindRef = useRef<'landscape_fs' | 'portrait_fs' | null>(null);
  const exitingFsSpringRef = useRef<{
    fromRect: { x: number; y: number; width: number; height: number };
    fromProgress: number;
  } | null>(null);
  const lastTapTimeRef = useRef(0);
  const fsExitDragRef = useRef<{
    pointerId: number;
    startX: number;
    startY: number;
    lastY: number;
    lastTime: number;
    vy: number;
    dy: number;
    active: boolean;
  } | null>(null);
  const [ytEntering, setYtEntering] = useState(false);
  const [isYtTransitioning, setIsYtTransitioning] = useState(false);
  const pinchStateRef = useRef<{
    startDist: number;
    startRect: PipRect;
  } | null>(null);

  const displayStreamUrl = rawUrl || src;
  const [forceNativeExoFallback, setForceNativeExoFallback] = useState(false);
  const [detectedContainer, setDetectedContainer] = useState<StreamContainerType>('unknown');
  const [detectedFileSizeBytes, setDetectedFileSizeBytes] = useState<number | null>(null);
  const nativeAutoFallbackTriedRef = useRef<string>('');
  const pendingAutoExoAfterPermRef = useRef(false);
  const prevFallbackUrlRef = useRef<string>(displayStreamUrl);

  // Reset container detection & native ExoPlayer fallback whenever switching to a different stream URL
  if (prevFallbackUrlRef.current !== displayStreamUrl) {
    prevFallbackUrlRef.current = displayStreamUrl;
    nativeAutoFallbackTriedRef.current = '';
    pendingAutoExoAfterPermRef.current = false;
  }
  useEffect(() => {
    setForceNativeExoFallback(false);
    setDetectedContainer('unknown');
    setDetectedFileSizeBytes(null);
  }, [displayStreamUrl]);

  const nativeHttpAvailable = Boolean(getNativeHttpClient());
  const useCapacitorLoader =
    nativeHttpAvailable &&
    /^https?:\/\//i.test(src) &&
    !src.includes('/api/media-proxy');

  const getWebkitPipVideo = (video: HTMLVideoElement | null) => {
    const v = video as (HTMLVideoElement & {
      webkitSupportsPresentationMode?: (mode: string) => boolean;
      webkitPresentationMode?: string;
      webkitSetPresentationMode?: (mode: string) => void;
    }) | null;
    if (!v || typeof v.webkitSupportsPresentationMode !== 'function') return null;
    return v.webkitSupportsPresentationMode('picture-in-picture') ? v : null;
  };

  const standardPipSupported =
    typeof document !== 'undefined' && Boolean(document.pictureInPictureEnabled);
  const systemPipSupported =
    standardPipSupported || Boolean(getWebkitPipVideo(videoRef.current));

  const nativeFloatingPipAvailable = isNativeFloatingPipAvailable();
  const nativeDockCapability = isNativeSeamlessDockAvailable();
  const nativeSeamlessDockAvailable =
    nativeDockCapability && /^https?:\/\//i.test(displayStreamUrl);
  // In youtubeMode, use WebView <video> for standard MP4/HLS so HTML controls sit cleanly on top of
  // 100% full-brightness video with zero tap color flash, zero drag ghosting, and zero Recents overflow.
  // Unsupported containers (MKV/FLV/AVI/HEVC-TS or decode errors) auto-promote to native ExoPlayer via forceNativeExoFallback.
  // Desktop floating overlay always uses native FloatingPipService with smooth overlap handoff.
  const useSingleNativeEngine =
    !pendingMode &&
    (!youtubeMode || forceNativeExoFallback) &&
    nativeSeamlessDockAvailable &&
    nativeOverlayPerm === true;
  const canLaunchPhoneOverlay =
    !pendingMode && nativeFloatingPipAvailable && /^https?:\/\//i.test(displayStreamUrl);

  // When native ExoPlayer actively owns the docked video frame, keep WebView backing transparent
  // during playback & dragging so no dark ghost rectangle separates from the native surface.
  // When controls/panels/scrubbing/seek feedback appear (native alpha < 1), use solid opaque bg-black
  // so underlying page text NEVER bleeds through and fullscreen NEVER gets a milky gray/white haze.
  const nativeOverlayOwnsFrame =
    useSingleNativeEngine && status === 'ready' && !isPhoneOverlayActive && !errorMsg;
  const nativeOverlayNeedsBackdrop =
    nativeOverlayOwnsFrame &&
    (controlsVisible || showSubtitlePanel || showNetworkStats || edgeScrubbing || Boolean(seekFeedback));

  // When native ExoPlayer is docked on top of WebView, gently dim over solid black while controls/panels
  // are visible so React's bright white icons, scrub bar, and +-10s feedback read crisply with rich contrast.
  const dockVisualStateRef = useRef<{ visible: boolean; alpha: number }>({ visible: true, alpha: 1 });
  dockVisualStateRef.current = {
    visible: !errorMsg && !isPhoneOverlayActive && !pendingMode && status === 'ready',
    alpha:
      controlsVisible || showSubtitlePanel
        ? 0.56
        : showNetworkStats
          ? 0.78
          : edgeScrubbing || Boolean(seekFeedback)
            ? 0.78
            : 1,
  };

  const ratioLabel = formatAspectRatioLabel(videoDims.w, videoDims.h);

  const computeDockRect = useCallback((): NativeDockRect => {
    const el = videoWrapRef.current;
    const visState = dockVisualStateRef.current;
    if (!el || typeof window === 'undefined') {
      return { x: 0, y: 0, width: 0, height: 0, fullHeight: 0, offsetY: 0, radiusDp: 0, visible: false, alpha: 0 };
    }
    const r = el.getBoundingClientRect();
    const fullH = Math.max(0, r.height);
    if (r.width <= 4 || fullH <= 4) {
      return { x: 0, y: 0, width: 0, height: 0, fullHeight: 0, offsetY: 0, radiusDp: 0, visible: false, alpha: 0 };
    }
    const stickyTop = isFloating ? 0 : 0;
    const visTop = Math.max(stickyTop, r.top);
    const visBottom = Math.min(window.innerHeight, r.bottom);
    const visH = visBottom - visTop;
    const visLeft = Math.max(0, r.left);
    const visRight = Math.min(window.innerWidth, r.right);
    const visW = visRight - visLeft;
    if (visW <= 4 || visH <= 12) {
      return {
        x: Math.round(r.left),
        y: Math.round(r.top),
        width: Math.round(r.width),
        height: 0,
        fullHeight: Math.round(fullH),
        offsetY: 0,
        radiusDp: 0,
        visible: false,
        alpha: 0,
      };
    }
    return {
      x: Math.round(visLeft),
      y: Math.round(visTop),
      width: Math.round(visW),
      height: Math.round(visH),
      fullHeight: Math.round(fullH),
      offsetY: Math.round(r.top - visTop),
      radiusDp: 0,
      visible: visState.visible,
      alpha: visState.visible ? visState.alpha : 0,
    };
  }, [isFloating]);

  // Sync native ExoPlayer bounds immediately during pointer/rAF motion (or coalesced to 1 rAF when idle)
  const flushNativeBoundsMath = useCallback(
    (rect: NativeDockRect, immediate = false) => {
      if (!useSingleNativeEngine || isPhoneOverlayActiveRef.current || !nativeDockedStartedRef.current) {
        return;
      }
      const visState = dockVisualStateRef.current;
      const mergedRect: NativeDockRect = {
        ...rect,
        visible: rect.visible && visState.visible,
        alpha: rect.visible && visState.visible ? (rect.alpha ?? visState.alpha) : 0,
      };
      const sendNow = (r: NativeDockRect) => {
        if (!nativeDockedStartedRef.current || isPhoneOverlayActiveRef.current) return;
        const alphaKey = Math.round((r.alpha ?? 1) * 100);
        const radiusKey = Math.max(0, Math.round(r.radiusDp || 0));
        const key = `${r.x},${r.y},${r.width},${r.height},${r.fullHeight},${r.offsetY},${radiusKey},${r.visible ? 1 : 0},${alphaKey}`;
        if (key === lastSentDockKeyRef.current) return;
        lastSentDockKeyRef.current = key;
        updateNativeFloatingPipBounds(r);
      };
      if (immediate) {
        if (nativeRectRafRef.current !== null) {
          window.cancelAnimationFrame(nativeRectRafRef.current);
          nativeRectRafRef.current = null;
        }
        pendingNativeRectRef.current = null;
        sendNow(mergedRect);
        return;
      }
      pendingNativeRectRef.current = mergedRect;
      if (nativeRectRafRef.current !== null) return;
      nativeRectRafRef.current = window.requestAnimationFrame(() => {
        nativeRectRafRef.current = null;
        const r = pendingNativeRectRef.current;
        pendingNativeRectRef.current = null;
        if (!r) return;
        sendNow(r);
      });
    },
    [useSingleNativeEngine]
  );

  const pushDockedBoundsNow = useCallback(
    (force = false) => {
      if (!useSingleNativeEngine || isPhoneOverlayActiveRef.current || !nativeDockedStartedRef.current) {
        return;
      }
      const rect = computeDockRect();
      const alphaKey = Math.round((rect.alpha ?? 1) * 100);
      const radiusKey = Math.max(0, Math.round(rect.radiusDp || 0));
      const key = `${rect.x},${rect.y},${rect.width},${rect.height},${rect.fullHeight},${rect.offsetY},${radiusKey},${rect.visible ? 1 : 0},${alphaKey}`;
      if (!force && key === lastSentDockKeyRef.current) return;
      lastSentDockKeyRef.current = key;
      updateNativeFloatingPipBounds(rect);
    },
    [useSingleNativeEngine, computeDockRect]
  );

  const scheduleDockedBoundsSync = useCallback(() => {
    if (!useSingleNativeEngine || isPhoneOverlayActiveRef.current || isDraggingRef.current) return;
    if (boundsRafRef.current !== null) return;
    boundsRafRef.current = window.requestAnimationFrame(() => {
      boundsRafRef.current = null;
      pushDockedBoundsNow(false);
    });
  }, [useSingleNativeEngine, pushDockedBoundsNow]);

  // Runs a light rAF bounds-sync loop during mode switches so native ExoPlayer stays locked to the card frame
  const syncDockedBoundsBurst = useCallback(
    (durationMs = 260) => {
      if (!useSingleNativeEngine || isPhoneOverlayActiveRef.current) return;
      if (syncBurstRafRef.current !== null) {
        window.cancelAnimationFrame(syncBurstRafRef.current);
        syncBurstRafRef.current = null;
      }
      const endAt = performance.now() + durationMs;
      let first = true;
      const tick = () => {
        if (!isDraggingRef.current) {
          pushDockedBoundsNow(first);
          first = false;
        }
        if (performance.now() < endAt && !isPhoneOverlayActiveRef.current && nativeDockedStartedRef.current) {
          syncBurstRafRef.current = window.requestAnimationFrame(tick);
        } else {
          syncBurstRafRef.current = null;
        }
      };
      syncBurstRafRef.current = window.requestAnimationFrame(tick);
    },
    [useSingleNativeEngine, pushDockedBoundsNow]
  );

  const getHeaderHeight = useCallback(() => 0, []);

  const updateMiniProgressBarDom = useCallback((ratio: number, force = false) => {
    if (edgeScrubDragRef.current && !force) return;
    const clamped = Math.min(1, Math.max(0, Number.isFinite(ratio) ? ratio : 0));
    const bar = miniProgressBarRef.current;
    if (bar) {
      bar.style.transform = `scaleX(${clamped.toFixed(4)})`;
    }
    const thumb = edgeScrubThumbRef.current;
    if (thumb) {
      thumb.style.left = `${(clamped * 100).toFixed(3)}%`;
    }
  }, []);

  const revealControlsBriefly = useCallback((durationMs = 2800) => {
    if (pendingModeRef.current) return;
    controlsVisibleRef.current = true;
    setControlsVisible(true);
    if (controlsHideTimerRef.current !== null) {
      window.clearTimeout(controlsHideTimerRef.current);
      controlsHideTimerRef.current = null;
    }
    if (durationMs > 0) {
      controlsHideTimerRef.current = window.setTimeout(() => {
        controlsHideTimerRef.current = null;
        if (!nativeSeekingRef.current && !webSeekingRef.current) {
          controlsVisibleRef.current = false;
          setControlsVisible(false);
        }
      }, durationMs);
    }
  }, []);

  const hideControlsNow = useCallback(() => {
    if (controlsHideTimerRef.current !== null) {
      window.clearTimeout(controlsHideTimerRef.current);
      controlsHideTimerRef.current = null;
    }
    controlsVisibleRef.current = false;
    setControlsVisible(false);
  }, []);

  const toggleControlsVisibility = useCallback(() => {
    if (pendingModeRef.current || isSpeedBoost2xRef.current) return;
    setControlsVisible((prev) => {
      const next = !prev;
      controlsVisibleRef.current = next;
      if (controlsHideTimerRef.current !== null) {
        window.clearTimeout(controlsHideTimerRef.current);
        controlsHideTimerRef.current = null;
      }
      if (next) {
        // Sync latest time right when user taps to reveal overlay
        if (useSingleNativeEngine) {
          setNativePosMs(lastPlayedPosMsRef.current);
        } else if (videoRef.current && Number.isFinite(videoRef.current.currentTime)) {
          setWebPosSec(videoRef.current.currentTime);
        }
        controlsHideTimerRef.current = window.setTimeout(() => {
          controlsHideTimerRef.current = null;
          if (!nativeSeekingRef.current && !webSeekingRef.current) {
            controlsVisibleRef.current = false;
            setControlsVisible(false);
          }
        }, 2800);
      }
      return next;
    });
  }, [useSingleNativeEngine]);

  const clearPendingTapTimers = useCallback(() => {
    if (miniTapTimerRef.current !== null) {
      window.clearTimeout(miniTapTimerRef.current);
      miniTapTimerRef.current = null;
    }
    if (zoneTapRef.current.timer !== null) {
      window.clearTimeout(zoneTapRef.current.timer);
      zoneTapRef.current.timer = null;
    }
  }, []);

  const commitSeekToSec = useCallback(
    (targetSec: number) => {
      const safeTarget = Math.max(0, targetSec);
      if (useSingleNativeEngine) {
        const durSec = nativeDurMs > 0 ? nativeDurMs / 1000 : 0;
        const clampedSec = durSec > 0 ? Math.min(durSec, safeTarget) : safeTarget;
        const targetMs = Math.round(clampedSec * 1000);
        nativeSeekHoldUntilRef.current = Date.now() + 950;
        setNativePosMs(targetMs);
        lastPlayedPosMsRef.current = targetMs;
        if (durSec > 0) updateMiniProgressBarDom(clampedSec / durSec, true);
        void controlNativeFloatingPip('seek', targetMs);
        return;
      }
      const video = videoRef.current;
      const durSec =
        video && Number.isFinite(video.duration) && video.duration > 0
          ? video.duration
          : webDurSec;
      const clampedSec = durSec > 0 ? Math.min(durSec, safeTarget) : safeTarget;
      if (video) {
        try {
          video.currentTime = clampedSec;
        } catch {
          // ignore media not ready seek errors
        }
      }
      setWebPosSec(clampedSec);
      if (durSec > 0) updateMiniProgressBarDom(clampedSec / durSec);
    },
    [useSingleNativeEngine, nativeDurMs, webDurSec, updateMiniProgressBarDom]
  );

  // Accumulates consecutive +-10s taps and commits ONE smooth jump once tapping pauses
  const clearSpeedBoostTimer = useCallback(() => {
    if (speedBoostTimerRef.current !== null) {
      window.clearTimeout(speedBoostTimerRef.current);
      speedBoostTimerRef.current = null;
    }
  }, []);

  const stopSpeedBoost2x = useCallback(() => {
    clearSpeedBoostTimer();
    if (!isSpeedBoost2xRef.current) return;
    isSpeedBoost2xRef.current = false;
    setIsSpeedBoost2x(false);
    const video = videoRef.current;
    if (video) {
      const restoreRate = prevPlaybackRateRef.current;
      video.playbackRate = Number.isFinite(restoreRate) && restoreRate > 0 ? restoreRate : 1;
      if (pausedBeforeBoostRef.current) {
        video.pause();
      }
    }
    pausedBeforeBoostRef.current = false;
    if (controlsBeforeBoostRef.current) {
      controlsBeforeBoostRef.current = false;
      revealControlsBriefly(2800);
    }
    window.setTimeout(() => {
      ytVideoSuppressClickRef.current = false;
    }, 140);
  }, [clearSpeedBoostTimer, revealControlsBriefly]);

  const startSpeedBoost2x = useCallback(() => {
    const blockedFullscreen = isFullscreen && fullscreenKindRef.current !== 'portrait_fs';
    if (
      isSpeedBoost2xRef.current ||
      pendingModeRef.current ||
      isDraggingRef.current ||
      !ytModeRef.current ||
      isFloating ||
      blockedFullscreen
    ) {
      return;
    }
    const video = videoRef.current;
    if (!video || errorMsg) return;
    prevPlaybackRateRef.current =
      Number.isFinite(video.playbackRate) && video.playbackRate > 0 ? video.playbackRate : 1;
    pausedBeforeBoostRef.current = video.paused;
    controlsBeforeBoostRef.current = controlsVisibleRef.current;
    if (controlsHideTimerRef.current !== null) {
      window.clearTimeout(controlsHideTimerRef.current);
      controlsHideTimerRef.current = null;
    }
    clearPendingTapTimers();
    isSpeedBoost2xRef.current = true;
    ytVideoSuppressClickRef.current = true;
    setIsSpeedBoost2x(true);
    try {
      video.playbackRate = 2;
    } catch {
      // ignore unsupported rate error
    }
    if (video.paused && status === 'ready') {
      void video.play().catch(() => {});
    }
    try {
      navigator.vibrate?.(12);
    } catch {
      // ignore unsupported vibrate
    }
  }, [isFloating, isFullscreen, errorMsg, status, clearPendingTapTimers]);

  // Safety cleanup for long-press 2x speed on blur, backgrounding, mode switch, or unmount
  useEffect(() => {
    const blockedFullscreen = isFullscreen && fullscreenKindRef.current !== 'portrait_fs';
    if (!youtubeMode || isFloating || blockedFullscreen || pendingMode || errorMsg) {
      stopSpeedBoost2x();
    }
  }, [youtubeMode, isFloating, isFullscreen, pendingMode, errorMsg, stopSpeedBoost2x]);

  useEffect(() => {
    const onAbort = () => stopSpeedBoost2x();
    window.addEventListener('blur', onAbort);
    document.addEventListener('visibilitychange', onAbort);
    return () => {
      window.removeEventListener('blur', onAbort);
      document.removeEventListener('visibilitychange', onAbort);
      stopSpeedBoost2x();
    };
  }, [stopSpeedBoost2x]);

  const queueStepSeek = useCallback(
    (deltaSec: 10 | -10) => {
      const side: 'left' | 'right' = deltaSec > 0 ? 'right' : 'left';
      const curSec = useSingleNativeEngine
        ? lastPlayedPosMsRef.current / 1000
        : videoRef.current && Number.isFinite(videoRef.current.currentTime)
          ? videoRef.current.currentTime
          : webPosSec;

      const existing = seekComboRef.current;
      let combo: NonNullable<typeof seekComboRef.current>;
      if (existing && existing.side === side && existing.commitTimer !== null) {
        window.clearTimeout(existing.commitTimer);
        if (existing.fadeTimer !== null) {
          window.clearTimeout(existing.fadeTimer);
          existing.fadeTimer = null;
        }
        existing.totalDelta += deltaSec;
        combo = existing;
      } else {
        if (existing) {
          if (existing.commitTimer !== null) window.clearTimeout(existing.commitTimer);
          if (existing.fadeTimer !== null) window.clearTimeout(existing.fadeTimer);
        }
        combo = {
          side,
          baseSec: curSec,
          totalDelta: deltaSec,
          commitTimer: null,
          fadeTimer: null,
        };
        seekComboRef.current = combo;
      }

      setSeekFeedback({
        side,
        totalDelta: combo.totalDelta,
        pulseId: Date.now() + Math.random(),
      });

      combo.commitTimer = window.setTimeout(() => {
        combo.commitTimer = null;
        commitSeekToSec(combo.baseSec + combo.totalDelta);
        combo.fadeTimer = window.setTimeout(() => {
          if (seekComboRef.current === combo) {
            seekComboRef.current = null;
            setSeekFeedback(null);
          }
        }, 280);
      }, 560);
    },
    [useSingleNativeEngine, webPosSec, commitSeekToSec]
  );

  useEffect(() => {
    return () => {
      clearPendingTapTimers();
      const combo = seekComboRef.current;
      if (combo) {
        if (combo.commitTimer !== null) window.clearTimeout(combo.commitTimer);
        if (combo.fadeTimer !== null) window.clearTimeout(combo.fadeTimer);
        seekComboRef.current = null;
      }
    };
  }, [clearPendingTapTimers]);

  useEffect(() => {
    return () => {
      if (controlsHideTimerRef.current !== null) {
        window.clearTimeout(controlsHideTimerRef.current);
      }
      if (portraitAnimRafRef.current !== null) {
        window.cancelAnimationFrame(portraitAnimRafRef.current);
      }
      if (nativeRectRafRef.current !== null) {
        window.cancelAnimationFrame(nativeRectRafRef.current);
      }
      if (webRebufferTimerRef.current !== null) {
        window.clearTimeout(webRebufferTimerRef.current);
        webRebufferTimerRef.current = null;
      }
      if (nativeBufferingTimerRef.current !== null) {
        window.clearTimeout(nativeBufferingTimerRef.current);
        nativeBufferingTimerRef.current = null;
      }
      detachWindowDragRef.current?.();
      detachWindowDragRef.current = null;
    };
  }, []);

  const applyAspectRatio = useCallback(() => {
    const wrap = videoWrapRef.current;
    if (!wrap) return;
    const ar = Number.isFinite(aspectRatioRef.current) && aspectRatioRef.current > 0
      ? aspectRatioRef.current
      : 16 / 9;

    if (!isFullscreen) {
      if (ytModeRef.current) {
        wrap.style.width = '100%';
        wrap.style.height = '100%';
        wrap.style.aspectRatio = '';
      } else {
        wrap.style.width = '';
        wrap.style.height = '';
        wrap.style.aspectRatio = String(ar);
      }
      return;
    }

    // Strict letterbox fit inside fullscreen stage so neither Web <video> nor native ExoPlayer ever stretches
    const stage = fullscreenStageRef.current;
    const stageW = stage && stage.clientWidth > 0 ? stage.clientWidth : window.innerWidth;
    const stageH = stage && stage.clientHeight > 0 ? stage.clientHeight : window.innerHeight;
    if (!Number.isFinite(stageW) || !Number.isFinite(stageH) || stageW <= 0 || stageH <= 0) {
      wrap.style.width = '';
      wrap.style.height = '';
      wrap.style.aspectRatio = String(ar);
      return;
    }
    let fitW = stageW;
    let fitH = stageW / ar;
    if (fitH > stageH) {
      fitH = stageH;
      fitW = stageH * ar;
    }
    wrap.style.width = `${Math.floor(fitW)}px`;
    wrap.style.height = `${Math.floor(fitH)}px`;
    wrap.style.aspectRatio = String(ar);
  }, [isFullscreen]);

  const resolveYoutubeTopOffset = useCallback(() => {
    if (typeof ytTopOffsetRef.current === 'number' && ytTopOffsetRef.current > 0) {
      return ytTopOffsetRef.current;
    }
    return getTopBarBottomOffset();
  }, []);

  // Computes & caches docked rect metrics WITHOUT overwriting cardRef DOM styles (prevents 1-frame snap on expand!)
  const syncYoutubeBaseRectMetrics = useCallback(() => {
    if (!ytModeRef.current || isFullscreen) return null;
    const viewport = getViewportSize();
    const topBarBottom = resolveYoutubeTopOffset();
    const ar = Number.isFinite(aspectRatioRef.current) && aspectRatioRef.current > 0
      ? aspectRatioRef.current
      : 16 / 9;
    const exp = getYoutubeExpandedRect({
      viewport,
      aspectRatio: ar,
      topBarBottom,
      headerHeight: 0,
    });
    const base = {
      x: exp.x,
      y: exp.y,
      width: exp.width,
      height: exp.videoHeight,
    };
    ytBaseRectRef.current = base;
    return base;
  }, [isFullscreen, resolveYoutubeTopOffset]);

  // Sets the base docked box of cardRef in youtubeMode using left:0/top:0 + translate3d (Android 11 safe, zero scale() on <video>)
  const applyYoutubeBaseLayout = useCallback(() => {
    const base = syncYoutubeBaseRectMetrics();
    if (!base) return null;

    const el = cardRef.current;
    if (el) {
      el.style.left = '0px';
      el.style.top = '0px';
      el.style.width = `${base.width}px`;
      el.style.height = `${base.height}px`;
      el.style.transformOrigin = 'top left';
      el.style.transform = `translate3d(${base.x.toFixed(1)}px, ${base.y.toFixed(1)}px, 0)`;
      el.style.boxShadow = '';
    }
    const wrap = videoWrapRef.current;
    if (wrap) {
      wrap.style.width = '100%';
      wrap.style.height = '100%';
      wrap.style.aspectRatio = '';
    }
    return base;
  }, [syncYoutubeBaseRectMetrics]);

  // Unified real-pixel width/height + GPU translate3d positioning (NO CSS scale() on <video> so Android 11 WebView always shrinks 100% in sync!)
  const applyGpuBoxTransform = useCallback(
    (target: { x: number; y: number; width: number; height?: number; borderRadius?: number }) => {
      const el = cardRef.current;
      if (!el || isFullscreen) return;

      const ar = Number.isFinite(aspectRatioRef.current) && aspectRatioRef.current > 0
        ? aspectRatioRef.current
        : 16 / 9;
      const w = Math.max(120, Math.round(target.width));
      const h = Math.max(68, Math.round(target.height ?? target.width / ar));
      if (!Number.isFinite(target.x) || !Number.isFinite(target.y) || !Number.isFinite(w) || !Number.isFinite(h)) {
        return;
      }

      el.style.left = '0px';
      el.style.top = '0px';
      el.style.width = `${w}px`;
      el.style.height = `${h}px`;
      el.style.transformOrigin = 'top left';
      el.style.transform = `translate3d(${target.x.toFixed(1)}px, ${target.y.toFixed(1)}px, 0)`;
      if (typeof target.borderRadius === 'number') {
        el.style.borderRadius = `${Math.max(0, target.borderRadius).toFixed(1)}px`;
      }
      const wrap = videoWrapRef.current;
      if (wrap) {
        wrap.style.width = '100%';
        wrap.style.height = '100%';
        wrap.style.aspectRatio = '';
      }

      if (useSingleNativeEngine && !isPhoneOverlayActiveRef.current && nativeDockedStartedRef.current) {
        flushNativeBoundsMath({
          x: Math.round(target.x),
          y: Math.round(target.y),
          width: w,
          height: h,
          fullHeight: h,
          offsetY: 0,
          radiusDp: Math.round(target.borderRadius || 0),
          visible: w > 8 && h > 8,
        }, true);
      }
    },
    [isFullscreen, useSingleNativeEngine, flushNativeBoundsMath]
  );

  // Exact 1:1 pixel box for the settled in-app floating mini window:
  // - Position moves purely via GPU translate3d(x, y, 0) for 60/120fps edge drag & spring bounce
  // - Real pixel width/height keeps pinch zoom 100% synced with readout and prevents corner icons from shrinking
  const applyMiniPixelRect = useCallback(
    (rect: PipRect) => {
      if (!Number.isFinite(rect.x) || !Number.isFinite(rect.y) || !Number.isFinite(rect.width)) {
        return;
      }
      const ar = aspectRatioRef.current || 16 / 9;
      const w = Math.max(120, Math.round(rect.width));
      const h = Math.max(68, Math.round(w / ar));
      const next: PipRect = { x: rect.x, y: rect.y, width: w };
      pipRectRef.current = next;
      if (ytModeRef.current) {
        ytCustomMiniRectRef.current = next;
      }
      const el = cardRef.current;
      if (el && !isFullscreen) {
        el.style.left = '0px';
        el.style.top = '0px';
        el.style.width = `${w}px`;
        el.style.height = `${h}px`;
        el.style.transformOrigin = 'top left';
        el.style.transform = `translate3d(${rect.x.toFixed(1)}px, ${rect.y.toFixed(1)}px, 0)`;
        el.style.borderRadius = '14px';
        el.style.boxShadow = '';
      }
      const wrap = videoWrapRef.current;
      if (wrap && !isFullscreen) {
        wrap.style.width = '100%';
        wrap.style.height = '100%';
        wrap.style.aspectRatio = '';
      }
      if (useSingleNativeEngine && !isPhoneOverlayActiveRef.current && nativeDockedStartedRef.current) {
        flushNativeBoundsMath({
          x: Math.round(rect.x),
          y: Math.round(rect.y),
          width: w,
          height: h,
          fullHeight: h,
          offsetY: 0,
          radiusDp: 14,
          visible: true,
        }, true);
      }
    },
    [isFullscreen, useSingleNativeEngine, flushNativeBoundsMath]
  );

  const applyFloatingRect = useCallback(
    (rect: PipRect) => {
      if (!Number.isFinite(rect.x) || !Number.isFinite(rect.y) || !Number.isFinite(rect.width)) {
        return;
      }
      if (ytModeRef.current && !isFullscreen) {
        applyMiniPixelRect(rect);
        return;
      }
      pipRectRef.current = rect;
      if (!cardRef.current) return;
      cardRef.current.style.left = `${rect.x}px`;
      cardRef.current.style.top = `${rect.y}px`;
      cardRef.current.style.width = `${rect.width}px`;
      cardRef.current.style.borderRadius = '12px';
      cardRef.current.style.transform = '';
      if (useSingleNativeEngine && !isPhoneOverlayActiveRef.current && nativeDockedStartedRef.current) {
        const ar = aspectRatioRef.current || 16 / 9;
        const h = Math.round(rect.width / ar);
        flushNativeBoundsMath({
          x: Math.round(rect.x),
          y: Math.round(rect.y),
          width: Math.round(rect.width),
          height: h,
          fullHeight: h,
          offsetY: 0,
          radiusDp: 12,
          visible: true,
        }, true);
      }
    },
    [isFullscreen, applyMiniPixelRect, useSingleNativeEngine, flushNativeBoundsMath]
  );

  const clearFloatingStyles = useCallback(() => {
    if (!cardRef.current) return;
    ytBaseRectRef.current = null;
    cardRef.current.style.left = '';
    cardRef.current.style.top = '';
    cardRef.current.style.width = '';
    cardRef.current.style.height = '';
    cardRef.current.style.transform = '';
    cardRef.current.style.transformOrigin = '';
    cardRef.current.style.borderRadius = '';
    cardRef.current.style.boxShadow = '';
    cardRef.current.style.willChange = '';
    cardRef.current.removeAttribute('data-yt-dragging');
    applyAspectRatio();
    if (useSingleNativeEngine && !isPhoneOverlayActiveRef.current && nativeDockedStartedRef.current) {
      scheduleDockedBoundsSync();
    }
  }, [applyAspectRatio, useSingleNativeEngine, scheduleDockedBoundsSync]);

  const stopMotionLoops = useCallback(() => {
    if (ytAnimRafRef.current !== null) {
      window.cancelAnimationFrame(ytAnimRafRef.current);
      ytAnimRafRef.current = null;
    }
    if (springRafRef.current !== null) {
      window.cancelAnimationFrame(springRafRef.current);
      springRafRef.current = null;
    }
    if (portraitAnimRafRef.current !== null) {
      window.cancelAnimationFrame(portraitAnimRafRef.current);
      portraitAnimRafRef.current = null;
    }
    if (ytEnterAnimRafRef.current !== null) {
      window.cancelAnimationFrame(ytEnterAnimRafRef.current);
      ytEnterAnimRafRef.current = null;
    }
  }, []);

  const applyYoutubeFrame = useCallback(
    (progress: number, customMiniRect?: PipRect | null) => {
      const p = clamp01(progress);
      ytProgressRef.current = p;
      const viewport = getViewportSize();
      const topBarBottom = resolveYoutubeTopOffset();
      const ar = aspectRatioRef.current || 16 / 9;
      if (!ytBaseRectRef.current) {
        applyYoutubeBaseLayout();
      }
      const frame = computeYoutubeTransitionFrame({
        progress: p,
        viewport,
        aspectRatio: ar,
        topBarBottom,
        expandedHeaderHeight: 0,
        miniHeaderHeight: 0,
        preferredMiniWidth: null,
        customMiniRect: customMiniRect === undefined ? ytCustomMiniRectRef.current : customMiniRect,
      });

      if (!isFullscreen) {
        applyGpuBoxTransform({
          x: frame.x,
          y: frame.y,
          width: frame.width,
          height: frame.videoHeight,
          borderRadius: frame.borderRadius,
        });
      }

      if (p >= 0.995) {
        pipRectRef.current = {
          x: Math.round(frame.x),
          y: Math.round(frame.y),
          width: Math.round(frame.width),
        };
      }

      const expRect = ytBaseRectRef.current || {
        x: frame.x,
        y: topBarBottom,
        width: frame.width,
        height: frame.videoHeight,
      };
      const companion = computeCompanionListMotion(p);
      ytCompanionStyleRef.current?.({
        translateY: companion.translateY,
        opacity: companion.opacity,
        pointerEvents: companion.pointerEvents,
        topPx: Math.round(expRect.y + expRect.height),
        progress: p,
        liveBottomPx: Math.round((frame.y + frame.videoHeight) * 10) / 10,
        expandedBottomPx: Math.round((expRect.y + expRect.height) * 10) / 10,
      });
    },
    [isFullscreen, resolveYoutubeTopOffset, applyYoutubeBaseLayout, applyGpuBoxTransform]
  );

  // Pull-down from docked TitleInfoCard -> centered portrait fullscreen (pure GPU transform, zero reflow!)
  const applyPortraitFullscreenFrame = useCallback(
    (progress: number) => {
      const p = clamp01(progress);
      portraitProgressRef.current = p;
      const viewport = getViewportSize();
      const topBarBottom = resolveYoutubeTopOffset();
      const ar = aspectRatioRef.current || 16 / 9;
      if (!ytBaseRectRef.current) {
        applyYoutubeBaseLayout();
      }
      const frame = computePortraitFullscreenFrame({
        progress: p,
        viewport,
        aspectRatio: ar,
        topBarBottom,
      });
      const base = ytBaseRectRef.current || { x: 0, y: topBarBottom, width: viewport.width, height: frame.height };

      if (!isFullscreen) {
        applyGpuBoxTransform({
          x: frame.x,
          y: frame.y,
          width: frame.width,
          height: frame.height,
          borderRadius: 0,
        });
      }

      ytCinemaBackdropRef.current?.({
        backdropOpacity: frame.backdropOpacity,
        sheetTranslateY: frame.sheetTranslateY,
        sheetScale: frame.sheetScale,
        sheetOpacity: frame.sheetOpacity,
        sheetPointerEvents: frame.sheetPointerEvents,
        topCurtainOffset: frame.topCurtainOffset,
        topPx: Math.round(base.y + base.height),
        portraitProgress: p,
      });
    },
    [isFullscreen, resolveYoutubeTopOffset, applyYoutubeBaseLayout, applyGpuBoxTransform]
  );

  const animatePortraitTo = useCallback(
    (
      targetProgress: 0 | 1,
      options?: {
        fromExitedFs?: boolean;
        fromRect?: { x: number; y: number; width: number; height: number };
        fromProgress?: number;
      }
    ) => {
      stopMotionLoops();
      const startProgress =
        typeof options?.fromProgress === 'number'
          ? clamp01(options.fromProgress)
          : options?.fromExitedFs
            ? 1
            : portraitProgressRef.current;
      const fromRect = options?.fromRect || null;
      const durationMs =
        targetProgress === 1
          ? Math.max(240, Math.round((1 - startProgress) * 360))
          : 400;
      const startedAt = performance.now();

      if (targetProgress === 1) {
        setIsFloating(false);
        hideControlsNow();
      }
      if (cardRef.current) {
        cardRef.current.style.willChange = 'transform';
      }

      const viewport = getViewportSize();
      const topBarBottom = resolveYoutubeTopOffset();
      const ar = aspectRatioRef.current || 16 / 9;
      const dockedRect = getYoutubeExpandedRect({
        viewport,
        aspectRatio: ar,
        topBarBottom,
        headerHeight: 0,
      });

      const getTopPx = () => {
        const b = ytBaseRectRef.current;
        if (b) return Math.round(b.y + b.height);
        return Math.round(dockedRect.y + dockedRect.videoHeight);
      };

      const startBlackOpacity = Math.pow(Math.max(0, startProgress), 0.55);

      const step = (now: number) => {
        const rawT = Math.min(1, (now - startedAt) / durationMs);
        // Smooth, unhurried ease-out (zero abrupt whip or harsh flicker)
        const eased = 1 - Math.pow(1 - rawT, 2.35);
        const cur = startProgress + (targetProgress - startProgress) * eased;

        if (targetProgress === 0 && fromRect) {
          portraitProgressRef.current = cur;
          const x = fromRect.x + (dockedRect.x - fromRect.x) * eased;
          const y = fromRect.y + (dockedRect.y - fromRect.y) * eased;
          const width = fromRect.width + (dockedRect.width - fromRect.width) * eased;
          const height = fromRect.height + (dockedRect.videoHeight - fromRect.height) * eased;
          applyGpuBoxTransform({ x, y, width, height, borderRadius: 0 });
          // Keep pure-black backdrop dissolving gradually across the full glide back to docked
          const smoothBlack = Math.max(0, startBlackOpacity * (1 - Math.pow(eased, 1.35)));
          const smoothSheetOpacity = Math.max(0, Math.min(1, Math.pow(eased, 1.45)));
          const smoothSheetY = 36 * (1 - eased);
          const smoothSheetScale = 0.96 + 0.04 * eased;
          const smoothTopOffset = -topBarBottom * (1 - eased);
          ytCinemaBackdropRef.current?.({
            backdropOpacity: Math.round(smoothBlack * 1000) / 1000,
            sheetTranslateY: Math.round(smoothSheetY * 10) / 10,
            sheetScale: Math.round(smoothSheetScale * 1000) / 1000,
            sheetOpacity: Math.round(smoothSheetOpacity * 1000) / 1000,
            sheetPointerEvents: 'none',
            topCurtainOffset: Math.round(smoothTopOffset * 10) / 10,
            topPx: getTopPx(),
            portraitProgress: cur,
          });
        } else {
          applyPortraitFullscreenFrame(cur);
        }

        if (rawT < 1) {
          portraitAnimRafRef.current = window.requestAnimationFrame(step);
        } else {
          portraitAnimRafRef.current = null;
          if (cardRef.current) {
            cardRef.current.style.willChange = 'auto';
          }
          if (targetProgress === 1) {
            // Do NOT clear cardRef inline geometry before React commits isFullscreen=true;
            // useLayoutEffect clears it & applies exact videoWrapRef dimensions synchronously before paint!
            fullscreenKindRef.current = 'portrait_fs';
            portraitProgressRef.current = 1;
            setIsFullscreen(true);
            onViewModeChangeRef.current?.('portrait_fs');
            // KEEP cinema backdrop at pure solid black (opacity: 1) continuously with zero layer-swap flash!
            ytCinemaBackdropRef.current?.({
              backdropOpacity: 1,
              sheetTranslateY: 56,
              sheetScale: 0.94,
              sheetOpacity: 0,
              sheetPointerEvents: 'none',
              topCurtainOffset: -resolveYoutubeTopOffset(),
              topPx: getTopPx(),
              portraitProgress: 1,
            });
          } else {
            fullscreenKindRef.current = null;
            portraitProgressRef.current = 0;
            applyYoutubeBaseLayout();
            applyYoutubeFrame(0);
            ytCinemaBackdropRef.current?.({
              backdropOpacity: 0,
              sheetTranslateY: 0,
              sheetScale: 1,
              sheetOpacity: 1,
              sheetPointerEvents: 'auto',
              topCurtainOffset: 0,
              topPx: getTopPx(),
              portraitProgress: 0,
            });
            onViewModeChangeRef.current?.('docked');
          }
        }
      };
      portraitAnimRafRef.current = window.requestAnimationFrame(step);
    },
    [
      stopMotionLoops,
      hideControlsNow,
      applyGpuBoxTransform,
      applyPortraitFullscreenFrame,
      applyYoutubeBaseLayout,
      applyYoutubeFrame,
      resolveYoutubeTopOffset,
    ]
  );

  const animateYoutubeTo = useCallback(
    (targetProgress: 0 | 1) => {
      stopMotionLoops();
      clearPendingTapTimers();
      portraitProgressRef.current = 0;
      const startProgress = ytProgressRef.current;
      if (targetProgress === 1) {
        // Always dock back to canonical bottom-right when minimizing from top-docked
        ytCustomMiniRectRef.current = null;
      }
      const customRectSnapshot =
        targetProgress === 0 ? ytCustomMiniRectRef.current || pipRectRef.current : null;

      // Refresh docked target metrics ONLY — never snap cardRef to docked size before rAF starts!
      if (ytModeRef.current && !isFullscreen) {
        syncYoutubeBaseRectMetrics();
      }
      hideControlsNow();

      const settleState = () => {
        if (targetProgress === 0) {
          ytCustomMiniRectRef.current = null;
          hideControlsNow();
          setIsFloating(false);
          ytMinimizedChangeRef.current?.(false);
          onFloatingChange?.(false, 'user');
          onViewModeChangeRef.current?.('docked');
        } else {
          ytCustomMiniRectRef.current = null;
          const finalFrame = computeYoutubeTransitionFrame({
            progress: 1,
            viewport: getViewportSize(),
            aspectRatio: aspectRatioRef.current || 16 / 9,
            topBarBottom: resolveYoutubeTopOffset(),
            expandedHeaderHeight: 0,
            miniHeaderHeight: 0,
            preferredMiniWidth: null,
            customMiniRect: null,
          });
          applyMiniPixelRect({
            x: Math.round(finalFrame.x),
            y: Math.round(finalFrame.y),
            width: Math.round(finalFrame.width),
          });
          setIsFloating(true);
          hideControlsNow();
          ytMinimizedChangeRef.current?.(true);
          onFloatingChange?.(true, 'user');
          onViewModeChangeRef.current?.('mini');
        }
        cardRef.current?.removeAttribute('data-yt-dragging');
        setIsYtTransitioning(false);
      };

      if (Math.abs(targetProgress - startProgress) < 0.005) {
        applyYoutubeFrame(targetProgress, customRectSnapshot);
        settleState();
        return;
      }

      setIsYtTransitioning(true);
      const distance = Math.abs(targetProgress - startProgress);
      const durationMs = Math.max(190, Math.min(320, Math.round(distance * 300)));
      const startedAt = performance.now();

      if (cardRef.current) {
        cardRef.current.style.willChange = 'transform';
        cardRef.current.setAttribute('data-yt-dragging', 'true');
      }

      const step = (now: number) => {
        const rawT = Math.min(1, (now - startedAt) / durationMs);
        const eased = 1 - Math.pow(1 - rawT, 3.2);
        const cur = startProgress + (targetProgress - startProgress) * eased;
        applyYoutubeFrame(cur, customRectSnapshot);
        if (rawT < 1) {
          ytAnimRafRef.current = window.requestAnimationFrame(step);
        } else {
          ytAnimRafRef.current = null;
          if (cardRef.current) {
            cardRef.current.style.willChange = 'auto';
            cardRef.current.removeAttribute('data-yt-dragging');
          }
          settleState();
        }
      };
      ytAnimRafRef.current = window.requestAnimationFrame(step);
    },
    [
      stopMotionLoops,
      clearPendingTapTimers,
      isFullscreen,
      syncYoutubeBaseRectMetrics,
      applyYoutubeFrame,
      applyMiniPixelRect,
      resolveYoutubeTopOffset,
      hideControlsNow,
      onFloatingChange,
    ]
  );

  const launchMiniPipSpring = useCallback(
    (startRect: PipRect, initVx: number, initVy: number) => {
      stopMotionLoops();
      const viewport = getViewportSize();
      const headerH = getHeaderHeight();
      // Allow docking against ANY screen edge (top, bottom, left, right) with elastic bounce-back when crossed
      const topSafeInset = 8;
      const ar = aspectRatioRef.current || 16 / 9;
      const bounds = getMiniPipBounds(
        startRect.width,
        viewport,
        ar,
        headerH,
        topSafeInset
      );

      const projectedX = startRect.x + initVx * 0.095;
      const projectedY = startRect.y + initVy * 0.095;
      const targetX = Math.max(bounds.minX, Math.min(bounds.maxX, projectedX));
      const targetY = Math.max(bounds.minY, Math.min(bounds.maxY, projectedY));

      let x = startRect.x;
      let y = startRect.y;
      let vx = initVx * 0.65;
      let vy = initVy * 0.65;
      let lastNow = performance.now();

      if (cardRef.current) {
        cardRef.current.style.willChange = 'transform';
        cardRef.current.setAttribute('data-yt-dragging', 'true');
      }

      const tick = (now: number) => {
        const dt = (now - lastNow) / 1000;
        lastNow = now;
        const sx = stepDampedSpring({ value: x, target: targetX, velocity: vx }, dt, 270, 20);
        const sy = stepDampedSpring({ value: y, target: targetY, velocity: vy }, dt, 270, 20);
        x = sx.value;
        y = sy.value;
        vx = sx.velocity;
        vy = sy.velocity;

        const nextRect: PipRect = { x, y, width: bounds.width };
        pipRectRef.current = nextRect;
        if (ytModeRef.current) {
          ytCustomMiniRectRef.current = nextRect;
        }
        applyFloatingRect(nextRect);

        if (!sx.settled || !sy.settled) {
          springRafRef.current = window.requestAnimationFrame(tick);
        } else {
          springRafRef.current = null;
          if (cardRef.current) {
            cardRef.current.style.willChange = 'auto';
            cardRef.current.removeAttribute('data-yt-dragging');
          }
          const settledRect: PipRect = {
            x: Math.round(targetX),
            y: Math.round(targetY),
            width: bounds.width,
          };
          pipRectRef.current = settledRect;
          if (ytModeRef.current) {
            ytCustomMiniRectRef.current = settledRect;
          }
          applyFloatingRect(settledRect);
        }
      };
      springRafRef.current = window.requestAnimationFrame(tick);
    },
    [stopMotionLoops, getHeaderHeight, resolveYoutubeTopOffset, applyFloatingRect]
  );

  // Clean up any running transition / spring loop on unmount
  useEffect(() => {
    return () => {
      stopMotionLoops();
    };
  }, [stopMotionLoops]);

  // Check Android overlay permission once per mount/resume (device-level, independent of stream URL)
  useEffect(() => {
    if (!nativeDockCapability) {
      setNativeOverlayPerm(false);
      return;
    }
    let cancelled = false;
    const checkPerm = async () => {
      const st = await getNativeOverlayStatus().catch(() => ({ canDrawOverlays: false }));
      if (!cancelled) {
        const granted = Boolean(st.canDrawOverlays);
        setNativeOverlayPerm(granted);
        if (granted && pendingAutoExoAfterPermRef.current) {
          pendingAutoExoAfterPermRef.current = false;
          setOverlayHint(null);
          setErrorMsg(null);
          setForceNativeExoFallback(true);
        }
      }
    };
    void checkPerm();
    const onVis = () => {
      if (document.visibilityState === 'visible') {
        void checkPerm();
      }
    };
    document.addEventListener('visibilitychange', onVis);
    return () => {
      cancelled = true;
      document.removeEventListener('visibilitychange', onVis);
    };
  }, [nativeDockCapability]);

  // Single-engine native ExoPlayer lifecycle (docked inside videoWrapRef for 0ms zero-reload switching)
  useEffect(() => {
    if (!useSingleNativeEngine) return;
    let cancelled = false;
    const isSameStreamRetry = lastStreamKeyRef.current === displayStreamUrl;
    if (!isSameStreamRetry) {
      lastStreamKeyRef.current = displayStreamUrl;
      lastPlayedPosMsRef.current = 0;
    }
    const seedSeekMs =
      !isSameStreamRetry &&
      typeof initialSeekSeconds === 'number' &&
      Number.isFinite(initialSeekSeconds) &&
      initialSeekSeconds > 0
        ? Math.round(initialSeekSeconds * 1000)
        : 0;
    const resumeFromMs = isSameStreamRetry
      ? Math.max(0, lastPlayedPosMsRef.current)
      : seedSeekMs;

    setStatus('loading');
    setErrorMsg(null);
    setNativePosMs(resumeFromMs);
    if (!isSameStreamRetry) {
      setNativeDurMs(0);
      lastReportedDurSecRef.current = 0;
      lastReportedPosSecRef.current = 0;
    }
    setUsingWebViewRelay(false);
    nativeDockedStartedRef.current = false;

    const boot = async () => {
      if (!displayStreamUrl || !/^https?:\/\//i.test(displayStreamUrl)) {
        setStatus('error');
        setErrorMsg('视频流地址无效或已过期，请返回重试');
        return;
      }
      if (document.visibilityState !== 'visible') {
        await new Promise<void>((resolve) => {
          const onVis = () => {
            if (document.visibilityState === 'visible') {
              document.removeEventListener('visibilitychange', onVis);
              window.requestAnimationFrame(() => window.requestAnimationFrame(() => resolve()));
            }
          };
          document.addEventListener('visibilitychange', onVis);
          window.setTimeout(() => {
            document.removeEventListener('visibilitychange', onVis);
            resolve();
          }, 1500);
        });
      }
      if (cancelled) return;
      // If the exact same stream is already floating on the desktop in overlay mode, do NOT yank it
      // back into top-docked mode when the user re-enters the app!
      const preBootStatus = await getNativeOverlayStatus().catch(() => null);
      if (cancelled) return;
      if (
        preBootStatus?.running &&
        preBootStatus.mode === 'overlay' &&
        preBootStatus.revealed !== false &&
        preBootStatus.url === displayStreamUrl
      ) {
        nativeDockedStartedRef.current = true;
        isPhoneOverlayActiveRef.current = true;
        setIsPhoneOverlayActive(true);
        if (preBootStatus.ready) {
          setStatus('ready');
        }
        return;
      }

      const rect = computeDockRect();
      const preferredW = loadPreferredPipWidth();
      const widthDp = Math.max(180, Math.min(340, Math.round(preferredW ?? 250)));
      const effectivePipStreamType =
        streamType === 'hls' &&
        /\/download(?:\/|\?)|\/file\/|[?&]fid=/i.test(displayStreamUrl) &&
        !/(?:\.m3u8|\/hls\d*\/|\/v\/eyj|(?:playlist|master|index|chunklist)[^/?#]*\.txt)(?:[/?#]|$)/i.test(
          displayStreamUrl
        )
          ? 'mp4'
          : streamType;
      const res = await startNativeFloatingPip({
        url: displayStreamUrl,
        streamType: effectivePipStreamType,
        title: title || '在线播放',
        referer: requestHeaders?.referer,
        origin: requestHeaders?.origin,
        pageUrl: pageUrl || embedUrl,
        userAgent: requestHeaders?.userAgent,
        cookie: requestHeaders?.cookie,
        muted: isMuted,
        startPositionMs: resumeFromMs,
        widthDp,
        mode: 'docked',
        allowDockMode: true,
        dockRect: rect,
        useProxy,
      });
      if (cancelled) return;
      if (res.needsPermission) {
        setNativeOverlayPerm(false);
        return;
      }
      if (!res.started) {
        setStatus('error');
        setErrorMsg(res.error || '原生播放器启动失败，请重试或直开播放页');
        return;
      }
      nativeDockedStartedRef.current = true;
      isPhoneOverlayActiveRef.current = false;
      setIsPhoneOverlayActive(false);
      if (subtitleEnabledRef.current) {
        const cloudBase = getApiBaseUrl();
        void setNativeFloatingPipSubtitle({
          enabled: true,
          mode: subtitleModeRef.current,
          fontSize: subtitleFontSizeRef.current,
          enginePref: subtitleEnginePrefRef.current,
          cloudProvider: subtitleCloudProviderRef.current,
          cloudEndpoint: cloudBase ? apiUrl('/api/subtitle/transcribe-ja') : '',
          syncEnabled: subtitleSyncEnabledRef.current,
          karaokeEnabled: subtitleKaraokeEnabledRef.current,
          localModel: subtitleLocalModelRef.current,
          senseVoicePrecision: senseVoicePrecisionRef.current,
          tinyAsrDecodeMode: tinyAsrDecodeModeRef.current,
          openAsrQuant: openAsrQuantRef.current,
          asrLanguage: asrLanguageRef.current,
          asrUseItn: asrUseItnRef.current,
          asrThreads: asrThreadsRef.current,
          vadMode: vadModeRef.current,
          streamingChunkMs: streamingChunkMsRef.current,
          streamingOverlapMs: streamingOverlapMsRef.current,
          syncStrategy: syncStrategyRef.current,
          syncOffsetMs: syncOffsetMsRef.current,
        });
      }
      window.setTimeout(() => {
        if (!cancelled && !isPhoneOverlayActiveRef.current) {
          updateNativeFloatingPipBounds(computeDockRect());
        }
      }, 120);
    };
    void boot();

    const timer = window.setInterval(async () => {
      if (cancelled || statusPollInFlightRef.current || isDraggingRef.current) return;
      statusPollInFlightRef.current = true;
      let st: Awaited<ReturnType<typeof getNativeOverlayStatus>>;
      try {
        st = await getNativeOverlayStatus();
      } finally {
        statusPollInFlightRef.current = false;
      }
      if (cancelled) return;
      if (st.error) {
        setStatus('error');
        setErrorMsg(`无法播放：${st.error}`);
      } else if (st.ready) {
        setStatus((prev) => (prev === 'ready' ? prev : 'ready'));
      }
      if (typeof st.muted === 'boolean') {
        setIsMuted((prev) => (prev === st.muted ? prev : st.muted!));
      }
      if (typeof st.playing === 'boolean') {
        setIsPlaying((prev) => (prev === st.playing ? prev : st.playing!));
      }
      if (typeof st.buffering === 'boolean') {
        const wantsBuf = Boolean(
          st.buffering &&
            st.ready &&
            !st.error &&
            Date.now() >= suppressBufferingUiUntilRef.current &&
            !isPhoneOverlayActiveRef.current
        );
        if (wantsBuf) {
          if (nativeBufferingTimerRef.current === null) {
            nativeBufferingTimerRef.current = window.setTimeout(() => {
              nativeBufferingTimerRef.current = null;
              if (
                !cancelled &&
                Date.now() >= suppressBufferingUiUntilRef.current &&
                !isPhoneOverlayActiveRef.current
              ) {
                setNativeBuffering(true);
              }
            }, 800);
          }
        } else {
          if (nativeBufferingTimerRef.current !== null) {
            window.clearTimeout(nativeBufferingTimerRef.current);
            nativeBufferingTimerRef.current = null;
          }
          setNativeBuffering((prev) => (prev ? false : prev));
        }
      }
      if (typeof st.usingWebViewRelay === 'boolean') {
        setUsingWebViewRelay(st.usingWebViewRelay);
      }
      if (typeof st.androidSdk === 'number' && st.androidSdk > 0) {
        setNativeAndroidSdk((prev) => (prev === st.androidSdk ? prev : st.androidSdk!));
      }
      if (st.androidRelease) {
        setNativeAndroidRelease((prev) => (prev === st.androidRelease ? prev : st.androidRelease!));
      }
      if (st.subtitleActiveEngine) {
        setSubtitleActiveEngine((prev) =>
          prev === st.subtitleActiveEngine ? prev : st.subtitleActiveEngine!
        );
      }
      if (
        typeof st.subtitleModelDownloaded === 'boolean' ||
        typeof st.subtitleModelDownloading === 'boolean'
      ) {
        setSubtitleModelState((prev) => {
          const next = {
            ...prev,
            sherpaAvailable: st.subtitleSherpaAvailable ?? prev.sherpaAvailable,
            downloaded: st.subtitleModelDownloaded ?? prev.downloaded,
            downloading: st.subtitleModelDownloading ?? prev.downloading,
            progress: st.subtitleModelProgress ?? prev.progress,
            status: st.subtitleModelStatus ?? prev.status,
            sizeBytes: st.subtitleModelSizeBytes ?? prev.sizeBytes,
          };
          if (
            prev.sherpaAvailable === next.sherpaAvailable &&
            prev.downloaded === next.downloaded &&
            prev.downloading === next.downloading &&
            prev.progress === next.progress &&
            prev.status === next.status &&
            prev.sizeBytes === next.sizeBytes
          ) {
            return prev;
          }
          return next;
        });
      }
      if (typeof st.subtitleSyncLeadMs === 'number' && st.subtitleSyncLeadMs > 0) {
        setSubtitleSyncLeadMs((prev) =>
          prev === st.subtitleSyncLeadMs ? prev : st.subtitleSyncLeadMs!
        );
      }
      if (typeof st.subtitleMeasuredLatencyMs === 'number' && st.subtitleMeasuredLatencyMs >= 0) {
        setSubtitleMeasuredLatencyMs((prev) =>
          prev === st.subtitleMeasuredLatencyMs ? prev : st.subtitleMeasuredLatencyMs!
        );
      }
      if (typeof st.subtitleMeasuredAsrMs === 'number' && st.subtitleMeasuredAsrMs >= 0) {
        setSubtitleMeasuredAsrMs((prev) =>
          prev === st.subtitleMeasuredAsrMs ? prev : st.subtitleMeasuredAsrMs!
        );
      }
      if (typeof st.subtitleMeasuredTranslateMs === 'number' && st.subtitleMeasuredTranslateMs >= 0) {
        setSubtitleMeasuredTranslateMs((prev) =>
          prev === st.subtitleMeasuredTranslateMs ? prev : st.subtitleMeasuredTranslateMs!
        );
      }
      if (typeof st.subtitleMeasuredRtf === 'number' && st.subtitleMeasuredRtf >= 0) {
        setSubtitleMeasuredRtf((prev) =>
          Math.abs(prev - st.subtitleMeasuredRtf!) < 0.005 ? prev : st.subtitleMeasuredRtf!
        );
      }
      if (
        subtitleEnabledRef.current &&
        typeof st.subtitleSeq === 'number' &&
        st.subtitleSeq !== lastNativeSubtitleSeqRef.current
      ) {
        lastNativeSubtitleSeqRef.current = st.subtitleSeq;
        const ja = normalizeSubtitleLine(st.subtitleJa || '');
        const zh = normalizeSubtitleLine(st.subtitleZh || '');
        setSubtitleJa(ja);
        setSubtitleZh(zh);
        setSubtitleStatus(st.subtitleStatus || '');
        if (st.subtitleEngine) setSubtitleEngine(st.subtitleEngine);
        if (ja || zh) {
          setSubtitleHistory((prev) => appendSubtitleHistory(prev, ja, zh));
        }
      }
      const seekHoldActive = Date.now() < nativeSeekHoldUntilRef.current;
      if (!nativeSeekingRef.current && !seekHoldActive && typeof st.positionMs === 'number') {
        if (st.positionMs > 0) {
          lastPlayedPosMsRef.current = st.positionMs;
          lastReportedPosSecRef.current = st.positionMs / 1000;
        }
        const dur =
          typeof st.durationMs === 'number' && st.durationMs > 0
            ? st.durationMs
            : lastReportedDurSecRef.current * 1000;
        if (dur > 0) {
          updateMiniProgressBarDom(st.positionMs / dur);
        }
        // Only trigger React re-render for slider when overlay controls are actually visible
        if (controlsVisibleRef.current && !isDraggingRef.current) {
          setNativePosMs((prev) => (Math.abs(prev - st.positionMs!) >= 250 ? st.positionMs! : prev));
        }
      }
      if (typeof st.durationMs === 'number' && st.durationMs > 0) {
        const hadDuration = lastReportedDurSecRef.current > 0;
        lastReportedDurSecRef.current = st.durationMs / 1000;
        setNativeDurMs((prev) => (Math.abs(prev - st.durationMs!) >= 500 ? st.durationMs! : prev));
        if (!hadDuration && onPlaybackProgressRef.current) {
          lastReportAtMsRef.current = Date.now();
          onPlaybackProgressRef.current({
            currentTimeSeconds: lastReportedPosSecRef.current,
            durationSeconds: lastReportedDurSecRef.current,
            videoWidth: lastReportedDimsRef.current.w || undefined,
            videoHeight: lastReportedDimsRef.current.h || undefined,
          });
        }
      }
      if (
        typeof st.videoWidth === 'number' &&
        st.videoWidth > 0 &&
        typeof st.videoHeight === 'number' &&
        st.videoHeight > 0
      ) {
        lastReportedDimsRef.current = { w: st.videoWidth, h: st.videoHeight };
        const nextRatio = sanitizeAspectRatio(st.videoWidth, st.videoHeight);
        if (Math.abs(nextRatio - aspectRatioRef.current) > 0.01) {
          aspectRatioRef.current = nextRatio;
          setVideoDims({ w: st.videoWidth, h: st.videoHeight });
          if (ytModeRef.current && !isFullscreen) {
            applyYoutubeBaseLayout();
            applyYoutubeFrame(ytProgressRef.current);
          } else {
            applyAspectRatio();
            scheduleDockedBoundsSync();
          }
        }
      }
      if (onPlaybackProgressRef.current && st.ready) {
        const now = Date.now();
        if (now - lastReportAtMsRef.current >= 2500) {
          lastReportAtMsRef.current = now;
          onPlaybackProgressRef.current({
            currentTimeSeconds: lastReportedPosSecRef.current,
            durationSeconds: lastReportedDurSecRef.current,
            videoWidth: lastReportedDimsRef.current.w || undefined,
            videoHeight: lastReportedDimsRef.current.h || undefined,
          });
        }
      }
      if (st.running && (st.mode === 'overlay' || st.mode === 'docked')) {
        const overlayOn = st.mode === 'overlay';
        if (isPhoneOverlayActiveRef.current !== overlayOn) {
          isPhoneOverlayActiveRef.current = overlayOn;
          setIsPhoneOverlayActive(overlayOn);
          if (!overlayOn) {
            scheduleDockedBoundsSync();
          }
        }
      }
    }, 300);

    return () => {
      cancelled = true;
      window.clearInterval(timer);
      nativeDockedStartedRef.current = false;
      isPhoneOverlayActiveRef.current = false;
      void stopNativeFloatingPip();
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [useSingleNativeEngine, displayStreamUrl, streamType, retryNonce, useProxy]);

  // Keep docked native ExoPlayer alpha & visibility synced immediately when controls/scrub/seek/buffering state changes
  useEffect(() => {
    if (!useSingleNativeEngine || isPhoneOverlayActive) return;
    pushDockedBoundsNow(true);
  }, [
    useSingleNativeEngine,
    isPhoneOverlayActive,
    controlsVisible,
    showSubtitlePanel,
    edgeScrubbing,
    seekFeedback,
    nativeBuffering,
    status,
    errorMsg,
    isFullscreen,
    pushDockedBoundsNow,
  ]);

  // Keep docked native ExoPlayer glued pixel-perfectly on scroll / resize (skip ResizeObserver in youtubeMode to avoid feedback loops)
  useEffect(() => {
    if (!useSingleNativeEngine || isPhoneOverlayActive) return;
    scheduleDockedBoundsSync();
    const onScrollOrResize = () => scheduleDockedBoundsSync();
    window.addEventListener('resize', onScrollOrResize, { passive: true });
    window.addEventListener('orientationchange', onScrollOrResize, { passive: true });
    if (!youtubeMode) {
      window.addEventListener('scroll', onScrollOrResize, { passive: true, capture: true });
    }
    const ro =
      !youtubeMode && typeof ResizeObserver !== 'undefined' && videoWrapRef.current
        ? new ResizeObserver(() => scheduleDockedBoundsSync())
        : null;
    if (ro && videoWrapRef.current) {
      ro.observe(videoWrapRef.current);
    }
    return () => {
      if (!youtubeMode) {
        window.removeEventListener('scroll', onScrollOrResize, { capture: true } as EventListenerOptions);
      }
      window.removeEventListener('resize', onScrollOrResize);
      window.removeEventListener('orientationchange', onScrollOrResize);
      ro?.disconnect();
      if (boundsRafRef.current !== null) {
        window.cancelAnimationFrame(boundsRafRef.current);
        boundsRafRef.current = null;
      }
    };
  }, [useSingleNativeEngine, isPhoneOverlayActive, isFloating, youtubeMode, scheduleDockedBoundsSync]);

  // WebView HLS / native <video> lifecycle (used in youtubeMode, Web/iOS, or when overlay permission isn't granted)
  useEffect(() => {
    if (useSingleNativeEngine || pendingMode) return;
    if ((!youtubeMode || forceNativeExoFallback) && nativeSeamlessDockAvailable && nativeOverlayPerm === null) return;
    const video = videoRef.current;
    if (!video || !src) return;
    if (!/^https?:\/\//i.test(src) && !src.startsWith('/api/') && !src.startsWith('blob:')) {
      setStatus('error');
      setErrorMsg('视频流地址无效，请返回重试');
      return;
    }

    const rawSeedSeek = initialSeekSecondsRef.current;
    const seedSeekSec =
      typeof rawSeedSeek === 'number' && Number.isFinite(rawSeedSeek) && rawSeedSeek >= 2
        ? rawSeedSeek
        : 0;
    const seedSeekKey = seedSeekSec > 0 ? `${src}::${rawSeedSeek}` : null;
    appliedSeekKeyRef.current = null;
    setStatus('loading');
    setErrorMsg(null);
    setWebPosSec(seedSeekSec);
    setWebDurSec(0);
    setWebIsLive(false);
    setIsWebBuffering(false);
    setWebFirstFrameReady(false);
    setVideoDims({ w: 0, h: 0 });
    lastReportedDurSecRef.current = 0;
    lastReportedPosSecRef.current = seedSeekSec;
    setUsingWebViewRelay(false);
    let hls: Hls | null = null;
    let cancelled = false;
    let cleanupListeners: (() => void) | null = null;
    localMp4ProxyUrlRef.current = null;
    const applySeedSeekBeforePlay = () => {
      if (seedSeekSec <= 0 || !seedSeekKey) return;
      if (appliedSeekKeyRef.current === seedSeekKey) return;
      const dur = Number.isFinite(video.duration) && video.duration > 0 ? video.duration : undefined;
      const target = dur
        ? Math.min(Math.max(0, seedSeekSec), Math.max(0, dur - 0.25))
        : seedSeekSec;
      try {
        if (Math.abs(video.currentTime - target) > 2.5) {
          video.currentTime = target;
        }
        appliedSeekKeyRef.current = seedSeekKey;
        setWebPosSec(target);
        lastReportedPosSecRef.current = target;
        if (dur) {
          updateMiniProgressBarDom(Math.min(1, Math.max(0, target / dur)));
        }
      } catch {
        // ignore seek error before metadata ready; appliedSeekKeyRef effect will retry
      }
    };

    const formatNativeVideoError = (errCode?: number, container: StreamContainerType = 'unknown'): string =>
      buildWebViewDecodeErrorMessage(errCode, container, nativeFloatingPipAvailable);

    const canAutoPromoteToExoNow = async (): Promise<boolean> => {
      const attemptKey = `${displayStreamUrl}::${retryNonce}`;
      if (!nativeSeamlessDockAvailable || nativeAutoFallbackTriedRef.current === attemptKey) {
        return false;
      }
      if (nativeOverlayPerm === true) return true;
      if (nativeOverlayPerm === false) return false;
      const st = await getNativeOverlayStatus().catch(() => null);
      if (cancelled) return false;
      const granted = Boolean(st?.canDrawOverlays);
      setNativeOverlayPerm(granted);
      return granted;
    };

    const attachProgressiveSource = (targetUrl: string, allowAnonymousCors: boolean) => {
      if (allowAnonymousCors) {
        video.crossOrigin = 'anonymous';
      } else {
        video.removeAttribute('crossorigin');
      }
      video.src = targetUrl;
      const onCanPlay = () => {
        if (cancelled) return;
        applySeedSeekBeforePlay();
        setStatus('ready');
        void video.play().catch(() => {});
      };
      const onErr = () => {
        if (cancelled) return;
        const errCode = video.error?.code;
        const attemptKey = `${displayStreamUrl}::${retryNonce}`;

        const finishFailure = async () => {
          let sniffed: StreamContainerType = 'unknown';
          if (localMp4ProxyUrlRef.current && (errCode === 3 || errCode === 4)) {
            const probe = await probeLoopbackStreamContainer(localMp4ProxyUrlRef.current, 2200);
            if (cancelled) return;
            if (probe) {
              sniffed = probe.container;
              if (probe.container !== 'unknown') {
                setDetectedContainer(probe.container);
              }
              if (probe.totalSizeBytes) {
                setDetectedFileSizeBytes(probe.totalSizeBytes);
              }
            }
          }
          if (cancelled) return;
          if ((errCode === 3 || errCode === 4) && (await canAutoPromoteToExoNow())) {
            nativeAutoFallbackTriedRef.current = attemptKey;
            setErrorMsg(null);
            setStatus('loading');
            setForceNativeExoFallback(true);
            return;
          }
          setStatus('error');
          setErrorMsg(formatNativeVideoError(errCode, sniffed));
        };
        void finishFailure();
      };
      video.addEventListener('canplay', onCanPlay);
      video.addEventListener('error', onErr);
      cleanupListeners = () => {
        video.removeEventListener('canplay', onCanPlay);
        video.removeEventListener('error', onErr);
      };
    };

    const attachProgressiveWithProbe = async (resolvedUrl: string, cors: boolean) => {
      if (cancelled) return;
      if (resolvedUrl.startsWith('http://127.0.0.1:')) {
        localMp4ProxyUrlRef.current = resolvedUrl;
      }
      if (
        resolvedUrl.startsWith('http://127.0.0.1:') &&
        shouldProactivelySniffStreamContainer(displayStreamUrl)
      ) {
        const probe = await probeLoopbackStreamContainer(resolvedUrl, 3200);
        if (cancelled) return;
        if (probe) {
          if (probe.container !== 'unknown') {
            setDetectedContainer(probe.container);
          }
          if (probe.totalSizeBytes) {
            setDetectedFileSizeBytes(probe.totalSizeBytes);
          }
          if (isWebViewUnsupportedContainer(probe.container)) {
            const attemptKey = `${displayStreamUrl}::${retryNonce}`;
            if (await canAutoPromoteToExoNow()) {
              nativeAutoFallbackTriedRef.current = attemptKey;
              setForceNativeExoFallback(true);
              return;
            }
            setStatus('error');
            setErrorMsg(formatNativeVideoError(4, probe.container));
            return;
          }
        }
      }
      attachProgressiveSource(resolvedUrl, cors);
    };

    const shouldUseNativeLoopback = (candidateUrl: string): boolean =>
      isNativeLocalProxyAvailable() &&
      /^https?:\/\//i.test(candidateUrl) &&
      !/^http:\/\/127\.0\.0\.1:/i.test(candidateUrl);

    const resolveLoopbackOrRaw = async (candidateUrl: string): Promise<{ url: string; cors: boolean }> => {
      if (!shouldUseNativeLoopback(candidateUrl)) {
        return {
          url: candidateUrl,
          cors: candidateUrl.startsWith('/api/media-proxy') || candidateUrl.startsWith('http://127.0.0.1:'),
        };
      }
      const proxyUrl = await registerLocalStreamProxy({
        url: candidateUrl,
        referer: requestHeaders?.referer,
        origin: requestHeaders?.origin,
        userAgent: requestHeaders?.userAgent,
        cookie: requestHeaders?.cookie,
        useProxy: useProxy !== false,
      });
      if (proxyUrl) {
        return { url: proxyUrl, cors: true };
      }
      return { url: candidateUrl, cors: false };
    };

    const urlLooksHls =
      /(?:\.m3u8|\/hls\d*\/|\/v\/eyj|(?:playlist|master|index|chunklist)[^/?#]*\.txt)(?:[/?#]|$)/i.test(
        src
      );
    const effectiveWebStreamType = inferPlaybackStreamType(src, streamType);

    if (effectiveWebStreamType === 'hls' && Hls.isSupported()) {
      const CustomLoader = useCapacitorLoader
        ? createCapacitorHlsLoaderClass(requestHeaders, undefined, {
            onRelayActivated: () => setUsingWebViewRelay(true),
            useProxy,
          })
        : undefined;
      hls = new Hls({
        enableWorker: false,
        lowLatencyMode: false,
        startPosition: seedSeekSec > 0 ? seedSeekSec : -1,
        ...(CustomLoader
          ? {
              loader: CustomLoader as unknown as typeof Hls.DefaultConfig.loader,
            }
          : {}),
      });
      hlsRef.current = hls;
      hlsInitSegmentRef.current = null;
      hlsSegmentCacheRef.current = [];
      const captureHlsSegment = (
        frag: { sn?: number | string; start?: number; duration?: number; type?: string; decryptdata?: { key?: unknown } | null },
        payload: ArrayBuffer | Uint8Array | undefined,
        fromDecryptedEvent: boolean
      ) => {
        if (!payload) return;
        const bytes =
          payload instanceof Uint8Array
            ? new Uint8Array(payload.buffer, payload.byteOffset, payload.byteLength)
            : new Uint8Array(payload);
        if (bytes.byteLength < 64) return;
        if (frag.sn === 'initSegment') {
          hlsInitSegmentRef.current = new Uint8Array(bytes);
          return;
        }
        // If AES-128 encrypted, wait for FRAG_DECRYPTED so bytes are plaintext TS/fMP4
        if (!fromDecryptedEvent && frag.decryptdata && frag.decryptdata.key) {
          return;
        }
        const startSec = typeof frag.start === 'number' && Number.isFinite(frag.start) ? frag.start : 0;
        const durationSec = typeof frag.duration === 'number' && Number.isFinite(frag.duration) ? frag.duration : 4;
        const segType = frag.type || 'main';
        const seg: IngestedMediaSegment = {
          key: `${segType}:${String(frag.sn ?? '')}:${Math.round(startSec * 10)}`,
          startSec,
          durationSec,
          bytes: new Uint8Array(bytes),
          initBytes: hlsInitSegmentRef.current,
          isAudioOnly: segType === 'audio',
        };
        const cache = hlsSegmentCacheRef.current;
        if (!cache.some((item) => item.key === seg.key)) {
          cache.push(seg);
          // Cap rolling in-memory cache at 6 recent segments (~6-12MB max) to keep RAM cool
          if (cache.length > 6) {
            cache.splice(0, cache.length - 6);
          }
        }
        webSubtitleTapRef.current?.ingestMediaSegment(seg);
      };
      hls.loadSource(src);
      hls.attachMedia(video);
      hls.on(Hls.Events.FRAG_LOADED, (_event, data) => {
        captureHlsSegment(data.frag, data.payload, false);
      });
      hls.on(Hls.Events.FRAG_DECRYPTED, (_event, data) => {
        captureHlsSegment(data.frag, data.payload, true);
      });
      hls.on(Hls.Events.LEVEL_LOADED, (_event, data) => {
        const details = data?.details;
        if (!details) return;
        if (details.live) {
          setWebIsLive(true);
          return;
        }
        const total = details.totalduration;
        if (typeof total === 'number' && Number.isFinite(total) && total > 0) {
          setWebIsLive(false);
          setWebDurSec((prev) => (Math.abs(prev - total) >= 0.5 ? total : prev));
          lastReportedDurSecRef.current = total;
          if (seedSeekSec > 0 && seedSeekKey && appliedSeekKeyRef.current !== seedSeekKey) {
            const clamped = Math.min(seedSeekSec, Math.max(0, total - 0.25));
            setWebPosSec(clamped);
            updateMiniProgressBarDom(Math.min(1, Math.max(0, clamped / total)));
          }
        }
      });
      hls.on(Hls.Events.MANIFEST_PARSED, () => {
        if (seedSeekSec > 0) {
          setWebPosSec(seedSeekSec);
        }
        setStatus('ready');
        void video.play().catch(() => {});
      });
      hls.on(Hls.Events.ERROR, (_event, data) => {
        if (data.fatal) {
          setStatus('error');
          const respInfo = data.response as
            | { code?: number; text?: string }
            | undefined;
          const httpCode =
            respInfo && typeof respInfo.code === 'number' && respInfo.code > 0
              ? `HTTP ${respInfo.code}`
              : '';
          const reasonText =
            respInfo?.text && respInfo.text.trim()
              ? respInfo.text.trim()
              : data.details || '';
          if (
            reasonText === 'NON_HLS_PROGRESSIVE_STREAM' ||
            (!urlLooksHls && /manifestParsingError|manifestLoadError/i.test(data.details || ''))
          ) {
            try {
              hls?.destroy();
            } catch {
              // ignore destroy error
            }
            hls = null;
            hlsRef.current = null;
            setStatus('loading');
            setErrorMsg(null);
            void resolveLoopbackOrRaw(src).then(({ url: resolvedUrl, cors }) =>
              attachProgressiveWithProbe(resolvedUrl, cors)
            );
            return;
          }
          if (httpCode || reasonText) {
            setErrorMsg(
              `播放器加载流失败 (${[httpCode, reasonText].filter(Boolean).join(' · ')})`
            );
          } else {
            setErrorMsg('无法解码当前 HLS 流，请更换其他线路或使用直接播放入口');
          }
          if (data.type === Hls.ErrorTypes.NETWORK_ERROR) {
            hls?.destroy();
          }
        }
      });
    } else if (
      effectiveWebStreamType === 'hls' &&
      video.canPlayType('application/vnd.apple.mpegurl')
    ) {
      video.src = src;
      const onMeta = () => {
        applySeedSeekBeforePlay();
        setStatus('ready');
        void video.play().catch(() => {});
      };
      const onErr = () => {
        setStatus('error');
        setErrorMsg('系统原生播放器无法直接加载该防盗链 HLS 源，请尝试直开播放页或复制到外置播放器');
      };
      video.addEventListener('loadedmetadata', onMeta);
      video.addEventListener('error', onErr);
      cleanupListeners = () => {
        video.removeEventListener('loadedmetadata', onMeta);
        video.removeEventListener('error', onErr);
      };
    } else {
      void resolveLoopbackOrRaw(src).then(({ url: resolvedUrl, cors }) =>
        attachProgressiveWithProbe(resolvedUrl, cors)
      );
    }

    return () => {
      cancelled = true;
      localMp4ProxyUrlRef.current = null;
      cleanupListeners?.();
      if (hls) {
        hls.destroy();
      }
      hlsRef.current = null;
      if (video) {
        video.removeAttribute('src');
        video.load();
      }
    };
  }, [src, streamType, useCapacitorLoader, requestHeaders, useSingleNativeEngine, youtubeMode, forceNativeExoFallback, nativeSeamlessDockAvailable, nativeOverlayPerm, pendingMode, retryNonce, useProxy]);

  useEffect(() => {
    if (
      typeof initialSeekSeconds !== 'number' ||
      !Number.isFinite(initialSeekSeconds) ||
      initialSeekSeconds < 0
    ) {
      return;
    }
    const seekKey = `${src}::${initialSeekSeconds}`;
    if (appliedSeekKeyRef.current === seekKey) return;
    if (status !== 'ready') return;
    const video = videoRef.current;
    if (!video) return;
    const applySeek = () => {
      const dur = Number.isFinite(video.duration) && video.duration > 0 ? video.duration : undefined;
      const target = dur ? Math.min(Math.max(0, initialSeekSeconds), Math.max(0, dur - 0.25)) : initialSeekSeconds;
      try {
        // Avoid redundant double-seek / rebuffer when hls.js startPosition or pre-play seek already landed cleanly
        if (Math.abs(video.currentTime - target) <= 2.5) {
          appliedSeekKeyRef.current = seekKey;
          return;
        }
        video.currentTime = target;
        appliedSeekKeyRef.current = seekKey;
        void video.play().catch(() => {});
      } catch {
        // ignore seek error before metadata ready
      }
    };
    if (video.readyState >= 1) {
      applySeek();
      return;
    }
    const onMeta = () => applySeek();
    video.addEventListener('loadedmetadata', onMeta, { once: true });
    return () => video.removeEventListener('loadedmetadata', onMeta);
  }, [src, status, initialSeekSeconds]);

  // Sync mute, play/pause, intrinsic aspect ratio, and system PiP state from <video>
  useEffect(() => {
    const video = videoRef.current;
    if (!video) return;

    const syncDims = () => {
      const w = video.videoWidth || 0;
      const h = video.videoHeight || 0;
      if (w > 0 && h > 0) {
        aspectRatioRef.current = sanitizeAspectRatio(w, h);
        setVideoDims({ w, h });
        applyAspectRatio();
        if (isFloating && pipRectRef.current) {
          applyFloatingRect(
            clampPipRect(
              pipRectRef.current,
              getViewportSize(),
              aspectRatioRef.current,
              getHeaderHeight()
            )
          );
        }
      }
    };
    const syncMute = () => {
      const nextMuted = video.muted || video.volume === 0;
      setIsMuted(nextMuted);
      if (isPhoneOverlayActiveRef.current && !suppressNativeMuteEchoRef.current) {
        void setNativeFloatingPipMuted(nextMuted);
      }
    };
    const syncPlay = () => setIsPlaying(!video.paused && !video.ended);
    const onEnterPip = () => setIsSystemPip(true);
    const onLeavePip = () => setIsSystemPip(false);
    const onWebkitModeChange = () => {
      const wv = getWebkitPipVideo(video);
      if (wv) setIsSystemPip(wv.webkitPresentationMode === 'picture-in-picture');
    };

    const syncDuration = () => {
      if (video.duration === Infinity) {
        setWebIsLive(true);
        setWebDurSec(0);
        return;
      }
      const dur = Number.isFinite(video.duration) && video.duration > 0 ? video.duration : 0;
      if (dur > 0) {
        setWebIsLive(false);
        setWebDurSec((prev) => (Math.abs(prev - dur) >= 0.5 ? dur : prev));
        lastReportedDurSecRef.current = dur;
        const pendingSeek = initialSeekSecondsRef.current;
        if (
          typeof pendingSeek === 'number' &&
          Number.isFinite(pendingSeek) &&
          pendingSeek >= 2 &&
          appliedSeekKeyRef.current !== `${srcRef.current}::${pendingSeek}`
        ) {
          updateMiniProgressBarDom(Math.min(1, Math.max(0, pendingSeek / dur)));
        }
      }
    };
    const reportProgress = (force = false) => {
      const cur = Number.isFinite(video.currentTime) ? video.currentTime : 0;
      if (video.duration === Infinity) {
        setWebIsLive(true);
      }
      const dur = Number.isFinite(video.duration) && video.duration > 0 ? video.duration : 0;
      const pendingSeek = initialSeekSecondsRef.current;
      const awaitingInitialSeek =
        typeof pendingSeek === 'number' &&
        Number.isFinite(pendingSeek) &&
        pendingSeek >= 2 &&
        cur < 0.5 &&
        appliedSeekKeyRef.current !== `${srcRef.current}::${pendingSeek}`;
      const displayCur = awaitingInitialSeek ? (pendingSeek as number) : cur;
      if (dur > 0) {
        setWebIsLive(false);
        updateMiniProgressBarDom(Math.min(1, Math.max(0, displayCur / dur)));
        setWebDurSec((prev) => (Math.abs(prev - dur) >= 0.5 ? dur : prev));
        lastReportedDurSecRef.current = dur;
      }
      // Avoid triggering React re-renders of the entire player tree while controls are hidden or dragging
      if (!webSeekingRef.current && controlsVisibleRef.current && !isDraggingRef.current) {
        setWebPosSec(displayCur);
      }
      if (!awaitingInitialSeek && cur > 0) lastReportedPosSecRef.current = cur;
      if (video.videoWidth > 0 && video.videoHeight > 0) {
        lastReportedDimsRef.current = { w: video.videoWidth, h: video.videoHeight };
      }
      if (!onPlaybackProgressRef.current || awaitingInitialSeek) return;
      const now = Date.now();
      if (!force && now - lastReportAtMsRef.current < 2500) return;
      lastReportAtMsRef.current = now;
      onPlaybackProgressRef.current({
        currentTimeSeconds: lastReportedPosSecRef.current,
        durationSeconds: lastReportedDurSecRef.current,
        videoWidth: lastReportedDimsRef.current.w || undefined,
        videoHeight: lastReportedDimsRef.current.h || undefined,
      });
    };
    const onTimeUpdate = () => {
      if (video.readyState >= 2) {
        setWebFirstFrameReady(true);
      }
      setIsWebBuffering(false);
      reportProgress(false);
    };
    const onPauseOrSeek = () => {
      clearRebufferTimer();
      setIsWebBuffering(false);
      reportProgress(true);
    };
    const clearRebufferTimer = () => {
      if (webRebufferTimerRef.current !== null) {
        window.clearTimeout(webRebufferTimerRef.current);
        webRebufferTimerRef.current = null;
      }
    };
    const onWaiting = () => {
      clearRebufferTimer();
      if (
        isPhoneOverlayActiveRef.current ||
        video.seeking ||
        Date.now() < suppressBufferingUiUntilRef.current
      ) {
        return;
      }
      webRebufferTimerRef.current = window.setTimeout(() => {
        webRebufferTimerRef.current = null;
        if (
          !video.paused &&
          !video.ended &&
          !video.seeking &&
          !isPhoneOverlayActiveRef.current &&
          Date.now() >= suppressBufferingUiUntilRef.current
        ) {
          setIsWebBuffering(true);
        }
      }, 480);
    };
    const onFirstFrameReady = () => {
      if (video.readyState >= 2 || video.videoWidth > 0) {
        setWebFirstFrameReady(true);
      }
    };
    const onBufferingClear = () => {
      clearRebufferTimer();
      setIsWebBuffering(false);
      if (video.readyState >= 2) {
        setWebFirstFrameReady(true);
      }
    };
    const onVisFlush = () => {
      if (document.visibilityState === 'hidden') reportProgress(true);
    };

    syncDims();
    syncDuration();
    syncMute();
    syncPlay();

    video.addEventListener('loadedmetadata', syncDims);
    video.addEventListener('loadedmetadata', syncDuration);
    video.addEventListener('loadeddata', onFirstFrameReady);
    video.addEventListener('durationchange', syncDuration);
    video.addEventListener('resize', syncDims);
    video.addEventListener('volumechange', syncMute);
    video.addEventListener('play', syncPlay);
    video.addEventListener('pause', syncPlay);
    video.addEventListener('pause', onPauseOrSeek);
    video.addEventListener('seeked', onPauseOrSeek);
    video.addEventListener('waiting', onWaiting);
    video.addEventListener('playing', onBufferingClear);
    video.addEventListener('canplay', onBufferingClear);
    video.addEventListener('error', onBufferingClear);
    video.addEventListener('timeupdate', onTimeUpdate);
    video.addEventListener('ended', syncPlay);
    video.addEventListener('ended', onPauseOrSeek);
    video.addEventListener('enterpictureinpicture', onEnterPip);
    video.addEventListener('leavepictureinpicture', onLeavePip);
    video.addEventListener('webkitpresentationmodechanged', onWebkitModeChange);
    document.addEventListener('visibilitychange', onVisFlush);

    return () => {
      clearRebufferTimer();
      reportProgress(true);
      video.removeEventListener('loadedmetadata', syncDims);
      video.removeEventListener('loadedmetadata', syncDuration);
      video.removeEventListener('loadeddata', onFirstFrameReady);
      video.removeEventListener('durationchange', syncDuration);
      video.removeEventListener('resize', syncDims);
      video.removeEventListener('volumechange', syncMute);
      video.removeEventListener('play', syncPlay);
      video.removeEventListener('pause', syncPlay);
      video.removeEventListener('pause', onPauseOrSeek);
      video.removeEventListener('seeked', onPauseOrSeek);
      video.removeEventListener('waiting', onWaiting);
      video.removeEventListener('playing', onBufferingClear);
      video.removeEventListener('canplay', onBufferingClear);
      video.removeEventListener('error', onBufferingClear);
      video.removeEventListener('timeupdate', onTimeUpdate);
      video.removeEventListener('ended', syncPlay);
      video.removeEventListener('ended', onPauseOrSeek);
      video.removeEventListener('enterpictureinpicture', onEnterPip);
      video.removeEventListener('leavepictureinpicture', onLeavePip);
      video.removeEventListener('webkitpresentationmodechanged', onWebkitModeChange);
      document.removeEventListener('visibilitychange', onVisFlush);
    };
  }, [isFloating, applyAspectRatio, applyFloatingRect, getHeaderHeight]);

  // Notify parent when playback transitions to ready or error
  const prevReportedStatusRef = useRef<'loading' | 'ready' | 'error'>('loading');
  useEffect(() => {
    if (status === 'ready' && prevReportedStatusRef.current !== 'ready') {
      const video = videoRef.current;
      const dur =
        video && Number.isFinite(video.duration) && video.duration > 0
          ? video.duration
          : lastReportedDurSecRef.current;
      if (dur > 0) {
        lastReportedDurSecRef.current = dur;
        if (!useSingleNativeEngine) {
          setWebDurSec((prev) => (Math.abs(prev - dur) >= 0.5 ? dur : prev));
        }
      }
      onPlaybackReadyRef.current?.({
        durationSeconds: dur,
        videoWidth: video?.videoWidth || lastReportedDimsRef.current.w || undefined,
        videoHeight: video?.videoHeight || lastReportedDimsRef.current.h || undefined,
      });
    } else if (status === 'error' && errorMsg && prevReportedStatusRef.current !== 'error') {
      onPlaybackErrorRef.current?.(errorMsg);
    }
    prevReportedStatusRef.current = status;
  }, [status, errorMsg]);

  // Publish MediaSession title & transport actions so desktop/system PiP windows stay informative
  useEffect(() => {
    if (typeof navigator === 'undefined' || !('mediaSession' in navigator)) return;
    const video = videoRef.current;
    if (!video || status !== 'ready') return;
    try {
      if (typeof MediaMetadata !== 'undefined') {
        navigator.mediaSession.metadata = new MediaMetadata({
          title: title || '在线试播',
          artist: `云流源工坊 · ${streamType.toUpperCase()}`,
        });
      }
      navigator.mediaSession.setActionHandler('play', () => {
        void video.play().catch(() => {});
      });
      navigator.mediaSession.setActionHandler('pause', () => {
        video.pause();
      });
      navigator.mediaSession.setActionHandler('seekbackward', () => {
        video.currentTime = Math.max(0, video.currentTime - 10);
      });
      navigator.mediaSession.setActionHandler('seekforward', () => {
        const dur = Number.isFinite(video.duration) ? video.duration : video.currentTime + 10;
        video.currentTime = Math.min(dur, video.currentTime + 10);
      });
    } catch {
      // ignore restricted WebView mediaSession errors
    }
    return () => {
      try {
        navigator.mediaSession.setActionHandler('play', null);
        navigator.mediaSession.setActionHandler('pause', null);
        navigator.mediaSession.setActionHandler('seekbackward', null);
        navigator.mediaSession.setActionHandler('seekforward', null);
      } catch {
        // ignore
      }
    };
  }, [title, streamType, status]);

  // Helper to apply/release ScreenOrientation lock gracefully (native Android sensor-landscape + Web API)
  const applyOrientationPreference = useCallback(
    (mode: 'auto' | 'landscape' | 'portrait', options?: { immersive?: boolean }) => {
      const nativeMode = mode === 'landscape' ? 'sensor_landscape' : mode;
      void setNativeScreenOrientation(nativeMode, options?.immersive);
      try {
        const ori = (typeof screen !== 'undefined' ? screen.orientation : undefined) as
          | (ScreenOrientation & {
              lock?: (type: 'landscape' | 'portrait') => Promise<void>;
              unlock?: () => void;
            })
          | undefined;
        if (!ori) return;
        if (mode === 'auto') {
          ori.unlock?.();
        } else if (typeof ori.lock === 'function') {
          void ori.lock(mode).catch(() => {});
        }
      } catch {
        // Orientation lock is optional and restricted on some desktop browsers/WebViews
      }
    },
    []
  );

  // Always release landscape lock & immersive bars if the player unmounts while in landscape fullscreen
  useEffect(() => {
    return () => {
      if (fullscreenKindRef.current === 'landscape_fs') {
        void setNativeScreenOrientation('auto', false);
        try {
          (screen.orientation as ScreenOrientation & { unlock?: () => void })?.unlock?.();
        } catch {
          // ignore
        }
      }
    };
  }, []);

  // Sync cross-tab auto-floating ONLY on transitions AND never override user-pinned 应用内悬浮
  useEffect(() => {
    if (youtubeMode) return;
    const prevForced = prevForceFloatingRef.current;
    prevForceFloatingRef.current = forceFloating;
    if (forceFloating === true && prevForced !== true) {
      if (isFullscreen) {
        setIsFullscreen(false);
        setOrientationMode('auto');
        applyOrientationPreference('auto');
      }
      setIsFloating(true);
      syncDockedBoundsBurst(280);
    } else if (forceFloating === false && prevForced === true) {
      if (pinnedFloating) {
        // User explicitly chose mode 2 (应用内悬浮) — keep floating across all tab switches
        return;
      }
      setIsFloating(false);
      syncDockedBoundsBurst(280);
    }
  }, [youtubeMode, forceFloating, pinnedFloating, isFullscreen, syncDockedBoundsBurst, applyOrientationPreference]);

  // Single source of truth for YouTube mode base layout & external minimize/expand sync (zero fighting useLayoutEffects!)
  useLayoutEffect(() => {
    if (!youtubeMode || isFullscreen || isDraggingRef.current) return;
    // Synchronous handoff when exiting fullscreen via pull-down: place at exact release box BEFORE paint!
    const pendingFsExit = exitingFsSpringRef.current;
    if (pendingFsExit) {
      exitingFsSpringRef.current = null;
      applyYoutubeBaseLayout();
      applyGpuBoxTransform({
        x: pendingFsExit.fromRect.x,
        y: pendingFsExit.fromRect.y,
        width: pendingFsExit.fromRect.width,
        height: pendingFsExit.fromRect.height,
        borderRadius: 0,
      });
      animatePortraitTo(0, {
        fromRect: pendingFsExit.fromRect,
        fromProgress: pendingFsExit.fromProgress,
      });
      return;
    }
    if (youtubeMinimized && ytProgressRef.current >= 0.99 && !isYtTransitioning) {
      if (pipRectRef.current) {
        applyMiniPixelRect(pipRectRef.current);
      }
      return;
    }
    if (youtubeMinimized && ytProgressRef.current < 0.99) {
      syncYoutubeBaseRectMetrics();
      animateYoutubeTo(1);
    } else if (!youtubeMinimized && ytProgressRef.current > 0.01) {
      syncYoutubeBaseRectMetrics();
      animateYoutubeTo(0);
    } else {
      applyYoutubeBaseLayout();
      applyYoutubeFrame(youtubeMinimized ? 1 : 0);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [youtubeMode, youtubeMinimized, youtubeTopOffset, isFullscreen]);

  // Reset entrance state cleanly ONLY when a new video starts (youtubeEnterNonce changes), NEVER when expanding from mini!
  // Uses useLayoutEffect so the shared-rect flight starts on the very first paint with zero top-slot flash.
  useLayoutEffect(() => {
    if (!youtubeMode || !youtubeEnterNonce || youtubeMinimized) return;
    if (lastHandledEnterNonceRef.current === youtubeEnterNonce) return;
    lastHandledEnterNonceRef.current = youtubeEnterNonce;
    ytCustomMiniRectRef.current = null;
    ytProgressRef.current = 0;
    portraitProgressRef.current = 0;
    setIsFloating(false);
    if (pendingModeRef.current) {
      hideControlsNow();
    }
    applyYoutubeBaseLayout();

    const origin = ytOriginRectRef.current;
    const viewport = getViewportSize();
    const topBarBottom = resolveYoutubeTopOffset();
    const ar = aspectRatioRef.current || 16 / 9;
    const dockedRect = getYoutubeExpandedRect({
      viewport,
      aspectRatio: ar,
      topBarBottom,
      headerHeight: 0,
    });
    const hasOrigin =
      origin &&
      Number.isFinite(origin.width) &&
      Number.isFinite(origin.height) &&
      origin.width > 24 &&
      origin.height > 24 &&
      origin.y < viewport.height &&
      origin.y + origin.height > 0;

    if (ytEnterAnimRafRef.current !== null) {
      window.cancelAnimationFrame(ytEnterAnimRafRef.current);
      ytEnterAnimRafRef.current = null;
    }

    const expBottom = Math.round(dockedRect.y + dockedRect.videoHeight);
    if (hasOrigin && origin && cardRef.current) {
      // Smooth GPU shared-rect flight from the double-tapped history card up into top-docked player
      setYtEntering(false);
      const startX = origin.x;
      const startY = origin.y;
      const startW = origin.width;
      const startH = origin.height;
      const endX = dockedRect.x;
      const endY = dockedRect.y;
      const endW = dockedRect.width;
      const endH = dockedRect.videoHeight;
      const durationMs = 340;
      const startedAt = performance.now();

      cardRef.current.style.willChange = 'transform, opacity';
      cardRef.current.style.opacity = '0.96';
      applyGpuBoxTransform({ x: startX, y: startY, width: startW, height: startH, borderRadius: 12 });
      ytCompanionStyleRef.current?.({
        translateY: 32,
        opacity: 0,
        pointerEvents: 'none',
        topPx: expBottom,
        progress: 0,
        liveBottomPx: expBottom,
        expandedBottomPx: expBottom,
      });

      const step = (now: number) => {
        const rawT = Math.min(1, (now - startedAt) / durationMs);
        const eased = 1 - Math.pow(1 - rawT, 3.2);
        const cx = startX + (endX - startX) * eased;
        const cy = startY + (endY - startY) * eased;
        const cw = startW + (endW - startW) * eased;
        const ch = startH + (endH - startH) * eased;
        const br = 12 * (1 - eased);
        applyGpuBoxTransform({ x: cx, y: cy, width: cw, height: ch, borderRadius: br });
        if (cardRef.current) {
          cardRef.current.style.opacity = (0.96 + 0.04 * eased).toFixed(3);
        }
        const compT = Math.max(0, Math.min(1, (rawT - 0.14) / 0.86));
        const compEased = 1 - Math.pow(1 - compT, 2.6);
        ytCompanionStyleRef.current?.({
          translateY: Math.round((1 - compEased) * 32 * 10) / 10,
          opacity: Math.round(compEased * 1000) / 1000,
          pointerEvents: compEased > 0.7 ? 'auto' : 'none',
          topPx: expBottom,
          progress: 0,
          liveBottomPx: expBottom,
          expandedBottomPx: expBottom,
        });
        if (rawT < 1) {
          ytEnterAnimRafRef.current = window.requestAnimationFrame(step);
        } else {
          ytEnterAnimRafRef.current = null;
          if (cardRef.current) {
            cardRef.current.style.opacity = '';
            cardRef.current.style.willChange = 'auto';
          }
          applyYoutubeFrame(0);
        }
      };
      ytEnterAnimRafRef.current = window.requestAnimationFrame(step);
      if (!pendingModeRef.current) {
        revealControlsBriefly(2600);
      }
      return () => {
        if (ytEnterAnimRafRef.current !== null) {
          window.cancelAnimationFrame(ytEnterAnimRafRef.current);
          ytEnterAnimRafRef.current = null;
        }
        if (cardRef.current) {
          cardRef.current.style.opacity = '';
        }
      };
    }

    setYtEntering(true);
    applyYoutubeFrame(0);
    // Briefly reveal the bright-white controls (play/pause, close, fullscreen) on video start
    if (!pendingModeRef.current) {
      revealControlsBriefly(2600);
    }
    const t = window.setTimeout(() => setYtEntering(false), 260);
    return () => window.clearTimeout(t);
  }, [youtubeMode, youtubeEnterNonce, youtubeMinimized, applyYoutubeBaseLayout, applyYoutubeFrame, applyGpuBoxTransform, resolveYoutubeTopOffset, revealControlsBriefly, hideControlsNow]);

  // Smoothly reveal controls right when an instant pending cover resolves into a live stream
  useEffect(() => {
    const wasPending = prevPendingModeRef.current;
    prevPendingModeRef.current = pendingMode;
    if (pendingMode) {
      hideControlsNow();
    } else if (wasPending && !isFloating && !errorMsg) {
      revealControlsBriefly(2400);
    }
  }, [pendingMode, isFloating, errorMsg, hideControlsNow, revealControlsBriefly]);

  // Sync progress line smoothly on mount / source change using pure GPU scaleX
  useEffect(() => {
    if (useSingleNativeEngine) {
      const ratio = nativeDurMs > 0 ? lastPlayedPosMsRef.current / nativeDurMs : 0;
      updateMiniProgressBarDom(ratio);
      return;
    }
    const video = videoRef.current;
    if (!video) return;
    const dur = Number.isFinite(video.duration) && video.duration > 0 ? video.duration : 0;
    const cur = Number.isFinite(video.currentTime) ? video.currentTime : 0;
    updateMiniProgressBarDom(dur > 0 ? cur / dur : 0);
  }, [isFloating, controlsVisible, useSingleNativeEngine, nativeDurMs, src, updateMiniProgressBarDom]);

  // Measure and report inline card height so history card slots stay pixel-matched with zero overlap
  useEffect(() => {
    if (!onInlineHeightChange || isFloating || isFullscreen) return;
    const el = cardRef.current;
    if (!el) return;
    const report = () => {
      const h = Math.ceil(el.getBoundingClientRect().height);
      if (h > 40 && Math.abs(h - lastReportedInlineHRef.current) >= 1) {
        lastReportedInlineHRef.current = h;
        onInlineHeightChange(h);
      }
    };
    report();
    const ro = typeof ResizeObserver !== 'undefined' ? new ResizeObserver(report) : null;
    ro?.observe(el);
    return () => ro?.disconnect();
  }, [onInlineHeightChange, isFloating, isFullscreen, status, errorMsg, videoDims.w, videoDims.h, useSingleNativeEngine]);

  // Immediately re-sync native ExoPlayer when inline dock slot position moves (e.g., switching history cards)
  useLayoutEffect(() => {
    if (!dockSyncKey || !useSingleNativeEngine || isFloating || isFullscreen || isPhoneOverlayActive) {
      return;
    }
    lastSentDockKeyRef.current = '';
    syncDockedBoundsBurst(200);
  }, [dockSyncKey, useSingleNativeEngine, isFloating, isFullscreen, isPhoneOverlayActive, syncDockedBoundsBurst]);

  // Refit strict aspect-ratio fullscreen box SYNCHRONOUSLY before paint (eliminates top/bottom enter flash!)
  useLayoutEffect(() => {
    if (isFullscreen) {
      const card = cardRef.current;
      if (card) {
        card.style.left = '';
        card.style.top = '';
        card.style.width = '';
        card.style.height = '';
        card.style.transform = '';
        card.style.transformOrigin = '';
        card.style.borderRadius = '';
        card.style.boxShadow = '';
        card.style.backgroundColor = '';
      }
    }
    applyAspectRatio();
    if (!isFullscreen) return;
    const onRefit = () => {
      window.requestAnimationFrame(() => {
        applyAspectRatio();
        if (useSingleNativeEngine) {
          scheduleDockedBoundsSync();
        }
      });
    };
    window.addEventListener('resize', onRefit, { passive: true });
    window.addEventListener('orientationchange', onRefit, { passive: true });
    const stage = fullscreenStageRef.current;
    const ro = typeof ResizeObserver !== 'undefined' && stage ? new ResizeObserver(onRefit) : null;
    if (ro && stage) ro.observe(stage);
    onRefit();
    return () => {
      window.removeEventListener('resize', onRefit);
      window.removeEventListener('orientationchange', onRefit);
      ro?.disconnect();
    };
  }, [isFullscreen, videoDims.w, videoDims.h, applyAspectRatio, useSingleNativeEngine, scheduleDockedBoundsSync]);

  // Sync native browser Fullscreen API exit (Escape / system back gesture)
  useEffect(() => {
    const onFsChange = () => {
      const fsEl =
        document.fullscreenElement ||
        (document as Document & { webkitFullscreenElement?: Element }).webkitFullscreenElement;
      if (!fsEl && nativeFsEnteredRef.current) {
        nativeFsEnteredRef.current = false;
        fullscreenKindRef.current = null;
        setIsFullscreen(false);
        setOrientationMode('auto');
        applyOrientationPreference('auto', { immersive: false });
      }
      window.requestAnimationFrame(() => {
        applyAspectRatio();
        if (useSingleNativeEngine) {
          window.setTimeout(() => scheduleDockedBoundsSync(), 120);
        }
      });
    };
    const onKeyEsc = (e: KeyboardEvent) => {
      if (e.key === 'Escape' && isFullscreen) {
        e.preventDefault();
        nativeFsEnteredRef.current = false;
        fullscreenKindRef.current = null;
        setIsFullscreen(false);
        setOrientationMode('auto');
        applyOrientationPreference('auto', { immersive: false });
        const doc = document as Document & {
          webkitFullscreenElement?: Element;
          webkitExitFullscreen?: () => Promise<void> | void;
        };
        if (document.fullscreenElement) {
          void document.exitFullscreen?.().catch(() => {});
        } else if (doc.webkitFullscreenElement) {
          void doc.webkitExitFullscreen?.();
        }
      }
    };
    document.addEventListener('fullscreenchange', onFsChange);
    document.addEventListener('webkitfullscreenchange', onFsChange);
    window.addEventListener('keydown', onKeyEsc);
    return () => {
      document.removeEventListener('fullscreenchange', onFsChange);
      document.removeEventListener('webkitfullscreenchange', onFsChange);
      window.removeEventListener('keydown', onKeyEsc);
    };
  }, [isFullscreen, useSingleNativeEngine, scheduleDockedBoundsSync, applyAspectRatio, applyOrientationPreference]);

  // Lock body scroll while in immersive fullscreen
  useEffect(() => {
    if (!isFullscreen) return;
    const prev = document.body.style.overflow;
    document.body.style.overflow = 'hidden';
    return () => {
      document.body.style.overflow = prev;
    };
  }, [isFullscreen]);

  // Non-YouTube legacy floating PiP geometry sync (YouTube mode is handled purely by GPU transform effect above)
  useLayoutEffect(() => {
    if (youtubeMode) return;
    const el = cardRef.current;
    flipPrevRectRef.current = null;

    if (!isFloating || isFullscreen) {
      clearFloatingStyles();
    } else {
      const viewport = getViewportSize();
      const headerH = getHeaderHeight();
      const nextRect = pipRectRef.current
        ? clampPipRect(pipRectRef.current, viewport, aspectRatioRef.current, headerH)
        : getDefaultPipRect(viewport, aspectRatioRef.current, loadPreferredPipWidth(), headerH);
      applyFloatingRect(nextRect);
    }

    if (useSingleNativeEngine) {
      lastSentDockKeyRef.current = '';
      syncDockedBoundsBurst(240);
      return;
    }

    if (el && typeof el.animate === 'function') {
      try {
        el.animate([{ opacity: 0.9 }, { opacity: 1 }], {
          duration: 130,
          easing: 'ease-out',
        });
      } catch {
        // ignore Web Animations API restrictions
      }
    }
  }, [youtubeMode, isFloating, isFullscreen, useSingleNativeEngine, applyFloatingRect, clearFloatingStyles, getHeaderHeight, syncDockedBoundsBurst]);

  // Keep floating PiP / YouTube docked frame safely inside viewport on window resize / rotation
  useEffect(() => {
    if (!isFloating && !youtubeMode) return;
    const handleViewportResize = () => {
      if (youtubeMode && !isFullscreen) {
        if (isFloating && pipRectRef.current) {
          const clamped = clampPipRect(
            pipRectRef.current,
            getViewportSize(),
            aspectRatioRef.current,
            0
          );
          applyMiniPixelRect(clamped);
          return;
        }
        applyYoutubeBaseLayout();
        applyYoutubeFrame(ytProgressRef.current);
        return;
      }
      if (!pipRectRef.current) return;
      const clamped = clampPipRect(
        pipRectRef.current,
        getViewportSize(),
        aspectRatioRef.current,
        getHeaderHeight()
      );
      applyFloatingRect(clamped);
    };
    window.addEventListener('resize', handleViewportResize, { passive: true });
    return () => window.removeEventListener('resize', handleViewportResize);
  }, [isFloating, youtubeMode, isFullscreen, applyYoutubeBaseLayout, applyYoutubeFrame, applyFloatingRect, getHeaderHeight]);

  const applyLocalMuteFromOverlay = useCallback((muted: boolean) => {
    const video = videoRef.current;
    suppressNativeMuteEchoRef.current = true;
    try {
      if (video) {
        video.muted = muted;
        if (!muted && video.volume === 0) {
          video.volume = 1;
        }
      }
      setIsMuted(muted);
    } finally {
      window.setTimeout(() => {
        suppressNativeMuteEchoRef.current = false;
      }, 0);
    }
  }, []);

  const suppressBufferingUi = useCallback((durationMs = 1800) => {
    suppressBufferingUiUntilRef.current = Math.max(
      suppressBufferingUiUntilRef.current,
      Date.now() + durationMs
    );
    if (webRebufferTimerRef.current !== null) {
      window.clearTimeout(webRebufferTimerRef.current);
      webRebufferTimerRef.current = null;
    }
    if (nativeBufferingTimerRef.current !== null) {
      window.clearTimeout(nativeBufferingTimerRef.current);
      nativeBufferingTimerRef.current = null;
    }
    setIsWebBuffering(false);
    setNativeBuffering(false);
  }, []);

  const applyLocalPositionFromOverlay = useCallback((positionMs?: number) => {
    const video = videoRef.current;
    if (!video || typeof positionMs !== 'number' || !Number.isFinite(positionMs) || positionMs <= 0) {
      return;
    }
    const targetSec = positionMs / 1000;
    try {
      if (Number.isFinite(video.duration) && video.duration > 0) {
        video.currentTime = Math.min(targetSec, Math.max(0, video.duration - 0.5));
      } else {
        video.currentTime = targetSec;
      }
    } catch {
      // ignore seek before metadata is loaded
    }
  }, []);

  // Keep ref in sync for event listeners
  useEffect(() => {
    isPhoneOverlayActiveRef.current = isPhoneOverlayActive;
  }, [isPhoneOverlayActive]);

  // Sync legacy dual-player overlay state (only when single-engine dock is unavailable, e.g. youtubeMode)
  useEffect(() => {
    if (!nativeFloatingPipAvailable || useSingleNativeEngine) return;
    let cancelled = false;
    let lastKnownPlaying = true;
    const syncOverlay = async () => {
      const statusInfo = await getNativeOverlayStatus();
      if (cancelled) return;

      // Self-heal guard: in dual-player/youtubeMode, a native 'docked' window MUST NEVER exist
      // because WebView owns the top-docked slot. Cleanly dismiss any stray docked window & hand off!
      if (statusInfo.running && statusInfo.mode === 'docked') {
        const lastState = await stopNativeFloatingPip().catch(() => ({
          muted: statusInfo.muted,
          positionMs: statusInfo.positionMs,
        }));
        if (cancelled) return;
        const healMuted =
          typeof lastState.muted === 'boolean' ? lastState.muted : statusInfo.muted;
        if (typeof healMuted === 'boolean') {
          applyLocalMuteFromOverlay(healMuted);
        }
        applyLocalPositionFromOverlay(lastState.positionMs ?? statusInfo.positionMs);
        isPhoneOverlayActiveRef.current = false;
        setIsPhoneOverlayActive(false);
        if (document.visibilityState === 'visible') {
          void videoRef.current?.play().catch(() => {});
        }
        return;
      }

      const wasActive = isPhoneOverlayActiveRef.current;
      // Only treat the native service as an active desktop overlay once revealed (never during invisible warmup!)
      const isRevealedOverlay = Boolean(
        statusInfo.running &&
          statusInfo.mode !== 'docked' &&
          statusInfo.revealed !== false &&
          !statusInfo.warmingUp
      );
      if (isRevealedOverlay && typeof statusInfo.playing === 'boolean') {
        lastKnownPlaying = statusInfo.playing;
      }
      if (typeof statusInfo.muted === 'boolean' && (isRevealedOverlay || wasActive)) {
        applyLocalMuteFromOverlay(statusInfo.muted);
      }
      if (wasActive && !isRevealedOverlay && !statusInfo.warmingUp) {
        suppressBufferingUi(2000);
        const lv = videoRef.current;
        if (
          lv &&
          typeof statusInfo.positionMs === 'number' &&
          statusInfo.positionMs > 0 &&
          Math.abs(lv.currentTime * 1000 - statusInfo.positionMs) > 900
        ) {
          applyLocalPositionFromOverlay(statusInfo.positionMs);
        }
        if (lastKnownPlaying && document.visibilityState === 'visible') {
          void videoRef.current?.play().catch(() => {});
        }
      }
      if (isPhoneOverlayActiveRef.current !== isRevealedOverlay) {
        isPhoneOverlayActiveRef.current = isRevealedOverlay;
        setIsPhoneOverlayActive(isRevealedOverlay);
      }
    };
    void syncOverlay();
    const onVisChange = () => {
      if (document.visibilityState === 'visible') {
        void syncOverlay();
      }
    };
    document.addEventListener('visibilitychange', onVisChange);
    const pollTimer = isPhoneOverlayActive
      ? window.setInterval(() => {
          void syncOverlay();
        }, 900)
      : null;
    return () => {
      cancelled = true;
      document.removeEventListener('visibilitychange', onVisChange);
      if (pollTimer !== null) {
        window.clearInterval(pollTimer);
      }
    };
  }, [
    nativeFloatingPipAvailable,
    useSingleNativeEngine,
    isPhoneOverlayActive,
    applyLocalMuteFromOverlay,
    applyLocalPositionFromOverlay,
  ]);

  // Keep subtitle refs synced & persist user preferences
  useEffect(() => {
    subtitleEnabledRef.current = subtitleEnabled;
    subtitleModeRef.current = subtitleMode;
    subtitleFontSizeRef.current = subtitleFontSize;
    subtitleEnginePrefRef.current = subtitleEnginePref;
    subtitleCloudProviderRef.current = subtitleCloudProvider;
    subtitleSyncEnabledRef.current = subtitleSyncEnabled;
    subtitleKaraokeEnabledRef.current = subtitleKaraokeEnabled;
    subtitleLocalModelRef.current = subtitleLocalModel;
    senseVoicePrecisionRef.current = senseVoicePrecision;
    tinyAsrDecodeModeRef.current = tinyAsrDecodeMode;
    openAsrQuantRef.current = openAsrQuant;
    asrLanguageRef.current = asrLanguage;
    asrUseItnRef.current = asrUseItn;
    asrThreadsRef.current = asrThreads;
    vadModeRef.current = vadMode;
    streamingChunkMsRef.current = streamingChunkMs;
    streamingOverlapMsRef.current = streamingOverlapMs;
    syncStrategyRef.current = syncStrategy;
    syncOffsetMsRef.current = syncOffsetMs;
    saveSubtitlePrefs({
      mode: subtitleMode,
      fontSize: subtitleFontSize,
      enginePref: subtitleEnginePref,
      cloudProvider: subtitleCloudProvider,
      syncEnabled: subtitleSyncEnabled,
      karaokeEnabled: subtitleKaraokeEnabled,
      localModel: subtitleLocalModel,
      senseVoicePrecision,
      tinyAsrDecodeMode,
      openAsrQuant,
      asrLanguage,
      asrUseItn,
      asrThreads,
      vadMode,
      streamingChunkMs,
      streamingOverlapMs,
      syncStrategy,
      syncOffsetMs,
      animeCustomUrl,
    });
  }, [
    subtitleEnabled,
    subtitleMode,
    subtitleFontSize,
    subtitleEnginePref,
    subtitleCloudProvider,
    subtitleSyncEnabled,
    subtitleKaraokeEnabled,
    subtitleLocalModel,
    senseVoicePrecision,
    tinyAsrDecodeMode,
    openAsrQuant,
    asrLanguage,
    asrUseItn,
    asrThreads,
    vadMode,
    streamingChunkMs,
    streamingOverlapMs,
    syncStrategy,
    syncOffsetMs,
    animeCustomUrl,
  ]);

  // Query native Android SDK version & offline local model status (all 5 engines)
  useEffect(() => {
    if (!nativeFloatingPipAvailable || !subtitleEnabled) return;
    let cancelled = false;
    const syncModelStatus = async () => {
      const info = await manageNativeSubtitleModel('status');
      if (cancelled || !info) return;
      if (info.androidSdk > 0) setNativeAndroidSdk(info.androidSdk);
      if (info.androidRelease) setNativeAndroidRelease(info.androidRelease);
      setSubtitleModelState({
        sherpaAvailable: info.sherpaAvailable,
        downloaded: info.downloaded,
        downloading: info.downloading,
        progress: info.progress,
        status: info.status,
        sizeBytes: info.sizeBytes,
        int8Downloaded: info.int8Downloaded,
        fp32Downloaded: info.fp32Downloaded,
        int8SizeBytes: info.int8SizeBytes,
        fp32SizeBytes: info.fp32SizeBytes,
        downloadingPrecision: info.downloadingPrecision,
        downloadingVariant: info.downloadingVariant,
        animeInt8Downloaded: info.animeInt8Downloaded,
        animeFp32Downloaded: info.animeFp32Downloaded,
        animeInt8SizeBytes: info.animeInt8SizeBytes,
        animeFp32SizeBytes: info.animeFp32SizeBytes,
        openAsrAvailable: info.openAsrAvailable,
        openAsrLoadError: info.openAsrLoadError || '',
        openAsrDownloaded: info.openAsrDownloaded,
        openAsrQ4kDownloaded: info.openAsrQ4kDownloaded,
        openAsrQ80Downloaded: info.openAsrQ80Downloaded,
        openAsrFp16Downloaded: info.openAsrFp16Downloaded,
        openAsrQ4kSizeBytes: info.openAsrQ4kSizeBytes,
        openAsrQ80SizeBytes: info.openAsrQ80SizeBytes,
        openAsrFp16SizeBytes: info.openAsrFp16SizeBytes,
        openAsrDownloading: info.openAsrDownloading,
        openAsrProgress: info.openAsrProgress,
        openAsrStatus: info.openAsrStatus,
        openAsrDownloadingQuant: info.openAsrDownloadingQuant,
        openAsrSizeBytes: info.openAsrSizeBytes,
        openAsrArch: info.openAsrArch || '',
        openAsrThreads: info.openAsrThreads || 0,
        openAsrLastInferMs: info.openAsrLastInferMs || 0,
        openAsrLastAvgRtf: info.openAsrLastAvgRtf || 0,
        tinyAsrAvailable: info.tinyAsrAvailable,
        tinyAsrDownloaded: info.tinyAsrDownloaded,
        tinyAsrDownloading: info.tinyAsrDownloading,
        tinyAsrProgress: info.tinyAsrProgress,
        tinyAsrStatus: info.tinyAsrStatus,
        tinyAsrSizeBytes: info.tinyAsrSizeBytes,
        tinyAsrArch: info.tinyAsrArch || '',
        tinyAsrThreads: info.tinyAsrThreads || 0,
        tinyAsrLastInferMs: info.tinyAsrLastInferMs || 0,
        tinyAsrLastAvgRtf: info.tinyAsrLastAvgRtf || 0,
        activeProvider: info.activeProvider || '',
        activeThreads: info.activeThreads || 0,
        lastInferMs: info.lastInferMs || 0,
        lastAvgRtf: info.lastAvgRtf || 0,
        deviceRamMb: info.deviceRamMb || 0,
        lowRamForFp32: Boolean(info.lowRamForFp32),
      });
    };
    void syncModelStatus();
    const anyDownloading =
      subtitleModelState.downloading ||
      subtitleModelState.openAsrDownloading ||
      subtitleModelState.tinyAsrDownloading;
    const poll = anyDownloading
      ? window.setInterval(() => {
          void syncModelStatus();
        }, 550)
      : null;
    return () => {
      cancelled = true;
      if (poll !== null) window.clearInterval(poll);
    };
  }, [
    nativeFloatingPipAvailable,
    subtitleEnabled,
    subtitleModelState.downloading,
    subtitleModelState.openAsrDownloading,
    subtitleModelState.tinyAsrDownloading,
  ]);

  // Push subtitle configuration (mode, font size, engine, local model & precision, peripheral params, sync & karaoke) to native ExoPlayer engine
  useEffect(() => {
    if (!useSingleNativeEngine && !isPhoneOverlayActive) return;
    lastNativeSubtitleSeqRef.current = -1;
    const cloudBase = getApiBaseUrl();
    void setNativeFloatingPipSubtitle({
      enabled: subtitleEnabled,
      mode: subtitleMode,
      fontSize: subtitleFontSize,
      enginePref: subtitleEnginePref,
      cloudProvider: subtitleCloudProvider,
      cloudEndpoint: cloudBase ? apiUrl('/api/subtitle/transcribe-ja') : '',
      syncEnabled: subtitleSyncEnabled,
      karaokeEnabled: subtitleKaraokeEnabled,
      localModel: subtitleLocalModel,
      senseVoicePrecision,
      tinyAsrDecodeMode,
      openAsrQuant,
      asrLanguage,
      asrUseItn,
      asrThreads,
      vadMode,
      streamingChunkMs,
      streamingOverlapMs,
      syncStrategy,
      syncOffsetMs,
    });
    if (!subtitleEnabled) {
      setSubtitleJa('');
      setSubtitleZh('');
      setSubtitleStatus('');
      setSubtitleEngine('');
      setSubtitleActiveEngine('none');
      solidSubtitleStoreRef.current?.setKaraoke(null);
      setSubtitleVisible(false);
    }
  }, [
    useSingleNativeEngine,
    isPhoneOverlayActive,
    subtitleEnabled,
    subtitleMode,
    subtitleFontSize,
    subtitleEnginePref,
    subtitleCloudProvider,
    subtitleSyncEnabled,
    subtitleKaraokeEnabled,
    subtitleLocalModel,
    senseVoicePrecision,
    tinyAsrDecodeMode,
    openAsrQuant,
    asrLanguage,
    asrUseItn,
    asrThreads,
    vadMode,
    streamingChunkMs,
    streamingOverlapMs,
    syncStrategy,
    syncOffsetMs,
    cloudBackendVersion,
  ]);

  // Keep SolidJS subtitle & telemetry stores synced with low-frequency UI config changes
  useEffect(() => {
    solidSubtitleStoreRef.current?.setDisplayConfig({
      mode: subtitleMode,
      fontSize: subtitleFontSize,
      karaokeEnabled: subtitleKaraokeEnabled,
      bottomClass: isFloating ? 'bottom-3' : controlsVisible ? 'bottom-12' : 'bottom-4',
    });
  }, [subtitleMode, subtitleFontSize, subtitleKaraokeEnabled, isFloating, controlsVisible]);

  useEffect(() => {
    solidSubtitleStoreRef.current?.setCaption(subtitleJa, subtitleZh);
  }, [subtitleJa, subtitleZh]);

  useEffect(() => {
    solidSubtitleStoreRef.current?.setVisible(subtitleVisible);
  }, [subtitleVisible]);

  // Web <video> real-time Japanese -> Chinese subtitle audio tap with VOD Look-Ahead Sync & 60fps SolidJS Karaoke
  useEffect(() => {
    if (useSingleNativeEngine || isPhoneOverlayActive || !subtitleEnabled) {
      webSubtitleTapRef.current?.stop();
      webSubtitleTapRef.current = null;
      solidSubtitleStoreRef.current?.setKaraoke(null);
      return;
    }
    const video = videoRef.current;
    if (!video) return;

    const bumpAutoFade = () => {
      setSubtitleVisible(true);
      if (subtitleFadeTimerRef.current !== null) {
        window.clearTimeout(subtitleFadeTimerRef.current);
      }
      subtitleFadeTimerRef.current = window.setTimeout(() => {
        subtitleFadeTimerRef.current = null;
        setSubtitleVisible(false);
      }, 5500);
    };

    const isHlsJsStream = inferPlaybackStreamType(src, streamType) === 'hls' && Hls.isSupported();
    const isNativeApp = nativeFloatingPipAvailable || isNativeSubtitleTranscribeAvailable();
    const hasCustomBackend = Boolean(getApiBaseUrl());
    const proxyMediaUrl =
      !isHlsJsStream && !isNativeApp && /^https?:\/\//i.test(displayStreamUrl)
        ? apiUrl(
            `/api/media-proxy?url=${encodeURIComponent(displayStreamUrl)}${
              requestHeaders?.referer ? `&referer=${encodeURIComponent(requestHeaders.referer)}` : ''
            }`
          )
        : undefined;

    const controller = startWebVideoSubtitleTap(
      video,
      {
        onCaption: ({ ja, zh, engine }) => {
          setSubtitleJa(ja);
          setSubtitleZh(zh);
          setSubtitleStatus('');
          if (engine) setSubtitleEngine(engine);
          setSubtitleActiveEngine(engine?.includes('本地') ? 'sherpa_local' : 'cloud');
          if (ja || zh) {
            setSubtitleHistory((prev) => appendSubtitleHistory(prev, ja, zh));
            bumpAutoFade();
          } else {
            setSubtitleVisible(false);
            solidSubtitleStoreRef.current?.setKaraoke(null);
          }
        },
        onStatus: (nextStatus, engine) => {
          setSubtitleStatus(nextStatus);
          if (engine) setSubtitleEngine(engine);
        },
        onKaraokeTick: (tick) => {
          // Push 60fps karaoke frames directly into SolidJS fine-grained signals (zero React re-renders)
          solidSubtitleStoreRef.current?.setKaraokeTick(
            tick.visible,
            tick.ja,
            tick.zh,
            tick.karaoke
          );
        },
        onSyncState: (st) => {
          if (st.leadMs > 0) setSubtitleSyncLeadMs(st.leadMs);
          if (st.measuredLatencyMs >= 0) setSubtitleMeasuredLatencyMs(st.measuredLatencyMs);
        },
      },
      {
        endpointUrl: apiUrl('/api/subtitle/transcribe-ja'),
        syncEnabled: subtitleSyncEnabled,
        segmentCaptureMode: isHlsJsStream,
        enginePref: subtitleEnginePref,
        cloudProvider: subtitleCloudProvider,
        hasCustomBackend,
        isNativeApp,
        localModel: subtitleLocalModel,
        senseVoicePrecision,
        tinyAsrDecodeMode,
        openAsrQuant,
        asrLanguage,
        asrUseItn,
        asrThreads,
        syncOffsetMs,
        proxyMediaUrl,
        attachShadowMedia: (shadowVideo) => {
          if (isHlsJsStream) {
            const CustomLoader = useCapacitorLoader
              ? createCapacitorHlsLoaderClass(requestHeaders, undefined, { useProxy })
              : undefined;
            const shadowHls = new Hls({
              enableWorker: false,
              lowLatencyMode: false,
              ...(CustomLoader
                ? { loader: CustomLoader as unknown as typeof Hls.DefaultConfig.loader }
                : {}),
            });
            shadowHls.loadSource(src);
            shadowHls.attachMedia(shadowVideo);
            return () => {
              shadowHls.destroy();
              shadowVideo.removeAttribute('src');
              shadowVideo.load();
            };
          }
          shadowVideo.src = localMp4ProxyUrlRef.current || proxyMediaUrl || src;
          return () => {
            shadowVideo.removeAttribute('src');
            shadowVideo.load();
          };
        },
      }
    );
    webSubtitleTapRef.current = controller;

    // Immediately feed any already-buffered HLS segments covering current/upcoming playback
    if (isHlsJsStream && hlsSegmentCacheRef.current.length > 0) {
      const curSec = Number.isFinite(video.currentTime) ? video.currentTime : 0;
      for (const cachedSeg of hlsSegmentCacheRef.current) {
        if (cachedSeg.startSec + cachedSeg.durationSec >= curSec - 1.5) {
          controller.ingestMediaSegment(cachedSeg);
        }
      }
    }

    const onSeeking = () => {
      controller.reset();
      setSubtitleJa('');
      setSubtitleZh('');
      solidSubtitleStoreRef.current?.setKaraoke(null);
      setSubtitleVisible(false);
      if (isHlsJsStream && hlsSegmentCacheRef.current.length > 0) {
        const targetSec = Number.isFinite(video.currentTime) ? video.currentTime : 0;
        for (const cachedSeg of hlsSegmentCacheRef.current) {
          if (cachedSeg.startSec + cachedSeg.durationSec >= targetSec - 1.5) {
            controller.ingestMediaSegment(cachedSeg);
          }
        }
      }
    };
    video.addEventListener('seeking', onSeeking);

    return () => {
      video.removeEventListener('seeking', onSeeking);
      controller.stop();
      webSubtitleTapRef.current = null;
      solidSubtitleStoreRef.current?.setKaraoke(null);
    };
  }, [
    useSingleNativeEngine,
    isPhoneOverlayActive,
    subtitleEnabled,
    subtitleSyncEnabled,
    subtitleEnginePref,
    subtitleCloudProvider,
    subtitleLocalModel,
    senseVoicePrecision,
    tinyAsrDecodeMode,
    openAsrQuant,
    asrLanguage,
    asrUseItn,
    asrThreads,
    syncOffsetMs,
    cloudBackendVersion,
    nativeFloatingPipAvailable,
    displayStreamUrl,
    src,
    streamType,
    useCapacitorLoader,
    requestHeaders,
    useProxy,
  ]);

  // Cancel any in-flight warm-up and exit system PiP cleanly on unmount
  useEffect(() => {
    return () => {
      warmupAttemptIdRef.current += 1;
      webSubtitleTapRef.current?.stop();
      webSubtitleTapRef.current = null;
      if (subtitleFadeTimerRef.current !== null) {
        window.clearTimeout(subtitleFadeTimerRef.current);
        subtitleFadeTimerRef.current = null;
      }
      if (tapSeekDebounceRef.current !== null) {
        window.clearTimeout(tapSeekDebounceRef.current);
        tapSeekDebounceRef.current = null;
      }
      if (syncBurstRafRef.current !== null) {
        window.cancelAnimationFrame(syncBurstRafRef.current);
        syncBurstRafRef.current = null;
      }
      if (
        typeof document !== 'undefined' &&
        document.pictureInPictureElement === videoRef.current
      ) {
        void document.exitPictureInPicture().catch(() => {});
      }
      try {
        const ori = (typeof screen !== 'undefined' ? screen.orientation : undefined) as
          | (ScreenOrientation & { unlock?: () => void })
          | undefined;
        ori?.unlock?.();
      } catch {
        // ignore orientation unlock restrictions
      }
      solidSubtitleStoreRef.current?.dispose();
      solidTelemetryStoreRef.current?.dispose();
    };
  }, []);

  useEffect(() => {
    if (!showSubtitlePanel) return;
    const profile = computeSyncProfilePreview({
      model: subtitleLocalModel,
      svPrecision: senseVoicePrecision,
      tinyDecodeMode: tinyAsrDecodeMode,
      openAsrQuant,
      syncStrategy,
      streamingChunkMs,
      measuredRtf: subtitleMeasuredRtf,
    });
    solidTelemetryStoreRef.current?.update({
      leadMs: subtitleSyncLeadMs > 0 ? subtitleSyncLeadMs : profile.baseLeadMs,
      syncOffsetMs,
      measuredAsrMs: subtitleMeasuredAsrMs,
      measuredRtf: subtitleMeasuredRtf,
    });
  }, [
    showSubtitlePanel,
    subtitleSyncLeadMs,
    syncOffsetMs,
    subtitleMeasuredAsrMs,
    subtitleMeasuredRtf,
    subtitleLocalModel,
    senseVoicePrecision,
    tinyAsrDecodeMode,
    openAsrQuant,
    syncStrategy,
    streamingChunkMs,
  ]);

  function handleToggleSubtitle() {
    setSubtitleEnabled((prev) => {
      const next = !prev;
      if (!next) {
        setShowSubtitleHistory(false);
        setShowCloudSettings(false);
        setSubtitleJa('');
        setSubtitleZh('');
        setSubtitleStatus('');
        solidSubtitleStoreRef.current?.setKaraoke(null);
        setSubtitleVisible(false);
      }
      return next;
    });
  }

  async function handleOpenNativeComposeAsrPanel(opts?: { defaultSubtitleEnabled?: boolean }) {
    const initialEnabled =
      typeof opts?.defaultSubtitleEnabled === 'boolean'
        ? opts.defaultSubtitleEnabled
        : subtitleEnabled;
    const res = await openNativeAsrControlPanel({
      model: subtitleLocalModel,
      precision: senseVoicePrecision,
      openAsrQuant,
      syncOffsetMs,
      asrLanguage,
      vadMode,
      syncStrategy,
      githubRepo: loadSavedUpdateRepo(),
      subtitleEnabled: initialEnabled,
      enginePref: subtitleEnginePref,
      subtitleMode,
      subtitleFontSize,
      karaokeEnabled: subtitleKaraokeEnabled,
    });
    if (!res) {
      return false;
    }
    if (res.updated) {
      if (res.model) setSubtitleLocalModel(res.model);
      if (res.precision) setSenseVoicePrecision(res.precision);
      if (res.openAsrQuant) setOpenAsrQuant(res.openAsrQuant);
      if (typeof res.syncOffsetMs === 'number') setSyncOffsetMs(res.syncOffsetMs);
      if (res.asrLanguage) setAsrLanguage(res.asrLanguage);
      if (res.vadMode) setVadMode(res.vadMode);
      if (res.syncStrategy) setSyncStrategy(res.syncStrategy);
      if (res.enginePref) setSubtitleEnginePref(res.enginePref);
      if (res.subtitleMode) setSubtitleMode(res.subtitleMode);
      if (res.subtitleFontSize) setSubtitleFontSize(res.subtitleFontSize);
      if (typeof res.karaokeEnabled === 'boolean') setSubtitleKaraokeEnabled(res.karaokeEnabled);
      if (typeof res.subtitleEnabled === 'boolean') {
        setSubtitleEnabled(res.subtitleEnabled);
        if (!res.subtitleEnabled) {
          setShowSubtitleHistory(false);
          setShowCloudSettings(false);
          setSubtitleJa('');
          setSubtitleZh('');
          setSubtitleStatus('');
          solidSubtitleStoreRef.current?.setKaraoke(null);
          setSubtitleVisible(false);
        }
      }
      if (res.openWebPanel) {
        setShowSubtitlePanel(true);
      }
    }
    const info = await manageNativeSubtitleModel('status');
    if (info) {
      setSubtitleModelState({
        sherpaAvailable: info.sherpaAvailable,
        downloaded: info.downloaded,
        downloading: info.downloading,
        progress: info.progress,
        status: info.status,
        sizeBytes: info.sizeBytes,
        int8Downloaded: info.int8Downloaded,
        fp32Downloaded: info.fp32Downloaded,
        int8SizeBytes: info.int8SizeBytes,
        fp32SizeBytes: info.fp32SizeBytes,
        downloadingPrecision: info.downloadingPrecision,
        downloadingVariant: info.downloadingVariant,
        animeInt8Downloaded: info.animeInt8Downloaded,
        animeFp32Downloaded: info.animeFp32Downloaded,
        animeInt8SizeBytes: info.animeInt8SizeBytes,
        animeFp32SizeBytes: info.animeFp32SizeBytes,
        openAsrAvailable: info.openAsrAvailable,
        openAsrLoadError: info.openAsrLoadError || '',
        openAsrDownloaded: info.openAsrDownloaded,
        openAsrQ4kDownloaded: info.openAsrQ4kDownloaded,
        openAsrQ80Downloaded: info.openAsrQ80Downloaded,
        openAsrFp16Downloaded: info.openAsrFp16Downloaded,
        openAsrQ4kSizeBytes: info.openAsrQ4kSizeBytes,
        openAsrQ80SizeBytes: info.openAsrQ80SizeBytes,
        openAsrFp16SizeBytes: info.openAsrFp16SizeBytes,
        openAsrDownloading: info.openAsrDownloading,
        openAsrProgress: info.openAsrProgress,
        openAsrStatus: info.openAsrStatus,
        openAsrDownloadingQuant: info.openAsrDownloadingQuant,
        openAsrSizeBytes: info.openAsrSizeBytes,
        openAsrArch: info.openAsrArch || '',
        openAsrThreads: info.openAsrThreads || 0,
        openAsrLastInferMs: info.openAsrLastInferMs || 0,
        openAsrLastAvgRtf: info.openAsrLastAvgRtf || 0,
        tinyAsrAvailable: info.tinyAsrAvailable,
        tinyAsrDownloaded: info.tinyAsrDownloaded,
        tinyAsrDownloading: info.tinyAsrDownloading,
        tinyAsrProgress: info.tinyAsrProgress,
        tinyAsrStatus: info.tinyAsrStatus,
        tinyAsrSizeBytes: info.tinyAsrSizeBytes,
        tinyAsrArch: info.tinyAsrArch || '',
        tinyAsrThreads: info.tinyAsrThreads || 0,
        tinyAsrLastInferMs: info.tinyAsrLastInferMs || 0,
        tinyAsrLastAvgRtf: info.tinyAsrLastAvgRtf || 0,
        activeProvider: info.activeProvider || '',
        activeThreads: info.activeThreads || 0,
        lastInferMs: info.lastInferMs || 0,
        lastAvgRtf: info.lastAvgRtf || 0,
        deviceRamMb: info.deviceRamMb || 0,
        lowRamForFp32: Boolean(info.lowRamForFp32),
      });
    }
    return true;
  }

  function handleCycleSubtitleFontSize() {
    setSubtitleFontSize((cur) => (cur === 'sm' ? 'md' : cur === 'md' ? 'lg' : 'sm'));
  }

  function handleOneTapFreeCloud() {
    setSubtitleCloudProvider('free_cloud');
    setSubtitleEnginePref('cloud');
    setConfirmDeleteTarget(null);
    setCloudBackendHint({
      ok: true,
      text: '已一键启用免费公益云端（SenseVoice CPU 优先 + GPU 限额兜底，零配置低发热）',
    });
  }

  function handleSaveCustomBackend() {
    const raw = cloudBackendInput.trim().replace(/\/+$/, '');
    if (!raw) {
      setCloudBackendHint({ ok: false, text: '请输入自建后端地址（如 https://your-server.example）' });
      return;
    }
    try {
      const parsed = new URL(raw);
      if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') {
        throw new Error('invalid_protocol');
      }
    } catch {
      setCloudBackendHint({ ok: false, text: '地址格式无效，请以 http:// 或 https:// 开头' });
      return;
    }
    setApiBaseUrl(raw);
    setCloudBackendInput(getApiBaseUrl());
    setSubtitleCloudProvider('custom_backend');
    setSubtitleEnginePref('cloud');
    setCloudBackendVersion((v) => v + 1);
    setCloudBackendHint({ ok: true, text: '已保存自建后端地址并切换至自建云端通道' });
  }

  function handleClearCustomBackend() {
    clearApiBaseUrl();
    setCloudBackendInput('');
    setSubtitleCloudProvider('free_cloud');
    setCloudBackendVersion((v) => v + 1);
    setCloudBackendHint({ ok: true, text: '已清空自建后端地址，已自动切回免费公益云端' });
  }

  async function handleTestCustomBackend() {
    const candidate = (cloudBackendInput.trim() || getApiBaseUrl()).replace(/\/+$/, '');
    if (!candidate) {
      setCloudBackendHint({ ok: false, text: '请先填入自建后端地址再测速' });
      return;
    }
    setCloudTesting(true);
    setCloudBackendHint(null);
    const t0 = Date.now();
    try {
      const ctrl = new AbortController();
      const timer = window.setTimeout(() => ctrl.abort(), 6500);
      const resp = await proxyAwareFetch(
        `${candidate}/api/subtitle/translate-ja`,
        {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ text: 'テスト' }),
          signal: ctrl.signal,
        },
        true
      );
      window.clearTimeout(timer);
      const elapsed = Date.now() - t0;
      if (!resp.ok) {
        setCloudBackendHint({ ok: false, text: `后端响应异常 (HTTP ${resp.status} · ${elapsed}ms)` });
        return;
      }
      const data = (await resp.json().catch(() => ({}))) as { zh?: string };
      setCloudBackendHint({
        ok: true,
        text: `连接正常 (${elapsed}ms${data.zh ? ` · 译文「${data.zh}」` : ''})`,
      });
    } catch {
      setCloudBackendHint({ ok: false, text: '无法连接该后端地址，请检查域名与网络或使用免费公益云端' });
    } finally {
      setCloudTesting(false);
    }
  }

  function resolveSavedGithubRepoSlug(): string {
    const appRepo = loadSavedUpdateRepo();
    if (appRepo) return appRepo;
    try {
      const wsRaw = window.localStorage.getItem('cloudstream_forge_workspaces_v1');
      if (wsRaw) {
        const list = JSON.parse(wsRaw) as Array<{
          lastGithubSync?: { owner?: string; repoName?: string };
        }>;
        if (Array.isArray(list)) {
          for (const ws of list) {
            const owner = ws?.lastGithubSync?.owner?.trim();
            const repo = ws?.lastGithubSync?.repoName?.trim();
            if (owner && repo) return `${owner}/${repo}`;
          }
        }
      }
      const raw = window.localStorage.getItem('cloudstream_forge_github_sync_v1');
      if (raw) {
        const parsed = JSON.parse(raw) as { owner?: string; repoName?: string };
        if (parsed.owner && parsed.repoName) {
          return `${parsed.owner}/${parsed.repoName}`;
        }
      }
    } catch {
      // ignore storage errors
    }
    return '';
  }

  function resolveSavedGithubToken(): string {
    try {
      const expRaw = window.localStorage.getItem('cloudstream_forge_gh_token_exp_v1');
      if (expRaw && Number(expRaw) > 0 && Date.now() > Number(expRaw)) {
        return '';
      }
      return (window.localStorage.getItem('cloudstream_forge_gh_token_v1') || '').trim();
    } catch {
      return '';
    }
  }

  async function fetchAnimeReleaseAssetUrl(
    repoSlug: string,
    targetPrecision: SenseVoicePrecision,
    token: string
  ): Promise<{ status: number; assetUrl: string }> {
    const headers: Record<string, string> = {
      Accept: 'application/vnd.github+json',
    };
    if (token) {
      headers.Authorization = `Bearer ${token}`;
    }
    const resp = await proxyAwareFetch(
      `https://api.github.com/repos/${repoSlug}/releases/tags/models-sensevoice-anime-ja`,
      { method: 'GET', headers }
    );
    if (!resp.ok) {
      return { status: resp.status, assetUrl: '' };
    }
    const data = (await resp.json().catch(() => ({}))) as {
      assets?: Array<{ name?: string; browser_download_url?: string }>;
    };
    const wantName = targetPrecision === 'fp32' ? 'model.onnx' : 'model.int8.onnx';
    const match = (data.assets || []).find(
      (a) => a.name === wantName && typeof a.browser_download_url === 'string'
    );
    return { status: 200, assetUrl: match?.browser_download_url || '' };
  }

  async function triggerAnimeCloudExport(
    repoSlug: string,
    targetPrecision: SenseVoicePrecision
  ) {
    const actionsUrl = `https://github.com/${repoSlug}/actions/workflows/export-sensevoice-models.yml`;
    const token = resolveSavedGithubToken();
    if (!token) {
      setAnimeActionNotice({
        tone: 'warn',
        text: `仓库 ${repoSlug} 尚未生成 Anime-JA ONNX Release，请点击下方打开 GitHub Actions 运行一次导出（约 3 分钟），或在「GitHub」页保存 Token 后一键自动导出。`,
        actionUrl: actionsUrl,
      });
      return;
    }
    if (animeExportPollRef.current !== null) {
      window.clearInterval(animeExportPollRef.current);
      animeExportPollRef.current = null;
    }
    setAnimeExporting(true);
    setAnimeActionNotice({
      tone: 'info',
      text: `正在向 ${repoSlug} 触发云端 ONNX 导出工作流...`,
    });
    try {
      let dispatched = false;
      for (const ref of ['main', 'master']) {
        const resp = await proxyAwareFetch(
          `https://api.github.com/repos/${repoSlug}/actions/workflows/export-sensevoice-models.yml/dispatches`,
          {
            method: 'POST',
            headers: {
              Accept: 'application/vnd.github+json',
              Authorization: `Bearer ${token}`,
              'Content-Type': 'application/json',
            },
            body: JSON.stringify({
              ref,
              inputs: { release_tag: 'models-sensevoice-anime-ja' },
            }),
          }
        );
        if (resp.status === 204 || resp.ok) {
          dispatched = true;
          break;
        }
        if (resp.status === 401 || resp.status === 403) {
          setAnimeExporting(false);
          setAnimeActionNotice({
            tone: 'warn',
            text: `GitHub Token 缺少 workflow 权限 (HTTP ${resp.status})，请点击下方手动在 GitHub Actions 页面点「Run workflow」导出一次。`,
            actionUrl: actionsUrl,
          });
          return;
        }
      }
      if (!dispatched) {
        setAnimeExporting(false);
        setAnimeActionNotice({
          tone: 'warn',
          text: `未能在 ${repoSlug} 自动触发导出工作流，请确认已同步最新代码后点击下方手动运行一次导出。`,
          actionUrl: actionsUrl,
        });
        return;
      }

      const startedAt = Date.now();
      setAnimeActionNotice({
        tone: 'info',
        text: '已触发 GitHub 云端导出（约需 2-4 分钟），完成后将自动开始下载到手机...',
        actionUrl: actionsUrl,
      });
      animeExportPollRef.current = window.setInterval(() => {
        const elapsedSec = Math.round((Date.now() - startedAt) / 1000);
        if (elapsedSec > 420) {
          if (animeExportPollRef.current !== null) {
            window.clearInterval(animeExportPollRef.current);
            animeExportPollRef.current = null;
          }
          setAnimeExporting(false);
          setAnimeActionNotice({
            tone: 'warn',
            text: '云端导出耗时较长，可点击下方查看 GitHub Actions 进度，完成后再点「下载」即可。',
            actionUrl: actionsUrl,
          });
          return;
        }
        setAnimeActionNotice({
          tone: 'info',
          text: `云端正在将 Anime-JA 权重转为 ONNX（已等待 ${elapsedSec}s），完成后自动下载...`,
          actionUrl: actionsUrl,
        });
        void fetchAnimeReleaseAssetUrl(repoSlug, targetPrecision, token)
          .then((res) => {
            if (res.status === 200 && res.assetUrl) {
              if (animeExportPollRef.current !== null) {
                window.clearInterval(animeExportPollRef.current);
                animeExportPollRef.current = null;
              }
              setAnimeExporting(false);
              setAnimeActionNotice({
                tone: 'ok',
                text: '云端 ONNX 导出完成，正在自动高速下载到手机...',
              });
              void manageNativeSubtitleModel('download', {
                model: 'sensevoice_anime_ja',
                precision: targetPrecision,
                customUrl: res.assetUrl,
                githubRepo: repoSlug,
              });
            }
          })
          .catch(() => {
            // keep polling
          });
      }, 12000);
    } catch {
      setAnimeExporting(false);
      setAnimeActionNotice({
        tone: 'warn',
        text: '无法连接 GitHub API，可点击下方直接打开 GitHub Actions 运行导出，或粘贴自定义 ONNX 直链。',
        actionUrl: actionsUrl,
      });
    }
  }

  useEffect(() => {
    return () => {
      if (animeExportPollRef.current !== null) {
        window.clearInterval(animeExportPollRef.current);
        animeExportPollRef.current = null;
      }
    };
  }, []);

  async function handleSubtitleModelAction(
    action: 'download' | 'cancel' | 'delete',
    targetModel: SubtitleLocalModel = subtitleLocalModel,
    targetPrecision: SenseVoicePrecision = senseVoicePrecision,
    targetQuant: OpenAsrQuant = openAsrQuant
  ) {
    if (action === 'delete') {
      const targetKey =
        targetModel === 'tinyasr'
          ? 'tinyasr'
          : targetModel === 'openasr'
            ? `openasr-${targetQuant}`
            : targetModel === 'sensevoice_anime_ja'
              ? `anime-${targetPrecision}`
              : `sv-${targetPrecision}`;
      if (confirmDeleteTarget !== targetKey) {
        setConfirmDeleteTarget(targetKey);
        window.setTimeout(() => {
          setConfirmDeleteTarget((cur) => (cur === targetKey ? null : cur));
        }, 3500);
        return;
      }
      setConfirmDeleteTarget(null);
    }

    let resolvedAnimeUrl = animeCustomUrl.trim();
    const savedRepoSlug = targetModel === 'sensevoice_anime_ja' ? resolveSavedGithubRepoSlug() : '';

    if (action === 'download' && targetModel === 'sensevoice_anime_ja') {
      setAnimeActionNotice(null);
      if (!resolvedAnimeUrl) {
        if (!savedRepoSlug) {
          setAnimeActionNotice({
            tone: 'warn',
            text: '未检测到绑定仓库：请先在「GitHub」页配置应用仓库，或在上方输入框粘贴 Anime-JA 的 model.int8.onnx 直链。',
          });
          return;
        }
        setAnimeActionNotice({
          tone: 'info',
          text: `正在检查 ${savedRepoSlug} 的 Anime-JA ONNX 发布包...`,
        });
        try {
          const token = resolveSavedGithubToken();
          const check = await fetchAnimeReleaseAssetUrl(savedRepoSlug, targetPrecision, token);
          if (check.status === 200 && check.assetUrl) {
            resolvedAnimeUrl = check.assetUrl;
            setAnimeActionNotice(null);
          } else if (check.status === 404 || (check.status === 200 && !check.assetUrl)) {
            await triggerAnimeCloudExport(savedRepoSlug, targetPrecision);
            return;
          } else {
            // Rate-limited or transient GitHub API error: let native downloader try release URLs directly
            setAnimeActionNotice(null);
          }
        } catch {
          setAnimeActionNotice(null);
        }
      }
    }

    const isSherpaModel =
      targetModel === 'sensevoice' ||
      targetModel === 'sensevoice_anime_ja' ||
      targetModel === 'streaming_sensevoice';
    const info = await manageNativeSubtitleModel(action, {
      model: targetModel,
      ...(isSherpaModel ? { precision: targetPrecision } : {}),
      ...(targetModel === 'openasr' ? { quant: targetQuant } : {}),
      ...(targetModel === 'sensevoice_anime_ja'
        ? {
            ...(resolvedAnimeUrl ? { customUrl: resolvedAnimeUrl } : {}),
            ...(savedRepoSlug ? { githubRepo: savedRepoSlug } : {}),
          }
        : {}),
    });
    if (!info) return;
    if (info.androidSdk > 0) setNativeAndroidSdk(info.androidSdk);
    if (info.androidRelease) setNativeAndroidRelease(info.androidRelease);
    setSubtitleModelState({
      sherpaAvailable: info.sherpaAvailable,
      downloaded: info.downloaded,
      downloading: info.downloading,
      progress: info.progress,
      status: info.status,
      sizeBytes: info.sizeBytes,
      int8Downloaded: info.int8Downloaded,
      fp32Downloaded: info.fp32Downloaded,
      int8SizeBytes: info.int8SizeBytes,
      fp32SizeBytes: info.fp32SizeBytes,
      downloadingPrecision: info.downloadingPrecision,
      downloadingVariant: info.downloadingVariant,
      animeInt8Downloaded: info.animeInt8Downloaded,
      animeFp32Downloaded: info.animeFp32Downloaded,
      animeInt8SizeBytes: info.animeInt8SizeBytes,
      animeFp32SizeBytes: info.animeFp32SizeBytes,
      openAsrAvailable: info.openAsrAvailable,
      openAsrLoadError: info.openAsrLoadError || '',
      openAsrDownloaded: info.openAsrDownloaded,
      openAsrQ4kDownloaded: info.openAsrQ4kDownloaded,
      openAsrQ80Downloaded: info.openAsrQ80Downloaded,
      openAsrFp16Downloaded: info.openAsrFp16Downloaded,
      openAsrQ4kSizeBytes: info.openAsrQ4kSizeBytes,
      openAsrQ80SizeBytes: info.openAsrQ80SizeBytes,
      openAsrFp16SizeBytes: info.openAsrFp16SizeBytes,
      openAsrDownloading: info.openAsrDownloading,
      openAsrProgress: info.openAsrProgress,
      openAsrStatus: info.openAsrStatus,
      openAsrDownloadingQuant: info.openAsrDownloadingQuant,
      openAsrSizeBytes: info.openAsrSizeBytes,
      openAsrArch: info.openAsrArch || '',
      openAsrThreads: info.openAsrThreads || 0,
      openAsrLastInferMs: info.openAsrLastInferMs || 0,
      openAsrLastAvgRtf: info.openAsrLastAvgRtf || 0,
      tinyAsrAvailable: info.tinyAsrAvailable,
      tinyAsrDownloaded: info.tinyAsrDownloaded,
      tinyAsrDownloading: info.tinyAsrDownloading,
      tinyAsrProgress: info.tinyAsrProgress,
      tinyAsrStatus: info.tinyAsrStatus,
      tinyAsrSizeBytes: info.tinyAsrSizeBytes,
      tinyAsrArch: info.tinyAsrArch || '',
      tinyAsrThreads: info.tinyAsrThreads || 0,
      tinyAsrLastInferMs: info.tinyAsrLastInferMs || 0,
      tinyAsrLastAvgRtf: info.tinyAsrLastAvgRtf || 0,
      activeProvider: info.activeProvider || '',
      activeThreads: info.activeThreads || 0,
      lastInferMs: info.lastInferMs || 0,
      lastAvgRtf: info.lastAvgRtf || 0,
      deviceRamMb: info.deviceRamMb || 0,
      lowRamForFp32: Boolean(info.lowRamForFp32),
    });
  }

  async function handleCopySubtitleHistory() {
    if (subtitleHistory.length === 0) return;
    const text = subtitleHistory
      .map((item) => [item.zh, item.ja].filter(Boolean).join('\n'))
      .join('\n\n');
    try {
      await navigator.clipboard.writeText(text);
      setCopiedTranscript(true);
      window.setTimeout(() => setCopiedTranscript(false), 1800);
    } catch {
      // ignore clipboard errors
    }
  }

  function handleToggleMute() {
    if (useSingleNativeEngine) {
      const nextMuted = !isMuted;
      setIsMuted(nextMuted);
      void setNativeFloatingPipMuted(nextMuted);
      return;
    }
    const video = videoRef.current;
    if (!video) return;
    const nextMuted = !(video.muted || video.volume === 0);
    video.muted = nextMuted;
    if (!nextMuted && video.volume === 0) {
      video.volume = 1;
    }
    setIsMuted(nextMuted);
    if (isPhoneOverlayActiveRef.current) {
      void setNativeFloatingPipMuted(nextMuted);
    }
  }

  function handleTogglePlayPause() {
    if (useSingleNativeEngine) {
      void controlNativeFloatingPip('toggle');
      setIsPlaying((p) => !p);
      return;
    }
    const video = videoRef.current;
    if (!video) return;
    if (video.paused || video.ended) {
      void video.play().catch(() => {});
    } else {
      video.pause();
    }
  }

  function handleCycleOrientationMode() {
    const next: 'auto' | 'landscape' | 'portrait' =
      orientationMode === 'auto'
        ? 'landscape'
        : orientationMode === 'landscape'
          ? 'portrait'
          : 'auto';
    setOrientationMode(next);
    applyOrientationPreference(next, { immersive: isFullscreen && next === 'landscape' });
    window.setTimeout(() => {
      applyAspectRatio();
      if (useSingleNativeEngine) scheduleDockedBoundsSync();
    }, 180);
  }

  const enterPureFullscreen = useCallback(
    (mode: 'landscape_fs' | 'portrait_fs' = 'landscape_fs') => {
      stopMotionLoops();
      setResizeIndicator(null);
      hideControlsNow();
      fullscreenKindRef.current = mode;
      portraitProgressRef.current = mode === 'portrait_fs' ? 1 : 0;
      if (isFloating) {
        setIsFloating(false);
        ytMinimizedChangeRef.current?.(false);
      }
      // Clear any inline docked/mini geometry so fixed inset-0 fills 100vw x 100% cleanly
      const card = cardRef.current;
      if (card) {
        card.style.left = '';
        card.style.top = '';
        card.style.width = '';
        card.style.height = '';
        card.style.transform = '';
        card.style.transformOrigin = '';
        card.style.borderRadius = '';
        card.style.boxShadow = '';
        card.style.backgroundColor = '';
        card.style.willChange = 'auto';
      }
      if (videoWrapRef.current) {
        videoWrapRef.current.style.transform = '';
        videoWrapRef.current.style.transition = '';
      }
      ytBaseRectRef.current = null;
      setIsFullscreen(true);
      const wantsLandscape = mode === 'landscape_fs';
      setOrientationMode(wantsLandscape ? 'landscape' : 'auto');
      applyOrientationPreference(wantsLandscape ? 'landscape' : 'auto', {
        immersive: wantsLandscape,
      });
      onViewModeChangeRef.current?.(mode);
      if (ytModeRef.current) {
        const exp = getYoutubeExpandedRect({
          viewport: getViewportSize(),
          aspectRatio: aspectRatioRef.current || 16 / 9,
          topBarBottom: resolveYoutubeTopOffset(),
          headerHeight: 0,
        });
        ytCinemaBackdropRef.current?.({
          backdropOpacity: 1,
          sheetTranslateY: 56,
          sheetScale: 0.94,
          sheetOpacity: 0,
          sheetPointerEvents: 'none',
          topCurtainOffset: -resolveYoutubeTopOffset(),
          topPx: Math.round(exp.y + exp.videoHeight),
          portraitProgress: 1,
        });
      }

      // Optional non-blocking native browser fullscreen upgrade on desktop / Web
      const el = cardRef.current as
        | (HTMLDivElement & {
            webkitRequestFullscreen?: () => Promise<void> | void;
          })
        | null;
      try {
        if (el?.requestFullscreen) {
          void el
            .requestFullscreen()
            .then(() => {
              nativeFsEnteredRef.current = true;
              if (wantsLandscape) {
                applyOrientationPreference('landscape', { immersive: true });
              }
            })
            .catch(() => {});
        } else if (el?.webkitRequestFullscreen) {
          void el.webkitRequestFullscreen();
          nativeFsEnteredRef.current = true;
        }
      } catch {
        // Pure-DOM viewport fixed fullscreen handles Android WebView & iOS reliably
      }
      window.requestAnimationFrame(() => {
        applyAspectRatio();
        if (useSingleNativeEngine) scheduleDockedBoundsSync();
      });
      if (wantsLandscape) {
        // Re-fit video & native ExoPlayer surface once Android completes the 90°/270° rotation
        for (const delay of [140, 320, 520]) {
          window.setTimeout(() => {
            applyAspectRatio();
            if (useSingleNativeEngine) scheduleDockedBoundsSync();
          }, delay);
        }
      }
    },
    [
      stopMotionLoops,
      hideControlsNow,
      isFloating,
      resolveYoutubeTopOffset,
      applyOrientationPreference,
      applyAspectRatio,
      useSingleNativeEngine,
      scheduleDockedBoundsSync,
    ]
  );

  const exitPureFullscreen = useCallback(
    (options?: {
      springToDocked?: boolean;
      fromRect?: { x: number; y: number; width: number; height: number };
      fromProgress?: number;
    }) => {
      const wasLandscapeFs = fullscreenKindRef.current === 'landscape_fs';
      nativeFsEnteredRef.current = false;
      const doc = document as Document & {
        webkitFullscreenElement?: Element;
        webkitExitFullscreen?: () => Promise<void> | void;
      };
      try {
        if (document.fullscreenElement) {
          void document.exitFullscreen?.().catch(() => {});
        } else if (doc.webkitFullscreenElement) {
          void doc.webkitExitFullscreen?.();
        }
      } catch {
        // ignore
      }
      setOrientationMode('auto');
      applyOrientationPreference('auto', { immersive: false });
      hideControlsNow();

      const wasYoutube = ytModeRef.current;
      let startRect = options?.fromRect || null;
      if (wasYoutube && !wasLandscapeFs && options?.springToDocked && !startRect && videoWrapRef.current) {
        const r = videoWrapRef.current.getBoundingClientRect();
        if (r.width > 20 && r.height > 20) {
          startRect = { x: r.left, y: r.top, width: r.width, height: r.height };
        }
      }

      const card = cardRef.current;
      if (card) {
        card.style.transform = '';
        card.style.transformOrigin = '';
        card.style.backgroundColor = '';
        card.style.willChange = 'auto';
      }
      if (videoWrapRef.current) {
        videoWrapRef.current.style.transform = '';
        videoWrapRef.current.style.transition = '';
      }

      // Portrait pull-down fullscreen uses the smooth vertical spring back to top-docked;
      // Landscape fullscreen rotates back to portrait directly so coordinates never mismatch across orientations.
      if (wasYoutube && !wasLandscapeFs && options?.springToDocked && startRect) {
        const startP = typeof options.fromProgress === 'number' ? clamp01(options.fromProgress) : 1;
        portraitProgressRef.current = startP;
        exitingFsSpringRef.current = {
          fromRect: startRect,
          fromProgress: startP,
        };
        fullscreenKindRef.current = null;
        setIsFullscreen(false);
        return;
      }

      setIsFullscreen(false);
      fullscreenKindRef.current = null;

      if (wasYoutube) {
        portraitProgressRef.current = 0;
        const restoreDockedLayout = () => {
          const base = applyYoutubeBaseLayout();
          applyYoutubeFrame(0);
          ytCinemaBackdropRef.current?.({
            backdropOpacity: 0,
            sheetTranslateY: 0,
            sheetScale: 1,
            sheetOpacity: 1,
            sheetPointerEvents: 'auto',
            topCurtainOffset: 0,
            topPx: base
              ? Math.round(base.y + base.height)
              : Math.round(resolveYoutubeTopOffset() + 240),
            portraitProgress: 0,
          });
          if (useSingleNativeEngine) scheduleDockedBoundsSync();
        };
        window.requestAnimationFrame(() => {
          restoreDockedLayout();
          onViewModeChangeRef.current?.('docked');
        });
        if (wasLandscapeFs) {
          for (const delay of [160, 340, 540]) {
            window.setTimeout(restoreDockedLayout, delay);
          }
        }
      } else {
        onViewModeChangeRef.current?.('docked');
        window.requestAnimationFrame(() => {
          applyAspectRatio();
          if (useSingleNativeEngine) scheduleDockedBoundsSync();
        });
        if (wasLandscapeFs) {
          for (const delay of [160, 340]) {
            window.setTimeout(() => {
              applyAspectRatio();
              if (useSingleNativeEngine) scheduleDockedBoundsSync();
            }, delay);
          }
        }
      }
    },
    [
      applyOrientationPreference,
      hideControlsNow,
      applyYoutubeBaseLayout,
      applyYoutubeFrame,
      resolveYoutubeTopOffset,
      applyAspectRatio,
      useSingleNativeEngine,
      scheduleDockedBoundsSync,
    ]
  );

  function handleToggleFullscreen() {
    if (isFullscreen) {
      exitPureFullscreen({ springToDocked: ytModeRef.current });
    } else {
      enterPureFullscreen('landscape_fs');
    }
  }

  useImperativeHandle(
    ref,
    () => ({
      setPortraitPullProgress(progress: number) {
        if (!ytModeRef.current || isFullscreen || isFloating) return;
        stopMotionLoops();
        applyPortraitFullscreenFrame(progress);
      },
      releasePortraitPull(velocityYPerMs: number) {
        if (!ytModeRef.current || isFullscreen || isFloating) return;
        const shouldEnter = portraitProgressRef.current > 0.22 || velocityYPerMs > 0.4;
        animatePortraitTo(shouldEnter ? 1 : 0);
      },
      enterFullscreen(mode = 'landscape_fs') {
        enterPureFullscreen(mode);
      },
      exitFullscreen() {
        exitPureFullscreen({ springToDocked: ytModeRef.current });
      },
      minimize() {
        if (ytModeRef.current) {
          ytCustomMiniRectRef.current = null;
          animateYoutubeTo(1);
        } else if (!isFloating) {
          setIsFloating(true);
          onFloatingChange?.(true, 'user');
        }
      },
      expand() {
        if (isFullscreen) {
          exitPureFullscreen({ springToDocked: ytModeRef.current });
          return;
        }
        if (ytModeRef.current) {
          animateYoutubeTo(0);
        } else if (isFloating) {
          setIsFloating(false);
          onFloatingChange?.(false, 'user');
        }
      },
    }),
    [
      isFullscreen,
      isFloating,
      stopMotionLoops,
      applyPortraitFullscreenFrame,
      animatePortraitTo,
      enterPureFullscreen,
      exitPureFullscreen,
      animateYoutubeTo,
      onFloatingChange,
    ]
  );

  function handleToggleFloatingPip() {
    setResizeIndicator(null);
    if (isFullscreen) {
      nativeFsEnteredRef.current = false;
      fullscreenKindRef.current = null;
      setIsFullscreen(false);
      setOrientationMode('auto');
      applyOrientationPreference('auto', { immersive: false });
      if (document.fullscreenElement) {
        void document.exitFullscreen?.().catch(() => {});
      }
    }
    const enteringFloat = !isFloating;
    if (youtubeMode && !isPhoneOverlayActiveRef.current) {
      animateYoutubeTo(enteringFloat ? 1 : 0);
      return;
    }
    setIsFloating(enteringFloat);
    onFloatingChange?.(enteringFloat, 'user');
    if (!enteringFloat && forceFloating) {
      onExitAutoFloating?.();
    }
    if (useSingleNativeEngine && isPhoneOverlayActiveRef.current) {
      suppressBufferingUi(1800);
      isPhoneOverlayActiveRef.current = false;
      setIsPhoneOverlayActive(false);
      lastSentDockKeyRef.current = '';
      void setNativeFloatingPipMode({ mode: 'docked', dockRect: computeDockRect() });
      window.requestAnimationFrame(() => {
        if (!isPhoneOverlayActiveRef.current) {
          syncDockedBoundsBurst(180);
        }
      });
    } else if (useSingleNativeEngine) {
      lastSentDockKeyRef.current = '';
      syncDockedBoundsBurst(220);
    }
  }

  async function handleSelectInlineMode() {
    setOverlayHint(null);
    warmupAttemptIdRef.current += 1;
    setPhoneOverlayStarting(false);

    if (youtubeMode && !isPhoneOverlayActive) {
      animateYoutubeTo(0);
      return;
    }

    if (useSingleNativeEngine && isPhoneOverlayActive) {
      suppressBufferingUi(1800);
      isPhoneOverlayActiveRef.current = false;
      setIsPhoneOverlayActive(false);
      if (isFloating) {
        setResizeIndicator(null);
        setIsFloating(false);
      }
      onFloatingChange?.(false, 'user');
      onExitAutoFloating?.();
      lastSentDockKeyRef.current = '';
      void setNativeFloatingPipMode({ mode: 'docked', dockRect: computeDockRect() });
      window.requestAnimationFrame(() => {
        if (!isPhoneOverlayActiveRef.current) {
          syncDockedBoundsBurst(180);
        }
      });
      return;
    }

    if (isPhoneOverlayActive) {
      suppressBufferingUi(2200);
      const liveStatus = await getNativeOverlayStatus().catch(() => null);
      const localVideo = videoRef.current;
      const targetPosMs =
        liveStatus && typeof liveStatus.positionMs === 'number' && liveStatus.positionMs > 0
          ? liveStatus.positionMs
          : 0;
      if (localVideo) {
        const prevMuted = localVideo.muted;
        localVideo.muted = true;
        if (targetPosMs > 0 && Math.abs(localVideo.currentTime * 1000 - targetPosMs) > 900) {
          applyLocalPositionFromOverlay(targetPosMs);
        }
        await new Promise<void>((resolve) => {
          let settled = false;
          const finish = () => {
            if (settled) return;
            settled = true;
            localVideo.removeEventListener('playing', finish);
            window.clearTimeout(timer);
            resolve();
          };
          const timer = window.setTimeout(finish, 900);
          localVideo.addEventListener('playing', finish, { once: true });
          void localVideo.play().catch(() => finish());
          if (localVideo.readyState >= 3 && !localVideo.seeking && !localVideo.paused) {
            finish();
          }
        });
        localVideo.muted = prevMuted;
      }
      const lastState = await stopNativeFloatingPip();
      isPhoneOverlayActiveRef.current = false;
      setIsPhoneOverlayActive(false);
      if (typeof lastState.muted === 'boolean') {
        applyLocalMuteFromOverlay(lastState.muted);
      }
      if (
        localVideo &&
        typeof lastState.positionMs === 'number' &&
        lastState.positionMs > 0 &&
        Math.abs(localVideo.currentTime * 1000 - lastState.positionMs) > 1600
      ) {
        applyLocalPositionFromOverlay(lastState.positionMs);
      }
      if (localVideo && localVideo.paused) {
        void localVideo.play().catch(() => {});
      }
    }
    if (isSystemPip) {
      await handleToggleSystemPip();
    }
    if (isFullscreen) {
      nativeFsEnteredRef.current = false;
      fullscreenKindRef.current = null;
      setIsFullscreen(false);
      setOrientationMode('auto');
      applyOrientationPreference('auto', { immersive: false });
      if (document.fullscreenElement) {
        void document.exitFullscreen?.().catch(() => {});
      }
    }
    setResizeIndicator(null);
    setIsFloating(false);
    onFloatingChange?.(false, 'user');
    if (forceFloating) {
      onExitAutoFloating?.();
    }
    if (useSingleNativeEngine) {
      lastSentDockKeyRef.current = '';
      syncDockedBoundsBurst(280);
    }
  }

  async function handleToggleSystemPip() {
    const video = videoRef.current;
    if (!video) return;
    try {
      const webkitVideo = getWebkitPipVideo(video);
      if (standardPipSupported) {
        if (document.pictureInPictureElement === video) {
          await document.exitPictureInPicture();
        } else {
          await video.requestPictureInPicture();
        }
        return;
      }
      if (webkitVideo && webkitVideo.webkitSetPresentationMode) {
        const nextMode =
          webkitVideo.webkitPresentationMode === 'picture-in-picture'
            ? 'inline'
            : 'picture-in-picture';
        webkitVideo.webkitSetPresentationMode(nextMode);
        return;
      }
      // Fallback to in-app floating PiP when browser lacks desktop/system PiP
      if (cardRef.current) {
        flipPrevRectRef.current = cardRef.current.getBoundingClientRect();
      }
      setIsFloating(true);
    } catch {
      if (cardRef.current) {
        flipPrevRectRef.current = cardRef.current.getBoundingClientRect();
      }
      setIsFloating(true);
    }
  }

  async function handleLaunchNativeExoFallback() {
    if (!nativeFloatingPipAvailable || !displayStreamUrl) return;
    setOverlayHint(null);
    const liveStatus = await getNativeOverlayStatus().catch(() => null);
    if (liveStatus?.canDrawOverlays && nativeSeamlessDockAvailable) {
      pendingAutoExoAfterPermRef.current = false;
      setNativeOverlayPerm(true);
      setErrorMsg(null);
      setStatus('loading');
      setForceNativeExoFallback(true);
      return;
    }
    // Permission not yet granted: ask Android overlay permission and auto-start ExoPlayer on return
    pendingAutoExoAfterPermRef.current = true;
    const preferredW = loadPreferredPipWidth();
    const widthDp = Math.max(180, Math.min(340, Math.round(preferredW ?? 250)));
    const isDirectStream =
      streamType !== 'hls' ||
      (/\/download(?:\/|\?)|\/file\/|[?&]fid=/i.test(displayStreamUrl) &&
        !/(?:\.m3u8|\/hls\d*\/|\/v\/eyj|(?:playlist|master|index|chunklist)[^/?#]*\.txt)(?:[/?#]|$)/i.test(
          displayStreamUrl
        ));
    const res = await startNativeFloatingPip({
      url: displayStreamUrl,
      streamType: isDirectStream ? 'mp4' : streamType,
      title: title || '内置硬解播放',
      referer: requestHeaders?.referer,
      origin: requestHeaders?.origin,
      pageUrl: pageUrl || embedUrl,
      userAgent: requestHeaders?.userAgent,
      cookie: requestHeaders?.cookie,
      muted: isMuted,
      startPositionMs: Math.max(0, lastPlayedPosMsRef.current),
      widthDp,
      mode: 'overlay',
      allowDockMode: false,
      dockRect: computeDockRect(),
      useProxy,
    });
    if (res.needsPermission) {
      setOverlayHint('开启「显示在其他应用上层」权限并返回后，将自动使用内置 ExoPlayer 硬解播放');
      return;
    }
    if (res.started) {
      pendingAutoExoAfterPermRef.current = false;
      setErrorMsg(null);
      isPhoneOverlayActiveRef.current = true;
      setIsPhoneOverlayActive(true);
      setStatus('ready');
    } else if (res.error) {
      pendingAutoExoAfterPermRef.current = false;
      setOverlayHint(res.error);
    }
  }

  async function handleTogglePhoneOverlay() {
    if (!nativeFloatingPipAvailable) return;
    setOverlayHint(null);

    // FAST PATH: Single shared Media3 ExoPlayer — 0ms reload, 0 frame drop, 0 audio gap!
    if (useSingleNativeEngine && nativeDockedStartedRef.current) {
      suppressBufferingUi(1800);
      if (isPhoneOverlayActive) {
        isPhoneOverlayActiveRef.current = false;
        setIsPhoneOverlayActive(false);
        lastSentDockKeyRef.current = '';
        void setNativeFloatingPipMode({ mode: 'docked', dockRect: computeDockRect() });
        window.requestAnimationFrame(() => {
          if (!isPhoneOverlayActiveRef.current) {
            syncDockedBoundsBurst(180);
          }
        });
      } else {
        const preferredW = loadPreferredPipWidth();
        const overlayWidthDp = Math.max(180, Math.min(340, Math.round(preferredW ?? 250)));
        isPhoneOverlayActiveRef.current = true;
        setIsPhoneOverlayActive(true);
        void setNativeFloatingPipMode({ mode: 'overlay', overlayWidthDp });
        if (isFloating) {
          setIsFloating(false);
          onFloatingChange?.(false, 'user');
        }
      }
      return;
    }

    if (isPhoneOverlayActive) {
      // Seamless return: suppress rebuffer flashes, overlap muted Web <video> until actually playing,
      // and ONLY close FloatingPipService once the inline frame is rolling cleanly!
      suppressBufferingUi(2200);
      const liveStatus = await getNativeOverlayStatus().catch(() => null);
      const localVideo = videoRef.current;
      const targetPosMs =
        liveStatus && typeof liveStatus.positionMs === 'number' && liveStatus.positionMs > 0
          ? liveStatus.positionMs
          : 0;
      const targetMuted =
        liveStatus && typeof liveStatus.muted === 'boolean' ? liveStatus.muted : isMuted;

      if (localVideo) {
        const prevMuted = localVideo.muted;
        localVideo.muted = true; // Keep silent during handoff overlap so there is no double-audio echo
        if (targetPosMs > 0 && Math.abs(localVideo.currentTime * 1000 - targetPosMs) > 900) {
          applyLocalPositionFromOverlay(targetPosMs);
        }
        await new Promise<void>((resolve) => {
          let settled = false;
          const finish = () => {
            if (settled) return;
            settled = true;
            localVideo.removeEventListener('playing', finish);
            window.clearTimeout(timer);
            resolve();
          };
          const timer = window.setTimeout(finish, 900);
          localVideo.addEventListener('playing', finish, { once: true });
          void localVideo.play().catch(() => finish());
          if (localVideo.readyState >= 3 && !localVideo.seeking && !localVideo.paused) {
            finish();
          }
        });
        localVideo.muted = prevMuted;
      }

      const lastState = await stopNativeFloatingPip();
      isPhoneOverlayActiveRef.current = false;
      setIsPhoneOverlayActive(false);
      const finalMuted =
        typeof lastState.muted === 'boolean' ? lastState.muted : targetMuted;
      applyLocalMuteFromOverlay(finalMuted);
      if (
        typeof lastState.positionMs === 'number' &&
        lastState.positionMs > 0 &&
        localVideo &&
        Math.abs(localVideo.currentTime * 1000 - lastState.positionMs) > 1600
      ) {
        applyLocalPositionFromOverlay(lastState.positionMs);
      }
      if (localVideo && localVideo.paused) {
        void localVideo.play().catch(() => {});
      }
      return;
    }

    // Cancel any previous warm-up attempt if tapped again while warming
    if (phoneOverlayStarting) {
      warmupAttemptIdRef.current += 1;
      setPhoneOverlayStarting(false);
      void stopNativeFloatingPip();
      return;
    }

    const video = videoRef.current;
    const startPositionMs =
      video && Number.isFinite(video.currentTime) && video.currentTime > 0
        ? Math.round(video.currentTime * 1000)
        : 0;
    const preferredW = loadPreferredPipWidth();
    const widthDp = Math.max(180, Math.min(340, Math.round(preferredW ?? 250)));
    const effectiveMuted = Boolean(video?.muted || video?.volume === 0 || isMuted);
    const dockRectNow = computeDockRect();
    const isDirectMp4 =
      streamType !== 'hls' ||
      (/\/download(?:\/|\?)|\/file\/|[?&]fid=/i.test(displayStreamUrl) &&
        !/(?:\.m3u8|\/hls\d*\/|\/v\/eyj|(?:playlist|master|index|chunklist)[^/?#]*\.txt)(?:[/?#]|$)/i.test(
          displayStreamUrl
        ));
    const effectiveOverlayStreamType = isDirectMp4 ? 'mp4' : streamType;

    // Keep inline <video> playing uninterrupted while FloatingPipService buffers silently & invisibly at exact docked slot!
    const attemptId = ++warmupAttemptIdRef.current;
    setPhoneOverlayStarting(true);
    try {
      // Keep warm-up lead tight so ExoPlayer lands close to live playback without extra catch-up seeks
      const leadCompMs = video && !video.paused ? (isDirectMp4 ? 1200 : 400) : 0;
      const res = await startNativeFloatingPip({
        url: displayStreamUrl,
        streamType: effectiveOverlayStreamType,
        title: title || '悬浮试播',
        referer: requestHeaders?.referer,
        origin: requestHeaders?.origin,
        pageUrl: pageUrl || embedUrl,
        userAgent: requestHeaders?.userAgent,
        cookie: requestHeaders?.cookie,
        muted: effectiveMuted,
        startPositionMs: startPositionMs + leadCompMs,
        widthDp,
        mode: 'overlay',
        allowDockMode: false,
        dockRect: dockRectNow,
        warmup: true,
        useProxy,
      });

      if (attemptId !== warmupAttemptIdRef.current) return;

      if (res.needsPermission) {
        setOverlayHint('请先开启「显示在其他应用上层」权限后再点击置顶图标');
        return;
      }
      if (!res.started) {
        if (res.error) setOverlayHint(res.error);
        return;
      }

      const launchSeq = res.launchSeq || 0;
      // Allow slightly longer silent warmup budget for multi-GB MP4s while inline <video> stays 100% smooth
      const warmupTimeoutMs = isDirectMp4 ? 18000 : 12000;
      const deadline = Date.now() + warmupTimeoutMs;
      let sawServiceRunning = false;
      let firstReadyAtMs = 0;
      let catchUpIssuedAtMs = 0;

      while (Date.now() < deadline) {
        await new Promise((r) => window.setTimeout(r, 50));
        if (attemptId !== warmupAttemptIdRef.current) return;
        const st = await getNativeOverlayStatus();
        if (attemptId !== warmupAttemptIdRef.current) return;

        // Ignore stale status snapshots from an earlier launchSeq while startForegroundService is booting
        if (launchSeq > 0 && typeof st.launchSeq === 'number' && st.launchSeq < launchSeq) {
          continue;
        }
        if (st.error) {
          setOverlayHint(`置顶悬浮无法播放：${st.error}`);
          void stopNativeFloatingPip();
          return;
        }
        if (st.running) {
          sawServiceRunning = true;
        } else if (sawServiceRunning) {
          setOverlayHint('置顶悬浮启动被取消或当前线路暂不支持系统解码');
          return;
        } else {
          // Wait briefly for startForegroundService IPC to execute onStartCommand
          continue;
        }

        if (!st.ready) continue;

        const now = Date.now();
        if (firstReadyAtMs === 0) {
          firstReadyAtMs = now;
        }
        // Prefer waiting for a real rendered first frame on TextureView (fallback after 550ms for older APKs)
        const frameReady =
          st.firstFrameRendered === true ||
          (st.firstFrameRendered === undefined && st.ready) ||
          now - firstReadyAtMs >= 550;
        if (!frameReady) continue;

        const liveVideo = videoRef.current;
        const livePosMs =
          liveVideo && Number.isFinite(liveVideo.currentTime) && liveVideo.currentTime > 0
            ? Math.round(liveVideo.currentTime * 1000)
            : startPositionMs;
        const liveMuted = Boolean(liveVideo?.muted || liveVideo?.volume === 0 || isMuted);

        // Two-stage silent catch-up: if huge MP4 moov parsing took >2.5s and ExoPlayer fell behind
        // live inline playback, seek ONCE while still invisible (keeping inline video playing!) instead
        // of causing a post-reveal pause/stutter!
        const driftMs =
          typeof st.positionMs === 'number' ? Math.abs(livePosMs - st.positionMs) : 0;
        if (
          catchUpIssuedAtMs === 0 &&
          liveVideo &&
          !liveVideo.paused &&
          driftMs > 2400 &&
          deadline - now > 3200
        ) {
          catchUpIssuedAtMs = now;
          firstReadyAtMs = 0;
          const catchUpLead = isDirectMp4 ? 1100 : 500;
          await controlNativeFloatingPip('seek', livePosMs + catchUpLead);
          await new Promise((r) => window.setTimeout(r, 180));
          continue;
        }

        // If a catch-up seek was issued, wait briefly until ExoPlayer resumes playing or up to 3.2s
        if (
          catchUpIssuedAtMs > 0 &&
          !st.playing &&
          st.firstFrameRendered !== true &&
          now - catchUpIssuedAtMs < 3200
        ) {
          continue;
        }

        // Mute inline video at exact handoff millisecond so zero double-audio overlap while overlay settles
        suppressBufferingUi(1600);
        if (liveVideo) {
          liveVideo.muted = true;
        }
        // Pass skipSeek: true because we already synchronized during silent warmup -> 0ms re-seek pause!
        await revealNativeFloatingPip({
          muted: liveMuted,
          positionMs: livePosMs,
          skipSeek: true,
          launchSeq,
        });
        if (liveVideo) {
          if (!liveVideo.paused) {
            liveVideo.pause();
          }
          liveVideo.muted = liveMuted;
        }
        isPhoneOverlayActiveRef.current = true;
        setIsPhoneOverlayActive(true);
        if (isFloating) {
          if (cardRef.current) {
            flipPrevRectRef.current = cardRef.current.getBoundingClientRect();
          }
          setIsFloating(false);
        }
        return;
      }

      // Timed out waiting for first frame — keep inline playback running uninterrupted
      void stopNativeFloatingPip();
      setOverlayHint('当前线路缓冲较慢，已保持页面内流畅播放，可稍后重试');
    } finally {
      if (attemptId === warmupAttemptIdRef.current) {
        setPhoneOverlayStarting(false);
      }
    }
  }

  async function handleStopPhoneOverlayOnly() {
    warmupAttemptIdRef.current += 1;
    setPhoneOverlayStarting(false);
    const lastState = await stopNativeFloatingPip();
    isPhoneOverlayActiveRef.current = false;
    setIsPhoneOverlayActive(false);
    if (typeof lastState.muted === 'boolean') {
      applyLocalMuteFromOverlay(lastState.muted);
    }
    applyLocalPositionFromOverlay(lastState.positionMs);
  }

  function handleCyclePipPresetSize() {
    if (!isFloating || !pipRectRef.current) return;
    const viewport = getViewportSize();
    const headerH = getHeaderHeight();
    const presets = viewport.width < 640 ? [200, 280, 360] : [260, 380, 520];
    const currentW = pipRectRef.current.width;
    const nextW = presets.find((p) => p > currentW + 24) ?? presets[0];
    const rightEdge = pipRectRef.current.x + pipRectRef.current.width;
    const nextRect = clampPipRect(
      {
        x: rightEdge - nextW,
        y: pipRectRef.current.y,
        width: nextW,
      },
      viewport,
      aspectRatioRef.current,
      headerH
    );
    applyFloatingRect(nextRect);
    savePreferredPipWidth(nextRect.width);
    setResizeIndicator(`${nextRect.width}px${ratioLabel ? ` · ${ratioLabel}` : ''}`);
    window.setTimeout(() => {
      setResizeIndicator((cur) =>
        cur?.startsWith(`${nextRect.width}px`) ? null : cur
      );
    }, 900);
  }

  function handlePlayerKeyDown(e: React.KeyboardEvent<HTMLDivElement>) {
    const tag = (e.target as HTMLElement)?.tagName;
    if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT') return;
    const video = videoRef.current;
    if (e.key === 'm' || e.key === 'M') {
      e.preventDefault();
      handleToggleMute();
    } else if (e.key === 'c' || e.key === 'C') {
      e.preventDefault();
      handleToggleSubtitle();
    } else if (e.key === 'p' || e.key === 'P') {
      e.preventDefault();
      handleToggleFloatingPip();
    } else if (e.key === 'f' || e.key === 'F') {
      e.preventDefault();
      handleToggleFullscreen();
    } else if ((e.key === ' ' || e.key === 'k' || e.key === 'K') && video && tag !== 'BUTTON') {
      e.preventDefault();
      handleTogglePlayPause();
    } else if (e.key === 'ArrowLeft' && video) {
      e.preventDefault();
      video.currentTime = Math.max(0, video.currentTime - 5);
    } else if (e.key === 'ArrowRight' && video) {
      e.preventDefault();
      const dur = Number.isFinite(video.duration) ? video.duration : video.currentTime + 5;
      video.currentTime = Math.min(dur, video.currentTime + 5);
    }
  }

  async function handleCopyStreamInfo() {
    const lines = [displayStreamUrl];
    if (requestHeaders?.referer) lines.push(`Referer: ${requestHeaders.referer}`);
    if (requestHeaders?.origin) lines.push(`Origin: ${requestHeaders.origin}`);
    if (requestHeaders?.userAgent) lines.push(`User-Agent: ${requestHeaders.userAgent}`);
    try {
      await navigator.clipboard.writeText(lines.join('\n'));
      setCopiedInfo(true);
      setTimeout(() => setCopiedInfo(false), 2000);
    } catch {
      // ignore clipboard error in restricted webview
    }
  }

  // Attach window-level drag listeners so fast gestures NEVER drop capture or freeze on Android WebView
  function attachWindowDrag(
    pointerId: number,
    onMove: (e: PointerEvent) => void,
    onEnd: (e: PointerEvent) => void
  ) {
    detachWindowDragRef.current?.();
    let moveRaf: number | null = null;
    let latestMove: PointerEvent | null = null;

    const handleMove = (ev: PointerEvent) => {
      if (ev.pointerId !== pointerId) return;
      latestMove = ev;
      if (moveRaf === null) {
        moveRaf = window.requestAnimationFrame(() => {
          moveRaf = null;
          if (latestMove) {
            const eventToProcess = latestMove;
            latestMove = null;
            onMove(eventToProcess);
          }
        });
      }
    };

    const preventTouchScroll = (te: TouchEvent) => {
      if (te.cancelable) {
        te.preventDefault();
      }
    };

    const cleanup = () => {
      if (moveRaf !== null) {
        window.cancelAnimationFrame(moveRaf);
        moveRaf = null;
      }
      latestMove = null;
      window.removeEventListener('pointermove', handleMove);
      window.removeEventListener('pointerup', handleEnd);
      window.removeEventListener('pointercancel', handleEnd);
      window.removeEventListener('touchmove', preventTouchScroll);
      detachWindowDragRef.current = null;
    };

    const handleEnd = (ev: PointerEvent) => {
      if (ev.pointerId !== pointerId) return;
      // Flush any final queued move before finishing so release position is exact
      if (moveRaf !== null) {
        window.cancelAnimationFrame(moveRaf);
        moveRaf = null;
      }
      if (latestMove) {
        const last = latestMove;
        latestMove = null;
        onMove(last);
      }
      cleanup();
      onEnd(ev);
    };

    window.addEventListener('pointermove', handleMove, { passive: true });
    window.addEventListener('pointerup', handleEnd, { passive: true });
    window.addEventListener('pointercancel', handleEnd, { passive: true });
    window.addEventListener('touchmove', preventTouchScroll, { passive: false });
    detachWindowDragRef.current = cleanup;
  }

  function handleVideoZoneTap(clientX: number) {
    ytVideoSuppressClickRef.current = true;
    window.setTimeout(() => {
      ytVideoSuppressClickRef.current = false;
    }, 380);

    const wrap = videoWrapRef.current;
    const rect = wrap?.getBoundingClientRect();
    let zone: 'left' | 'center' | 'right' = 'center';
    if (rect && rect.width > 40) {
      const relX = (clientX - rect.left) / rect.width;
      if (relX < 0.36) zone = 'left';
      else if (relX > 0.64) zone = 'right';
    }

    const now = performance.now();
    const activeCombo = seekComboRef.current;

    // Continuous tap accumulation: while a seek combo is active on this side, every tap adds another +-10s immediately
    if (
      activeCombo &&
      activeCombo.commitTimer !== null &&
      (zone === 'left' || zone === 'right') &&
      zone === activeCombo.side
    ) {
      clearPendingTapTimers();
      zoneTapRef.current.lastTime = now;
      zoneTapRef.current.lastZone = zone;
      queueStepSeek(zone === 'right' ? 10 : -10);
      return;
    }

    if (zone === 'left' || zone === 'right') {
      if (
        zoneTapRef.current.lastZone === zone &&
        now - zoneTapRef.current.lastTime < 320
      ) {
        // Double tap on left/right -> start +-10s seek combo without flashing controls
        clearPendingTapTimers();
        zoneTapRef.current.lastTime = 0;
        zoneTapRef.current.lastZone = null;
        queueStepSeek(zone === 'right' ? 10 : -10);
        return;
      }
      // First tap on left/right -> wait briefly for potential 2nd tap before toggling controls
      clearPendingTapTimers();
      zoneTapRef.current.lastTime = now;
      zoneTapRef.current.lastZone = zone;
      zoneTapRef.current.timer = window.setTimeout(() => {
        zoneTapRef.current.timer = null;
        toggleControlsVisibility();
      }, 240);
      return;
    }

    // Center tap -> instant control toggle
    clearPendingTapTimers();
    zoneTapRef.current.lastTime = 0;
    zoneTapRef.current.lastZone = null;
    toggleControlsVisibility();
  }

  // Unified drag-anywhere pointer handler on the pure borderless video frame:
  // - Fullscreen: pull down anywhere -> video follows finger -> release springs UP to docked + reverses card+history
  // - Top-docked YouTube mode: pull down anywhere -> right-edge proportional GPU shrink to mini
  // - Mini floating mode: drag anywhere -> free 1:1 GPU move + soft rubber-band edges + elastic spring bounce
  function handleVideoPointerDown(e: React.PointerEvent<HTMLDivElement>) {
    if (e.button !== 0 || pinchStateRef.current) return;
    const target = e.target as HTMLElement;
    if (target.closest('button, input, [data-no-yt-drag="true"]')) return;

    stopMotionLoops();
    const pointerId = e.pointerId;
    const startX = e.clientX;
    const startY = e.clientY;
    const startTime = performance.now();

    // 1. FULLSCREEN: portrait_fs supports hold-anywhere x2 speed boost + pull-down exit
    if (isFullscreen) {
      fsExitDragRef.current = {
        pointerId,
        startX,
        startY,
        lastY: startY,
        lastTime: startTime,
        vy: 0,
        dy: 0,
        active: false,
      };
      clearSpeedBoostTimer();
      const canArmPortraitBoost =
        fullscreenKindRef.current === 'portrait_fs' &&
        !isFloating &&
        !pendingMode &&
        !errorMsg &&
        !useSingleNativeEngine;
      if (canArmPortraitBoost) {
        speedBoostTimerRef.current = window.setTimeout(() => {
          speedBoostTimerRef.current = null;
          if (fsExitDragRef.current && !fsExitDragRef.current.active && !isDraggingRef.current) {
            startSpeedBoost2x();
          }
        }, 320);
      }
      attachWindowDrag(
        pointerId,
        (ev) => {
          const fsDrag = fsExitDragRef.current;
          if (!fsDrag) return;
          // While 2x speed boost is active, keep finger locked on hold without triggering pull-down exit
          if (isSpeedBoost2xRef.current) return;
          const dx = ev.clientX - fsDrag.startX;
          const dy = ev.clientY - fsDrag.startY;
          if (Math.hypot(dx, dy) > 10) {
            clearSpeedBoostTimer();
          }
          if (!fsDrag.active) {
            if (dy > 6 && Math.abs(dy) >= Math.abs(dx) * 0.9) {
              clearSpeedBoostTimer();
              fsDrag.active = true;
              isDraggingRef.current = true;
              ytVideoSuppressClickRef.current = true;
              hideControlsNow();
              if (cardRef.current) {
                cardRef.current.style.willChange = 'transform';
              }
            } else {
              return;
            }
          }
          const now = performance.now();
          const dt = Math.max(4, now - fsDrag.lastTime);
          const instVy = (ev.clientY - fsDrag.lastY) / dt;
          fsDrag.vy = fsDrag.vy * 0.45 + instVy * 0.55;
          fsDrag.lastY = ev.clientY;
          fsDrag.lastTime = now;
          fsDrag.dy = Math.max(0, dy);

          const card = cardRef.current;
          const wrap = videoWrapRef.current;
          if (card) {
            card.style.backgroundColor = 'transparent';
          }
          if (wrap) {
            const shiftY = fsDrag.dy * 0.82;
            wrap.style.willChange = 'transform';
            wrap.style.transform = `translate3d(0, ${shiftY.toFixed(1)}px, 0)`;
            if (useSingleNativeEngine && !isPhoneOverlayActiveRef.current && nativeDockedStartedRef.current) {
              const wr = wrap.getBoundingClientRect();
              if (wr.width > 8 && wr.height > 8) {
                flushNativeBoundsMath({
                  x: Math.round(wr.left),
                  y: Math.round(wr.top),
                  width: Math.round(wr.width),
                  height: Math.round(wr.height),
                  fullHeight: Math.round(wr.height),
                  offsetY: 0,
                  radiusDp: Math.min(12, Math.round(fsDrag.dy / 18)),
                  visible: true,
                  alpha: 1,
                }, true);
              }
            }
          }
          if (ytModeRef.current) {
            const pExit = clamp01(1 - fsDrag.dy / 560);
            const vp = getViewportSize();
            const topBar = resolveYoutubeTopOffset();
            const pf = computePortraitFullscreenFrame({
              progress: pExit,
              viewport: vp,
              aspectRatio: aspectRatioRef.current || 16 / 9,
              topBarBottom: topBar,
            });
            const expRect = ytBaseRectRef.current || {
              x: 0,
              y: topBar,
              width: vp.width,
              height: Math.round(vp.width / (aspectRatioRef.current || 16 / 9)),
            };
            ytCinemaBackdropRef.current?.({
              backdropOpacity: Math.round(Math.pow(pExit, 0.55) * 1000) / 1000,
              sheetTranslateY: pf.sheetTranslateY,
              sheetScale: pf.sheetScale,
              sheetOpacity: pf.sheetOpacity,
              sheetPointerEvents: 'none',
              topCurtainOffset: pf.topCurtainOffset,
              topPx: Math.round(expRect.y + expRect.height),
              portraitProgress: pExit,
            });
          }
        },
        () => {
          clearSpeedBoostTimer();
          const wasBoosted = isSpeedBoost2xRef.current;
          if (wasBoosted) {
            stopSpeedBoost2x();
          }
          const fsDrag = fsExitDragRef.current;
          fsExitDragRef.current = null;
          isDraggingRef.current = false;
          if (wasBoosted || !fsDrag) return;
          if (!fsDrag.active) {
            if (performance.now() - startTime < 360) {
              handleVideoZoneTap(startX);
            }
            return;
          }

          if (fsDrag.dy > 58 || fsDrag.vy > 0.32) {
            const liveRect = videoWrapRef.current?.getBoundingClientRect();
            const pExit = clamp01(1 - fsDrag.dy / 560);
            exitPureFullscreen({
              springToDocked: ytModeRef.current,
              fromRect:
                liveRect && liveRect.width > 20 && liveRect.height > 20
                  ? {
                      x: liveRect.left,
                      y: liveRect.top,
                      width: liveRect.width,
                      height: liveRect.height,
                    }
                  : undefined,
              fromProgress: pExit,
            });
          } else {
            const wrap = videoWrapRef.current;
            if (wrap) {
              wrap.style.transition = 'transform 200ms cubic-bezier(0.16, 1, 0.3, 1)';
              wrap.style.transform = 'translate3d(0, 0, 0)';
              window.setTimeout(() => {
                if (videoWrapRef.current) {
                  videoWrapRef.current.style.transition = '';
                  videoWrapRef.current.style.transform = '';
                  videoWrapRef.current.style.willChange = 'auto';
                }
                if (cardRef.current) {
                  cardRef.current.style.backgroundColor = '';
                }
              }, 210);
            } else if (cardRef.current) {
              cardRef.current.style.backgroundColor = '';
            }
            if (ytModeRef.current) {
              const base = ytBaseRectRef.current;
              ytCinemaBackdropRef.current?.({
                backdropOpacity: 1,
                sheetTranslateY: 56,
                sheetScale: 0.94,
                sheetOpacity: 0,
                sheetPointerEvents: 'none',
                topCurtainOffset: -resolveYoutubeTopOffset(),
                topPx: base ? Math.round(base.y + base.height) : resolveYoutubeTopOffset() + 240,
                portraitProgress: 1,
              });
            }
          }
          window.setTimeout(() => {
            ytVideoSuppressClickRef.current = false;
          }, 90);
        }
      );
      return;
    }

    // 2. MINI floating free drag (with soft rubber-band edges + elastic spring bounce)
    if (isFloating) {
      const startRect =
        pipRectRef.current ||
        getDefaultPipRect(
          getViewportSize(),
          aspectRatioRef.current,
          loadPreferredPipWidth(),
          getHeaderHeight()
        );
      dragStateRef.current = {
        pointerId,
        startX,
        startY,
        lastX: startX,
        lastY: startY,
        lastTime: startTime,
        vx: 0,
        vy: 0,
        startTime,
        moved: false,
        source: 'video',
        startRect,
      };
      if (ytModeRef.current && !ytBaseRectRef.current) {
        applyYoutubeBaseLayout();
      }
      if (cardRef.current) {
        cardRef.current.style.willChange = 'transform';
      }
      attachWindowDrag(
        pointerId,
        (ev) => {
          const drag = dragStateRef.current;
          if (!drag) return;
          const now = performance.now();
          const dt = Math.max(4, now - drag.lastTime);
          const vx = ((ev.clientX - drag.lastX) / dt) * 1000;
          const vy = ((ev.clientY - drag.lastY) / dt) * 1000;
          drag.vx = drag.vx * 0.4 + vx * 0.6;
          drag.vy = drag.vy * 0.4 + vy * 0.6;
          drag.lastX = ev.clientX;
          drag.lastY = ev.clientY;
          drag.lastTime = now;
          if (!drag.moved && Math.hypot(ev.clientX - drag.startX, ev.clientY - drag.startY) >= 6) {
            drag.moved = true;
            isDraggingRef.current = true;
            ytVideoSuppressClickRef.current = true;
            hideControlsNow();
            cardRef.current?.setAttribute('data-yt-dragging', 'true');
          }
          if (!drag.moved) return;
          // Allow free docking near ANY screen edge (top/bottom/left/right) with rubber-band resistance past edges
          const banded = applyRubberBandRect(
            {
              x: drag.startRect.x + (ev.clientX - drag.startX),
              y: drag.startRect.y + (ev.clientY - drag.startY),
              width: drag.startRect.width,
            },
            getViewportSize(),
            aspectRatioRef.current,
            0,
            8
          );
          applyFloatingRect(banded);
          if (ytModeRef.current) {
            ytCustomMiniRectRef.current = banded;
          }
        },
        () => {
          const drag = dragStateRef.current;
          dragStateRef.current = null;
          isDraggingRef.current = false;
          if (!drag) return;
          const elapsed = performance.now() - drag.startTime;
          if (!drag.moved && elapsed < 360) {
            if (cardRef.current) {
              cardRef.current.style.willChange = 'auto';
            }
            const now = performance.now();
            ytVideoSuppressClickRef.current = true;
            window.setTimeout(() => {
              ytVideoSuppressClickRef.current = false;
            }, 380);
            if (youtubeMode && isFloating && now - lastTapTimeRef.current < 300) {
              lastTapTimeRef.current = 0;
              clearPendingTapTimers();
              hideControlsNow();
              animateYoutubeTo(0);
              return;
            }
            lastTapTimeRef.current = now;
            if (youtubeMode && isFloating) {
              // Brief disambiguation so double-tap expand never flashes mini controls on tap 1
              clearPendingTapTimers();
              miniTapTimerRef.current = window.setTimeout(() => {
                miniTapTimerRef.current = null;
                toggleControlsVisibility();
              }, 230);
            } else {
              toggleControlsVisibility();
            }
            return;
          }
          if (pipRectRef.current) {
            launchMiniPipSpring(pipRectRef.current, drag.vx, drag.vy);
          } else if (cardRef.current) {
            cardRef.current.style.willChange = 'auto';
          }
          window.setTimeout(() => {
            ytVideoSuppressClickRef.current = false;
          }, 120);
        }
      );
      return;
    }

    // 3. TOP-DOCKED YouTube mode: hold anywhere -> x2 speed boost; pull down anywhere -> shrink to mini
    if (!youtubeMode) return;
    ytDragRef.current = {
      pointerId,
      startX,
      startY,
      lastY: startY,
      lastTime: startTime,
      vy: 0,
      active: false,
      source: 'video',
      startProgress: ytProgressRef.current,
    };
    if (!ytBaseRectRef.current) {
      applyYoutubeBaseLayout();
    }
    // Arm YouTube-style long-press 2x boost only when playing docked with no pending/error overlay
    clearSpeedBoostTimer();
    const canArmSpeedBoost =
      youtubeMode && !isFloating && !isFullscreen && !pendingMode && !errorMsg && !useSingleNativeEngine;
    if (canArmSpeedBoost) {
      speedBoostTimerRef.current = window.setTimeout(() => {
        speedBoostTimerRef.current = null;
        if (ytDragRef.current && !ytDragRef.current.active && !isDraggingRef.current) {
          startSpeedBoost2x();
        }
      }, 320);
    }
    attachWindowDrag(
      pointerId,
      (ev) => {
        const ytDrag = ytDragRef.current;
        if (!ytDrag) return;
        // While 2x speed boost is active, keep finger locked on hold without starting a minimize drag
        if (isSpeedBoost2xRef.current) return;
        const dx = ev.clientX - ytDrag.startX;
        const dy = ev.clientY - ytDrag.startY;
        if (Math.hypot(dx, dy) > 10) {
          clearSpeedBoostTimer();
        }
        if (!ytDrag.active) {
          if (dy > 6 && Math.abs(dy) >= Math.abs(dx) * 0.95) {
            clearSpeedBoostTimer();
            // Clear any stale dragged mini position so pulling down from top-docked
            // always glides cleanly toward the canonical bottom-right corner
            ytCustomMiniRectRef.current = null;
            ytDrag.active = true;
            isDraggingRef.current = true;
            ytVideoSuppressClickRef.current = true;
            hideControlsNow();
            if (cardRef.current) {
              cardRef.current.style.willChange = 'transform';
              cardRef.current.setAttribute('data-yt-dragging', 'true');
            }
          } else {
            return;
          }
        }
        const viewport = getViewportSize();
        const topBarBottom = resolveYoutubeTopOffset();
        const ar = aspectRatioRef.current || 16 / 9;
        const expFrame = getYoutubeExpandedRect({
          viewport,
          aspectRatio: ar,
          topBarBottom,
          headerHeight: 0,
        });
        const miniEnd = computeYoutubeTransitionFrame({
          progress: 1,
          viewport,
          aspectRatio: ar,
          topBarBottom,
          expandedHeaderHeight: 0,
          miniHeaderHeight: 0,
          preferredMiniWidth: null,
          customMiniRect: null,
        });
        const dragRange = Math.max(220, miniEnd.y - expFrame.y);
        const now = performance.now();
        const dt = Math.max(4, now - ytDrag.lastTime);
        const instVy = (ev.clientY - ytDrag.lastY) / dt;
        ytDrag.vy = ytDrag.vy * 0.45 + instVy * 0.55;
        ytDrag.lastY = ev.clientY;
        ytDrag.lastTime = now;
        applyYoutubeFrame(clamp01(ytDrag.startProgress + dy / dragRange), null);
      },
      () => {
        clearSpeedBoostTimer();
        const wasBoosted = isSpeedBoost2xRef.current;
        if (wasBoosted) {
          stopSpeedBoost2x();
        }
        const ytDrag = ytDragRef.current;
        ytDragRef.current = null;
        isDraggingRef.current = false;
        if (wasBoosted || !ytDrag) return;
        if (!ytDrag.active) {
          if (performance.now() - startTime < 360) {
            handleVideoZoneTap(startX);
          }
          return;
        }
        const viewport = getViewportSize();
        const frame = computeYoutubeTransitionFrame({
          progress: ytProgressRef.current,
          viewport,
          aspectRatio: aspectRatioRef.current || 16 / 9,
          topBarBottom: resolveYoutubeTopOffset(),
          expandedHeaderHeight: 0,
          miniHeaderHeight: 0,
          preferredMiniWidth: null,
          customMiniRect: null,
        });
        const crossedCenter = hasPlayerCrossedScreenCenter(
          frame.y,
          frame.videoHeight,
          viewport.height
        );
        const shouldMinimize =
          crossedCenter ||
          ytProgressRef.current >= 0.42 ||
          (ytDrag.vy > 0.45 && ytProgressRef.current >= 0.16);
        animateYoutubeTo(shouldMinimize ? 1 : 0);
        window.setTimeout(() => {
          ytVideoSuppressClickRef.current = false;
        }, 120);
      }
    );
  }

  // Two-finger pinch zoom inside floating mini video area (aspect-ratio locked, 1:1 pixel synced)
  function handleVideoTouchStart(e: React.TouchEvent<HTMLDivElement>) {
    if (!isFloating || e.touches.length !== 2) return;
    // Cancel any active single-finger drag so pinch zoom owns the frame exclusively
    detachWindowDragRef.current?.();
    dragStateRef.current = null;
    isDraggingRef.current = false;
    ytVideoSuppressClickRef.current = true;
    stopMotionLoops();
    const curRect =
      pipRectRef.current ||
      ytCustomMiniRectRef.current ||
      getDefaultPipRect(
        getViewportSize(),
        aspectRatioRef.current,
        loadPreferredPipWidth(),
        getHeaderHeight()
      );
    const dx = e.touches[0].clientX - e.touches[1].clientX;
    const dy = e.touches[0].clientY - e.touches[1].clientY;
    const dist = Math.hypot(dx, dy);
    if (dist > 10) {
      pinchStateRef.current = { startDist: dist, startRect: curRect };
      applyMiniPixelRect(curRect);
    }
  }

  function handleVideoTouchMove(e: React.TouchEvent<HTMLDivElement>) {
    const pinch = pinchStateRef.current;
    if (!isFloating || !pinch || e.touches.length !== 2) return;
    const dx = e.touches[0].clientX - e.touches[1].clientX;
    const dy = e.touches[0].clientY - e.touches[1].clientY;
    const dist = Math.hypot(dx, dy);
    if (dist <= 10) return;
    const ar = aspectRatioRef.current || 16 / 9;
    const scale = dist / pinch.startDist;
    const targetWidth = pinch.startRect.width * scale;
    const startHeight = pinch.startRect.width / ar;
    const centerX = pinch.startRect.x + pinch.startRect.width / 2;
    const centerY = pinch.startRect.y + startHeight / 2;
    const next = clampPipRect(
      {
        x: centerX - targetWidth / 2,
        y: centerY - targetWidth / ar / 2,
        width: targetWidth,
      },
      getViewportSize(),
      ar,
      0
    );
    applyMiniPixelRect(next);
    setResizeIndicator(`${next.width}px${ratioLabel ? ` · ${ratioLabel}` : ''}`);
  }

  function handleVideoTouchEnd(e: React.TouchEvent<HTMLDivElement>) {
    if (!pinchStateRef.current || e.touches.length >= 2) return;
    pinchStateRef.current = null;
    if (pipRectRef.current) {
      savePreferredPipWidth(pipRectRef.current.width);
    }
    setResizeIndicator(null);
    window.setTimeout(() => {
      ytVideoSuppressClickRef.current = false;
    }, 220);
  }

  return (
    <>
      {isFloating && !youtubeMode && (
        <div
          className="rounded-xl border border-slate-700/70 bg-slate-900/90 px-3 py-2 flex items-center justify-between gap-2 text-xs text-slate-200 shadow-sm"
          data-testid="pip-inline-placeholder"
        >
          <div className="flex items-center gap-2 min-w-0">
            <span className="h-2 w-2 rounded-full bg-sky-400 shadow-[0_0_8px_rgba(56,189,248,0.85)] shrink-0" />
            <span className="truncate text-[11px]">{title}</span>
          </div>
          <button
            type="button"
            onClick={() => void handleSelectInlineMode()}
            aria-label="还原内嵌窗口"
            title="还原到页面内"
            className="shrink-0 inline-flex items-center gap-1 rounded-lg bg-sky-500/20 hover:bg-sky-500/30 border border-sky-400/30 px-2 py-1 text-[11px] font-medium text-sky-200 transition-colors"
          >
            <Maximize2 className="h-3 w-3" />
          </button>
        </div>
      )}

      <div
        ref={cardRef}
        tabIndex={-1}
        onKeyDown={handlePlayerKeyDown}
        data-testid="playback-preview-player"
        data-pip-floating={isFloating ? 'true' : 'false'}
        data-youtube-mode={youtubeMode ? 'true' : 'false'}
        data-fullscreen={isFullscreen ? 'true' : 'false'}
        className={
          isFullscreen
            ? `group fixed inset-0 z-[105] h-full w-full ${
                nativeOverlayOwnsFrame
                  ? nativeOverlayNeedsBackdrop
                    ? 'bg-black'
                    : 'bg-transparent'
                  : youtubeMode
                    ? 'bg-transparent'
                    : 'bg-black'
              } text-white flex flex-col overflow-hidden focus:outline-none border-0 touch-none`
            : youtubeMode
              ? `group fixed top-0 left-0 z-[100] ${
                  nativeOverlayOwnsFrame
                    ? nativeOverlayNeedsBackdrop
                      ? 'bg-black'
                      : 'bg-transparent'
                    : 'bg-black'
                } text-white overflow-hidden border-0 focus:outline-none touch-none ${
                  isFloating && !useSingleNativeEngine
                    ? 'shadow-[0_14px_34px_rgba(0,0,0,0.48)] ring-1 ring-white/25'
                    : ''
                } ${ytEntering ? 'animate-sf-yt-dock-enter' : ''}`
              : isFloating
                ? `group fixed z-[100] rounded-xl border-0 ${
                    nativeOverlayOwnsFrame
                      ? nativeOverlayNeedsBackdrop
                        ? 'bg-black'
                        : 'bg-transparent'
                      : 'bg-black'
                  } text-white overflow-hidden ${
                    !useSingleNativeEngine ? 'shadow-[0_14px_34px_rgba(0,0,0,0.48)] ring-1 ring-white/25' : ''
                  } focus:outline-none touch-none`
                : `group rounded-xl border-0 ${
                    nativeOverlayOwnsFrame
                      ? nativeOverlayNeedsBackdrop
                        ? 'bg-black'
                        : 'bg-transparent'
                      : 'bg-black'
                  } text-white overflow-hidden focus:outline-none`
        }
      >

        {/* Permission / error notice banner for phone screen-top overlay */}
        {overlayHint && (
          <div
            data-testid="phone-overlay-hint"
            className="flex items-start justify-between gap-2 border-b border-amber-500/30 bg-amber-950/80 px-2.5 py-1.5 text-[11px] text-amber-200"
          >
            <div className="flex items-start gap-1.5 min-w-0">
              <AlertTriangle className="h-3.5 w-3.5 text-amber-400 shrink-0 mt-0.5" />
              <span className="leading-snug">{overlayHint}</span>
            </div>
            <button
              type="button"
              onClick={() => setOverlayHint(null)}
              aria-label="关闭提示"
              className="p-0.5 text-amber-300/80 hover:text-amber-100 shrink-0"
            >
              <X className="h-3 w-3" />
            </button>
          </div>
        )}

        {/* Body: error panel or aspect-ratio-locked video */}
        {errorMsg ? (
          <div
            className={`${
              youtubeMode || isFullscreen ? 'h-full w-full overflow-y-auto' : 'w-full'
            } p-3 sm:p-4 flex items-start gap-2.5 text-xs text-amber-200 bg-slate-900/95`}
          >
            <AlertTriangle className="h-4 w-4 text-amber-400 shrink-0 mt-0.5" />
            <div className="space-y-2 min-w-0 flex-1">
              <div className="flex items-start justify-between gap-2">
                <div className="space-y-1 min-w-0">
                  <div className="font-medium leading-snug">{errorMsg}</div>
                  {(detectedContainer !== 'unknown' || detectedFileSizeBytes) && (
                    <div className="flex flex-wrap items-center gap-1.5 text-[10.5px]">
                      {detectedContainer !== 'unknown' && (
                        <span className="inline-flex items-center gap-1 rounded border border-cyan-400/30 bg-cyan-500/15 px-1.5 py-0.5 font-mono text-cyan-200">
                          <Cpu className="h-3 w-3 shrink-0" />
                          <span>
                            {formatContainerDisplayLabel(detectedContainer)}
                            {detectedContainer === 'mpegts' ? ' · 常见 HEVC/H.265' : ''}
                          </span>
                        </span>
                      )}
                      {detectedFileSizeBytes && (
                        <span className="inline-flex items-center rounded border border-white/10 bg-white/5 px-1.5 py-0.5 font-mono text-slate-300">
                          {formatHumanFileSize(detectedFileSizeBytes)}
                        </span>
                      )}
                    </div>
                  )}
                </div>
                <button
                  type="button"
                  onClick={onClose}
                  aria-label="关闭播放器"
                  title="关闭播放器"
                  className="shrink-0 -mt-1 -mr-1 h-7 w-7 inline-flex items-center justify-center rounded-full bg-white/10 hover:bg-white/20 active:bg-white/25 text-slate-200 transition-colors"
                >
                  <X className="h-3.5 w-3.5" />
                </button>
              </div>
              {/403|cloudflare/i.test(errorMsg) && (
                <div className="text-[11px] text-amber-200/80 leading-snug">
                  提示：部分 CDN 会校验浏览器内核或 TLS 指纹，若重试仍被拦截，请点「用内置浏览器直开播放页」在真实内核观看。
                </div>
              )}
              {/PARSING_CONTAINER_MALFORMED|PARSING_MANIFEST/i.test(errorMsg) && (
                <div className="text-[11px] text-amber-200/80 leading-snug">
                  提示：大幅拖动进度条或单个分片传输中断时可能触发解析异常，点击下方重试将自动从上次进度继续播放。
                </div>
              )}
              {!isFloating && (
                <div className="space-y-1">
                  <div
                    title="左右滑动查看完整直链"
                    className="w-full min-w-0 overflow-x-auto overscroll-x-contain whitespace-nowrap rounded border border-white/10 bg-slate-950/70 px-2 py-1 font-mono text-[10.5px] text-slate-300 select-all"
                  >
                    {displayStreamUrl}
                  </div>
                  {requestHeaders?.referer && (
                    <div className="w-full min-w-0 overflow-x-auto whitespace-nowrap text-[10.5px] font-mono text-slate-400">
                      Referer: {requestHeaders.referer}
                    </div>
                  )}
                  {requestHeaders?.origin &&
                    (!requestHeaders.referer || !requestHeaders.referer.startsWith(requestHeaders.origin)) && (
                      <div className="w-full min-w-0 overflow-x-auto whitespace-nowrap text-[10.5px] font-mono text-slate-400">
                        Origin: {requestHeaders.origin}
                      </div>
                    )}
                </div>
              )}
              <div className="flex flex-wrap items-center gap-1.5 pt-0.5">
                {nativeFloatingPipAvailable && !useSingleNativeEngine && /^https?:\/\//i.test(displayStreamUrl) && (
                  <button
                    type="button"
                    data-testid="preview-native-exo-fallback-btn"
                    onClick={() => void handleLaunchNativeExoFallback()}
                    className="inline-flex items-center gap-1 rounded-md bg-gradient-to-r from-emerald-600 to-cyan-600 hover:from-emerald-500 hover:to-cyan-500 px-2.5 py-1.5 text-[11px] font-medium text-white shadow-sm transition-all"
                  >
                    <Cpu className="h-3 w-3 shrink-0" />
                    <span>内置 ExoPlayer 硬解播放</span>
                  </button>
                )}
                <button
                  type="button"
                  onClick={() => {
                    setErrorMsg(null);
                    setStatus('loading');
                    setRetryNonce((n) => n + 1);
                  }}
                  className="inline-flex items-center gap-1 rounded-md bg-slate-800 hover:bg-slate-700 border border-slate-700 px-2.5 py-1.5 text-[11px] font-medium text-slate-100"
                >
                  <RotateCw className="h-3 w-3" />
                  {lastPlayedPosMsRef.current > 5000
                    ? `从 ${formatDurationMs(lastPlayedPosMsRef.current)} 继续重试`
                    : '重试播放'}
                </button>
                {onReSniff && (
                  <button
                    type="button"
                    onClick={onReSniff}
                    className="inline-flex items-center gap-1 rounded-md bg-indigo-600 hover:bg-indigo-700 px-2.5 py-1.5 text-[11px] font-medium text-white"
                  >
                    <RotateCw className="h-3 w-3" />
                    重新抓流
                  </button>
                )}
                {onOpenEmbed && (embedUrl || pageUrl || displayStreamUrl) && (
                  <button
                    type="button"
                    onClick={onOpenEmbed}
                    className="inline-flex items-center gap-1 rounded-md bg-blue-600 hover:bg-blue-700 px-2.5 py-1.5 text-[11px] font-medium text-white"
                  >
                    <ExternalLink className="h-3 w-3" />
                    用内置浏览器直开播放页
                  </button>
                )}
                <button
                  type="button"
                  onClick={() => void handleCopyStreamInfo()}
                  className="inline-flex items-center gap-1 rounded-md bg-slate-800 hover:bg-slate-700 border border-slate-700 px-2.5 py-1.5 text-[11px] font-medium text-slate-200"
                >
                  {copiedInfo ? (
                    <Check className="h-3 w-3 text-emerald-400" />
                  ) : (
                    <Copy className="h-3 w-3" />
                  )}
                  {copiedInfo ? '已复制直链与请求头' : '复制直链 + Referer (MX/VLC)'}
                </button>
              </div>
            </div>
          </div>
        ) : (
          <div
            ref={fullscreenStageRef}
            onPointerDown={
              isFullscreen
                ? (e) => {
                    if (e.target === e.currentTarget) {
                      handleVideoPointerDown(e);
                    }
                  }
                : undefined
            }
            onContextMenu={
              isFullscreen && fullscreenKindRef.current === 'portrait_fs'
                ? (e) => e.preventDefault()
                : undefined
            }
            className={
              isFullscreen
                ? 'relative flex-1 min-h-0 w-full bg-transparent flex items-center justify-center overflow-hidden touch-none select-none [-webkit-touch-callout:none]'
                : youtubeMode
                  ? 'w-full h-full touch-none'
                  : 'w-full'
            }
          >
            <div
              ref={videoWrapRef}
              onPointerDown={handleVideoPointerDown}
              onTouchStart={handleVideoTouchStart}
              onTouchMove={handleVideoTouchMove}
              onTouchEnd={handleVideoTouchEnd}
              onTouchCancel={handleVideoTouchEnd}
              onContextMenu={(e) => {
                const inBoostableView =
                  !isFloating &&
                  !pendingMode &&
                  (youtubeMode && (!isFullscreen || fullscreenKindRef.current === 'portrait_fs'));
                if (inBoostableView) {
                  e.preventDefault();
                }
              }}
              className={
                isFullscreen
                  ? `relative ${
                      nativeOverlayOwnsFrame
                        ? nativeOverlayNeedsBackdrop
                          ? 'bg-black'
                          : 'bg-transparent'
                        : 'bg-black'
                    } shrink-0 overflow-hidden touch-none select-none [-webkit-touch-callout:none]`
                  : youtubeMode
                    ? `relative w-full h-full ${
                        nativeOverlayOwnsFrame
                          ? nativeOverlayNeedsBackdrop
                            ? 'bg-black'
                            : 'bg-transparent'
                          : 'bg-black'
                      } overflow-hidden select-none [-webkit-touch-callout:none] touch-none ${
                        isFloating ? 'cursor-grab active:cursor-grabbing' : ''
                      }`
                    : `relative w-full aspect-video ${
                        nativeOverlayOwnsFrame
                          ? nativeOverlayNeedsBackdrop
                            ? 'bg-black'
                            : 'bg-transparent'
                          : 'bg-black'
                      } overflow-hidden select-none touch-none ${
                        isFloating ? 'cursor-grab active:cursor-grabbing' : ''
                      }`
              }
              onClick={() => {
                if (ytVideoSuppressClickRef.current) return;
                toggleControlsVisibility();
              }}
            >
            {!useSingleNativeEngine ? (
              <video
                ref={videoRef}
                playsInline
                crossOrigin={
                  src.startsWith('/api/media-proxy') || src.startsWith('http://127.0.0.1:')
                    ? 'anonymous'
                    : undefined
                }
                className="w-full h-full object-contain pointer-events-none"
              />
            ) : (
              <div
                data-testid="native-dock-slot"
                className={`relative w-full h-full ${
                  nativeOverlayOwnsFrame
                    ? nativeOverlayNeedsBackdrop
                      ? 'bg-black'
                      : 'bg-transparent'
                    : 'bg-slate-950'
                } overflow-hidden flex items-center justify-center`}
              >
                {status === 'loading' && !isPhoneOverlayActive && (
                  <>
                    <div
                      aria-hidden="true"
                      className="pointer-events-none absolute inset-0 animate-sf-ambient-breathe bg-[radial-gradient(ellipse_at_24%_32%,rgba(56,189,248,0.22),transparent_58%),radial-gradient(ellipse_at_78%_72%,rgba(99,102,241,0.18),transparent_60%),radial-gradient(circle_at_52%_50%,rgba(37,99,235,0.12),transparent_48%)]"
                    />
                    <div
                      aria-hidden="true"
                      className="pointer-events-none absolute inset-y-[-12%] left-0 w-[44%] animate-sf-skeleton-sweep bg-gradient-to-r from-transparent via-sky-100/[0.085] to-transparent"
                    />
                    {!isFloating && !controlsVisible && (
                      <div aria-hidden="true" className="pointer-events-none absolute inset-0 flex flex-col justify-between p-2.5">
                        <div className="flex items-center justify-between">
                          <div className="h-7 w-7 rounded-full bg-white/[0.065] animate-sf-skeleton-bone" />
                          <div className="flex items-center gap-1.5">
                            <div className="h-7 w-7 rounded-full bg-white/[0.055] animate-sf-skeleton-bone [animation-delay:120ms]" />
                            <div className="h-7 w-7 rounded-full bg-white/[0.055] animate-sf-skeleton-bone [animation-delay:240ms]" />
                          </div>
                        </div>
                        <div className="flex items-center justify-between pb-1">
                          <div className="flex items-center gap-1.5">
                            <div className="h-2.5 w-10 rounded-full bg-white/[0.075] animate-sf-skeleton-bone" />
                            <div className="h-2.5 w-12 rounded-full bg-white/[0.05] animate-sf-skeleton-bone [animation-delay:180ms]" />
                          </div>
                          <div className="h-5 w-14 rounded-md bg-white/[0.055] animate-sf-skeleton-bone [animation-delay:300ms]" />
                        </div>
                      </div>
                    )}
                    <div className="relative z-10 inline-flex items-center gap-2.5 rounded-full bg-slate-950/60 backdrop-blur-md border border-white/14 px-3.5 py-1.5 shadow-[0_8px_30px_rgba(0,0,0,0.48)]">
                      <span className="relative flex h-4 w-4 shrink-0 items-center justify-center">
                        <span className="absolute -inset-1 rounded-full bg-sky-400/25 blur-sm animate-sf-spinner-halo" />
                        <span className="absolute inset-0 rounded-full border-[1.75px] border-white/15" />
                        <span className="absolute inset-0 rounded-full border-[1.75px] border-transparent border-t-sky-300 border-r-indigo-300 animate-spin drop-shadow-[0_0_6px_rgba(56,189,248,0.65)]" />
                      </span>
                      {!isFloating && (
                        <>
                          <span className="text-[11.5px] font-medium tracking-[0.02em] text-white/92 whitespace-nowrap">
                            正在连接播放内核
                          </span>
                          <span aria-hidden="true" className="inline-flex items-end gap-[2px] h-2.5">
                            <span className="w-[2px] h-2.5 origin-bottom rounded-full bg-sky-300/90 animate-sf-eq-pulse" />
                            <span className="w-[2px] h-2.5 origin-bottom rounded-full bg-blue-300/90 animate-sf-eq-pulse [animation-delay:180ms]" />
                            <span className="w-[2px] h-2.5 origin-bottom rounded-full bg-indigo-300/90 animate-sf-eq-pulse [animation-delay:360ms]" />
                          </span>
                        </>
                      )}
                    </div>
                    <div className="pointer-events-none absolute inset-x-0 bottom-0 h-[2.5px] overflow-hidden bg-white/12">
                      <div className="h-full w-[42%] bg-gradient-to-r from-transparent via-sky-300 to-indigo-300/90 shadow-[0_0_12px_rgba(56,189,248,0.8)] animate-sf-edge-shimmer" />
                    </div>
                  </>
                )}
              </div>
            )}

            {/* YouTube-style top-center x2 speed boost indicator (only visible element during long-press in docked & portrait_fs) */}
            {isSpeedBoost2x &&
              (!isFullscreen || fullscreenKindRef.current === 'portrait_fs') &&
              !isFloating &&
              !pendingMode &&
              !errorMsg && (
                <div
                  data-testid="yt-speed-boost-pill"
                  className={`pointer-events-none absolute inset-x-0 z-40 flex justify-center ${
                    isFullscreen && fullscreenKindRef.current === 'portrait_fs'
                      ? 'top-[max(0.75rem,env(safe-area-inset-top))]'
                      : 'top-2.5'
                  }`}
                >
                  <div
                    className={`animate-sf-seek-pop inline-flex items-center gap-1.5 rounded-full bg-black/62 backdrop-blur-[4px] border border-white/15 text-white shadow-[0_4px_16px_rgba(0,0,0,0.45)] ${
                      isFullscreen && fullscreenKindRef.current === 'portrait_fs'
                        ? 'px-4 py-1.5'
                        : 'px-3.5 py-1'
                    }`}
                  >
                    <span
                      className={`font-bold font-mono tabular-nums tracking-[0.02em] leading-none ${
                        isFullscreen && fullscreenKindRef.current === 'portrait_fs'
                          ? 'text-[13.5px]'
                          : 'text-[13px]'
                      }`}
                    >
                      x2
                    </span>
                    <FastForward className="h-3.5 w-3.5 text-white animate-sf-speed-nudge shrink-0" />
                  </div>
                </div>
              )}

            {/* Cinema skeleton (initial stream parse, history resume & HLS first-frame wait) & luminous frosted indicator (genuine mid-playback rebuffer) */}
            {!isSpeedBoost2x &&
              !pendingMode &&
              !useSingleNativeEngine &&
              !errorMsg &&
              (status === 'loading' || (status === 'ready' && !webFirstFrameReady) || isWebBuffering) &&
              (() => {
                const isInitialParse =
                  status === 'loading' || !webFirstFrameReady;
                const statusLabel = isInitialParse
                  ? webDurSec > 0 || status === 'ready'
                    ? '正在加载首帧画面'
                    : '正在解析视频流'
                  : '';
                return (
                  <div
                    data-testid={isInitialParse ? 'player-stream-skeleton' : 'player-rebuffer-overlay'}
                    className={`pointer-events-none absolute inset-0 z-10 overflow-hidden flex items-center justify-center transition-opacity duration-200 ${
                      isInitialParse
                        ? 'bg-gradient-to-br from-[#060a13] via-[#0c1424] to-[#070c17]'
                        : 'bg-slate-950/28 backdrop-blur-[1.5px]'
                    }`}
                  >
                    {/* Soft breathing ambient aurora glow (rich on initial parse, gentle during genuine rebuffer) */}
                    <div
                      aria-hidden="true"
                      className={`absolute inset-0 animate-sf-ambient-breathe ${
                        isInitialParse
                          ? 'bg-[radial-gradient(ellipse_at_22%_28%,rgba(56,189,248,0.22),transparent_58%),radial-gradient(ellipse_at_78%_72%,rgba(99,102,241,0.20),transparent_60%),radial-gradient(circle_at_52%_50%,rgba(37,99,235,0.13),transparent_48%)]'
                          : 'bg-[radial-gradient(ellipse_at_30%_35%,rgba(56,189,248,0.12),transparent_58%),radial-gradient(ellipse_at_72%_68%,rgba(99,102,241,0.11),transparent_60%)]'
                      }`}
                    />

                    {/* Subtle top/bottom vignette for cinema depth on initial parse */}
                    {isInitialParse && (
                      <div
                        aria-hidden="true"
                        className="absolute inset-0 bg-gradient-to-b from-black/35 via-transparent to-black/45"
                      />
                    )}

                    {/* Edge-to-edge diagonal luminous light sweep */}
                    <div
                      aria-hidden="true"
                      className={`absolute inset-y-[-12%] left-0 w-[44%] animate-sf-skeleton-sweep bg-gradient-to-r ${
                        isInitialParse
                          ? 'from-transparent via-sky-100/[0.095] to-transparent'
                          : 'from-transparent via-white/[0.06] to-transparent'
                      }`}
                    />

                    {/* Subtle cinema skeleton chrome hints during initial parse (hidden in mini or when real controls are open) */}
                    {isInitialParse && !isFloating && !controlsVisible && (
                      <div aria-hidden="true" className="absolute inset-0 flex flex-col justify-between p-2.5">
                        <div className="flex items-center justify-between">
                          <div className="h-7 w-7 rounded-full bg-white/[0.07] animate-sf-skeleton-bone" />
                          <div className="flex items-center gap-1.5">
                            <div className="h-7 w-7 rounded-full bg-white/[0.055] animate-sf-skeleton-bone [animation-delay:120ms]" />
                            <div className="h-7 w-7 rounded-full bg-white/[0.055] animate-sf-skeleton-bone [animation-delay:240ms]" />
                          </div>
                        </div>
                        <div className="flex items-center justify-between pb-1">
                          <div className="flex items-center gap-1.5">
                            <div className="h-2.5 w-10 rounded-full bg-white/[0.08] animate-sf-skeleton-bone" />
                            <div className="h-2.5 w-12 rounded-full bg-white/[0.055] animate-sf-skeleton-bone [animation-delay:180ms]" />
                          </div>
                          <div className="h-5 w-14 rounded-md bg-white/[0.06] animate-sf-skeleton-bone [animation-delay:300ms]" />
                        </div>
                      </div>
                    )}

                    {/* Center frosted dual-ring spinner with soft halo (compact ring only for mid-playback rebuffer; no "缓冲中" flash) */}
                    <div
                      className={`relative z-10 inline-flex items-center rounded-full border border-white/14 bg-slate-950/58 backdrop-blur-md shadow-[0_8px_32px_rgba(0,0,0,0.48)] ${
                        isFloating || !isInitialParse ? 'p-2.5' : 'gap-2.5 px-3.5 py-1.5'
                      }`}
                    >
                      <span className="relative flex h-4 w-4 shrink-0 items-center justify-center">
                        <span className="absolute -inset-1 rounded-full bg-sky-400/25 blur-sm animate-sf-spinner-halo" />
                        <span className="absolute inset-0 rounded-full border-[1.75px] border-white/15" />
                        <span className="absolute inset-0 rounded-full border-[1.75px] border-transparent border-t-sky-300 border-r-indigo-300 animate-spin drop-shadow-[0_0_6px_rgba(56,189,248,0.7)]" />
                      </span>
                      {isInitialParse && !isFloating && (
                        <>
                          <span className="text-[11.5px] font-medium tracking-[0.02em] text-white/92 whitespace-nowrap">
                            {statusLabel}
                          </span>
                          <span aria-hidden="true" className="inline-flex items-end gap-[2px] h-2.5">
                            <span className="w-[2px] h-2.5 origin-bottom rounded-full bg-sky-300/90 animate-sf-eq-pulse" />
                            <span className="w-[2px] h-2.5 origin-bottom rounded-full bg-blue-300/90 animate-sf-eq-pulse [animation-delay:180ms]" />
                            <span className="w-[2px] h-2.5 origin-bottom rounded-full bg-indigo-300/90 animate-sf-eq-pulse [animation-delay:360ms]" />
                          </span>
                        </>
                      )}
                    </div>

                    {/* Luminous multi-stop bottom-edge shimmer beam while parsing/buffering */}
                    <div className="absolute inset-x-0 bottom-0 h-[2.5px] overflow-hidden bg-white/14">
                      <div className="h-full w-[42%] bg-gradient-to-r from-transparent via-sky-300 to-indigo-300/95 shadow-[0_0_12px_rgba(56,189,248,0.8)] animate-sf-edge-shimmer" />
                    </div>
                  </div>
                );
              })()}

            {/* Instant seamless cover stage rendered from frame 0 while stream is being captured/verified */}
            {pendingMode && (
              <div
                data-testid="player-pending-stage"
                className="absolute inset-0 z-25 overflow-hidden bg-gradient-to-br from-slate-900 via-slate-950 to-slate-900 flex items-center justify-center"
              >
                {pendingPosterNode ? (
                  <>
                    <div className="pointer-events-none absolute inset-0 scale-110 blur-xl opacity-40 overflow-hidden">
                      {pendingPosterNode}
                    </div>
                    <div className="pointer-events-none relative h-full w-full flex items-center justify-center">
                      {pendingPosterNode}
                    </div>
                  </>
                ) : pendingPosterUrl ? (
                  <>
                    <img
                      src={pendingPosterUrl}
                      alt=""
                      aria-hidden="true"
                      referrerPolicy="no-referrer"
                      className="pointer-events-none absolute inset-0 h-full w-full object-cover scale-110 blur-xl opacity-40"
                    />
                    <img
                      src={pendingPosterUrl}
                      alt={title}
                      referrerPolicy="no-referrer"
                      className="pointer-events-none relative h-full w-full object-contain"
                    />
                  </>
                ) : null}

                {/* Subtle dark scrim + breathing glow + sweeping light sheen over cover */}
                <div className="pointer-events-none absolute inset-0 bg-gradient-to-b from-black/48 via-black/32 to-black/64" />
                {pendingPhase !== 'error' && (
                  <>
                    <div
                      aria-hidden="true"
                      className="pointer-events-none absolute inset-0 animate-sf-ambient-breathe bg-[radial-gradient(ellipse_at_25%_30%,rgba(56,189,248,0.16),transparent_60%),radial-gradient(ellipse_at_78%_75%,rgba(99,102,241,0.16),transparent_60%)]"
                    />
                    <div
                      aria-hidden="true"
                      className="pointer-events-none absolute inset-y-[-10%] left-0 w-[44%] animate-sf-skeleton-sweep bg-gradient-to-r from-transparent via-white/[0.11] to-transparent"
                    />
                  </>
                )}

                {/* Subtle bottom ghost time-pill hints so pending stage morphs smoothly into live player chrome */}
                {pendingPhase !== 'error' && !isFloating && !isYtTransitioning && (
                  <div aria-hidden="true" className="pointer-events-none absolute inset-x-0 bottom-0 flex items-center justify-between px-2.5 pb-2.5">
                    <div className="flex items-center gap-1.5">
                      <div className="h-2.5 w-9 rounded-full bg-white/14 animate-sf-skeleton-bone" />
                      <div className="h-2.5 w-11 rounded-full bg-white/9 animate-sf-skeleton-bone [animation-delay:180ms]" />
                    </div>
                    <div className="h-4 w-12 rounded-md bg-white/10 animate-sf-skeleton-bone [animation-delay:280ms]" />
                  </div>
                )}

                {/* Top corner close button (and minimize button in docked mode) */}
                {!isYtTransitioning && (
                  <div className="pointer-events-none absolute inset-x-0 top-0 z-10 flex items-center justify-between px-2.5 pt-2">
                    <div>
                      {youtubeMode && !isFloating && !isFullscreen && (
                        <button
                          type="button"
                          data-no-yt-drag="true"
                          onClick={(e) => {
                            e.stopPropagation();
                            animateYoutubeTo(1);
                          }}
                          aria-label="收起为右下角小窗"
                          title="收起为右下角小窗"
                          className="pointer-events-auto h-8 w-8 inline-flex items-center justify-center rounded-full bg-black/45 text-white/95 hover:bg-black/65 active:scale-95 transition-all drop-shadow-[0_1px_4px_rgba(0,0,0,0.85)]"
                        >
                          <ChevronDown className="h-5 w-5" />
                        </button>
                      )}
                    </div>
                    <button
                      type="button"
                      data-no-yt-drag="true"
                      onClick={(e) => {
                        e.stopPropagation();
                        onClose();
                      }}
                      aria-label="关闭播放器"
                      title="关闭播放器"
                      className="pointer-events-auto h-8 w-8 inline-flex items-center justify-center rounded-full bg-black/45 text-white/95 hover:bg-black/65 active:scale-95 transition-all drop-shadow-[0_1px_4px_rgba(0,0,0,0.85)]"
                    >
                      <X className="h-4 w-4" />
                    </button>
                  </div>
                )}

                {/* Centered slim loading indicator or inline error actions */}
                {pendingPhase === 'error' ? (
                  <div
                    data-no-yt-drag="true"
                    className="relative z-10 mx-4 max-w-sm rounded-xl bg-slate-950/85 border border-amber-400/35 px-3.5 py-2.5 text-center text-white shadow-xl backdrop-blur-sm space-y-2"
                  >
                    <div className="flex items-center justify-center gap-1.5 text-amber-300 text-xs font-medium">
                      <AlertTriangle className="h-3.5 w-3.5 shrink-0" />
                      <span className="leading-snug">
                        {pendingStatusText || '未能捕获视频流，请重试或打开验证'}
                      </span>
                    </div>
                    <div className="flex items-center justify-center gap-2">
                      {onPendingRetry && (
                        <button
                          type="button"
                          onClick={(e) => {
                            e.stopPropagation();
                            onPendingRetry();
                          }}
                          className="inline-flex items-center gap-1 rounded-lg bg-blue-600 hover:bg-blue-500 active:scale-95 px-2.5 py-1 text-[11px] font-medium text-white transition-all"
                        >
                          <RotateCw className="h-3 w-3" />
                          重试抓流
                        </button>
                      )}
                      {onPendingOpenBrowser && (
                        <button
                          type="button"
                          onClick={(e) => {
                            e.stopPropagation();
                            onPendingOpenBrowser();
                          }}
                          className="inline-flex items-center gap-1 rounded-lg bg-white/15 hover:bg-white/25 active:scale-95 border border-white/20 px-2.5 py-1 text-[11px] font-medium text-white transition-all"
                        >
                          <ExternalLink className="h-3 w-3" />
                          打开验证
                        </button>
                      )}
                    </div>
                  </div>
                ) : (
                  <div className="pointer-events-none relative z-10 flex flex-col items-center gap-2 px-4 text-center">
                    <div className="inline-flex items-center gap-2.5 rounded-full bg-slate-950/64 backdrop-blur-md border border-white/15 px-3.5 py-1.5 text-white/95 shadow-[0_8px_30px_rgba(0,0,0,0.48)]">
                      <span className="relative flex h-4 w-4 shrink-0 items-center justify-center">
                        <span className="absolute -inset-1 rounded-full bg-sky-400/25 blur-sm animate-sf-spinner-halo" />
                        <span className="absolute inset-0 rounded-full border-[1.75px] border-white/15" />
                        <span className="absolute inset-0 rounded-full border-[1.75px] border-transparent border-t-sky-300 border-r-indigo-300 animate-spin drop-shadow-[0_0_6px_rgba(56,189,248,0.7)]" />
                      </span>
                      <span className="text-[11.5px] font-medium tracking-[0.015em] whitespace-nowrap">
                        {pendingStatusText ||
                          (pendingPhase === 'verifying'
                            ? '正在打开内置浏览器过验证...'
                            : '正在后台静默捕获视频流...')}
                      </span>
                      {!isFloating && (
                        <span aria-hidden="true" className="inline-flex items-end gap-[2px] h-2.5">
                          <span className="w-[2px] h-2.5 origin-bottom rounded-full bg-sky-300/90 animate-sf-eq-pulse" />
                          <span className="w-[2px] h-2.5 origin-bottom rounded-full bg-blue-300/90 animate-sf-eq-pulse [animation-delay:180ms]" />
                          <span className="w-[2px] h-2.5 origin-bottom rounded-full bg-indigo-300/90 animate-sf-eq-pulse [animation-delay:360ms]" />
                        </span>
                      )}
                    </div>
                  </div>
                )}

                {/* Indeterminate luminous gradient beam flush along bottom edge (exact same 2.5px footprint as live seekbar) */}
                {pendingPhase !== 'error' && (
                  <div className="pointer-events-none absolute inset-x-0 bottom-0 h-[2.5px] overflow-hidden bg-white/18 z-10">
                    <div className="h-full w-[42%] bg-gradient-to-r from-transparent via-sky-300 to-indigo-300/90 shadow-[0_0_10px_rgba(56,189,248,0.75)] animate-sf-edge-shimmer" />
                  </div>
                )}
              </div>
            )}

            {/* Persistent bright-white mini floating corner controls (hidden during transition so icons never jump) */}
            {!pendingMode && isFloating && !isYtTransitioning && !isFullscreen && !errorMsg && !isPhoneOverlayActive && !isSystemPip && (
              <div
                data-testid="mini-persistent-controls"
                className="pointer-events-none absolute inset-x-0 top-0 z-30 flex items-center justify-between p-1.5 transition-opacity duration-100 group-data-[yt-dragging=true]:opacity-0"
              >
                <button
                  type="button"
                  data-testid="mini-play-pause-btn"
                  data-no-yt-drag="true"
                  onClick={(e) => {
                    e.stopPropagation();
                    handleTogglePlayPause();
                  }}
                  aria-label={isPlaying ? '暂停播放' : '继续播放'}
                  title={isPlaying ? '暂停' : '播放'}
                  className="pointer-events-auto h-9 w-9 inline-flex items-center justify-center rounded-full bg-black/50 text-white hover:bg-black/65 active:scale-95 transition-all drop-shadow-[0_1px_4px_rgba(0,0,0,0.85)]"
                >
                  {isPlaying ? (
                    <Pause className="h-5 w-5" />
                  ) : (
                    <Play className="h-5 w-5 ml-0.5" />
                  )}
                </button>
                <button
                  type="button"
                  data-testid="mini-close-btn"
                  data-no-yt-drag="true"
                  onClick={(e) => {
                    e.stopPropagation();
                    onClose();
                  }}
                  aria-label="关闭视频"
                  title="关闭视频"
                  className="pointer-events-auto h-9 w-9 inline-flex items-center justify-center rounded-full bg-black/50 text-white hover:bg-black/65 active:scale-95 transition-all drop-shadow-[0_1px_4px_rgba(0,0,0,0.85)]"
                >
                  <X className="h-5 w-5" />
                </button>
              </div>
            )}

            {/* Quiet frosted spinner & subtle shimmer beam on sustained remote rebuffering (no flashing "缓冲中" text) */}
            {useSingleNativeEngine &&
              status === 'ready' &&
              nativeBuffering &&
              !isFloating &&
              !isPhoneOverlayActive &&
              !errorMsg &&
              !seekFeedback && (
                <div
                  data-testid="native-exo-buffering-badge"
                  className="pointer-events-none absolute inset-0 z-[24] overflow-hidden flex items-center justify-center"
                >
                  <div className="relative inline-flex items-center justify-center rounded-full bg-slate-950/55 backdrop-blur-md border border-white/14 p-2.5 shadow-[0_8px_28px_rgba(0,0,0,0.45)]">
                    <span className="relative flex h-4 w-4 shrink-0 items-center justify-center">
                      <span className="absolute -inset-1 rounded-full bg-sky-400/25 blur-sm animate-sf-spinner-halo" />
                      <span className="absolute inset-0 rounded-full border-[1.75px] border-white/18" />
                      <span className="absolute inset-0 rounded-full border-[1.75px] border-transparent border-t-sky-300 border-r-indigo-300 animate-spin drop-shadow-[0_0_6px_rgba(56,189,248,0.65)]" />
                    </span>
                  </div>
                  <div className="absolute inset-x-0 bottom-0 h-[2.5px] overflow-hidden bg-white/14">
                    <div className="h-full w-[42%] bg-gradient-to-r from-transparent via-sky-300 to-indigo-300/95 shadow-[0_0_12px_rgba(56,189,248,0.8)] animate-sf-edge-shimmer" />
                  </div>
                </div>
              )}

            {/* Left / Right double-tap & button +-10s seek visual feedback */}
            {!isSpeedBoost2x && seekFeedback && !isFloating && !errorMsg && (
              <div
                data-testid="seek-step-feedback"
                className={`pointer-events-none absolute inset-y-0 z-[25] w-[38%] flex items-center justify-center ${
                  seekFeedback.side === 'left'
                    ? 'left-0 rounded-r-full bg-gradient-to-r from-black/45 to-transparent'
                    : 'right-0 rounded-l-full bg-gradient-to-l from-black/45 to-transparent'
                }`}
              >
                <div
                  key={seekFeedback.pulseId}
                  className="animate-sf-seek-pop flex items-center justify-center gap-1.5 px-3.5 py-2 rounded-2xl bg-black/55 text-white drop-shadow-[0_2px_8px_rgba(0,0,0,0.75)]"
                >
                  {seekFeedback.side === 'left' ? (
                    <Rewind className="h-4.5 w-4.5" />
                  ) : (
                    <FastForward className="h-4.5 w-4.5" />
                  )}
                  <span className="text-[15px] font-bold font-mono tabular-nums tracking-tight">
                    {seekFeedback.totalDelta > 0
                      ? `+${seekFeedback.totalDelta}s`
                      : `${seekFeedback.totalDelta}s`}
                  </span>
                </div>
              </div>
            )}

            {/* Auto-hiding bright-white minimalist overlay controls (hidden cleanly with zero transition during resize) */}
            {!pendingMode && !errorMsg && !isPhoneOverlayActive && !isSystemPip && (
              <div
                aria-hidden={!controlsVisible || isYtTransitioning || isSpeedBoost2x}
                data-testid="player-overlay-controls"
                onClick={(e) => {
                  if (ytVideoSuppressClickRef.current) return;
                  if (e.target === e.currentTarget) {
                    toggleControlsVisibility();
                  }
                }}
                className={`absolute inset-0 z-20 flex flex-col justify-between touch-none ${
                  isYtTransitioning
                    ? 'opacity-0 pointer-events-none transition-none'
                    : isSpeedBoost2x
                      ? 'opacity-0 pointer-events-none transition-opacity duration-120 ease-out'
                      : controlsVisible
                        ? `transition-opacity duration-200 ease-out opacity-100 pointer-events-auto ${
                            useSingleNativeEngine
                              ? 'bg-black/10'
                              : 'bg-gradient-to-b from-black/50 via-transparent to-black/60'
                          }`
                        : 'transition-opacity duration-200 ease-out opacity-0 pointer-events-none'
                }`}
              >
                {/* Top edge minimalist bright-white icons (hidden in mini mode where persistent corners live) */}
                {isFloating ? (
                  <div className="h-10" />
                ) : (
                <div className={`flex items-center justify-between gap-2 ${isFullscreen ? 'px-3 pt-2.5' : 'px-2.5 pt-2'}`}>
                  <div className="flex items-center gap-1">
                    {isFullscreen ? (
                      <button
                        type="button"
                        data-testid="preview-fullscreen-exit-btn"
                        onClick={(e) => {
                          e.stopPropagation();
                          exitPureFullscreen({ springToDocked: ytModeRef.current });
                        }}
                        aria-label="退出全屏"
                        title="退出全屏"
                        className="h-8 w-8 inline-flex items-center justify-center rounded-full text-white/95 hover:bg-white/15 active:scale-95 transition-all drop-shadow-[0_1px_4px_rgba(0,0,0,0.85)]"
                      >
                        <Minimize2 className="h-4.5 w-4.5" />
                      </button>
                    ) : youtubeMode ? (
                      <button
                        type="button"
                        data-testid="yt-minimize-btn"
                        onClick={(e) => {
                          e.stopPropagation();
                          hideControlsNow();
                          animateYoutubeTo(1);
                        }}
                        aria-label="收起为右下角小窗"
                        title="收起为右下角小窗"
                        className="h-8 w-8 inline-flex items-center justify-center rounded-full text-white/95 hover:bg-white/15 active:scale-95 transition-all drop-shadow-[0_1px_4px_rgba(0,0,0,0.85)]"
                      >
                        <ChevronDown className="h-5 w-5" />
                      </button>
                    ) : (
                      <button
                        type="button"
                        data-testid="preview-pip-btn"
                        onClick={(e) => {
                          e.stopPropagation();
                          hideControlsNow();
                          handleToggleFloatingPip();
                        }}
                        aria-label="应用内悬浮"
                        title="应用内悬浮"
                        className="h-8 w-8 inline-flex items-center justify-center rounded-full text-white/95 hover:bg-white/15 active:scale-95 transition-all drop-shadow-[0_1px_4px_rgba(0,0,0,0.85)]"
                      >
                        <ChevronDown className="h-5 w-5" />
                      </button>
                    )}
                    {forceNativeExoFallback && useSingleNativeEngine && !isFloating && (
                      <span
                        data-testid="exo-hw-fallback-badge"
                        className="ml-1 inline-flex items-center gap-1 rounded-full border border-emerald-400/35 bg-emerald-950/65 px-2 py-0.5 text-[10px] font-medium text-emerald-200 drop-shadow-[0_1px_3px_rgba(0,0,0,0.85)]"
                      >
                        <Cpu className="h-2.5 w-2.5 shrink-0" />
                        <span>
                          硬解
                          {detectedContainer !== 'unknown'
                            ? ` · ${formatContainerDisplayLabel(detectedContainer)}`
                            : ''}
                        </span>
                      </span>
                    )}
                  </div>

                  <div className="flex items-center gap-0.5">
                    <button
                      type="button"
                      data-testid="preview-network-stats-btn"
                      onClick={(e) => {
                        e.stopPropagation();
                        revealControlsBriefly();
                        setShowNetworkStats((v) => !v);
                      }}
                      aria-label="网络延迟与 CDN 节点健康监测"
                      title={showNetworkStats ? '隐藏网络与 CDN 节点详情' : '查看实时网络延迟与 CDN 节点详情'}
                      className={`h-8 w-8 inline-flex items-center justify-center rounded-full active:scale-95 transition-all drop-shadow-[0_1px_4px_rgba(0,0,0,0.85)] ${
                        showNetworkStats
                          ? networkHealthLevel === 'poor'
                            ? 'text-rose-300 bg-rose-500/25 ring-1 ring-rose-400/50'
                            : networkHealthLevel === 'degraded'
                              ? 'text-amber-300 bg-amber-500/25 ring-1 ring-amber-400/50'
                              : 'text-emerald-300 bg-emerald-500/20 ring-1 ring-emerald-400/45'
                          : 'text-white/95 hover:bg-white/15'
                      }`}
                    >
                      <Activity className="h-4 w-4" />
                    </button>
                    <button
                      type="button"
                      data-testid="preview-subtitle-btn"
                      onClick={(e) => {
                        e.stopPropagation();
                        revealControlsBriefly();
                        if (isNativeAsrControlAvailable()) {
                          setShowSubtitlePanel(false);
                          void handleOpenNativeComposeAsrPanel().then((opened) => {
                            if (!opened) {
                              setShowSubtitlePanel(true);
                            }
                          });
                          return;
                        }
                        if (!subtitleEnabled) {
                          setSubtitleEnabled(true);
                          setShowSubtitlePanel(true);
                        } else {
                          setShowSubtitlePanel((v) => !v);
                        }
                      }}
                      aria-label="实时翻译设置"
                      title={subtitleEnabled ? '打开实时翻译设置' : '开启实时翻译'}
                      className={`h-8 w-8 inline-flex items-center justify-center rounded-full active:scale-95 transition-all drop-shadow-[0_1px_4px_rgba(0,0,0,0.85)] ${
                        subtitleEnabled
                          ? 'text-emerald-300 bg-white/15'
                          : 'text-white/95 hover:bg-white/15'
                      }`}
                    >
                      <Captions className="h-4 w-4" />
                    </button>
                    <button
                      type="button"
                      data-testid="preview-mute-btn"
                      onClick={(e) => {
                        e.stopPropagation();
                        revealControlsBriefly();
                        handleToggleMute();
                      }}
                      aria-label={isMuted ? '取消静音' : '静音'}
                      title={isMuted ? '取消静音' : '静音'}
                      className={`h-8 w-8 inline-flex items-center justify-center rounded-full active:scale-95 transition-all drop-shadow-[0_1px_4px_rgba(0,0,0,0.85)] ${
                        isMuted
                          ? 'text-amber-200 bg-white/15'
                          : 'text-white/95 hover:bg-white/15'
                      }`}
                    >
                      {isMuted ? (
                        <VolumeX className="h-4 w-4" />
                      ) : (
                        <Volume2 className="h-4 w-4" />
                      )}
                    </button>
                    {!isFullscreen && canLaunchPhoneOverlay && (
                      <button
                        type="button"
                        data-testid="preview-phone-overlay-btn"
                        onClick={(e) => {
                          e.stopPropagation();
                          void handleTogglePhoneOverlay();
                        }}
                        aria-label="置顶悬浮"
                        title="置顶悬浮"
                        className="h-8 w-8 inline-flex items-center justify-center rounded-full text-white/95 hover:bg-white/15 active:scale-95 transition-all drop-shadow-[0_1px_4px_rgba(0,0,0,0.85)]"
                      >
                        {phoneOverlayStarting ? (
                          <Loader2 className="h-4 w-4 animate-spin" />
                        ) : (
                          <Layers className="h-4 w-4" />
                        )}
                      </button>
                    )}
                    {!isFullscreen && !canLaunchPhoneOverlay && systemPipSupported && status === 'ready' && (
                      <button
                        type="button"
                        data-testid="preview-system-pip-btn"
                        onClick={(e) => {
                          e.stopPropagation();
                          void handleToggleSystemPip();
                        }}
                        aria-label="桌面小窗"
                        title="桌面小窗"
                        className="h-8 w-8 inline-flex items-center justify-center rounded-full text-white/95 hover:bg-white/15 active:scale-95 transition-all drop-shadow-[0_1px_4px_rgba(0,0,0,0.85)]"
                      >
                        <AppWindow className="h-4 w-4" />
                      </button>
                    )}
                    <button
                      type="button"
                      onClick={(e) => {
                        e.stopPropagation();
                        onClose();
                      }}
                      aria-label="关闭视频"
                      title="关闭视频"
                      className="h-8 w-8 inline-flex items-center justify-center rounded-full text-white/95 hover:bg-white/15 active:scale-95 transition-all drop-shadow-[0_1px_4px_rgba(0,0,0,0.85)]"
                    >
                      <X className="h-4 w-4" />
                    </button>
                  </div>
                </div>
                )}

                {/* Center translucent bright-white Rewind (-10s) / Play-Pause / FastForward (+10s), matching style & size */}
                {!isFloating && (
                  <div className="flex items-center justify-center gap-7 sm:gap-9 pointer-events-none">
                    <button
                      type="button"
                      data-testid="preview-rewind-10s-btn"
                      data-no-yt-drag="true"
                      aria-label="快退 10 秒"
                      title="快退 10 秒"
                      onClick={(e) => {
                        e.stopPropagation();
                        queueStepSeek(-10);
                        revealControlsBriefly();
                      }}
                      className="pointer-events-auto h-12 w-12 inline-flex items-center justify-center rounded-full bg-black/45 text-white/95 hover:bg-black/60 active:scale-95 transition-transform"
                    >
                      <Rewind className="h-5.5 w-5.5" />
                    </button>
                    <button
                      type="button"
                      aria-label={isPlaying ? '暂停' : '播放'}
                      onClick={(e) => {
                        e.stopPropagation();
                        handleTogglePlayPause();
                        revealControlsBriefly();
                      }}
                      className="pointer-events-auto h-12 w-12 inline-flex items-center justify-center rounded-full bg-black/45 text-white/95 hover:bg-black/60 active:scale-95 transition-transform"
                    >
                      {isPlaying ? (
                        <Pause className="h-5.5 w-5.5" />
                      ) : (
                        <Play className="h-5.5 w-5.5 ml-0.5" />
                      )}
                    </button>
                    <button
                      type="button"
                      data-testid="preview-forward-10s-btn"
                      data-no-yt-drag="true"
                      aria-label="快进 10 秒"
                      title="快进 10 秒"
                      onClick={(e) => {
                        e.stopPropagation();
                        queueStepSeek(10);
                        revealControlsBriefly();
                      }}
                      className="pointer-events-auto h-12 w-12 inline-flex items-center justify-center rounded-full bg-black/45 text-white/95 hover:bg-black/60 active:scale-95 transition-transform"
                    >
                      <FastForward className="h-5.5 w-5.5" />
                    </button>
                  </div>
                )}

                {/* Bottom edge: scrub bar + time + fullscreen icon in docked/fullscreen; compact Expand + Mute in mini */}
                <div className="px-2.5 pb-2 space-y-1">
                  {isFloating ? (
                    <div className="flex items-center justify-between gap-2" data-no-yt-drag="true">
                      <button
                        type="button"
                        data-testid="yt-expand-btn"
                        onClick={(e) => {
                          e.stopPropagation();
                          hideControlsNow();
                          if (youtubeMode) animateYoutubeTo(0);
                          else handleToggleFloatingPip();
                        }}
                        aria-label="展开播放器"
                        title="展开播放器"
                        className="h-8 w-8 inline-flex items-center justify-center rounded-full bg-black/45 text-white hover:bg-black/65 active:scale-95 transition-all drop-shadow-[0_1px_4px_rgba(0,0,0,0.85)]"
                      >
                        <Maximize2 className="h-4 w-4" />
                      </button>
                      <button
                        type="button"
                        data-testid="preview-mute-btn"
                        onClick={(e) => {
                          e.stopPropagation();
                          revealControlsBriefly();
                          handleToggleMute();
                        }}
                        aria-label={isMuted ? '取消静音' : '静音'}
                        title={isMuted ? '取消静音' : '静音'}
                        className={`h-8 w-8 inline-flex items-center justify-center rounded-full bg-black/45 active:scale-95 transition-all drop-shadow-[0_1px_4px_rgba(0,0,0,0.85)] ${
                          isMuted ? 'text-amber-200' : 'text-white hover:bg-black/65'
                        }`}
                      >
                        {isMuted ? (
                          <VolumeX className="h-4 w-4" />
                        ) : (
                          <Volume2 className="h-4 w-4" />
                        )}
                      </button>
                    </div>
                  ) : (() => {
                    const curSec = useSingleNativeEngine ? nativePosMs / 1000 : webPosSec;
                    const durSec = useSingleNativeEngine ? nativeDurMs / 1000 : webDurSec;
                    const isLiveStream = !useSingleNativeEngine && webIsLive && durSec <= 0;
                    const safeMax = Math.max(1, durSec);
                    const safeCur = Math.min(safeMax, Math.max(0, curSec));
                    const canScrub = durSec > 0;
                    const isDockedEdgeBarMode = youtubeMode && !isFullscreen && !isFloating;
                    return (
                      <div
                        className={`flex items-center ${isDockedEdgeBarMode ? 'justify-between' : ''} gap-2`}
                        data-no-yt-drag="true"
                      >
                        <div className="flex items-center gap-1 shrink-0">
                          <span
                            className={`text-[10.5px] font-mono tabular-nums text-white/95 drop-shadow-[0_1px_3px_rgba(0,0,0,0.9)] shrink-0 ${
                              nativeSeeking || edgeScrubbing ? 'font-semibold' : ''
                            }`}
                          >
                            {formatDurationMs(safeCur * 1000)}
                          </span>
                          {isDockedEdgeBarMode && (
                            <>
                              <span className="text-[10px] text-white/55">/</span>
                              <span className="text-[10.5px] font-mono tabular-nums text-white/80 drop-shadow-[0_1px_3px_rgba(0,0,0,0.9)] shrink-0">
                                {durSec > 0 ? formatDurationMs(durSec * 1000) : isLiveStream ? '直播' : '--:--'}
                              </span>
                            </>
                          )}
                        </div>
                        {!isDockedEdgeBarMode && (
                          <>
                            <input
                              type="range"
                              min={0}
                              max={Math.round(safeMax * 1000)}
                              value={canScrub ? Math.round(safeCur * 1000) : 0}
                              disabled={!canScrub}
                              aria-label="播放进度"
                              onPointerDown={(e) => {
                                e.stopPropagation();
                                if (!canScrub) return;
                                if (controlsHideTimerRef.current !== null) {
                                  window.clearTimeout(controlsHideTimerRef.current);
                                  controlsHideTimerRef.current = null;
                                }
                                if (useSingleNativeEngine) {
                                  nativeSeekingRef.current = true;
                                  setNativeSeeking(true);
                                } else {
                                  webSeekingRef.current = true;
                                }
                              }}
                              onTouchStart={(e) => {
                                e.stopPropagation();
                                if (!canScrub) return;
                                if (controlsHideTimerRef.current !== null) {
                                  window.clearTimeout(controlsHideTimerRef.current);
                                  controlsHideTimerRef.current = null;
                                }
                                if (useSingleNativeEngine) {
                                  nativeSeekingRef.current = true;
                                  setNativeSeeking(true);
                                } else {
                                  webSeekingRef.current = true;
                                }
                              }}
                              onChange={(e) => {
                                e.stopPropagation();
                                if (!canScrub) return;
                                const nextMs = Number(e.target.value);
                                if (useSingleNativeEngine) {
                                  setNativePosMs(nextMs);
                                  lastPlayedPosMsRef.current = nextMs;
                                } else {
                                  const nextSec = nextMs / 1000;
                                  setWebPosSec(nextSec);
                                  if (videoRef.current && !webSeekingRef.current) {
                                    try {
                                      videoRef.current.currentTime = nextSec;
                                    } catch {
                                      // ignore
                                    }
                                  }
                                }
                              }}
                              onPointerUp={(e) => {
                                e.stopPropagation();
                                if (!canScrub) return;
                                const nextMs = Number((e.target as HTMLInputElement).value);
                                if (useSingleNativeEngine) {
                                  nativeSeekingRef.current = false;
                                  nativeSeekHoldUntilRef.current = Date.now() + 950;
                                  setNativeSeeking(false);
                                  lastPlayedPosMsRef.current = nextMs;
                                  void controlNativeFloatingPip('seek', nextMs);
                                } else {
                                  webSeekingRef.current = false;
                                  if (videoRef.current) {
                                    try {
                                      videoRef.current.currentTime = nextMs / 1000;
                                    } catch {
                                      // ignore
                                    }
                                  }
                                }
                                revealControlsBriefly();
                              }}
                              onTouchEnd={(e) => {
                                e.stopPropagation();
                                if (!canScrub) return;
                                const nextMs = Number((e.target as HTMLInputElement).value);
                                if (useSingleNativeEngine) {
                                  nativeSeekingRef.current = false;
                                  nativeSeekHoldUntilRef.current = Date.now() + 950;
                                  setNativeSeeking(false);
                                  lastPlayedPosMsRef.current = nextMs;
                                  void controlNativeFloatingPip('seek', nextMs);
                                } else {
                                  webSeekingRef.current = false;
                                  if (videoRef.current) {
                                    try {
                                      videoRef.current.currentTime = nextMs / 1000;
                                    } catch {
                                      // ignore
                                    }
                                  }
                                }
                                revealControlsBriefly();
                              }}
                              onPointerCancel={() => {
                                nativeSeekingRef.current = false;
                                webSeekingRef.current = false;
                                setNativeSeeking(false);
                              }}
                              className={`flex-1 h-1 accent-white touch-none ${
                                canScrub ? 'cursor-pointer' : 'cursor-default opacity-50'
                              }`}
                            />
                            <span className="text-[10.5px] font-mono tabular-nums text-white/80 drop-shadow-[0_1px_3px_rgba(0,0,0,0.9)] shrink-0">
                              {durSec > 0 ? formatDurationMs(durSec * 1000) : isLiveStream ? '直播' : '--:--'}
                            </span>
                          </>
                        )}

                        {/* Fullscreen icon shown INSIDE bottom-right corner ONLY when top-docked (enters sensor-landscape fullscreen) */}
                        {!isFullscreen && (
                          <button
                            type="button"
                            data-testid="preview-fullscreen-btn"
                            onClick={(e) => {
                              e.stopPropagation();
                              enterPureFullscreen('landscape_fs');
                            }}
                            aria-label="进入横屏全屏"
                            title="横屏全屏播放（支持重力感应切换横屏方向）"
                            className="ml-0.5 h-8 w-8 inline-flex items-center justify-center rounded-full bg-white/10 text-white hover:bg-white/25 active:scale-95 transition-all drop-shadow-[0_1px_4px_rgba(0,0,0,0.9)] shrink-0"
                          >
                            <Maximize2 className="h-4.5 w-4.5" />
                          </button>
                        )}

                        {/* Orientation lock toggle shown only in fullscreen */}
                        {isFullscreen && (
                          <button
                            type="button"
                            data-testid="preview-orientation-lock-btn"
                            onClick={(e) => {
                              e.stopPropagation();
                              revealControlsBriefly();
                              handleCycleOrientationMode();
                            }}
                            aria-label="切换屏幕方向锁定"
                            title="切换方向：自动 / 横屏 / 竖屏"
                            className="ml-0.5 h-7 px-2 inline-flex items-center gap-1 rounded-full bg-white/15 text-white text-[10px] font-medium hover:bg-white/25 active:scale-95 transition-all shrink-0"
                          >
                            {orientationMode === 'auto' ? (
                              <Unlock className="h-3 w-3" />
                            ) : (
                              <Lock className="h-3 w-3" />
                            )}
                            <span>
                              {orientationMode === 'auto'
                                ? '自动'
                                : orientationMode === 'landscape'
                                  ? '横屏'
                                  : '竖屏'}
                            </span>
                          </button>
                        )}
                      </div>
                    );
                  })()}
                </div>
              </div>
            )}

            {/* Always-on full-width bottom-edge interactive seek/scrub progress bar (docked) or passive hairline (mini) */}
            {!pendingMode && !isFullscreen && !errorMsg && (() => {
              const isInteractiveEdge = youtubeMode && !isFloating;
              const liveDurSec = useSingleNativeEngine
                ? nativeDurMs / 1000
                : videoRef.current && Number.isFinite(videoRef.current.duration) && videoRef.current.duration > 0
                  ? videoRef.current.duration
                  : webDurSec;
              const canEdgeScrub = isInteractiveEdge && liveDurSec > 0;
              const updateBubbleAtRatio = (ratio: number, durSec: number) => {
                const clamped = Math.min(1, Math.max(0, ratio));
                updateMiniProgressBarDom(clamped, true);
                const bubble = edgeScrubBubbleRef.current;
                if (bubble) {
                  const pct = Math.min(88, Math.max(12, clamped * 100));
                  bubble.style.left = `${pct.toFixed(2)}%`;
                  bubble.textContent = `${formatDurationMs(clamped * durSec * 1000)} / ${formatDurationMs(durSec * 1000)}`;
                }
              };
              const resolveRatioFromClientX = (clientX: number, rectLeft: number, rectWidth: number) =>
                Math.min(1, Math.max(0, (clientX - rectLeft) / Math.max(1, rectWidth)));

              if (!isInteractiveEdge) {
                if (controlsVisible) return null;
                return (
                  <div className="pointer-events-none absolute inset-x-0 bottom-0 h-[2px] bg-white/20 z-10">
                    <div
                      ref={miniProgressBarRef}
                      className="h-full w-full bg-white/90 origin-left"
                      style={{ transform: 'scaleX(0)' }}
                    />
                  </div>
                );
              }

              return (
                <div
                  ref={edgeScrubTrackRef}
                  data-testid="docked-edge-seekbar"
                  data-no-yt-drag="true"
                  role="slider"
                  aria-label="底部边缘播放进度条"
                  aria-valuemin={0}
                  aria-valuemax={Math.round(Math.max(0, liveDurSec))}
                  aria-valuenow={Math.round(
                    useSingleNativeEngine ? nativePosMs / 1000 : webPosSec
                  )}
                  onPointerDown={(e) => {
                    e.stopPropagation();
                    if (!canEdgeScrub || e.button !== 0) return;
                    const rect = edgeScrubTrackRef.current?.getBoundingClientRect();
                    if (!rect || rect.width <= 4) return;
                    const durSec =
                      useSingleNativeEngine
                        ? nativeDurMs / 1000
                        : videoRef.current && Number.isFinite(videoRef.current.duration) && videoRef.current.duration > 0
                          ? videoRef.current.duration
                          : webDurSec;
                    if (durSec <= 0) return;

                    if (controlsHideTimerRef.current !== null) {
                      window.clearTimeout(controlsHideTimerRef.current);
                      controlsHideTimerRef.current = null;
                    }
                    const pointerId = e.pointerId;
                    const initRatio = resolveRatioFromClientX(e.clientX, rect.left, rect.width);
                    edgeScrubDragRef.current = {
                      pointerId,
                      rectLeft: rect.left,
                      rectWidth: rect.width,
                      durSec,
                      ratio: initRatio,
                      lastCommitAt: 0,
                    };
                    if (useSingleNativeEngine) {
                      nativeSeekingRef.current = true;
                      setNativeSeeking(true);
                    } else {
                      webSeekingRef.current = true;
                    }
                    setEdgeScrubbing(true);
                    updateBubbleAtRatio(initRatio, durSec);

                    try {
                      e.currentTarget.setPointerCapture(pointerId);
                    } catch {
                      // fallback to window listeners below
                    }

                    const onMove = (ev: PointerEvent) => {
                      const d = edgeScrubDragRef.current;
                      if (!d || ev.pointerId !== pointerId) return;
                      const r = resolveRatioFromClientX(ev.clientX, d.rectLeft, d.rectWidth);
                      d.ratio = r;
                      updateBubbleAtRatio(r, d.durSec);
                      const now = performance.now();
                      if (now - d.lastCommitAt > 120) {
                        d.lastCommitAt = now;
                        if (useSingleNativeEngine) {
                          const targetMs = Math.round(r * d.durSec * 1000);
                          setNativePosMs(targetMs);
                          lastPlayedPosMsRef.current = targetMs;
                        } else {
                          setWebPosSec(r * d.durSec);
                        }
                      }
                    };
                    const finish = (ev: PointerEvent) => {
                      const d = edgeScrubDragRef.current;
                      if (!d || ev.pointerId !== pointerId) return;
                      window.removeEventListener('pointermove', onMove);
                      window.removeEventListener('pointerup', finish);
                      window.removeEventListener('pointercancel', finish);
                      const finalRatio = resolveRatioFromClientX(ev.clientX, d.rectLeft, d.rectWidth);
                      const targetSec = finalRatio * d.durSec;
                      edgeScrubDragRef.current = null;
                      setEdgeScrubbing(false);
                      nativeSeekingRef.current = false;
                      webSeekingRef.current = false;
                      setNativeSeeking(false);
                      updateMiniProgressBarDom(finalRatio, true);
                      commitSeekToSec(targetSec);
                      if (controlsVisibleRef.current) {
                        revealControlsBriefly();
                      }
                    };
                    window.addEventListener('pointermove', onMove, { passive: true });
                    window.addEventListener('pointerup', finish, { passive: true });
                    window.addEventListener('pointercancel', finish, { passive: true });
                  }}
                  onClick={(e) => e.stopPropagation()}
                  className={`absolute inset-x-0 bottom-0 h-5 z-30 flex items-end touch-none select-none transition-opacity duration-100 group-data-[yt-dragging=true]:opacity-0 group-data-[yt-dragging=true]:pointer-events-none ${
                    isSpeedBoost2x ||
                    ((status === 'loading' || (status === 'ready' && !webFirstFrameReady)) && !canEdgeScrub) ||
                    ((isWebBuffering || (status === 'ready' && !webFirstFrameReady && !useSingleNativeEngine)) && !edgeScrubbing)
                      ? 'opacity-0 pointer-events-none'
                      : canEdgeScrub
                        ? 'cursor-pointer opacity-100'
                        : 'pointer-events-none opacity-100'
                  }`}
                >
                  {/* Floating time preview pill while scrubbing the bottom edge */}
                  <div
                    ref={edgeScrubBubbleRef}
                    className={`pointer-events-none absolute -top-6 -translate-x-1/2 px-2 py-0.5 rounded-md bg-slate-950/88 text-white text-[10.5px] font-mono tabular-nums whitespace-nowrap shadow-md border border-white/15 transition-opacity duration-150 ${
                      edgeScrubbing ? 'opacity-100' : 'opacity-0'
                    }`}
                  />
                  {/* Thin full-width track flush along the player's bottom edge */}
                  <div
                    className={`relative w-full transition-[height] duration-150 ${
                      edgeScrubbing ? 'h-[4px] bg-white/35' : 'h-[2.5px] bg-white/22'
                    }`}
                  >
                    <div
                      ref={miniProgressBarRef}
                      className={`h-full w-full origin-left ${
                        edgeScrubbing ? 'bg-blue-400' : 'bg-blue-500/95'
                      }`}
                      style={{ transform: 'scaleX(0)' }}
                    />
                    {/* Crisp scrub thumb shown while dragging */}
                    <div
                      ref={edgeScrubThumbRef}
                      className={`pointer-events-none absolute top-1/2 -translate-x-1/2 -translate-y-1/2 rounded-full bg-white ring-2 ring-blue-500 shadow transition-transform duration-150 ${
                        edgeScrubbing ? 'h-3 w-3 scale-100 opacity-100' : 'h-2.5 w-2.5 scale-50 opacity-0'
                      }`}
                      style={{ left: '0%' }}
                    />
                  </div>
                </div>
              );
            })()}

            {/* Web <video> real-time Japanese -> Chinese dual subtitle overlay powered by SolidJS fine-grained signals */}
            <SolidSubtitleOverlayHost
              store={solidSubtitleStoreRef.current}
              active={
                !isSpeedBoost2x &&
                !useSingleNativeEngine &&
                subtitleEnabled &&
                !isPhoneOverlayActive &&
                !isSystemPip
              }
            />

            {/* Warmup stays completely invisible over the borderless video; only the Layers button shows a crisp subtle ring */}

            {/* Minimal translucent status overlay when popped out into Android screen-top floating overlay */}
            {isPhoneOverlayActive && (
              <div
                data-testid="phone-overlay-active"
                className="absolute inset-0 flex flex-col items-center justify-center gap-3 bg-gradient-to-b from-slate-950/92 via-slate-950/88 to-slate-950/94 px-4 text-center backdrop-blur-sm"
              >
                <div className="h-11 w-11 rounded-2xl bg-gradient-to-tr from-indigo-500/20 to-cyan-400/20 border border-cyan-400/30 flex items-center justify-center shadow-lg shadow-cyan-500/10">
                  <Layers className="h-5 w-5 text-cyan-300" />
                </div>
                <div className="space-y-0.5">
                  <div className="text-xs font-semibold text-white tracking-wide">置顶悬浮中</div>
                  <div className="text-[10px] text-slate-400">可随时无缝收回原窗口继续播放</div>
                </div>
                <div className="flex items-center justify-center gap-2 pt-0.5">
                  <button
                    type="button"
                    onClick={() => void handleTogglePhoneOverlay()}
                    aria-label="回到当前窗口播放"
                    className="inline-flex items-center gap-1 rounded-full bg-gradient-to-r from-indigo-500 to-cyan-500 hover:from-indigo-400 hover:to-cyan-400 active:scale-95 px-3.5 py-1.5 text-[11px] font-medium text-white shadow-sm transition-all"
                  >
                    <Maximize2 className="h-3 w-3" />
                    <span>收回</span>
                  </button>
                  <button
                    type="button"
                    onClick={() => void handleStopPhoneOverlayOnly()}
                    aria-label="关闭置顶悬浮"
                    className="inline-flex items-center gap-1 rounded-full bg-white/10 hover:bg-white/18 active:scale-95 border border-white/12 px-3 py-1.5 text-[11px] font-medium text-slate-200 transition-all"
                  >
                    <X className="h-3 w-3" />
                    <span>关闭</span>
                  </button>
                </div>
              </div>
            )}

            {/* Minimal translucent status overlay when popped out into system/desktop PiP */}
            {!isPhoneOverlayActive && isSystemPip && (
              <div
                data-testid="system-pip-overlay"
                className="absolute inset-0 flex flex-col items-center justify-center gap-2.5 bg-slate-950/90 px-4 text-center backdrop-blur-sm"
              >
                <div className="h-10 w-10 rounded-2xl bg-gradient-to-tr from-indigo-500/25 to-cyan-400/25 border border-cyan-400/35 flex items-center justify-center">
                  <AppWindow className="h-5 w-5 text-cyan-300" />
                </div>
                <div className="text-xs font-medium text-white">桌面小窗中</div>
                <button
                  type="button"
                  onClick={() => void handleToggleSystemPip()}
                  className="inline-flex items-center gap-1 rounded-lg bg-gradient-to-r from-indigo-500 to-cyan-500 hover:from-indigo-400 hover:to-cyan-400 px-3 py-1.5 text-[11px] font-medium text-white transition-all"
                >
                  <Maximize2 className="h-3 w-3" />
                  <span>收回</span>
                </button>
              </div>
            )}

            {/* YouTube-style real-time Network Latency & CDN Node Health Monitor HUD */}
            {!isFloating && !isPhoneOverlayActive && !isSystemPip && (
              <PlayerNetworkStatsHud
                open={showNetworkStats}
                onClose={() => setShowNetworkStats(false)}
                streamUrl={src}
                rawUrl={rawUrl}
                streamType={streamType}
                useProxy={useProxy}
                useSingleNativeEngine={useSingleNativeEngine}
                videoRef={videoRef}
                hlsRef={hlsRef}
                videoDims={videoDims}
                status={status}
                isPlaying={isPlaying}
                isMuted={isMuted}
                nativePosMs={nativePosMs}
                nativeDurMs={nativeDurMs}
                onHealthLevelChange={setNetworkHealthLevel}
              />
            )}

            {/* Live width & locked ratio readout during pinch zoom */}
            {!isSpeedBoost2x && resizeIndicator && (
              <div className="pointer-events-none absolute inset-0 flex items-center justify-center z-30">
                <span className="rounded-md bg-black/75 px-2 py-1 text-[11px] font-mono text-white shadow-lg">
                  {resizeIndicator}
                </span>
              </div>
            )}
            </div>
          </div>
        )}

      </div>

      {/* Floating Real-Time Translation Settings Panel (portaled above player so never clipped by borderless cardRef; closable after setup) */}
      {showSubtitlePanel && !errorMsg && typeof document !== 'undefined' && (() => {
          const isNativeSubtitle =
            useSingleNativeEngine || isPhoneOverlayActive || isNativeSubtitleTranscribeAvailable();
          const savedCloudBase = cloudBackendVersion >= 0 ? getApiBaseUrl() : '';
          const hasCloudBackend = Boolean(savedCloudBase);
          const anyAnimeReady =
            subtitleModelState.animeInt8Downloaded || subtitleModelState.animeFp32Downloaded;
          const anyOpenAsrReady =
            subtitleModelState.openAsrAvailable && subtitleModelState.openAsrDownloaded;
          const anyNativeLocalReady =
            subtitleModelState.downloaded ||
            anyAnimeReady ||
            anyOpenAsrReady ||
            (subtitleModelState.tinyAsrAvailable && subtitleModelState.tinyAsrDownloaded);
          const anyModelDownloading =
            subtitleModelState.downloading ||
            subtitleModelState.openAsrDownloading ||
            subtitleModelState.tinyAsrDownloading;
          const plan = resolveAutoSubtitlePlan({
            isNative: isNativeSubtitle,
            androidSdk: nativeAndroidSdk,
            androidRelease: nativeAndroidRelease,
            enginePref: subtitleEnginePref,
            cloudProvider: subtitleCloudProvider,
            hasCloudEndpoint: hasCloudBackend,
            modelDownloaded: anyNativeLocalReady,
          });
          const showModelDownloadPrompt =
            isNativeSubtitle &&
            !anyNativeLocalReady &&
            !anyModelDownloading &&
            subtitleModelState.sherpaAvailable &&
            subtitleLocalModel === 'sensevoice' &&
            (plan.needsModelDownload ||
              subtitleActiveEngine === 'sherpa_local' ||
              subtitleEnginePref === 'local');
          const showLocalModelPicker =
            isNativeSubtitle && subtitleEnginePref !== 'cloud';
          const showCloudMissingNotice =
            isNativeSubtitle &&
            plan.needsCloudConfig &&
            subtitleCloudProvider === 'custom_backend' &&
            !hasCloudBackend;
          const dotColor = anyModelDownloading
            ? 'bg-sky-400'
            : showModelDownloadPrompt || showCloudMissingNotice
              ? 'bg-amber-400'
              : 'bg-emerald-400';
          const svInt8Mb =
            subtitleModelState.int8SizeBytes > 0
              ? Math.round(subtitleModelState.int8SizeBytes / (1024 * 1024))
              : 228;
          const svFp32Mb =
            subtitleModelState.fp32SizeBytes > 0
              ? Math.round(subtitleModelState.fp32SizeBytes / (1024 * 1024))
              : 894;
          const animeInt8Mb =
            subtitleModelState.animeInt8SizeBytes > 0
              ? Math.round(subtitleModelState.animeInt8SizeBytes / (1024 * 1024))
              : 228;
          const animeFp32Mb =
            subtitleModelState.animeFp32SizeBytes > 0
              ? Math.round(subtitleModelState.animeFp32SizeBytes / (1024 * 1024))
              : 894;
          const openAsrActiveDownloaded =
            openAsrQuant === 'fp16'
              ? subtitleModelState.openAsrFp16Downloaded
              : openAsrQuant === 'q8_0'
                ? subtitleModelState.openAsrQ80Downloaded
                : subtitleModelState.openAsrQ4kDownloaded;
          const openAsrActiveMb =
            openAsrQuant === 'fp16'
              ? subtitleModelState.openAsrFp16SizeBytes > 0
                ? Math.round(subtitleModelState.openAsrFp16SizeBytes / (1024 * 1024))
                : 448
              : openAsrQuant === 'q8_0'
                ? subtitleModelState.openAsrQ80SizeBytes > 0
                  ? Math.round(subtitleModelState.openAsrQ80SizeBytes / (1024 * 1024))
                  : 241
                : subtitleModelState.openAsrQ4kSizeBytes > 0
                  ? Math.round(subtitleModelState.openAsrQ4kSizeBytes / (1024 * 1024))
                  : 130;
          const tinyMb =
            subtitleModelState.tinyAsrSizeBytes > 0
              ? Math.round(subtitleModelState.tinyAsrSizeBytes / (1024 * 1024))
              : 39;
          const activeSvDownloaded =
            senseVoicePrecision === 'fp32'
              ? subtitleModelState.fp32Downloaded
              : subtitleModelState.int8Downloaded;
          const activeAnimeDownloaded =
            senseVoicePrecision === 'fp32'
              ? subtitleModelState.animeFp32Downloaded
              : subtitleModelState.animeInt8Downloaded;
          const activeSvDeleteKey = senseVoicePrecision === 'fp32' ? 'sv-fp32' : 'sv-int8';
          const activeAnimeDeleteKey = senseVoicePrecision === 'fp32' ? 'anime-fp32' : 'anime-int8';
          const activeOpenAsrDeleteKey = `openasr-${openAsrQuant}`;
          const activeModelSpec =
            LOCAL_ASR_MODEL_CATALOG.find((m) => m.id === subtitleLocalModel) ||
            LOCAL_ASR_MODEL_CATALOG[0];
          const activeSyncProfile = computeSyncProfilePreview({
            model: subtitleLocalModel,
            svPrecision: senseVoicePrecision,
            tinyDecodeMode: tinyAsrDecodeMode,
            openAsrQuant,
            syncStrategy,
            streamingChunkMs,
            measuredRtf: subtitleMeasuredRtf,
          });

          return createPortal(
            <div
              data-testid="live-subtitle-overlay-root"
              className="fixed inset-0 z-[120] flex items-start justify-center px-3 pt-12 sm:pt-16 pb-4"
              onClick={() => setShowSubtitlePanel(false)}
            >
              <div className="absolute inset-0 bg-black/60" />
              <div
                data-testid="live-subtitle-toolbar"
                onClick={(e) => e.stopPropagation()}
                className="relative w-full max-w-lg max-h-[82dvh] overflow-y-auto overscroll-contain rounded-2xl bg-slate-950/[0.97] border border-white/15 shadow-2xl px-3 pb-3.5 space-y-2 select-none text-white"
              >
                {/* Overlay Header: sticky for mobile landscape scrolling */}
                <div className="sticky top-0 z-10 -mx-3 px-3 pt-2.5 pb-2 bg-slate-950/95 backdrop-blur-sm flex items-center justify-between gap-2 border-b border-white/10">
                  <div className="flex items-center gap-1.5 min-w-0">
                    <Captions className="h-4 w-4 text-emerald-300 shrink-0" />
                    <span className="text-xs font-semibold text-white truncate">实时双语翻译</span>
                  </div>
                  <div className="flex items-center gap-1.5 shrink-0">
                    {isNativeSubtitle && isNativeAsrControlAvailable() && (
                      <button
                        type="button"
                        data-testid="open-native-compose-asr-btn"
                        onClick={() => {
                          setShowSubtitlePanel(false);
                          void handleOpenNativeComposeAsrPanel();
                        }}
                        title="切换到 Material 3 原生设置界面"
                        className="px-2 py-0.5 rounded-md border bg-sky-500/15 border-sky-400/35 text-sky-200 hover:bg-sky-500/25 text-[10.5px] font-medium transition-colors"
                      >
                        M3 原生
                      </button>
                    )}
                    <button
                      type="button"
                      data-testid="subtitle-master-toggle-btn"
                      onClick={() => handleToggleSubtitle()}
                      className={`px-2 py-0.5 rounded-md border text-[11px] font-medium transition-colors ${
                        subtitleEnabled
                          ? 'bg-emerald-500/20 border-emerald-400/45 text-emerald-200 hover:bg-emerald-500/30'
                          : 'bg-slate-800 border-white/15 text-slate-300 hover:text-white'
                      }`}
                    >
                      {subtitleEnabled ? '翻译已开启' : '翻译已关闭'}
                    </button>
                    <button
                      type="button"
                      data-testid="subtitle-panel-close-btn"
                      onClick={() => setShowSubtitlePanel(false)}
                      aria-label="关闭翻译设置界面"
                      title="关闭设置界面"
                      className="inline-flex items-center gap-0.5 px-2 py-0.5 rounded-md bg-white/10 hover:bg-white/20 text-[11px] font-medium text-white transition-colors"
                    >
                      <X className="h-3.5 w-3.5" />
                      <span>关闭</span>
                    </button>
                  </div>
                </div>
              {/* Row 1: Live engine badge + OS auto-adapt readout + 1-tap Cloud Settings + transcript history */}
              <div className="space-y-1">
                <div className="flex items-center justify-between gap-1.5 min-w-0">
                  <div className="flex items-center gap-1.5 min-w-0 flex-1">
                    <span className={`h-1.5 w-1.5 rounded-full animate-pulse shrink-0 ${dotColor}`} />
                    <span className="text-[10.5px] font-medium text-emerald-300 truncate">
                      {subtitleEngine || plan.shortSummary}
                    </span>
                    {isNativeSubtitle && subtitleEnginePref === 'auto' && nativeAndroidSdk > 0 && (
                      <span className="hidden xs:inline-flex items-center rounded bg-white/5 border border-white/10 px-1 py-0.5 text-[9px] text-slate-300 shrink-0">
                        {nativeAndroidSdk >= 33 ? `${plan.osTag} 智能` : `${plan.osTag} 兼容`}
                      </span>
                    )}
                  </div>

                  <div className="flex items-center gap-1 shrink-0">
                    <button
                      type="button"
                      data-testid="subtitle-cloud-settings-btn"
                      onClick={() => {
                        setShowCloudSettings((v) => {
                          const next = !v;
                          if (next) {
                            setCloudBackendInput(getApiBaseUrl());
                            setCloudBackendHint(null);
                          }
                          return next;
                        });
                      }}
                      title="一键配置免费公益云端或自建云端字幕接口"
                      className={`inline-flex items-center gap-1 px-1.5 py-0.5 rounded-md border text-[10px] transition-colors shrink-0 ${
                        showCloudSettings
                          ? 'bg-sky-500/20 border-sky-400/40 text-sky-200'
                          : showCloudMissingNotice
                            ? 'bg-amber-500/20 border-amber-400/40 text-amber-200'
                            : 'bg-slate-800/90 border-white/10 text-slate-300 hover:text-white'
                      }`}
                    >
                      <Settings2 className="h-3 w-3" />
                      <span>云端设置</span>
                    </button>

                    <button
                      type="button"
                      onClick={() => setShowSubtitleHistory((v) => !v)}
                      title="查看与复制最近识别的双语字幕记录"
                      className={`inline-flex items-center gap-1 px-1.5 py-0.5 rounded-md border text-[10px] tabular-nums transition-colors shrink-0 ${
                        showSubtitleHistory
                          ? 'bg-sky-500/20 border-sky-400/35 text-sky-200'
                          : 'bg-slate-800/90 border-white/10 text-slate-300 hover:text-white'
                      }`}
                    >
                      <ScrollText className="h-3 w-3" />
                      <span>{subtitleHistory.length}</span>
                    </button>
                  </div>
                </div>
                {(() => {
                  const rawNotice = subtitleModelState.downloading
                    ? subtitleModelState.status
                    : subtitleStatus;
                  // Suppress routine listening/calibration chatter so the toolbar stays calm & unobtrusive
                  const isRoutineSyncChatter =
                    !subtitleModelState.downloading &&
                    /(监听|校准|预缓冲|正在实时识别)/.test(rawNotice || '');
                  if (!rawNotice || isRoutineSyncChatter) return null;
                  return (
                    <div className="text-[9.5px] leading-snug text-slate-400 pl-3 break-words">
                      {rawNotice}
                    </div>
                  );
                })()}
              </div>

              {/* Row 2: Engine selector (Auto / Local / Cloud) + Display mode + Font size */}
              <div className="flex flex-wrap items-center justify-between gap-1.5">
                <div
                  className="inline-flex items-center rounded-md bg-slate-800/90 border border-white/10 p-0.5"
                  role="group"
                  aria-label="语音识别引擎"
                >
                  {(
                    [
                      ['auto', '自动', Sparkles, '自动识别 Android 11/12 与 13+ 系统选择最佳低耗方案'],
                      ['local', '本地', Cpu, '本地离线识别（原版 SenseVoice 日语模型，与云端同源高精度，支持音画同步与 KTV）'],
                      ['cloud', '云端', Cloud, '云端低耗识别（默认免费公益云端免配置，手机零算力发热）'],
                    ] as const
                  ).map(([val, label, Icon, tip]) => {
                    const disabled = !isNativeSubtitle && val === 'local';
                    const active = isNativeSubtitle
                      ? subtitleEnginePref === val
                      : val === 'cloud';
                    return (
                      <button
                        key={val}
                        type="button"
                        disabled={disabled}
                        title={disabled ? '本地离线识别仅限 Android 客户端使用' : tip}
                        onClick={() => {
                          if (!disabled) {
                            setSubtitleEnginePref(val);
                            setConfirmDeleteTarget(null);
                          }
                        }}
                        className={`inline-flex items-center gap-1 px-1.5 py-0.5 rounded text-[10px] font-medium transition-colors ${
                          active
                            ? val === 'cloud'
                              ? 'bg-sky-500/25 text-sky-200'
                              : 'bg-emerald-500/25 text-emerald-200'
                            : disabled
                              ? 'text-slate-600 cursor-not-allowed'
                              : 'text-slate-400 hover:text-white'
                        }`}
                      >
                        <Icon className="h-2.5 w-2.5" />
                        <span>{label}</span>
                      </button>
                    );
                  })}
                </div>

                <div className="flex items-center gap-1 shrink-0">
                  <button
                    type="button"
                    data-testid="subtitle-sync-toggle-btn"
                    onClick={() => setSubtitleSyncEnabled((v) => !v)}
                    title={
                      subtitleSyncEnabled
                        ? `智能音画同步已开启（后台静默预读 ${(subtitleSyncLeadMs / 1000).toFixed(1)}s${subtitleMeasuredLatencyMs > 0 ? ` · 实测延迟 ${subtitleMeasuredLatencyMs}ms` : ''}）`
                        : '开启智能音画同步（后台静默预读，让云端/本地字幕与语音精准对齐）'
                    }
                    className={`inline-flex items-center gap-1 px-1.5 py-0.5 rounded-md border text-[10px] font-medium transition-colors ${
                      subtitleSyncEnabled
                        ? 'bg-amber-500/15 border-amber-400/35 text-amber-200 hover:bg-amber-500/25'
                        : 'bg-slate-800/90 border-white/10 text-slate-400 hover:text-white'
                    }`}
                  >
                    <Timer className="h-2.5 w-2.5 shrink-0" />
                    <span>{subtitleSyncEnabled ? '音画同步' : '原速直出'}</span>
                  </button>

                  <button
                    type="button"
                    data-testid="subtitle-karaoke-toggle-btn"
                    onClick={() => setSubtitleKaraokeEnabled((v) => !v)}
                    title={
                      subtitleKaraokeEnabled
                        ? 'KTV 逐字跟读高亮已开启（日语原字幕随语音节拍同步变色）'
                        : '开启日语原字幕 KTV 卡拉OK逐字跟读特效'
                    }
                    className={`inline-flex items-center gap-1 px-1.5 py-0.5 rounded-md border text-[10px] font-medium transition-colors ${
                      subtitleKaraokeEnabled
                        ? 'bg-yellow-500/20 border-yellow-400/40 text-yellow-200 hover:bg-yellow-500/30'
                        : 'bg-slate-800/90 border-white/10 text-slate-400 hover:text-white'
                    }`}
                  >
                    <Music2 className="h-2.5 w-2.5 shrink-0" />
                    <span>KTV</span>
                  </button>

                  <div
                    className="inline-flex items-center rounded-md bg-slate-800/90 border border-white/10 p-0.5"
                    role="group"
                    aria-label="字幕显示模式"
                  >
                    {(
                      [
                        ['bilingual', '双语'],
                        ['zh', '中'],
                        ['ja', '日'],
                      ] as const
                    ).map(([val, label]) => (
                      <button
                        key={val}
                        type="button"
                        onClick={() => setSubtitleMode(val)}
                        className={`px-1.5 py-0.5 rounded text-[10px] font-medium transition-colors ${
                          subtitleMode === val
                            ? 'bg-emerald-500/25 text-emerald-200'
                            : 'text-slate-400 hover:text-white'
                        }`}
                      >
                        {label}
                      </button>
                    ))}
                  </div>

                  <button
                    type="button"
                    onClick={handleCycleSubtitleFontSize}
                    title="切换字幕字号（小 / 中 / 大）"
                    className="px-1.5 py-0.5 rounded-md bg-slate-800/90 border border-white/10 text-[10px] text-slate-300 hover:text-white transition-colors"
                  >
                    {subtitleFontSize === 'sm' ? '小字' : subtitleFontSize === 'lg' ? '大字' : '中字'}
                  </button>
                </div>
              </div>

              {/* Collapsible 1-Tap Cloud Settings Panel (works on Android 11/12, Android 13+, and Web) */}
              {showCloudSettings && (
                <div
                  data-testid="subtitle-cloud-settings-panel"
                  className="rounded-lg bg-slate-950/95 border border-sky-500/25 p-2.5 space-y-2"
                >
                  <div className="flex items-center justify-between gap-2">
                    <div className="flex items-center gap-1.5 min-w-0">
                      <Cloud className="h-3.5 w-3.5 text-sky-400 shrink-0" />
                      <span className="text-[11px] font-medium text-slate-100 truncate">
                        云端识别一键设置
                      </span>
                      <span className="rounded bg-white/5 border border-white/10 px-1 py-0.5 text-[9px] text-slate-300 shrink-0">
                        {plan.osTag}
                      </span>
                    </div>
                    <button
                      type="button"
                      onClick={() => setShowCloudSettings(false)}
                      className="text-[10px] text-slate-400 hover:text-slate-200 px-1 py-0.5 rounded hover:bg-white/5 transition-colors shrink-0"
                    >
                      收起
                    </button>
                  </div>

                  {/* Two 1-tap cloud provider cards */}
                  <div className="grid grid-cols-2 gap-1.5">
                    <button
                      type="button"
                      data-testid="cloud-provider-free-btn"
                      onClick={handleOneTapFreeCloud}
                      className={`text-left rounded-lg border p-2 transition-all ${
                        subtitleCloudProvider === 'free_cloud'
                          ? 'bg-sky-500/15 border-sky-400/50 ring-1 ring-sky-400/25'
                          : 'bg-slate-900/90 border-white/10 hover:border-white/20'
                      }`}
                    >
                      <div className="flex items-center justify-between gap-1">
                        <span className="inline-flex items-center gap-1 text-[10.5px] font-medium text-slate-100">
                          <Zap className="h-3 w-3 text-sky-300 shrink-0" />
                          <span>免费公益云端</span>
                        </span>
                        <span className="rounded bg-emerald-500/20 text-emerald-300 px-1 py-0.5 text-[8.5px] font-medium shrink-0">
                          免配置
                        </span>
                      </div>
                      <div className="text-[9.5px] text-slate-400 leading-snug mt-1">
                        SenseVoice CPU 优先 + GPU 每日限额自动兜底，零设置即开即用
                      </div>
                    </button>

                    <button
                      type="button"
                      data-testid="cloud-provider-custom-btn"
                      onClick={() => {
                        setSubtitleCloudProvider('custom_backend');
                        setCloudBackendHint(null);
                      }}
                      className={`text-left rounded-lg border p-2 transition-all ${
                        subtitleCloudProvider === 'custom_backend'
                          ? 'bg-sky-500/15 border-sky-400/50 ring-1 ring-sky-400/25'
                          : 'bg-slate-900/90 border-white/10 hover:border-white/20'
                      }`}
                    >
                      <div className="flex items-center justify-between gap-1">
                        <span className="inline-flex items-center gap-1 text-[10.5px] font-medium text-slate-100">
                          <Wifi className="h-3 w-3 text-indigo-300 shrink-0" />
                          <span>自建后端接口</span>
                        </span>
                        {hasCloudBackend && (
                          <span className="rounded bg-sky-500/20 text-sky-300 px-1 py-0.5 text-[8.5px] font-medium shrink-0">
                            已配
                          </span>
                        )}
                      </div>
                      <div className="text-[9.5px] text-slate-400 leading-snug mt-1">
                        连接你部署的 /api/subtitle 服务，适合高频独享使用
                      </div>
                    </button>
                  </div>

                  {/* Custom backend URL bar (only shown when custom_backend selected; never asks for API keys) */}
                  {subtitleCloudProvider === 'custom_backend' && (
                    <div className="space-y-1.5 pt-0.5">
                      <div className="flex items-center gap-1.5">
                        <input
                          type="url"
                          value={cloudBackendInput}
                          onChange={(e) => setCloudBackendInput(e.target.value)}
                          placeholder="https://你的后端域名（无需填密钥）"
                          className="flex-1 min-w-0 rounded-md bg-slate-900 border border-white/15 px-2 py-1 text-[10.5px] font-mono text-slate-100 placeholder:text-slate-500 focus:outline-none focus:border-sky-400/60 select-text"
                        />
                        <button
                          type="button"
                          onClick={handleSaveCustomBackend}
                          className="rounded-md bg-sky-600 hover:bg-sky-500 px-2 py-1 text-[10px] font-medium text-white transition-colors shrink-0"
                        >
                          保存
                        </button>
                        <button
                          type="button"
                          disabled={cloudTesting}
                          onClick={() => void handleTestCustomBackend()}
                          className="rounded-md bg-slate-800 hover:bg-slate-700 border border-white/10 px-2 py-1 text-[10px] text-slate-200 transition-colors shrink-0 disabled:opacity-50"
                        >
                          {cloudTesting ? '测速中' : '测速'}
                        </button>
                        {hasCloudBackend && (
                          <button
                            type="button"
                            onClick={handleClearCustomBackend}
                            className="rounded-md bg-slate-800 hover:bg-rose-500/20 border border-white/10 px-1.5 py-1 text-[10px] text-slate-400 hover:text-rose-200 transition-colors shrink-0"
                          >
                            清空
                          </button>
                        )}
                      </div>
                    </div>
                  )}

                  {cloudBackendHint && (
                    <div
                      className={`text-[10px] leading-snug rounded-md px-2 py-1 border ${
                        cloudBackendHint.ok
                          ? 'bg-emerald-950/60 border-emerald-500/25 text-emerald-200'
                          : 'bg-amber-950/60 border-amber-500/25 text-amber-200'
                      }`}
                    >
                      {cloudBackendHint.text}
                    </div>
                  )}

                  <div className="flex flex-wrap items-center justify-between gap-1.5 pt-0.5 border-t border-white/5 text-[9.5px] text-slate-400">
                    <span className="leading-snug flex-1 min-w-0">
                      仅发送说话人声片段，静音自动跳过。免费节点高峰偶发限额时，可随时切换本地离线模型。
                    </span>
                    {isNativeSubtitle &&
                      !subtitleModelState.downloaded &&
                      !subtitleModelState.downloading &&
                      subtitleModelState.sherpaAvailable && (
                        <button
                          type="button"
                          onClick={() => {
                            setSubtitleEnginePref('local');
                            void handleSubtitleModelAction('download');
                          }}
                          className="inline-flex items-center gap-1 rounded bg-emerald-500/15 hover:bg-emerald-500/25 border border-emerald-400/30 px-1.5 py-0.5 text-[9.5px] font-medium text-emerald-200 transition-colors shrink-0"
                        >
                          <Download className="h-2.5 w-2.5" />
                          <span>下离线模型</span>
                        </button>
                      )}
                  </div>
                </div>
              )}

              {/* Contextual Row 3A: Live offline model download progress bar (SenseVoice / Anime-JA / OpenASR / TinyASR) */}
              {isNativeSubtitle && anyModelDownloading && (
                <div className="space-y-1.5">
                  {subtitleModelState.downloading && (
                    <div className="rounded-lg bg-slate-950/85 border border-sky-500/25 px-2.5 py-1.5 space-y-1">
                      <div className="flex items-center justify-between gap-2 text-[10px]">
                        <span className="text-sky-200 truncate tabular-nums">
                          {subtitleModelState.status ||
                            `下载 ${subtitleModelState.downloadingVariant === 'anime_ja' ? 'Anime-JA' : 'SenseVoice'} ${subtitleModelState.downloadingPrecision === 'fp32' ? 'FP32' : 'INT8'} ${subtitleModelState.progress}%`}
                        </span>
                        <button
                          type="button"
                          onClick={() => void handleSubtitleModelAction('cancel', 'sensevoice')}
                          className="rounded px-1.5 py-0.5 bg-white/5 hover:bg-rose-500/20 text-slate-300 hover:text-rose-200 transition-colors shrink-0"
                        >
                          取消
                        </button>
                      </div>
                      <div className="h-1.5 w-full rounded-full bg-slate-800 overflow-hidden">
                        <div
                          className="h-full rounded-full bg-gradient-to-r from-sky-400 to-emerald-400 transition-all duration-300"
                          style={{ width: `${Math.max(4, subtitleModelState.progress)}%` }}
                        />
                      </div>
                    </div>
                  )}
                  {subtitleModelState.openAsrDownloading && (
                    <div className="rounded-lg bg-slate-950/85 border border-amber-500/25 px-2.5 py-1.5 space-y-1">
                      <div className="flex items-center justify-between gap-2 text-[10px]">
                        <span className="text-amber-200 truncate tabular-nums">
                          {subtitleModelState.openAsrStatus ||
                            `下载 OpenASR ${(subtitleModelState.openAsrDownloadingQuant || openAsrQuant).toUpperCase()} ${subtitleModelState.openAsrProgress}%`}
                        </span>
                        <button
                          type="button"
                          onClick={() => void handleSubtitleModelAction('cancel', 'openasr')}
                          className="rounded px-1.5 py-0.5 bg-white/5 hover:bg-rose-500/20 text-slate-300 hover:text-rose-200 transition-colors shrink-0"
                        >
                          取消
                        </button>
                      </div>
                      <div className="h-1.5 w-full rounded-full bg-slate-800 overflow-hidden">
                        <div
                          className="h-full rounded-full bg-gradient-to-r from-amber-400 to-orange-400 transition-all duration-300"
                          style={{ width: `${Math.max(4, subtitleModelState.openAsrProgress)}%` }}
                        />
                      </div>
                    </div>
                  )}
                  {subtitleModelState.tinyAsrDownloading && (
                    <div className="rounded-lg bg-slate-950/85 border border-violet-500/25 px-2.5 py-1.5 space-y-1">
                      <div className="flex items-center justify-between gap-2 text-[10px]">
                        <span className="text-violet-200 truncate tabular-nums">
                          {subtitleModelState.tinyAsrStatus ||
                            `下载 TinyASR INT4 ${subtitleModelState.tinyAsrProgress}%`}
                        </span>
                        <button
                          type="button"
                          onClick={() => void handleSubtitleModelAction('cancel', 'tinyasr')}
                          className="rounded px-1.5 py-0.5 bg-white/5 hover:bg-rose-500/20 text-slate-300 hover:text-rose-200 transition-colors shrink-0"
                        >
                          取消
                        </button>
                      </div>
                      <div className="h-1.5 w-full rounded-full bg-slate-800 overflow-hidden">
                        <div
                          className="h-full rounded-full bg-gradient-to-r from-violet-400 to-sky-400 transition-all duration-300"
                          style={{ width: `${Math.max(4, subtitleModelState.tinyAsrProgress)}%` }}
                        />
                      </div>
                    </div>
                  )}
                </div>
              )}

              {/* Contextual Row 3B: 1-tap offline model download card */}
              {showModelDownloadPrompt && (
                <div className="rounded-lg bg-slate-950/85 border border-emerald-500/25 px-2.5 py-2 flex flex-wrap items-center justify-between gap-2">
                  <div className="min-w-0 flex-1 space-y-0.5">
                    <div className="flex items-center gap-1.5 flex-wrap">
                      <span className="text-[10.5px] font-medium text-slate-100">
                        {senseVoicePrecision === 'fp32'
                          ? '原版离线日语模型（SenseVoice FP32 · 约 894MB）'
                          : '原版离线日语模型（SenseVoice INT8 · 约 228MB）'}
                      </span>
                      <span className="rounded bg-emerald-500/15 border border-emerald-400/25 px-1 py-0.5 text-[8.5px] font-medium text-emerald-300 shrink-0">
                        与云端同源
                      </span>
                    </div>
                    <div className="text-[9.5px] text-slate-400 leading-snug">
                      下载一次即可在 Android 11+ 全离线高精度识别日语，支持实时跟嘴 KTV 字幕，也可先一键用免费云端。
                    </div>
                  </div>
                  <div className="flex items-center gap-1.5 shrink-0">
                    <button
                      type="button"
                      onClick={() =>
                        void handleSubtitleModelAction('download', 'sensevoice', senseVoicePrecision)
                      }
                      className="inline-flex items-center gap-1 rounded-md bg-emerald-600 hover:bg-emerald-500 px-2 py-1 text-[10px] font-medium text-white shadow-sm transition-colors"
                    >
                      <Download className="h-3 w-3" />
                      <span>下载离线模型</span>
                    </button>
                    <button
                      type="button"
                      onClick={handleOneTapFreeCloud}
                      className="inline-flex items-center gap-1 rounded-md bg-sky-500/20 hover:bg-sky-500/30 border border-sky-400/35 px-2 py-1 text-[10px] font-medium text-sky-200 transition-colors"
                    >
                      <Zap className="h-3 w-3" />
                      <span>先用免费云端</span>
                    </button>
                  </div>
                </div>
              )}

              {/* Contextual Row 3C: Compact 5-Engine Local ASR Selector + Active Detail Card */}
              {showLocalModelPicker && (
                <div className="rounded-lg bg-slate-950/75 border border-white/10 p-2 space-y-2">
                  <div className="flex items-center justify-between gap-2 px-0.5">
                    <span className="text-[10px] font-medium text-slate-200">
                      本地离线模型与量化精度
                    </span>
                    <span className="text-[9px] text-slate-400">
                      ONNX 主引擎 · 5 模型按需下载
                    </span>
                  </div>

                  {/* 5-Engine Compact Tab Strip */}
                  <div className="grid grid-cols-5 gap-1">
                    {LOCAL_ASR_MODEL_CATALOG.map((m) => {
                      const selected = subtitleLocalModel === m.id;
                      const ready =
                        m.id === 'sensevoice' || m.id === 'streaming_sensevoice'
                          ? subtitleModelState.downloaded
                          : m.id === 'sensevoice_anime_ja'
                            ? anyAnimeReady
                            : m.id === 'openasr'
                              ? anyOpenAsrReady
                              : subtitleModelState.tinyAsrAvailable && subtitleModelState.tinyAsrDownloaded;
                      return (
                        <button
                          key={m.id}
                          type="button"
                          onClick={() => setSubtitleLocalModel(m.id)}
                          className={`relative rounded-md px-1 py-1.5 text-center border transition-colors ${
                            selected
                              ? 'bg-emerald-500/20 border-emerald-400/55 text-emerald-100 shadow-sm'
                              : 'bg-slate-900/70 border-white/10 text-slate-300 hover:bg-white/5'
                          }`}
                        >
                          <div className="flex items-center justify-center gap-1 text-[9.5px] font-medium leading-tight truncate">
                            <span
                              className={`h-1.5 w-1.5 rounded-full shrink-0 ${
                                ready
                                  ? 'bg-emerald-400'
                                  : selected
                                    ? 'bg-amber-300'
                                    : 'bg-slate-600'
                              }`}
                            />
                            <span className="truncate">{m.shortName}</span>
                          </div>
                        </button>
                      );
                    })}
                  </div>

                  {/* Active Model Detail Card */}
                  <div className="rounded-md bg-slate-900/75 border border-white/10 p-2 space-y-1.5">
                    <div className="flex items-center justify-between gap-1.5">
                      <span className="text-[10.5px] font-medium text-slate-100 truncate">
                        {activeModelSpec.name}
                      </span>
                      <span className="text-[8.5px] text-emerald-300/90 bg-emerald-500/10 border border-emerald-400/20 rounded px-1.5 py-0.5 shrink-0">
                        {activeModelSpec.runtime} · {activeModelSpec.badge}
                      </span>
                    </div>
                    <div className="text-[8.5px] leading-snug text-slate-400">
                      {activeModelSpec.summary}
                    </div>

                    {/* SenseVoice Official / Anime-JA / Streaming: INT8 vs FP32 precision selector */}
                    {(subtitleLocalModel === 'sensevoice' ||
                      subtitleLocalModel === 'sensevoice_anime_ja' ||
                      subtitleLocalModel === 'streaming_sensevoice') && (
                      <>
                        <div className="grid grid-cols-2 gap-1">
                          {([
                            { id: 'int8' as const, label: 'INT8 推荐', sub: '228MB · 快且省电' },
                            { id: 'fp32' as const, label: 'FP32 高精', sub: '894MB · 高内存占用' },
                          ]).map((opt) => {
                            const active = senseVoicePrecision === opt.id;
                            const ready =
                              subtitleLocalModel === 'sensevoice_anime_ja'
                                ? opt.id === 'fp32'
                                  ? subtitleModelState.animeFp32Downloaded
                                  : subtitleModelState.animeInt8Downloaded
                                : opt.id === 'fp32'
                                  ? subtitleModelState.fp32Downloaded
                                  : subtitleModelState.int8Downloaded;
                            return (
                              <button
                                key={opt.id}
                                type="button"
                                onClick={() => setSenseVoicePrecision(opt.id)}
                                className={`rounded px-1.5 py-1 text-left border transition-colors ${
                                  active
                                    ? 'bg-emerald-500/20 border-emerald-400/50 text-emerald-100'
                                    : 'bg-slate-950/60 border-white/10 text-slate-300 hover:bg-white/5'
                                }`}
                              >
                                <div className="flex items-center justify-between gap-1 text-[9.5px] font-medium">
                                  <span>{opt.label}</span>
                                  {ready && <Check className="h-2.5 w-2.5 text-emerald-400" />}
                                </div>
                                <div className="text-[8.5px] text-slate-400 leading-tight">
                                  {opt.sub}
                                </div>
                              </button>
                            );
                          })}
                        </div>

                        {/* Streaming SenseVoice sliding-window & overlap controls */}
                        {subtitleLocalModel === 'streaming_sensevoice' && (
                          <div className="grid grid-cols-2 gap-1.5 pt-0.5">
                            <div className="space-y-1">
                              <div className="text-[8.5px] text-slate-400">流式滑窗步长</div>
                              <div className="grid grid-cols-3 gap-1">
                                {STREAMING_CHUNK_OPTIONS.map((ms) => (
                                  <button
                                    key={ms}
                                    type="button"
                                    onClick={() => setStreamingChunkMs(ms)}
                                    className={`rounded py-0.5 text-[9px] font-medium border transition-colors ${
                                      streamingChunkMs === ms
                                        ? 'bg-sky-500/25 border-sky-400/50 text-sky-100'
                                        : 'bg-slate-950/60 border-white/10 text-slate-300 hover:bg-white/5'
                                    }`}
                                  >
                                    {(ms / 1000).toFixed(1)}s
                                  </button>
                                ))}
                              </div>
                            </div>
                            <div className="space-y-1">
                              <div className="text-[8.5px] text-slate-400">左上下文重叠</div>
                              <div className="grid grid-cols-3 gap-1">
                                {STREAMING_OVERLAP_OPTIONS.map((ms) => (
                                  <button
                                    key={ms}
                                    type="button"
                                    onClick={() => setStreamingOverlapMs(ms)}
                                    className={`rounded py-0.5 text-[9px] font-medium border transition-colors ${
                                      streamingOverlapMs === ms
                                        ? 'bg-sky-500/25 border-sky-400/50 text-sky-100'
                                        : 'bg-slate-950/60 border-white/10 text-slate-300 hover:bg-white/5'
                                    }`}
                                  >
                                    {ms}ms
                                  </button>
                                ))}
                              </div>
                            </div>
                          </div>
                        )}

                        {/* Anime-JA optional custom ONNX URL + inline export/error guidance */}
                        {subtitleLocalModel === 'sensevoice_anime_ja' && (
                          <div className="space-y-1 pt-0.5">
                            <input
                              type="url"
                              value={animeCustomUrl}
                              onChange={(e) => {
                                setAnimeCustomUrl(e.target.value);
                                setAnimeActionNotice(null);
                              }}
                              placeholder="可选：自定义 Anime-JA ONNX 直链（留空则自动从仓库 Releases 拉取）"
                              className="w-full rounded bg-slate-950/80 border border-white/10 px-2 py-1 text-[9px] text-slate-200 placeholder:text-slate-500 focus:outline-none focus:border-emerald-400/50"
                            />
                            {animeActionNotice ? (
                              <div
                                className={`rounded border px-2 py-1 text-[8.5px] leading-snug space-y-1 ${
                                  animeActionNotice.tone === 'ok'
                                    ? 'bg-emerald-950/60 border-emerald-500/30 text-emerald-200'
                                    : animeActionNotice.tone === 'info'
                                      ? 'bg-sky-950/60 border-sky-500/30 text-sky-200'
                                      : 'bg-amber-950/60 border-amber-500/30 text-amber-200'
                                }`}
                              >
                                <div>{animeActionNotice.text}</div>
                                {animeActionNotice.actionUrl && (
                                  <button
                                    type="button"
                                    onClick={() => {
                                      const url = animeActionNotice.actionUrl!;
                                      void openNativeBrowser({ url }).then((res) => {
                                        if (!res) window.location.assign(url);
                                      });
                                    }}
                                    className="inline-flex items-center gap-1 rounded bg-white/10 hover:bg-white/20 px-1.5 py-0.5 text-[8.5px] font-medium text-white transition-colors"
                                  >
                                    <ExternalLink className="h-2.5 w-2.5" />
                                    <span>打开 GitHub Actions 运行导出</span>
                                  </button>
                                )}
                              </div>
                            ) : !subtitleModelState.downloading &&
                              subtitleModelState.downloadingVariant === 'anime_ja' &&
                              /(失败|HTTP|未绑定|取消)/.test(subtitleModelState.status || '') ? (
                              <div className="rounded border bg-amber-950/60 border-amber-500/30 px-2 py-1 text-[8.5px] leading-snug text-amber-200">
                                {subtitleModelState.status}
                              </div>
                            ) : (
                              <div className="text-[8px] text-slate-400 leading-snug">
                                提示：点击下载将自动检测仓库 Releases，未导出时可一键触发 GitHub 云端导出 ONNX 并自动下载；未就绪前自动回退原版 + 抗 BGM 策略。
                              </div>
                            )}
                          </div>
                        )}

                        {senseVoicePrecision === 'fp32' && (
                          <div className="text-[8.5px] leading-snug text-amber-300/90">
                            {subtitleModelState.lowRamForFp32
                              ? '当前可用内存偏紧，894MB 易拖慢视频，建议切回 INT8（准确率几乎一致）'
                              : '已启用 XNNPACK 自动探测与大块批处理，自动放宽预读以保音画同步'}
                          </div>
                        )}

                        {(() => {
                          const isAnimeTab = subtitleLocalModel === 'sensevoice_anime_ja';
                          const ready = isAnimeTab ? activeAnimeDownloaded : activeSvDownloaded;
                          const mb = isAnimeTab
                            ? senseVoicePrecision === 'fp32'
                              ? animeFp32Mb
                              : animeInt8Mb
                            : senseVoicePrecision === 'fp32'
                              ? svFp32Mb
                              : svInt8Mb;
                          const delKey = isAnimeTab ? activeAnimeDeleteKey : activeSvDeleteKey;
                          const dlModel: SubtitleLocalModel = isAnimeTab
                            ? 'sensevoice_anime_ja'
                            : 'sensevoice';
                          return (
                            <div className="flex items-center justify-between gap-1.5 pt-0.5 text-[9.5px]">
                              <span className="text-slate-400 truncate tabular-nums">
                                {ready
                                  ? `已就绪 · ${mb}MB${
                                      subtitleModelState.activeProvider &&
                                      subtitleModelState.activeThreads > 0
                                        ? ` · ${subtitleModelState.activeProvider.toUpperCase()}×${subtitleModelState.activeThreads}`
                                        : ''
                                    }${subtitleModelState.lastInferMs > 0 ? ` · ${subtitleModelState.lastInferMs}ms` : ''}`
                                  : subtitleLocalModel === 'streaming_sensevoice'
                                    ? '复用原版模型（尚未下载）'
                                    : '未下载'}
                              </span>
                              {ready ? (
                                <button
                                  type="button"
                                  onClick={() =>
                                    void handleSubtitleModelAction('delete', dlModel, senseVoicePrecision)
                                  }
                                  className={`inline-flex items-center gap-0.5 rounded px-1.5 py-0.5 transition-colors shrink-0 ${
                                    confirmDeleteTarget === delKey
                                      ? 'bg-rose-500/25 text-rose-200 ring-1 ring-rose-400/40'
                                      : 'text-slate-400 hover:text-rose-200 hover:bg-white/5'
                                  }`}
                                >
                                  <Trash2 className="h-2.5 w-2.5" />
                                  <span>{confirmDeleteTarget === delKey ? '确认删' : '清理'}</span>
                                </button>
                              ) : (
                                !subtitleModelState.downloading &&
                                subtitleModelState.sherpaAvailable && (
                                  <button
                                    type="button"
                                    disabled={isAnimeTab && animeExporting}
                                    onClick={() =>
                                      void handleSubtitleModelAction('download', dlModel, senseVoicePrecision)
                                    }
                                    className="inline-flex items-center gap-0.5 rounded bg-emerald-500/20 hover:bg-emerald-500/30 border border-emerald-400/35 px-1.5 py-0.5 text-emerald-200 transition-colors shrink-0 disabled:opacity-50"
                                  >
                                    {isAnimeTab && animeExporting ? (
                                      <Loader2 className="h-2.5 w-2.5 animate-spin" />
                                    ) : (
                                      <Download className="h-2.5 w-2.5" />
                                    )}
                                    <span>
                                      {isAnimeTab && animeExporting
                                        ? '云端导出中'
                                        : `下载 ${senseVoicePrecision.toUpperCase()}`}
                                    </span>
                                  </button>
                                )
                              )}
                            </div>
                          );
                        })()}
                      </>
                    )}

                    {/* OpenASR (.oasr): Q4_K / Q8_0 / FP16 selector */}
                    {subtitleLocalModel === 'openasr' && (
                      <>
                        <div className="grid grid-cols-3 gap-1">
                          {OPENASR_QUANT_OPTIONS.map((opt) => {
                            const active = openAsrQuant === opt.id;
                            const ready =
                              opt.id === 'fp16'
                                ? subtitleModelState.openAsrFp16Downloaded
                                : opt.id === 'q8_0'
                                  ? subtitleModelState.openAsrQ80Downloaded
                                  : subtitleModelState.openAsrQ4kDownloaded;
                            return (
                              <button
                                key={opt.id}
                                type="button"
                                onClick={() => setOpenAsrQuant(opt.id)}
                                className={`rounded px-1.5 py-1 text-left border transition-colors ${
                                  active
                                    ? 'bg-amber-500/20 border-amber-400/50 text-amber-100'
                                    : 'bg-slate-950/60 border-white/10 text-slate-300 hover:bg-white/5'
                                }`}
                              >
                                <div className="flex items-center justify-between gap-1 text-[9.5px] font-medium">
                                  <span>{opt.label}</span>
                                  {ready && <Check className="h-2.5 w-2.5 text-emerald-400" />}
                                </div>
                                <div className="text-[8px] text-slate-400 leading-tight">
                                  {opt.sub}
                                </div>
                              </button>
                            );
                          })}
                        </div>
                        {subtitleModelState.openAsrAvailable ? (
                          <div className="flex items-center gap-1.5 rounded bg-emerald-950/55 border border-emerald-500/25 px-2 py-1 text-[8.5px] leading-snug text-emerald-200">
                            <span className="h-1.5 w-1.5 rounded-full bg-emerald-400 shrink-0" />
                            <span>已内置 OpenASR arm64 原生推理库，下载任意量化包即可离线直连推理。</span>
                          </div>
                        ) : (
                          <div className="space-y-1 rounded bg-amber-950/55 border border-amber-500/25 px-2 py-1 text-[8.5px] leading-snug text-amber-200/95">
                            <div>
                              当前设备/APK 未内置 OpenASR arm64 原生库，启用时将自动回退 SenseVoice ONNX。
                            </div>
                            {subtitleModelState.openAsrLoadError && (
                              <div className="font-mono text-[8px] text-amber-200/80 break-all">
                                诊断: {subtitleModelState.openAsrLoadError}
                              </div>
                            )}
                          </div>
                        )}
                        {!subtitleModelState.openAsrDownloading &&
                          /(失败|HTTP|异常|取消)/.test(subtitleModelState.openAsrStatus || '') && (
                            <div className="rounded border bg-amber-950/60 border-amber-500/30 px-2 py-1 text-[8.5px] leading-snug text-amber-200">
                              {subtitleModelState.openAsrStatus}
                            </div>
                          )}
                        <div className="flex items-center justify-between gap-1.5 pt-0.5 text-[9.5px]">
                          <span className="text-slate-400 truncate tabular-nums">
                            {openAsrActiveDownloaded
                              ? `${subtitleModelState.openAsrAvailable ? '已就绪' : '已缓存'} · ${openAsrActiveMb}MB${
                                  subtitleModelState.openAsrArch && subtitleModelState.openAsrThreads > 0
                                    ? ` · ${subtitleModelState.openAsrArch}×${subtitleModelState.openAsrThreads}`
                                    : ''
                                }${subtitleModelState.openAsrLastInferMs > 0 ? ` · ${subtitleModelState.openAsrLastInferMs}ms` : ''}`
                              : '未下载'}
                          </span>
                          {openAsrActiveDownloaded ? (
                            <button
                              type="button"
                              onClick={() =>
                                void handleSubtitleModelAction('delete', 'openasr', senseVoicePrecision, openAsrQuant)
                              }
                              className={`inline-flex items-center gap-0.5 rounded px-1.5 py-0.5 transition-colors shrink-0 ${
                                confirmDeleteTarget === activeOpenAsrDeleteKey
                                  ? 'bg-rose-500/25 text-rose-200 ring-1 ring-rose-400/40'
                                  : 'text-slate-400 hover:text-rose-200 hover:bg-white/5'
                              }`}
                            >
                              <Trash2 className="h-2.5 w-2.5" />
                              <span>{confirmDeleteTarget === activeOpenAsrDeleteKey ? '确认删' : '清理'}</span>
                            </button>
                          ) : (
                            !subtitleModelState.openAsrDownloading && (
                              <button
                                type="button"
                                onClick={() =>
                                  void handleSubtitleModelAction('download', 'openasr', senseVoicePrecision, openAsrQuant)
                                }
                                className="inline-flex items-center gap-0.5 rounded bg-amber-500/20 hover:bg-amber-500/30 border border-amber-400/35 px-1.5 py-0.5 text-amber-200 transition-colors shrink-0"
                              >
                                <Download className="h-2.5 w-2.5" />
                                <span>下载 {openAsrQuant.toUpperCase()}</span>
                              </button>
                            )
                          )}
                        </div>
                      </>
                    )}

                    {/* TinyASR INT4: fast / balanced / accurate decode mode */}
                    {subtitleLocalModel === 'tinyasr' && (
                      <>
                        <div className="grid grid-cols-3 gap-1">
                          {([
                            { id: 'fast' as const, label: '极速', sub: '贪心' },
                            { id: 'balanced' as const, label: '均衡', sub: 'B2' },
                            { id: 'accurate' as const, label: '高精度', sub: 'B4' },
                          ]).map((opt) => {
                            const active = tinyAsrDecodeMode === opt.id;
                            return (
                              <button
                                key={opt.id}
                                type="button"
                                onClick={() => setTinyAsrDecodeMode(opt.id)}
                                className={`rounded px-1 py-1 text-center border transition-colors ${
                                  active
                                    ? 'bg-violet-500/25 border-violet-400/50 text-violet-100'
                                    : 'bg-slate-950/60 border-white/10 text-slate-300 hover:bg-white/5'
                                }`}
                              >
                                <div className="text-[9.5px] font-medium leading-tight">
                                  {opt.label}
                                </div>
                                <div className="text-[8px] text-slate-400 leading-tight">
                                  {opt.sub}
                                </div>
                              </button>
                            );
                          })}
                        </div>
                        <div className="text-[8.5px] leading-snug text-slate-400">
                          {subtitleModelState.tinyAsrAvailable
                            ? '已内置 Rust 原生推理库（约 45MB 内存），切换极速/均衡/高精度即时生效'
                            : '旧版 APK 未内置原生推理库，更新新版 APK 后可用（当前自动回退 SenseVoice）'}
                        </div>
                        <div className="flex items-center justify-between gap-1.5 pt-0.5 text-[9.5px]">
                          <span className="text-slate-400 truncate tabular-nums">
                            {subtitleModelState.tinyAsrDownloaded
                              ? `${subtitleModelState.tinyAsrAvailable ? '已就绪' : '已缓存'} · ${tinyMb}MB${
                                  subtitleModelState.tinyAsrArch &&
                                  subtitleModelState.tinyAsrThreads > 0
                                    ? ` · ${subtitleModelState.tinyAsrArch}×${subtitleModelState.tinyAsrThreads}`
                                    : ''
                                }${
                                  subtitleModelState.tinyAsrLastInferMs > 0
                                    ? ` · ${subtitleModelState.tinyAsrLastInferMs}ms`
                                    : ''
                                }`
                              : '未下载'}
                          </span>
                          {subtitleModelState.tinyAsrDownloaded ? (
                            <button
                              type="button"
                              onClick={() => void handleSubtitleModelAction('delete', 'tinyasr')}
                              className={`inline-flex items-center gap-0.5 rounded px-1.5 py-0.5 transition-colors shrink-0 ${
                                confirmDeleteTarget === 'tinyasr'
                                  ? 'bg-rose-500/25 text-rose-200 ring-1 ring-rose-400/40'
                                  : 'text-slate-400 hover:text-rose-200 hover:bg-white/5'
                              }`}
                            >
                              <Trash2 className="h-2.5 w-2.5" />
                              <span>{confirmDeleteTarget === 'tinyasr' ? '确认删' : '清理'}</span>
                            </button>
                          ) : (
                            !subtitleModelState.tinyAsrDownloading && (
                              <button
                                type="button"
                                onClick={() => void handleSubtitleModelAction('download', 'tinyasr')}
                                className="inline-flex items-center gap-0.5 rounded bg-violet-500/20 hover:bg-violet-500/30 border border-violet-400/35 px-1.5 py-0.5 text-violet-200 transition-colors shrink-0"
                              >
                                <Download className="h-2.5 w-2.5" />
                                <span>下载 INT4</span>
                              </button>
                            )
                          )}
                        </div>
                      </>
                    )}
                  </div>

                  {/* Collapsible Row 3C-2: Adaptive Audio-Video Sync & Peripheral ASR Tuning */}
                  <div className="rounded-md bg-slate-900/55 border border-white/10 overflow-hidden">
                    <button
                      type="button"
                      onClick={() => setShowAdvancedAsrTuning((v) => !v)}
                      className="w-full flex items-center justify-between gap-2 px-2 py-1.5 text-left hover:bg-white/5 transition-colors"
                    >
                      <div className="flex items-center gap-1.5 min-w-0">
                        <Settings2 className="h-3 w-3 text-sky-300 shrink-0" />
                        <span className="text-[10px] font-medium text-slate-200 shrink-0">
                          音画同步与识别参数
                        </span>
                        <SolidSyncTelemetryHost
                          store={solidTelemetryStoreRef.current}
                          className="text-[8.5px] text-slate-400 truncate tabular-nums"
                        />
                      </div>
                      <ChevronDown
                        className={`h-3 w-3 text-slate-400 shrink-0 transition-transform ${
                          showAdvancedAsrTuning ? 'rotate-180' : ''
                        }`}
                      />
                    </button>

                    {showAdvancedAsrTuning && (
                      <div className="px-2 pb-2 pt-1.5 border-t border-white/10 space-y-2">
                        {/* Per-model Audio-Video Sync Strategy */}
                        <div className="space-y-1">
                          <div className="flex items-center justify-between text-[9px]">
                            <span className="text-slate-300 font-medium">音画同步策略</span>
                            <span className="text-slate-400 tabular-nums">
                              目标预读 {(activeSyncProfile.baseLeadMs / 1000).toFixed(1)}s · 分片 {(activeSyncProfile.softSplitMs / 1000).toFixed(1)}s
                            </span>
                          </div>
                          <div className="grid grid-cols-4 gap-1">
                            {ASR_SYNC_STRATEGY_OPTIONS.map((opt) => (
                              <button
                                key={opt.id}
                                type="button"
                                onClick={() => setSyncStrategy(opt.id)}
                                title={opt.hint}
                                className={`rounded py-1 px-1 text-[9px] font-medium border transition-colors ${
                                  syncStrategy === opt.id
                                    ? 'bg-sky-500/25 border-sky-400/50 text-sky-100'
                                    : 'bg-slate-950/60 border-white/10 text-slate-300 hover:bg-white/5'
                                }`}
                              >
                                {opt.label}
                              </button>
                            ))}
                          </div>
                        </div>

                        {/* Live Lip-Sync Offset Slider (-2000ms .. +2000ms) */}
                        <div className="space-y-1">
                          <div className="flex items-center justify-between text-[9px]">
                            <span className="text-slate-300 font-medium">实时唇音偏移（免重载生效）</span>
                            <span className="font-mono tabular-nums text-sky-300">
                              {formatSyncOffsetLabel(syncOffsetMs)}
                            </span>
                          </div>
                          <div className="flex items-center gap-1.5">
                            <button
                              type="button"
                              onClick={() => setSyncOffsetMs((v) => Math.max(-2000, v - 200))}
                              className="rounded bg-slate-950/80 border border-white/10 px-1.5 py-0.5 text-[9px] text-slate-200 hover:bg-white/10 shrink-0"
                            >
                              -0.2s
                            </button>
                            <input
                              type="range"
                              min={-2000}
                              max={2000}
                              step={100}
                              value={syncOffsetMs}
                              onChange={(e) => setSyncOffsetMs(Number(e.target.value))}
                              className="flex-1 h-1.5 accent-sky-400 cursor-pointer"
                            />
                            <button
                              type="button"
                              onClick={() => setSyncOffsetMs((v) => Math.min(2000, v + 200))}
                              className="rounded bg-slate-950/80 border border-white/10 px-1.5 py-0.5 text-[9px] text-slate-200 hover:bg-white/10 shrink-0"
                            >
                              +0.2s
                            </button>
                            {syncOffsetMs !== 0 && (
                              <button
                                type="button"
                                onClick={() => setSyncOffsetMs(0)}
                                className="rounded bg-white/5 px-1.5 py-0.5 text-[8.5px] text-slate-300 hover:text-white shrink-0"
                              >
                                归零
                              </button>
                            )}
                          </div>
                        </div>

                        {/* Language & VAD Anti-BGM Row */}
                        <div className="grid grid-cols-1 sm:grid-cols-2 gap-1.5">
                          <div className="space-y-1">
                            <div className="text-[9px] text-slate-300 font-medium">识别语种</div>
                            <div className="grid grid-cols-6 gap-1">
                              {ASR_LANGUAGE_OPTIONS.map((opt) => (
                                <button
                                  key={opt.id}
                                  type="button"
                                  onClick={() => setAsrLanguage(opt.id)}
                                  className={`rounded py-0.5 text-[8.5px] font-medium border transition-colors ${
                                    asrLanguage === opt.id
                                      ? 'bg-emerald-500/25 border-emerald-400/50 text-emerald-100'
                                      : 'bg-slate-950/60 border-white/10 text-slate-300 hover:bg-white/5'
                                  }`}
                                >
                                  {opt.label}
                                </button>
                              ))}
                            </div>
                          </div>
                          <div className="space-y-1">
                            <div className="text-[9px] text-slate-300 font-medium">VAD 抗背景乐</div>
                            <div className="grid grid-cols-3 gap-1">
                              {ASR_VAD_OPTIONS.map((opt) => (
                                <button
                                  key={opt.id}
                                  type="button"
                                  title={opt.hint}
                                  onClick={() => setVadMode(opt.id)}
                                  className={`rounded py-0.5 text-[8.5px] font-medium border transition-colors ${
                                    vadMode === opt.id
                                      ? 'bg-emerald-500/25 border-emerald-400/50 text-emerald-100'
                                      : 'bg-slate-950/60 border-white/10 text-slate-300 hover:bg-white/5'
                                  }`}
                                >
                                  {opt.label}
                                </button>
                              ))}
                            </div>
                          </div>
                        </div>

                        {/* CPU Threads & ITN Punctuation Row */}
                        <div className="flex flex-wrap items-center justify-between gap-2 pt-0.5">
                          <div className="flex items-center gap-1">
                            <span className="text-[9px] text-slate-400">推理线程</span>
                            {[0, 2, 3, 4].map((th) => (
                              <button
                                key={th}
                                type="button"
                                onClick={() => setAsrThreads(th)}
                                className={`rounded px-1.5 py-0.5 text-[8.5px] font-medium border transition-colors ${
                                  asrThreads === th
                                    ? 'bg-sky-500/25 border-sky-400/50 text-sky-100'
                                    : 'bg-slate-950/60 border-white/10 text-slate-300 hover:bg-white/5'
                                }`}
                              >
                                {th === 0 ? '自动' : `${th}核`}
                              </button>
                            ))}
                          </div>
                          <button
                            type="button"
                            onClick={() => setAsrUseItn((v) => !v)}
                            className={`inline-flex items-center gap-1 rounded px-2 py-0.5 text-[8.5px] font-medium border transition-colors ${
                              asrUseItn
                                ? 'bg-emerald-500/20 border-emerald-400/45 text-emerald-200'
                                : 'bg-slate-950/60 border-white/10 text-slate-400 hover:text-slate-200'
                            }`}
                          >
                            <span>ITN 标点：{asrUseItn ? '保留' : '清爽无标点'}</span>
                          </button>
                        </div>

                        {(subtitleMeasuredAsrMs > 0 || subtitleMeasuredTranslateMs > 0) && (
                          <div className="text-[8.5px] text-slate-400 flex flex-wrap items-center gap-2 border-t border-white/5 pt-1">
                            <span>实测 ASR {subtitleMeasuredAsrMs}ms</span>
                            {subtitleMeasuredTranslateMs > 0 && (
                              <span>· 翻译 {subtitleMeasuredTranslateMs}ms</span>
                            )}
                            {subtitleMeasuredRtf > 0 && (
                              <span>· RTF {subtitleMeasuredRtf.toFixed(2)}</span>
                            )}
                            <span>· 伺服预读 {(subtitleSyncLeadMs / 1000).toFixed(1)}s</span>
                          </div>
                        )}
                      </div>
                    )}
                  </div>
                </div>
              )}

              {/* Contextual Row 3D: Custom backend selected on APK without URL configured */}
              {showCloudMissingNotice && (
                <div className="flex flex-wrap items-center justify-between gap-2 rounded-md bg-amber-950/60 border border-amber-500/25 px-2.5 py-1.5 text-[10px] text-amber-200">
                  <span className="truncate flex-1 min-w-0">
                    当前选择了「自建后端」但未填地址，可一键切换免费公益云端直接用
                  </span>
                  <div className="flex items-center gap-1.5 shrink-0">
                    <button
                      type="button"
                      onClick={handleOneTapFreeCloud}
                      className="inline-flex items-center gap-1 rounded bg-sky-500/25 hover:bg-sky-500/35 border border-sky-400/40 px-2 py-0.5 text-[10px] font-medium text-sky-100 transition-colors"
                    >
                      <Zap className="h-2.5 w-2.5" />
                      <span>一键用免费云端</span>
                    </button>
                    <button
                      type="button"
                      onClick={() => {
                        setCloudBackendInput(getApiBaseUrl());
                        setShowCloudSettings(true);
                      }}
                      className="rounded bg-amber-500/20 hover:bg-amber-500/30 border border-amber-400/30 px-2 py-0.5 text-[10px] font-medium text-amber-100 transition-colors"
                    >
                      填后端地址
                    </button>
                  </div>
                </div>
              )}

              {showSubtitleHistory && (
                <div className="rounded-lg bg-slate-950/90 border border-white/10 p-2 space-y-1.5">
                  <div className="flex items-center justify-between gap-2 text-[10px] text-slate-400">
                    <span>最近识别双语台词（最多保留 30 条）</span>
                    <div className="flex items-center gap-1.5">
                      {subtitleHistory.length > 0 && (
                        <>
                          <button
                            type="button"
                            onClick={() => void handleCopySubtitleHistory()}
                            className="inline-flex items-center gap-1 rounded px-1.5 py-0.5 bg-white/5 hover:bg-white/10 text-slate-200 transition-colors"
                          >
                            {copiedTranscript ? (
                              <Check className="h-2.5 w-2.5 text-emerald-400" />
                            ) : (
                              <Copy className="h-2.5 w-2.5" />
                            )}
                            <span>{copiedTranscript ? '已复制' : '复制'}</span>
                          </button>
                          <button
                            type="button"
                            onClick={() => setSubtitleHistory([])}
                            className="rounded px-1.5 py-0.5 bg-white/5 hover:bg-rose-500/20 text-slate-400 hover:text-rose-200 transition-colors"
                          >
                            清空
                          </button>
                        </>
                      )}
                    </div>
                  </div>
                  {subtitleHistory.length === 0 ? (
                    <div className="text-[11px] text-slate-500 py-1 text-center">
                      等待日语人声出现后自动记录...
                    </div>
                  ) : (
                    <div className="max-h-28 overflow-y-auto space-y-1.5 pr-1">
                      {subtitleHistory.slice(-15).map((item) => (
                        <div key={item.id} className="text-[11px] leading-snug border-b border-white/5 pb-1 last:border-b-0 last:pb-0">
                          {item.zh && <div className="text-slate-100 font-medium">{item.zh}</div>}
                          {item.ja && <div className="text-slate-400 text-[10px]">{item.ja}</div>}
                        </div>
                      ))}
                    </div>
                  )}
                </div>
              )}
              </div>
            </div>,
            document.body
          );
        })()}
    </>
  );
});
