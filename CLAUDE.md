# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What this is

**SabSorted: SMS Organizer** — a free, open-source (GPL-3.0-or-later) Android app that becomes the default SMS app and sorts messages on the phone: OTPs, bank alerts, bills, offers, spam. India first, English and Hindi. No login, no ads, no server. Package `com.itoolverse.sabsorted`.

**State of the repo: foundation, parser, data layer, messaging, backup engine and design system.** The Gradle project, CI, the sorting library in `:parser`, the data layer in `:app` (`data/`), receiving, alerts, sending, picture messages and quick reply (`messaging/`), and backup, restore, XML import and export (`backup/`) and removal for good (`removal/`), wired in `di/`, and the theme and components (`ui/theme`, `ui/components`, `ui/brand`, `ui/appicon`), exist; only the Lab writes an XML file so far. No product screens yet; the debug-only Lab holds experiments, checks and the design gallery. Not proven on real networks or phones. See `docs/roadmap.md`.

## Start here

1. `docs/roadmap.md` — what is built in which phase.
2. `docs/requirements-v1.md`, `docs/data-model.md`, `docs/sorting-rules.md`, `docs/architecture.md`. Binding. The first three are drafts until Phase 2 has tested them on phones.
3. `design/README.md` — where design source lives and what the Compose code takes from it.

## This repository is public

Every tracked file is public. Do not put private notes, business plans, comparisons with other apps, or personal data in one. Git-ignored files stay off GitHub; never copy their content into a tracked file, a commit message, an issue or a pull request. Approved product copy and plain requirements are fine to state.

## Rules that override everything else

Order of importance: **never lose an SMS, never delay an OTP, never hide a real message.** Everything else comes after.

- **Android's shared SMS/MMS store is the main copy of every message.** The inbox must show a message even when sorting failed or has not run.
- **Our own database holds two kinds of data, and they are treated differently.**
  - *Derived data* (category, chips, search index) can be rebuilt at any time and is versioned with the rules that produced it.
  - *User decisions* (stars, corrections, blocked and trusted senders, archive, recycle bin, reminders, settings) cannot be rebuilt. They are migrated, included in backups, and never dropped to repair derived data.
- **Receiving:** save to the shared store first, then a quick OTP check and the alert, then full sorting. An alert never waits for full sorting, a database migration or an import.
- **Sending:** never switch SIM silently and never resend automatically when the result of a send is unknown.
- **No real SMS anywhere in this repo** — tests, fixtures, screenshots, docs, commit messages. Use made-up messages only.
- **Never write or tune a sorting rule from `parser/src/heldOut`.** That message set only measures the rules. Work from the practice set in `parser/src/testFixtures`.
- **Message content stays out of everything that can leave the app or be logged:** crash reports, logs, exception messages, navigation routes, WorkManager inputs, `toString()` output. Pass IDs, not text.
- **Never show a brand icon for a normal phone number**, even if the text names a bank. Match icons only by exact registered sender code in the official format.
- **Never auto-mark a `-G` (government) sender as spam.** Language or script must never raise a risk signal.
- **Missing is not zero.** Unknown payee → "Unknown"; unknown limit → "Not found". Never show a text fragment or `0`.
- Copy: say "Recognised sender format", never "Verified". Never claim "no internet permission", "100% offline", "collects no data", or "your SMS never leave your phone".
- Budgets, manual cash entry and spend categories are out of scope.

## Build variants

- `foss` — no Firebase at all. The default. Builds from a clean clone with no private file, and is what CI builds.
- `play` — adds Firebase Crashlytics and basic Analytics. Needs `app/google-services.json`. Collection is switched off in the manifest and stays off until the user has seen the first-run privacy screen.

## Testing

Locally, run the tests for the code you touched: the tests you wrote plus the existing tests of the packages you changed. Never the whole suite.

```bash
./gradlew :parser:test --tests "com.itoolverse.sabsorted.parser.otp.*"          # pure Kotlin, seconds
./gradlew :app:testFossDebugUnitTest --tests "*.InboxViewModelTest"             # one JVM test class
./gradlew :app:verifyRoborazziFossDebug --tests "*.InboxScreenshotTest"         # one screenshot class
./gradlew :app:connectedFossDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=<fully.qualified.Class>    # one emulator class
```

- **Do not run locally:** bare `./gradlew test`, `check`, `build`, `connectedCheck`, or "run all" in Maestro.
- If a targeted run takes more than 10 minutes, stop and find out why. Do not retry blindly.
- Logic and ViewModel tests are plain JVM with fake repositories. Robolectric is for screenshot tests only. `:parser` has no Android code.
- A unit test class that takes more than 10 seconds is a defect: fix it or move it to the slow tier.

The test class names above are examples; some are not written yet. Lint for touched modules: `./gradlew :<module>:ktlintCheck :<module>:detekt`. Before a push also `./gradlew :app:lintFossDebug`, which CI runs too.

## CI and branches

- `main` is protected: no direct push. Work on a branch, open a pull request, and the `gate` check must pass.
- **Fast tier, every pull request, target under 10 minutes:** private-file guard, parser tests, app JVM tests, lint, `foss` debug build with a permission check. Screenshot tests run only when UI, alert or parser files changed. Jobs run in parallel and skip when their area is untouched.
- **Slow tier, nightly and before a release, never blocks a pull request:** emulator tests, full screenshot run, minified release build. Benchmarks are planned, not built yet.
- `gate` is the only required check. New jobs are added to its `needs` list in `.github/workflows/ci.yml`.

## Architecture (planned, binding once built)

- Two production modules: `:parser` (pure Kotlin: sorting, OTP, bank, bill and trip parsing, sender-code and brand matching) and `:app` (screens, Room, SMS/MMS send and receive, backup). A test-only `:benchmark` module is added with the performance work.
- MVVM with one-way data flow. ViewModels depend only on repository interfaces injected by Hilt. Composables render state and emit events. One folder per feature under `ui/<feature>/`.
- No polling and no permanent service. The app wakes only for a new SMS, a user action, a due reminder (from version 1.1), the weekly backup and its daily look for a late one, or a short follow-up to one of these, such as a send check or a picture download retry (`PERF-10` in `docs/requirements-v1.md`).
- Sort each message once and store the result; never re-sort while scrolling. Lists load by page. Search uses a database full-text index, which is message data and is deleted with the message.
- Stack: Kotlin, Jetpack Compose + Material 3, Hilt, Room, DataStore, WorkManager, Paging, Biometric, Lucide icons.

## Conventions

- No hardcoded user-facing text: string resources only, English default and Hindi. The name "SabSorted" stays in English.
- Every interactive Composable gets a `testTag` (`screen_component_role`, snake_case). A `testTag` is not an accessibility label; add both.
- Store timestamps in UTC; work out "today" from the phone's time zone.
- Every screen must work in light and dark, English and Hindi, and large text. Hindi runs taller and longer.
- **Always use the latest stable version** of every library, plugin and tool. Look it up live on Google Maven, Maven Central or the Gradle Plugin Portal when you add it, never from memory. Pin the exact number: libraries and plugins in `gradle/libs.versions.toml`, Gradle in its wrapper, the JDK and GitHub Actions (by commit SHA) in the workflows and `.github/actions/setup-build`. No `+` or `latest.release`, no alpha, beta or RC unless no stable release exists. If two latest versions do not work together, use the newest set that does and say so.
- Source files carry no licence or copyright comment; `LICENSE` and the README cover the whole repository. Brand logos are excluded from the GPL (see `THIRD_PARTY_NOTICES.md`). A logo is added only with its source and terms recorded; initials are the fallback and must always work.
