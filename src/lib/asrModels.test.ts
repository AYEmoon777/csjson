import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import test from 'node:test';
import {
  ASR_LANGUAGE_OPTIONS,
  ASR_SYNC_STRATEGY_OPTIONS,
  ASR_VAD_OPTIONS,
  LOCAL_ASR_MODEL_CATALOG,
  OPENASR_QUANT_OPTIONS,
  clampStreamingChunkMs,
  clampStreamingOverlapMs,
  clampSyncOffsetMs,
  computeSyncProfilePreview,
  formatSyncOffsetLabel,
  normalizeAsrLanguage,
  normalizeLocalModel,
  normalizeOpenAsrQuant,
  normalizeSyncStrategy,
  normalizeVadMode,
  stitchStreamingOverlap,
} from './asrModels';

test('LOCAL_ASR_MODEL_CATALOG exposes all 5 offline ASR models and valid option tables', () => {
  const ids = LOCAL_ASR_MODEL_CATALOG.map((m) => m.id);
  assert.deepEqual(ids, [
    'sensevoice',
    'sensevoice_anime_ja',
    'streaming_sensevoice',
    'openasr',
    'tinyasr',
  ]);
  assert.equal(ASR_LANGUAGE_OPTIONS.length, 6);
  assert.equal(ASR_VAD_OPTIONS.length, 3);
  assert.equal(ASR_SYNC_STRATEGY_OPTIONS.length, 4);
  assert.deepEqual(
    OPENASR_QUANT_OPTIONS.map((q) => q.id),
    ['q4_k', 'q8_0', 'fp16']
  );
});

test('normalizers and clamps sanitize invalid inputs cleanly', () => {
  assert.equal(normalizeLocalModel('sensevoice_anime_ja'), 'sensevoice_anime_ja');
  assert.equal(normalizeLocalModel('streaming_sensevoice'), 'streaming_sensevoice');
  assert.equal(normalizeLocalModel('openasr'), 'openasr');
  assert.equal(normalizeLocalModel('tinyasr'), 'tinyasr');
  assert.equal(normalizeLocalModel('sensevoice_cpp'), 'sensevoice');
  assert.equal(normalizeLocalModel(undefined), 'sensevoice');

  assert.equal(normalizeOpenAsrQuant('q8_0'), 'q8_0');
  assert.equal(normalizeOpenAsrQuant('fp16'), 'fp16');
  assert.equal(normalizeOpenAsrQuant('bogus'), 'q4_k');

  assert.equal(normalizeAsrLanguage('yue'), 'yue');
  assert.equal(normalizeAsrLanguage('auto'), 'auto');
  assert.equal(normalizeAsrLanguage('fr'), 'ja');

  assert.equal(normalizeVadMode('anime_bgm'), 'anime_bgm');
  assert.equal(normalizeVadMode('sensitive'), 'sensitive');
  assert.equal(normalizeVadMode('unknown'), 'standard');

  assert.equal(normalizeSyncStrategy('low_latency'), 'low_latency');
  assert.equal(normalizeSyncStrategy('high_accuracy'), 'high_accuracy');
  assert.equal(normalizeSyncStrategy('other'), 'auto');

  assert.equal(clampSyncOffsetMs(-5000), -2000);
  assert.equal(clampSyncOffsetMs(3500), 2000);
  assert.equal(clampSyncOffsetMs(150.4), 150);
  assert.equal(clampSyncOffsetMs(Number.NaN), 0);

  assert.equal(clampStreamingChunkMs(500), 600);
  assert.equal(clampStreamingChunkMs(900), 900);
  assert.equal(clampStreamingChunkMs(1400), 1200);

  assert.equal(clampStreamingOverlapMs(200), 240);
  assert.equal(clampStreamingOverlapMs(320), 320);
  assert.equal(clampStreamingOverlapMs(500), 400);

  assert.equal(formatSyncOffsetLabel(0), '0.0s (默认)');
  assert.equal(formatSyncOffsetLabel(400), '+0.4s (提前)');
  assert.equal(formatSyncOffsetLabel(-600), '-0.6s (延后)');
});

