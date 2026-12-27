import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import test from 'node:test';
import {
  buildWebViewDecodeErrorMessage,
  formatContainerDisplayLabel,
  formatHumanFileSize,
  isWebViewUnsupportedContainer,
  parseContentRangeTotalBytes,
  parseDetectedContainerHeader,
  shouldProactivelySniffStreamContainer,
  sniffContainerFromBytes,
} from './streamContainer';

test('sniffContainerFromBytes detects MPEG-TS (188B sync 0x47), M2TS, MP4, MKV, WebM, FLV, AVI, HLS', () => {
  // Raw MPEG-TS (like PikPak category=transcoded HEVC/AAC streams)
  const tsBytes = new Uint8Array(376);
  tsBytes[0] = 0x47;
  tsBytes[1] = 0x40;
  tsBytes[188] = 0x47;
  tsBytes[189] = 0x40;
  assert.equal(sniffContainerFromBytes(tsBytes), 'mpegts');

  // BDAV M2TS (192-byte packets with 4-byte timestamp prefix)
  const m2tsBytes = new Uint8Array(200);
  m2tsBytes[4] = 0x47;
  m2tsBytes[196] = 0x47;
  assert.equal(sniffContainerFromBytes(m2tsBytes), 'mpegts');

  // MP4 ftyp box
  const mp4Bytes = new Uint8Array([0x00, 0x00, 0x00, 0x20, 0x66, 0x74, 0x79, 0x70, 0x69, 0x73, 0x6f, 0x6d]);
  assert.equal(sniffContainerFromBytes(mp4Bytes), 'mp4');

  // Matroska (MKV) EBML header
  const mkvHeader = '\x1a\x45\xdf\xa3\x9f\x42\x82\x88matroska';
  const mkvBytes = Uint8Array.from(mkvHeader, (ch) => ch.charCodeAt(0));
  assert.equal(sniffContainerFromBytes(mkvBytes), 'mkv');

  // WebM EBML header
  const webmHeader = '\x1a\x45\xdf\xa3\x9f\x42\x82\x84webm';
  const webmBytes = Uint8Array.from(webmHeader, (ch) => ch.charCodeAt(0));
  assert.equal(sniffContainerFromBytes(webmBytes), 'webm');

  // FLV header
  const flvBytes = new Uint8Array([0x46, 0x4c, 0x56, 0x01, 0x05]);
  assert.equal(sniffContainerFromBytes(flvBytes), 'flv');

  // AVI header
  const aviBytes = Uint8Array.from('RIFF\x00\x00\x00\x00AVI ', (ch) => ch.charCodeAt(0));
  assert.equal(sniffContainerFromBytes(aviBytes), 'avi');

  // HLS manifest with UTF-8 BOM
  const hlsBytes = new Uint8Array([0xef, 0xbb, 0xbf, ...Array.from('#EXTM3U\n', (c) => c.charCodeAt(0))]);
  assert.equal(sniffContainerFromBytes(hlsBytes), 'hls');

  // Random mid-file single 0x47 byte MUST NOT false-positive as MPEG-TS
  const randomBytes = new Uint8Array(256);
  randomBytes[0] = 0x47;
  randomBytes[188] = 0x12;
  assert.equal(sniffContainerFromBytes(randomBytes), 'unknown');
});

test('parseDetectedContainerHeader and WebView compatibility classification', () => {
  assert.equal(parseDetectedContainerHeader('mpegts', 'application/octet-stream'), 'mpegts');
  assert.equal(parseDetectedContainerHeader(null, 'video/mp2t'), 'mpegts');
  assert.equal(parseDetectedContainerHeader(null, 'video/x-matroska'), 'mkv');
  assert.equal(parseDetectedContainerHeader(null, 'video/mp4; codecs="avc1"'), 'mp4');
  assert.equal(parseDetectedContainerHeader(null, 'application/octet-stream'), 'unknown');

  assert.equal(isWebViewUnsupportedContainer('mpegts'), true);
  assert.equal(isWebViewUnsupportedContainer('mkv'), true);
  assert.equal(isWebViewUnsupportedContainer('flv'), true);
  assert.equal(isWebViewUnsupportedContainer('avi'), true);
  assert.equal(isWebViewUnsupportedContainer('mp4'), false);
  assert.equal(isWebViewUnsupportedContainer('webm'), false);
  assert.equal(isWebViewUnsupportedContainer('unknown'), false);
});

