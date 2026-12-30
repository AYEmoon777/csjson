import { clearAdblockWarmed, markAdblockWarmed } from './adblockBypass.ts';
import type { BrowserSniffResult } from './playbackVerifier.ts';
import {
  mergeDiscoveredExternalPlayers,
  PRESET_EXTERNAL_PLAYERS,
  SYSTEM_PLAYER_CHOOSER_PKG,
  type ExternalPlayerApp,
} from './externalPlayer.ts';
import {
  buildProxyRequestHeaders,
  shouldUseProxyForRequest,
  type ProxyTestResult,
  type Socks5ProxyConfig,
} from './proxyConfig.ts';
import { apiUrl } from './api.ts';
import type {
  AsrLanguage,
  AsrSyncStrategy,
  AsrVadMode,
  OpenAsrQuant,
  SenseVoicePrecision,
  SubtitleLocalModel,
  TinyAsrDecodeMode,
} from './asrModels.ts';

export interface CapturedBrowserStream {
  url: string;
  referer?: string;
  origin?: string;
  streamType: 'hls' | 'mp4' | 'dash';
  probeStatus?: 'verified_real' | 'tiny_ad_clip' | 'short_clip' | 'unknown' | 'pending';
  adSuspect?: boolean;
  contentLengthBytes?: number;
  durationSec?: number;
}

export interface NativePageHtmlResult {
  ok: boolean;
  url: string;
  status: number;
  html: string;
  cookies?: string;
  userAgent?: string;
  interactiveChallenge?: boolean;
  error?: string;
}

export interface NativeBrowserResult {
  url: string;
  title?: string;
  html: string;
  action: 'extract' | 'fill' | 'copy' | 'challenge_solved' | 'verify_done';
  cookies?: string;
  userAgent?: string;
  capturedStreams?: CapturedBrowserStream[];
}

export interface NativeChallengeSolveResult {
  solved: boolean;
  url?: string;
  cookies?: string;
  userAgent?: string;
  mode?: 'silent' | 'interactive' | 'cancelled';
  reason?: string;
}

export interface EphemeralHostSession {
  cookies: string;
  userAgent: string;
  solvedAt: number;
  expiresAt?: number;
  isExactExpiry?: boolean;
}

export interface HostSessionStatus {
  hasSession: boolean;
  hasCfClearance: boolean;
  solvedAt?: number;
  expiresAt?: number;
  isExactExpiry: boolean;
  elapsedMs: number;
  remainingMs: number;
  expired: boolean;
}

export interface SavedPlayerGesture {
  domain: string;
  kind: 'iframe' | 'selector' | 'doc' | 'viewport' | string;
  nx: number;
  ny: number;
  relX?: number;
  relY?: number;
  iframeIdx?: number;
  srcHost?: string;
  selector?: string;
  pathSelector?: string;
  docX?: number;
  docY?: number;
  docW?: number;
  docH?: number;
  updatedAt: number;
}

interface NativeBrowserPluginInterface {
  open(options: {
    url: string;
    ua?: 'mobile' | 'desktop';
    forceFresh?: boolean;
    autoCloseOnPass?: boolean;
    autoCaptureHtml?: boolean;
    verifyOnly?: boolean;
    autoCloseOnStream?: boolean;
    useProxy?: boolean;
  }): Promise<NativeBrowserResult | null>;
  solveChallenge?: (options: {
    url: string;
    ua?: 'mobile' | 'desktop';
    timeoutMs?: number;
    useExactUrl?: boolean;
    forceFresh?: boolean;
    silentOnly?: boolean;
    minDwellMs?: number;
    useProxy?: boolean;
  }) => Promise<NativeChallengeSolveResult | null>;
  clearHostCookies?: (options: { url: string }) => Promise<void>;
  listPlayerGestures?: () => Promise<{
    available?: boolean;
    items?: SavedPlayerGesture[];
  } | null>;
  clearPlayerGesture?: (options: {
    url?: string;
    domain?: string;
    clearAll?: boolean;
  }) => Promise<{
    cleared?: boolean;
    removedCount?: number;
    domain?: string;
  } | null>;
  fetchPageHtml?: (options: {
    url: string;
    ua?: 'mobile' | 'desktop';
    cookie?: string;
    referer?: string;
    timeoutMs?: number;
    useProxy?: boolean;
  }) => Promise<NativePageHtmlResult | null>;
  sniffPlayback?: (options: {
    url: string;
    ua?: 'mobile' | 'desktop';
    cookie?: string;
    referer?: string;
    timeoutMs?: number;
    useProxy?: boolean;
  }) => Promise<{
    used?: boolean;
    available?: boolean;
    challengeDetected?: boolean;
    error?: string;
    cookies?: string;
    userAgent?: string;
    capturedApis?: Array<{ url: string; method: string; keys: string[] }>;
    streams?: Array<{
      streamUrl: string;
      streamType: 'hls' | 'mp4' | 'dash';
      embedUrl?: string;
      referer?: string;
      origin?: string;
      userAgent?: string;
      serverLabel?: string;
      contentLengthBytes?: number;
      durationSec?: number;
      adSuspect?: boolean;
      probeStatus?: 'verified_real' | 'tiny_ad_clip' | 'short_clip' | 'unknown' | 'pending';
    }>;
    embeds?: string[];
    logs?: string[];
  } | null>;
  listExternalPlayers?: () => Promise<{
    players?: Array<{ packageName: string; label: string }>;
  } | null>;
  openExternalPlayer?: (options: {
    url: string;
    packageName?: string;
    title?: string;
    referer?: string;
    origin?: string;
    userAgent?: string;
  }) => Promise<{ launched?: boolean; packageName?: string; usedChooser?: boolean } | null>;
  getAppInfo?: () => Promise<{
    packageName: string;
    versionName: string;
    versionCode: number;
    isNative: boolean;
  } | null>;
  downloadAndInstallApk?: (options: {
    url: string;
    sha256?: string;
  }) => Promise<{
    downloaded?: boolean;
    needsPermission?: boolean;
    installedPromptOpened?: boolean;
    sha256?: string;
    sizeBytes?: number;
    fileName?: string;
    error?: string;
  } | null>;
  installDownloadedApk?: () => Promise<{
    downloaded?: boolean;
    needsPermission?: boolean;
    installedPromptOpened?: boolean;
    fileName?: string;
    error?: string;
  } | null>;
  cleanupUpdateCache?: (options?: { force?: boolean }) => Promise<{
    deletedCount?: number;
    freedBytes?: number;
    skipped?: boolean;
  } | null>;
  isFloatingPipRunning?: () => Promise<{
    running?: boolean;
    ready?: boolean;
    firstFrameRendered?: boolean;
    warmingUp?: boolean;
    allowDockMode?: boolean;
    launchSeq?: number;
    revealed?: boolean;
    mode?: 'docked' | 'overlay';
    playing?: boolean;
    buffering?: boolean;
    canDrawOverlays?: boolean;
    muted?: boolean;
    positionMs?: number;
    durationMs?: number;
    videoWidth?: number;
    videoHeight?: number;
    usingWebViewRelay?: boolean;
    url?: string;
    error?: string;
    androidSdk?: number;
    androidRelease?: string;
    subtitleEnabled?: boolean;
    subtitleMode?: 'bilingual' | 'zh' | 'ja';
    subtitleFontSize?: 'sm' | 'md' | 'lg';
    subtitleEnginePref?: 'auto' | 'local' | 'cloud';
    subtitleCloudProvider?: 'free_cloud' | 'custom_backend';
    subtitleActiveEngine?: 'system_local' | 'sherpa_local' | 'cloud' | 'none';
    subtitleJa?: string;
    subtitleZh?: string;
    subtitleStatus?: string;
    subtitleEngine?: string;
    subtitleSeq?: number;
    subtitleSyncEnabled?: boolean;
    subtitleKaraokeEnabled?: boolean;
    subtitleSyncBuffering?: boolean;
    subtitleSyncLeadMs?: number;
    subtitleMeasuredLatencyMs?: number;
    subtitleMeasuredAsrMs?: number;
    subtitleMeasuredTranslateMs?: number;
    subtitleMeasuredRtf?: number;
    subtitleLocalModel?: SubtitleLocalModel;
    subtitleSyncStrategy?: AsrSyncStrategy;
    subtitleSyncOffsetMs?: number;
    subtitleKaraokeProgress?: number;
    subtitleSherpaAvailable?: boolean;
    subtitleModelDownloaded?: boolean;
    subtitleModelDownloading?: boolean;
    subtitleModelProgress?: number;
    subtitleModelStatus?: string;
    subtitleModelSizeBytes?: number;
  } | null>;
  setFloatingPipSubtitle?: (options: {
    enabled: boolean;
    mode?: 'bilingual' | 'zh' | 'ja';
    fontSize?: 'sm' | 'md' | 'lg';
    enginePref?: 'auto' | 'local' | 'cloud';
    cloudProvider?: 'free_cloud' | 'custom_backend';
    cloudEndpoint?: string;
    syncEnabled?: boolean;
    karaokeEnabled?: boolean;
    localModel?: SubtitleLocalModel;
    senseVoicePrecision?: SenseVoicePrecision;
    tinyAsrDecodeMode?: TinyAsrDecodeMode;
    openAsrQuant?: OpenAsrQuant;
    asrLanguage?: AsrLanguage;
    asrUseItn?: boolean;
    asrThreads?: number;
    vadMode?: AsrVadMode;
    streamingChunkMs?: number;
    streamingOverlapMs?: number;
    syncStrategy?: AsrSyncStrategy;
    syncOffsetMs?: number;
  }) => Promise<{
    ok?: boolean;
    enabled?: boolean;
    mode?: 'bilingual' | 'zh' | 'ja';
    fontSize?: 'sm' | 'md' | 'lg';
    enginePref?: 'auto' | 'local' | 'cloud';
    cloudProvider?: 'free_cloud' | 'custom_backend';
    syncEnabled?: boolean;
    karaokeEnabled?: boolean;
    localModel?: SubtitleLocalModel;
    senseVoicePrecision?: SenseVoicePrecision;
    tinyAsrDecodeMode?: TinyAsrDecodeMode;
    openAsrQuant?: OpenAsrQuant;
    asrLanguage?: AsrLanguage;
    asrUseItn?: boolean;
    asrThreads?: number;
    vadMode?: AsrVadMode;
    streamingChunkMs?: number;
    streamingOverlapMs?: number;
    syncStrategy?: AsrSyncStrategy;
    syncOffsetMs?: number;
  } | null>;
  skipSubtitleSyncWait?: () => Promise<{ ok?: boolean } | null>;
  manageSubtitleModel?: (options: {
    action: 'status' | 'download' | 'cancel' | 'delete';
    model?: SubtitleLocalModel;
    precision?: SenseVoicePrecision;
    quant?: OpenAsrQuant;
    customUrl?: string;
    githubRepo?: string;
  }) => Promise<{
    ok?: boolean;
    androidSdk?: number;
    androidRelease?: string;
    sherpaAvailable?: boolean;
    downloaded?: boolean;
    downloading?: boolean;
    progress?: number;
    status?: string;
    sizeBytes?: number;
    int8Downloaded?: boolean;
    fp32Downloaded?: boolean;
    int8SizeBytes?: number;
    fp32SizeBytes?: number;
    downloadingPrecision?: string;
    downloadingVariant?: string;
    animeInt8Downloaded?: boolean;
    animeFp32Downloaded?: boolean;
    animeInt8SizeBytes?: number;
    animeFp32SizeBytes?: number;
    openAsrAvailable?: boolean;
    openAsrLoadError?: string;
    openAsrDownloaded?: boolean;
    openAsrQ4kDownloaded?: boolean;
    openAsrQ80Downloaded?: boolean;
    openAsrFp16Downloaded?: boolean;
    openAsrQ4kSizeBytes?: number;
    openAsrQ80SizeBytes?: number;
    openAsrFp16SizeBytes?: number;
    openAsrDownloading?: boolean;
    openAsrProgress?: number;
    openAsrStatus?: string;
    openAsrDownloadingQuant?: string;
    openAsrSizeBytes?: number;
    openAsrArch?: string;
    openAsrThreads?: number;
    openAsrLastInferMs?: number;
    openAsrLastAvgRtf?: number;
    tinyAsrAvailable?: boolean;
    tinyAsrDownloaded?: boolean;
    tinyAsrDownloading?: boolean;
    tinyAsrProgress?: number;
    tinyAsrStatus?: string;
    tinyAsrSizeBytes?: number;
    tinyAsrArch?: string;
    tinyAsrThreads?: number;
    tinyAsrLastInferMs?: number;
    tinyAsrLastAvgRtf?: number;
    activeProvider?: string;
    activeThreads?: number;
    lastInferMs?: number;
    lastAvgRtf?: number;
    deviceRamMb?: number;
    lowRamForFp32?: boolean;
  } | null>;
  openNativeAsrControl?: (options?: {
    model?: SubtitleLocalModel;
    precision?: SenseVoicePrecision;
    openAsrQuant?: OpenAsrQuant;
    syncOffsetMs?: number;
    asrLanguage?: AsrLanguage;
    vadMode?: AsrVadMode;
    syncStrategy?: AsrSyncStrategy;
    githubRepo?: string;
    subtitleEnabled?: boolean;
    enginePref?: 'auto' | 'local' | 'cloud';
    subtitleMode?: 'bilingual' | 'zh' | 'ja';
    subtitleFontSize?: 'sm' | 'md' | 'lg';
    karaokeEnabled?: boolean;
  }) => Promise<{
    updated?: boolean;
    model?: SubtitleLocalModel;
    precision?: SenseVoicePrecision;
    openAsrQuant?: OpenAsrQuant;
    syncOffsetMs?: number;
    asrLanguage?: AsrLanguage;
    vadMode?: AsrVadMode;
    syncStrategy?: AsrSyncStrategy;
    subtitleEnabled?: boolean;
    enginePref?: 'auto' | 'local' | 'cloud';
    subtitleMode?: 'bilingual' | 'zh' | 'ja';
    subtitleFontSize?: 'sm' | 'md' | 'lg';
    karaokeEnabled?: boolean;
    openWebPanel?: boolean;
  } | null>;
  syncNativeStoreSnapshot?: (options: {
    workspacesJson?: string;
    activeWorkspaceId?: string;
    watchHistoryJson?: string;
    tagColorsJson?: string;
    siteMemoryJson?: string;
    updateRepo?: string;
    githubClientId?: string;
    githubToken?: string;
    githubRefreshToken?: string;
    githubUserLogin?: string;
    githubUserName?: string;
  }) => Promise<{
    synced?: boolean;
    workspaceCount?: number;
    siteCount?: number;
    historyCount?: number;
    memoryCount?: number;
  } | null>;
  readNativeStoreSnapshot?: () => Promise<{
    ok?: boolean;
    workspacesJson?: string;
    activeWorkspaceId?: string;
    watchHistoryJson?: string;
    tagColorsJson?: string;
    siteMemoryJson?: string;
    updateRepo?: string;
    githubClientId?: string;
    githubToken?: string;
    githubRefreshToken?: string;
    githubUserLogin?: string;
    githubUserName?: string;
  } | null>;
  openNativeMainShell?: () => Promise<{ opened?: boolean } | null>;
  openNativeComposePlayer?: (options: {
    url: string;
    title?: string;
    headersJson?: string;
    startPositionMs?: number;
    isHls?: boolean;
    subtitleEnabled?: boolean;
    subtitleMode?: 'bilingual' | 'zh' | 'ja';
    subtitleFontSize?: 'sm' | 'md' | 'lg';
    karaokeEnabled?: boolean;
    enginePref?: 'auto' | 'local' | 'cloud';
    cloudProvider?: 'free_cloud' | 'custom_backend';
    cloudEndpoint?: string;
    model?: SubtitleLocalModel;
    precision?: SenseVoicePrecision;
    tinyDecodeMode?: TinyAsrDecodeMode;
    openAsrQuant?: OpenAsrQuant;
    asrLanguage?: AsrLanguage;
    vadMode?: AsrVadMode;
    syncStrategy?: AsrSyncStrategy;
    syncOffsetMs?: number;
    githubRepo?: string;
  }) => Promise<{
    closed?: boolean;
    updated?: boolean;
    positionMs?: number;
    subtitleEnabled?: boolean;
    subtitleMode?: 'bilingual' | 'zh' | 'ja';
    subtitleFontSize?: 'sm' | 'md' | 'lg';
    karaokeEnabled?: boolean;
    model?: SubtitleLocalModel;
    precision?: SenseVoicePrecision;
    openAsrQuant?: OpenAsrQuant;
    asrLanguage?: AsrLanguage;
    vadMode?: AsrVadMode;
    syncStrategy?: AsrSyncStrategy;
    syncOffsetMs?: number;
  } | null>;
  transcribeSubtitlePcm?: (options: {
    pcmBase64: string;
    enginePref?: 'auto' | 'local' | 'cloud';
    cloudProvider?: 'free_cloud' | 'custom_backend';
    cloudEndpoint?: string;
    prevContext?: string;
    localModel?: SubtitleLocalModel;
    senseVoicePrecision?: SenseVoicePrecision;
    tinyAsrDecodeMode?: TinyAsrDecodeMode;
    openAsrQuant?: OpenAsrQuant;
    asrLanguage?: AsrLanguage;
    asrUseItn?: boolean;
    asrThreads?: number;
  }) => Promise<{
    ja?: string;
    zh?: string;
    engine?: string;
    error?: string;
  } | null>;
  getCrashLogs?: () => Promise<{
    logs?: Array<{
      id?: string;
      timestamp?: string;
      timestampMs?: number;
      source?: string;
      level?: string;
      title?: string;
      message?: string;
      stack?: string;
      thread?: string;
      device?: string;
      appVersion?: string;
    }>;
    unreadCount?: number;
    deviceSummary?: string;
    appVersion?: string;
  } | null>;
  recordCrashLog?: (options: {
    source: string;
    level: string;
    title: string;
    message: string;
    stack?: string;
    thread?: string;
  }) => Promise<{ ok?: boolean } | null>;
  clearCrashLogs?: () => Promise<{ ok?: boolean } | null>;
  markCrashLogsRead?: () => Promise<{ ok?: boolean } | null>;
  webViewFetch?: (options: {
    url: string;
    baseUrl?: string;
    userAgent?: string;
    range?: string;
    responseType?: 'text' | 'arraybuffer';
    timeoutMs?: number;
  }) => Promise<{
    status: number;
    url?: string;
    contentType?: string;
    contentRange?: string;
    acceptRanges?: string;
    data?: string;
    error?: string;
  } | null>;
  revealFloatingPip?: (options: {
    muted?: boolean;
    positionMs?: number;
    skipSeek?: boolean;
    launchSeq?: number;
  }) => Promise<{
    ok?: boolean;
  } | null>;
  setFloatingPipMode?: (options: {
    mode: 'docked' | 'overlay';
    x?: number;
    y?: number;
    width?: number;
    height?: number;
    fullHeight?: number;
    offsetY?: number;
    radiusDp?: number;
    visible?: boolean;
    overlayWidthDp?: number;
  }) => Promise<{
    ok?: boolean;
    mode?: 'docked' | 'overlay';
  } | null>;
  updateFloatingPipBounds?: (options: {
    x: number;
    y: number;
    width: number;
    height: number;
    fullHeight?: number;
    offsetY?: number;
    radiusDp?: number;
    visible: boolean;
    alpha?: number;
  }) => Promise<{
    ok?: boolean;
  } | null>;
  controlFloatingPip?: (options: {
    action: 'play' | 'pause' | 'toggle' | 'seek';
    positionMs?: number;
  }) => Promise<{
    ok?: boolean;
  } | null>;
  setFloatingPipMuted?: (options: {
    muted: boolean;
  }) => Promise<{
    ok?: boolean;
    muted?: boolean;
  } | null>;
  requestOverlayPermission?: () => Promise<{
    canDrawOverlays?: boolean;
  } | null>;
  startFloatingPip?: (options: {
    url: string;
    streamType?: 'hls' | 'mp4' | 'dash';
    title?: string;
    referer?: string;
    origin?: string;
    pageUrl?: string;
    userAgent?: string;
    cookie?: string;
    muted?: boolean;
    startPositionMs?: number;
    widthDp?: number;
    warmup?: boolean;
    mode?: 'docked' | 'overlay';
    allowDockMode?: boolean;
    useProxy?: boolean;
    x?: number;
    y?: number;
    width?: number;
    height?: number;
    fullHeight?: number;
    offsetY?: number;
    radiusDp?: number;
    visible?: boolean;
  }) => Promise<{
    started?: boolean;
    needsPermission?: boolean;
    canDrawOverlays?: boolean;
    launchSeq?: number;
  } | null>;
  configureProxy?: (options: {
    enabled: boolean;
    host: string;
    port: number;
    username?: string;
    password?: string;
    directHosts?: string[];
  }) => Promise<{
    ok?: boolean;
    enabled?: boolean;
    host?: string;
    port?: number;
    directHostCount?: number;
  } | null>;
  testProxy?: (options: {
    host: string;
    port: number;
    username?: string;
    password?: string;
    timeoutMs?: number;
  }) => Promise<ProxyTestResult | null>;
  registerLocalStreamProxy?: (options: {
    url: string;
    referer?: string;
    origin?: string;
    userAgent?: string;
    cookie?: string;
    useProxy?: boolean;
    fileName?: string;
  }) => Promise<{
    ok?: boolean;
    proxyUrl?: string;
    proxied?: boolean;
    error?: string;
  } | null>;
  proxyHttpRequest?: (options: {
    url: string;
    method?: string;
    headers?: Record<string, string>;
    data?: string;
    responseType?: 'text' | 'arraybuffer';
    connectTimeout?: number;
    readTimeout?: number;
    followRedirects?: boolean;
    useProxy?: boolean;
  }) => Promise<{
    status: number;
    url?: string;
    headers?: Record<string, string>;
    data?: string;
    proxied?: boolean;
  } | null>;
  stopFloatingPip?: () => Promise<{
    stopped?: boolean;
    muted?: boolean;
    positionMs?: number;
  } | null>;
  setScreenOrientation?: (options: {
    orientation: 'auto' | 'sensor_landscape' | 'landscape' | 'portrait';
    immersive?: boolean;
  }) => Promise<{ ok?: boolean; orientation?: string } | null>;
  addListener?: (
    eventName: string,
    listenerFunc: (data: { downloaded?: number; total?: number; percent?: number }) => void
  ) => Promise<{ remove: () => Promise<void> }>;
}

