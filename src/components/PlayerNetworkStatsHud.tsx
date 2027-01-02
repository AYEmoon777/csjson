import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import type Hls from 'hls.js';
import { Activity, Check, Copy, RefreshCw, ShieldCheck, Wifi, X } from 'lucide-react';
import { formatProxyEndpointLabel, loadProxyConfig } from '../lib/proxyConfig';

export type NetworkHealthLevel = 'excellent' | 'good' | 'degraded' | 'poor' | 'probing';

export interface PlayerNetworkStatsHudProps {
  open: boolean;
  onClose: () => void;
  streamUrl: string;
  rawUrl?: string;
  streamType?: 'hls' | 'mp4' | 'dash';
  useProxy?: boolean;
  useSingleNativeEngine?: boolean;
  videoRef: React.RefObject<HTMLVideoElement | null>;
  hlsRef: React.RefObject<Hls | null>;
  videoDims: { w: number; h: number };
  status: 'loading' | 'ready' | 'error';
  isPlaying: boolean;
  isMuted: boolean;
  nativePosMs?: number;
  nativeDurMs?: number;
  onHealthLevelChange?: (level: NetworkHealthLevel) => void;
}

interface NetworkProbeSnapshot {
  rttMs: number | null;
  jitterMs: number | null;
  httpStatus: number | null;
  probeMode: 'cors' | 'opaque' | 'proxy' | 'error';
  cdnVendor: string;
  cdnPop: string;
  cacheStatus: string;
  contentType: string;
  serverHeader: string;
  lastCheckedAt: number;
  errorText?: string;
}

interface PlaybackTelemetrySnapshot {
  bufferAheadSec: number;
  bufferTotalSec: number;
  droppedFrames: number;
  totalFrames: number;
  bandwidthKbps: number | null;
  codecLabel: string;
  resolutionLabel: string;
  playbackRate: number;
  volumePct: number;
  netEffectiveType: string;
  netDownlinkMbps: number | null;
  netRttMs: number | null;
}

function extractHost(url: string): string {
  try {
    return new URL(url).hostname || 'unknown';
  } catch {
    return 'local';
  }
}

function detectCdnVendorFromHostAndHeaders(
  host: string,
  headers?: Headers | null
): { vendor: string; pop: string; cache: string; server: string } {
  const h = host.toLowerCase();
  const cfRay = headers?.get('cf-ray') || '';
  const cfCache = headers?.get('cf-cache-status') || '';
  const amzPop = headers?.get('x-amz-cf-pop') || '';
  const xCache = headers?.get('x-cache') || cfCache || '';
  const via = headers?.get('via') || '';
  const server = headers?.get('server') || '';
  const servedBy = headers?.get('x-served-by') || '';

  let vendor = '源站直出 / 未知 CDN';
  let pop = '';

  if (cfRay || server.toLowerCase().includes('cloudflare') || h.includes('cloudflare')) {
    vendor = 'Cloudflare';
    const parts = cfRay.split('-');
    if (parts.length >= 2) pop = parts[parts.length - 1].toUpperCase();
  } else if (amzPop || h.includes('cloudfront.net') || via.toLowerCase().includes('cloudfront')) {
    vendor = 'AWS CloudFront';
    pop = amzPop.slice(0, 6).toUpperCase();
  } else if (servedBy || h.includes('fastly') || via.toLowerCase().includes('varnish')) {
    vendor = 'Fastly';
    const m = servedBy.match(/cache-([a-z0-9]+)/i);
    if (m) pop = m[1].toUpperCase();
  } else if (h.includes('akamai') || server.toLowerCase().includes('akamai')) {
    vendor = 'Akamai';
  } else if (h.includes('b-cdn.net') || server.toLowerCase().includes('bunny')) {
    vendor = 'BunnyCDN';
  } else if (h.includes('alicdn') || h.includes('aliyuncs') || server.toLowerCase().includes('tengine')) {
    vendor = '阿里云 CDN';
  } else if (h.includes('myqcloud') || h.includes('qcloud') || h.includes('gtimg')) {
    vendor = '腾讯云 EdgeOne';
  } else if (h.includes('cdn') || h.includes('edge') || h.includes('hls') || h.includes('stream')) {
    vendor = '媒体边缘 CDN';
  } else if (server) {
    vendor = server.split('/')[0].slice(0, 22);
  }

  const cacheClean = xCache
    ? /hit/i.test(xCache)
      ? 'HIT'
      : /miss/i.test(xCache)
        ? 'MISS'
        : /dynamic|bypass/i.test(xCache)
          ? 'BYPASS'
          : xCache.slice(0, 14).toUpperCase()
    : '';

  return { vendor, pop, cache: cacheClean, server: server.slice(0, 24) };
}

