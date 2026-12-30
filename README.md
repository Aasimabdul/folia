# Folia — Offline Document Reader for Android

Folia is an open-source Android document reader built with Kotlin, Jetpack Compose, and MuPDF. It is designed for local reading without ads, analytics, or an app-level internet connection.

> **Compatibility note:** Folia handles different formats through different paths. PDF and other MuPDF-readable formats use the native rendering library; many office and text formats are converted into a readable preview. Converted previews may not preserve the original page layout, fonts, charts, or advanced formatting. See [FORMATS.md](FORMATS.md) for the current compatibility notes.

## Features

- **Offline by design:** the app does not request Android's `INTERNET` permission. Files are processed on-device.
- **PDF and document reading:** page navigation, zoom, thumbnails, table of contents when provided by the file, and in-document search where supported by the engine.
- **Readable previews:** local converters handle a range of text, Office/OpenDocument, spreadsheet, presentation, code, and archive formats. Support varies by extension.
- **Themes:** app theme can follow System, Light, or Dark; reader page styles include Original, Match app theme, Dark, and Sepia.
- **Library and recents:** open files through Android's document picker, add folders through the system folder picker, browse/search/sort files, and revisit recent documents.
- **Annotations:** draw, highlight, erase, undo/redo, and export an annotated copy for supported PDF/image workflows. The original file is not modified.
- **Plain-text editing:** edit and save supported text/code files, with an unsaved-changes warning.
- **Resource limits:** documents are copied to private cache with a size limit, converted archives/XML have safety limits, and page bitmaps use a bounded cache.
- **Open with:** choose Folia from a compatible file manager's Open with menu.

## Format support

The app uses multiple strategies, not one universal renderer:

- **MuPDF rendering:** supported formats handled by the bundled MuPDF engine.
- **Converted preview:** formats parsed locally and displayed as reflowable content. This is not a pixel-perfect Microsoft Office replacement.
- **Text extraction / partial preview:** older or proprietary formats may expose only some text or metadata.
- **Unsupported:** some formats need a dedicated external application and will not render fully in Folia.

Check [FORMATS.md](FORMATS.md) before relying on a specific extension. If a format is important to you, please test it with a representative file and report any failure with the extension, approximate file size, Android version, and steps to reproduce. Do not upload private documents in bug reports.

## Privacy and security

- No app-level internet permission, ads, analytics, or account required.
- Documents are processed locally and temporary copies are stored in the app's private cache.
- Active content such as macros is not intended to be executed.
- Archive and XML parsing use defensive size/entry limits. These protections reduce risk but should not be treated as a guarantee that every malformed file is safe.

See [PRIVACY.md](PRIVACY.md), [SECURITY.md](SECURITY.md), and [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md). Report security issues privately using the instructions in `SECURITY.md` rather than posting exploit details publicly.

## Install

Download the APK for your device architecture from the [GitHub Releases](https://github.com/Aasimabdul/folia/releases) page. The release page is the source of truth for the latest version and its known limitations. Verify the downloaded artifact against `SHA256SUMS.txt` when that file is provided.

Folia is currently distributed as a sideloaded Android app; availability on F-Droid or other stores should not be assumed until a listing is published.

## Build from source

### Requirements

- Android Studio with Android SDK 35
- JDK 17 or later

```bash
git clone https://github.com/Aasimabdul/folia.git
cd folia
./gradlew testDebugUnitTest
./gradlew assembleDebug
```

Debug APK output: `app/build/outputs/apk/debug/`

Release builds use ABI splits. Local release signing depends on the configured keystore; see `app/build.gradle.kts` and `signing/README.md` before distributing your own build.

## Contributing and bug reports

Issues and pull requests are welcome. For a useful bug report, include:

1. Folia version and device / Android version.
2. File extension and approximate file size (never attach a private or sensitive document).
3. Exact steps to reproduce and what you expected versus what happened.
4. A screenshot or a minimal synthetic sample file, if it contains no private information.

Please distinguish a crash, a rendering problem, a missing feature, and a format that is only partially supported. This helps keep the compatibility matrix honest.

See [CONTRIBUTING.md](CONTRIBUTING.md) and [CHANGELOG.md](CHANGELOG.md).

## License

Folia is licensed under **GNU AGPL-3.0**. MuPDF is also AGPL-licensed; review the included notices before redistributing modified builds.
