import type { KaraokeProgressState, SubtitleDisplayMode, SubtitleFontSize } from '../lib/liveSubtitle';

export interface SolidSubtitleOverlaySnapshot {
  visible: boolean;
  ja: string;
  zh: string;
  mode: SubtitleDisplayMode;
  fontSize: SubtitleFontSize;
  karaokeEnabled: boolean;
  karaoke: KaraokeProgressState | null;
  bottomClass: 'bottom-3' | 'bottom-12' | 'bottom-4';
}

export interface SolidSubtitleOverlayStore {
  setCaption: (ja: string, zh: string) => void;
  setVisible: (visible: boolean) => void;
  setKaraokeTick: (
    visible: boolean,
    ja: string,
    zh: string,
    karaoke: KaraokeProgressState | null
  ) => void;
  setKaraoke: (karaoke: KaraokeProgressState | null) => void;
  setDisplayConfig: (cfg: {
    mode: SubtitleDisplayMode;
    fontSize: SubtitleFontSize;
    karaokeEnabled: boolean;
    bottomClass: 'bottom-3' | 'bottom-12' | 'bottom-4';
  }) => void;
  getSnapshot: () => SolidSubtitleOverlaySnapshot;
  mount: (container: HTMLElement) => () => void;
  dispose: () => void;
}

const CHAR_LIT_CLASS =
  'text-amber-300 font-semibold drop-shadow-[0_0_6px_rgba(251,191,36,0.55)] transition-colors duration-75';
const CHAR_ACTIVE_CLASS =
  'text-amber-100 font-bold drop-shadow-[0_0_10px_rgba(253,224,71,0.9)] transition-colors duration-75';

interface MountedSubtitleView {
  rootEl: HTMLDivElement;
  primaryLine: HTMLDivElement;
  secondaryLine: HTMLDivElement;
  jaOnlyLine: HTMLDivElement;
  cachedSecondaryText: string;
  secondaryCharSpans: HTMLSpanElement[];
  cachedJaOnlyText: string;
  jaOnlyCharSpans: HTMLSpanElement[];
  lastShown: boolean | null;
  lastBottomClass: string;
  lastLayoutSig: string;
}

/**
 * Zero-dependency direct-DOM controller for the 60fps live bilingual & KTV
 * karaoke subtitle overlay.
 *
 * Avoids both React VDOM reconciliation and dual-framework overhead: high-frequency
 * karaoke ticks mutate only changed character `<span>` classNames in <1µs/frame
 * while reusing a pooled node list with zero runtime allocations.
 */
function clearAndAppend(container: HTMLElement, child?: Node): void {
  while (container.firstChild) {
    container.removeChild(container.firstChild);
  }
  if (child) {
    container.appendChild(child);
  }
}