function classifyHealth(
  rttMs: number | null,
  bufferAheadSec: number,
  status: 'loading' | 'ready' | 'error',
  probeError?: string
): NetworkHealthLevel {
  if (status === 'error' || probeError) return 'poor';
  if (rttMs === null) return 'probing';
  if (rttMs <= 160 && (bufferAheadSec >= 4 || status === 'ready')) return 'excellent';
  if (rttMs <= 360 && bufferAheadSec >= 1.5) return 'good';
  if (rttMs <= 750) return 'degraded';
  return 'poor';
}

function SparklineSvg({
  values,
  color,
  maxHint,
}: {
  values: number[];
  color: string;
  maxHint: number;
}) {
  const w = 96;
  const h = 22;
  const safe = values.length > 0 ? values : [0];
  const maxVal = Math.max(maxHint, ...safe, 1);
  const stepX = safe.length > 1 ? w / (safe.length - 1) : w;
  const pts = safe.map((v, idx) => {
    const x = safe.length > 1 ? idx * stepX : w;
    const y = h - 2 - (Math.min(maxVal, Math.max(0, v)) / maxVal) * (h - 4);
    return `${x.toFixed(1)},${y.toFixed(1)}`;
  });
  const linePath = pts.length > 1 ? `M ${pts.join(' L ')}` : `M 0,${h - 2} L ${w},${h - 2}`;
  const areaPath =
    pts.length > 1
      ? `M 0,${h} L ${pts.join(' L ')} L ${w},${h} Z`
      : `M 0,${h} L 0,${h - 2} L ${w},${h - 2} L ${w},${h} Z`;

  return (
    <svg width={w} height={h} viewBox={`0 0 ${w} ${h}`} className="shrink-0 overflow-visible">
      <path d={areaPath} fill={color} fillOpacity={0.18} />
      <path
        d={linePath}
        fill="none"
        stroke={color}
        strokeWidth={1.6}
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  );
}

