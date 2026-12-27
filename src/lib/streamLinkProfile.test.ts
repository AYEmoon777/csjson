import test from 'node:test';
import assert from 'node:assert/strict';
import {
  analyzeStreamLink,
  chooseFastRecoveryPhase,
  formatExpiryStatus,
  inferPlaybackStreamType,
  isStreamLinkKnownExpired,
  mergeSiteStreamLinkProfile,
  mergeSyncedStreamLinkProfiles,
  sanitizeSiteStreamLinkProfile,
} from './streamLinkProfile.ts';
import {
  mergeSiteMemoryRecords,
  parseAndValidateMemoryImport,
  recordStreamLinkProfileInMemory,
} from './siteMemory.ts';
import {
  parseWatchHistoryImportText,
  serializeWatchHistoryExport,
  type WatchHistoryItem,
} from './watchHistory.ts';
import type { SiteMemoryRecord } from '../types/cloudstream.ts';

test('analyzeStreamLink classifies static, header/cookie, and signed expiring URLs accurately', () => {
  const nowMs = Date.parse('2026-12-27T12:00:00.000Z');

  const staticRes = analyzeStreamLink({
    streamUrl: 'https://cdn.example.com/hls/movie-1080p/index.m3u8',
    nowMs,
  });
  assert.equal(staticRes.type, 'static_direct');
  assert.equal(staticRes.strategy, 'direct');
  assert.equal(staticRes.streamHost, 'cdn.example.com');
  assert.deepEqual(staticRes.signatureKeys, []);

  const refererRes = analyzeStreamLink({
    streamUrl: 'https://cdn.example.com/hls/movie/index.m3u8',
    referer: 'https://javideo.net/dass-341-mosaic',
    nowMs,
  });
  assert.equal(refererRes.type, 'header_or_cookie');
  assert.equal(refererRes.strategy, 'direct_with_headers');
  assert.equal(refererRes.requiresReferer, true);
  assert.equal(refererRes.requiresCookie, false);

  const cookieRes = analyzeStreamLink({
    streamUrl: 'https://cdn.example.com/hls/movie/index.m3u8',
    requiresChallenge: true,
    nowMs,
  });
  assert.equal(cookieRes.type, 'header_or_cookie');
  assert.equal(cookieRes.strategy, 'browser_verify');
  assert.equal(cookieRes.requiresCookie, true);

  const futureExpSec = Math.floor((nowMs + 2 * 3600 * 1000) / 1000);
  const signedRes = analyzeStreamLink({
    streamUrl: `https://edge1.demo-cdn.net/stream/index.m3u8?exp=${futureExpSec}&md5=abc123def456`,
    referer: 'https://demo.site/v/1',
    nowMs,
  });
  assert.equal(signedRes.type, 'signed_expiring');
  assert.equal(signedRes.strategy, 'silent_sniff');
  assert.deepEqual(signedRes.signatureKeys, ['exp', 'md5']);
  assert.equal(signedRes.streamHost, 'edge1.demo-cdn.net');
  assert.ok(signedRes.ttlSeconds && signedRes.ttlSeconds > 7100 && signedRes.ttlSeconds <= 7200);
  assert.ok(signedRes.expiresAt);
  // Ensure secret token value never leaks into reason or signatureKeys
  assert.ok(!signedRes.reason.includes('abc123def456'));
  assert.ok(!signedRes.signatureKeys.includes('abc123def456'));
});

test('analyzeStreamLink parses Akamai hdnts path tokens and AWS relative expires', () => {
  const nowMs = Date.parse('2026-12-27T12:00:00.000Z');
  const futureExpSec = Math.floor((nowMs + 3600 * 1000) / 1000);

  const hdnts = analyzeStreamLink({
    streamUrl: `https://ak.example.net/hdnts=exp=${futureExpSec}~hmac=deadbeef/index.m3u8`,
    nowMs,
  });
  assert.equal(hdnts.type, 'signed_expiring');
  assert.ok(hdnts.expiresAt);
  assert.ok(hdnts.signatureKeys.includes('path-token'));

  const s3 = analyzeStreamLink({
    streamUrl:
      'https://s3.example.com/v.mp4?X-Amz-Expires=1800&X-Amz-Signature=0123456789abcdef',
    nowMs,
  });
  assert.equal(s3.type, 'signed_expiring');
  assert.equal(s3.ttlSeconds, 1800);
  assert.ok(s3.signatureKeys.includes('X-Amz-Expires'));
  assert.ok(!s3.reason.includes('0123456789abcdef'));
});

