import React, { useEffect, useRef } from 'react';
import type { SolidSubtitleOverlayStore } from './subtitleOverlayIsland';
import type { SolidSyncTelemetryStore } from './telemetryStripIsland';

interface SolidSubtitleOverlayHostProps {
  store: SolidSubtitleOverlayStore;
  active: boolean;
}

/**
 * Memoized React host for the SolidJS fine-grained subtitle/KTV overlay island.
 * Mounts once and never reconciles on 60fps karaoke ticks.
 */
export const SolidSubtitleOverlayHost = React.memo(function SolidSubtitleOverlayHost({
  store,
  active,
}: SolidSubtitleOverlayHostProps) {
  const containerRef = useRef<HTMLDivElement | null>(null);

  useEffect(() => {
    const el = containerRef.current;
    if (!el || !active) return;
    return store.mount(el);
  }, [store, active]);

  if (!active) return null;
  return <div ref={containerRef} className="contents" />;
});

interface SolidSyncTelemetryHostProps {
  store: SolidSyncTelemetryStore;
  className?: string;
}

/**
 * Memoized React host for the zero-dependency direct-DOM live ASR telemetry strip.
 */
export const SolidSyncTelemetryHost = React.memo(function SolidSyncTelemetryHost({
  store,
  className,
}: SolidSyncTelemetryHostProps) {
  const spanRef = useRef<HTMLSpanElement | null>(null);

  useEffect(() => {
    const el = spanRef.current;
    if (!el) return;
    return store.mount(el);
  }, [store]);

  return <span ref={spanRef} data-renderer="direct-dom" className={className} />;
});