export function PlayerNetworkStatsHud({
  open,
  onClose,
  streamUrl,
  rawUrl,
  streamType = 'hls',
  useProxy = true,
  useSingleNativeEngine = false,
  videoRef,
  hlsRef,
  videoDims,
  status,
  isPlaying,
  isMuted,
  nativePosMs = 0,
  nativeDurMs = 0,
  onHealthLevelChange,
}: PlayerNetworkStatsHudProps) {
  const targetUrl = (rawUrl || streamUrl || '').trim();
  const cdnHost = useMemo(() => extractHost(targetUrl), [targetUrl]);
  const proxyCfg = useMemo(() => loadProxyConfig(), [open]);

  const [probe, setProbe] = useState<NetworkProbeSnapshot>(() => {
    const guess = detectCdnVendorFromHostAndHeaders(extractHost(targetUrl), null);
    return {
      rttMs: null,
      jitterMs: null,
      httpStatus: null,
      probeMode: 'cors',
      cdnVendor: guess.vendor,
      cdnPop: guess.pop,
      cacheStatus: '',
      contentType: '',
      serverHeader: '',
      lastCheckedAt: 0,
    };
  });
  const [rttHistory, setRttHistory] = useState<number[]>([]);
  const [bufferHistory, setBufferHistory] = useState<number[]>([]);
  const [isProbing, setIsProbing] = useState(false);
  const [copiedReport, setCopiedReport] = useState(false);
  const [telemetry, setTelemetry] = useState<PlaybackTelemetrySnapshot>({
    bufferAheadSec: 0,
    bufferTotalSec: 0,
    droppedFrames: 0,
    totalFrames: 0,
    bandwidthKbps: null,
    codecLabel: '--',
    resolutionLabel: '--',
    playbackRate: 1,
    volumePct: 100,
    netEffectiveType: '--',
    netDownlinkMbps: null,
    netRttMs: null,
  });

  const rttHistoryRef = useRef<number[]>([]);

  const runLiveProbe = useCallback(async () => {
    if (!targetUrl || !/^https?:\/\/|^\/api\//i.test(targetUrl)) return;
    setIsProbing(true);
    const t0 = performance.now();
    const controller = new AbortController();
    const timer = window.setTimeout(() => controller.abort(), 5500);
    try {
      // First try via media-proxy or direct HEAD if same-origin/CORS-friendly
      const isLocalApi = targetUrl.startsWith('/api/') || streamUrl.startsWith('/api/');
      const probeTarget = isLocalApi ? streamUrl : targetUrl;
      let res: Response | null = null;
      let mode: NetworkProbeSnapshot['probeMode'] = isLocalApi ? 'proxy' : 'cors';

      try {
        res = await fetch(probeTarget, {
          method: 'HEAD',
          cache: 'no-store',
          signal: controller.signal,
        });
      } catch {
        // Fallback to opaque no-cors probe to still measure genuine edge network RTT
        mode = 'opaque';
        res = await fetch(targetUrl, {
          method: 'GET',
          mode: 'no-cors',
          cache: 'no-store',
          signal: controller.signal,
        });
      }

      const elapsed = Math.max(1, Math.round(performance.now() - t0));
      const prev = rttHistoryRef.current;
      const nextHist = [...prev.slice(-17), elapsed];
      rttHistoryRef.current = nextHist;
      setRttHistory(nextHist);

      const jitter =
        nextHist.length >= 2
          ? Math.round(
              nextHist
                .slice(1)
                .reduce((acc, cur, idx) => acc + Math.abs(cur - nextHist[idx]), 0) /
                (nextHist.length - 1)
            )
          : 0;

      const parsed = detectCdnVendorFromHostAndHeaders(cdnHost, res?.headers ?? null);
      setProbe({
        rttMs: elapsed,
        jitterMs: jitter,
        httpStatus: res && res.status > 0 ? res.status : null,
        probeMode: mode,
        cdnVendor: parsed.vendor,
        cdnPop: parsed.pop,
        cacheStatus: parsed.cache,
        contentType: (res?.headers?.get('content-type') || '').split(';')[0].trim(),
        serverHeader: parsed.server,
        lastCheckedAt: Date.now(),
        errorText: undefined,
      });
    } catch (err) {
      const elapsed = Math.max(1, Math.round(performance.now() - t0));
      const parsed = detectCdnVendorFromHostAndHeaders(cdnHost, null);
      setProbe((prev) => ({
        ...prev,
        rttMs: elapsed,
        probeMode: 'error',
        cdnVendor: parsed.vendor,
        lastCheckedAt: Date.now(),
        errorText: err instanceof Error && err.name === 'AbortError' ? '连接超时 (>5.5s)' : '节点握手受阻',
      }));
    } finally {
      window.clearTimeout(timer);
      setIsProbing(false);
    }
  }, [targetUrl, streamUrl, cdnHost]);

  // Sample video element, HLS.js & browser Network Information API every 1s while HUD is open
  useEffect(() => {
    if (!open) return;
    const sample = () => {
      const v = videoRef.current;
      const hls = hlsRef.current;
      let bufferAheadSec = 0;
      let bufferTotalSec = 0;
      let droppedFrames = 0;
      let totalFrames = 0;
      let playbackRate = 1;
      let volumePct = isMuted ? 0 : 100;

      if (v && !useSingleNativeEngine) {
        const cur = v.currentTime || 0;
        playbackRate = v.playbackRate || 1;
        volumePct = v.muted ? 0 : Math.round((v.volume ?? 1) * 100);
        try {
          for (let i = 0; i < v.buffered.length; i++) {
            const s = v.buffered.start(i);
            const e = v.buffered.end(i);
            bufferTotalSec += Math.max(0, e - s);
            if (cur >= s - 0.5 && cur <= e + 0.5) {
              bufferAheadSec = Math.max(bufferAheadSec, e - cur);
            }
          }
        } catch {
          // ignore
        }
        try {
          const q = v.getVideoPlaybackQuality?.();
          if (q) {
            droppedFrames = q.droppedVideoFrames || 0;
            totalFrames = q.totalVideoFrames || 0;
          }
        } catch {
          // ignore
        }
      } else if (useSingleNativeEngine && nativeDurMs > 0) {
        bufferAheadSec = Math.max(0, (nativeDurMs - nativePosMs) / 1000);
        bufferTotalSec = bufferAheadSec;
      }

      let bandwidthKbps: number | null = null;
      let codecLabel = streamType.toUpperCase();
      if (hls) {
        const bw = (hls as unknown as { bandwidthEstimate?: number }).bandwidthEstimate;
        if (typeof bw === 'number' && Number.isFinite(bw) && bw > 0) {
          bandwidthKbps = Math.round(bw / 1000);
        }
        const lvl = hls.levels?.[hls.currentLevel >= 0 ? hls.currentLevel : 0];
        if (lvl) {
          const parts: string[] = [];
          if (lvl.videoCodec) parts.push(lvl.videoCodec.split('.')[0]);
          if (lvl.audioCodec) parts.push(lvl.audioCodec.split('.')[0]);
          if (parts.length > 0) codecLabel = parts.join(' / ');
          if (!bandwidthKbps && lvl.bitrate) {
            bandwidthKbps = Math.round(lvl.bitrate / 1000);
          }
        }
      }

      const navConn = (
        navigator as unknown as {
          connection?: { effectiveType?: string; downlink?: number; rtt?: number };
        }
      ).connection;

      const w = videoDims.w || v?.videoWidth || 0;
      const h = videoDims.h || v?.videoHeight || 0;
      const resLabel = w > 0 && h > 0 ? `${w}×${h}` : '--';

      setTelemetry({
        bufferAheadSec: Math.round(bufferAheadSec * 10) / 10,
        bufferTotalSec: Math.round(bufferTotalSec * 10) / 10,
        droppedFrames,
        totalFrames,
        bandwidthKbps,
        codecLabel,
        resolutionLabel: resLabel,
        playbackRate,
        volumePct,
        netEffectiveType: navConn?.effectiveType?.toUpperCase() || '--',
        netDownlinkMbps: typeof navConn?.downlink === 'number' ? navConn.downlink : null,
        netRttMs: typeof navConn?.rtt === 'number' ? navConn.rtt : null,
      });

      setBufferHistory((prev) => [...prev.slice(-17), Math.round(bufferAheadSec * 10) / 10]);
    };

    sample();
    const id = window.setInterval(sample, 1000);
    return () => window.clearInterval(id);
  }, [open, videoRef, hlsRef, videoDims, isMuted, streamType, useSingleNativeEngine, nativePosMs, nativeDurMs]);

  // Run real HTTP/CDN RTT probe on open and every 4s while visible
  useEffect(() => {
    if (!open) return;
    void runLiveProbe();
    const id = window.setInterval(() => {
      void runLiveProbe();
    }, 4000);
    return () => window.clearInterval(id);
  }, [open, runLiveProbe]);

  const healthLevel = classifyHealth(
    probe.rttMs,
    telemetry.bufferAheadSec,
    status,
    probe.errorText
  );

  useEffect(() => {
    onHealthLevelChange?.(healthLevel);
  }, [healthLevel, onHealthLevelChange]);

  if (!open) return null;

  const healthMeta = {
    excellent: {
      label: '极佳',
      textClass: 'text-emerald-300',
      borderClass: 'border-emerald-400/40',
      bgClass: 'bg-emerald-500/18',
      sparkColor: '#34d399',
    },
    good: {
      label: '良好',
      textClass: 'text-sky-300',
      borderClass: 'border-sky-400/40',
      bgClass: 'bg-sky-500/18',
      sparkColor: '#38bdf8',
    },
    degraded: {
      label: '波动',
      textClass: 'text-amber-300',
      borderClass: 'border-amber-400/40',
      bgClass: 'bg-amber-500/18',
      sparkColor: '#fbbf24',
    },
    poor: {
      label: '受阻',
      textClass: 'text-rose-300',
      borderClass: 'border-rose-400/45',
      bgClass: 'bg-rose-500/20',
      sparkColor: '#fb7185',
    },
    probing: {
      label: '测速中',
      textClass: 'text-cyan-300',
      borderClass: 'border-cyan-400/35',
      bgClass: 'bg-cyan-500/15',
      sparkColor: '#22d3ee',
    },
  }[healthLevel];

  const routeLabel = proxyCfg.enabled && useProxy
    ? `SOCKS5 代理 · ${formatProxyEndpointLabel(proxyCfg)}`
    : streamUrl.startsWith('/api/media-proxy')
      ? '本地媒体代理转发'
      : '直连上游 CDN';

  const handleCopyDiagnostics = async () => {
    const lines = [
      `[CloudStream 播放节点实时诊断]`,
      `节点健康: ${healthMeta.label} | 实时延迟: ${probe.rttMs !== null ? `${probe.rttMs}ms` : '--'} (抖动 ${probe.jitterMs ?? 0}ms)`,
      `代理路由: ${routeLabel}`,
      `CDN 节点: ${probe.cdnVendor}${probe.cdnPop ? ` (${probe.cdnPop})` : ''}${probe.cacheStatus ? ` · ${probe.cacheStatus}` : ''} | Host: ${cdnHost}`,
      `HTTP 状态: ${probe.httpStatus ?? (probe.probeMode === 'opaque' ? 'Opaque/Reachable' : '--')} | 协议: ${streamType.toUpperCase()}`,
      `画质 / 编码: ${telemetry.resolutionLabel} · ${telemetry.codecLabel} · ${telemetry.playbackRate}x`,
      `估计带宽: ${telemetry.bandwidthKbps ? `${(telemetry.bandwidthKbps / 1000).toFixed(2)} Mbps` : telemetry.netDownlinkMbps ? `~${telemetry.netDownlinkMbps} Mbps (${telemetry.netEffectiveType})` : '--'}`,
      `缓冲余量: ${telemetry.bufferAheadSec.toFixed(1)}s | 丢帧: ${telemetry.droppedFrames} / ${telemetry.totalFrames}`,
      `流地址: ${targetUrl}`,
    ];
    try {
      await navigator.clipboard.writeText(lines.join('\n'));
      setCopiedReport(true);
      window.setTimeout(() => setCopiedReport(false), 1800);
    } catch {
      // ignore clipboard errors
    }
  };

  return (
    <div
      data-testid="player-network-stats-hud"
      data-no-yt-drag="true"
      onClick={(e) => e.stopPropagation()}
      onPointerDown={(e) => e.stopPropagation()}
      className="pointer-events-auto absolute top-11 left-2.5 z-30 w-[min(328px,calc(100%-20px))] max-h-[calc(100%-64px)] overflow-y-auto rounded-xl bg-[#070C1A]/90 backdrop-blur-md border border-sky-400/28 shadow-[0_12px_36px_rgba(2,6,23,0.78),0_0_22px_rgba(56,189,248,0.16)] text-[10.5px] leading-snug text-slate-100 select-text"
    >
      {/* Top luminous aurora hairline */}
      <div className="h-[1.5px] w-full sf-aurora-hairline opacity-90" />

      <div className="p-2.5 space-y-2">
        {/* Header Row */}
        <div className="flex items-center justify-between gap-2 pb-1.5 border-b border-white/10">
          <div className="flex items-center gap-1.5 min-w-0">
            <Activity className={`h-3.5 w-3.5 shrink-0 ${healthMeta.textClass}`} />
            <span className="font-semibold text-[11px] text-white truncate">
              网络与 CDN 节点详情
            </span>
            <span
              className={`inline-flex items-center px-1.5 py-0.5 rounded text-[9.5px] font-semibold border ${healthMeta.bgClass} ${healthMeta.textClass} ${healthMeta.borderClass}`}
            >
              {healthMeta.label}
            </span>
          </div>
          <div className="flex items-center gap-1 shrink-0">
            <button
              type="button"
              onClick={() => void runLiveProbe()}
              disabled={isProbing}
              title="重新探测节点延迟"
              className="h-6 px-1.5 inline-flex items-center gap-1 rounded bg-white/8 hover:bg-white/15 text-[10px] text-sky-200 transition-colors"
            >
              <RefreshCw className={`h-3 w-3 ${isProbing ? 'animate-spin' : ''}`} />
              <span>测速</span>
            </button>
            <button
              type="button"
              onClick={() => void handleCopyDiagnostics()}
              title="复制完整诊断报告"
              className="h-6 px-1.5 inline-flex items-center gap-1 rounded bg-white/8 hover:bg-white/15 text-[10px] text-slate-200 transition-colors"
            >
              {copiedReport ? (
                <Check className="h-3 w-3 text-emerald-300" />
              ) : (
                <Copy className="h-3 w-3" />
              )}
              <span>{copiedReport ? '已复制' : '复制'}</span>
            </button>
            <button
              type="button"
              onClick={onClose}
              aria-label="关闭网络详情"
              className="h-6 w-6 inline-flex items-center justify-center rounded hover:bg-white/15 text-slate-300 hover:text-white transition-colors"
            >
              <X className="h-3.5 w-3.5" />
            </button>
          </div>
        </div>

        {/* Dual Sparkline Telemetry Row (YouTube Stats-for-Nerds signature graphs) */}
        <div className="grid grid-cols-2 gap-2">
          <div className="rounded-lg bg-white/[0.04] border border-white/8 px-2 py-1.5 space-y-1">
            <div className="flex items-center justify-between text-[9.5px] text-slate-400">
              <span>节点延迟 RTT</span>
              <span className={`font-mono tabular-nums font-semibold ${healthMeta.textClass}`}>
                {probe.rttMs !== null ? `${probe.rttMs} ms` : '--'}
              </span>
            </div>
            <div className="flex items-center justify-between gap-1">
              <SparklineSvg values={rttHistory} color={healthMeta.sparkColor} maxHint={300} />
              <span className="font-mono tabular-nums text-[9px] text-slate-400 shrink-0">
                ±{probe.jitterMs ?? 0}ms
              </span>
            </div>
          </div>

          <div className="rounded-lg bg-white/[0.04] border border-white/8 px-2 py-1.5 space-y-1">
            <div className="flex items-center justify-between text-[9.5px] text-slate-400">
              <span>缓冲健康度</span>
              <span className="font-mono tabular-nums font-semibold text-sky-300">
                {telemetry.bufferAheadSec.toFixed(1)} s
              </span>
            </div>
            <div className="flex items-center justify-between gap-1">
              <SparklineSvg values={bufferHistory} color="#38bdf8" maxHint={20} />
              <span className="font-mono tabular-nums text-[9px] text-slate-400 shrink-0">
                {isPlaying ? '播放' : '暂停'}
              </span>
            </div>
          </div>
        </div>

        {/* Dense Tabular Key-Value Grid */}
        <div className="space-y-1 font-mono tabular-nums text-[10px]">
          <div className="flex items-center justify-between gap-2">
            <span className="text-slate-400 shrink-0 font-sans inline-flex items-center gap-1">
              <ShieldCheck className="h-3 w-3 text-violet-300" />
              代理通道
            </span>
            <span className="text-violet-200 truncate text-right">{routeLabel}</span>
          </div>

          <div className="flex items-center justify-between gap-2">
            <span className="text-slate-400 shrink-0 font-sans inline-flex items-center gap-1">
              <Wifi className="h-3 w-3 text-sky-300" />
              CDN 节点
            </span>
            <span className="text-sky-200 truncate text-right">
              {probe.cdnVendor}
              {probe.cdnPop ? ` · ${probe.cdnPop}` : ''}
              {probe.cacheStatus ? ` [${probe.cacheStatus}]` : ''}
            </span>
          </div>

          <div className="flex items-center justify-between gap-2">
            <span className="text-slate-400 shrink-0 font-sans">节点主机</span>
            <span className="text-slate-200 truncate text-right">{cdnHost}</span>
          </div>

          <div className="flex items-center justify-between gap-2">
            <span className="text-slate-400 shrink-0 font-sans">估算速率</span>
            <span className="text-emerald-300 truncate text-right">
              {telemetry.bandwidthKbps
                ? `${(telemetry.bandwidthKbps / 1000).toFixed(2)} Mbps (${telemetry.bandwidthKbps} Kbps)`
                : telemetry.netDownlinkMbps
                  ? `~${telemetry.netDownlinkMbps} Mbps (${telemetry.netEffectiveType})`
                  : '--'}
            </span>
          </div>

          <div className="flex items-center justify-between gap-2">
            <span className="text-slate-400 shrink-0 font-sans">画质 / 编码</span>
            <span className="text-slate-100 truncate text-right">
              {telemetry.resolutionLabel} · {telemetry.codecLabel}
            </span>
          </div>

          <div className="flex items-center justify-between gap-2">
            <span className="text-slate-400 shrink-0 font-sans">丢帧 / 倍速</span>
            <span className="text-slate-200 truncate text-right">
              <span className={telemetry.droppedFrames > 12 ? 'text-amber-300' : 'text-emerald-300'}>
                {telemetry.droppedFrames}
              </span>
              /{telemetry.totalFrames} · {telemetry.playbackRate.toFixed(2)}x · 音量 {telemetry.volumePct}%
            </span>
          </div>

          <div className="flex items-center justify-between gap-2">
            <span className="text-slate-400 shrink-0 font-sans">HTTP / 协议</span>
            <span className="text-slate-300 truncate text-right">
              {probe.errorText
                ? probe.errorText
                : `${probe.httpStatus ?? (probe.probeMode === 'opaque' ? '200(Opaque)' : '--')} · ${streamType.toUpperCase()}`}
            </span>
          </div>
        </div>
      </div>
    </div>
  );
}
