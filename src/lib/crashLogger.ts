import {
  clearNativeCrashLogs,
  getNativeCrashLogs,
  markNativeCrashLogsRead,
  recordNativeCrashLog,
} from './nativeBrowser';

export type CrashLogSource =
  | 'native_crash'
  | 'webview_crash'
  | 'react_error'
  | 'js_error'
  | 'unhandled_rejection'
  | 'manual_report';

export type CrashLogLevel = 'fatal' | 'error';

export interface CrashLogEntry {
  id: string;
  timestamp: string;
  timestampMs: number;
  source: CrashLogSource;
  level: CrashLogLevel;
  title: string;
  message: string;
  stack?: string;
  thread?: string;
  url?: string;
  device?: string;
  appVersion?: string;
}

const STORAGE_KEY = 'sf_crash_logs_v1';
const UNREAD_KEY = 'sf_crash_logs_unread_v1';
const MAX_LOGS = 40;
const MAX_STACK_LEN = 12000;
const MAX_MSG_LEN = 1200;

let handlersInstalled = false;
const recentFingerprints = new Map<string, number>();

export function sanitizeCrashText(raw: unknown): string {
  if (raw === null || raw === undefined) return '';
  let text = typeof raw === 'string' ? raw : String(raw);
  text = text.replace(/(authorization\s*[:=]\s*bearer\s+)[a-z0-9._\-]+/gi, '$1[REDACTED]');
  text = text.replace(/(cookie\s*[:=]\s*)[^\r\n]+/gi, '$1[REDACTED]');
  text = text.replace(/\b(token|password|secret|api[_-]?key)=([^&\s"']+)/gi, '$1=[REDACTED]');
  return text;
}

function truncateText(text: string, maxLen: number): string {
  if (text.length <= maxLen) return text;
  return `${text.slice(0, maxLen)}\n...[truncated]`;
}

function isIgnorableNoise(message: string, source: CrashLogSource): boolean {
  if (source === 'native_crash' || source === 'react_error' || source === 'webview_crash') {
    return false;
  }
  const low = message.toLowerCase();
  if (
    low.includes('resizeobserver loop limit exceeded') ||
    low.includes('resizeobserver loop completed with undelivered notifications') ||
    low.includes('vite') && low.includes('websocket') ||
    low === 'script error.'
  ) {
    return true;
  }
  return false;
}

function getDeviceFallback(): string {
  if (typeof navigator === 'undefined') return 'unknown';
  return (navigator.userAgent || '').slice(0, 180) || 'unknown';
}

export function loadLocalCrashLogs(): CrashLogEntry[] {
  if (typeof window === 'undefined' || !window.localStorage) return [];
  try {
    const raw = window.localStorage.getItem(STORAGE_KEY);
    if (!raw) return [];
    const parsed = JSON.parse(raw) as unknown;
    if (!Array.isArray(parsed)) return [];
    return parsed
      .filter((it): it is CrashLogEntry => Boolean(it && typeof it === 'object' && 'id' in it))
      .slice(0, MAX_LOGS);
  } catch {
    return [];
  }
}

function saveLocalCrashLogs(entries: CrashLogEntry[]): void {
  if (typeof window === 'undefined' || !window.localStorage) return;
  try {
    window.localStorage.setItem(STORAGE_KEY, JSON.stringify(entries.slice(0, MAX_LOGS)));
  } catch {
    // ignore storage quota errors
  }
}

export function getUnreadLocalCrashCount(): number {
  if (typeof window === 'undefined' || !window.localStorage) return 0;
  try {
    const val = Number(window.localStorage.getItem(UNREAD_KEY) || '0');
    return Number.isFinite(val) && val > 0 ? Math.round(val) : 0;
  } catch {
    return 0;
  }
}

function incrementUnreadLocal(): void {
  if (typeof window === 'undefined' || !window.localStorage) return;
  try {
    const next = Math.min(99, getUnreadLocalCrashCount() + 1);
    window.localStorage.setItem(UNREAD_KEY, String(next));
  } catch {
    // ignore
  }
}

export function recordCrashLog(input: {
  source: CrashLogSource;
  level?: CrashLogLevel;
  title: string;
  message: string;
  stack?: string;
  thread?: string;
  url?: string;
}): CrashLogEntry | null {
  const cleanTitle = truncateText(sanitizeCrashText(input.title || 'UnknownError'), 160);
  const cleanMsg = truncateText(sanitizeCrashText(input.message || cleanTitle), MAX_MSG_LEN);
  if (isIgnorableNoise(cleanMsg, input.source)) {
    return null;
  }

  // Deduplicate identical spammy errors within 4 seconds
  const now = Date.now();
  const fp = `${input.source}|${cleanTitle}|${cleanMsg.slice(0, 120)}`;
  const lastAt = recentFingerprints.get(fp) || 0;
  if (now - lastAt < 4000) {
    return null;
  }
  recentFingerprints.set(fp, now);

  const entry: CrashLogEntry = {
    id: `js-${now}-${Math.random().toString(36).slice(2, 8)}`,
    timestamp: new Date(now).toISOString(),
    timestampMs: now,
    source: input.source,
    level: input.level || (input.source === 'react_error' ? 'fatal' : 'error'),
    title: cleanTitle,
    message: cleanMsg,
    stack: input.stack ? truncateText(sanitizeCrashText(input.stack), MAX_STACK_LEN) : undefined,
    thread: input.thread || 'web-main',
    url: input.url || (typeof window !== 'undefined' ? sanitizeCrashText(window.location.href).slice(0, 200) : ''),
    device: getDeviceFallback(),
  };

  const prev = loadLocalCrashLogs();
  saveLocalCrashLogs([entry, ...prev]);
  incrementUnreadLocal();

  // Mirror into native Android file storage so logs survive WebView cache resets
  void recordNativeCrashLog({
    source: entry.source,
    level: entry.level,
    title: entry.title,
    message: entry.message,
    stack: entry.stack || '',
    thread: entry.thread || 'web-main',
  });

  if (typeof window !== 'undefined') {
    window.dispatchEvent(new CustomEvent('sf-crash-log-updated', { detail: entry }));
  }

  return entry;
}

export function installGlobalCrashHandlers(): void {
  if (typeof window === 'undefined' || handlersInstalled) return;
  handlersInstalled = true;

  window.addEventListener('error', (event: ErrorEvent) => {
    const err = event.error as Error | undefined;
    const msg = event.message || err?.message || '未捕获脚本异常';
    const stack =
      err?.stack ||
      (event.filename ? `at ${event.filename}:${event.lineno || 0}:${event.colno || 0}` : undefined);
    recordCrashLog({
      source: 'js_error',
      level: 'error',
      title: err?.name || 'Error',
      message: msg,
      stack,
    });
  });

  window.addEventListener('unhandledrejection', (event: PromiseRejectionEvent) => {
    const reason = event.reason as unknown;
    let title = 'UnhandledPromiseRejection';
    let message = '';
    let stack: string | undefined;
    if (reason instanceof Error) {
      title = reason.name || title;
      message = reason.message || String(reason);
      stack = reason.stack;
    } else if (typeof reason === 'string') {
      message = reason;
    } else {
      try {
        message = JSON.stringify(reason);
      } catch {
        message = String(reason ?? 'Unknown rejection');
      }
    }
    recordCrashLog({
      source: 'unhandled_rejection',
      level: 'error',
      title,
      message,
      stack,
    });
  });
}

export interface MergedCrashLogsResult {
  logs: CrashLogEntry[];
  unreadCount: number;
  nativeUnreadCount: number;
  deviceSummary: string;
  appVersion: string;
}

export async function getMergedCrashLogs(): Promise<MergedCrashLogsResult> {
  const local = loadLocalCrashLogs();
  const localUnread = getUnreadLocalCrashCount();
  const nativeRes = await getNativeCrashLogs();

  const byId = new Map<string, CrashLogEntry>();
  const dedupeKey = new Set<string>();

  const pushUnique = (entry: CrashLogEntry) => {
    if (!entry || !entry.id || byId.has(entry.id)) return;
    // Also dedupe JS entries mirrored into native storage by timestamp+title
    const sig = `${Math.floor((entry.timestampMs || 0) / 1000)}|${entry.source}|${entry.title}`;
    if (dedupeKey.has(sig)) return;
    dedupeKey.add(sig);
    byId.set(entry.id, entry);
  };

  for (const n of nativeRes?.logs || []) {
    pushUnique({
      id: String(n.id || ''),
      timestamp: String(n.timestamp || ''),
      timestampMs: Number(n.timestampMs || 0),
      source: (n.source as CrashLogSource) || 'native_crash',
      level: n.level === 'error' ? 'error' : 'fatal',
      title: String(n.title || 'NativeError'),
      message: String(n.message || ''),
      stack: n.stack ? String(n.stack) : undefined,
      thread: n.thread ? String(n.thread) : undefined,
      device: n.device ? String(n.device) : undefined,
      appVersion: n.appVersion ? String(n.appVersion) : undefined,
    });
  }
  for (const l of local) {
    pushUnique(l);
  }

  const merged = Array.from(byId.values())
    .sort((a, b) => (b.timestampMs || 0) - (a.timestampMs || 0))
    .slice(0, MAX_LOGS);

  const nativeUnread = nativeRes?.unreadCount || 0;
  return {
    logs: merged,
    unreadCount: Math.max(localUnread, nativeUnread),
    nativeUnreadCount: nativeUnread,
    deviceSummary: nativeRes?.deviceSummary || getDeviceFallback(),
    appVersion: nativeRes?.appVersion || '',
  };
}

export async function markAllCrashLogsRead(): Promise<void> {
  if (typeof window !== 'undefined' && window.localStorage) {
    try {
      window.localStorage.setItem(UNREAD_KEY, '0');
    } catch {
      // ignore
    }
  }
  await markNativeCrashLogsRead();
}

export async function clearAllCrashLogs(): Promise<void> {
  if (typeof window !== 'undefined' && window.localStorage) {
    try {
      window.localStorage.removeItem(STORAGE_KEY);
      window.localStorage.setItem(UNREAD_KEY, '0');
    } catch {
      // ignore
    }
  }
  recentFingerprints.clear();
  await clearNativeCrashLogs();
  if (typeof window !== 'undefined') {
    window.dispatchEvent(new CustomEvent('sf-crash-log-updated'));
  }
}

export function getCrashSourceLabel(source: CrashLogSource): string {
  switch (source) {
    case 'native_crash':
      return '原生闪退';
    case 'webview_crash':
      return 'WebView 崩溃';
    case 'react_error':
      return '界面崩溃';
    case 'js_error':
      return '脚本异常';
    case 'unhandled_rejection':
      return '异步异常';
    default:
      return '诊断记录';
  }
}

export function formatCrashTime(isoOrMs: string | number): string {
  const d = new Date(isoOrMs);
  if (Number.isNaN(d.getTime())) return String(isoOrMs || '');
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
}

export function formatCrashLogsForShare(
  logs: CrashLogEntry[],
  meta?: { deviceSummary?: string; appVersion?: string }
): string {
  const lines: string[] = [
    '=== 云流源工坊 崩溃诊断日志 ===',
    `导出时间: ${formatCrashTime(Date.now())}`,
    meta?.appVersion ? `应用版本: ${meta.appVersion}` : '',
    meta?.deviceSummary ? `设备环境: ${meta.deviceSummary}` : '',
    `记录数量: ${logs.length} 条`,
    '',
  ].filter(Boolean);

  for (let i = 0; i < logs.length; i++) {
    const it = logs[i];
    lines.push(
      `--- #${i + 1} [${getCrashSourceLabel(it.source)}] ${formatCrashTime(it.timestampMs || it.timestamp)} ---`,
      `类型: ${it.title}`,
      `消息: ${it.message}`,
      it.thread ? `线程: ${it.thread}` : '',
      it.device ? `环境: ${it.device}` : '',
      it.stack ? `堆栈:\n${it.stack}` : '',
      ''
    );
  }
  return lines.filter((line, idx, arr) => line !== '' || arr[idx - 1] !== '').join('\n').trim();
}