test('shouldProactivelySniffStreamContainer matches PikPak category=transcoded and direct cloud downloads', () => {
  const pikpakTranscoded =
    'https://dl-a10b-0862.mypikpak.com/download/?fid=abc&f=7662344200&category=transcoded&sign=51A5';
  const pikpakOriginal =
    'https://dl-a10b-1557.mypikpak.com/download/?fid=xyz&f=7443071740&category=original&sign=703F';
  assert.equal(shouldProactivelySniffStreamContainer(pikpakTranscoded), true);
  assert.equal(shouldProactivelySniffStreamContainer(pikpakOriginal), true);
  assert.equal(shouldProactivelySniffStreamContainer('https://cdn.example.com/video.mkv'), true);
  assert.equal(shouldProactivelySniffStreamContainer('https://cdn.example.com/movie.mp4'), false);
});

test('formatting helpers produce clean Chinese messages and human-readable file sizes', () => {
  assert.equal(parseContentRangeTotalBytes('bytes 0-511/7662344200'), 7662344200);
  assert.equal(formatHumanFileSize(7662344200), '7.14 GB');
  assert.equal(formatHumanFileSize(659 * 1024 * 1024), '659 MB');
  assert.equal(formatContainerDisplayLabel('mpegts'), 'MPEG-TS');

  const msgWithExo = buildWebViewDecodeErrorMessage(4, 'mpegts', true);
  assert.match(msgWithExo, /MPEG-TS/);
  assert.match(msgWithExo, /ExoPlayer/);
});

test('Android Java media proxies & ExoPlayer include MPEG-TS magic sniffing, CBR seeking, and docked alpha scrim', () => {
  const localProxySrc = fs.readFileSync(
    path.resolve(process.cwd(), 'android-assets/java/com/streamforge/cloudstream/LocalMediaProxy.java'),
    'utf8'
  );
  assert.match(localProxySrc, /X-SF-Detected-Container/);
  assert.match(localProxySrc, /sniffMediaContainer/);
  assert.match(localProxySrc, /\(buf\[0\] & 0xFF\) == 0x47 && \(buf\[188\] & 0xFF\) == 0x47/);
  assert.match(localProxySrc, /video\/mp2t/);

  const pipServiceSrc = fs.readFileSync(
    path.resolve(process.cwd(), 'android-assets/java/com/streamforge/cloudstream/FloatingPipService.java'),
    'utf8'
  );
  assert.match(pipServiceSrc, /import androidx\.media3\.extractor\.DefaultExtractorsFactory;/);
  assert.match(pipServiceSrc, /buildProgressiveExtractorsFactory/);
  assert.match(pipServiceSrc, /setConstantBitrateSeekingEnabled\(true\)/);
  assert.match(pipServiceSrc, /setTsExtractorTimestampSearchBytes/);
  assert.match(pipServiceSrc, /"stream\.media"/);
  assert.match(pipServiceSrc, /proxyDetectedMimeByUrl/);
  assert.match(pipServiceSrc, /updateDockedBoundsStatic[\s\S]*final float alpha/);
  assert.match(pipServiceSrc, /class PtsSeekableTsExtractor implements Extractor/);
  assert.match(pipServiceSrc, /class PiecewisePtsSeekMap implements SeekMap/);
  assert.match(pipServiceSrc, /wrapTsExtractorsWithPtsSeek/);
  assert.match(pipServiceSrc, /scanBufferForPesPts/);
  assert.match(pipServiceSrc, /buildOrGetPtsSeekMap/);
  assert.match(pipServiceSrc, /seekGuardTargetMs/);
  assert.match(pipServiceSrc, /public static boolean isBuffering\(\)/);
  assert.match(pipServiceSrc, /import android\.net\.Uri;/);
  assert.match(pipServiceSrc, /import androidx\.media3\.extractor\.ts\.TsExtractor;/);

  const pluginSrc = fs.readFileSync(
    path.resolve(process.cwd(), 'android-assets/java/com/streamforge/cloudstream/NativeBrowserPlugin.java'),
    'utf8'
  );
  assert.match(pluginSrc, /ret\.put\("buffering", FloatingPipService\.isBuffering\(\)\)/);
});