test('isStreamLinkKnownExpired and chooseFastRecoveryPhase drive fast replay decisions', () => {
  const nowMs = Date.parse('2026-12-27T12:00:00.000Z');
  assert.equal(
    isStreamLinkKnownExpired(
      { streamLinkType: 'signed_expiring', streamExpiresAt: '2026-12-27T11:55:00.000Z' },
      nowMs
    ),
    true
  );
  assert.equal(
    isStreamLinkKnownExpired(
      { streamLinkType: 'signed_expiring', streamExpiresAt: '2026-12-27T13:00:00.000Z' },
      nowMs
    ),
    false
  );
  assert.equal(
    formatExpiryStatus('2026-12-27T11:50:00.000Z', nowMs)?.expired,
    true
  );

  // Site memory template requiring cookie skips doomed silent sniff
  assert.equal(
    chooseFastRecoveryPhase({
      itemRequiresChallenge: false,
      siteProfile: {
        primaryType: 'signed_expiring',
        preferredStrategy: 'browser_verify',
        requiresCookie: true,
        observedCount: 3,
        lastUpdatedAt: '2026-12-27T11:00:00.000Z',
      },
      canSilentSniff: true,
      canOpenBrowser: true,
    }),
    'verifying'
  );

  // Non-cookie signed site uses fast silent sniff
  assert.equal(
    chooseFastRecoveryPhase({
      itemRequiresChallenge: false,
      siteProfile: {
        primaryType: 'signed_expiring',
        preferredStrategy: 'silent_sniff',
        observedCount: 2,
        lastUpdatedAt: '2026-12-27T11:00:00.000Z',
      },
      canSilentSniff: true,
      canOpenBrowser: true,
    }),
    'sniffing'
  );
});

