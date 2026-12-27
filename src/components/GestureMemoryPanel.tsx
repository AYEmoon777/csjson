import { useMemo, useState } from 'react';
import { Pointer, Search, Trash2, X } from 'lucide-react';
import {
  formatSavedPlayerGestureLabel,
  type SavedPlayerGesture,
} from '../lib/nativeBrowser';

interface GestureMemoryPanelProps {
  gestures: SavedPlayerGesture[];
  currentDomain?: string;
  domainNameMap?: Record<string, string>;
  clearingDomain?: string | null;
  onClearDomain: (domain: string) => void;
  onClearAll: () => void;
  onClose?: () => void;
}

function formatGestureTime(ts: number): string {
  if (!Number.isFinite(ts) || ts <= 0) return '';
  const d = new Date(ts);
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${d.getMonth() + 1}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

export function GestureMemoryPanel({
  gestures,
  currentDomain = '',
  domainNameMap = {},
  clearingDomain = null,
  onClearDomain,
  onClearAll,
  onClose,
}: GestureMemoryPanelProps) {
  const [query, setQuery] = useState('');
  const [confirmClearAll, setConfirmClearAll] = useState(false);

  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase();
    const list = q
      ? gestures.filter((g) => {
          const siteName = (domainNameMap[g.domain] || '').toLowerCase();
          return (
            g.domain.toLowerCase().includes(q) ||
            siteName.includes(q) ||
            (g.srcHost || '').toLowerCase().includes(q) ||
            (g.selector || '').toLowerCase().includes(q)
          );
        })
      : gestures;
    if (!currentDomain) return list;
    return [...list].sort((a, b) => {
      const aCur = a.domain === currentDomain ? 1 : 0;
      const bCur = b.domain === currentDomain ? 1 : 0;
      if (aCur !== bCur) return bCur - aCur;
      return (b.updatedAt || 0) - (a.updatedAt || 0);
    });
  }, [gestures, query, domainNameMap, currentDomain]);

  return (
    <div className="rounded-xl border border-slate-200 bg-slate-50/90 p-3 space-y-2.5 text-xs">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex items-center gap-1.5 min-w-0">
          <Pointer className="w-3.5 h-3.5 text-blue-600 shrink-0" aria-hidden="true" />
          <span className="font-semibold text-slate-800">
            各网站记忆点击手势 ({gestures.length})
          </span>
          <span className="text-[11px] text-slate-500 hidden sm:inline">
            误触后可按网站单独清除，下次点播重新记录
          </span>
        </div>

        <div className="flex items-center gap-1.5 shrink-0">
          {gestures.length > 1 &&
            (confirmClearAll ? (
              <div className="inline-flex items-center gap-1">
                <button
                  type="button"
                  disabled={clearingDomain === '*'}
                  onClick={() => {
                    setConfirmClearAll(false);
                    onClearAll();
                  }}
                  className="rounded-md bg-rose-600 px-2 py-1 text-[11px] font-medium text-white hover:bg-rose-700 disabled:opacity-50"
                >
                  确认清空全部
                </button>
                <button
                  type="button"
                  onClick={() => setConfirmClearAll(false)}
                  className="rounded-md border border-slate-200 bg-white px-2 py-1 text-[11px] text-slate-600 hover:bg-slate-100"
                >
                  取消
                </button>
              </div>
            ) : (
              <button
                type="button"
                onClick={() => setConfirmClearAll(true)}
                className="inline-flex items-center gap-1 rounded-md border border-rose-200 bg-white px-2 py-1 text-[11px] font-medium text-rose-700 hover:bg-rose-50 transition-colors"
              >
                <Trash2 className="w-3 h-3" aria-hidden="true" />
                <span>清空全部</span>
              </button>
            ))}

          {onClose && (
            <button
              type="button"
              onClick={onClose}
              aria-label="收起手势记忆管理"
              className="inline-flex items-center justify-center rounded-md p-1 text-slate-400 hover:bg-slate-200/70 hover:text-slate-700 transition-colors"
            >
              <X className="w-3.5 h-3.5" aria-hidden="true" />
            </button>
          )}
        </div>
      </div>

      {gestures.length > 4 && (
        <div className="relative">
          <Search
            className="w-3.5 h-3.5 text-slate-400 absolute left-2.5 top-1/2 -translate-y-1/2 pointer-events-none"
            aria-hidden="true"
          />
          <input
            type="text"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            placeholder="按站名或域名筛选已记忆手势..."
            className="w-full h-8 rounded-lg border border-slate-200 bg-white pl-8 pr-7 text-[11px] text-slate-800 placeholder:text-slate-400 focus:border-blue-500 focus:outline-none"
          />
          {query && (
            <button
              type="button"
              onClick={() => setQuery('')}
              aria-label="清空筛选"
              className="absolute right-2 top-1/2 -translate-y-1/2 text-slate-400 hover:text-slate-700"
            >
              <X className="w-3 h-3" />
            </button>
          )}
        </div>
      )}

      {gestures.length === 0 ? (
        <div className="rounded-lg border border-dashed border-slate-200 bg-white px-3 py-3 text-center text-[11px] text-slate-500">
          当前还没有任何已记住的网站点击手势。在内置浏览器中点击正片播放并捕获流后会自动记录。
        </div>
      ) : filtered.length === 0 ? (
        <div className="rounded-lg border border-slate-200 bg-white px-3 py-2.5 text-center text-[11px] text-slate-500">
          未找到匹配「{query}」的网站手势
        </div>
      ) : (
        <div className="max-h-56 overflow-y-auto divide-y divide-slate-100 rounded-lg border border-slate-200 bg-white">
          {filtered.map((g) => {
            const siteName = domainNameMap[g.domain];
            const isCurrent = Boolean(currentDomain && g.domain === currentDomain);
            const isClearing = clearingDomain === g.domain || clearingDomain === '*';
            const timeText = formatGestureTime(g.updatedAt);
            return (
              <div
                key={g.domain}
                className={`flex items-center justify-between gap-2 px-2.5 py-2 ${
                  isCurrent ? 'bg-blue-50/50' : ''
                }`}
              >
                <div className="min-w-0 flex-1 space-y-0.5">
                  <div className="flex flex-wrap items-center gap-1.5">
                    <span className="font-mono font-semibold text-slate-900 break-all">
                      {g.domain}
                    </span>
                    {siteName && (
                      <span className="text-[11px] text-slate-600 truncate max-w-[140px]">
                        {siteName}
                      </span>
                    )}
                    {isCurrent && (
                      <span className="rounded bg-blue-100 px-1.5 py-0.5 text-[10px] font-medium text-blue-700">
                        当前站
                      </span>
                    )}
                  </div>
                  <div className="flex flex-wrap items-center gap-x-2 gap-y-0.5 text-[11px] text-slate-500">
                    <span>{formatSavedPlayerGestureLabel(g)}</span>
                    {timeText && <span className="tabular-nums text-slate-400">{timeText}</span>}
                  </div>
                </div>

                <button
                  type="button"
                  disabled={isClearing}
                  onClick={() => onClearDomain(g.domain)}
                  className="inline-flex shrink-0 items-center gap-1 rounded-md border border-rose-200 bg-rose-50/70 px-2.5 py-1 text-[11px] font-medium text-rose-700 hover:bg-rose-100 disabled:opacity-50 transition-colors"
                >
                  <Trash2 className="w-3 h-3" aria-hidden="true" />
                  <span>{isClearing ? '清除中...' : '清除'}</span>
                </button>
              </div>
            );
          })}
        </div>
      )}
    </div>
  );
}
