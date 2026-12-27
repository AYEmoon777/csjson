import { useEffect, useState } from 'react';
import { createPortal } from 'react-dom';
import {
  AlertTriangle,
  Check,
  ChevronDown,
  Copy,
  RefreshCw,
  Trash2,
  X,
} from 'lucide-react';
import {
  clearAllCrashLogs,
  formatCrashLogsForShare,
  formatCrashTime,
  getCrashSourceLabel,
  getMergedCrashLogs,
  markAllCrashLogsRead,
  type CrashLogEntry,
} from '../lib/crashLogger';

interface CrashLogModalProps {
  open: boolean;
  onClose: () => void;
  onLogsChanged?: (count: number, unreadCount: number) => void;
}

async function copyText(text: string): Promise<boolean> {
  try {
    await navigator.clipboard.writeText(text);
    return true;
  } catch {
    try {
      const ta = document.createElement('textarea');
      ta.value = text;
      ta.style.position = 'fixed';
      ta.style.opacity = '0';
      document.body.appendChild(ta);
      ta.select();
      const ok = document.execCommand('copy');
      document.body.removeChild(ta);
      return ok;
    } catch {
      return false;
    }
  }
}

export function CrashLogModal({ open, onClose, onLogsChanged }: CrashLogModalProps) {
  const [logs, setLogs] = useState<CrashLogEntry[]>([]);
  const [deviceSummary, setDeviceSummary] = useState('');
  const [appVersion, setAppVersion] = useState('');
  const [loading, setLoading] = useState(false);
  const [expandedId, setExpandedId] = useState<string | null>(null);
  const [copiedKey, setCopiedKey] = useState<string | null>(null);
  const [confirmClear, setConfirmClear] = useState(false);

  const loadData = async (shouldMarkRead = false) => {
    setLoading(true);
    try {
      const res = await getMergedCrashLogs();
      setLogs(res.logs);
      setDeviceSummary(res.deviceSummary);
      setAppVersion(res.appVersion);
      if (res.logs.length > 0 && !expandedId) {
        setExpandedId(res.logs[0].id);
      }
      if (shouldMarkRead && res.unreadCount > 0) {
        await markAllCrashLogsRead();
        onLogsChanged?.(res.logs.length, 0);
      } else {
        onLogsChanged?.(res.logs.length, res.unreadCount);
      }
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    if (!open) {
      setConfirmClear(false);
      return;
    }
    void loadData(true);
    const prevOverflow = document.body.style.overflow;
    document.body.style.overflow = 'hidden';
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        e.preventDefault();
        onClose();
      }
    };
    window.addEventListener('keydown', onKey);
    return () => {
      document.body.style.overflow = prevOverflow;
      window.removeEventListener('keydown', onKey);
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open]);

  if (!open || typeof document === 'undefined') return null;

  const nativeCount = logs.filter(
    (l) => l.source === 'native_crash' || l.source === 'webview_crash'
  ).length;
  const jsCount = logs.length - nativeCount;

  const handleCopyAll = async () => {
    if (logs.length === 0) return;
    const text = formatCrashLogsForShare(logs, { deviceSummary, appVersion });
    const ok = await copyText(text);
    if (ok) {
      setCopiedKey('all');
      window.setTimeout(() => setCopiedKey((c) => (c === 'all' ? null : c)), 2000);
    }
  };

  const handleCopyOne = async (entry: CrashLogEntry) => {
    const text = formatCrashLogsForShare([entry], { deviceSummary, appVersion });
    const ok = await copyText(text);
    if (ok) {
      setCopiedKey(entry.id);
      window.setTimeout(() => setCopiedKey((c) => (c === entry.id ? null : c)), 1800);
    }
  };

  const handleClear = async () => {
    if (!confirmClear) {
      setConfirmClear(true);
      window.setTimeout(() => setConfirmClear(false), 3500);
      return;
    }
    setConfirmClear(false);
    await clearAllCrashLogs();
    setLogs([]);
    setExpandedId(null);
    onLogsChanged?.(0, 0);
  };

  return createPortal(
    <div
      role="dialog"
      aria-modal="true"
      aria-label="崩溃与错误日志"
      data-testid="crash-log-modal"
      className="fixed inset-0 z-[95] isolate flex items-end sm:items-center justify-center p-0 sm:p-4"
    >
      <div
        className="absolute inset-0 bg-slate-950/55"
        onClick={onClose}
      />
      <div className="relative z-10 w-full sm:max-w-2xl max-h-[86dvh] bg-white rounded-t-2xl sm:rounded-2xl shadow-2xl border border-slate-200 flex flex-col overflow-hidden [contain:layout_paint]">
        {/* Header */}
        <div className="shrink-0 px-4 sm:px-5 py-3.5 border-b border-slate-100 flex items-center justify-between gap-3">
          <div className="flex items-center gap-2.5 min-w-0">
            <span className="w-8 h-8 rounded-xl bg-amber-50 border border-amber-200 text-amber-600 flex items-center justify-center shrink-0">
              <AlertTriangle className="w-4 h-4" />
            </span>
            <div className="min-w-0">
              <h2 className="text-sm sm:text-[15px] font-bold text-slate-900 leading-tight">
                崩溃与严重错误日志
              </h2>
              <p className="text-[11px] text-slate-500 truncate mt-0.5">
                {logs.length > 0
                  ? `共 ${logs.length} 条（原生 ${nativeCount} · 界面/脚本 ${jsCount}）· 已自动脱敏`
                  : '记录闪退、白屏与未捕获异常，便于定位修复'}
              </p>
            </div>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="关闭崩溃日志"
            className="h-8 w-8 inline-flex items-center justify-center rounded-full text-slate-500 hover:bg-slate-100 hover:text-slate-900 transition-colors shrink-0"
          >
            <X className="w-4 h-4" />
          </button>
        </div>

        {/* Device meta bar */}
        {(deviceSummary || appVersion) && (
          <div className="shrink-0 px-4 sm:px-5 py-2 bg-slate-50 border-b border-slate-100 flex items-center justify-between gap-2 text-[10.5px] text-slate-500">
            <span className="truncate font-mono">{deviceSummary || 'Web 环境'}</span>
            {appVersion && (
              <span className="shrink-0 rounded bg-white border border-slate-200 px-1.5 py-0.5 font-mono text-slate-600">
                v{appVersion}
              </span>
            )}
          </div>
        )}

        {/* Log list */}
        <div className="flex-1 min-h-0 overflow-y-auto overscroll-contain px-4 sm:px-5 py-3 space-y-2.5">
          {loading ? (
            <div className="py-12 text-center text-xs text-slate-400">正在读取日志...</div>
          ) : logs.length === 0 ? (
            <div className="py-12 text-center space-y-1.5">
              <div className="text-sm font-medium text-slate-700">暂无崩溃记录</div>
              <p className="text-xs text-slate-400 max-w-xs mx-auto leading-relaxed">
                若后续遇到白屏、闪退、界面异常或「应用已停止」，重启后打开此处即可复制完整报错代码。
              </p>
            </div>
          ) : (
            logs.map((entry) => {
              const isOpen = expandedId === entry.id;
              const isNative =
                entry.source === 'native_crash' || entry.source === 'webview_crash';
              const isFatal = entry.level === 'fatal' || isNative;
              return (
                <div
                  key={entry.id}
                  className={`rounded-xl border transition-colors overflow-hidden ${
                    isFatal
                      ? 'border-rose-200/90 bg-rose-50/35'
                      : 'border-slate-200 bg-white'
                  }`}
                >
                  <button
                    type="button"
                    onClick={() => setExpandedId((cur) => (cur === entry.id ? null : entry.id))}
                    className="w-full text-left px-3 py-2.5 flex items-start gap-2.5 hover:bg-slate-50/80 transition-colors"
                  >
                    <div className="flex-1 min-w-0 space-y-1">
                      <div className="flex items-center flex-wrap gap-1.5">
                        <span
                          className={`px-1.5 py-0.5 rounded text-[10px] font-semibold leading-none ${
                            isNative
                              ? 'bg-rose-600 text-white'
                              : isFatal
                                ? 'bg-amber-500 text-white'
                                : 'bg-slate-200 text-slate-700'
                          }`}
                        >
                          {getCrashSourceLabel(entry.source)}
                        </span>
                        <span className="font-mono text-[11px] font-semibold text-slate-900 truncate max-w-full">
                          {entry.title}
                        </span>
                        <span className="font-mono text-[10px] text-slate-400 tabular-nums ml-auto">
                          {formatCrashTime(entry.timestampMs || entry.timestamp)}
                        </span>
                      </div>
                      <p className="text-[11.5px] text-slate-600 line-clamp-2 break-words leading-snug">
                        {entry.message}
                      </p>
                    </div>
                    <ChevronDown
                      className={`w-4 h-4 text-slate-400 shrink-0 mt-0.5 transition-transform ${
                        isOpen ? 'rotate-180' : ''
                      }`}
                    />
                  </button>

                  {isOpen && (
                    <div className="px-3 pb-3 pt-1.5 border-t border-slate-200/70 bg-white space-y-2">
                      <div className="flex items-center justify-between gap-2 text-[10.5px] text-slate-500">
                        <span className="font-mono truncate">
                          {entry.thread ? `线程: ${entry.thread}` : ''}
                          {entry.appVersion ? ` · v${entry.appVersion}` : ''}
                        </span>
                        <button
                          type="button"
                          onClick={() => void handleCopyOne(entry)}
                          className="inline-flex items-center gap-1 rounded-md border border-slate-200 bg-slate-50 hover:bg-slate-100 px-2 py-1 text-[10.5px] font-medium text-slate-700 shrink-0 transition-colors"
                        >
                          {copiedKey === entry.id ? (
                            <>
                              <Check className="w-3 h-3 text-emerald-600" />
                              <span className="text-emerald-700">已复制</span>
                            </>
                          ) : (
                            <>
                              <Copy className="w-3 h-3" />
                              <span>复制此条</span>
                            </>
                          )}
                        </button>
                      </div>
                      <pre className="rounded-lg bg-slate-950 text-slate-100 p-2.5 text-[10.5px] leading-relaxed font-mono overflow-x-auto max-h-56 whitespace-pre-wrap break-all select-text">
                        {[entry.message, entry.stack].filter(Boolean).join('\n\n') || '无堆栈详情'}
                      </pre>
                    </div>
                  )}
                </div>
              );
            })
          )}
        </div>

        {/* Footer actions */}
        <div className="shrink-0 px-4 sm:px-5 py-3 border-t border-slate-100 bg-slate-50 flex flex-wrap items-center justify-between gap-2 pb-[max(0.75rem,env(safe-area-inset-bottom))]">
          <div className="flex items-center gap-2">
            <button
              type="button"
              onClick={() => void loadData(false)}
              className="inline-flex items-center gap-1 h-8 px-2.5 rounded-lg border border-slate-200 bg-white hover:bg-slate-100 text-xs font-medium text-slate-700 transition-colors"
            >
              <RefreshCw className="w-3.5 h-3.5" />
              <span>刷新</span>
            </button>
            {logs.length > 0 && (
              <button
                type="button"
                onClick={() => void handleClear()}
                className={`inline-flex items-center gap-1 h-8 px-2.5 rounded-lg border text-xs font-medium transition-colors ${
                  confirmClear
                    ? 'border-rose-300 bg-rose-600 text-white'
                    : 'border-slate-200 bg-white hover:bg-rose-50 hover:text-rose-700 hover:border-rose-200 text-slate-600'
                }`}
              >
                <Trash2 className="w-3.5 h-3.5" />
                <span>{confirmClear ? '再点确认清空' : '清空日志'}</span>
              </button>
            )}
          </div>

          <button
            type="button"
            disabled={logs.length === 0}
            onClick={() => void handleCopyAll()}
            className="inline-flex items-center gap-1.5 h-8 px-3.5 rounded-lg bg-blue-600 hover:bg-blue-700 disabled:bg-slate-200 disabled:text-slate-500 text-white text-xs font-semibold transition-colors"
          >
            {copiedKey === 'all' ? (
              <>
                <Check className="w-3.5 h-3.5" />
                <span>已复制全部报告</span>
              </>
            ) : (
              <>
                <Copy className="w-3.5 h-3.5" />
                <span>复制全部报告</span>
              </>
            )}
          </button>
        </div>
      </div>
    </div>,
    document.body
  );
}
