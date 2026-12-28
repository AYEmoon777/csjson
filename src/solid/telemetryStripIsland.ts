import { formatSyncOffsetLabel } from '../lib/asrModels';

export interface SolidSyncTelemetryInput {
  leadMs: number;
  syncOffsetMs: number;
  measuredAsrMs: number;
  measuredRtf: number;
}

export interface SolidSyncTelemetryStore {
  update: (next: SolidSyncTelemetryInput) => void;
  getFormattedText: () => string;
  mount: (container: HTMLElement) => () => void;
  dispose: () => void;
}

function formatSyncTelemetryText(input: SolidSyncTelemetryInput): string {
  const leadSec = (Math.max(0, input.leadMs) / 1000).toFixed(1);
  const parts = [`预读 ${leadSec}s`];
  if (input.syncOffsetMs !== 0) {
    parts.push(`微调 ${formatSyncOffsetLabel(input.syncOffsetMs)}`);
  }
  if (input.measuredAsrMs > 0) {
    parts.push(`ASR ${Math.round(input.measuredAsrMs)}ms`);
  }
  if (input.measuredRtf > 0) {
    parts.push(`RTF ${input.measuredRtf.toFixed(2)}`);
  }
  return parts.join(' · ');
}

/**
 * Zero-dependency direct-DOM controller for live ASR sync telemetry
 * (`预读 X.Xs · 微调 ... · ASR XXXms · RTF 0.XX`), mutating a single Text node
 * directly without triggering React reconciliation or loading a second JS runtime.
 */
export function createSolidSyncTelemetryStore(
  initial: SolidSyncTelemetryInput = {
    leadMs: 3600,
    syncOffsetMs: 0,
    measuredAsrMs: 0,
    measuredRtf: 0,
  }
): SolidSyncTelemetryStore {
  let formattedText = formatSyncTelemetryText(initial);
  let textNode: Text | null = null;
  let disposed = false;

  function mount(container: HTMLElement): () => void {
    const node = document.createTextNode(formattedText);
    textNode = node;
    while (container.firstChild) {
      container.removeChild(container.firstChild);
    }
    container.appendChild(node);
    return () => {
      if (textNode === node) {
        textNode = null;
      }
      while (container.firstChild) {
        container.removeChild(container.firstChild);
      }
    };
  }

  return {
    update(next) {
      if (disposed) return;
      const nextText = formatSyncTelemetryText(next);
      if (nextText === formattedText) return;
      formattedText = nextText;
      if (textNode && textNode.nodeValue !== nextText) {
        textNode.nodeValue = nextText;
      }
    },
    getFormattedText() {
      return formattedText;
    },
    mount,
    dispose() {
      disposed = true;
      textNode = null;
    },
  };
}