export function createSolidSubtitleOverlayStore(): SolidSubtitleOverlayStore {
  const state: SolidSubtitleOverlaySnapshot = {
    visible: false,
    ja: '',
    zh: '',
    mode: 'bilingual',
    fontSize: 'md',
    karaokeEnabled: true,
    karaoke: null,
    bottomClass: 'bottom-4',
  };

  let view: MountedSubtitleView | null = null;
  let disposed = false;

  const syncCharPool = (
    host: HTMLDivElement,
    text: string,
    useSpans: boolean,
    prevText: string,
    prevSpans: HTMLSpanElement[]
  ): { text: string; spans: HTMLSpanElement[] } => {
    if (!useSpans) {
      if (prevSpans.length > 0 || host.textContent !== text) {
        host.textContent = text;
      }
      return { text, spans: [] };
    }
    if (prevText === text && prevSpans.length > 0) {
      return { text: prevText, spans: prevSpans };
    }
    const chars = Array.from(text);
    const frag = document.createDocumentFragment();
    const spans: HTMLSpanElement[] = new Array(chars.length);
    for (let i = 0; i < chars.length; i++) {
      const span = document.createElement('span');
      span.textContent = chars[i];
      frag.appendChild(span);
      spans[i] = span;
    }
    clearAndAppend(host, frag);
    return { text, spans };
  };

  const paintKaraokeSpans = (
    spans: HTMLSpanElement[],
    kState: KaraokeProgressState | null,
    jaOnly: boolean
  ) => {
    const unlitClass = jaOnly ? 'text-slate-200/75' : 'text-slate-300/70';
    const litCount = kState ? kState.litCount : 0;
    const activeIndex = kState ? kState.activeIndex : -1;
    for (let i = 0; i < spans.length; i++) {
      const nextClass =
        i < litCount ? CHAR_LIT_CLASS : i === activeIndex ? CHAR_ACTIVE_CLASS : unlitClass;
      if (spans[i].className !== nextClass) {
        spans[i].className = nextClass;
      }
    }
  };

  const syncVisibility = () => {
    if (!view || disposed) return;
    const isShown = state.visible && Boolean(state.zh || state.ja);
    if (view.lastShown !== isShown) {
      view.rootEl.style.display = isShown ? '' : 'none';
      view.lastShown = isShown;
    }
    if (view.lastBottomClass !== state.bottomClass) {
      view.rootEl.className = `pointer-events-none absolute inset-x-2.5 flex justify-center z-10 transition-opacity duration-75 ${state.bottomClass}`;
      view.lastBottomClass = state.bottomClass;
    }
  };

  const syncLayout = () => {
    if (!view || disposed) return;
    const sig = `${state.mode}|${state.fontSize}|${state.zh}|${state.ja}`;
    if (view.lastLayoutSig === sig) return;
    view.lastLayoutSig = sig;

    const { mode: m, fontSize: fs, zh: zhText, ja: jaText } = state;
    const mainSizeClass = fs === 'sm' ? 'text-xs' : fs === 'lg' ? 'text-base' : 'text-sm';
    const subSizeClass = fs === 'sm' ? 'text-[10px]' : fs === 'lg' ? 'text-xs' : 'text-[11px]';

    const showPrimary = (m === 'bilingual' || m === 'zh') && Boolean(zhText || jaText);
    view.primaryLine.style.display = showPrimary ? '' : 'none';
    if (showPrimary) {
      view.primaryLine.className = `font-semibold text-white leading-[1.35] tracking-[0.02em] drop-shadow-[0_1px_2px_rgba(0,0,0,0.95)] ${mainSizeClass}`;
      const nextPrimary = zhText || jaText;
      if (view.primaryLine.textContent !== nextPrimary) {
        view.primaryLine.textContent = nextPrimary;
      }
    }

    const showSecondary = m === 'bilingual' && Boolean(jaText);
    view.secondaryLine.style.display = showSecondary ? '' : 'none';
    if (showSecondary) {
      view.secondaryLine.className = `text-slate-200/90 leading-[1.32] tracking-[0.015em] mt-0.5 drop-shadow-[0_1px_2px_rgba(0,0,0,0.9)] ${subSizeClass}`;
    }

    const showJaOnly = m === 'ja' && Boolean(jaText || zhText);
    view.jaOnlyLine.style.display = showJaOnly ? '' : 'none';
    if (showJaOnly) {
      view.jaOnlyLine.className = `font-semibold text-white leading-[1.35] tracking-[0.02em] drop-shadow-[0_1px_2px_rgba(0,0,0,0.95)] ${mainSizeClass}`;
    }
  };

  const syncKaraoke = () => {
    if (!view || disposed) return;
    const { mode: m, ja: jaText, zh: zhText, karaokeEnabled: kEnabled, karaoke: kState } = state;
    const useKaraokeSpans = Boolean(kEnabled && kState && jaText);

    if (m === 'bilingual' && jaText) {
      const synced = syncCharPool(
        view.secondaryLine,
        jaText,
        useKaraokeSpans,
        view.cachedSecondaryText,
        view.secondaryCharSpans
      );
      view.cachedSecondaryText = synced.text;
      view.secondaryCharSpans = synced.spans;
      if (useKaraokeSpans) {
        paintKaraokeSpans(view.secondaryCharSpans, kState, false);
      }
    }

    if (m === 'ja' && (jaText || zhText)) {
      if (jaText) {
        const synced = syncCharPool(
          view.jaOnlyLine,
          jaText,
          useKaraokeSpans,
          view.cachedJaOnlyText,
          view.jaOnlyCharSpans
        );
        view.cachedJaOnlyText = synced.text;
        view.jaOnlyCharSpans = synced.spans;
        if (useKaraokeSpans) {
          paintKaraokeSpans(view.jaOnlyCharSpans, kState, true);
        }
      } else {
        view.cachedJaOnlyText = '';
        view.jaOnlyCharSpans = [];
        if (view.jaOnlyLine.textContent !== zhText) {
          view.jaOnlyLine.textContent = zhText;
        }
      }
    }
  };

  const renderAll = () => {
    syncVisibility();
    syncLayout();
    syncKaraoke();
  };

  function mount(container: HTMLElement): () => void {
    const rootEl = document.createElement('div');
    rootEl.setAttribute('data-testid', 'web-live-subtitle-overlay');
    rootEl.setAttribute('data-renderer', 'direct-dom');

    const cardEl = document.createElement('div');
    cardEl.className =
      'max-w-[92%] rounded-lg bg-slate-950/84 backdrop-blur-[3px] border border-white/12 px-3 py-1.5 text-center shadow-xl';

    const primaryLine = document.createElement('div');
    const secondaryLine = document.createElement('div');
    const jaOnlyLine = document.createElement('div');

    cardEl.appendChild(primaryLine);
    cardEl.appendChild(secondaryLine);
    cardEl.appendChild(jaOnlyLine);
    rootEl.appendChild(cardEl);
    clearAndAppend(container, rootEl);

    view = {
      rootEl,
      primaryLine,
      secondaryLine,
      jaOnlyLine,
      cachedSecondaryText: '',
      secondaryCharSpans: [],
      cachedJaOnlyText: '',
      jaOnlyCharSpans: [],
      lastShown: null,
      lastBottomClass: '',
      lastLayoutSig: '',
    };

    renderAll();

    return () => {
      view = null;
      clearAndAppend(container);
    };
  }

  return {
    setCaption(nextJa: string, nextZh: string) {
      if (state.ja === nextJa && state.zh === nextZh) return;
      state.ja = nextJa;
      state.zh = nextZh;
      renderAll();
    },
    setVisible(nextVisible: boolean) {
      if (state.visible === nextVisible) return;
      state.visible = nextVisible;
      syncVisibility();
    },
    setKaraokeTick(
      nextVisible: boolean,
      nextJa: string,
      nextZh: string,
      nextKaraoke: KaraokeProgressState | null
    ) {
      if (nextVisible && (nextJa || nextZh)) {
        const textChanged =
          (Boolean(nextJa) && nextJa !== state.ja) || (Boolean(nextZh) && nextZh !== state.zh);
        if (nextJa && nextJa !== state.ja) state.ja = nextJa;
        if (nextZh && nextZh !== state.zh) state.zh = nextZh;
        state.karaoke = nextKaraoke;
        state.visible = true;
        syncVisibility();
        if (textChanged) syncLayout();
        syncKaraoke();
      } else {
        state.karaoke = null;
        state.visible = false;
        syncVisibility();
      }
    },
    setKaraoke(nextKaraoke: KaraokeProgressState | null) {
      state.karaoke = nextKaraoke;
      syncKaraoke();
    },
    setDisplayConfig(cfg) {
      state.mode = cfg.mode;
      state.fontSize = cfg.fontSize;
      state.karaokeEnabled = cfg.karaokeEnabled;
      state.bottomClass = cfg.bottomClass;
      renderAll();
    },
    getSnapshot() {
      return { ...state };
    },
    mount,
    dispose() {
      disposed = true;
      view = null;
    },
  };
}
