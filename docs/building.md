# Building and testing

## What to install

- **Android Studio Rabbit 2 (2026.2.2) or newer**, if you use it. Older versions cannot open the project, because they do not support Android Gradle plugin 9.5. The command line works without it.
- **A JDK to start Gradle with.** The one bundled with Android Studio works. The build itself runs on JDK 21, set in `gradle/gradle-daemon-jvm.properties`. Gradle downloads it if you do not have it.
- **Android SDK** with platform 37.2 and build tools. Android Studio installs both.
- **Git.**
- For emulator tests, an emulator or a test phone with Android 8 or newer.

Gradle does not need installing. Use the wrapper, `./gradlew`.

## From clone to a running app

```bash
git clone https://github.com/finallyRaunak/sabsorted.git
cd sabsorted
```

Tell Gradle where Java and the SDK are. Change the paths to match your machine. On macOS with Android Studio:

```bash
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
echo "sdk.dir=$HOME/Library/Android/sdk" > local.properties
```

Setting `ANDROID_HOME` works in place of `local.properties`. Then, with a device or emulator connected:

```bash
./gradlew :app:installFossDebug
```

Open SabSorted on the device.

In Android Studio instead: open the folder, wait for the sync to finish, check that **Build Variants** shows `fossDebug` for `:app`, pick a device and press **Run** or **Debug**.

To build the APK without installing it, run `./gradlew :app:assembleFossDebug`. It is written to `app/build/outputs/apk/foss/debug/`.

Always name the variant. `assemble` and `assembleDebug` include `play`, and fail without `app/google-services.json`.

## Variants

- `foss` is the default. It has no Firebase and needs no private file. Contributors need only this one.
- `play` adds Firebase Crashlytics and Analytics. It builds only when `app/google-services.json` exists. That file is not in the repository and must never be committed.

To build `play` without the real file, write a made-up one, build, and delete it:

```bash
bash scripts/ci/write-fake-google-services.sh app/google-services.json &&
  ./gradlew :app:assemblePlayDebug
```

```bash
rm app/google-services.json    # only if the script wrote it
```

The script never overwrites an existing file. What it writes is made up, so an app built with it cannot reach Firebase.

## Tests

Run the tests for the code you changed, not the whole suite. Do not run bare `./gradlew test`, `check`, `build` or `connectedCheck`.

```bash
./gradlew :parser:test
./gradlew :app:testFossDebugUnitTest --tests "*.BackupRulesTest"
./gradlew :app:connectedFossDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.itoolverse.sabsorted.MainActivityTest
```

The last command needs a device or emulator. If you installed the app there by hand, uninstall it first:

```bash
adb uninstall com.itoolverse.sabsorted
```

Otherwise Gradle can report success although the install failed and no test ran.

**Database code** is tested on the computer with real SQLite, no device needed. The build unpacks the SQLite library for macOS, Windows or Linux into `app/build/host-sqlite`.

**Device tests** of the data layer are in `app/src/androidTest/.../data/`. Some make SabSorted the SMS app for the length of one test and grant its permissions. They do this on an emulator only and are skipped on a real phone. Run one class at a time, as above, on an emulator whose messages you do not need to keep.

## Permissions

Each variant's permissions are listed in `config/permissions/`, and CI fails when a built app differs.

| File | Permissions |
|------|-------------|
| `foss.txt` | Read SMS, contacts and phone state; receive and send SMS, receive picture messages and post notifications; wake lock, network state, start at boot and foreground service (from WorkManager; the app also hears a restart itself); one private permission of the app's own. No internet permission |
| `play.txt` | The same, and internet and the install referrer, for Firebase |
| `foss-debug-extra.txt` | Added by the Lab to `foss` debug builds: internet, and storage up to Android 9 |

## Database schemas

The schema of each database is written to `app/schemas/` when the app is built, and is committed. A released schema is never changed in place:

- A change to `user.db` raises `USER_VERSION` and adds a migration to `userMigrations` in `db/Databases.kt` that keeps every row. There is no destructive fallback.
- A change to `derived.db` raises `DERIVED_VERSION`. It may be migrated, or deleted and built again from Android's store.

For made-up messages in tests, use the `madeUpSms { }` builder from `parser/src/testFixtures`.

The same folder holds a labelled set of made-up messages to write sorting rules against. A second set in `parser/src/heldOut` is kept back to measure them: read [its rules](../parser/src/heldOut/kotlin/com/itoolverse/sabsorted/parser/heldout/README.md) before opening it. Its tests run on their own:

```bash
./gradlew :parser:heldOutTest
```

Both sets write a report in plain words to `parser/build/reports/sorting/`: what was put in the wrong place, which codes were missed, which values were not read. The practice test fails when a message does worse than in `parser/src/test/resources/practice-baseline.txt`. After a change that is meant, copy `practice-counts.txt` from the report folder over that file and look at the difference before you commit it. The report of the second set holds counts only. Do not change a rule because of it.

A unit test class that takes more than 10 seconds is a defect. CI checks this with `scripts/ci/check-test-budget.py`:

```bash
python3 scripts/ci/check-test-budget.py app/build/test-results/testFossDebugUnitTest
```

## Screenshots

Screenshot tests are classes whose names end in `ScreenshotTest`. The reference images are in `app/src/test/screenshots/`.

```bash
./gradlew :app:verifyRoborazziFossDebug    # compare with the reference images
./gradlew :app:recordRoborazziFossDebug    # write new reference images
```

