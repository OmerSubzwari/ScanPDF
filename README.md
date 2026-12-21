<p align="center">
  <img src="docs/icon.png" alt="ScanPDF icon" width="112">
</p>

<h1 align="center">ScanPDF</h1>

<p align="center">
  A private, offline document scanner for Android. No watermark, no account, no internet.
</p>

<p align="center">
  <img alt="Android 9+" src="https://img.shields.io/badge/Android-9%2B-3DDC84?logo=android&logoColor=white">
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?logo=kotlin&logoColor=white">
  <img alt="Offline" src="https://img.shields.io/badge/works-offline-12524B">
  <img alt="No internet permission" src="https://img.shields.io/badge/internet%20permission-none-12524B">
</p>

<p align="center">
  <a href="../../releases/latest"><b>⬇ Download the latest APK</b></a>
</p>

<p align="center">
  <img src="docs/screenshots/editor.jpg" alt="Page editor with the Magic filter" width="250">
  &nbsp;
  <img src="docs/screenshots/document.jpg" alt="A scanned document with four pages" width="250">
  &nbsp;
  <img src="docs/screenshots/home.jpg" alt="Home page with a document card" width="250">
</p>

---

## Features

**Scanning**
- Automatic page edge detection, with pages photographed at an angle straightened flat
- Batch scanning: capture many pages in one go
- Import existing photos from the gallery

**Editing** (tap any page)
- Crop by dragging 4 corners (straightens the page), with a magnifier for precise placement; drag the middle of a side to move the whole edge
- Rotate, plus filters: Original, Enhanced, Magic, Grayscale, Black & white
- Shadow removal: Enhanced and Black & white turn shadows and fold creases into clean white paper
- Magic filter: white paper, deep clear ink and crisp lines, like CamScanner, with colored marks kept
- Brightness and contrast sliders
- Apply to all pages: give every page the same filter and sliders in one tap, with Undo. New pages follow it, and Settings has a default filter for new documents
- Markup: cover private details with a solid black or white box, draw with a pen, or add text, with undo and redo. Covers are baked into the exported PDF, so they can't be removed
- Retake a single page without rescanning the rest
- Edits never touch the original scan, so you can undo or change them at any time

**Documents**
- Home page with all documents as cards showing their first page
- Sidebar with all documents, grouped by date (Today, Yesterday, …)
- Rename, delete, and auto-save. Nothing is lost when the app closes.
- Long-press and drag to reorder pages, with undo after removing a page
- Insert a new scan after any page

**Export**
- Save a PDF to any folder on the phone, or share it directly (WhatsApp, email, …)
- Compact PDFs (pages stored as JPEG), with Small, Normal, or High quality

See the [changelog](CHANGELOG.md) for what's new in each version.

## Privacy

- **No internet permission.** Android blocks the app from connecting to anything.
- **No storage or camera permissions.** The system photo picker and "Save as" screen give the app access to only the files you choose.
- **Private storage.** Documents are kept in the app's own storage, which other apps can't read. Cloud backup is turned off.
- Scanning uses Google's on-device ML Kit Document Scanner, which runs inside Google Play Services.

## Open source

All of ScanPDF's source code is in this repository, so you can check exactly what the app does before installing it, or build the APK yourself (see [Build from source](#build-from-source)). Download it with **Code → Download ZIP** at the top of this page, or from the **Source code** links on each [release](../../releases/latest).

## Install

1. Download `ScanPDF-vX.X-debug.apk` from [Releases](../../releases/latest).
2. Open it on your phone. If asked, allow **Install unknown apps** for that source.
3. If Play Protect warns about an unknown app, tap **More details → Install anyway**. It warns because the app isn't from the Play Store.
4. The first scan needs internet once, so Google Play Services can download the scanner module.

**Requirements:** Android 9 or newer, with Google Play Services. Scanning isn't available on phones without it, such as newer Huawei models.

> **Updating:** a new APK installs over the old one and keeps your documents, as long as it was built on the same computer. Debug builds are signed with that computer's key.

## Build from source

Requires [Android Studio](https://developer.android.com/studio), which includes the SDK and Java.

1. Open the project folder in Android Studio and wait for the Gradle sync.
2. If prompted, install **Android SDK Platform 37.2** (Tools → SDK Manager).
3. **Build → Generate APKs.** The APK is created at `app/build/outputs/apk/debug/`.

Or from a terminal:

```powershell
.\gradlew.bat assembleDebug
```

To release a new version, change `appVersion` and increase `versionCode` in [`app/build.gradle.kts`](app/build.gradle.kts).

## Project structure

| File | What it does |
|---|---|
| [`MainActivity.kt`](app/src/main/java/com/personal/scanpdf/MainActivity.kt) | Main screen: sidebar, page grid, menus, dialogs |
| [`PageEditor.kt`](app/src/main/java/com/personal/scanpdf/PageEditor.kt) | Page editor: crop handles, rotate, filters, sliders |
| [`ScanViewModel.kt`](app/src/main/java/com/personal/scanpdf/ScanViewModel.kt) | App state and actions (add, edit, reorder, export, share) |
| [`DocumentStore.kt`](app/src/main/java/com/personal/scanpdf/DocumentStore.kt) | Saves documents to private storage |
| [`PageRenderer.kt`](app/src/main/java/com/personal/scanpdf/PageRenderer.kt) | Applies crop, rotation, and color edits to page images |
| [`PageStyle.kt`](app/src/main/java/com/personal/scanpdf/PageStyle.kt) | Page style (filter, brightness, contrast) and the rules for "Apply to all pages", undo and new pages |
| [`PdfMaker.kt`](app/src/main/java/com/personal/scanpdf/PdfMaker.kt) | Turns pages into JPEGs for the PDF, plus the quality levels |
| [`JpegPdfWriter.kt`](app/src/main/java/com/personal/scanpdf/JpegPdfWriter.kt) | Writes the PDF file itself |
| [`ShadowRemover.kt`](app/src/main/java/com/personal/scanpdf/ShadowRemover.kt) | Evens out lighting (shadows, folds) for the Enhanced and B&W filters |
| [`MagicFilter.kt`](app/src/main/java/com/personal/scanpdf/MagicFilter.kt) | The Magic filter: white paper, deep ink, crisp lines |

**Built with:** Kotlin, Jetpack Compose (Material 3), [ML Kit Document Scanner](https://developers.google.com/ml-kit/vision/doc-scanner), [Reorderable](https://github.com/Calvin-LL/Reorderable), and a small custom PDF writer.

## Credits
Testing and QA: [Usman Akram](https://github.com/UsmanAkram01)

## License

[MIT](LICENSE): free to use, change and share, as long as the license and copyright notice stay with it.
