import type {
  SiteStreamLinkProfile,
  StreamLinkStrategy,
  StreamLinkType,
} from '../types/cloudstream.ts';

export interface StreamLinkAnalysis {
  type: StreamLinkType;
  strategy: StreamLinkStrategy;
  /** Plain-language short label suitable for badges */
  label: string;
  /** Plain-language concise explanation of the classification */
  reason: string;
  /** Normalized CDN hostname (no query, no token) */
  streamHost?: string;
  /** Detected volatile signature/expiry parameter keys (keys only, never values) */
  signatureKeys: string[];
  /** Explicit ISO expiry timestamp if parsed from URL */
  expiresAt?: string;
  /** Estimated TTL in seconds if explicit expiry was parsed relative to nowMs */
  ttlSeconds?: number;
  requiresReferer: boolean;
  requiresCookie: boolean;
}

export interface AnalyzeStreamLinkInput {
  streamUrl: string;
  referer?: string;
  origin?: string;
  hasCookie?: boolean;
  requiresChallenge?: boolean;
  captureMethod?: string;
  lastSource?: 'direct' | 'silent_sniff' | 'browser_verify';
  nowMs?: number;
}

const EXPIRY_PARAM_KEYS = new Set([
  'exp',
  'expire',
  'expires',
  'e',
  'validto',
  'deadline',
  'x-amz-expires',
  'x-goog-expires',
  'se',
]);

const SIGNATURE_PARAM_KEYS = new Set([
  'token',
  'sign',
  'sig',
  'signature',
  'md5',
  'hash',
  'hmac',
  'hdnts',
  'hdnea',
  'auth',
  'auth_key',
  'auth_token',
  'secure',
  'key',
  'policy',
  'key-pair-id',
  'x-amz-signature',
  'x-amz-credential',
  'x-amz-security-token',
  'x-goog-signature',
  'x-oss-signature',
  'wssecret',
  'wstime',
  'txsecret',
  'txtime',
  't',
  'ts',
  's',
  'st',
  'k',
  'v_sig',
  'm3u8_sig',
]);

const ANTI_BOT_COOKIE_HINT = /cf_clearance|__cf_bm|_cfuvid|phpsessid|session|auth|token/i;

function parseExpiryTimestampMs(rawValue: string, paramKey: string, nowMs: number): number | null {
  const val = rawValue.trim();
  if (!val) return null;

  // Azure/AWS-style relative expiry in seconds (e.g. X-Amz-Expires=3600)
  if ((paramKey === 'x-amz-expires' || paramKey === 'x-goog-expires') && /^\d{2,7}$/.test(val)) {
    const secs = Number(val);
    if (secs > 0 && secs <= 30 * 86400) {
      return nowMs + secs * 1000;
    }
  }

  // Hex Unix epoch (common on wstime / txtime CDNs)
  if (/^[0-9a-f]{8}$/i.test(val) && (paramKey === 'wstime' || paramKey === 'txtime')) {
    const parsedHex = parseInt(val, 16);
    if (parsedHex > 1_500_000_000 && parsedHex < 2_500_000_000) {
      return parsedHex * 1000;
    }
  }

  // Numeric Unix epoch in seconds (10 digits) or milliseconds (13 digits)
  if (/^\d{10}$/.test(val)) {
    const num = Number(val);
    if (num > 1_500_000_000 && num < 4_102_444_800) {
      return num * 1000;
    }
  }
  if (/^\d{13}$/.test(val)) {
    const num = Number(val);
    if (num > 1_500_000_000_000 && num < 4_102_444_800_000) {
      return num;
    }
  }

  // Compact ISO / yyyyMMddTHHmmssZ
  const compact = /^(\d{4})(\d{2})(\d{2})T(\d{2})(\d{2})(\d{2})Z$/i.exec(val);
  if (compact) {
    const iso = `${compact[1]}-${compact[2]}-${compact[3]}T${compact[4]}:${compact[5]}:${compact[6]}Z`;
    const ms = Date.parse(iso);
    if (Number.isFinite(ms)) return ms;
  }

  // Standard ISO date string
  if (/^\d{4}-\d{2}-\d{2}T/.test(val)) {
    const ms = Date.parse(val);
    if (Number.isFinite(ms)) return ms;
  }

  return null;
}