Never put a Roborazzi task and a unit test task in the same command. The build stops with an error.

After recording, open the changed images and look at them before committing.

## The Lab

Debug builds carry a second launcher entry, **SabSorted Lab**: experiments and checks that try risky Android behaviour, such as storage, backups and restarts. It lives in `app/src/debug`, `app/src/testDebug` and `app/src/androidTest`, with its own permissions and libraries. A release build has none of it, which this checks, from the APK and, since R8 renames classes, from the build's mapping file:

```bash
bash scripts/ci/check-no-lab.sh \
  app/build/outputs/apk/foss/release/app-foss-release-unsigned.apk \
  app/build/outputs/mapping/fossRelease/mapping.txt
```

**The design gallery** opens from the Lab's home page. It shows every component of `design/mockups/components.html` in every state, without reading or sending anything.

**Receiving and sending are the app's own**, in debug builds as in release builds, so a debug build can be chosen as the SMS app on a phone. The Lab refuses its own commands there. In a debug build on an emulator the app's calls into Android can also be counted by name, and the process ended at a chosen one, by a file that a script writes (`app/src/debug/.../lab/parts`). The scripts in `scripts/lab/` accept only an emulator whose virtual device name starts with `SabLab_`:

```bash
python3 -m unittest discover -s scripts/lab/tests
```

`scripts/lab/data.py` proves the data layer on such an emulator: it fills the store with made-up messages, kills the app, damages its files or changes the store as another app would, and then compares every row with the store. Build the `foss` debug APK first. `python3 scripts/lab/data.py --help` lists the proofs; the larger ones take up to 45 minutes.

`scripts/lab/messaging.py` proves receiving, sending and alerts on such an emulator, with made-up messages: each is counted from Android's store, the held files and the event log. It works in runs of about a minute and goes on where it stopped; `python3 scripts/lab/messaging.py --help` lists the proofs.

`scripts/lab/backupflow.py` proves backup, restore, XML import and export and removal the same way, and ends the app at chosen calls in each; `python3 scripts/lab/backupflow.py --help` lists the flows.

An "OK" from the emulator console does not prove that a message arrived. Some virtual devices drop raw messages silently, so check the event log or the message rows.

## Lint and code style

```bash
./gradlew :app:ktlintCheck :app:detekt :app:lintFossDebug
./gradlew :parser:ktlintCheck :parser:detekt
python3 scripts/ci/check-source-rules.py
```

`./gradlew ktlintFormat` fixes most style problems. Settings are in `.editorconfig`, `config/detekt/detekt.yml` and `config/lint/lint.xml`.

`check-source-rules.py` reads tracked files only, so `git add` new files before running it.

## CI

`.github/workflows/ci.yml` runs on every pull request and on pushes to `main`.

| Job | What it does |
|-----|--------------|
| `guard` | Checks that no private file is tracked, checks source rules (`check-source-rules.py`), and tests the CI scripts. |
| `changes` | Works out which areas changed (`scripts/ci/changed-areas.sh`), so other jobs can be skipped. |
| `parser` | Parser tests. |
| `app-unit-data`, `app-unit-rest` | App unit tests, in two halves side by side. |
| `lint` | ktlint, detekt and Android Lint. |
| `build` | `foss` debug build and device-test APK, permission check (`check-permissions.sh`) and Firebase check (`check-no-firebase.sh`). |
| `screenshots` | Compares screenshots when UI, alert or parser files changed. |
| `gate` | The only required check. Passes when every other job passed or was skipped. |

`.github/workflows/nightly.yml` runs the slow checks, which never block a pull request: emulator tests on Android 8, 13 and the newest version, all screenshots, and a minified release build of both variants. A failed nightly run opens an issue.

The permission check can be run locally after a build:

```bash
bash scripts/ci/check-permissions.sh \
  app/build/outputs/apk/foss/debug/app-foss-debug.apk \
  config/permissions/foss.txt config/permissions/foss-debug-extra.txt
```

A release build is checked against `foss.txt` alone. If you add a permission on purpose, add it to the list in the same pull request.

## Updating a version

Use the latest stable version. Look it up on Google Maven, Maven Central or the Gradle Plugin Portal. No `+`, alpha, beta or release candidate when a stable release exists. Dependabot also opens pull requests for updates.

| What | Where |
|------|-------|
| Libraries and plugins | `gradle/libs.versions.toml` |
| Gradle | `gradle/wrapper/gradle-wrapper.properties`, using the command below |
| JDK | `.github/actions/setup-build/action.yml` and, with `./gradlew updateDaemonJvm --jvm-version <version>`, `gradle/gradle-daemon-jvm.properties` |
| `setup-java` and `setup-gradle` actions | `.github/actions/setup-build/action.yml` |
| Other GitHub Actions | the workflow files in `.github/workflows/` |

Actions are pinned by commit SHA, with the version in a comment.

```bash
./gradlew wrapper --gradle-version <version> --gradle-distribution-sha256-sum <sha256>
```

## Versions held back

- **Kotlin stays on 2.4.x.** Hilt 2.61 cannot read the metadata that Kotlin 2.5 writes, so the build fails. Move up when a Hilt release supports it.
- **The JDK stays on 21.** The stable detekt release (1.23.x) does not run on the JDK 25 that Android Studio bundles. The app is compiled to Java 17 bytecode.
