# Third-party notices

This file lists the licences of third-party work shipped with SabSorted. It is filled in as each item is added to the build.

## Libraries

Exact versions are pinned in `gradle/libs.versions.toml`, or chosen by the libraries pinned there. Each row covers a family of artifacts. Licences are taken from each library's published POM.

### In both variants

| Library | Licence |
|---------|---------|
| AndroidX and Jetpack Compose (`androidx.*`), including Material 3, Lifecycle, Room 3, SQLite, DataStore and WorkManager | Apache-2.0 |
| Kotlin standard library and JetBrains annotations (`org.jetbrains.kotlin`, `org.jetbrains:annotations`) | Apache-2.0 |
| kotlinx.coroutines and kotlinx.serialization (`org.jetbrains.kotlinx`) | Apache-2.0 |
| Dagger and Hilt (`com.google.dagger`) | Apache-2.0 |
| Guava ListenableFuture (`com.google.guava`) | Apache-2.0 |
| FindBugs JSR-305 annotations (`com.google.code.findbugs:jsr305`) | Apache-2.0 |
| `javax.inject` and `jakarta.inject` | Apache-2.0 |
| JSpecify (`org.jspecify`) | Apache-2.0 |
| Tink (`com.google.crypto.tink`), copyright Google LLC | Apache-2.0 |
| Bouncy Castle (`org.bouncycastle`), copyright The Legion of the Bouncy Castle Inc. | [Bouncy Castle Licence](https://www.bouncycastle.org/about/license/), MIT style |
| Protocol Buffers inside DataStore (`datastore-preferences-external-protobuf`) and inside Tink, copyright Google Inc. | BSD-3-Clause |
| Okio (`com.squareup.okio`) | Apache-2.0 |
| Gson (`com.google.code.gson`) and Error Prone annotations (`com.google.errorprone`) | Apache-2.0 |

### Only in the `play` variant

None of these are in the `foss` variant.

| Library | Licence |
|---------|---------|
| Firebase Crashlytics and its Firebase support libraries (`com.google.firebase`) | Apache-2.0 |
| Google Analytics for Firebase (`firebase-analytics`, `firebase-measurement-connector`) | Android Software Development Kit License |
| Google Play services (`com.google.android.gms`) | Android Software Development Kit License |
| Google DataTransport (`com.google.android.datatransport`) | Apache-2.0 |
| More AndroidX libraries, such as Privacy Sandbox Ads | Apache-2.0 |
| Guava and J2ObjC annotations | Apache-2.0 |
| Checker Framework qualifiers (`org.checkerframework:checker-qual`) | MIT |

The Android Software Development Kit License is not an open-source licence. See [`LICENSE-EXCEPTION.md`](LICENSE-EXCEPTION.md).

Licence texts: [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0), [BSD-3-Clause](https://opensource.org/license/bsd-3-clause), [MIT](https://opensource.org/license/mit), [Android SDK](https://developer.android.com/studio/terms).

### Build and test tools (not shipped)

| Tool | Licence |
|------|---------|
| Gradle, Android Gradle Plugin, Kotlin compiler and KSP | Apache-2.0 |
| Room compiler and Hilt compiler | Apache-2.0 |
| ktlint and the ktlint Gradle plugin | MIT |
| detekt | Apache-2.0 |
| JUnit 4 | EPL-1.0 |
| JUnit 6 (Jupiter and Platform) | EPL-2.0 |
| Robolectric | MIT |
| Roborazzi | Apache-2.0 |
| Turbine | Apache-2.0 |
| AndroidX Test, Espresso and Compose UI test | Apache-2.0 |

## Data taken from Android

| What | From | Licence |
|------|------|---------|
| The table of content types (`CONTENT_TYPES` in `messaging/mms/pdu/Codes.kt`), the same strings in the same order | [`PduContentTypes.java`](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android17-release/telephony/common/com/google/android/mms/pdu/PduContentTypes.java), copyright 2007 Esmertec AG and The Android Open Source Project | Apache-2.0 |

## Fonts and icons

Used in `design/` and shipped in the app.

- **IBM Plex Sans Devanagari**, copyright 2017 IBM Corp., SIL Open Font License 1.1. Full text: `design/fonts/OFL.txt`.
- **Lucide** interface icons, ISC licence, with the icons it inherited from Feather under the MIT licence. The SIM card icon is changed: a plain solid chip in place of the detailed one. Full text: `design/mockups/LUCIDE-LICENSE.txt`.

The SabSorted app icon in `design/icon/` is original work.

## Brand logos

Brand names and logos shown inside SabSorted belong to their owners. They are used only to identify the sender of a message. SabSorted is not affiliated with, sponsored by or endorsed by any of them.

Brand logos are **not** covered by the GPL licence of this project. Each logo is listed here with its source and terms when it is added. A logo will be removed on request from its owner.
