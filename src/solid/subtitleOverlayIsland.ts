import { createRenderEffect, createRoot, createSignal, flush } from 'solid-js';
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

/**
 * Fine-grained SolidJS 2.0 reactive store + zero-VDOM DOM island for the 60fps
 * live bilingual & KTV karaoke subtitle overlay.
 *
 * Uses Solid 2.0's two-phase `createRenderEffect(compute, effect)` and automatic
 * signal batching so high-frequency karaoke ticks mutate only the changed
 * character `<span>` classNames without triggering React reconciliation.
 */
export function createSolidSubtitleOverlayStore(): SolidSubtitleOverlayStore {
  let rootDispose: (() => void) | null = null;

  const signals = createRoot((dispose) => {
    rootDispose = dispose;
    const [visible, setVisible] = createSignal(false);
    const [ja, setJa] = createSignal('');
    const [zh, setZh] = createSignal('');
    const [mode, setMode] = createSignal<SubtitleDisplayMode>('bilingual');
    const [fontSize, setFontSize] = createSignal<SubtitleFontSize>('md');
    const [karaokeEnabled, setKaraokeEnabled] = createSignal(true);
    const [karaoke, setKaraoke] = createSignal<KaraokeProgressState | null>(null);
    const [bottomClass, setBottomClass] = createSignal<'bottom-3' | 'bottom-12' | 'bottom-4'>(
      'bottom-4'
    );

    return {
      visible,
      setVisible,
      ja,
      setJa,
      zh,
      setZh,
      mode,
      setMode,
      fontSize,
      setFontSize,
      karaokeEnabled,
      setKaraokeEnabled,
      karaoke,
      setKaraoke,
      bottomClass,
      setBottomClass,
    };
  });

  function mount(container: HTMLElement): () => void {
    let mountDispose: (() => void) | null = null;

    createRoot((dispose) => {
      mountDispose = dispose;

      const rootEl = document.createElement('div');
      rootEl.setAttribute('data-testid', 'web-live-subtitle-overlay');
      rootEl.setAttribute('data-renderer', 'solid-js');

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
      container.replaceChildren(rootEl);

      // Cached per-character <span> pool so 60fps karaoke ticks never rebuild DOM nodes
      let cachedSecondaryText = '';
      let secondaryCharSpans: HTMLSpanElement[] = [];
      let cachedJaOnlyText = '';
      let jaOnlyCharSpans: HTMLSpanElement[] = [];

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
        host.replaceChildren(frag);
        return { text, spans };
      };

      const paintKaraokeSpans = (
        spans: HTMLSpanElement[],
        state: KaraokeProgressState | null,
        jaOnly: boolean
      ) => {
        const unlitClass = jaOnly ? 'text-slate-200/75' : 'text-slate-300/70';
        const litCount = state ? state.litCount : 0;
        const activeIndex = state ? state.activeIndex : -1;
        for (let i = 0; i < spans.length; i++) {
          const nextClass =
            i < litCount ? CHAR_LIT_CLASS : i === activeIndex ? CHAR_ACTIVE_CLASS : unlitClass;
          if (spans[i].className !== nextClass) {
            spans[i].className = nextClass;
          }
        }
      };

      // Effect 1: Visibility & vertical placement (only runs when visibility/controls change)
      createRenderEffect(
        () => ({
          isShown: signals.visible() && Boolean(signals.zh() || signals.ja()),
          btm: signals.bottomClass(),
        }),
        ({ isShown, btm }) => {
          rootEl.style.display = isShown ? '' : 'none';
          rootEl.className = `pointer-events-none absolute inset-x-2.5 flex justify-center z-10 transition-opacity duration-75 ${btm}`;
        }
      );

      // Effect 2: Typography & line visibility (only runs on mode/fontSize/text change)
      createRenderEffect(
        () => ({
          m: signals.mode(),
          fs: signals.fontSize(),
          zhText: signals.zh(),
          jaText: signals.ja(),
        }),
        ({ m, fs, zhText, jaText }) => {
          const mainSizeClass = fs === 'sm' ? 'text-xs' : fs === 'lg' ? 'text-base' : 'text-sm';
          const subSizeClass =
            fs === 'sm' ? 'text-[10px]' : fs === 'lg' ? 'text-xs' : 'text-[11px]';

          const showPrimary = (m === 'bilingual' || m === 'zh') && Boolean(zhText || jaText);
          primaryLine.style.display = showPrimary ? '' : 'none';
          if (showPrimary) {
            primaryLine.className = `font-semibold text-white leading-[1.35] tracking-[0.02em] drop-shadow-[0_1px_2px_rgba(0,0,0,0.95)] ${mainSizeClass}`;
            const nextPrimary = zhText || jaText;
            if (primaryLine.textContent !== nextPrimary) {
              primaryLine.textContent = nextPrimary;
            }
          }

          const showSecondary = m === 'bilingual' && Boolean(jaText);
          secondaryLine.style.display = showSecondary ? '' : 'none';
          if (showSecondary) {
            secondaryLine.className = `text-slate-200/90 leading-[1.32] tracking-[0.015em] mt-0.5 drop-shadow-[0_1px_2px_rgba(0,0,0,0.9)] ${subSizeClass}`;
          }

          const showJaOnly = m === 'ja' && Boolean(jaText || zhText);
          jaOnlyLine.style.display = showJaOnly ? '' : 'none';
          if (showJaOnly) {
            jaOnlyLine.className = `font-semibold text-white leading-[1.35] tracking-[0.02em] drop-shadow-[0_1px_2px_rgba(0,0,0,0.95)] ${mainSizeClass}`;
          }
        }
      );

      // Effect 3: Fine-grained 60fps karaoke highlight (touches ONLY character <span> classes)
      createRenderEffect(
        () => ({
          m: signals.mode(),
          jaText: signals.ja(),
          zhText: signals.zh(),
          kEnabled: signals.karaokeEnabled(),
          kState: signals.karaoke(),
        }),
        ({ m, jaText, zhText, kEnabled, kState }) => {
          const useKaraokeSpans = Boolean(kEnabled && kState && jaText);

          if (m === 'bilingual' && jaText) {
            const synced = syncCharPool(
              secondaryLine,
              jaText,
              useKaraokeSpans,
              cachedSecondaryText,
              secondaryCharSpans
            );
            cachedSecondaryText = synced.text;
            secondaryCharSpans = synced.spans;
            if (useKaraokeSpans) {
              paintKaraokeSpans(secondaryCharSpans, kState, false);
            }
          }

          if (m === 'ja' && (jaText || zhText)) {
            if (jaText) {
              const synced = syncCharPool(
                jaOnlyLine,
                jaText,
                useKaraokeSpans,
                cachedJaOnlyText,
                jaOnlyCharSpans
              );
              cachedJaOnlyText = synced.text;
              jaOnlyCharSpans = synced.spans;
              if (useKaraokeSpans) {
                paintKaraokeSpans(jaOnlyCharSpans, kState, true);
              }
            } else {
              cachedJaOnlyText = '';
              jaOnlyCharSpans = [];
              if (jaOnlyLine.textContent !== zhText) {
                jaOnlyLine.textContent = zhText;
              }
            }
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
    setCaption(nextJa: string, nextZh: string) {
      signals.setJa(nextJa);
      signals.setZh(nextZh);
      flush();
    },
    setVisible(nextVisible: boolean) {
      signals.setVisible(nextVisible);
      flush();
    },
    setKaraokeTick(
      nextVisible: boolean,
      nextJa: string,
      nextZh: string,
      nextKaraoke: KaraokeProgressState | null
    ) {
      if (nextVisible && (nextJa || nextZh)) {
        if (nextJa && nextJa !== signals.ja()) signals.setJa(nextJa);
        if (nextZh && nextZh !== signals.zh()) signals.setZh(nextZh);
        signals.setKaraoke(nextKaraoke);
        signals.setVisible(true);
      } else {
        signals.setKaraoke(null);
        signals.setVisible(false);
      }
      flush();
    },
    setKaraoke(nextKaraoke: KaraokeProgressState | null) {
      signals.setKaraoke(nextKaraoke);
      flush();
    },
    setDisplayConfig(cfg) {
      signals.setMode(cfg.mode);
      signals.setFontSize(cfg.fontSize);
      signals.setKaraokeEnabled(cfg.karaokeEnabled);
      signals.setBottomClass(cfg.bottomClass);
      flush();
    },
    getSnapshot() {
      return {
        visible: signals.visible(),
        ja: signals.ja(),
        zh: signals.zh(),
        mode: signals.mode(),
        fontSize: signals.fontSize(),
        karaokeEnabled: signals.karaokeEnabled(),
        karaoke: signals.karaoke(),
        bottomClass: signals.bottomClass(),
      };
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