interface CapacitorWindow extends Window {
  Capacitor?: {
    isNativePlatform?: () => boolean;
    Plugins?: {
      NativeBrowser?: NativeBrowserPluginInterface;
    };
  };
}

// Ephemeral in-memory host cookie/UA cache (cleared on app exit; never persisted to disk/JSON/GitHub)
const ephemeralHostSessions = new Map<string, EphemeralHostSession>();
const hostSessionRevisions = new Map<string, number>();
const hostSessionListeners = new Set<(host: string, revision: number) => void>();

export function getNormalizedHost(rawUrl?: string): string {
  const host = extractHostname(rawUrl || '') || '';
  return host.replace(/^www\./i, '').toLowerCase();
}

export function getHostSessionRevision(rawUrlOrHost?: string): number {
  const key = getNormalizedHost(rawUrlOrHost);
  return key ? hostSessionRevisions.get(key) || 0 : 0;
}

export function subscribeHostSessionChange(
  listener: (host: string, revision: number) => void
): () => void {
  hostSessionListeners.add(listener);
  return () => {
    hostSessionListeners.delete(listener);
  };
}

function notifyHostSessionUpdated(rawHost: string): void {
  const norm = rawHost.replace(/^www\./i, '').toLowerCase();
  if (!norm) return;
  const nextRev = (hostSessionRevisions.get(norm) || 0) + 1;
  hostSessionRevisions.set(norm, nextRev);
  hostSessionListeners.forEach((cb) => {
    try {
      cb(norm, nextRev);
    } catch {
      // ignore subscriber errors
    }
  });
}
const lastHostSessionMeta = new Map<
  string,
  { solvedAt: number; expiresAt?: number; isExactExpiry: boolean; hasCfClearance: boolean }
>();
const inFlightChallengeSolves = new Map<string, Promise<NativeChallengeSolveResult>>();
export const ESTIMATED_CHALLENGE_TTL_MS = 25 * 60 * 1000;
const HOST_SESSION_TTL_MS = ESTIMATED_CHALLENGE_TTL_MS;

const EPHEMERAL_ANTIBOT_COOKIE_PATTERNS: RegExp[] = [
  /^cf_clearance$/i,
  /^__cf_bm$/i,
  /^cf_chl_/i,
  /^_cfuvid$/i,
  /^cf_ob_info$/i,
  /^cf_use_ob$/i,
  /^__ddg(?:\d|_|$)/i,
  /^sucuri_cloudproxy_/i,
];

/**
 * Strips short-lived anti-bot/challenge cookies while preserving normal site
 * session/gate cookies (e.g. session_gate, login cookies, preferences).
 */
export function stripEphemeralAntiBotCookies(cookieHeader?: string): string {
  if (!cookieHeader) return '';
  const kept: string[] = [];
  for (const seg of cookieHeader.split(';')) {
    const trimmed = seg.trim();
    if (!trimmed) continue;
    const eqIdx = trimmed.indexOf('=');
    if (eqIdx <= 0) continue;
    const name = trimmed.slice(0, eqIdx).trim();
    if (!name) continue;
    if (EPHEMERAL_ANTIBOT_COOKIE_PATTERNS.some((re) => re.test(name))) {
      continue;
    }
    kept.push(trimmed);
  }
  return kept.join('; ');
}

function extractHostname(rawUrl: string): string | null {
  try {
    const parsed = new URL(rawUrl);
    if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') return null;
    return parsed.hostname.toLowerCase();
  } catch {
    return null;
  }
}

/**
 * Parses exact cookie expiry (epoch ms) from `Set-Cookie` headers for anti-bot/session cookies
 * (`cf_clearance`, `__cf_bm`, `cf_chl_*`). Returns undefined when headers omit Max-Age/Expires.
 */
export function parseAntiBotCookieExpiryMs(
  setCookies?: string[],
  nowMs = Date.now()
): number | undefined {
  if (!setCookies || setCookies.length === 0) return undefined;
  let earliestMs: number | undefined;
  for (const raw of setCookies) {
    if (!raw || typeof raw !== 'string') continue;
    const parts = raw.split(';');
    const first = parts[0]?.trim() || '';
    const eqIdx = first.indexOf('=');
    if (eqIdx <= 0) continue;
    const name = first.slice(0, eqIdx).trim();
    if (!EPHEMERAL_ANTIBOT_COOKIE_PATTERNS.some((re) => re.test(name))) {
      continue;
    }
    let expMs: number | undefined;
    for (const attr of parts.slice(1)) {
      const trimmed = attr.trim();
      const maxAgeMatch = trimmed.match(/^max-age\s*=\s*(-?\d+)/i);
      if (maxAgeMatch?.[1]) {
        const secs = Number.parseInt(maxAgeMatch[1], 10);
        if (Number.isFinite(secs)) {
          expMs = secs <= 0 ? nowMs : nowMs + secs * 1000;
          break;
        }
      }
      const expiresMatch = trimmed.match(/^expires\s*=\s*(.+)$/i);
      if (expiresMatch?.[1]) {
        const parsed = Date.parse(expiresMatch[1].trim());
        if (Number.isFinite(parsed)) {
          expMs = parsed;
        }
      }
    }
    if (expMs !== undefined && (earliestMs === undefined || expMs < earliestMs)) {
      earliestMs = expMs;
    }
  }
  return earliestMs;
}

function mergeCookieHeaders(base?: string, incoming?: string): string {
  const map = new Map<string, string>();
  for (const part of [base, incoming]) {
    if (!part) continue;
    for (const seg of part.split(';')) {
      const trimmed = seg.trim();
      const eq = trimmed.indexOf('=');
      if (eq > 0) {
        const name = trimmed.slice(0, eq).trim();
        if (name) map.set(name, trimmed);
      }
    }
  }
  return Array.from(map.values()).join('; ');
}

export function saveEphemeralHostSession(
  rawUrl: string,
  cookies?: string,
  userAgent?: string,
  exactExpiresAt?: number,
  options?: { mergeExistingCookies?: boolean; preserveTimestamps?: boolean }
): void {
  const host = extractHostname(rawUrl);
  const cleanCookies = (cookies || '').replace(/[\r\n]+/g, ' ').trim();
  const cleanUa = (userAgent || '').replace(/[\r\n]+/g, ' ').trim();
  if (!host || (!cleanCookies && !cleanUa)) return;

  const now = Date.now();
  const existing = ephemeralHostSessions.get(host);
  const mergedCookies = options?.mergeExistingCookies
    ? mergeCookieHeaders(existing?.cookies, cleanCookies)
    : cleanCookies || existing?.cookies || '';
  const hasCfClearance = /(?:^|;\s*)cf_clearance=/i.test(mergedCookies);
  const resolvedExact =
    typeof exactExpiresAt === 'number' && Number.isFinite(exactExpiresAt)
      ? exactExpiresAt
      : existing?.isExactExpiry
        ? existing.expiresAt
        : undefined;
  const isExactExpiry = resolvedExact !== undefined;
  const effectiveExpiresAt =
    options?.preserveTimestamps && existing?.expiresAt
      ? existing.expiresAt
      : resolvedExact ?? now + HOST_SESSION_TTL_MS;
  const solvedAt = options?.preserveTimestamps && existing?.solvedAt ? existing.solvedAt : now;

  ephemeralHostSessions.set(host, {
    cookies: mergedCookies,
    userAgent: cleanUa || existing?.userAgent || '',
    solvedAt,
    expiresAt: effectiveExpiresAt,
    isExactExpiry,
  });
  lastHostSessionMeta.set(host, {
    solvedAt,
    expiresAt: effectiveExpiresAt,
    isExactExpiry,
    hasCfClearance,
  });
  notifyHostSessionUpdated(host);
}

