# Architecture

This page says what exists in the code now and what is planned. Planned items are not built yet. See the [roadmap](roadmap.md) for when each arrives.

Three drafts say how the planned parts must behave: [requirements](requirements-v1.md), [data model](data-model.md) and [sorting rules](sorting-rules.md). Where this page is shorter than they are, they decide.

## What exists now

- Two Gradle modules, `:app` and `:parser`.
- The app opens one screen with its name and tagline, in English and Hindi, light and dark.
- Hilt is wired into the application and its activity.
- Room, Roborazzi, Robolectric and the code-quality tools are in the build. The product has no database, repository, ViewModel or SMS code yet. Only a debug-only Lab of experiments exists, and release builds leave it out.
- `:parser` sorts a message: category, codes and how long they are valid, amounts, payee, dates, warnings (the "Possible scam" mark among them), the person's own spam rules and the brand of a sender. It is a library with tests; the app does not call it yet.
- `:parser` also holds test data: a helper to make up messages, a practice set of labelled made-up messages, and a second set held back to measure the rules (see [building](building.md)).
- Two build variants, `foss` and `play`.

## Modules

| Module | What it holds |
|--------|---------------|
| `:parser` | Pure Kotlin, no Android code. Sorting, codes, bank, bill, delivery and trip messages, sender codes and brand matching. |
| `:app` | The Android app. Planned: screens, the database, SMS and MMS send and receive, backup. It depends on `:parser`. |

A test-only `:benchmark` module is planned for the performance work.

## How a message is sorted

`MessageSorter` is the way in. It does no work on the network, and reads the clock only for a time limit. Its only files are the bundled lists, which are read from the library's own files once, at the first sort or warm-up. A message that cannot be sorted, by an exception or a stack that runs out, is still given a result.

- `quickCheck` finds codes and picks the alert channel. It runs before anything else and does not load the brand list.
- `sort` reads the text once into words (`text`), asks small finders one question each (`sender`, `otp`, `money`, `category`, `spam`, `brand`), and then goes through the steps of [RULE-15](sorting-rules.md#4-order-of-decisions) in order (`sorting`). It stops itself after two seconds; the message is then shown in the inbox, unsorted, with its codes.
- `warmUp` loads the word lists ahead of the first message. Call it away from receiving.
- `RULE_VERSION` goes up with every change of the rules, so that stored results can be made again.
- A brand is one line in a data file: see [adding a brand](adding-a-brand.md).

## Layers (planned)

- MVVM with one-way data flow. Composables render state and send events. ViewModels depend only on repository interfaces, which Hilt provides.
- One folder per feature under `ui/<feature>/`.
- No polling and no permanent service. The app wakes for a new SMS, a user action, a due reminder (from version 1.1), the weekly backup, or a short follow-up to one of these, such as a send check or a picture download retry (`PERF-10` in `docs/requirements-v1.md`).
- Each message is sorted once and the result is stored. Lists load by page. Search uses a database full-text index.

## Data (planned)

Android's shared SMS/MMS store is the main copy of every message. The inbox must show a message even when sorting failed or has not run.

SabSorted's own database holds two kinds of data:

| Kind | Examples | Rule |
|------|----------|------|
| Derived data | category, chips, search index | Can be rebuilt at any time. Versioned with the rules that produced it. |
| User decisions | stars, corrections, blocked and trusted senders, archive, recycle bin, reminders (from version 1.1), settings | Cannot be rebuilt. Migrated, included in backups, and never dropped to repair derived data. |

The search index is message data. It is deleted with the message.

## Receiving a message (planned)

1. Save it to the shared SMS store. If the app dies before that, save it from the `SMS_RECEIVED` broadcast that follows (to be proven in Phase 2).
2. Run a quick OTP check and show the alert.
3. Run full sorting and store the result.

An alert never waits for full sorting, a database migration or an import.

## Sending a message (planned)

The app never switches SIM silently. It never resends automatically when the result of a send is unknown.

## Build variants

| Variant | Firebase | Notes |
|---------|----------|-------|
| `foss` | None | The default. Builds from a clean clone with no private file. Has no usage-data switch. |
| `play` | Crashlytics and basic Analytics | Needs `app/google-services.json`, which is not in the repository. |

In `play`, all collection is switched off in the manifest, and Firebase does not start by itself, so no crash is written down either. Nothing that exists today starts it or switches it on. Collection will start only after the first-run privacy page, which is not built yet.

## Privacy rules in code

In place now:

- All app data is excluded from Android's cloud backup and device transfer.
- `scripts/ci/check-source-rules.py` rejects, in all shipped Kotlin: `print` and `println`, `printStackTrace`, `android.util.Log`, `System.out` and `System.err`, `java.util.logging`, and, in Compose files, string literals used as screen text. It also rejects any Java file there: the app is Kotlin only. CI runs it in the `guard` job. detekt also rejects the `android.util.Log` import.
- CI compares the permissions of the built APK with a list, and fails when they differ. Pull requests check the `foss` debug APK against `config/permissions/foss.txt` plus `config/permissions/foss-debug-extra.txt`, and the merged `foss` release manifest against `foss.txt` alone. The nightly run checks the release APKs: `foss` against `foss.txt`, `play` against `play.txt`.
- CI checks that the `foss` variant contains no Firebase or Google Play libraries.
- `scripts/ci/guard.sh` fails when a private file, such as a key or a database, is tracked.
- The made-up message type used in tests does not show its content in `toString()`.

Rules for all code still to be written:

- Message content never goes into crash reports, logs, exception messages, navigation routes, WorkManager inputs or `toString()` output. Pass IDs, not text.
- No real SMS anywhere in the repository.
