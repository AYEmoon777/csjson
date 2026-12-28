import assert from 'node:assert/strict';
import test from 'node:test';
import { createSolidSubtitleOverlayStore } from './subtitleOverlayIsland';
import { createSolidSyncTelemetryStore } from './telemetryStripIsland';

test('SolidJS subtitle overlay store updates signals and 60fps karaoke ticks cleanly', () => {
  const store = createSolidSubtitleOverlayStore();
  try {
    const initial = store.getSnapshot();
    assert.equal(initial.visible, false);
    assert.equal(initial.ja, '');
    assert.equal(initial.zh, '');
    assert.equal(initial.mode, 'bilingual');
    assert.equal(initial.fontSize, 'md');
    assert.equal(initial.karaokeEnabled, true);

    store.setDisplayConfig({
      mode: 'ja',
      fontSize: 'lg',
      karaokeEnabled: true,
      bottomClass: 'bottom-12',
    });
    assert.equal(store.getSnapshot().mode, 'ja');
    assert.equal(store.getSnapshot().fontSize, 'lg');
    assert.equal(store.getSnapshot().bottomClass, 'bottom-12');

    store.setCaption('おはようございます', '早上好');
    store.setVisible(true);
    assert.equal(store.getSnapshot().visible, true);
    assert.equal(store.getSnapshot().ja, 'おはようございます');
    assert.equal(store.getSnapshot().zh, '早上好');

    // Simulate 60fps karaoke progression
    store.setKaraokeTick(true, 'おはようございます', '早上好', {
      charProgress: 4.5,
      litCount: 4,
      activeIndex: 4,
      activeFraction: 0.5,
      fillRatio: 0.5,
    });
    const during = store.getSnapshot();
    assert.equal(during.visible, true);
    assert.equal(during.karaoke?.litCount, 4);
    assert.equal(during.karaoke?.activeIndex, 4);

    // Hide cleanly when no active subtitle window
    store.setKaraokeTick(false, '', '', null);
    const hidden = store.getSnapshot();
    assert.equal(hidden.visible, false);
    assert.equal(hidden.karaoke, null);
  } finally {
    store.dispose();
  }
});

test('SolidJS sync telemetry store computes fine-grained memo text across updates', () => {
  const store = createSolidSyncTelemetryStore({
    leadMs: 2600,
    syncOffsetMs: 0,
    measuredAsrMs: 0,
    measuredRtf: 0,
  });
  try {
    assert.equal(store.getFormattedText(), '预读 2.6s');

    store.update({
      leadMs: 3200,
      syncOffsetMs: 400,
      measuredAsrMs: 382.4,
      measuredRtf: 0.284,
    });
    assert.equal(
      store.getFormattedText(),
      '预读 3.2s · 微调 +0.4s (提前) · ASR 382ms · RTF 0.28'
    );

    store.update({
      leadMs: 1800,
      syncOffsetMs: -300,
      measuredAsrMs: 120,
      measuredRtf: 0,
    });
    assert.equal(store.getFormattedText(), '预读 1.8s · 微调 -0.3s (延后) · ASR 120ms');
  } finally {
    store.dispose();
  }
});
