# PhotoZest gallery-first Android preview

PhotoZest is evolving from an import-and-sort utility into a private local gallery with AI-assisted discovery. The preview uses its own visual language and navigation; it is not a replica of another gallery product.

## Experience

- **Photos:** all currently authorized device images appear in a chronological lazy grid immediately after MediaStore enumeration. No 100/900 manual-import limit is applied to the device timeline. Tap to open a swipeable viewer, pinch/double-tap to zoom, favorite, inspect metadata and share. Long-press to select multiple originals for share/ZIP.
- **People:** automatic on-device face detection and matching, visual covers, editable names, saved match corrections, and All/Any combinations. A person/combined album can share or export its displayed originals.
- **Collections:** persistent PhotoZest favorites, device folders and categories derived by the existing scene analyzer. Collections do not copy originals.
- **Search:** natural-language and exact phrase search over the local catalog. Try “group photos with Anita and Dev from last month,” “my best landscapes in Pune,” or “pichle mahine ki group wali tasveeren.” People, dates, albums, favorites, categories and indexed scene labels drive results. Put the full query in quotes for exact phrase matching. Supported devices can optionally download Gemini Nano and tap Refine with Gemini Nano to reinterpret the text. PhotoZest validates the rewrite and preserves the original people, date, location and album constraints.
- Existing **Import & organize** remains available in Collections, Settings and the Photos header, with its existing manual folder safety/feature gates.

## Library access and privacy

The Android preview declares photo-only read permissions in a separate manifest overlay. On Android 14+ it handles both full and selected-photo access; the user explicitly opens the permission dialog. The app re-checks permissions on resume and observes MediaStore changes, and reselects only when the user taps Manage access. Older Android versions use their corresponding image read permissions. No video or write permission is requested by the gallery.

The SQLite catalog is app-private (backup disabled). It stores versioned analysis metadata, face embeddings, name/group membership, match exclusions and favorites. It does not store original photo bytes or automatically OCR the device library. Data from revoked, removed or changed media is pruned after a successful fresh authorized enumeration. A complete permission loss clears the catalog. Users can pause smart indexing or automatic People analysis, and explicitly clear face data (this also turns automatic People indexing off). Face results are suggestions; the user assigns names. PhotoZest processes query text locally through the optional device model. PhotoZest uses no external identification database or photo upload service.

## Performance and persistence

MediaStore enumeration is independent of inference. The newest unindexed photos are analyzed in bounded 120-photo foreground batches, with worker-thread analysis and batched UI publications. Cached, unchanged photos skip decoding and inference on reopen. On qualifying devices sorting and People share the high-detail decode; low-memory devices use separate model passes. A shared inference gate prevents overlapping manual-import/library model sessions. Indexing stops safely when the gallery leaves the foreground, and saves per-photo results before continuing. People matching runs off the UI thread at completed-batch boundaries. Versioned unchanged face anchors retain stable person IDs and names through regrouping. Conflicting named merges or tied splits stay unnamed instead of assigning the wrong known name.

Favorites are private gallery labels. They and named groups retain their state across app restarts for unchanged authorized media. Replacing a photo, revoking access to all anchor photos, or clearing face data can invalidate a saved identity. This conservative release favors precision and permission boundaries over transferring names by guess.

## Preview validation

```sh
python3 scripts/feature_flags.py --platform android --profile preview
cd android
gradle :app:testDebugUnitTest :app:assembleDebug
```

Preview debug package: `com.aetherexa.photozest.gallerypreview`, label **PhotoZest Gallery Preview**. It installs alongside previous preview/production app identities. The native gallery and its permission overlay remain disabled under the production profile while device QA is pending. Production app ID and feature release separation remain unchanged.

Device acceptance:
1. Grant selected photos (including the original 31-photo trek sample). The grid must show only the grant immediately; index jobs must not block browsing.
2. Open People after the first batch. Name a person, reopen the app, and add another authorized photo. Unchanged photos must retain names and avoid re-analysis.
3. Check All/Any people album membership and byte-identical ZIP export; remove one erroneous match and verify it does not reappear after regroup.
4. Test favorite persistence, viewer swipe and zoom, device albums, literal search and filters, pause/resume, denied/reduced access, library additions/removals, and manual import.
5. Exercise very large libraries, battery/thermal limits, multiple storage volumes, Android 14+ selected access and device/API-supported image formats. Validate memory use, accuracy and latency on hardware.

This iteration is photo-only local gallery browsing. Native photo editing/deletion, videos, cloud backup, user-created custom albums, cross-image question answering and visual embeddings are deferred. Large-library regrouping performance and Android permission/provider behavior require real-device QA.