export function updateHostSessionExpiryFromHeaders(
  rawUrl: string,
  setCookies?: string[]
): void {
  const host = extractHostname(rawUrl);
  if (!host || !setCookies || setCookies.length === 0) return;
  const expMs = parseAntiBotCookieExpiryMs(setCookies);
  if (expMs === undefined) return;
  const now = Date.now();
  const entry = ephemeralHostSessions.get(host);
  if (entry) {
    entry.expiresAt = expMs;
    entry.isExactExpiry = true;
    lastHostSessionMeta.set(host, {
      solvedAt: entry.solvedAt,
      expiresAt: expMs,
      isExactExpiry: true,
      hasCfClearance: /(?:^|;\s*)cf_clearance=/i.test(entry.cookies),
    });
    if (expMs <= now) {
      ephemeralHostSessions.delete(host);
    }
  }
}

export function markEphemeralHostSessionExpired(rawUrl: string): void {
  const host = extractHostname(rawUrl);
  if (!host) return;
  const existing = ephemeralHostSessions.get(host);
  const now = Date.now();
  if (existing) {
    lastHostSessionMeta.set(host, {
      solvedAt: existing.solvedAt,
      expiresAt: now,
      isExactExpiry: Boolean(existing.isExactExpiry),
      hasCfClearance: /(?:^|;\s*)cf_clearance=/i.test(existing.cookies),
    });
    ephemeralHostSessions.delete(host);
  }
}

export function getEphemeralHostSession(rawUrl: string): EphemeralHostSession | null {
  const host = extractHostname(rawUrl);
  if (!host) return null;
  const entry = ephemeralHostSessions.get(host);
  if (!entry) return null;
  const expiry = entry.expiresAt ?? entry.solvedAt + HOST_SESSION_TTL_MS;
  if (Date.now() > expiry) {
    lastHostSessionMeta.set(host, {
      solvedAt: entry.solvedAt,
      expiresAt: expiry,
      isExactExpiry: Boolean(entry.isExactExpiry),
      hasCfClearance: /(?:^|;\s*)cf_clearance=/i.test(entry.cookies),
    });
    ephemeralHostSessions.delete(host);
    return null;
  }
  return entry;
}

/**
 * Returns live validity information (elapsed / remaining ms & exact vs estimated TTL)
 * for a site's ephemeral human-verification session.
 */
export function getHostSessionStatus(rawUrl: string, nowMs = Date.now()): HostSessionStatus | null {
  const host = extractHostname(rawUrl);
  if (!host) return null;
  const active = ephemeralHostSessions.get(host);
  if (active) {
    const expiry = active.expiresAt ?? active.solvedAt + HOST_SESSION_TTL_MS;
    const remainingMs = Math.max(0, expiry - nowMs);
    const expired = remainingMs <= 0;
    const hasCfClearance = /(?:^|;\s*)cf_clearance=/i.test(active.cookies);
    if (expired) {
      lastHostSessionMeta.set(host, {
        solvedAt: active.solvedAt,
        expiresAt: expiry,
        isExactExpiry: Boolean(active.isExactExpiry),
        hasCfClearance,
      });
      ephemeralHostSessions.delete(host);
      return {
        hasSession: false,
        hasCfClearance,
        solvedAt: active.solvedAt,
        expiresAt: expiry,
        isExactExpiry: Boolean(active.isExactExpiry),
        elapsedMs: Math.max(0, nowMs - active.solvedAt),
        remainingMs: 0,
        expired: true,
      };
    }
    return {
      hasSession: true,
      hasCfClearance,
      solvedAt: active.solvedAt,
      expiresAt: expiry,
      isExactExpiry: Boolean(active.isExactExpiry),
      elapsedMs: Math.max(0, nowMs - active.solvedAt),
      remainingMs,
      expired: false,
    };
  }
  const meta = lastHostSessionMeta.get(host);
  if (!meta) return null;
  return {
    hasSession: false,
    hasCfClearance: meta.hasCfClearance,
    solvedAt: meta.solvedAt,
    expiresAt: meta.expiresAt,
    isExactExpiry: meta.isExactExpiry,
    elapsedMs: Math.max(0, nowMs - meta.solvedAt),
    remainingMs: 0,
    expired: true,
  };
}

/**
 * Clears cached in-memory session AND native Android WebView cookies strictly
 * for the given site hostname (never touches unrelated websites).
 */
export async function clearEphemeralHostSession(rawUrl: string): Promise<void> {
  const host = extractHostname(rawUrl);
  if (host) {
    ephemeralHostSessions.delete(host);
    lastHostSessionMeta.delete(host);
  }
  clearAdblockWarmed(rawUrl);
  const plugin = getNativeBrowserPlugin();
  if (plugin && typeof plugin.clearHostCookies === 'function') {
    try {
      await plugin.clearHostCookies({ url: rawUrl });
    } catch {
      // ignore native cookie clear failures
    }
  }
}

export function clearEphemeralHostSessions(): void {
  ephemeralHostSessions.clear();
  lastHostSessionMeta.clear();
}

function getNativeBrowserPlugin(): NativeBrowserPluginInterface | null {
  if (typeof window === 'undefined') return null;
  const cap = (window as CapacitorWindow).Capacitor;
  if (!cap?.isNativePlatform?.()) return null;
  const plugin = cap.Plugins?.NativeBrowser;
  return plugin && typeof plugin.open === 'function' ? plugin : null;
}

/**
 * Returns true when running inside the Android Capacitor APK with our native
 * full-featured Chromium WebView browser plugin registered.
 */
export function isNativeBrowserAvailable(): boolean {
  return getNativeBrowserPlugin() !== null;
}

/**
 * Returns true when the native APK supports automatic silent-first anti-bot
 * challenge solving (falling back to auto-closing interactive WebView if needed).
 */
export function isNativeAutoChallengeAvailable(): boolean {
  const plugin = getNativeBrowserPlugin();
  return Boolean(plugin && typeof plugin.solveChallenge === 'function');
}

export function isNativePageHtmlAvailable(): boolean {
  const plugin = getNativeBrowserPlugin();
  return Boolean(plugin && typeof plugin.fetchPageHtml === 'function');
}

export function isNativePlaybackSniffAvailable(): boolean {
  const plugin = getNativeBrowserPlugin();
  return Boolean(plugin && typeof plugin.sniffPlayback === 'function');
}

export function isNativeGestureControlAvailable(): boolean {
  const plugin = getNativeBrowserPlugin();
  return Boolean(
    plugin &&
      typeof plugin.listPlayerGestures === 'function' &&
      typeof plugin.clearPlayerGesture === 'function'
  );
}

const savedGestureListeners = new Set<() => void>();

export function subscribeSavedPlayerGesturesChanged(listener: () => void): () => void {
  savedGestureListeners.add(listener);
  return () => {
    savedGestureListeners.delete(listener);
  };
}

function notifySavedPlayerGesturesChanged(): void {
  for (const listener of Array.from(savedGestureListeners)) {
    try {
      listener();
    } catch {
      // ignore subscriber errors
    }
  }
}

/**
 * Mirrors NativeBrowserPlugin.extractRegistrableDomainForSniff so TS UI matches
 * the exact per-site SharedPreferences key stored on Android.
 */
export function extractRegistrableDomain(rawUrlOrHost: string): string {
  const trimmed = (rawUrlOrHost || '').trim().toLowerCase();
  if (!trimmed) return '';
  let host = trimmed;
  try {
    if (/^https?:\/\//i.test(host)) {
      host = new URL(host).hostname.toLowerCase();
    } else {
      host = host.split('/')[0]?.split(':')[0] || '';
    }
  } catch {
    return '';
  }
  if (host.startsWith('www.')) host = host.slice(4);
  const parts = host.split('.').filter(Boolean);
  if (parts.length <= 2) return host;
  const lastTwo = `${parts[parts.length - 2]}.${parts[parts.length - 1]}`;
  if (
    parts.length >= 3 &&
    (lastTwo === 'co.uk' ||
      lastTwo === 'com.cn' ||
      lastTwo === 'co.jp' ||
      lastTwo === 'com.tw' ||
      lastTwo === 'com.hk')
  ) {
    return `${parts[parts.length - 3]}.${lastTwo}`;
  }
  return lastTwo;
}

export function formatSavedPlayerGestureLabel(gesture: SavedPlayerGesture): string {
  const px = Math.round((Number.isFinite(gesture.nx) ? gesture.nx : 0.5) * 100);
  const py = Math.round((Number.isFinite(gesture.ny) ? gesture.ny : 0.5) * 100);
  if (gesture.kind === 'iframe') {
    const host = (gesture.srcHost || '').trim();
    return `内嵌播放器${host ? `(${host})` : ''}`;
  }
  if (gesture.kind === 'selector') {
    const sel = (gesture.selector || gesture.pathSelector || '').trim();
    const shortSel = sel.length > 24 ? `${sel.slice(0, 24)}…` : sel;
    return `页面元素${shortSel ? `(${shortSel})` : ''}`;
  }
  if (gesture.kind === 'doc' && typeof gesture.docY === 'number' && Number.isFinite(gesture.docY) && gesture.docY > 0) {
    return `文档坐标(Y:${Math.round(gesture.docY)}px)`;
  }
  return `视口坐标 · ${px}%,${py}%`;
}

export async function listNativePlayerGestures(): Promise<SavedPlayerGesture[]> {
  const plugin = getNativeBrowserPlugin();
  if (!plugin || typeof plugin.listPlayerGestures !== 'function') return [];
  try {
    const res = await plugin.listPlayerGestures();
    const raw = Array.isArray(res?.items) ? res.items : [];
    return raw
      .filter((item): item is SavedPlayerGesture => Boolean(item && typeof item.domain === 'string' && item.domain))
      .map((item) => ({
        domain: item.domain,
        kind: item.kind || 'viewport',
        nx: typeof item.nx === 'number' ? item.nx : 0.5,
        ny: typeof item.ny === 'number' ? item.ny : 0.5,
        ...(typeof item.relX === 'number' ? { relX: item.relX } : {}),
        ...(typeof item.relY === 'number' ? { relY: item.relY } : {}),
        ...(typeof item.iframeIdx === 'number' ? { iframeIdx: item.iframeIdx } : {}),
        ...(item.srcHost ? { srcHost: item.srcHost } : {}),
        ...(item.selector ? { selector: item.selector } : {}),
        ...(item.pathSelector ? { pathSelector: item.pathSelector } : {}),
        ...(typeof item.docX === 'number' ? { docX: item.docX } : {}),
        ...(typeof item.docY === 'number' ? { docY: item.docY } : {}),
        ...(typeof item.docW === 'number' ? { docW: item.docW } : {}),
        ...(typeof item.docH === 'number' ? { docH: item.docH } : {}),
        updatedAt: typeof item.updatedAt === 'number' ? item.updatedAt : 0,
      }));
  } catch {
    return [];
  }
}

export async function clearNativePlayerGesture(options: {
  url?: string;
  domain?: string;
  clearAll?: boolean;
}): Promise<{ cleared: boolean; removedCount: number; domain?: string }> {
  const plugin = getNativeBrowserPlugin();
  if (!plugin || typeof plugin.clearPlayerGesture !== 'function') {
    return { cleared: false, removedCount: 0 };
  }
  try {
    const res = await plugin.clearPlayerGesture(options);
    const out = {
      cleared: Boolean(res?.cleared),
      removedCount: typeof res?.removedCount === 'number' ? res.removedCount : 0,
      ...(res?.domain ? { domain: res.domain } : {}),
    };
    notifySavedPlayerGesturesChanged();
    return out;
  } catch {
    return { cleared: false, removedCount: 0 };
  }
}

/**
 * Opens the target website inside the real native Android WebView browser
 * (direct phone network, full cookies, JS, Cloudflare challenge support,
 * adaptive layout, back/forward/reload, UA switch, and 1-tap DOM extraction).
 */
export async function openNativeBrowser(options: {
  url: string;
  ua?: 'mobile' | 'desktop';
  forceFresh?: boolean;
  autoCloseOnPass?: boolean;
  autoCaptureHtml?: boolean;
  verifyOnly?: boolean;
  autoCloseOnStream?: boolean;
  useProxy?: boolean;
}): Promise<NativeBrowserResult | null> {
  const plugin = getNativeBrowserPlugin();
  if (!plugin) return null;
  if (options.forceFresh) {
    await clearEphemeralHostSession(options.url);
  }
  let result: NativeBrowserResult | null = null;
  try {
    result = await plugin.open({
      url: options.url,
      ua: options.ua || 'mobile',
      ...(options.forceFresh ? { forceFresh: true } : {}),
      ...(options.autoCloseOnPass ? { autoCloseOnPass: true } : {}),
      ...(options.autoCaptureHtml ? { autoCaptureHtml: true } : {}),
      ...(options.verifyOnly ? { verifyOnly: true } : {}),
      ...(options.autoCloseOnStream ? { autoCloseOnStream: true } : {}),
      useProxy: options.useProxy !== false,
    });
  } finally {
    // User may have recorded or cleared a site gesture inside InAppBrowserActivity
    notifySavedPlayerGesturesChanged();
  }
  if (!result || !result.url) return null;
  if (result.cookies || result.userAgent) {
    saveEphemeralHostSession(result.url, result.cookies, result.userAgent);
    markAdblockWarmed(result.url);
  }
  return result;
}

const MEDIA_RESOURCE_PATH_RE =
  /\.(?:m3u8|m3u|mpd|mp4|mkv|webm|mov|avi|flv|ts|m4s|m4a|aac|mp3|ogg|key|jpeg|jpg|png|webp|gif|ico|css|woff2?)$/i;

/**
 * Identifies direct media manifests, encrypted keys, segments, and static asset URLs.
 * Anti-bot browser popups must never strip these down to a CDN origin root (e.g. `https://c.surrit.com/`).
 */
