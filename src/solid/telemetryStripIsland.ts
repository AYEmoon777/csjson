import { createMemo, createRenderEffect, createRoot, createSignal, flush } from 'solid-js';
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

/**
 * Fine-grained SolidJS 2.0 reactive island for live ASR sync telemetry
 * (`预读 X.Xs · 微调 ... · ASR XXXms · RTF 0.XX`), updating a single text node
 * directly via SolidJS signals, `createMemo`, and two-phase `createRenderEffect`.
 */
export function createSolidSyncTelemetryStore(
  initial: SolidSyncTelemetryInput = {
    leadMs: 3600,
    syncOffsetMs: 0,
    measuredAsrMs: 0,
    measuredRtf: 0,
  }
): SolidSyncTelemetryStore {
  let rootDispose: (() => void) | null = null;

  const state = createRoot((dispose) => {
    rootDispose = dispose;
    const [leadMs, setLeadMs] = createSignal(initial.leadMs);
    const [syncOffsetMs, setSyncOffsetMs] = createSignal(initial.syncOffsetMs);
    const [measuredAsrMs, setMeasuredAsrMs] = createSignal(initial.measuredAsrMs);
    const [measuredRtf, setMeasuredRtf] = createSignal(initial.measuredRtf);

    const formatted = createMemo(() => {
      const leadSec = (Math.max(0, leadMs()) / 1000).toFixed(1);
      const offset = syncOffsetMs();
      const asrMs = measuredAsrMs();
      const rtf = measuredRtf();
      const parts = [`预读 ${leadSec}s`];
      if (offset !== 0) {
        parts.push(`微调 ${formatSyncOffsetLabel(offset)}`);
      }
      if (asrMs > 0) {
        parts.push(`ASR ${Math.round(asrMs)}ms`);
      }
      if (rtf > 0) {
        parts.push(`RTF ${rtf.toFixed(2)}`);
      }
      return parts.join(' · ');
    });

    return {
      setLeadMs,
      setSyncOffsetMs,
      setMeasuredAsrMs,
      setMeasuredRtf,
      formatted,
    };
  });

  function mount(container: HTMLElement): () => void {
    let mountDispose: (() => void) | null = null;
    createRoot((dispose) => {
      mountDispose = dispose;
      const textNode = document.createTextNode(state.formatted());
      container.replaceChildren(textNode);
      createRenderEffect(
        () => state.formatted(),
        (nextText) => {
          if (textNode.nodeValue !== nextText) {
            textNode.nodeValue = nextText;
          }
        }
      );
    });
    flush();
    return () => {
      if (mountDispose) {
        mountDispose();
        mountDispose = null;
      }
      container.replaceChildren();
    };
  }

  return {
    update(next) {
      state.setLeadMs(next.leadMs);
      state.setSyncOffsetMs(next.syncOffsetMs);
      state.setMeasuredAsrMs(next.measuredAsrMs);
      state.setMeasuredRtf(next.measuredRtf);
      flush();
    },
    getFormattedText() {
      return state.formatted();
    },
    mount,
    dispose() {
      if (rootDispose) {
        rootDispose();
        rootDispose = null;
      }
    },
  };
}