test('computeSyncProfilePreview scales look-ahead lead monotonically by model & precision', () => {
  const streamingInt8 = computeSyncProfilePreview({
    model: 'streaming_sensevoice',
    svPrecision: 'int8',
    tinyDecodeMode: 'accurate',
    openAsrQuant: 'q4_k',
    syncStrategy: 'auto',
    streamingChunkMs: 900,
  });
  const tinyFast = computeSyncProfilePreview({
    model: 'tinyasr',
    svPrecision: 'int8',
    tinyDecodeMode: 'fast',
    openAsrQuant: 'q4_k',
    syncStrategy: 'auto',
  });
  const openAsrQ4 = computeSyncProfilePreview({
    model: 'openasr',
    svPrecision: 'int8',
    tinyDecodeMode: 'accurate',
    openAsrQuant: 'q4_k',
    syncStrategy: 'auto',
  });
  const svInt8 = computeSyncProfilePreview({
    model: 'sensevoice',
    svPrecision: 'int8',
    tinyDecodeMode: 'accurate',
    openAsrQuant: 'q4_k',
    syncStrategy: 'auto',
  });
  const openAsrFp16 = computeSyncProfilePreview({
    model: 'openasr',
    svPrecision: 'int8',
    tinyDecodeMode: 'accurate',
    openAsrQuant: 'fp16',
    syncStrategy: 'auto',
  });
  const svFp32 = computeSyncProfilePreview({
    model: 'sensevoice',
    svPrecision: 'fp32',
    tinyDecodeMode: 'accurate',
    openAsrQuant: 'q4_k',
    syncStrategy: 'auto',
  });

  assert.equal(streamingInt8.streamingWindow, true);
  assert.equal(svInt8.streamingWindow, false);
  assert.ok(streamingInt8.baseLeadMs < tinyFast.baseLeadMs);
  assert.ok(tinyFast.baseLeadMs < openAsrQ4.baseLeadMs);
  assert.ok(openAsrQ4.baseLeadMs < svInt8.baseLeadMs);
  assert.ok(svInt8.baseLeadMs < openAsrFp16.baseLeadMs);
  assert.ok(openAsrFp16.baseLeadMs < svFp32.baseLeadMs);

  const lowLat = computeSyncProfilePreview({
    model: 'sensevoice_anime_ja',
    svPrecision: 'int8',
    tinyDecodeMode: 'accurate',
    openAsrQuant: 'q4_k',
    syncStrategy: 'low_latency',
  });
  const highAcc = computeSyncProfilePreview({
    model: 'sensevoice_anime_ja',
    svPrecision: 'int8',
    tinyDecodeMode: 'accurate',
    openAsrQuant: 'q4_k',
    syncStrategy: 'high_accuracy',
  });
  assert.ok(lowLat.baseLeadMs < highAcc.baseLeadMs);
  assert.ok(lowLat.softSplitMs < highAcc.softSplitMs);

  const rtfBoosted = computeSyncProfilePreview({
    model: 'sensevoice',
    svPrecision: 'int8',
    tinyDecodeMode: 'accurate',
    openAsrQuant: 'q4_k',
    syncStrategy: 'auto',
    measuredRtf: 0.85,
  });
  assert.ok(rtfBoosted.baseLeadMs > svInt8.baseLeadMs);
  assert.ok(rtfBoosted.safetyMarginMs > svInt8.safetyMarginMs);
});

test('stitchStreamingOverlap trims duplicated sliding-window overlap cleanly', () => {
  assert.equal(stitchStreamingOverlap('', 'こんにちは'), 'こんにちは');
  assert.equal(stitchStreamingOverlap('こんにちは', 'こんにちは'), '');
  assert.equal(stitchStreamingOverlap('こんにちは', 'こんにちは世界'), '世界');
  assert.equal(stitchStreamingOverlap('おはようございます', 'ございます今日も'), '今日も');
  assert.equal(stitchStreamingOverlap('ありがとう', 'また明日ね'), 'また明日ね');
});

function countBracesOutsideStrings(source: string): { open: number; close: number } {
  let open = 0;
  let close = 0;
  let inSingle = false;
  let inDouble = false;
  let inLineComment = false;
  let inBlockComment = false;
  for (let i = 0; i < source.length; i++) {
    const ch = source[i];
    const next = source[i + 1] ?? '';
    if (inLineComment) {
      if (ch === '\n') inLineComment = false;
      continue;
    }
    if (inBlockComment) {
      if (ch === '*' && next === '/') {
        inBlockComment = false;
        i++;
      }
      continue;
    }
    if (inSingle) {
      if (ch === '\\') {
        i++;
        continue;
      }
      if (ch === "'") inSingle = false;
      continue;
    }
    if (inDouble) {
      if (ch === '\\') {
        i++;
        continue;
      }
      if (ch === '"') inDouble = false;
      continue;
    }
    if (ch === '/' && next === '/') {
      inLineComment = true;
      i++;
      continue;
    }
    if (ch === '/' && next === '*') {
      inBlockComment = true;
      i++;
      continue;
    }
    if (ch === "'") {
      inSingle = true;
      continue;
    }
    if (ch === '"') {
      inDouble = true;
      continue;
    }
    if (ch === '{') open++;
    if (ch === '}') close++;
  }
  return { open, close };
}