test('MPEG-TS 33-bit PES PTS decoding and 188-byte piecewise seek interpolation match PikPak 7.66GB stream math', () => {
  const PTS_MODULO = 1n << 33n;
  const PTS_MASK = PTS_MODULO - 1n;
  const PTS_HALF = 1n << 32n;

  const encodePts5Bytes = (pts90k: bigint, flags: number): number[] => {
    const p = pts90k & PTS_MASK;
    return [
      ((flags & 0x0f) << 4) | Number((p >> 29n) & 0x0en) | 0x01,
      Number((p >> 22n) & 0xffn),
      Number((p >> 14n) & 0xfen) | 0x01,
      Number((p >> 7n) & 0xffn),
      Number((p << 1n) & 0xfen) | 0x01,
    ];
  };

  const decodePts5Bytes = (b: number[]): bigint =>
    ((BigInt(b[0] & 0x0e) << 29n) |
      (BigInt(b[1]) << 22n) |
      (BigInt(b[2] & 0xfe) << 14n) |
      (BigInt(b[3]) << 7n) |
      (BigInt(b[4] & 0xfe) >> 1n));

  // Verify roundtrip on head (1.467s), mid (4372.967s), tail (8473.833s), and near 33-bit rollover
  for (const pts of [132_030n, 393_567_030n, 762_644_970n, PTS_MODULO - 90_000n]) {
    const enc = encodePts5Bytes(pts, 0x03);
    assert.equal(decodePts5Bytes(enc), pts);
  }

  // Verify wrap-around forward delta (rollover across 2^33 boundary = 200 seconds)
  const startWrap = PTS_MODULO - 90_000n * 100n;
  const endWrap = 90_000n * 100n;
  const deltaWrap = (endWrap - startWrap) & PTS_MASK;
  assert.equal(deltaWrap < PTS_HALF, true);
  assert.equal(deltaWrap, 90_000n * 200n);

  // Verify piecewise-linear 188-byte aligned seek on real PikPak 7,662,344,200B anchors
  const totalLen = 7_662_344_200;
  const maxAligned = Math.floor((totalLen - 188 * 64) / 188) * 188;
  const timesUs = [0, 4_371_500_000, 8_472_388_000];
  const bytePositions = [0, Math.floor(totalLen / 2 / 188) * 188, maxAligned];

  const getSeekBytePos = (targetUs: number): number => {
    const clamped = Math.max(0, Math.min(timesUs[timesUs.length - 1], targetUs));
    let seg = 0;
    for (let i = 0; i < timesUs.length - 1; i++) {
      if (clamped >= timesUs[i] && clamped <= timesUs[i + 1]) {
        seg = i;
        break;
      }
    }
    const frac = (clamped - timesUs[seg]) / (timesUs[seg + 1] - timesUs[seg]);
    const raw = bytePositions[seg] + Math.round(frac * (bytePositions[seg + 1] - bytePositions[seg]));
    return Math.floor(Math.max(0, Math.min(maxAligned, raw)) / 188) * 188;
  };

  const posMid = getSeekBytePos(4_371_500_000);
  assert.equal(posMid % 188, 0);
  assert.equal(posMid, bytePositions[1]);

  const pos10min = getSeekBytePos(600_000_000);
  assert.equal(pos10min % 188, 0);
  assert.ok(pos10min > 400_000_000 && pos10min < 650_000_000);

  const pos2h = getSeekBytePos(7_200_000_000);
  assert.equal(pos2h % 188, 0);
  assert.ok(pos2h > 6_000_000_000 && pos2h < maxAligned);
});

