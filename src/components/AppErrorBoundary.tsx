import { Component, type ErrorInfo, type ReactNode } from 'react';
import { AlertTriangle, Check, Copy, RotateCcw } from 'lucide-react';
import { formatCrashLogsForShare, recordCrashLog, type CrashLogEntry } from '../lib/crashLogger';

interface Props {
  children: ReactNode;
}

interface State {
  hasError: boolean;
  message: string;
  stack: string;
  entry: CrashLogEntry | null;
  copied: boolean;
}

export class AppErrorBoundary extends Component<Props, State> {
  state: State = { hasError: false, message: '', stack: '', entry: null, copied: false };

  static getDerivedStateFromError(error: Error): Partial<State> {
    return {
      hasError: true,
      message: error?.message || '页面渲染出现异常',
      stack: error?.stack || '',
    };
  }

  componentDidCatch(error: Error, info: ErrorInfo) {
    console.error('[AppErrorBoundary]', error, info.componentStack);
    const mergedStack = [error?.stack || '', info.componentStack ? `ComponentStack:\n${info.componentStack}` : '']
      .filter(Boolean)
      .join('\n\n');
    const entry = recordCrashLog({
      source: 'react_error',
      level: 'fatal',
      title: error?.name || 'ReactRenderError',
      message: error?.message || '页面渲染出现异常',
      stack: mergedStack,
    });
    this.setState({ stack: mergedStack, entry });
  }

  handleCopyReport = async () => {
    const entry: CrashLogEntry = this.state.entry || {
      id: `fallback-${Date.now()}`,
      timestamp: new Date().toISOString(),
      timestampMs: Date.now(),
      source: 'react_error',
      level: 'fatal',
      title: 'ReactRenderError',
      message: this.state.message,
      stack: this.state.stack,
    };
    const report = formatCrashLogsForShare([entry]);
    try {
      await navigator.clipboard.writeText(report);
      this.setState({ copied: true });
      window.setTimeout(() => this.setState({ copied: false }), 2000);
    } catch {
      try {
        const ta = document.createElement('textarea');
        ta.value = report;
        ta.style.position = 'fixed';
        ta.style.opacity = '0';
        document.body.appendChild(ta);
        ta.select();
        document.execCommand('copy');
        document.body.removeChild(ta);
        this.setState({ copied: true });
        window.setTimeout(() => this.setState({ copied: false }), 2000);
      } catch {
        // ignore
      }
    }
  };

  handleRecover = () => {
    this.setState({ hasError: false, message: '', stack: '', entry: null, copied: false });
  };

  handleReload = () => {
    window.location.reload();
  };

  render() {
    if (!this.state.hasError) {
      return this.props.children;
    }
    return (
      <div className="min-h-[100dvh] bg-slate-50 flex items-center justify-center p-5">
        <div className="w-full max-w-md rounded-2xl border border-slate-200 bg-white p-5 sm:p-6 shadow-sm space-y-4">
          <div className="flex flex-col items-center text-center space-y-2">
            <div className="w-11 h-11 rounded-2xl bg-amber-50 border border-amber-200 flex items-center justify-center text-amber-600">
              <AlertTriangle className="w-5 h-5" aria-hidden="true" />
            </div>
            <h2 className="text-base font-bold text-slate-900">界面发生异常（已写入崩溃日志）</h2>
            <p className="text-xs text-slate-500 break-words leading-relaxed">
              {this.state.message}
            </p>
          </div>
          {this.state.stack && (
            <pre className="rounded-lg bg-slate-950 text-slate-100 p-2.5 text-[10px] font-mono leading-relaxed overflow-x-auto max-h-36 whitespace-pre-wrap break-all select-text">
              {this.state.stack.slice(0, 1200)}
            </pre>
          )}
          <div className="flex flex-wrap items-center justify-center gap-2">
            <button
              type="button"
              onClick={() => void this.handleCopyReport()}
              className="inline-flex items-center gap-1.5 px-3 py-2 rounded-lg border border-slate-200 bg-slate-50 hover:bg-slate-100 text-xs font-medium text-slate-700 transition-colors"
            >
              {this.state.copied ? (
                <>
                  <Check className="w-3.5 h-3.5 text-emerald-600" aria-hidden="true" />
                  <span className="text-emerald-700">已复制报错</span>
                </>
              ) : (
                <>
                  <Copy className="w-3.5 h-3.5" aria-hidden="true" />
                  <span>复制报错代码</span>
                </>
              )}
            </button>
            <button
              type="button"
              onClick={this.handleRecover}
              className="px-3.5 py-2 rounded-lg border border-slate-200 bg-white hover:bg-slate-50 text-xs font-medium text-slate-700 transition-colors"
            >
              尝试恢复
            </button>
            <button
              type="button"
              onClick={this.handleReload}
              className="inline-flex items-center gap-1.5 px-3.5 py-2 rounded-lg bg-blue-600 hover:bg-blue-700 text-xs font-medium text-white transition-colors"
            >
              <RotateCcw className="w-3.5 h-3.5" aria-hidden="true" />
              <span>重新载入</span>
            </button>
          </div>
        </div>
      </div>
    );
  }
}
