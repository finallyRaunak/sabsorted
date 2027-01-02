# Architecture

This page says what exists in the code now and what is planned. Planned items are not built yet. See the [roadmap](roadmap.md) for when each arrives.

Three drafts say how the planned parts must behave: [requirements](requirements-v1.md), [data model](data-model.md) and [sorting rules](sorting-rules.md). Where this page is shorter than they are, they decide.

## What exists now

- Two Gradle modules, `:app` and `:parser`.
- The app opens one screen with its name and tagline, in English and Hindi, light and dark.
- Hilt is wired into the application and its activity.
- The [data layer](#data-layer): the two databases, Android's message store, the person's decisions, first import, sync, sorting again, search and damage handling. It is brought up to date while the app is open, and when a message comes. No screen shows it yet, and there is no ViewModel.
- [Messaging](#messaging): receiving, alerts, sending, picture messages and quick reply. Not proven on real networks, real phones or two SIMs at once.
- [Backup, restore and removal](#backup-restore-and-removal): backup, restore, XML import and export, the recycle bin's emptying and "Delete old codes". No screen uses them yet, and only the Lab writes an XML file. Not proven on real phones.
- A debug-only Lab of experiments. Release builds leave it out.
- `:parser` sorts a message: category, codes and how long they are valid, amounts, payee, dates, warnings (the "Possible scam" mark among them), the person's own spam rules and the brand of a sender. It is a library with tests; in the app the data layer and messaging call it.
- `:parser` also holds test data: a helper to make up messages, a practice set of labelled made-up messages, and a second set held back to measure the rules (see [building](building.md)).
- Two build variants, `foss` and `play`.

## Modules

| Module | What it holds |
|--------|---------------|
| `:parser` | Pure Kotlin, no Android code. Sorting, codes, bank, bill, delivery and trip messages, sender codes and brand matching. |
| `:app` | The Android app: the data layer, messaging, backup and removal so far. Planned: screens. It depends on `:parser`. |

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
- No polling and no permanent service. The app wakes for a new SMS, a user action, a due reminder (from version 1.1), the weekly backup and its daily look for a late one, or a short follow-up to one of these, such as a send check or a picture download retry (`PERF-10` in `docs/requirements-v1.md`).
- Each message is sorted once and the result is stored. Lists load by page. Search uses a database full-text index.

## Data

Android's shared SMS/MMS store is the main copy of every message. The inbox must show a message even when sorting failed or has not run.

SabSorted's own database holds two kinds of data:

| Kind | Examples | Rule |
|------|----------|------|
| Derived data | category, chips, search index | Can be rebuilt at any time. Versioned with the rules that produced it. |
| User decisions | stars, corrections, blocked and trusted senders, archive, recycle bin, reminders (from version 1.1), settings | Cannot be rebuilt. Migrated, included in backups, and never dropped to repair derived data. |

The search index is message data. It is deleted with the message.

## Data layer

The packages of `:app` under `data/`:

| Package | What it holds |
|---------|---------------|
| `model` | The values shared by the others |
| `store` | Android's side: the message store, SIMs, contacts and other facts of the phone |
| `db` | Opening the two databases, damage, and the keeper |
| `derived`, `user` | The tables of `derived.db` and `user.db` |
| `settings` | The two DataStore files |
| `identity` | Fingerprints, exact prints, sender and chat keys |
| `decisions` | Writing the person's decisions and applying them |
| `sync` | First import, staying in step, sorting again, what is done at a start, matching notes, writing rows |
| `search` | Preparing text for the index and typed words for a look-up |
| `repository` | The interfaces screens will use: lists, decisions, search |

- **The keeper** (`DatabaseKeeper`) is the only way to a database. It opens them, hands them out for one turn at a time and replaces a damaged one.
- **One writer lock** covers everything that writes `derived.db`. The order is the lock, then `user.db`, then `derived.db`.
- Messages reach `derived.db` through `sync`. A decision goes to `user.db` first, then the catch-up places the rows again.
- Lists and search read Android's store for which messages there are and what they say; the databases say what is known about them. See the [data model](data-model.md).

## Messaging

The packages of `:app` under `messaging/`:

| Package | What it holds |
|---------|---------------|
| `receive` | The receivers, saving, held messages and the reserve, the alert floor and missed alerts, what runs at a start |
| `alert` | Deciding, building and posting alerts, the alert snapshot, the buttons |
| `send` | Sending SMS, results, drafts, retries, quick reply |
| `mms`, `mms/pdu` | Picture messages: notices, download, sending, and reading and writing their format |
| `hand` | What happens when the app ends after an error: the message in hand goes first, and the reduced state |

They are put together in `di/`. A part reaches Android through an interface, so that it is tested with a fake.

## Backup, restore and removal

| Package of `:app` | What it holds |
|---------|---------------|
| `backup` | What the phone holds, as the records of a backup or an export, and the locks of the long work |
| `backup/file` | The backup file: header, cipher, passphrase, records, and reading it as a file from a stranger |
| `backup/run` | Making a backup: the weekly job, the folder, writing, reading back, which files to keep, the alerts |
| `backup/restore` | Counting, adding what is missing, merging decisions, going on after an end |
| `backup/xml` | Writing and reading the XML file |
| `removal` | "Delete forever", emptying the recycle bin, and "Delete old codes" |

- **Receiving takes none of their locks.** The order of the locks is removal, restore, backup, then those of sending and downloading, then the writer lock and the databases.
- **The decision lock** (`DecisionLock`) makes a decision of the person come wholly before the delete of a message or after it. It is the innermost lock.
- Each is an operation in `user.db` with a state, so that the next start goes on with it, or takes back what it left. The start steps run in this order: removals, restore, backup.
- A backup counts only once it was read back. A restore reads a backup and an XML file through the same interface, as records.
- A message removed for good, by "Delete forever" or from the recycle bin, goes only through `RemovingStore`, one at a time, and only when the row is still the one that was looked at.

See [backup file](data-model.md#backup-file) and the sections after it.

## Design system

The design source is `design/`; `design/handoff.md` says how it behaves. The packages of `:app` under `ui/`:

| Package | What it holds |
|---------|---------------|
| `theme` | Colours, type, shapes, spacing, sizes and motion, by the names of `design/tokens/tokens.css` |
| `components` | The parts that screens are built from. They draw what they are given and report events: no repository, no clipboard, no sending |
| `brand` | The initial and colour of a sender, and the place for brand logos. No logo is bundled yet |
| `appicon` | Changing the app icon between the five theme colours |

- **Values come from the theme**, never as a literal in a component. A test reads `tokens.css` and compares every value, and another checks the contrast of every text and its background.
- **`SabSortedTheme`** takes the mode, the colour and the black page. Only the outermost one sets the system bars. Animations stop when the phone's animations are off or battery saver is on, so a component takes its motion from `MaterialTheme.motion`.
- **`TightLines` and an ellipsis do not go together:** a text that can end in "…" is clipped to its lines, which cuts the marks off Hindi letters.
- **A name or a message in a one-line place** goes through `oneLine`, or a line break hides the rest of it.
- **A type that holds text** and is handed to a component has `equals` written by hand. A data class would print the text.
- **A code is never cut.** Its button drops the word OTP, then shrinks the digits, then breaks between groups.
- **The gallery** in the debug build (Lab, "Design gallery") shows every component in every state. Its screenshot tests draw each section in light, dark, Hindi, and Hindi with large text.

## Receiving a message

1. Save it to the shared SMS store. If the app dies before that, save it from the `SMS_RECEIVED` broadcast that follows (to be proven on real phones).
2. Run a quick OTP check and show the alert.
3. Run full sorting and store the result.

An alert never waits for full sorting, a database migration or an import. The way from a received message to its alert opens no database, reads no settings or contacts and does not wait for WorkManager. Keep it so. See [receiving](data-model.md#receiving).

## Sending a message

The message is saved, then handed to Android once. The app never switches SIM silently. It never resends automatically when the result of a send is unknown. See [sending](data-model.md#sending).

**For tests only:** `di/PartsWrapper` lets a debug build stand between the app and the parts through which it reaches Android, to end the process at a chosen call. A release build has no such wrapper.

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
