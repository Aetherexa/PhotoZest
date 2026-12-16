# Android performance and reliability pass

This pass targets the Android experience currently under device evaluation on the People feature branch. The independent Android, iOS and Web release profiles remain intact. No LLM, NLP service or persistent biometric index is introduced.

## Runtime architecture

- Imports run on a background worker, including scene analysis, quality metrics, manual metadata lookup, duplicate matching and search-document creation. One native inference pipeline and a bounded number of small thumbnail decodes are active at a time.
- Automatic People grouping borrows the orientation-corrected 2560-pixel-bounded decode used by the sorting pipeline. Classification and OCR still use the existing 1200/2100-pixel analysis budgets. The YuNet full-image and tile passes, SFace weights, dim-crop enhancement, matching thresholds and co-occurrence constraints are unchanged. Devices marked low-RAM, or with an app heap class below 192 MiB, retain separate model passes to limit simultaneous model residency.
- Native detector/alignment bitmaps and tensor storage are reused for sequential inference. A failed People session releases its models and leaves ordinary sorting usable; the user can retry People after import.
- ML Kit clients are lazy; cancellation waits for a native read to finish before recycling its input. Resource ownership crosses asynchronous provider reads safely. Imports retain completed photos on cancellation.
- Image thumbnails use a byte-budgeted LRU cache, coalesced same-URI loading and a two-decode concurrency limit. Imports invalidate stale entries and warm up to 18 initial thumbnails from existing scan images. Stable photo keys and revision-scoped effects reset thumbnails and scroll position for new imports.
- Direct SAF child metadata projection replaces repeated per-child DocumentFile property reads on compatible providers, with an ID-only query fallback. Folder and gallery limits are visible; failed metadata queries for picked gallery images no longer drop otherwise-readable images. Original-folder linking requires a complete scan and exact SHA-256 byte matches; no copy/delete fallback is introduced.
- Five disjoint dHash bands narrow duplicate candidates. At most four differing bits guarantees a shared band, and original category, aspect ratio, Hamming-distance and receipt rules are reapplied. The earliest prior match is preserved.
- The first and last result are published immediately. Intermediate updates publish after up to eight photos or 400 ms. Tags, sorted month groups and selections are memoized; typed `PhotoQuery` and `PhotoSearchDocument` separate literal search and structured filters from Compose.
- People ZIP exports stream original bytes without attempting to recompress already-compressed JPEG/PNG/HEIC/WebP/AVIF images. BMP and other files retain fast DEFLATE. ZIP cancellation and incomplete-output cleanup remain active.
- Status and cancel controls are visible during folder and gallery scans, including empty or partially failed imports. Move progress is based on the actual selected move set, and a provider-confirmed move is reported only once.

## Verification and measurements

The Android unit suite covers duplicate-index parity on 5,000 mixed/generated signatures, hash-band edge cases, receipt isolation, scan cadence and low-memory policy, thumbnail load coalescing and cancellation, native-input/resource lifetime, typed filters, existing face grouping/geometry, and unchanged original ZIP entry bytes.

Host-side comparisons (JDK 17; synthetic data; not phone latency measurements):

| Check | Previous path | Revised path |
| --- | --- | --- |
| Primary original decodes for 31 successful photos with automatic People enabled on a qualifying device | 62 | 31 |
| Publication events in simulated fast import of 900 photos | 900 | 114 |
| Duplicate matching, 900 synthetic items, 51-run median after warm-up | 0.367 ms | 0.285 ms |
| ZIP compression only, 20 synthetic 1920×1440 JPEGs (16.9 MB), five-run median | 437.6 ms | 6.4 ms |
| ZIP archive size in that compression benchmark | 16.6 MB | 16.9 MB |

The first two rows are structural operation counts. The last two timing rows are narrow host microbenchmarks, not claimed app-wide speedups. JPEG archive size increased by about 2.1% for the synthetic ZIP workload; original image bytes are unchanged.

The Kotlin face matcher still links all 48 labeled wide-shot face fixture entries to their corresponding reference portraits, with zero cross-identity reference associations. This checks grouping on existing embeddings; it is not a fresh real-device face-quality benchmark.

Run the reproducible core and ZIP microbenchmarks from the repository root using Kotlin 2.0.21 and JDK 17:

```sh
core=android/app/src/main/java/com/aetherexa/photoflow/core
kotlinc "$core/Classification.kt" "$core/PaymentInsights.kt" \
  "$core/DuplicateIndex.kt" "$core/ScanCadence.kt" \
  scripts/benchmarks/AndroidCoreBenchmark.kt \
  -include-runtime -d /tmp/photozest-core-benchmark.jar
java -jar /tmp/photozest-core-benchmark.jar
java scripts/benchmarks/ZipCompressionCheck.java
```

## Build and device acceptance

At the performance baseline (commit 3905cf7), build the optional side-by-side preview as below. The current gallery-first preview is documented in [ANDROID_GALLERY.md](ANDROID_GALLERY.md) and has its own package identity.

```sh
python3 scripts/feature_flags.py --platform android --profile preview
cd android
gradle -PperformancePreview=true :app:testDebugUnitTest :app:assembleDebug
```

Install the ARM64 APK as **PhotoZest Performance Preview** (`com.aetherexa.photozest.perfpreview`). It has isolated app data. The older preview and the production application retain their identities.

On an actual device, compare the same 31-photo group/trek album in both previews. Verify full import and People completion, name editing, All/Any combined selections, original share/ZIP contents, cancel/retry, EXIF orientation, folder providers including read-only and nested folders, and memory/thermal behavior on larger albums. Also verify that production builds exclude the gated People models. Device latency and memory improvements require those measurements; local unit tests and host benchmarks cannot establish them.

The existing limits are 100 gallery selections or 900 folder photos, and People names/groups remain import-session scoped. A durable cross-import catalog is a separate privacy-sensitive feature. The typed local retrieval boundary is ready for future NLP parsing while feature promotion still depends on device QA.
