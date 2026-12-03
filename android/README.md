# PhotoFlow Android v0.4 (Preview)

Native Kotlin/Jetpack Compose Android application, with EXIF/GPS metadata tags, scene classification, local screenshot OCR, and a confirmation-gated native move workflow.

## Smart collections

- Scene categories: Landscapes, Group Photos, Selfies, Candids, Food, Portraits, Screenshots, Payment Screenshots and Needs Review.
- Attributes: EXIF date/time, ISO/camera, city approximation from embedded GPS, screenshot filename time, scene/quality hints.
- Receipt OCR: Google Pay, PhonePe, Paytm, Amazon Pay, BHIM and generic UPI, when recognisable in screenshot text.
- Virtual tags: cities, capture times, payment provider, payee, screenshot type, transaction direction/status and OCR amount. Tags do not create copies.
- Explicit Move: organizes each original image into **one** folder, without copy/ZIP/delete fallback.
- Sharing: sends original URIs via Android share sheet and warns when payment screenshots may expose sensitive details.

## People albums (preview)

People are detected automatically on-device after a gallery or folder import.
Open **People** in the results, tap a person to see their photos, and use **Edit name**
to give the group a searchable name. To correct a match, open the photo and select
**Remove match** next to the person.

Choose **Combine people** to pick multiple people. **All selected** shows photos
where everyone is together. **Any selected** shows photos of any selected person,
with each photo listed once. Use **Share photos** or **Export ZIP** from the album
to send or save the displayed originals.

Names and groups last for the current import. Turn automatic detection off on the
home screen to save that preference. The Android debug preview installs as **PhotoZest People Preview**.

People scans use YuNet on the full photo and overlapping regions to retain small faces in wide shots.
Block-quantized SFace compares aligned faces with a mirrored pass and shadow correction for dim crops.
Clearer photos establish the reference faces for grouping. Faces in the same photo are handled
together, and ambiguous matches stay in separate groups.

Gradle verifies SHA-256 checksums for both pinned models when `peopleGrouping` is enabled.
The models are bundled in the APK for offline use. [YuNet model and license](https://github.com/opencv/opencv_zoo/tree/47534e27c9851bb1128ccc0102f1145e27f23f98/models/face_detection_yunet) · [SFace model and license](https://github.com/opencv/opencv_zoo/tree/47534e27c9851bb1128ccc0102f1145e27f23f98/models/face_recognition_sface)

## Privacy and reliability

Bundled ML Kit models are processed on device, no broad media/storage or INTERNET permissions. The app cannot authenticate a payment and its estimated expense total is a convenience hint, **not** an accounting record.

Only preview code has been tested in CI. **Test with disposable screenshots first**, particularly folder moves. For detailed known limitations and acceptance checks, see [Screenshot Intelligence](docs/SCREENSHOT_INTELLIGENCE_V04.md).

## Build

Install JDK 17, Android SDK 36 and Gradle 8.13, then:

```bash
gradle :app:testDebugUnitTest :app:assembleDebug
```

Output: `app/build/outputs/apk/debug/app-debug.apk`


## v0.5 Gallery-first selection
- Select up to 100 photos from Android Photo Picker or use another compatible gallery app.
- Folder picker remains for entire-album workflows. Gallery URIs are **read only**; can share without copying.
- To **move without copies**, grant access to the physical source folder. Selected images are matched on exact filename + size + SHA-256 of contents against SAF file entries. Unmatched originals never move.
- Choose category-wise subfolders or one named collection, and review a confirmation before moving.
- Multi-photo selection applies to filtered photos and to both Share / Create folders.
- Android does not guarantee a third-party gallery will support multi-select or source-folder selection; available pickers vary by device.

## v0.6: Photos-first search results
The post-scan screen now centers on a compact search bar and date-grouped 3-column image grid.
Advanced EXIF, GPS, OCR, and smart-tag filters remain available from the filter sheet.
Sharing or moving original photos requires an explicit selection; the previous action-on-all-visible
behavior was removed. See `docs/PHOTOS_FIRST_V06.md` for real-device acceptance checks.