export function isMediaResourceUrl(rawUrl: string): boolean {
  const trimmed = (rawUrl || '').trim();
  if (!trimmed) return false;
  try {
    const parsed = new URL(trimmed);
    const path = parsed.pathname.toLowerCase();
    if (MEDIA_RESOURCE_PATH_RE.test(path)) return true;
    if (/\/(?:playlist|master|index|manifest|chunklist)\.(?:m3u8|mpd|m3u)(?:$|\/)/i.test(path)) {
      return true;
    }
    if (/\.(?:m3u8|mpd|mp4|ts|m4s|key)(?:$|[&?])/i.test(parsed.search)) {
      return true;
    }
    return false;
  } catch {
    return MEDIA_RESOURCE_PATH_RE.test(trimmed.split(/[?#]/)[0] || '');
  }
}

/**
 * Automatically clears an anti-bot JS challenge on Android APK using a hidden
 * WebView first (escalating to auto-closing InAppBrowserActivity only if manual
 * interaction is required). Concurrent calls for the same host share one solve.
 * When `forceFresh` is true, clears ONLY that host's stale cookies before solving.
 */
export async function solveNativeChallenge(options: {
  url: string;
  ua?: 'mobile' | 'desktop';
  timeoutMs?: number;
  useExactUrl?: boolean;
  forceFresh?: boolean;
  useProxy?: boolean;
}): Promise<NativeChallengeSolveResult> {
  const plugin = getNativeBrowserPlugin();
  if (!plugin || typeof plugin.solveChallenge !== 'function') {
    return { solved: false, reason: 'unavailable' };
  }
  if (isMediaResourceUrl(options.url)) {
    return { solved: false, reason: 'media_resource_url' };
  }
  const host = extractHostname(options.url);
  if (!host) {
    return { solved: false, reason: 'invalid_url' };
  }

  let challengeUrl = options.url;
  if (!options.useExactUrl) {
    try {
      challengeUrl = `${new URL(options.url).origin}/`;
    } catch {
      challengeUrl = options.url;
    }
  }

  // Share ONE in-flight challenge solve per host regardless of forceFresh so concurrent requests never stack popups
  const solveKey = host;
  const existing = inFlightChallengeSolves.get(solveKey);
  if (existing) return existing;

  const task = (async () => {
    if (options.forceFresh) {
      await clearEphemeralHostSession(challengeUrl);
    }
    const res = await plugin.solveChallenge!({
      url: challengeUrl,
      ua: options.ua || 'mobile',
      timeoutMs: options.timeoutMs ?? 14000,
      ...(options.forceFresh ? { forceFresh: true } : {}),
      useProxy: options.useProxy !== false,
    });
    if (res?.solved) {
      saveEphemeralHostSession(res.url || challengeUrl, res.cookies, res.userAgent);
      return res;
    }
    return res || { solved: false, reason: 'empty_result' };
  })()
    .catch(() => ({ solved: false, reason: 'plugin_error' as const }))
    .finally(() => {
      inFlightChallengeSolves.delete(solveKey);
    });

  inFlightChallengeSolves.set(solveKey, task);
  return task;
}

/**
 * Invisibly warms a site's anti-adblock/browser-check session by loading the
 * target video detail page in a hidden 1x1 WebView WITHOUT clearing existing
 * Cloudflare cookies and WITHOUT popping up a visible browser window.
 */
export async function warmNativeAdblockSession(
  rawUrl: string
): Promise<{ warmed: boolean; cookies?: string; userAgent?: string }> {
  const plugin = getNativeBrowserPlugin();
  if (!plugin || typeof plugin.solveChallenge !== 'function') {
    return { warmed: false };
  }
  const host = extractHostname(rawUrl);
  if (!host) {
    return { warmed: false };
  }

  const solveKey = host;
  const existing = inFlightChallengeSolves.get(solveKey);
  if (existing) {
    const shared = await existing;
    return {
      warmed: Boolean(shared.solved),
      cookies: shared.cookies,
      userAgent: shared.userAgent,
    };
  }

  const task: Promise<NativeChallengeSolveResult> = (async (): Promise<NativeChallengeSolveResult> => {
    const res = await plugin.solveChallenge!({
      url: rawUrl,
      ua: 'mobile',
      useExactUrl: true,
      forceFresh: false,
      timeoutMs: 10000,
      silentOnly: true,
      minDwellMs: 2500,
    });
    if (res?.solved) {
      saveEphemeralHostSession(
        res.url || rawUrl,
        res.cookies,
        res.userAgent,
        undefined,
        { mergeExistingCookies: true, preserveTimestamps: true }
      );
      markAdblockWarmed(res.url || rawUrl);
      const merged = getEphemeralHostSession(res.url || rawUrl);
      return {
        ...res,
        cookies: merged?.cookies || res.cookies,
        userAgent: merged?.userAgent || res.userAgent,
      };
    }
    return res || { solved: false, reason: 'silent_failed' };
  })()
    .catch((): NativeChallengeSolveResult => ({ solved: false, reason: 'plugin_error' }))
    .finally(() => {
      inFlightChallengeSolves.delete(solveKey);
    });

  inFlightChallengeSolves.set(solveKey, task);
  const finalRes = await task;
  return {
    warmed: Boolean(finalRes.solved),
    cookies: finalRes.cookies,
    userAgent: finalRes.userAgent,
  };
}

/**
 * Fetches full rendered HTML inside a hidden 1x1 native Android WebView (full Blink TLS
 * + WebView cookies) when CapacitorHttp is blocked by TLS fingerprinting despite cf_clearance.
 */
export async function fetchNativePageHtml(options: {
  url: string;
  ua?: 'mobile' | 'desktop';
  cookie?: string;
  referer?: string;
  timeoutMs?: number;
  useProxy?: boolean;
}): Promise<NativePageHtmlResult | null> {
  const plugin = getNativeBrowserPlugin();
  if (!plugin || typeof plugin.fetchPageHtml !== 'function') {
    return null;
  }
  try {
    const res = await plugin.fetchPageHtml({
      url: options.url,
      ua: options.ua || 'mobile',
      ...(options.cookie ? { cookie: options.cookie } : {}),
      ...(options.referer ? { referer: options.referer } : {}),
      timeoutMs: options.timeoutMs ?? 12000,
      useProxy: options.useProxy !== false,
    });
    if (res?.ok && (res.cookies || res.userAgent)) {
      saveEphemeralHostSession(
        res.url || options.url,
        res.cookies,
        res.userAgent,
        undefined,
        { mergeExistingCookies: true, preserveTimestamps: true }
      );
    }
    return res || null;
  } catch {
    return null;
  }
}

/**
 * Sniffs live media streams (.m3u8/.mp4/.mpd), XHR/fetch JSON responses, and <video>/<source>
 * elements inside a hidden native Android WebView for encrypted or Turnstile-gated sites.
 */
export async function sniffNativePlayback(
  url: string,
  options?: {
    ua?: 'mobile' | 'desktop';
    cookie?: string;
    referer?: string;
    timeoutMs?: number;
    useProxy?: boolean;
  }
): Promise<BrowserSniffResult> {
  const plugin = getNativeBrowserPlugin();
  if (!plugin || typeof plugin.sniffPlayback !== 'function') {
    return {
      used: false,
      available: false,
      error: 'native_sniff_unavailable',
      capturedApis: [],
      streams: [],
      logs: ['当前客户端不支持内置 WebView 自动抓流'],
    };
  }
  try {
    const res = await plugin.sniffPlayback({
      url,
      ua: options?.ua || 'mobile',
      ...(options?.cookie ? { cookie: options.cookie } : {}),
      ...(options?.referer ? { referer: options.referer } : {}),
      timeoutMs: options?.timeoutMs ?? 10500,
      useProxy: options?.useProxy !== false,
    });
    if (!res) {
      return {
        used: true,
        available: true,
        error: 'empty_result',
        capturedApis: [],
        streams: [],
        logs: ['Android WebView 抓流返回空结果'],
      };
    }
    if (res.cookies || res.userAgent) {
      saveEphemeralHostSession(url, res.cookies, res.userAgent, undefined, {
        mergeExistingCookies: true,
        preserveTimestamps: true,
      });
    }
    const streams = Array.isArray(res.streams)
      ? res.streams
          .filter((s) => Boolean(s?.streamUrl))
          .map((s) => ({
            streamUrl: s.streamUrl,
            streamType: s.streamType || 'hls',
            embedUrl: s.embedUrl,
            referer: s.referer || url,
            origin: s.origin,
            userAgent: s.userAgent || res.userAgent,
            cookie: res.cookies || options?.cookie,
            serverLabel: s.serverLabel || 'Android WebView 实时抓流',
          }))
      : [];
    const embeds = Array.isArray(res.embeds)
      ? res.embeds.filter((u): u is string => typeof u === 'string' && /^https?:\/\//i.test(u))
      : [];
    return {
      used: Boolean(res.used ?? true),
      available: Boolean(res.available ?? true),
      ...(res.challengeDetected ? { challengeDetected: true } : {}),
      error: res.error,
      cookies: res.cookies,
      userAgent: res.userAgent,
      capturedApis: Array.isArray(res.capturedApis) ? res.capturedApis : [],
      streams,
      ...(embeds.length > 0 ? { embeds } : {}),
      logs: Array.isArray(res.logs) ? res.logs : [],
    };
  } catch (err) {
    return {
      used: true,
      available: true,
      error: err instanceof Error ? err.message : 'native_sniff_error',
      capturedApis: [],
      streams: [],
      logs: ['Android WebView 实时抓流异常'],
    };
  }
}

export async function listAvailableExternalPlayers(): Promise<ExternalPlayerApp[]> {
  const plugin = getNativeBrowserPlugin();
  if (plugin && typeof plugin.listExternalPlayers === 'function') {
    try {
      const res = await plugin.listExternalPlayers();
      if (res?.players && Array.isArray(res.players)) {
        return mergeDiscoveredExternalPlayers(res.players);
      }
    } catch {
      // fall through to curated presets
    }
  }
  return PRESET_EXTERNAL_PLAYERS;
}

export async function launchExternalPlayer(options: {
  url: string;
  packageName?: string;
  title?: string;
  referer?: string;
  origin?: string;
  userAgent?: string;
}): Promise<{ launched: boolean; usedChooser?: boolean; fallbackCopied?: boolean; reason?: string }> {
  const trimmedUrl = (options.url || '').trim();
  try {
    const parsed = new URL(trimmedUrl);
    if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') {
      return { launched: false, reason: 'invalid_protocol' };
    }
  } catch {
    return { launched: false, reason: 'invalid_url' };
  }

  const plugin = getNativeBrowserPlugin();
  if (plugin && typeof plugin.openExternalPlayer === 'function') {
    try {
      const pkg =
        options.packageName && options.packageName !== SYSTEM_PLAYER_CHOOSER_PKG
          ? options.packageName
          : SYSTEM_PLAYER_CHOOSER_PKG;
      const res = await plugin.openExternalPlayer({
        url: trimmedUrl,
        packageName: pkg,
        title: options.title,
        referer: options.referer,
        origin: options.origin,
        userAgent: options.userAgent,
      });
      if (res?.launched) {
        return { launched: true, usedChooser: Boolean(res.usedChooser) };
      }
    } catch {
      return { launched: false, reason: 'native_launch_failed' };
    }
  }

  // Web preview fallback (never call window.open): copy pure stream URL cleanly
  try {
    if (typeof navigator !== 'undefined' && navigator.clipboard?.writeText) {
      await navigator.clipboard.writeText(trimmedUrl);
      return { launched: false, fallbackCopied: true, reason: 'web_preview' };
    }
  } catch {
    // ignore clipboard fallback error
  }
  return { launched: false, reason: 'web_preview' };
}

export interface NativeAppInfo {
  packageName: string;
  versionName: string;
  versionCode: number;
  isNative: boolean;
}

export interface NativeApkDownloadProgress {
  downloaded: number;
  total: number;
  percent: number;
}

export interface NativeApkInstallResult {
  downloaded: boolean;
  needsPermission: boolean;
  installedPromptOpened: boolean;
  sha256?: string;
  sizeBytes?: number;
  fileName?: string;
  error?: string;
}

export async function getNativeAppInfo(): Promise<NativeAppInfo | null> {
  const plugin = getNativeBrowserPlugin();
  if (!plugin || typeof plugin.getAppInfo !== 'function') return null;
  try {
    const res = await plugin.getAppInfo();
    if (!res || typeof res.versionName !== 'string') return null;
    return {
      packageName: res.packageName || 'com.streamforge.cloudstream',
      versionName: res.versionName,
      versionCode: Number(res.versionCode) || 0,
      isNative: Boolean(res.isNative ?? true),
    };
  } catch {
    return null;
  }
}

export function canNativeDownloadInstallApk(): boolean {
  const plugin = getNativeBrowserPlugin();
  return Boolean(plugin && typeof plugin.downloadAndInstallApk === 'function');
}

export async function addAppUpdateProgressListener(
  listener: (progress: NativeApkDownloadProgress) => void
): Promise<(() => void) | null> {
  const plugin = getNativeBrowserPlugin();
  if (!plugin || typeof plugin.addListener !== 'function') return null;
  try {
    const handle = await plugin.addListener('appUpdateProgress', (data) => {
      listener({
        downloaded: Number(data?.downloaded) || 0,
        total: Number(data?.total) || -1,
        percent: typeof data?.percent === 'number' ? data.percent : -1,
      });
    });
    return () => {
      void handle.remove().catch(() => {});
    };
  } catch {
    return null;
  }
}

export async function downloadAndInstallNativeApk(options: {
  url: string;
  sha256?: string;
}): Promise<NativeApkInstallResult> {
  const plugin = getNativeBrowserPlugin();
  if (!plugin || typeof plugin.downloadAndInstallApk !== 'function') {
    throw new Error('当前环境不支持应用内自动下载安装，请打开浏览器下载 APK');
  }
  const res = await plugin.downloadAndInstallApk({
    url: options.url,
    sha256: options.sha256,
  });
  return {
    downloaded: Boolean(res?.downloaded),
    needsPermission: Boolean(res?.needsPermission),
    installedPromptOpened: Boolean(res?.installedPromptOpened),
    sha256: res?.sha256,
    sizeBytes: res?.sizeBytes,
    fileName: res?.fileName,
    error: res?.error,
  };
}

export async function installDownloadedNativeApk(): Promise<NativeApkInstallResult> {
  const plugin = getNativeBrowserPlugin();
  if (!plugin || typeof plugin.installDownloadedApk !== 'function') {
    throw new Error('当前环境不支持应用内安装');
  }
  const res = await plugin.installDownloadedApk();
  return {
    downloaded: Boolean(res?.downloaded),
    needsPermission: Boolean(res?.needsPermission),
    installedPromptOpened: Boolean(res?.installedPromptOpened),
    fileName: res?.fileName,
    error: res?.error,
  };
}

export interface NativeUpdateCacheCleanupResult {
  deletedCount: number;
  freedBytes: number;
  skipped: boolean;
}

export async function scheduleSilentApkCacheCleanup(options?: {
  force?: boolean;
}): Promise<NativeUpdateCacheCleanupResult | null> {
  const plugin = getNativeBrowserPlugin();
  if (!plugin || typeof plugin.cleanupUpdateCache !== 'function') return null;
  try {
    const res = await plugin.cleanupUpdateCache({ force: Boolean(options?.force) });
    if (!res) return null;
    return {
      deletedCount: Number(res.deletedCount) || 0,
      freedBytes: Number(res.freedBytes) || 0,
      skipped: Boolean(res.skipped),
    };
  } catch {
    return null;
  }
}

export interface NativeOverlayStatus {
  running: boolean;
  ready?: boolean;
  firstFrameRendered?: boolean;
  warmingUp?: boolean;
  allowDockMode?: boolean;
  launchSeq?: number;
  revealed?: boolean;
  mode?: 'docked' | 'overlay';
  playing?: boolean;
  buffering?: boolean;
  canDrawOverlays: boolean;
  muted?: boolean;
  positionMs?: number;
  durationMs?: number;
  videoWidth?: number;
  videoHeight?: number;
  usingWebViewRelay?: boolean;
  url?: string;
  error?: string;
  androidSdk?: number;
  androidRelease?: string;
  subtitleEnabled?: boolean;
  subtitleMode?: 'bilingual' | 'zh' | 'ja';
  subtitleFontSize?: 'sm' | 'md' | 'lg';
  subtitleEnginePref?: 'auto' | 'local' | 'cloud';
  subtitleCloudProvider?: 'free_cloud' | 'custom_backend';
  subtitleActiveEngine?: 'system_local' | 'sherpa_local' | 'cloud' | 'none';
  subtitleJa?: string;
  subtitleZh?: string;
  subtitleStatus?: string;
  subtitleEngine?: string;
  subtitleSeq?: number;
  subtitleSyncEnabled?: boolean;
  subtitleKaraokeEnabled?: boolean;
  subtitleSyncBuffering?: boolean;
  subtitleSyncLeadMs?: number;
  subtitleMeasuredLatencyMs?: number;
  subtitleMeasuredAsrMs?: number;
  subtitleMeasuredTranslateMs?: number;
  subtitleMeasuredRtf?: number;
  subtitleLocalModel?: SubtitleLocalModel;
  subtitleSyncStrategy?: AsrSyncStrategy;
  subtitleSyncOffsetMs?: number;
  subtitleKaraokeProgress?: number;
  subtitleSherpaAvailable?: boolean;
  subtitleModelDownloaded?: boolean;
  subtitleModelDownloading?: boolean;
  subtitleModelProgress?: number;
  subtitleModelStatus?: string;
  subtitleModelSizeBytes?: number;
}

export interface NativeSubtitleModelState {
  androidSdk: number;
  androidRelease: string;
  sherpaAvailable: boolean;
  downloaded: boolean;
  downloading: boolean;
  progress: number;
  status: string;
  sizeBytes: number;
  int8Downloaded: boolean;
  fp32Downloaded: boolean;
  int8SizeBytes: number;
  fp32SizeBytes: number;
  downloadingPrecision: 'int8' | 'fp32' | '';
  downloadingVariant: 'official' | 'anime_ja' | '';
  animeInt8Downloaded: boolean;
  animeFp32Downloaded: boolean;
  animeInt8SizeBytes: number;
  animeFp32SizeBytes: number;
  openAsrAvailable: boolean;
  openAsrLoadError?: string;
  openAsrDownloaded: boolean;
  openAsrQ4kDownloaded: boolean;
  openAsrQ80Downloaded: boolean;
  openAsrFp16Downloaded: boolean;
  openAsrQ4kSizeBytes: number;
  openAsrQ80SizeBytes: number;
  openAsrFp16SizeBytes: number;
  openAsrDownloading: boolean;
  openAsrProgress: number;
  openAsrStatus: string;
  openAsrDownloadingQuant: OpenAsrQuant | '';
  openAsrSizeBytes: number;
  openAsrArch?: string;
  openAsrThreads?: number;
  openAsrLastInferMs?: number;
  openAsrLastAvgRtf?: number;
  tinyAsrAvailable: boolean;
  tinyAsrDownloaded: boolean;
  tinyAsrDownloading: boolean;
  tinyAsrProgress: number;
  tinyAsrStatus: string;
  tinyAsrSizeBytes: number;
  tinyAsrArch?: string;
  tinyAsrThreads?: number;
  tinyAsrLastInferMs?: number;
  tinyAsrLastAvgRtf?: number;
  activeProvider?: string;
  activeThreads?: number;
  lastInferMs?: number;
  lastAvgRtf?: number;
  deviceRamMb?: number;
  lowRamForFp32?: boolean;
}

export interface NativeDockRect {
  x: number;
  y: number;
  width: number;
  height: number;
  fullHeight?: number;
  offsetY?: number;
  radiusDp?: number;
  visible: boolean;
  alpha?: number;
}

export interface NativeFloatingPipResult {
  started: boolean;
  needsPermission: boolean;
  canDrawOverlays: boolean;
  launchSeq?: number;
  error?: string;
}

/**
 * Returns true when running inside the Android APK that supports true
 * screen-top floating overlay playback (SYSTEM_ALERT_WINDOW + independent audio).
 */
export function isNativeFloatingPipAvailable(): boolean {
  const plugin = getNativeBrowserPlugin();
  return Boolean(plugin && typeof plugin.startFloatingPip === 'function');
}

export function isNativeSeamlessDockAvailable(): boolean {
  const plugin = getNativeBrowserPlugin();
  return Boolean(
    plugin &&
      typeof plugin.startFloatingPip === 'function' &&
      typeof plugin.setFloatingPipMode === 'function' &&
      typeof plugin.updateFloatingPipBounds === 'function'
  );
}

export async function getNativeOverlayStatus(): Promise<NativeOverlayStatus> {
  const plugin = getNativeBrowserPlugin();
  if (!plugin || typeof plugin.isFloatingPipRunning !== 'function') {
    return { running: false, canDrawOverlays: false };
  }
  try {
    const res = await plugin.isFloatingPipRunning();
    return {
      running: Boolean(res?.running),
      ...(typeof res?.ready === 'boolean' ? { ready: res.ready } : {}),
      ...(typeof res?.firstFrameRendered === 'boolean'
        ? { firstFrameRendered: res.firstFrameRendered }
        : {}),
      ...(typeof res?.warmingUp === 'boolean' ? { warmingUp: res.warmingUp } : {}),
      ...(typeof res?.allowDockMode === 'boolean' ? { allowDockMode: res.allowDockMode } : {}),
      ...(typeof res?.launchSeq === 'number' && Number.isFinite(res.launchSeq)
        ? { launchSeq: Math.max(0, Math.round(res.launchSeq)) }
        : {}),
      ...(typeof res?.revealed === 'boolean' ? { revealed: res.revealed } : {}),
      ...(res?.mode === 'docked' || res?.mode === 'overlay' ? { mode: res.mode } : {}),
      ...(typeof res?.playing === 'boolean' ? { playing: res.playing } : {}),
      ...(typeof res?.buffering === 'boolean' ? { buffering: res.buffering } : {}),
      canDrawOverlays: Boolean(res?.canDrawOverlays),
      ...(typeof res?.muted === 'boolean' ? { muted: res.muted } : {}),
      ...(typeof res?.positionMs === 'number' && Number.isFinite(res.positionMs)
        ? { positionMs: Math.max(0, Math.round(res.positionMs)) }
        : {}),
      ...(typeof res?.durationMs === 'number' && Number.isFinite(res.durationMs)
        ? { durationMs: Math.max(0, Math.round(res.durationMs)) }
        : {}),
      ...(typeof res?.videoWidth === 'number' && Number.isFinite(res.videoWidth)
        ? { videoWidth: Math.max(0, Math.round(res.videoWidth)) }
        : {}),
      ...(typeof res?.videoHeight === 'number' && Number.isFinite(res.videoHeight)
        ? { videoHeight: Math.max(0, Math.round(res.videoHeight)) }
        : {}),
      ...(typeof res?.usingWebViewRelay === 'boolean'
        ? { usingWebViewRelay: res.usingWebViewRelay }
        : {}),
      ...(typeof res?.url === 'string' && res.url ? { url: res.url } : {}),
      ...(typeof res?.error === 'string' && res.error ? { error: res.error } : {}),
      ...(typeof res?.androidSdk === 'number' && Number.isFinite(res.androidSdk)
        ? { androidSdk: Math.round(res.androidSdk) }
        : {}),
      ...(typeof res?.androidRelease === 'string' && res.androidRelease
        ? { androidRelease: res.androidRelease }
        : {}),
      ...(typeof res?.subtitleEnabled === 'boolean' ? { subtitleEnabled: res.subtitleEnabled } : {}),
      ...(res?.subtitleMode === 'bilingual' || res?.subtitleMode === 'zh' || res?.subtitleMode === 'ja'
        ? { subtitleMode: res.subtitleMode }
        : {}),
      ...(res?.subtitleFontSize === 'sm' || res?.subtitleFontSize === 'md' || res?.subtitleFontSize === 'lg'
        ? { subtitleFontSize: res.subtitleFontSize }
        : {}),
      ...(res?.subtitleEnginePref === 'auto' ||
      res?.subtitleEnginePref === 'local' ||
      res?.subtitleEnginePref === 'cloud'
        ? { subtitleEnginePref: res.subtitleEnginePref }
        : {}),
      ...(res?.subtitleCloudProvider === 'free_cloud' ||
      res?.subtitleCloudProvider === 'custom_backend'
        ? { subtitleCloudProvider: res.subtitleCloudProvider }
        : {}),
      ...(res?.subtitleActiveEngine === 'system_local' ||
      res?.subtitleActiveEngine === 'sherpa_local' ||
      res?.subtitleActiveEngine === 'cloud' ||
      res?.subtitleActiveEngine === 'none'
        ? { subtitleActiveEngine: res.subtitleActiveEngine }
        : {}),
      ...(typeof res?.subtitleJa === 'string' ? { subtitleJa: res.subtitleJa } : {}),
      ...(typeof res?.subtitleZh === 'string' ? { subtitleZh: res.subtitleZh } : {}),
      ...(typeof res?.subtitleStatus === 'string' ? { subtitleStatus: res.subtitleStatus } : {}),
      ...(typeof res?.subtitleEngine === 'string' ? { subtitleEngine: res.subtitleEngine } : {}),
      ...(typeof res?.subtitleSeq === 'number' && Number.isFinite(res.subtitleSeq)
        ? { subtitleSeq: res.subtitleSeq }
        : {}),
      ...(typeof res?.subtitleSyncEnabled === 'boolean'
        ? { subtitleSyncEnabled: res.subtitleSyncEnabled }
        : {}),
      ...(typeof res?.subtitleKaraokeEnabled === 'boolean'
        ? { subtitleKaraokeEnabled: res.subtitleKaraokeEnabled }
        : {}),
      ...(typeof res?.subtitleSyncBuffering === 'boolean'
        ? { subtitleSyncBuffering: res.subtitleSyncBuffering }
        : {}),
      ...(typeof res?.subtitleSyncLeadMs === 'number' && Number.isFinite(res.subtitleSyncLeadMs)
        ? { subtitleSyncLeadMs: Math.max(0, Math.round(res.subtitleSyncLeadMs)) }
        : {}),
      ...(typeof res?.subtitleMeasuredLatencyMs === 'number' && Number.isFinite(res.subtitleMeasuredLatencyMs)
        ? { subtitleMeasuredLatencyMs: Math.max(0, Math.round(res.subtitleMeasuredLatencyMs)) }
        : {}),
      ...(typeof res?.subtitleMeasuredAsrMs === 'number' && Number.isFinite(res.subtitleMeasuredAsrMs)
        ? { subtitleMeasuredAsrMs: Math.max(0, Math.round(res.subtitleMeasuredAsrMs)) }
        : {}),
      ...(typeof res?.subtitleMeasuredTranslateMs === 'number' && Number.isFinite(res.subtitleMeasuredTranslateMs)
        ? { subtitleMeasuredTranslateMs: Math.max(0, Math.round(res.subtitleMeasuredTranslateMs)) }
        : {}),
      ...(typeof res?.subtitleMeasuredRtf === 'number' && Number.isFinite(res.subtitleMeasuredRtf)
        ? { subtitleMeasuredRtf: Math.max(0, res.subtitleMeasuredRtf) }
        : {}),
      ...(res?.subtitleLocalModel
        ? { subtitleLocalModel: res.subtitleLocalModel }
        : {}),
      ...(res?.subtitleSyncStrategy
        ? { subtitleSyncStrategy: res.subtitleSyncStrategy }
        : {}),
      ...(typeof res?.subtitleSyncOffsetMs === 'number' && Number.isFinite(res.subtitleSyncOffsetMs)
        ? { subtitleSyncOffsetMs: Math.round(res.subtitleSyncOffsetMs) }
        : {}),
      ...(typeof res?.subtitleKaraokeProgress === 'number' && Number.isFinite(res.subtitleKaraokeProgress)
        ? { subtitleKaraokeProgress: Math.max(0, Math.min(1, res.subtitleKaraokeProgress)) }
        : {}),
      ...(typeof res?.subtitleSherpaAvailable === 'boolean'
        ? { subtitleSherpaAvailable: res.subtitleSherpaAvailable }
        : {}),
      ...(typeof res?.subtitleModelDownloaded === 'boolean'
        ? { subtitleModelDownloaded: res.subtitleModelDownloaded }
        : {}),
      ...(typeof res?.subtitleModelDownloading === 'boolean'
        ? { subtitleModelDownloading: res.subtitleModelDownloading }
        : {}),
      ...(typeof res?.subtitleModelProgress === 'number' && Number.isFinite(res.subtitleModelProgress)
        ? { subtitleModelProgress: Math.max(0, Math.min(100, Math.round(res.subtitleModelProgress))) }
        : {}),
      ...(typeof res?.subtitleModelStatus === 'string'
        ? { subtitleModelStatus: res.subtitleModelStatus }
        : {}),
      ...(typeof res?.subtitleModelSizeBytes === 'number' && Number.isFinite(res.subtitleModelSizeBytes)
        ? { subtitleModelSizeBytes: Math.max(0, Math.round(res.subtitleModelSizeBytes)) }
        : {}),
    };
  } catch {
    return { running: false, canDrawOverlays: false };
  }
}

export async function setNativeFloatingPipSubtitle(options: {
  enabled: boolean;
  mode?: 'bilingual' | 'zh' | 'ja';
  fontSize?: 'sm' | 'md' | 'lg';
  enginePref?: 'auto' | 'local' | 'cloud';
  cloudProvider?: 'free_cloud' | 'custom_backend';
  cloudEndpoint?: string;
  syncEnabled?: boolean;
  karaokeEnabled?: boolean;
  localModel?: SubtitleLocalModel;
  senseVoicePrecision?: SenseVoicePrecision;
  tinyAsrDecodeMode?: TinyAsrDecodeMode;
  openAsrQuant?: OpenAsrQuant;
  asrLanguage?: AsrLanguage;
  asrUseItn?: boolean;
  asrThreads?: number;
  vadMode?: AsrVadMode;
  streamingChunkMs?: number;
  streamingOverlapMs?: number;
  syncStrategy?: AsrSyncStrategy;
  syncOffsetMs?: number;
}): Promise<boolean> {
  const plugin = getNativeBrowserPlugin();
  if (!plugin || typeof plugin.setFloatingPipSubtitle !== 'function') return false;
  try {
    const res = await plugin.setFloatingPipSubtitle({
      enabled: options.enabled,
      ...(options.mode ? { mode: options.mode } : {}),
      ...(options.fontSize ? { fontSize: options.fontSize } : {}),
      ...(options.enginePref ? { enginePref: options.enginePref } : {}),
      ...(options.cloudProvider ? { cloudProvider: options.cloudProvider } : {}),
      ...(typeof options.cloudEndpoint === 'string' ? { cloudEndpoint: options.cloudEndpoint } : {}),
      ...(typeof options.syncEnabled === 'boolean' ? { syncEnabled: options.syncEnabled } : {}),
      ...(typeof options.karaokeEnabled === 'boolean' ? { karaokeEnabled: options.karaokeEnabled } : {}),
      ...(options.localModel ? { localModel: options.localModel } : {}),
      ...(options.senseVoicePrecision ? { senseVoicePrecision: options.senseVoicePrecision } : {}),
      ...(options.tinyAsrDecodeMode ? { tinyAsrDecodeMode: options.tinyAsrDecodeMode } : {}),
      ...(options.openAsrQuant ? { openAsrQuant: options.openAsrQuant } : {}),
      ...(options.asrLanguage ? { asrLanguage: options.asrLanguage } : {}),
      ...(typeof options.asrUseItn === 'boolean' ? { asrUseItn: options.asrUseItn } : {}),
      ...(typeof options.asrThreads === 'number' ? { asrThreads: options.asrThreads } : {}),
      ...(options.vadMode ? { vadMode: options.vadMode } : {}),
      ...(typeof options.streamingChunkMs === 'number' ? { streamingChunkMs: options.streamingChunkMs } : {}),
      ...(typeof options.streamingOverlapMs === 'number' ? { streamingOverlapMs: options.streamingOverlapMs } : {}),
      ...(options.syncStrategy ? { syncStrategy: options.syncStrategy } : {}),
      ...(typeof options.syncOffsetMs === 'number' ? { syncOffsetMs: options.syncOffsetMs } : {}),
    });
    return Boolean(res?.ok ?? true);
  } catch {
    return false;
  }
}

export async function skipNativeSubtitleSyncWait(): Promise<boolean> {
  const plugin = getNativeBrowserPlugin();
  if (!plugin || typeof plugin.skipSubtitleSyncWait !== 'function') return false;
  try {
    const res = await plugin.skipSubtitleSyncWait();
    return Boolean(res?.ok ?? true);
  } catch {
    return false;
  }
}

export async function manageNativeSubtitleModel(
  action: 'status' | 'download' | 'cancel' | 'delete',
  options?: {
    model?: SubtitleLocalModel;
    precision?: SenseVoicePrecision;
    quant?: OpenAsrQuant;
    customUrl?: string;
    githubRepo?: string;
  }
): Promise<NativeSubtitleModelState | null> {
  const plugin = getNativeBrowserPlugin();
  if (!plugin || typeof plugin.manageSubtitleModel !== 'function') return null;
  try {
    const res = await plugin.manageSubtitleModel({
      action,
      ...(options?.model ? { model: options.model } : {}),
      ...(options?.precision ? { precision: options.precision } : {}),
      ...(options?.quant ? { quant: options.quant } : {}),
      ...(options?.customUrl ? { customUrl: options.customUrl } : {}),
      ...(options?.githubRepo ? { githubRepo: options.githubRepo } : {}),
    });
    if (!res) return null;
    const dlPrecRaw = typeof res.downloadingPrecision === 'string' ? res.downloadingPrecision : '';
    const downloadingPrecision: 'int8' | 'fp32' | '' =
      dlPrecRaw === 'fp32' ? 'fp32' : dlPrecRaw === 'int8' ? 'int8' : '';
    const dlVarRaw = typeof res.downloadingVariant === 'string' ? res.downloadingVariant : '';
    const downloadingVariant: 'official' | 'anime_ja' | '' =
      dlVarRaw === 'anime_ja' ? 'anime_ja' : dlVarRaw === 'official' ? 'official' : '';
    const dlQuantRaw = typeof res.openAsrDownloadingQuant === 'string' ? res.openAsrDownloadingQuant : '';
    const openAsrDownloadingQuant: OpenAsrQuant | '' =
      dlQuantRaw === 'q4_k' || dlQuantRaw === 'q8_0' || dlQuantRaw === 'fp16' ? dlQuantRaw : '';
    return {
      androidSdk: typeof res.androidSdk === 'number' ? Math.round(res.androidSdk) : 0,
      androidRelease: typeof res.androidRelease === 'string' ? res.androidRelease : '',
      sherpaAvailable: Boolean(res.sherpaAvailable),
      downloaded: Boolean(res.downloaded),
      downloading: Boolean(res.downloading),
      progress:
        typeof res.progress === 'number' && Number.isFinite(res.progress)
          ? Math.max(0, Math.min(100, Math.round(res.progress)))
          : 0,
      status: typeof res.status === 'string' ? res.status : '',
      sizeBytes:
        typeof res.sizeBytes === 'number' && Number.isFinite(res.sizeBytes)
          ? Math.max(0, Math.round(res.sizeBytes))
          : 0,
      int8Downloaded: Boolean(res.int8Downloaded ?? res.downloaded),
      fp32Downloaded: Boolean(res.fp32Downloaded),
      int8SizeBytes:
        typeof res.int8SizeBytes === 'number' && Number.isFinite(res.int8SizeBytes)
          ? Math.max(0, Math.round(res.int8SizeBytes))
          : 0,
      fp32SizeBytes:
        typeof res.fp32SizeBytes === 'number' && Number.isFinite(res.fp32SizeBytes)
          ? Math.max(0, Math.round(res.fp32SizeBytes))
          : 0,
      downloadingPrecision,
      downloadingVariant,
      animeInt8Downloaded: Boolean(res.animeInt8Downloaded),
      animeFp32Downloaded: Boolean(res.animeFp32Downloaded),
      animeInt8SizeBytes:
        typeof res.animeInt8SizeBytes === 'number' && Number.isFinite(res.animeInt8SizeBytes)
          ? Math.max(0, Math.round(res.animeInt8SizeBytes))
          : 0,
      animeFp32SizeBytes:
        typeof res.animeFp32SizeBytes === 'number' && Number.isFinite(res.animeFp32SizeBytes)
          ? Math.max(0, Math.round(res.animeFp32SizeBytes))
          : 0,
      openAsrAvailable: Boolean(res.openAsrAvailable),
      ...(typeof res.openAsrLoadError === 'string' && res.openAsrLoadError
        ? { openAsrLoadError: res.openAsrLoadError }
        : {}),
      openAsrDownloaded: Boolean(res.openAsrDownloaded),
      openAsrQ4kDownloaded: Boolean(res.openAsrQ4kDownloaded),
      openAsrQ80Downloaded: Boolean(res.openAsrQ80Downloaded),
      openAsrFp16Downloaded: Boolean(res.openAsrFp16Downloaded),
      openAsrQ4kSizeBytes:
        typeof res.openAsrQ4kSizeBytes === 'number' && Number.isFinite(res.openAsrQ4kSizeBytes)
          ? Math.max(0, Math.round(res.openAsrQ4kSizeBytes))
          : 0,
      openAsrQ80SizeBytes:
        typeof res.openAsrQ80SizeBytes === 'number' && Number.isFinite(res.openAsrQ80SizeBytes)
          ? Math.max(0, Math.round(res.openAsrQ80SizeBytes))
          : 0,
      openAsrFp16SizeBytes:
        typeof res.openAsrFp16SizeBytes === 'number' && Number.isFinite(res.openAsrFp16SizeBytes)
          ? Math.max(0, Math.round(res.openAsrFp16SizeBytes))
          : 0,
      openAsrDownloading: Boolean(res.openAsrDownloading),
      openAsrProgress:
        typeof res.openAsrProgress === 'number' && Number.isFinite(res.openAsrProgress)
          ? Math.max(0, Math.min(100, Math.round(res.openAsrProgress)))
          : 0,
      openAsrStatus: typeof res.openAsrStatus === 'string' ? res.openAsrStatus : '',
      openAsrDownloadingQuant,
      openAsrSizeBytes:
        typeof res.openAsrSizeBytes === 'number' && Number.isFinite(res.openAsrSizeBytes)
          ? Math.max(0, Math.round(res.openAsrSizeBytes))
          : 0,
      ...(typeof res.openAsrArch === 'string' && res.openAsrArch
        ? { openAsrArch: res.openAsrArch }
        : {}),
      ...(typeof res.openAsrThreads === 'number' &&
      Number.isFinite(res.openAsrThreads) &&
      res.openAsrThreads > 0
        ? { openAsrThreads: Math.round(res.openAsrThreads) }
        : {}),
      ...(typeof res.openAsrLastInferMs === 'number' &&
      Number.isFinite(res.openAsrLastInferMs) &&
      res.openAsrLastInferMs > 0
        ? { openAsrLastInferMs: Math.round(res.openAsrLastInferMs) }
        : {}),
      ...(typeof res.openAsrLastAvgRtf === 'number' &&
      Number.isFinite(res.openAsrLastAvgRtf) &&
      res.openAsrLastAvgRtf > 0
        ? { openAsrLastAvgRtf: res.openAsrLastAvgRtf }
        : {}),
      tinyAsrAvailable: Boolean(res.tinyAsrAvailable),
      tinyAsrDownloaded: Boolean(res.tinyAsrDownloaded),
      tinyAsrDownloading: Boolean(res.tinyAsrDownloading),
      tinyAsrProgress:
        typeof res.tinyAsrProgress === 'number' && Number.isFinite(res.tinyAsrProgress)
          ? Math.max(0, Math.min(100, Math.round(res.tinyAsrProgress)))
          : 0,
      tinyAsrStatus: typeof res.tinyAsrStatus === 'string' ? res.tinyAsrStatus : '',
      tinyAsrSizeBytes:
        typeof res.tinyAsrSizeBytes === 'number' && Number.isFinite(res.tinyAsrSizeBytes)
          ? Math.max(0, Math.round(res.tinyAsrSizeBytes))
          : 0,
      ...(typeof res.tinyAsrArch === 'string' && res.tinyAsrArch
        ? { tinyAsrArch: res.tinyAsrArch }
        : {}),
      ...(typeof res.tinyAsrThreads === 'number' &&
      Number.isFinite(res.tinyAsrThreads) &&
      res.tinyAsrThreads > 0
        ? { tinyAsrThreads: Math.round(res.tinyAsrThreads) }
        : {}),
      ...(typeof res.tinyAsrLastInferMs === 'number' &&
      Number.isFinite(res.tinyAsrLastInferMs) &&
      res.tinyAsrLastInferMs > 0
        ? { tinyAsrLastInferMs: Math.round(res.tinyAsrLastInferMs) }
        : {}),
      ...(typeof res.tinyAsrLastAvgRtf === 'number' &&
      Number.isFinite(res.tinyAsrLastAvgRtf) &&
      res.tinyAsrLastAvgRtf > 0
        ? { tinyAsrLastAvgRtf: res.tinyAsrLastAvgRtf }
        : {}),
      ...(typeof res.activeProvider === 'string' && res.activeProvider
        ? { activeProvider: res.activeProvider }
        : {}),
      ...(typeof res.activeThreads === 'number' && Number.isFinite(res.activeThreads) && res.activeThreads > 0
        ? { activeThreads: Math.round(res.activeThreads) }
        : {}),
      ...(typeof res.lastInferMs === 'number' && Number.isFinite(res.lastInferMs) && res.lastInferMs > 0
        ? { lastInferMs: Math.round(res.lastInferMs) }
        : {}),
      ...(typeof res.lastAvgRtf === 'number' && Number.isFinite(res.lastAvgRtf) && res.lastAvgRtf > 0
        ? { lastAvgRtf: res.lastAvgRtf }
        : {}),
      ...(typeof res.deviceRamMb === 'number' && Number.isFinite(res.deviceRamMb) && res.deviceRamMb > 0
        ? { deviceRamMb: Math.round(res.deviceRamMb) }
        : {}),
      ...(typeof res.lowRamForFp32 === 'boolean' ? { lowRamForFp32: res.lowRamForFp32 } : {}),
    };
  } catch {
    return null;
  }
}

export interface NativeAsrControlResult {
  updated: boolean;
  model?: SubtitleLocalModel;
  precision?: SenseVoicePrecision;
  openAsrQuant?: OpenAsrQuant;
  syncOffsetMs?: number;
  asrLanguage?: AsrLanguage;
  vadMode?: AsrVadMode;
  syncStrategy?: AsrSyncStrategy;
  subtitleEnabled?: boolean;
  enginePref?: 'auto' | 'local' | 'cloud';
  subtitleMode?: 'bilingual' | 'zh' | 'ja';
  subtitleFontSize?: 'sm' | 'md' | 'lg';
  karaokeEnabled?: boolean;
  openWebPanel?: boolean;
}

export function isNativeAsrControlAvailable(): boolean {
  const plugin = getNativeBrowserPlugin();
  return Boolean(plugin && typeof plugin.openNativeAsrControl === 'function');
}

export async function openNativeAsrControlPanel(options?: {
  model?: SubtitleLocalModel;
  precision?: SenseVoicePrecision;
  openAsrQuant?: OpenAsrQuant;
  syncOffsetMs?: number;
  asrLanguage?: AsrLanguage;
  vadMode?: AsrVadMode;
  syncStrategy?: AsrSyncStrategy;
  githubRepo?: string;
  subtitleEnabled?: boolean;
  enginePref?: 'auto' | 'local' | 'cloud';
  subtitleMode?: 'bilingual' | 'zh' | 'ja';
  subtitleFontSize?: 'sm' | 'md' | 'lg';
  karaokeEnabled?: boolean;
}): Promise<NativeAsrControlResult | null> {
  const plugin = getNativeBrowserPlugin();
  if (!plugin || typeof plugin.openNativeAsrControl !== 'function') {
    return null;
  }
  try {
    const res = await plugin.openNativeAsrControl({
      ...(options?.model ? { model: options.model } : {}),
      ...(options?.precision ? { precision: options.precision } : {}),
      ...(options?.openAsrQuant ? { openAsrQuant: options.openAsrQuant } : {}),
      ...(typeof options?.syncOffsetMs === 'number' ? { syncOffsetMs: options.syncOffsetMs } : {}),
      ...(options?.asrLanguage ? { asrLanguage: options.asrLanguage } : {}),
      ...(options?.vadMode ? { vadMode: options.vadMode } : {}),
      ...(options?.syncStrategy ? { syncStrategy: options.syncStrategy } : {}),
      ...(options?.githubRepo ? { githubRepo: options.githubRepo } : {}),
      ...(typeof options?.subtitleEnabled === 'boolean' ? { subtitleEnabled: options.subtitleEnabled } : {}),
      ...(options?.enginePref ? { enginePref: options.enginePref } : {}),
      ...(options?.subtitleMode ? { subtitleMode: options.subtitleMode } : {}),
      ...(options?.subtitleFontSize ? { subtitleFontSize: options.subtitleFontSize } : {}),
      ...(typeof options?.karaokeEnabled === 'boolean' ? { karaokeEnabled: options.karaokeEnabled } : {}),
    });
    if (!res) return null;
    return {
      updated: Boolean(res.updated),
      ...(res.model ? { model: res.model } : {}),
      ...(res.precision ? { precision: res.precision } : {}),
      ...(res.openAsrQuant ? { openAsrQuant: res.openAsrQuant } : {}),
      ...(typeof res.syncOffsetMs === 'number' && Number.isFinite(res.syncOffsetMs)
        ? { syncOffsetMs: Math.max(-2000, Math.min(2000, Math.round(res.syncOffsetMs))) }
        : {}),
      ...(res.asrLanguage ? { asrLanguage: res.asrLanguage } : {}),
      ...(res.vadMode ? { vadMode: res.vadMode } : {}),
      ...(res.syncStrategy ? { syncStrategy: res.syncStrategy } : {}),
      ...(typeof res.subtitleEnabled === 'boolean' ? { subtitleEnabled: res.subtitleEnabled } : {}),
      ...(res.enginePref ? { enginePref: res.enginePref } : {}),
      ...(res.subtitleMode ? { subtitleMode: res.subtitleMode } : {}),
      ...(res.subtitleFontSize ? { subtitleFontSize: res.subtitleFontSize } : {}),
      ...(typeof res.karaokeEnabled === 'boolean' ? { karaokeEnabled: res.karaokeEnabled } : {}),
      ...(res.openWebPanel ? { openWebPanel: true } : {}),
    };
  } catch {
    return null;
  }
}

export interface NativeComposePlayerOptions {
  url: string;
  title?: string;
  headers?: Record<string, string>;
  startPositionMs?: number;
  isHls?: boolean;
  subtitleEnabled?: boolean;
  subtitleMode?: 'bilingual' | 'zh' | 'ja';
  subtitleFontSize?: 'sm' | 'md' | 'lg';
  karaokeEnabled?: boolean;
  enginePref?: 'auto' | 'local' | 'cloud';
  cloudProvider?: 'free_cloud' | 'custom_backend';
  cloudEndpoint?: string;
  model?: SubtitleLocalModel;
  precision?: SenseVoicePrecision;
  tinyDecodeMode?: TinyAsrDecodeMode;
  openAsrQuant?: OpenAsrQuant;
  asrLanguage?: AsrLanguage;
  vadMode?: AsrVadMode;
  syncStrategy?: AsrSyncStrategy;
  syncOffsetMs?: number;
  githubRepo?: string;
}

export interface NativeComposePlayerResult {
  closed: boolean;
  updated: boolean;
  positionMs?: number;
  subtitleEnabled?: boolean;
  subtitleMode?: 'bilingual' | 'zh' | 'ja';
  subtitleFontSize?: 'sm' | 'md' | 'lg';
  karaokeEnabled?: boolean;
  model?: SubtitleLocalModel;
  precision?: SenseVoicePrecision;
  openAsrQuant?: OpenAsrQuant;
  asrLanguage?: AsrLanguage;
  vadMode?: AsrVadMode;
  syncStrategy?: AsrSyncStrategy;
  syncOffsetMs?: number;
}

export interface NativeStoreSyncResult {
  synced: boolean;
  workspaceCount: number;
  siteCount: number;
  historyCount: number;
  memoryCount: number;
}

export async function syncNativeStoreSnapshot(options: {
  workspacesJson?: string;
  activeWorkspaceId?: string;
  watchHistoryJson?: string;
  tagColorsJson?: string;
  siteMemoryJson?: string;
  updateRepo?: string;
  githubClientId?: string;
  githubToken?: string;
  githubRefreshToken?: string;
  githubUserLogin?: string;
  githubUserName?: string;
}): Promise<NativeStoreSyncResult | null> {
  const plugin = getNativeBrowserPlugin();
  if (!plugin || typeof plugin.syncNativeStoreSnapshot !== 'function') {
    return null;
  }
  try {
    const res = await plugin.syncNativeStoreSnapshot(options);
    if (!res?.synced) return null;
    return {
      synced: true,
      workspaceCount: typeof res.workspaceCount === 'number' ? res.workspaceCount : 0,
      siteCount: typeof res.siteCount === 'number' ? res.siteCount : 0,
      historyCount: typeof res.historyCount === 'number' ? res.historyCount : 0,
      memoryCount: typeof res.memoryCount === 'number' ? res.memoryCount : 0,
    };
  } catch {
    return null;
  }
}

export async function readNativeStoreSnapshot(): Promise<{
  workspacesJson: string;
  activeWorkspaceId: string;
  watchHistoryJson: string;
  tagColorsJson: string;
  siteMemoryJson: string;
  updateRepo: string;
  githubClientId: string;
  githubToken: string;
  githubRefreshToken: string;
  githubUserLogin: string;
  githubUserName: string;
} | null> {
  const plugin = getNativeBrowserPlugin();
  if (!plugin || typeof plugin.readNativeStoreSnapshot !== 'function') {
    return null;
  }
  try {
    const res = await plugin.readNativeStoreSnapshot();
    if (!res?.ok) return null;
    return {
      workspacesJson: res.workspacesJson || '',
      activeWorkspaceId: res.activeWorkspaceId || '',
      watchHistoryJson: res.watchHistoryJson || '',
      tagColorsJson: res.tagColorsJson || '',
      siteMemoryJson: res.siteMemoryJson || '',
      updateRepo: res.updateRepo || '',
      githubClientId: res.githubClientId || '',
      githubToken: res.githubToken || '',
      githubRefreshToken: res.githubRefreshToken || '',
      githubUserLogin: res.githubUserLogin || '',
      githubUserName: res.githubUserName || '',
    };
  } catch {
    return null;
  }
}

export function isNativeMainShellAvailable(): boolean {
  const plugin = getNativeBrowserPlugin();
  return Boolean(plugin && typeof plugin.openNativeMainShell === 'function');
}

export async function openNativeMainShell(): Promise<boolean> {
  const plugin = getNativeBrowserPlugin();
  if (!plugin || typeof plugin.openNativeMainShell !== 'function') {
    return false;
  }
  try {
    const res = await plugin.openNativeMainShell();
    return Boolean(res?.opened);
  } catch {
    return false;
  }
}

export function isNativeComposePlayerAvailable(): boolean {
  const plugin = getNativeBrowserPlugin();
  return Boolean(plugin && typeof plugin.openNativeComposePlayer === 'function');
}

export async function openNativeComposePlayer(
  options: NativeComposePlayerOptions
): Promise<NativeComposePlayerResult | null> {
  const plugin = getNativeBrowserPlugin();
  if (!plugin || typeof plugin.openNativeComposePlayer !== 'function') {
    return null;
  }
  const cleanUrl = (options.url || '').trim();
  if (!cleanUrl) return null;
  try {
    const headersJson =
      options.headers && Object.keys(options.headers).length > 0
        ? JSON.stringify(options.headers)
        : undefined;
    const res = await plugin.openNativeComposePlayer({
      url: cleanUrl,
      ...(options.title ? { title: options.title } : {}),
      ...(headersJson ? { headersJson } : {}),
      ...(typeof options.startPositionMs === 'number' && options.startPositionMs > 0
        ? { startPositionMs: Math.round(options.startPositionMs) }
        : {}),
      ...(typeof options.isHls === 'boolean' ? { isHls: options.isHls } : {}),
      ...(typeof options.subtitleEnabled === 'boolean'
        ? { subtitleEnabled: options.subtitleEnabled }
        : {}),
      ...(options.subtitleMode ? { subtitleMode: options.subtitleMode } : {}),
      ...(options.subtitleFontSize ? { subtitleFontSize: options.subtitleFontSize } : {}),
      ...(typeof options.karaokeEnabled === 'boolean'
        ? { karaokeEnabled: options.karaokeEnabled }
        : {}),
      ...(options.enginePref ? { enginePref: options.enginePref } : {}),
      ...(options.cloudProvider ? { cloudProvider: options.cloudProvider } : {}),
      ...(options.cloudEndpoint ? { cloudEndpoint: options.cloudEndpoint } : {}),
      ...(options.model ? { model: options.model } : {}),
      ...(options.precision ? { precision: options.precision } : {}),
      ...(options.tinyDecodeMode ? { tinyDecodeMode: options.tinyDecodeMode } : {}),
      ...(options.openAsrQuant ? { openAsrQuant: options.openAsrQuant } : {}),
      ...(options.asrLanguage ? { asrLanguage: options.asrLanguage } : {}),
      ...(options.vadMode ? { vadMode: options.vadMode } : {}),
      ...(options.syncStrategy ? { syncStrategy: options.syncStrategy } : {}),
      ...(typeof options.syncOffsetMs === 'number' ? { syncOffsetMs: options.syncOffsetMs } : {}),
      ...(options.githubRepo ? { githubRepo: options.githubRepo } : {}),
    });
    if (!res) return null;
    return {
      closed: Boolean(res.closed ?? true),
      updated: Boolean(res.updated),
      ...(typeof res.positionMs === 'number' && Number.isFinite(res.positionMs)
        ? { positionMs: Math.max(0, Math.round(res.positionMs)) }
        : {}),
      ...(typeof res.subtitleEnabled === 'boolean' ? { subtitleEnabled: res.subtitleEnabled } : {}),
      ...(res.subtitleMode ? { subtitleMode: res.subtitleMode } : {}),
      ...(res.subtitleFontSize ? { subtitleFontSize: res.subtitleFontSize } : {}),
      ...(typeof res.karaokeEnabled === 'boolean' ? { karaokeEnabled: res.karaokeEnabled } : {}),
      ...(res.model ? { model: res.model } : {}),
      ...(res.precision ? { precision: res.precision } : {}),
      ...(res.openAsrQuant ? { openAsrQuant: res.openAsrQuant } : {}),
      ...(res.asrLanguage ? { asrLanguage: res.asrLanguage } : {}),
      ...(res.vadMode ? { vadMode: res.vadMode } : {}),
      ...(res.syncStrategy ? { syncStrategy: res.syncStrategy } : {}),
      ...(typeof res.syncOffsetMs === 'number' && Number.isFinite(res.syncOffsetMs)
        ? { syncOffsetMs: Math.max(-2000, Math.min(2000, Math.round(res.syncOffsetMs))) }
        : {}),
    };
  } catch {
    return null;
  }
}

export interface NativeWebViewFetchResult {
  status: number;
  url?: string;
  contentType?: string;
  contentRange?: string;
  acceptRanges?: string;
  data: string;
  error?: string;
}

export function isNativeWebViewFetchAvailable(): boolean {
  const plugin = getNativeBrowserPlugin();
  return Boolean(plugin && typeof plugin.webViewFetch === 'function');
}

export async function nativeWebViewFetch(options: {
  url: string;
  baseUrl?: string;
  userAgent?: string;
  range?: string;
  responseType?: 'text' | 'arraybuffer';
  timeoutMs?: number;
}): Promise<NativeWebViewFetchResult | null> {
  const plugin = getNativeBrowserPlugin();
  if (!plugin || typeof plugin.webViewFetch !== 'function') return null;
  try {
    const res = await plugin.webViewFetch({
      url: options.url,
      ...(options.baseUrl ? { baseUrl: options.baseUrl } : {}),
      ...(options.userAgent ? { userAgent: options.userAgent } : {}),
      ...(options.range ? { range: options.range } : {}),
      responseType: options.responseType || 'text',
      timeoutMs: options.timeoutMs ?? 15000,
    });
    if (!res) return null;
    return {
      status: Number(res.status) || 0,
      url: res.url || options.url,
      contentType: res.contentType || '',
      ...(res.contentRange ? { contentRange: res.contentRange } : {}),
      ...(res.acceptRanges ? { acceptRanges: res.acceptRanges } : {}),
      data: typeof res.data === 'string' ? res.data : '',
      ...(res.error ? { error: res.error } : {}),
    };
  } catch (err) {
    return {
      status: 0,
      url: options.url,
      data: '',
      error: err instanceof Error ? err.message : 'webview_fetch_failed',
    };
  }
}

export async function setNativeFloatingPipMode(options: {
  mode: 'docked' | 'overlay';
  dockRect?: NativeDockRect;
  overlayWidthDp?: number;
}): Promise<boolean> {
  const plugin = getNativeBrowserPlugin();
  if (!plugin || typeof plugin.setFloatingPipMode !== 'function') return false;
  try {
    const res = await plugin.setFloatingPipMode({
      mode: options.mode,
      ...(options.dockRect ? options.dockRect : {}),
      ...(typeof options.overlayWidthDp === 'number'
        ? { overlayWidthDp: Math.max(164, Math.min(480, Math.round(options.overlayWidthDp))) }
        : {}),
    });
    return Boolean(res?.ok);
  } catch {
    return false;
  }
}

export function updateNativeFloatingPipBounds(rect: NativeDockRect): void {
  const plugin = getNativeBrowserPlugin();
  if (!plugin || typeof plugin.updateFloatingPipBounds !== 'function') return;
  try {
    void plugin.updateFloatingPipBounds(rect);
  } catch {
    // ignore transient bounds updates
  }
}

export async function controlNativeFloatingPip(
  action: 'play' | 'pause' | 'toggle' | 'seek',
  positionMs?: number
): Promise<boolean> {
  const plugin = getNativeBrowserPlugin();
  if (!plugin || typeof plugin.controlFloatingPip !== 'function') return false;
  try {
    const res = await plugin.controlFloatingPip({
      action,
      ...(typeof positionMs === 'number' && Number.isFinite(positionMs)
        ? { positionMs: Math.max(0, Math.round(positionMs)) }
        : {}),
    });
    return Boolean(res?.ok);
  } catch {
    return false;
  }
}

export async function revealNativeFloatingPip(options?: {
  muted?: boolean;
  positionMs?: number;
  skipSeek?: boolean;
  launchSeq?: number;
}): Promise<boolean> {
  const plugin = getNativeBrowserPlugin();
  if (!plugin || typeof plugin.revealFloatingPip !== 'function') return false;
  try {
    const res = await plugin.revealFloatingPip({
      ...(typeof options?.muted === 'boolean' ? { muted: options.muted } : {}),
      ...(typeof options?.positionMs === 'number' && Number.isFinite(options.positionMs)
        ? { positionMs: Math.max(0, Math.round(options.positionMs)) }
        : {}),
      ...(typeof options?.skipSeek === 'boolean' ? { skipSeek: options.skipSeek } : {}),
      ...(typeof options?.launchSeq === 'number' && Number.isFinite(options.launchSeq)
        ? { launchSeq: Math.max(0, Math.round(options.launchSeq)) }
        : {}),
    });
    return Boolean(res?.ok);
  } catch {
    return false;
  }
}

export async function setNativeFloatingPipMuted(muted: boolean): Promise<boolean> {
  const plugin = getNativeBrowserPlugin();
  if (!plugin || typeof plugin.setFloatingPipMuted !== 'function') return false;
  try {
    const res = await plugin.setFloatingPipMuted({ muted });
    return Boolean(res?.ok);
  } catch {
    return false;
  }
}

export async function requestNativeOverlayPermission(): Promise<{ canDrawOverlays: boolean }> {
  const plugin = getNativeBrowserPlugin();
  if (!plugin || typeof plugin.requestOverlayPermission !== 'function') {
    return { canDrawOverlays: false };
  }
  try {
    const res = await plugin.requestOverlayPermission();
    return { canDrawOverlays: Boolean(res?.canDrawOverlays) };
  } catch {
    return { canDrawOverlays: false };
  }
}

export function isNativeSubtitleTranscribeAvailable(): boolean {
  const plugin = getNativeBrowserPlugin();
  return Boolean(plugin && typeof plugin.transcribeSubtitlePcm === 'function');
}

export async function transcribeNativeSubtitlePcm(options: {
  pcmBase64: string;
  enginePref?: 'auto' | 'local' | 'cloud';
  cloudProvider?: 'free_cloud' | 'custom_backend';
  cloudEndpoint?: string;
  prevContext?: string;
  localModel?: SubtitleLocalModel;
  senseVoicePrecision?: SenseVoicePrecision;
  tinyAsrDecodeMode?: TinyAsrDecodeMode;
  openAsrQuant?: OpenAsrQuant;
  asrLanguage?: AsrLanguage;
  asrUseItn?: boolean;
  asrThreads?: number;
}): Promise<{
  ja: string;
  zh: string;
  engine?: string;
  error?: string;
} | null> {
  const plugin = getNativeBrowserPlugin();
  if (!plugin || typeof plugin.transcribeSubtitlePcm !== 'function') return null;
  try {
    const res = await plugin.transcribeSubtitlePcm(options);
    if (!res) return null;
    return {
      ja: typeof res.ja === 'string' ? res.ja : '',
      zh: typeof res.zh === 'string' ? res.zh : '',
      engine: typeof res.engine === 'string' ? res.engine : undefined,
      error: typeof res.error === 'string' ? res.error : undefined,
    };
  } catch {
    return null;
  }
}

export async function startNativeFloatingPip(options: {
  url: string;
  streamType?: 'hls' | 'mp4' | 'dash';
  title?: string;
  referer?: string;
  origin?: string;
  pageUrl?: string;
  userAgent?: string;
  cookie?: string;
  muted?: boolean;
  startPositionMs?: number;
  widthDp?: number;
  warmup?: boolean;
  mode?: 'docked' | 'overlay';
  allowDockMode?: boolean;
  dockRect?: NativeDockRect;
  useProxy?: boolean;
}): Promise<NativeFloatingPipResult> {
  const trimmedUrl = (options.url || '').trim();
  try {
    const parsed = new URL(trimmedUrl);
    if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') {
      return {
        started: false,
        needsPermission: false,
        canDrawOverlays: false,
        error: '仅支持 http/https 视频流地址',
      };
    }
  } catch {
    return {
      started: false,
      needsPermission: false,
      canDrawOverlays: false,
      error: '视频流地址格式无效',
    };
  }

  const plugin = getNativeBrowserPlugin();
  if (!plugin || typeof plugin.startFloatingPip !== 'function') {
    return {
      started: false,
      needsPermission: false,
      canDrawOverlays: false,
      error: '当前版本暂不支持手机桌面最上层悬浮窗，请更新 APK 后重试',
    };
  }

  try {
    const res = await plugin.startFloatingPip({
      url: trimmedUrl,
      ...(options.streamType ? { streamType: options.streamType } : {}),
      title: options.title || '悬浮试播',
      ...(options.referer ? { referer: options.referer } : {}),
      ...(options.origin ? { origin: options.origin } : {}),
      ...(options.pageUrl ? { pageUrl: options.pageUrl } : {}),
      ...(options.userAgent ? { userAgent: options.userAgent } : {}),
      ...(options.cookie ? { cookie: options.cookie } : {}),
      muted: Boolean(options.muted),
      startPositionMs: Math.max(0, Math.round(options.startPositionMs || 0)),
      widthDp: Math.max(164, Math.min(480, Math.round(options.widthDp || 250))),
      warmup: Boolean(options.warmup),
      ...(options.mode ? { mode: options.mode } : {}),
      ...(typeof options.allowDockMode === 'boolean' ? { allowDockMode: options.allowDockMode } : {}),
      ...(options.dockRect ? options.dockRect : {}),
      useProxy: options.useProxy !== false,
    });
    return {
      started: Boolean(res?.started),
      needsPermission: Boolean(res?.needsPermission),
      canDrawOverlays: Boolean(res?.canDrawOverlays),
      ...(typeof res?.launchSeq === 'number' && Number.isFinite(res.launchSeq)
        ? { launchSeq: Math.max(0, Math.round(res.launchSeq)) }
        : {}),
    };
  } catch (err) {
    return {
      started: false,
      needsPermission: false,
      canDrawOverlays: true,
      error: err instanceof Error ? err.message : '启动手机悬浮窗失败',
    };
  }
}

export async function stopNativeFloatingPip(): Promise<{ muted?: boolean; positionMs?: number }> {
  const plugin = getNativeBrowserPlugin();
  if (!plugin || typeof plugin.stopFloatingPip !== 'function') return {};
  try {
    const res = await plugin.stopFloatingPip();
    return {
      ...(typeof res?.muted === 'boolean' ? { muted: res.muted } : {}),
      ...(typeof res?.positionMs === 'number' && Number.isFinite(res.positionMs)
        ? { positionMs: Math.max(0, Math.round(res.positionMs)) }
        : {}),
    };
  } catch {
    return {};
  }
}

export async function configureNativeProxy(
  config: Socks5ProxyConfig,
  directHosts: string[] = []
): Promise<boolean> {
  const plugin = getNativeBrowserPlugin();
  if (!plugin || typeof plugin.configureProxy !== 'function') return false;
  try {
    const res = await plugin.configureProxy({
      enabled: Boolean(config.enabled),
      host: config.host,
      port: config.port,
      username: config.username || '',
      password: config.password || '',
      directHosts,
    });
    return Boolean(res?.ok);
  } catch {
    return false;
  }
}

export async function testSocks5ProxySmart(config: Socks5ProxyConfig): Promise<ProxyTestResult> {
  const plugin = getNativeBrowserPlugin();
  if (plugin && typeof plugin.testProxy === 'function') {
    try {
      const res = await plugin.testProxy({
        host: config.host,
        port: config.port,
        username: config.username || '',
        password: config.password || '',
        timeoutMs: 5000,
      });
      if (res) return res;
    } catch (err) {
      return {
        ok: false,
        message: err instanceof Error ? err.message : '代理测试失败',
      };
    }
  }

  if (typeof window !== 'undefined' && Boolean((window as CapacitorWindow).Capacitor?.isNativePlatform?.())) {
    return {
      ok: false,
      message: '当前 APK 版本暂不支持原生代理测速，请更新至最新安装包',
    };
  }

  try {
    const resp = await fetch(apiUrl('/api/proxy/test'), {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        host: config.host,
        port: config.port,
        username: config.username || '',
        password: config.password || '',
      }),
    });
    const data = (await resp.json().catch(() => null)) as ProxyTestResult | null;
    if (data && typeof data.ok === 'boolean') {
      return data;
    }
    return { ok: false, message: `代理测试服务异常 (HTTP ${resp.status})` };
  } catch (err) {
    return {
      ok: false,
      message: err instanceof Error ? err.message : '无法连接到代理测试接口',
    };
  }
}