test('Android JNI, Java recognizers, and CI workflows are structurally consistent', () => {
  const root = process.cwd();
  const openAsrC = fs.readFileSync(
    path.join(root, 'android-assets/native/openasr-jni/openasr_jni.c'),
    'utf8'
  );
  const exportsMap = fs.readFileSync(
    path.join(root, 'android-assets/native/openasr-jni/exports.map'),
    'utf8'
  );
  const openAsrJava = fs.readFileSync(
    path.join(root, 'android-assets/java/com/streamforge/cloudstream/OpenAsrLocalRecognizer.java'),
    'utf8'
  );

  // Verify every `private static native` method in OpenAsrLocalRecognizer.java has a matching C JNI symbol
  const nativeMethodMatches = [...openAsrJava.matchAll(/private\s+static\s+native\s+\S+\s+(\w+)\s*\(/g)];
  assert.ok(nativeMethodMatches.length >= 4, 'Expected at least 4 native methods in OpenAsrLocalRecognizer.java');
  for (const m of nativeMethodMatches) {
    const methodName = m[1];
    const jniSymbol = `Java_com_streamforge_cloudstream_OpenAsrLocalRecognizer_${methodName}`;
    assert.ok(openAsrC.includes(jniSymbol), `Missing JNI symbol ${jniSymbol} in openasr_jni.c`);
  }

  // exports.map must expose OpenAsrLocalRecognizer JNI symbols and must not export JNI_OnLoad
  assert.ok(exportsMap.includes('Java_com_streamforge_cloudstream_OpenAsrLocalRecognizer_*;'));
  assert.ok(!exportsMap.includes('JNI_OnLoad'));

  // Balanced braces across all modified Java, Kotlin & C source files
  const filesToCheck = [
    'android-assets/native/openasr-jni/openasr_jni.c',
    'android-assets/java/com/streamforge/cloudstream/ModelDownloadHelper.java',
    'android-assets/java/com/streamforge/cloudstream/OpenAsrLocalRecognizer.java',
    'android-assets/java/com/streamforge/cloudstream/SherpaLocalRecognizer.java',
    'android-assets/java/com/streamforge/cloudstream/LiveSubtitleEngine.java',
    'android-assets/java/com/streamforge/cloudstream/FloatingPipService.java',
    'android-assets/java/com/streamforge/cloudstream/NativeBrowserPlugin.java',
    'android-assets/kotlin/com/streamforge/cloudstream/StreamForgeM3Theme.kt',
    'android-assets/kotlin/com/streamforge/cloudstream/NativeAsrControlActivity.kt',
    'android-assets/kotlin/com/streamforge/cloudstream/NativeComposePlayerActivity.kt',
  ];
  for (const relPath of filesToCheck) {
    const content = fs.readFileSync(path.join(root, relPath), 'utf8');
    const { open, close } = countBracesOutsideStrings(content);
    assert.equal(open, close, `Unbalanced braces in ${relPath}: open=${open}, close=${close}`);
  }

  // Verify cross-class static symbol & constant references across all Android Java & Kotlin files
  const javaDir = path.join(root, 'android-assets/java/com/streamforge/cloudstream');
  const kotlinDir = path.join(root, 'android-assets/kotlin/com/streamforge/cloudstream');
  const javaFiles = fs.readdirSync(javaDir).filter((f) => f.endsWith('.java'));
  const kotlinFiles = fs.existsSync(kotlinDir)
    ? fs.readdirSync(kotlinDir).filter((f) => f.endsWith('.kt'))
    : [];
  const classDefs: Record<string, { ext: string; src: string; syms: Set<string> }> = {};
  for (const f of javaFiles) {
    const src = fs.readFileSync(path.join(javaDir, f), 'utf8');
    const cls = f.replace(/\.java$/, '');
    const syms = new Set<string>();
    for (const m of src.matchAll(
      /\b(?:public|protected|private)?\s*(?:static\s+)?(?:final\s+)?(?:synchronized\s+)?[\w<>\[\], ?]+\s+(\w+)\s*(?:\(|=|;)/g
    )) {
      syms.add(m[1]);
    }
    for (const m of src.matchAll(/\b(?:class|interface|enum)\s+(\w+)/g)) {
      syms.add(m[1]);
    }
    classDefs[cls] = { ext: 'java', src, syms };
  }
  for (const f of kotlinFiles) {
    const src = fs.readFileSync(path.join(kotlinDir, f), 'utf8');
    const cls = f.replace(/\.kt$/, '');
    const syms = new Set<string>();
    for (const m of src.matchAll(/\b(?:const\s+)?(?:val|var|fun)\s+(\w+)/g)) {
      syms.add(m[1]);
    }
    for (const m of src.matchAll(/\b(?:class|object|interface)\s+(\w+)/g)) {
      syms.add(m[1]);
    }
    classDefs[cls] = { ext: 'kt', src, syms };
  }
  const missingSymbols: string[] = [];
  for (const [cls, { ext, src }] of Object.entries(classDefs)) {
    const declaredCaps = new Set<string>();
    for (const m of src.matchAll(/\b([A-Z][A-Z0-9_]{3,})\s*=/g)) {
      declaredCaps.add(m[1]);
    }
    src.split('\n').forEach((line, idx) => {
      const clean = line.replace(/\/\/.*$/, '').replace(/"(?:\\.|[^"\\])*"/g, '""');
      for (const target of Object.keys(classDefs)) {
        const re = new RegExp(`\\b${target}\\.(\\w+)`, 'g');
        let m: RegExpExecArray | null;
        while ((m = re.exec(clean)) !== null) {
          const sym = m[1];
          if (sym === 'class' || sym === 'this' || sym === 'Companion') continue;
          if (!classDefs[target].syms.has(sym)) {
            missingSymbols.push(`${cls}.${ext}:${idx + 1}: missing ${target}.${sym}`);
          }
        }
      }
      if (ext === 'java') {
        const noQualified = clean.replace(/\b[A-Z]\w+\.[A-Z][A-Z0-9_]+/g, '');
        for (const m of noQualified.matchAll(
          /\b(LOCAL_MODEL_[A-Z0-9_]+|SYNC_STRATEGY_[A-Z0-9_]+|VAD_MODE_[A-Z0-9_]+|ENGINE_[A-Z0-9_]+|PREF_[A-Z0-9_]+|CLOUD_PROVIDER_[A-Z0-9_]+|QUANT_[A-Z0-9_]+|VARIANT_[A-Z0-9_]+|PRECISION_[A-Z0-9_]+)\b/g
        )) {
          if (!declaredCaps.has(m[1])) {
            missingSymbols.push(`${cls}.java:${idx + 1}: undeclared constant ${m[1]}`);
          }
        }
      }
    });
  }
  assert.deepEqual(
    missingSymbols,
    [],
    `Found unresolved Java/Kotlin symbols:\n${missingSymbols.join('\n')}`
  );

  // Verify CI workflows contain OpenASR JNI, Kotlin + Jetpack Compose Material 3 BOM, and Anime-JA ONNX export
  const buildApkYml = fs.readFileSync(path.join(root, '.github/workflows/build-apk.yml'), 'utf8');
  assert.ok(buildApkYml.includes('libopenasr_jni.so'));
  assert.ok(buildApkYml.includes('openasr-jni'));
  assert.ok(buildApkYml.includes('cargo-android.sh'));
  assert.ok(buildApkYml.includes('ANDROID_PLATFORM="android-24"'));
  assert.ok(buildApkYml.includes('LIBOPUS_ANDROID_PLATFORM="24"'));
  assert.ok(buildApkYml.includes('libopenasr_ffi.so'));
  assert.ok(buildApkYml.includes('libc++_shared.so'));
  assert.ok(buildApkYml.includes('lib/arm64-v8a/libopenasr_jni.so'));
  assert.ok(!buildApkYml.includes('-x c android-assets/native/openasr-jni/openasr_jni.c'));
  assert.ok(buildApkYml.includes('kotlin-gradle-plugin:1.9.22'));
  assert.ok(buildApkYml.includes('kotlin-android'));
  assert.ok(buildApkYml.includes('kotlinCompilerExtensionVersion'));
  assert.ok(buildApkYml.includes('androidx.compose:compose-bom:2024.06.00'));
  assert.ok(buildApkYml.includes('androidx.compose.material3:material3'));
  assert.ok(buildApkYml.includes('.NativeAsrControlActivity'));
  assert.ok(buildApkYml.includes('.NativeComposePlayerActivity'));
  assert.ok(buildApkYml.includes('supportsPictureInPicture'));
  assert.ok(openAsrJava.includes('getLibraryLoadError'));

  // Validate inline node -e '...' Gradle/Manifest patch script parses cleanly as JS without unescaped single quotes
  const nodeScriptMatch = buildApkYml.match(/node -e '([\s\S]*?)'\n\s*chmod \+x android\/gradlew/);
  assert.ok(nodeScriptMatch, 'Expected inline node -e Gradle/Manifest patch script in build-apk.yml');
  assert.doesNotThrow(() => new Function(nodeScriptMatch[1]), 'Inline Gradle patch JS failed syntax check');

  const exportModelsYml = fs.readFileSync(
    path.join(root, '.github/workflows/export-sensevoice-models.yml'),
    'utf8'
  );
  assert.ok(exportModelsYml.includes('masterofaudio2077/sensevoice-small-anime-ja'));
  assert.ok(exportModelsYml.includes('models-sensevoice-anime-ja'));
  assert.ok(exportModelsYml.includes('FunAudioLLM/SenseVoice'));
});
