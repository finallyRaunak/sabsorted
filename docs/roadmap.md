# Roadmap

SabSorted is built in small phases. Each phase ends with something that can be checked on a real phone. This page is updated as phases finish.

## Status

| Phase | What | Status |
|-------|------|--------|
| 0 | Foundation | Done |
| 1 | Requirements and data model | Drafts, corrected by the emulator part of Phase 2 |
| 2 | Proving the risky parts | In progress: tried on emulators, real phones still to come |
| 3 | Parser | Built and measured on made-up messages; used by the data layer |
| 4 | Data layer | Built and tested on emulators; no screen shows it yet |
| 5 | SMS, MMS and notifications | Built and tried on emulators with made-up messages; no screen shows it yet, real networks and phones still to come |
| 6 | Backup engine | Built and tried on emulators with made-up messages: backup, restore, XML import and export, and emptying the recycle bin; no screen shows it yet, real phones still to come |
| 7 | Design system | Built: theme, components and app icon, shown in a debug gallery; no product screen uses it yet |
| 8 | Inbox, chat and compose | Not started |
| 9 | Onboarding and first import | Not started |
| 10 | Organise and explain | Not started |
| 11 | Settings, privacy and lock | Not started |
| 12 | Backup and restore screens | Not started |
| 13 | Hardening and release | Not started |

## v1: a trustworthy inbox

**Phase 0. Foundation.** Gradle project with two modules, `:parser` (pure Kotlin) and `:app`. Two build variants: one with no Firebase at all, which is the default, and one with crash reporting. Code-quality tools and CI.

**Phase 1. Requirements and data model.** Written behaviour for each v1 feature, the database design, the backup file format, and the sorting rules. Published as drafts: [requirements](requirements-v1.md), [data model](data-model.md) and [sorting rules](sorting-rules.md). They are fixed after Phase 2.

**Phase 2. Proving the risky parts.** Small debug-only experiments with made-up messages, first on emulators, then on real phones: receiving without losing a message when the app is killed at any point, sending, picture messages, finding a backup again after a reinstall, and alert speed. Two SIMs, phone makers' own changes and real networks can only be tried on real phones.

**Phase 3. Parser.** Sender codes and their type endings, OTP detection, categories, amounts and dates, brand matching. English, Hindi and Hinglish.

**Phase 4. Data layer.** Android's shared SMS store stays the main copy. SabSorted's own database keeps derived data, which can be rebuilt, apart from the user's own decisions, which are never dropped. First import is newest first and can pause and resume.

**Phase 5. SMS, MMS and notifications.** Receive, save, alert, sort. Send with delivery states and retry, on either SIM. Picture messages. One-tap OTP copy from the alert.

**Phase 6. Backup engine.** Backup file that a passphrase can protect, weekly automatic run, restore that skips messages already present and can resume, plain XML import and export, and removing messages for good from the recycle bin.

**Phase 7. Design system.** Theme for light, dark and system. Shared components. App icon.

**Phase 8. Inbox, chat and compose.** Thread list with category tabs and chips, chat view, new message.

**Phase 9. Onboarding and first import.** Welcome, language, privacy choices, default SMS app setup, import progress, restore from a backup, battery guide.

**Phase 10. Organise and explain.** Starred, archive, recycle bin, spam and blocking, search, clean inbox. A "Why is this here?" sheet that shows which rule sorted a message and lets you fix it. A sender check card that explains the sender code.

**Phase 11. Settings, privacy and lock.** Appearance, alerts, OTP options, SIM and MMS preferences, app lock, and a privacy page that shows exactly what is and is not sent.

**Phase 12. Backup and restore screens.** Backup status, passphrase, back up now, restore.

**Phase 13. Hardening and release.** Long reliability tests of the real app, with many repeats: no message lost and no code delayed. Speed, memory and battery targets, accessibility, full-flow tests, store listing.

## After v1 (tentative)

These may change.

- **v1.1, money and dates:** bill and trip reminders, scheduled messages, accounts and transactions read from SMS, a daily summary.
- **v1.2:** home-screen widgets, custom categories and rules.
- **Later:** more Indian languages, themes, Wear OS.

## Not planned

iOS, login, ads, paid tiers, cloud AI, call log backup, budgets and manual expense entry.