export function isNativeProxyHttpAvailable(): boolean {
  const plugin = getNativeBrowserPlugin();
  return Boolean(plugin && typeof plugin.proxyHttpRequest === 'function');
}

export function isNativeLocalProxyAvailable(): boolean {
  const plugin = getNativeBrowserPlugin();
  return Boolean(plugin && typeof plugin.registerLocalStreamProxy === 'function');
}

export async function registerLocalStreamProxy(options: {
  url: string;
  referer?: string;
  origin?: string;
  userAgent?: string;
  cookie?: string;
  useProxy?: boolean;
  fileName?: string;
}): Promise<string | null> {
  const plugin = getNativeBrowserPlugin();
  if (!plugin || typeof plugin.registerLocalStreamProxy !== 'function') return null;
  if (!/^https?:\/\//i.test(options.url)) return null;
  try {
    const res = await plugin.registerLocalStreamProxy({
      url: options.url,
      ...(options.referer ? { referer: options.referer } : {}),
      ...(options.origin ? { origin: options.origin } : {}),
      ...(options.userAgent ? { userAgent: options.userAgent } : {}),
      ...(options.cookie ? { cookie: options.cookie } : {}),
      useProxy: options.useProxy !== false,
      ...(options.fileName ? { fileName: options.fileName } : {}),
    });
    if (res?.ok && typeof res.proxyUrl === 'string' && res.proxyUrl.startsWith('http://127.0.0.1:')) {
      return res.proxyUrl;
    }
    return null;
  } catch {
    return null;
  }
}

export async function nativeProxyHttpRequest(options: {
  url: string;
  method?: string;
  headers?: Record<string, string>;
  data?: string;
  responseType?: 'text' | 'arraybuffer';
  connectTimeout?: number;
  readTimeout?: number;
  followRedirects?: boolean;
  useProxy?: boolean;
}): Promise<{
  status: number;
  url?: string;
  headers?: Record<string, string>;
  data: string;
  proxied?: boolean;
} | null> {
  const plugin = getNativeBrowserPlugin();
  if (!plugin || typeof plugin.proxyHttpRequest !== 'function') return null;
  const res = await plugin.proxyHttpRequest({
    url: options.url,
    method: options.method || 'GET',
    ...(options.headers ? { headers: options.headers } : {}),
    ...(options.data !== undefined ? { data: options.data } : {}),
    responseType: options.responseType || 'text',
    connectTimeout: options.connectTimeout ?? 10000,
    readTimeout: options.readTimeout ?? 15000,
    followRedirects: options.followRedirects !== false,
    useProxy: options.useProxy !== false,
  });
  if (!res) return null;
  return {
    status: res.status,
    url: res.url,
    headers: res.headers || {},
    data: typeof res.data === 'string' ? res.data : '',
    proxied: res.proxied,
  };
}

function isExternalHttpUrl(rawUrl: string): boolean {
  try {
    const parsed = new URL(rawUrl);
    if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') return false;
    const h = parsed.hostname.toLowerCase();
    return h !== 'localhost' && h !== '127.0.0.1' && h !== '::1';
  } catch {
    return false;
  }
}

/**
 * Drop-in proxy-aware fetch helper:
 * - On Android APK with global SOCKS5 enabled and useProxy=true: routes external HTTPS/HTTP
 *   requests through NativeBrowser.proxyHttpRequest (ProxyRouter SOCKS5 tunnel).
 * - On Web or `/api/*` backend requests: attaches X-StreamForge-Proxy header when proxy applies.
 */
export async function proxyAwareFetch(
  input: string | URL,
  init?: RequestInit,
  useProxy: boolean = true
): Promise<Response> {
  const urlStr = typeof input === 'string' ? input : input.toString();
  const effectiveProxy = shouldUseProxyForRequest(useProxy);

  if (effectiveProxy && isExternalHttpUrl(urlStr) && isNativeProxyHttpAvailable()) {
    const reqHeaders: Record<string, string> = {};
    if (init?.headers) {
      if (init.headers instanceof Headers) {
        init.headers.forEach((val, key) => {
          reqHeaders[key] = val;
        });
      } else if (Array.isArray(init.headers)) {
        for (const [k, v] of init.headers) reqHeaders[k] = v;
      } else {
        for (const [k, v] of Object.entries(init.headers)) {
          if (v !== undefined) reqHeaders[k] = String(v);
        }
      }
    }
    let bodyStr: string | undefined;
    if (typeof init?.body === 'string') {
      bodyStr = init.body;
    } else if (init?.body instanceof URLSearchParams) {
      bodyStr = init.body.toString();
    }
    const nativeRes = await nativeProxyHttpRequest({
      url: urlStr,
      method: (init?.method || 'GET').toUpperCase(),
      headers: reqHeaders,
      ...(bodyStr !== undefined ? { data: bodyStr } : {}),
      responseType: 'text',
      followRedirects: init?.redirect !== 'manual',
      useProxy: true,
    });
    if (nativeRes) {
      const respHeaders = new Headers();
      if (nativeRes.headers) {
        for (const [k, v] of Object.entries(nativeRes.headers)) {
          try {
            respHeaders.set(k, String(v));
          } catch {
            // ignore invalid header names
          }
        }
      }
      const noBody = nativeRes.status === 204 || nativeRes.status === 304;
      const response = new Response(noBody ? null : nativeRes.data, {
        status: nativeRes.status || 200,
        headers: respHeaders,
      });
      if (nativeRes.url) {
        Object.defineProperty(response, 'url', { value: nativeRes.url, configurable: true });
      }
      return response;
    }
  }

  const proxyHeaders = buildProxyRequestHeaders(useProxy);
  if (Object.keys(proxyHeaders).length === 0) {
    return fetch(urlStr, init);
  }
  const mergedHeaders = new Headers(init?.headers);
  for (const [k, v] of Object.entries(proxyHeaders)) {
    mergedHeaders.set(k, v);
  }
  return fetch(urlStr, {
    ...init,
    headers: mergedHeaders,
  });
}

/**
 * Sets native Android Activity screen orientation and optional immersive system bars:
 * - 'sensor_landscape' / 'landscape': SCREEN_ORIENTATION_SENSOR_LANDSCAPE (gravity-sensor 90°/270° flip)
 * - 'portrait': SCREEN_ORIENTATION_PORTRAIT
 * - 'auto': SCREEN_ORIENTATION_UNSPECIFIED (restores natural orientation)
 */
export async function setNativeScreenOrientation(
  orientation: 'auto' | 'sensor_landscape' | 'landscape' | 'portrait',
  immersive?: boolean
): Promise<boolean> {
  const plugin = getNativeBrowserPlugin();
  if (!plugin || typeof plugin.setScreenOrientation !== 'function') return false;
  try {
    const res = await plugin.setScreenOrientation({
      orientation,
      ...(typeof immersive === 'boolean' ? { immersive } : {}),
    });
    return Boolean(res?.ok);
  } catch {
    return false;
  }
}

export interface NativeCrashLogItem {
  id?: string;
  timestamp?: string;
  timestampMs?: number;
  source?: string;
  level?: string;
  title?: string;
  message?: string;
  stack?: string;
  thread?: string;
  device?: string;
  appVersion?: string;
}

export async function getNativeCrashLogs(): Promise<{
  logs: NativeCrashLogItem[];
  unreadCount: number;
  deviceSummary: string;
  appVersion: string;
} | null> {
  const plugin = getNativeBrowserPlugin();
  if (!plugin || typeof plugin.getCrashLogs !== 'function') return null;
  try {
    const res = await plugin.getCrashLogs();
    if (!res) return null;
    return {
      logs: Array.isArray(res.logs) ? res.logs : [],
      unreadCount: typeof res.unreadCount === 'number' ? Math.max(0, Math.round(res.unreadCount)) : 0,
      deviceSummary: typeof res.deviceSummary === 'string' ? res.deviceSummary : '',
      appVersion: typeof res.appVersion === 'string' ? res.appVersion : '',
    };
  } catch {
    return null;
  }
}

export async function recordNativeCrashLog(options: {
  source: string;
  level: string;
  title: string;
  message: string;
  stack?: string;
  thread?: string;
}): Promise<boolean> {
  const plugin = getNativeBrowserPlugin();
  if (!plugin || typeof plugin.recordCrashLog !== 'function') return false;
  try {
    const res = await plugin.recordCrashLog(options);
    return Boolean(res?.ok ?? true);
  } catch {
    return false;
  }
}

export async function clearNativeCrashLogs(): Promise<boolean> {
  const plugin = getNativeBrowserPlugin();
  if (!plugin || typeof plugin.clearCrashLogs !== 'function') return false;
  try {
    const res = await plugin.clearCrashLogs();
    return Boolean(res?.ok ?? true);
  } catch {
    return false;
  }
}

export async function markNativeCrashLogsRead(): Promise<boolean> {
  const plugin = getNativeBrowserPlugin();
  if (!plugin || typeof plugin.markCrashLogsRead !== 'function') return false;
  try {
    const res = await plugin.markCrashLogsRead();
    return Boolean(res?.ok ?? true);
  } catch {
    return false;
  }
}