/** Extracts safe hostname from a URL without leaking path tokens or query parameters. */
export function extractSafeStreamHost(rawUrl?: string): string | undefined {
  if (!rawUrl) return undefined;
  try {
    const u = new URL(rawUrl.trim());
    if (u.protocol !== 'http:' && u.protocol !== 'https:') return undefined;
    return u.hostname.toLowerCase().replace(/^www\./, '').slice(0, 120) || undefined;
  } catch {
    return undefined;
  }
}

/**
 * Infers the effective playback container type from both declared type and URL pattern.
 * Fixes cases where sniffed/saved direct binary downloads (e.g. PikPak `/download/?fid=...`,
 * `.mp4`, `.m4v`, `.webm`, `.mov`) were defaulted to `hls`.
 */
export function inferPlaybackStreamType(
  rawUrl?: string,
  declaredType?: string | null
): 'hls' | 'mp4' | 'dash' {
  const url = (rawUrl || '').trim();
  const normalizedDeclared = typeof declaredType === 'string' ? declaredType.trim().toLowerCase() : '';

  const urlLooksDash = /\.mpd(?:[/?#]|$)/i.test(url);
  if (urlLooksDash || normalizedDeclared === 'dash') {
    return 'dash';
  }

  const urlLooksHls =
    /(?:\.m3u8|\/hls\d*\/|\/m3u8\/|\/v\/eyj|(?:playlist|master|index|chunklist)[^/?#]*\.txt|[?&](?:mime|type|format)=?(?:m3u8|hls))(?:[/?#&=]|$)/i.test(
      url
    );
  const urlLooksDirectBinary =
    !urlLooksHls &&
    /(?:\.(?:mp4|m4v|webm|mov|mkv)(?:[/?#]|$)|\/download(?:\/|\?)|\/file\/|[?&]fid=|[?&](?:mime|type|format)=?(?:mp4|webm|video)(?:[&#]|$))/i.test(
      url
    );

  if (urlLooksDirectBinary) {
    return 'mp4';
  }
  if (normalizedDeclared === 'mp4') {
    return urlLooksHls ? 'hls' : 'mp4';
  }
  return 'hls';
}

export function getStreamLinkTypeLabel(type?: StreamLinkType): string {
  if (type === 'static_direct') return '长期直链';
  if (type === 'header_or_cookie') return '需头/Cookie';
  if (type === 'signed_expiring') return '时效签名';
  return '';
}

export function getStreamLinkStrategyLabel(strategy?: StreamLinkStrategy): string {
  if (strategy === 'direct') return '直链秒播';
  if (strategy === 'direct_with_headers') return '带头/Cookie 直播';
  if (strategy === 'silent_sniff') return '到期静默重抓';
  if (strategy === 'browser_verify') return '直跳验证续签';
  return '';
}

export function formatTtlDuration(ttlSeconds?: number): string {
  if (typeof ttlSeconds !== 'number' || !Number.isFinite(ttlSeconds) || ttlSeconds <= 0) return '';
  if (ttlSeconds < 90) return `约 ${Math.max(1, Math.round(ttlSeconds))} 秒`;
  if (ttlSeconds < 5400) return `约 ${Math.round(ttlSeconds / 60)} 分钟`;
  if (ttlSeconds < 172800) return `约 ${(ttlSeconds / 3600).toFixed(ttlSeconds % 3600 === 0 ? 0 : 1)} 小时`;
  return `约 ${Math.round(ttlSeconds / 86400)} 天`;
}

export function formatExpiryStatus(expiresAt?: string, nowMs = Date.now()): {
  expired: boolean;
  label: string;
} | null {
  if (!expiresAt) return null;
  const expMs = Date.parse(expiresAt);
  if (!Number.isFinite(expMs)) return null;
  const diffSec = Math.round((expMs - nowMs) / 1000);
  if (diffSec <= 15) {
    const agoSec = Math.max(0, Math.round((nowMs - expMs) / 1000));
    if (agoSec < 60) return { expired: true, label: '已过期' };
    if (agoSec < 3600) return { expired: true, label: `已过期 ${Math.round(agoSec / 60)} 分钟` };
    if (agoSec < 86400) return { expired: true, label: `已过期 ${Math.round(agoSec / 3600)} 小时` };
    return { expired: true, label: `已过期 ${Math.round(agoSec / 86400)} 天` };
  }
  return { expired: false, label: `有效剩余 ${formatTtlDuration(diffSec)}` };
}

/**
 * Classifies a captured direct playback URL into one of three actionable replay types:
 * 1. `signed_expiring`  — carries volatile signature/auth/expiry tokens (parsed TTL when available)
 * 2. `header_or_cookie` — stable URL requiring Referer/Origin or anti-bot/session Cookie
 * 3. `static_direct`    — clean long-lived direct URL playable without tokens or challenge cookies
 *
 * Strictly privacy-safe: never stores token values, cookies, or full query strings in outputs.
 */
export function analyzeStreamLink(input: AnalyzeStreamLinkInput): StreamLinkAnalysis {
  const nowMs = typeof input.nowMs === 'number' && Number.isFinite(input.nowMs) ? input.nowMs : Date.now();
  const trimmed = (input.streamUrl || '').trim();
  const streamHost = extractSafeStreamHost(trimmed);
  const signatureKeys: string[] = [];
  const seenKeys = new Set<string>();
  let detectedExpiryMs: number | null = null;
  let hasLongTokenInPath = false;
  let hasHdntsPathToken = false;

  try {
    const parsed = new URL(trimmed);

    // Check query parameters
    parsed.searchParams.forEach((value, rawKey) => {
      const lower = rawKey.toLowerCase();
      if (EXPIRY_PARAM_KEYS.has(lower)) {
        if (!seenKeys.has(rawKey)) {
          seenKeys.add(rawKey);
          signatureKeys.push(rawKey);
        }
        const candidateExp = parseExpiryTimestampMs(value, lower, nowMs);
        if (candidateExp !== null && (detectedExpiryMs === null || candidateExp < detectedExpiryMs)) {
          detectedExpiryMs = candidateExp;
        }
        return;
      }
      if (SIGNATURE_PARAM_KEYS.has(lower) || lower === 'wstime' || lower === 'txtime') {
        if (!seenKeys.has(rawKey)) {
          seenKeys.add(rawKey);
          signatureKeys.push(rawKey);
        }
        const maybeHexExp = parseExpiryTimestampMs(value, lower, nowMs);
        if (maybeHexExp !== null && (detectedExpiryMs === null || maybeHexExp < detectedExpiryMs)) {
          detectedExpiryMs = maybeHexExp;
        }
        return;
      }
      // Generic high-entropy long query param heuristic (e.g. ?h=...&m=...)
      if (value.length >= 24 && /^[A-Za-z0-9._~+/=-]+$/.test(value)) {
        if (!seenKeys.has(rawKey)) {
          seenKeys.add(rawKey);
          signatureKeys.push(rawKey);
        }
      }
    });

    // Check signed path segments (Akamai hdnts=/Cloudflare/Nginx secure_link style)
    const path = parsed.pathname || '';
    if (/(?:~|\/)(?:exp|hmac|acl|md5|token|sig|expires)=/i.test(path)) {
      hasHdntsPathToken = true;
      const expMatch = /(?:exp|expires)=(\d{10,13})/i.exec(path);
      if (expMatch) {
        const expMs = parseExpiryTimestampMs(expMatch[1], 'exp', nowMs);
        if (expMs !== null) detectedExpiryMs = expMs;
      }
      if (!seenKeys.has('path-token')) {
        seenKeys.add('path-token');
        signatureKeys.push('path-token');
      }
    } else if (/\/[A-Za-z0-9_-]{32,}\.(?:m3u8|mp4|mpd)$/i.test(path)) {
      // Very long opaque basename/hash token in path often indicates one-time / rotating token
      hasLongTokenInPath = true;
    } else if (/\/[0-9a-f]{24,}\/[0-9a-f]{10,}\//i.test(path)) {
      hasLongTokenInPath = true;
      if (!seenKeys.has('path-hash')) {
        seenKeys.add('path-hash');
        signatureKeys.push('path-hash');
      }
    } else if (/\/v\/eyJ[A-Za-z0-9_-]{16,}/i.test(path)) {
      // Embedded base64 JWT/payload path (common on expiring CDN relays)
      hasLongTokenInPath = true;
      if (!seenKeys.has('jwt-path')) {
        seenKeys.add('jwt-path');
        signatureKeys.push('jwt-path');
      }
    }
  } catch {
    // non-URL or relative proxy URL — fall back to conservative classification
  }

  const requiresReferer = Boolean(
    (input.referer && /^https?:\/\//i.test(input.referer.trim())) ||
      (input.origin && /^https?:\/\//i.test(input.origin.trim()))
  );
  const requiresCookie = Boolean(
    input.requiresChallenge ||
      input.lastSource === 'browser_verify' ||
      (input.hasCookie && ANTI_BOT_COOKIE_HINT.test(String(input.hasCookie)))
  );

  // Only treat parsed expiry as a meaningful TTL when it's in the future (or within 2 minutes)
  let expiresAt: string | undefined;
  let ttlSeconds: number | undefined;
  if (detectedExpiryMs !== null && Number.isFinite(detectedExpiryMs)) {
    expiresAt = new Date(detectedExpiryMs).toISOString();
    const rawDiffSec = Math.round((detectedExpiryMs - nowMs) / 1000);
    if (rawDiffSec > 0 && rawDiffSec <= 30 * 86400) {
      ttlSeconds = rawDiffSec;
    }
  }

  const isSigned =
    signatureKeys.length > 0 || hasHdntsPathToken || hasLongTokenInPath || Boolean(expiresAt);

  if (isSigned) {
    const keyHint = signatureKeys.slice(0, 3).join('/');
    const ttlHint = formatTtlDuration(ttlSeconds);
    const reasonParts: string[] = [];
    if (keyHint) reasonParts.push(`含 ${keyHint} 签名参数`);
    else reasonParts.push('含动态加密路径令牌');
    if (ttlHint) reasonParts.push(`预计${ttlHint}有效`);
    if (requiresCookie) reasonParts.push('且依赖过盾 Cookie');

    return {
      type: 'signed_expiring',
      strategy: requiresCookie ? 'browser_verify' : 'silent_sniff',
      label: getStreamLinkTypeLabel('signed_expiring'),
      reason: reasonParts.join('，'),
      streamHost,
      signatureKeys: signatureKeys.slice(0, 6),
      expiresAt,
      ttlSeconds,
      requiresReferer,
      requiresCookie,
    };
  }

  if (requiresCookie || requiresReferer) {
    const reasonParts: string[] = [];
    if (requiresCookie) reasonParts.push('需站点验证/会话 Cookie');
    if (requiresReferer) reasonParts.push('需来源 Referer 请求头');
    return {
      type: 'header_or_cookie',
      strategy: requiresCookie ? 'browser_verify' : 'direct_with_headers',
      label: getStreamLinkTypeLabel('header_or_cookie'),
      reason: reasonParts.join(' + '),
      streamHost,
      signatureKeys: [],
      requiresReferer,
      requiresCookie,
    };
  }

  return {
    type: 'static_direct',
    strategy: 'direct',
    label: getStreamLinkTypeLabel('static_direct'),
    reason: '未发现签名参数或验证依赖，可直接重播',
    streamHost,
    signatureKeys: [],
    requiresReferer: false,
    requiresCookie: false,
  };
}

/**
 * Checks whether a saved bound stream URL should skip direct playback immediately
 * because its explicit expiry timestamp has already passed.
 */
export function isStreamLinkKnownExpired(
  item: {
    streamLinkType?: StreamLinkType;
    streamExpiresAt?: string;
  },
  nowMs = Date.now(),
  safetyBufferMs = 15_000
): boolean {
  if (!item.streamExpiresAt) return false;
  const expMs = Date.parse(item.streamExpiresAt);
  if (!Number.isFinite(expMs)) return false;
  return nowMs + safetyBufferMs >= expMs;
}

/**
 * Resolves the optimal fast-path recovery phase ('sniffing' vs 'verifying')
 * when a bound direct URL is missing, expired, or fails playback, using the
 * history item's classification and its parent site's memorized stream profile.
 */
export function chooseFastRecoveryPhase(params: {
  itemRequiresChallenge?: boolean;
  itemLinkType?: StreamLinkType;
  siteProfile?: SiteStreamLinkProfile;
  canSilentSniff: boolean;
  canOpenBrowser: boolean;
}): 'sniffing' | 'verifying' {
  const { itemRequiresChallenge, siteProfile, canSilentSniff, canOpenBrowser } = params;
  const needsBrowser = Boolean(
    itemRequiresChallenge ||
      siteProfile?.preferredStrategy === 'browser_verify' ||
      siteProfile?.requiresCookie
  );
  if (needsBrowser && canOpenBrowser) {
    return 'verifying';
  }
  if (canSilentSniff) {
    return 'sniffing';
  }
  return 'verifying';
}

/**
 * Merges a newly observed stream link analysis into an existing per-site template profile.
 * Keeps keys/hosts compact and never records raw URLs, tokens, or cookies.
 */
export function mergeSiteStreamLinkProfile(
  existing: SiteStreamLinkProfile | undefined,
  analysis: StreamLinkAnalysis,
  nowIso = new Date().toISOString()
): SiteStreamLinkProfile {
  const mergedKeys = Array.from(
    new Set([...(existing?.signatureKeys || []), ...analysis.signatureKeys])
  ).slice(0, 6);
  const mergedHosts = Array.from(
    new Set([
      ...(analysis.streamHost ? [analysis.streamHost] : []),
      ...(existing?.sampleCdnHosts || []),
    ])
  ).slice(0, 4);

  const nextRequiresReferer = Boolean(analysis.requiresReferer || existing?.requiresReferer);
  const nextRequiresCookie = Boolean(analysis.requiresCookie || existing?.requiresCookie);

  // Prefer the stricter classification when observations differ on the same site
  // (e.g. signed_expiring > header_or_cookie > static_direct) so we never mislabel an expiring CDN as static.
  const rank = (t: StreamLinkType) =>
    t === 'signed_expiring' ? 3 : t === 'header_or_cookie' ? 2 : 1;
  const primaryType: StreamLinkType = existing
    ? rank(analysis.type) >= rank(existing.primaryType)
      ? analysis.type
      : existing.primaryType
    : analysis.type;

  let preferredStrategy: StreamLinkStrategy = analysis.strategy;
  if (nextRequiresCookie) {
    preferredStrategy = 'browser_verify';
  } else if (primaryType === 'signed_expiring') {
    preferredStrategy = 'silent_sniff';
  } else if (primaryType === 'header_or_cookie' || nextRequiresReferer) {
    preferredStrategy = 'direct_with_headers';
  } else {
    preferredStrategy = 'direct';
  }

  let typicalTtlSeconds = existing?.typicalTtlSeconds;
  if (typeof analysis.ttlSeconds === 'number' && analysis.ttlSeconds > 0) {
    typicalTtlSeconds =
      typeof typicalTtlSeconds === 'number' && typicalTtlSeconds > 0
        ? Math.round((typicalTtlSeconds + analysis.ttlSeconds) / 2)
        : analysis.ttlSeconds;
  }

  return {
    primaryType,
    preferredStrategy,
    ...(typeof typicalTtlSeconds === 'number' && typicalTtlSeconds > 0
      ? { typicalTtlSeconds }
      : {}),
    ...(mergedKeys.length > 0 ? { signatureKeys: mergedKeys } : {}),
    ...(mergedHosts.length > 0 ? { sampleCdnHosts: mergedHosts } : {}),
    ...(nextRequiresReferer ? { requiresReferer: true } : {}),
    ...(nextRequiresCookie ? { requiresCookie: true } : {}),
    ...(analysis.reason ? { reason: analysis.reason.slice(0, 140) } : existing?.reason ? { reason: existing.reason } : {}),
    observedCount: Math.max(1, (existing?.observedCount || 0) + 1),
    lastUpdatedAt: nowIso,
  };
}

/** Sanitizes an imported SiteStreamLinkProfile (from GitHub pull or backup JSON). */
export function sanitizeSiteStreamLinkProfile(raw: unknown): SiteStreamLinkProfile | undefined {
  if (!raw || typeof raw !== 'object') return undefined;
  const obj = raw as Record<string, unknown>;
  const primaryType: StreamLinkType | null =
    obj.primaryType === 'static_direct' ||
    obj.primaryType === 'header_or_cookie' ||
    obj.primaryType === 'signed_expiring'
      ? obj.primaryType
      : null;
  if (!primaryType) return undefined;

  const preferredStrategy: StreamLinkStrategy =
    obj.preferredStrategy === 'direct' ||
    obj.preferredStrategy === 'direct_with_headers' ||
    obj.preferredStrategy === 'silent_sniff' ||
    obj.preferredStrategy === 'browser_verify'
      ? obj.preferredStrategy
      : primaryType === 'signed_expiring'
        ? 'silent_sniff'
        : primaryType === 'header_or_cookie'
          ? 'direct_with_headers'
          : 'direct';

  const signatureKeys = Array.isArray(obj.signatureKeys)
    ? Array.from(
        new Set(
          obj.signatureKeys
            .filter((k): k is string => typeof k === 'string' && /^[a-z0-9_.-]{1,40}$/i.test(k.trim()))
            .map((k) => k.trim())
        )
      ).slice(0, 6)
    : [];

  const sampleCdnHosts = Array.isArray(obj.sampleCdnHosts)
    ? Array.from(
        new Set(
          obj.sampleCdnHosts
            .filter((h): h is string => typeof h === 'string' && /^[a-z0-9.-]{3,120}$/i.test(h.trim()))
            .map((h) => h.trim().toLowerCase())
        )
      ).slice(0, 4)
    : [];

  const typicalTtlSeconds =
    typeof obj.typicalTtlSeconds === 'number' &&
    Number.isFinite(obj.typicalTtlSeconds) &&
    obj.typicalTtlSeconds > 0 &&
    obj.typicalTtlSeconds <= 30 * 86400
      ? Math.round(obj.typicalTtlSeconds)
      : undefined;

  return {
    primaryType,
    preferredStrategy,
    ...(typicalTtlSeconds ? { typicalTtlSeconds } : {}),
    ...(signatureKeys.length > 0 ? { signatureKeys } : {}),
    ...(sampleCdnHosts.length > 0 ? { sampleCdnHosts } : {}),
    ...(obj.requiresReferer === true ? { requiresReferer: true } : {}),
    ...(obj.requiresCookie === true ? { requiresCookie: true } : {}),
    ...(typeof obj.reason === 'string' && obj.reason.trim()
      ? { reason: obj.reason.trim().slice(0, 140) }
      : {}),
    observedCount:
      typeof obj.observedCount === 'number' && Number.isFinite(obj.observedCount)
        ? Math.max(1, Math.floor(obj.observedCount))
        : 1,
    lastUpdatedAt:
      typeof obj.lastUpdatedAt === 'string' && !Number.isNaN(Date.parse(obj.lastUpdatedAt))
        ? obj.lastUpdatedAt
        : new Date().toISOString(),
  };
}

/** Merges two SiteStreamLinkProfile records during GitHub pull/sync. */
export function mergeSyncedStreamLinkProfiles(
  a?: SiteStreamLinkProfile,
  b?: SiteStreamLinkProfile
): SiteStreamLinkProfile | undefined {
  if (!a) return b;
  if (!b) return a;
  const aTs = Date.parse(a.lastUpdatedAt) || 0;
  const bTs = Date.parse(b.lastUpdatedAt) || 0;
  const newer = bTs >= aTs ? b : a;
  const older = bTs >= aTs ? a : b;
  const rank = (t: StreamLinkType) =>
    t === 'signed_expiring' ? 3 : t === 'header_or_cookie' ? 2 : 1;
  const primaryType = rank(newer.primaryType) >= rank(older.primaryType) ? newer.primaryType : older.primaryType;
  const mergedKeys = Array.from(
    new Set([...(newer.signatureKeys || []), ...(older.signatureKeys || [])])
  ).slice(0, 6);
  const mergedHosts = Array.from(
    new Set([...(newer.sampleCdnHosts || []), ...(older.sampleCdnHosts || [])])
  ).slice(0, 4);
  const requiresReferer = Boolean(newer.requiresReferer || older.requiresReferer);
  const requiresCookie = Boolean(newer.requiresCookie || older.requiresCookie);
  const preferredStrategy: StreamLinkStrategy = requiresCookie
    ? 'browser_verify'
    : primaryType === 'signed_expiring'
      ? 'silent_sniff'
      : primaryType === 'header_or_cookie' || requiresReferer
        ? 'direct_with_headers'
        : 'direct';

  return {
    primaryType,
    preferredStrategy,
    ...(newer.typicalTtlSeconds || older.typicalTtlSeconds
      ? { typicalTtlSeconds: newer.typicalTtlSeconds || older.typicalTtlSeconds }
      : {}),
    ...(mergedKeys.length > 0 ? { signatureKeys: mergedKeys } : {}),
    ...(mergedHosts.length > 0 ? { sampleCdnHosts: mergedHosts } : {}),
    ...(requiresReferer ? { requiresReferer: true } : {}),
    ...(requiresCookie ? { requiresCookie: true } : {}),
    ...(newer.reason || older.reason ? { reason: newer.reason || older.reason } : {}),
    observedCount: Math.max(a.observedCount, b.observedCount),
    lastUpdatedAt: newer.lastUpdatedAt,
  };
}