test('siteMemory and watchHistory round-trip streamLinkProfile cleanly for GitHub sync without secrets', () => {
  const baseMem: SiteMemoryRecord = {
    id: 'mem_demo_site',
    domain: 'demo.site',
    rootDomain: 'demo.site',
    mainUrl: 'https://demo.site',
    name: 'Demo',
    internalName: 'Demo',
    description: '',
    language: 'zh',
    iconUrl: '',
    cmsType: 'Custom',
    tvTypes: ['Movie'],
    searchUrlTemplate: 'https://demo.site/search?q={query}',
    selectors: {
      listItem: '',
      title: '',
      link: '',
      poster: '',
      posterAttr: '',
      badge: '',
      episodeItem: '',
      playerIframe: '',
    },
    categories: [],
    streamHints: {
      hasM3u8: true,
      hasMp4: false,
      iframeHosts: [],
      playerPattern: '',
    },
    decryptionMethods: [],
    solutionSummary: 'HLS',
    playableCount: 1,
    totalRoutesTested: 1,
    searchVerified: true,
    playbackVerified: true,
    summaryText: 'ok',
    firstMemorizedAt: '2026-12-26T00:00:00.000Z',
    lastVerifiedAt: '2026-12-27T00:00:00.000Z',
    successCount: 1,
  };

  const analysis = analyzeStreamLink({
    streamUrl: 'https://cdn1.demo.site/play/index.m3u8?exp=1798380000&token=SUPER_SECRET_TOKEN',
    referer: 'https://demo.site/v/1',
    nowMs: Date.parse('2026-12-27T12:00:00.000Z'),
  });

  const learned = recordStreamLinkProfileInMemory(
    [baseMem],
    'https://demo.site/v/1',
    analysis,
    '2026-12-27T12:00:00.000Z'
  );
  assert.equal(learned[0].streamLinkProfile?.primaryType, 'signed_expiring');
  assert.deepEqual(learned[0].streamLinkProfile?.signatureKeys, ['exp', 'token']);
  assert.deepEqual(learned[0].streamLinkProfile?.sampleCdnHosts, ['cdn1.demo.site']);

  // Sanitize + import/merge round-trip
  const sanitized = sanitizeSiteStreamLinkProfile(learned[0].streamLinkProfile);
  assert.ok(sanitized);
  const reimported = parseAndValidateMemoryImport(JSON.stringify({ records: learned }));
  assert.equal(reimported.ok, true);
  assert.equal(reimported.records[0].streamLinkProfile?.primaryType, 'signed_expiring');

  const mergedProfile = mergeSyncedStreamLinkProfiles(
    learned[0].streamLinkProfile,
    mergeSiteStreamLinkProfile(
      undefined,
      analyzeStreamLink({
        streamUrl: 'https://cdn2.demo.site/play/index.m3u8',
        requiresChallenge: true,
      }),
      '2026-12-27T13:00:00.000Z'
    )
  );
  assert.equal(mergedProfile?.primaryType, 'signed_expiring');
  assert.equal(mergedProfile?.preferredStrategy, 'browser_verify');
  assert.equal(mergedProfile?.requiresCookie, true);
  assert.deepEqual(mergedProfile?.sampleCdnHosts, ['cdn2.demo.site', 'cdn1.demo.site']);

  const mergedMem = mergeSiteMemoryRecords([baseMem], reimported.records, 'merge');
  assert.equal(mergedMem[0].streamLinkProfile?.primaryType, 'signed_expiring');

  // Watch history export preserves link classification metadata but strips raw streamUrl/tokens
  const histItem: WatchHistoryItem = {
    id: 'h1',
    title: '测试影片',
    siteUrl: 'https://demo.site',
    detailUrl: 'https://demo.site/v/1',
    streamUrl: 'https://cdn1.demo.site/play/index.m3u8?exp=1798380000&token=SUPER_SECRET_TOKEN',
    streamType: 'hls',
    streamLinkType: analysis.type,
    streamLinkReason: analysis.reason,
    streamExpiresAt: analysis.expiresAt,
    streamHost: analysis.streamHost,
    currentTimeSeconds: 120,
    durationSeconds: 3600,
    progressRatio: 120 / 3600,
    completed: false,
    watchCount: 1,
    firstWatchedAt: '2026-12-27T12:00:00.000Z',
    lastWatchedAt: '2026-12-27T12:05:00.000Z',
  };
  const exportedText = serializeWatchHistoryExport([histItem]);
  assert.ok(!exportedText.includes('SUPER_SECRET_TOKEN'));
  assert.ok(!exportedText.includes('streamUrl'));
  const parsedHist = parseWatchHistoryImportText(exportedText);
  assert.equal(parsedHist.ok, true);
  if (parsedHist.ok) {
    assert.equal(parsedHist.items[0].streamLinkType, 'signed_expiring');
    assert.equal(parsedHist.items[0].streamHost, 'cdn1.demo.site');
    assert.equal(parsedHist.items[0].streamExpiresAt, analysis.expiresAt);
  }
});

test('inferPlaybackStreamType detects direct binary downloads and overrides stale HLS labels', () => {
  assert.equal(
    inferPlaybackStreamType(
      'https://dl-z01a-0050.mypikpak.com/download/?fid=HrV1IkrM6ECGGvjIx&expire=1798464000&sign=AE4B843AFEF3373D1EAD7A2138CFD9E1',
      'hls'
    ),
    'mp4'
  );
  assert.equal(
    inferPlaybackStreamType('https://cdn.example.com/file/abc123?token=xyz', undefined),
    'mp4'
  );
  assert.equal(
    inferPlaybackStreamType('https://cdn.example.com/media/movie.webm?s=1', 'hls'),
    'mp4'
  );
  assert.equal(
    inferPlaybackStreamType('https://cdn.example.com/hls/master.m3u8?download=1', 'mp4'),
    'hls'
  );
  assert.equal(
    inferPlaybackStreamType('https://cdn.example.com/live/manifest.mpd', 'hls'),
    'dash'
  );
  assert.equal(
    inferPlaybackStreamType('https://cdn.example.com/stream/index.m3u8', undefined),
    'hls'
  );
});
