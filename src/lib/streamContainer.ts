export type StreamContainerType =
  | 'mpegts'
  | 'mkv'
  | 'flv'
  | 'avi'
  | 'mp4'
  | 'webm'
  | 'hls'
  | 'unknown';

export interface StreamContainerProbeResult {
  container: StreamContainerType;
  contentType: string;
  totalSizeBytes: number | null;
}

/**
 * Normalizes the X-SF-Detected-Container or Content-Type header into a typed container tag.
 */
export function parseDetectedContainerHeader(
  containerHeader?: string | null,
  contentTypeHeader?: string | null
): StreamContainerType {
  const c = (containerHeader || '').trim().toLowerCase();
  if (c === 'mpegts' || c === 'ts' || c === 'm2ts') return 'mpegts';
  if (c === 'mkv' || c === 'matroska') return 'mkv';
  if (c === 'flv') return 'flv';
  if (c === 'avi') return 'avi';
  if (c === 'mp4' || c === 'mov' || c === 'm4v') return 'mp4';
  if (c === 'webm') return 'webm';
  if (c === 'hls' || c === 'm3u8') return 'hls';

  const mime = (contentTypeHeader || '').trim().toLowerCase();
  if (mime.includes('mp2t')) return 'mpegts';
  if (mime.includes('matroska')) return 'mkv';
  if (mime.includes('x-flv') || mime.includes('/flv')) return 'flv';
  if (mime.includes('msvideo') || mime.includes('/avi')) return 'avi';
  if (mime.includes('webm')) return 'webm';
  if (mime.includes('mpegurl')) return 'hls';
  if (mime.includes('mp4') || mime.includes('quicktime') || mime.includes('m4v')) return 'mp4';
  return 'unknown';
}

/**
 * Sniffs raw container magic bytes from the start (offset 0) of a media stream.
 */
export function sniffContainerFromBytes(bytes: Uint8Array): StreamContainerType {
  const len = bytes.byteLength;
  if (len < 4) return 'unknown';

  // MPEG-TS (188-byte packets with 0x47 sync byte)
  if (len >= 189 && bytes[0] === 0x47 && bytes[188] === 0x47) {
    return 'mpegts';
  }
  // M2TS / BDAV (192-byte packets: 4-byte timestamp + 0x47 sync byte)
  if (len >= 197 && bytes[4] === 0x47 && bytes[196] === 0x47) {
    return 'mpegts';
  }
  // ISO BMFF / MP4 / MOV
  if (len >= 8) {
    const box = String.fromCharCode(bytes[4], bytes[5], bytes[6], bytes[7]);
    if (
      box === 'ftyp' ||
      box === 'moov' ||
      box === 'moof' ||
      box === 'styp' ||
      box === 'free' ||
      box === 'wide'
    ) {
      return 'mp4';
    }
  }
  // EBML (WebM vs Matroska)
  if (bytes[0] === 0x1a && bytes[1] === 0x45 && bytes[2] === 0xdf && bytes[3] === 0xa3) {
    const scanLen = Math.min(len, 128);
    let ascii = '';
    for (let i = 0; i < scanLen; i++) {
      ascii += String.fromCharCode(bytes[i]);
    }
    return ascii.toLowerCase().includes('webm') ? 'webm' : 'mkv';
  }
  // FLV
  if (bytes[0] === 0x46 && bytes[1] === 0x4c && bytes[2] === 0x56 && bytes[3] === 0x01) {
    return 'flv';
  }
  // AVI (RIFF....AVI )
  if (
    len >= 12 &&
    bytes[0] === 0x52 &&
    bytes[1] === 0x49 &&
    bytes[2] === 0x46 &&
    bytes[3] === 0x46 &&
    bytes[8] === 0x41 &&
    bytes[9] === 0x56 &&
    bytes[10] === 0x49 &&
    bytes[11] === 0x20
  ) {
    return 'avi';
  }
  // HLS manifest (#EXTM3U)
  let off = 0;
  if (len >= 3 && bytes[0] === 0xef && bytes[1] === 0xbb && bytes[2] === 0xbf) {
    off = 3;
  }
  while (off < len && (bytes[off] === 0x20 || bytes[off] === 0x09 || bytes[off] === 0x0d || bytes[off] === 0x0a)) {
    off++;
  }
  if (len - off >= 7) {
    const head = String.fromCharCode(
      bytes[off],
      bytes[off + 1],
      bytes[off + 2],
      bytes[off + 3],
      bytes[off + 4],
      bytes[off + 5],
      bytes[off + 6]
    );
    if (head === '#EXTM3U') return 'hls';
  }
  return 'unknown';
}

/**
 * Returns true for container formats that Android WebView HTML5 <video> cannot demux natively
 * and that should automatically route through the built-in Media3 ExoPlayer hardware engine.
 */
export function isWebViewUnsupportedContainer(container: StreamContainerType): boolean {
  return container === 'mpegts' || container === 'mkv' || container === 'flv' || container === 'avi';
}

/**
 * Identifies URLs whose real container often differs from ".mp4" (e.g. PikPak category=transcoded
 * raw MPEG-TS + HEVC served as application/octet-stream, extensionless cloud-drive downloads,
 * or explicit .mkv/.ts/.flv/.avi links) so we can fast-probe the first 512 bytes over loopback.
 */
export function shouldProactivelySniffStreamContainer(url: string): boolean {
  const raw = (url || '').trim();
  if (!raw || !/^https?:\/\//i.test(raw)) return false;
  if (/[?&]category=transcoded\b/i.test(raw)) return true;
  if (/mypikpak\.com\/download/i.test(raw)) return true;
  if (/\/download(?:\/|\?)|[?&]fid=|\/file\//i.test(raw)) return true;
  if (/\.(?:ts|m2ts|mkv|flv|avi)(?:[?#]|$)/i.test(raw)) return true;
  return false;
}

export function formatContainerDisplayLabel(container: StreamContainerType): string {
  switch (container) {
    case 'mpegts':
      return 'MPEG-TS';
    case 'mkv':
      return 'MKV';
    case 'flv':
      return 'FLV';
    case 'avi':
      return 'AVI';
    case 'mp4':
      return 'MP4';
    case 'webm':
      return 'WebM';
    case 'hls':
      return 'HLS';
    default:
      return '';
  }
}

export function formatHumanFileSize(bytes?: number | null): string {
  if (typeof bytes !== 'number' || !Number.isFinite(bytes) || bytes <= 0) return '';
  if (bytes >= 1024 * 1024 * 1024) {
    return `${(bytes / (1024 * 1024 * 1024)).toFixed(2)} GB`;
  }
  if (bytes >= 1024 * 1024) {
    return `${Math.round(bytes / (1024 * 1024))} MB`;
  }
  if (bytes >= 1024) {
    return `${Math.round(bytes / 1024)} KB`;
  }
  return `${bytes} B`;
}

export function parseContentRangeTotalBytes(contentRange?: string | null): number | null {
  if (!contentRange) return null;
  const match = /\/(\d+)\s*$/.exec(contentRange.trim());
  if (!match) return null;
  const n = Number(match[1]);
  return Number.isFinite(n) && n > 0 ? n : null;
}

export function buildWebViewDecodeErrorMessage(
  errCode: number | undefined,
  container: StreamContainerType,
  canUseNativeExo: boolean
): string {
  if (isWebViewUnsupportedContainer(container)) {
    const label = formatContainerDisplayLabel(container);
    if (canUseNativeExo) {
      return `检测到 ${label} 封装视频流（浏览器内核无法直接解封装），请点击下方「内置 ExoPlayer 硬解播放」`;
    }
    return `检测到 ${label} 封装视频流（浏览器内核不支持该封装/HEVC 编码），请开启悬浮窗权限使用内置 ExoPlayer 硬解，或复制到 MX/VLC 播放`;
  }
  if (errCode === 2) {
    return '视频网络加载失败（代理通道或直链连接中断），请重试或切换线路';
  }
  if (errCode === 3) {
    return '视频解码失败（可能为 HEVC/H.265 或 AC3 编码），建议切换内置 ExoPlayer 硬解或外置播放器';
  }
  if (errCode === 4) {
    return '内置浏览器内核无法打开该视频流（可能为 MPEG-TS/HEVC 封装、链接已过期或需 Referer），请切换内置硬解或重试';
  }
  return '内置播放器无法直接解码该视频地址（可能需要硬件解码或 Referer），请切换内置硬解或使用外置播放器';
}

/**
 * Performs a tiny 512-byte Range probe against the local 127.0.0.1 streaming proxy
 * to inspect X-SF-Detected-Container, Content-Type, Content-Range total size, and magic bytes.
 */
export async function probeLoopbackStreamContainer(
  proxyUrl: string,
  timeoutMs = 3500
): Promise<StreamContainerProbeResult | null> {
  if (!proxyUrl || !/^http:\/\/127\.0\.0\.1:\d+\//i.test(proxyUrl)) {
    return null;
  }
  const ac = typeof AbortController !== 'undefined' ? new AbortController() : null;
  const timer =
    ac && typeof window !== 'undefined'
      ? window.setTimeout(() => ac.abort(), timeoutMs)
      : null;
  try {
    const res = await fetch(proxyUrl, {
      method: 'GET',
      headers: { Range: 'bytes=0-511' },
      cache: 'no-store',
      ...(ac ? { signal: ac.signal } : {}),
    });
    if (!res.ok && res.status !== 206) {
      return null;
    }
    const headerContainer = res.headers.get('X-SF-Detected-Container');
    const contentType = res.headers.get('Content-Type') || '';
    const totalSizeBytes =
      parseContentRangeTotalBytes(res.headers.get('Content-Range')) ??
      (() => {
        const cl = Number(res.headers.get('Content-Length') || '0');
        return Number.isFinite(cl) && cl > 1024 ? cl : null;
      })();

    let container = parseDetectedContainerHeader(headerContainer, contentType);
    if (container === 'unknown') {
      const buf = await res.arrayBuffer();
      container = sniffContainerFromBytes(new Uint8Array(buf));
    } else {
      // Cancel body download immediately when header already gave the exact container
      void res.body?.cancel?.().catch(() => {});
    }
    return {
      container,
      contentType,
      totalSizeBytes,
    };
  } catch {
    return null;
  } finally {
    if (timer !== null && typeof window !== 'undefined') {
      window.clearTimeout(timer);
    }
  }
}
