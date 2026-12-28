# Data model

Status: draft. Fixed only after the device tests of Phase 2.

This page says what SabSorted stores, where, and what happens when something goes wrong half way. The one aim above all others is that no message is ever lost. What a person sees is in [requirements-v1.md](requirements-v1.md). How a message is sorted is in [sorting-rules.md](sorting-rules.md).

Nothing described here is built yet. Choices marked **(Proposed)** are collected in [Proposed choices](#proposed-choices), and things only a real phone can show are in [To be proven in Phase 2](#to-be-proven-in-phase-2). Jobs and rules carry `DATA-number` ids, which are never reused.

Contents: [Rules](#rules-that-hold-everywhere) · [Kinds of data](#kinds-of-data) · [Message identity](#message-identity) · [Tables](#databases-and-tables) · [Sync](#keeping-in-step-with-androids-store) · [Operations](#operations) · [Receiving](#receiving) · [Picture messages](#downloading-a-picture-message) · [Sending](#sending) · [Recycle bin](#recycle-bin-and-delete-forever) · [Import and rebuild](#first-import-and-rebuild) · [Search](#search-index) · [Updates](#updates-damage-and-androids-own-backup) · [Backup file](#backup-file) · [Restore](#restore) · [XML](#xml-import-and-export)

## Rules that hold everywhere

In short: Android keeps the messages, SabSorted keeps notes about them, and when in doubt the app does nothing that cannot be undone.

| Id | Rule |
|----|------|
| `DATA-1` | Android's store is the main copy of every message. The inbox can be drawn from it alone |
| `DATA-2` | We add to or change Android's store only for something the person or the network caused |
| `DATA-3` | Every write to Android's store checks its result. An insert must return an id above 0, an update or delete must report the expected row count. Without the SMS role, writes [fail](https://android-developers.googleblog.com/2013/10/getting-your-sms-apps-ready-for-kitkat.html), and [raise no error](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android17-release/core/java/android/content/ContentProvider.java) |
| `DATA-4` | A delete runs only when Android's id and the fingerprint both still match |
| `DATA-5` | Work that must survive a crash is written down before it starts, and every step can safely run again |
| `DATA-6` | Message text never goes into logs, crash reports, exception messages, navigation routes, WorkManager inputs or `toString()`. Only ids are passed |
| `DATA-7` | All times are stored in UTC milliseconds. "Today" is worked out from the phone's time zone when shown |
| `DATA-8` | Missing is not zero. An unknown value is stored as empty (null), never `0` or a text fragment |

## Kinds of data

There are five kinds. They differ in who may delete them and what a repair may do.

| Kind | What is in it | Where it lives | Who may delete it | A repair may | An app update may |
|------|---------------|----------------|-------------------|--------------|-------------------|
| Android's store | SMS, MMS, parts, threads | Android's telephony provider | The person (through us or another SMS app), and Android | Nothing. We never "clean" it | Nothing |
| Derived data | Category, reason, tags, warnings, extracted values, sender match, search index | `derived.db` | The app, at any time | Delete it all and rebuild | Migrate, or delete and rebuild |
| User decisions | Star, archive, pin, mute, correction, bin entry, "Not spam", blocked and trusted senders, spam rules, category order, settings | `user.db`, and DataStore for settings and category order | Only the person | Never delete. A damaged file is set aside and kept | Migrate only |
| Operations | Work in progress, drafts, held incoming messages | `user.db`, and small files | The app, when the work is finished | Never delete unfinished work | Migrate only |
| Phone-only state | Consent, app lock switch, backup folder grant, wrapped backup key, import position, SIM choice per chat | DataStore file `phone_state`, `user.db` (SIM choice), `derived.db` (import position) | The app, or the person | Fall back to the safe value: consent not given, ask again | Migrate |

Message text also sits in the search index, in drafts and in a held incoming message. Those copies are deleted with the message.

## Message identity

SabSorted needs to know which of its notes belongs to which message. Android gives each message a number, but that number is not enough on its own: it can be used again after a delete, and another app or a phone transfer can change it. So a second check, a fingerprint of the content, is stored beside it.

### The three parts

| Part | Meaning |
|------|---------|
| `kind` | `SMS` or `MMS`. They are [separate tables with separate numbers](https://android.googlesource.com/platform/packages/providers/TelephonyProvider/+/refs/heads/android17-release/src/com/android/providers/telephony/MmsSmsDatabaseHelper.java) |
| `provider_id` | Android's `_id`. The SMS table has no auto-increment, so [an id can be reused](https://www.sqlite.org/autoinc.html) |
| `fingerprint` | SHA-256 over the fields below |

### Fingerprint fields (`DATA-9`)

Each field is written with its length in front, so that two different messages cannot produce the same bytes. A version number comes first, so the recipe can change later: an old fingerprint is then recalculated from the message, never compared across versions.

| Field | SMS | MMS |
|-------|-----|-----|
| Recipe version | yes | yes |
| Direction | in, or out | in, or out |
| Address | the sender or recipient | incoming: the From address only. Outgoing: all To, Cc and Bcc addresses, sorted |
| Time | `date` in milliseconds, cut down to whole seconds | `date`, which is [already in seconds](https://android.googlesource.com/platform/packages/services/Mms/+/refs/heads/android17-release/src/com/android/mms/service/DownloadRequest.java) |
| Text | `body`, byte for byte | all `text/plain` parts joined in part order |
| Attachments | none | for every other part except the layout (SMIL) part: content type, byte length, SHA-256 of the bytes. The list is sorted by hash |

- **Address form.** An address made only of digits, spaces, `+`, `-`, `(` and `)` is reduced to its digits, and to the last 10 when longer **(Proposed)**. Anything else is trimmed and upper-cased.
- **Direction, not box.** A message moving from "sending" to "sent" or "failed" keeps its fingerprint.
- **Not used:** `_id`, thread id, SIM, read state, `date_sent`. All can differ after a transfer or a restore.
- **A picture message not yet downloaded** has no content. Its fingerprint uses the sender, the time, the transaction id and the announced size.

### Matching a note to a message (`DATA-10`)

| Case | What happens |
|------|--------------|
| Row at (`kind`, `provider_id`) has the same fingerprint | Match |
| Row is missing, or has another fingerprint | **The fingerprint wins.** The id is not trusted. Search that `kind` for the fingerprint |
| Fingerprint found once | Point the note at the new id |
| Found several times | Prefer the same time in milliseconds, then the lowest id not already claimed. One note goes to one message |
| Not found | Keep the note, set `unmatched_since`, apply it to nothing, try again after the next sync or restore |

When id and fingerprint disagree, **no delete runs** in that pass, for that message. The note is re-pointed and waits.

**A bin entry is matched more strictly**, because it can lead to a delete. It stores `identical_count`, the number of messages with its fingerprint when it was binned. It is re-pointed only if at least that many still exist. With fewer, the missing one may be the binned one, so the entry stays unmatched and nothing is hidden or deleted.

### Identical messages

Two real messages with the same sender, text and time stay two. Matching and restore **count** messages per fingerprint and never collapse them. Android itself drops an exact network repeat for [about an hour](https://android.googlesource.com/platform/frameworks/opt/telephony/+/refs/heads/android17-release/src/java/com/android/internal/telephony/InboundSmsHandler.java); later repeats reach the app and are kept.

### Sender and chat keys

| Key | How it is made | Used by |
|-----|----------------|---------|
| `sender_key` | The address form above. For a `BUSINESS_HEADER`, the two operator letters and their hyphen are dropped and the ending is kept, so a rule follows a business across operators but blocking its `-P` messages does not block its `-T` messages **(Proposed)** | Sender lists, sender corrections |
| `chat_key` | All other parties of the chat, in address form, sorted | Pin, SIM choice, drafts. Android's thread id is not portable |

## Databases and tables

There are **two Room databases** **(Proposed)**. `derived.db` can be thrown away and rebuilt. `user.db` holds what cannot be rebuilt. One database would be simpler to query, but then a failed migration or a damaged search index could take the person's decisions down with it, and "wipe and rebuild" would need care in every table. Settings are in DataStore. The alert path opens neither database (see [the alert snapshot](#the-alert-snapshot)).

The cost of two databases: the effective category and placement are copied into `derived.db` so that lists can page. `user.db` is always the truth, and `DATA-11` repairs the copy.

### `derived.db`

**`message`**: one row per message in Android's store.

| Column | Meaning |
|--------|---------|
| `row_id` | Primary key, also the search index row |
| `kind`, `provider_id` | Unique together |
| `fingerprint` | As above |
| `thread_id`, `chat_key`, `sender_key` | Grouping |
| `date_ms`, `box`, `is_read`, `sim_sub_id` | Copied from Android's store |
| `sender_kind`, `message_type`, `sender_check`, `brand_id` | Sender match |
| `rule_category`, `rule_reason`, `rule_spam` | What the rules said |
| `category`, `reason`, `placement` | The effective result after user decisions. `category` is empty until sorted |
| `tags`, `warnings` | Names from [sorting-rules.md](sorting-rules.md) |
| `rule_version`, `sorted_at` | Which rules made this |

Indexes: unique (`kind`, `provider_id`); (`placement`, `category`, `date_ms`); (`placement`, `thread_id`, `date_ms`); (`fingerprint`); (`sender_key`); (`rule_version`, `date_ms`).

**`extracted_value`**: codes, amounts, payees and dates found in a message.

| Column | Meaning |
|--------|---------|
| `row_id`, `name`, `position` | Primary key. `position` allows two codes in one message |
| `text_value`, `number_value`, `time_ms` | One is filled. Amounts are whole paise |
| `expires_at` | For codes |

**`search_index`**: full-text table, see [Search index](#search-index).

**`sync_state`**: `key`, `value`. Highest ids seen, import position, `applied_change`.

### `user.db`

Rows in the decision tables are cleared or marked removed, not deleted, when the person undoes something. Each write takes the next number in `change_seq`, so the copy in `derived.db` can catch up (`DATA-11`: at start, apply every change above `applied_change`).

| Table | Columns | Key and indexes |
|-------|---------|-----------------|
| `message_decision` | `id`, `kind`, `provider_id`, `fingerprint`, `date_ms`, `starred_at`, `archived_at`, `bin_at`, `identical_count`, `corrected_category`, `not_spam_at`, `marked_spam_at`, `unmatched_since`, `change_seq` | key `id`; unique (`kind`, `provider_id`); index `fingerprint`, `bin_at`, `change_seq` |
| `chat_decision` | `chat_key`, `pinned_at`, `change_seq` | key `chat_key` |
| `sender_rule` | `sender_key`, `list` (`BLOCKED`, `TRUSTED`, `MUTED`), `created_at`, `removed_at`, `change_seq` | key (`sender_key`, `list`) |
| `sender_correction` | `sender_key`, `category`, `created_at`, `removed_at`, `change_seq` | key `sender_key` |
| `spam_rule` | `id`, `rule_type`, `value`, `created_at`, `removed_at`, `change_seq` | key `id` |
| `operation` | `id`, `type`, `state`, `created_at`, `updated_at`, `attempts`, `next_try_at`, `error_code` | key `id`; index (`state`, `type`) |
| `send` | `id`, `operation_id`, `chat_key`, `recipient`, `kind`, `provider_id`, `fingerprint`, `body`, `message_date_ms`, `sim_slot`, `sim_sub_id`, `state`, `attempt`, `part_count`, `undo_until`, `handed_at`, `pdu_file` | key `id`; index `state`, (`kind`, `provider_id`) |
| `send_part` | `send_id`, `attempt`, `part_index`, `sent_result`, `sent_error`, `delivery_result` | key (`send_id`, `attempt`, `part_index`) |
| `draft` | `chat_key`, `body`, `attachment_files`, `sim_slot`, `updated_at` | key `chat_key` |
| `mms_download` | `operation_id`, `provider_id`, `transaction_id`, `state`, `expires_at`, `pdu_file`, `new_provider_id` | key `operation_id`; unique `transaction_id` |
| `delete_item` | `operation_id`, `decision_id`, `kind`, `provider_id`, `fingerprint`, `started`, `done` | key (`operation_id`, `decision_id`) |
| `restore_state` | `operation_id`, `file_uri`, `header_hash`, `wrapped_key`, `writing_mms_id`, `added`, `skipped` | key `operation_id` |
| `backup_file` | `name`, `uri`, `created_at`, `message_count`, `verified_at` | key `uri` |
| `chat_sim` | `chat_key`, `sim_slot`, `sim_sub_id` | key `chat_key` |

`send.body` is empty once Android's store holds the row and the result is final.

### Effective placement (`DATA-12`)

One placement per message, first match wins: `BIN` (`bin_at` set), `BLOCKED` (sender on the blocked list), `SPAM` (marked by the person, or a spam rule, or `rule_spam` without "Not spam" and without a trusted sender), `ARCHIVE` (`archived_at` set), `INBOX`. The category is `corrected_category`, else the sender correction, else `rule_category`. Leaving spam returns a message to its category. Archiving a chat marks each message now in it, so a new message arrives in the inbox **(Proposed)**.

## Keeping in step with Android's store

Other apps, and Android, can change messages while SabSorted is not running. The app catches up when it wakes. It never polls and keeps no permanent service.

| Trigger (`DATA-13`) | Notes |
|---------|-------|
| App opened or resumed | Always |
| A message received or sent | Just that message |
| Another app changed messages | The default app is [told by a broadcast](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android17-release/core/java/android/provider/Telephony.java) (`ACTION_EXTERNAL_PROVIDER_CHANGE`) |
| While the app is on screen | A [content observer](https://developer.android.com/reference/android/database/ContentObserver) |
| SMS role regained | [Broadcast](https://developer.android.com/reference/android/provider/Telephony.Sms.Intents), and the role is checked on every resume anyway |

| Change | How it is found | What happens |
|--------|-----------------|--------------|
| New row | `_id` above the marker, per kind | Insert into `message`, sort |
| Reused or changed row | A light pass over `_id`, `date`, box and read state, page by page | A row whose date differs is a different message: recalculate, re-sort, re-match notes |
| Read or box changed | Same pass | Update the copy |
| Row gone | Same pass | Delete its `message`, extracted values and index rows. Decisions stay, marked unmatched |

The new-row marker alone is not enough, because a reused id can sit below it. The light pass runs after an outside change and when the app is opened **(Proposed)**.

**`DATA-14`: absence proves nothing without the role.** Nothing is removed from any table if the role is not held, a query failed, or it returned no cursor. Without the role Android hides drafts, failed and waiting messages ([source](https://android.googlesource.com/platform/packages/providers/TelephonyProvider/+/refs/heads/android17-release/src/com/android/providers/telephony/ProviderUtil.java)), and Android 17 [delays one-time codes](https://developer.android.com/about/versions/17/behavior-changes-17) from most apps other than the default one for three hours.

### Role lost and regained

| Moment | What happens |
|--------|--------------|
| Role lost | Android may [stop the app](https://android.googlesource.com/platform/packages/modules/Permission/+/refs/heads/android17-release/PermissionController/role-controller/java/com/android/role/controller/model/Role.java). On next start: no sending, purging, restoring or backing up. Those operations become `PAUSED`. Unfinished sends follow [Sending](#sending) |
| Role regained | Set the alert floor to now, run a full light pass, resume paused operations. If anything was read while we were not the default, read it again once the three hours have passed |

## Operations

An operation is a piece of work that must not be half done. It is written to `user.db` before it starts, except on the receive path, where Android's store or a small file comes first.

| Operation | States used | Recovery in one line |
|-----------|-------------|----------------------|
| `INCOMING_HOLD` | `WAITING`, `RUNNING`, `DONE` | The file is the record. Retry until Android's store has the message |
| `MMS_DOWNLOAD` | all | The row in Android's store is the record. Fetch again if the result was lost |
| `SEND` | `RUNNING`, `DONE`, `FAILED` | Never hand a message to Android again by itself |
| `DELETE_FOREVER` | all | Check identity again, then continue |
| `RESTORE` | all | Count again, add only what is missing |
| `BACKUP` | all | Throw away the unverified file, start again |
| `FIRST_IMPORT` | all | Continue from the saved position |
| `REBUILD` | all | Continue with rows still on the old version |

States are `WAITING`, `RUNNING`, `PAUSED`, `DONE`, `FAILED`. A `RUNNING` operation found at start was interrupted and is resumed as the tables below say.

**When is "the next start"?** The next SMS or MMS, the person opening the app, the phone finishing a restart, the app being updated, or a scheduled job. Until one of these, interrupted work waits.

## Receiving

A new message is first put in Android's store. Then the person is alerted. Only then is it sorted.

### Why the store write comes first

Android does not hand an SMS over a second time if the app dies while receiving it: the delivery is [marked failed and Android drops its own copy](https://android.googlesource.com/platform/frameworks/opt/telephony/+/refs/heads/android17-release/src/java/com/android/internal/telephony/InboundSmsHandler.java). So **`DATA-15`: nothing that can fail runs before the write.** No database of ours, no migration, no settings read, no contact lookup, and an application start that does no work of its own.

The short gap between Android handing over the message and our write finishing **cannot be closed by the app**. A crash or a forced stop in that gap loses the message. It is kept as small as possible, and measured in Phase 2.

### SMS steps (`DATA-16`)

| Step | What happens | Saved before it | If the app dies here | Next start |
|------|--------------|-----------------|----------------------|------------|
| 1 | Join the parts of the message and insert it: inbox, `read`=0, `seen`=0, `date`=now, `date_sent` from the network, SIM, thread | nothing | Lost. This is the gap above | Nothing to find |
| 2 | Read the alert snapshot, run the quick code check, post the alert | the row in Android's store | Message is safe, not alerted | `DATA-18` alerts it |
| 3 | Set `seen`=1 on the row. If the phone does not allow the alert, leave it 0 | row and alert | Alert shown, row still `seen`=0 | `DATA-18` posts under the same notification id. An alert still showing is updated silently; one already dismissed shows once more |
| 4 | Full sorting, write `message`, extracted values and index | row | Message shows in All, unsorted | The light pass finds it and sorts it |

- Steps 2 to 4 run inside the time a broadcast receiver is allowed, about [10 seconds](https://developer.android.com/develop/background-work/background-tasks/broadcasts). Step 4 is handed to background work, with ids only, when it cannot finish or a database is not ready.
- **The alert waits for nothing:** not sorting, not a migration, not an import.
- If full sorting then places the message in `SPAM`, the alert already posted is withdrawn **(Proposed)**. A message with a code is never treated this way.
- The same message can arrive twice after a power cut, because Android [redelivers what it had not finished](https://android.googlesource.com/platform/frameworks/opt/telephony/+/refs/heads/android17-release/src/java/com/android/internal/telephony/SmsBroadcastUndelivered.java). Both rows are kept, because a duplicate is better than a loss. After step 1, if an identical row (sender, text, `date_sent`) already has `seen`=1, the new one gets no alert **(Proposed)**.
- Before the first unlock after a restart, Android [holds messages back](https://android.googlesource.com/platform/frameworks/opt/telephony/+/refs/heads/android17-release/src/java/com/android/internal/telephony/InboundSmsHandler.java) and shows its own generic alert. We alert after unlock.
- When storage is completely full, Android [refuses the SMS to the network](https://android.googlesource.com/platform/frameworks/opt/telephony/+/refs/heads/android17-release/src/java/com/android/internal/telephony/gsm/GsmInboundSmsHandler.java) before any app sees it.
- A class 0 ("flash") message is saved like any other, and a "replace" type message is saved as a new row and never overwrites one **(Proposed)**.
- We never add to Android's system block list, because Android [deletes those messages before any app sees them](https://developer.android.com/reference/android/provider/BlockedNumberContract). Our blocked list is our own.

### The alert snapshot

`alert_state` is a small file in the app's private storage (`DATA-17`). It holds what the alert needs: a format version, the blocked and muted sender keys, the alert settings and the **alert floor** (the time from which missed alerts count). It holds no message text. It is replaced whole, by writing a new file and renaming it.

- **If it is missing, unreadable or from a newer version: alert**, with sound, and hide the content on the lock screen.
- It is a copy of `user.db` and the settings, rewritten at every start once they are ready.
- Write order, so that a crash always errs towards alerting. **Adding** to blocked or muted: database first, then file. **Removing**: file first, then database.

### A message saved but never alerted (`DATA-18`)

At every start, once any incoming message in hand has been stored, look in Android's store for incoming rows that match **all** of these:

| Condition | Why |
|-----------|-----|
| `seen`=0 and `read`=0 | No alert was recorded and nobody opened it |
| Arrived after the alert floor | Messages from before we became the default, or from before the first import, never alert |
| Arrived in the last 24 hours **(Proposed)** | An old backlog must not ring |

Each match is alerted and marked `seen`. More than five together give one summary alert, except that a message with a code always gets its own **(Proposed)**. Other unseen rows are marked `seen` without an alert and stay unread.

- The alert floor is set when the app becomes, or again becomes, the default SMS app. If the file holding it was lost, this check uses the last 24 hours alone, then writes a new floor.
- Restored rows are written with `seen`=1, so a restore never rings.
- Import writes nothing to Android's store, and the floor already covers old rows.

### When Android's store refuses the message (`DATA-19`, `INCOMING_HOLD`)

| Step | What happens | If the app dies here | Next start |
|------|--------------|----------------------|------------|
| 1 | The insert fails or returns id 0 | Lost, same gap as above | Nothing to find |
| 2 | Write sender, text, both times and SIM to one file under `incoming_hold/`, by write and rename | A complete file, or none | A complete file is retried |
| 3 | Alert, mark the file as alerted, and show the message in the app from the file | File is safe | Alert again if not marked |
| 4 | Retry the insert, on a growing delay and at every start. Use the arrival time saved in the file, and set `seen`=1 if already alerted | Maybe inserted, file still there | **First look for a row with the same sender, text and arrival time to the millisecond.** If present, do not insert again |
| 5 | Delete the file | Both exist | Step 4 finds the row and deletes the file |

If the file cannot be written either (for example, storage is full), the alert is still posted with the full text. It is then the last copy, and the app says so. It is lost if dismissed or if the phone restarts; nothing better is available.

## Downloading a picture message

First a short notice arrives that a picture message is waiting. The app saves the notice, then fetches the message. The app must [store picture messages itself](https://android.googlesource.com/platform/packages/services/Mms/+/refs/heads/android17-release/src/com/android/mms/service/MmsService.java).

Incoming states: `MMS_WAITING`, `MMS_DOWNLOADING`, `MMS_READY`, `MMS_FAILED`, `MMS_EXPIRED`.

| Step (`DATA-20`) | What happens | Saved before it | If the app dies here | Next start |
|------|--------------|-----------------|----------------------|------------|
| 1 | Insert the notice into Android's store, `seen`=0. If refused, hold it as in `DATA-19` | nothing | Lost, same gap as SMS | Nothing to find |
| 2 | Alert, set `seen` | the notice row | Safe | `DATA-18` |
| 3 | Create the operation, `MMS_WAITING` | notice row | Notice with no operation | The light pass creates one |
| 4 | Mark `MMS_DOWNLOADING` and [ask Android to fetch](https://developer.android.com/reference/android/telephony/SmsManager) into a private file | operation | Android may finish without us | If the file is complete, use it. If nothing after 10 minutes or a restart, back to `MMS_WAITING` |
| 5 | Write the message (with the notice's `seen` value), its addresses and parts to Android's store, recording `new_provider_id` first thing after the first row | the fetched file | A half-written message | If the row at `new_provider_id` carries this transaction id and is incomplete, delete it and write again from the file |
| 6 | Move any decisions from the notice to the new id and fingerprint, delete the notice (identity checked), delete the file, `MMS_READY` | complete message | Notice and message both exist | Find the complete message by transaction id, finish step 6. No second alert |

- A crash between the first row of step 5 and recording its id leaves a row without parts. It is found by the transaction id and rewritten.
- The fetched file is deleted only after step 6, and lives in app storage, not the cache.
- A failed fetch becomes `MMS_FAILED` and is retried on a growing delay or by hand. Past the notice's expiry it becomes `MMS_EXPIRED`. The notice stays visible in both cases.
- When automatic download is off, including while roaming, it stays `MMS_WAITING`.

## Sending

Before anything is given to Android, the message is saved, so a crash shows "Not sent" or "Not sure if sent" and never sends it a second time. Android [does not save what the default SMS app sends](https://android-developers.googleblog.com/2013/10/getting-your-sms-apps-ready-for-kitkat.html), so we write every row.

### Drafts

Drafts are kept in the `draft` table, one per chat, saved shortly after typing stops and when the screen is left **(Proposed)**. They are not written to Android's store, so losing the role cannot hide them from us, and they are not in backups. A draft left in Android's store by another app is shown; editing it copies it into `draft`, and the old row is removed when the draft is sent or cleared (identity checked).

### States

| State | Meaning | Box in Android's store |
|-------|---------|------------------------|
| `DRAFT` | Text in the box | none |
| `UNDO_WAIT` | Undo time running | failed |
| `SENDING` | Handed to Android | outbox |
| `SENT` | Every part accepted by the network | sent |
| `DELIVERED` | Delivery report for every part | sent |
| `FAILED` | A definite failure | failed |
| `UNKNOWN` | No result, or parts disagree | failed, so that [no other app treats it as waiting](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android17-release/core/java/android/provider/Telephony.java) |

The "queued" box is never used.

### Steps (`DATA-21`)

| Step | What happens | Saved before it | If the app dies here | Next start |
|------|--------------|-----------------|----------------------|------------|
| 1 | In one transaction: create `send` as `UNDO_WAIT` with text, SIM, `message_date_ms` and fingerprint, and delete the draft | the draft | Either a draft or a send, never neither | Draft, or step 2 |
| 2 | Insert the row in Android's store as failed, using `message_date_ms`. Record its id | `send` | Row may exist without its id saved | Look for a row with that fingerprint and exact date that no other `send` claims. Insert only if absent. State becomes `FAILED` ("Not sent") |
| 3 | Wait for the undo time (none when undo is off) | `send`, row | Nothing was sent | `FAILED`. It is never sent by itself |
| 4 | Check the role and that the chosen SIM is present | | | |
| 5 | Commit `SENDING` and `handed_at`, then set the row to outbox | the above | We cannot know if it was handed over | `UNKNOWN` after the wait below. Never resent |
| 6 | Divide into parts and call [`sendMultipartTextMessage`](https://developer.android.com/reference/android/telephony/SmsManager), one result request per part | `SENDING` | Android [carries on sending](https://android.googlesource.com/platform/frameworks/opt/telephony/+/refs/heads/android17-release/src/java/com/android/internal/telephony/SMSDispatcher.java) and reports to us later | Results are recorded when they arrive |
| 7 | Record each part result in `send_part` | | Result delivered but not stored | `UNKNOWN` after the wait |
| 8 | Work out the state, update `send` and then the row's box | all part results | State and box disagree | Rewrite the box from `send` |

If the insert in step 2 is refused, nothing is sent: the text goes back to the draft and the person is told.

**Undo** during step 3: in one transaction put the text back in `draft` and set the send to `DRAFT`, then delete the store row (identity checked). A crash in between leaves a `DRAFT` send with a row; the next start deletes the row.

### Results

- Each result request is an explicit `PendingIntent`, marked [mutable](https://developer.android.com/reference/android/app/PendingIntent) so Android can add the error code, and carries send id, attempt and part number. A result for an old attempt is stored under that attempt.
- All parts accepted: `SENT`. All failed: `FAILED`. A mix: `UNKNOWN`.
- **No result** within 10 minutes of `handed_at`, or a phone restart: `UNKNOWN` **(Proposed)**. This is checked at each start and by one delayed job, not by polling.
- **Late results** still count. `UNKNOWN` can become `SENT` or `FAILED` when every part has answered.
- Delivery reports, when switched on, fill `delivery_result`; all parts gives `DELIVERED`. A missing report changes nothing.
- Part limits differ by script, so parts are [counted by Android](https://developer.android.com/reference/android/telephony/SmsMessage), never by counting characters.

### SIM and retry

- The send uses the [chosen SIM](https://developer.android.com/reference/android/telephony/SmsManager). If it is gone at step 4, the send is `FAILED`, the message stays, and the person chooses again. **The app never switches SIM by itself.**
- `sim_sub_id` identifies a SIM on this phone only.
- "Try again" is always the person's act. It reuses the same row (a failed row left by another app first gets a `send` record), raises `attempt` and starts at step 4. From `UNKNOWN` the person is warned it may arrive twice.
- A group message sent as separate SMS is one `send` per recipient, each with its own state.

### Picture and group messages

The same states and steps apply. The message and its parts are written to Android's store in step 2 (a half-written one is rewritten, as in `DATA-20`), the encoded message goes to a private file, and `sendMultimediaMessage` replaces step 6. One result covers the whole message. The file is deleted when the state is final.

## Recycle bin and Delete forever

Deleting moves a message to the recycle bin. It is **not copied**: it stays in Android's store and SabSorted hides it. Other SMS apps can still see it, and it comes back if SabSorted is uninstalled. It is removed for real when its time is up or the person chooses "Delete forever".

Moving to the bin sets `bin_at`. Taking it out clears `bin_at`. The time limit is worked out from `bin_at` and the current setting. Due messages are removed when the app is opened and by the weekly job.

### `DELETE_FOREVER` steps (`DATA-22`)

| Step | What happens | Saved before it | If the app dies here | Next start |
|------|--------------|-----------------|----------------------|------------|
| 1 | Create the operation and its `delete_item` rows in one transaction. Needs the role | the bin entries | All or nothing | Resume |
| 2 | For each item: is `bin_at` still set? Does the row at (`kind`, `provider_id`) still have this fingerprint? | items | Nothing changed | Check again |
| 3 | Commit `started`. Delete the row, with its date (and for SMS its text) in the same selection, so a reused id cannot match. Require exactly one row | `started` | Row gone or still there, notes remain | `started` and no matching row at that id: go to step 4, **without searching by fingerprint**, so an identical twin is never taken for it. Row still there: step 2 |
| 4 | Remove its `message`, extracted values, index rows, notification and code, then its decision row. Mark the item done | row gone | Partly cleaned | Repeating each removal is harmless |

- Mismatch at step 2: **no delete**. Look for the fingerprint, re-point the entry, leave it in the bin for a later run.
- Restored from the bin while paused: the item is dropped.
- Without the role: `PAUSED`.

| After "Delete forever" | State |
|------------------------|-------|
| Android's store | Removed |
| Search index, extracted values, tags | Removed |
| Decisions about that message | Removed |
| Sender lists and sender corrections | Kept, they belong to the sender |
| New backups | Do not contain it |
| Older backup files | Still contain it until rotated out, and a restore would bring it back |

A message still in the bin **is** in backups, together with its bin entry.

## First import and rebuild

Import reads the messages already on the phone so they can be sorted and searched. It changes nothing in Android's store.

| Step (`DATA-23`, `FIRST_IMPORT`) | If the app dies here | Next start |
|------|----------------------|------------|
| Note the highest SMS and MMS ids, so new arrivals are handled by [sync](#keeping-in-step-with-androids-store) | Start again | Start again |
| Read a page of 500, newest first by time | Page not saved | Read it again |
| In one `derived.db` transaction: insert or update rows by (`kind`, `provider_id`), with sort results and index, and save the position | All of the page or none | Continue from the position |
| Mark `DONE` | Position at the end | Finds no more pages |

A message that cannot be sorted is stored with `GENERAL` and `SORTING_FAILED`, and the import goes on. The inbox shows messages not yet imported straight from Android's store.

### Rebuild after a rule update (`DATA-24`, `REBUILD`)

| Step | If the app dies here | Next start |
|------|----------------------|------------|
| Select rows with an older `rule_version`, newest first, a batch at a time | Nothing changed | Select again |
| Sort the batch, then replace each row's result, extracted values and index in one transaction | The old result stays for rows not yet replaced | The rest are still on the old version |
| Apply user decisions on top, in the same transaction | | Corrections are never lost: they live in `user.db` |

The old result stays visible until the new one replaces it. A rebuild never alerts and never writes to Android's store.

## Search index

The index makes search fast. It is a copy of message text, so it follows the message and goes when the message goes (`DATA-25`).

| Topic | Rule |
|-------|------|
| Table | `search_index`, a Room full-text ([FTS4](https://www.sqlite.org/fts3.html)) table with columns `body`, `sender`, `extra`, one row per `message.row_id` |
| Contents | Message text, the sender address and shown name, and in `extra` the extracted amounts, dates and payee |
| Scripts | English and Hindi. Text is prepared in our own code: Unicode normalised, lower-cased, punctuation (including the Devanagari full stop) turned into spaces. The `simple` tokenizer then keeps Hindi vowel marks inside their word **(Proposed)** |
| Digits | Devanagari digits are stored also as 0 to 9. `1,23,456` is stored also as `123456`. A masked account such as `XX1234` is stored also as `1234`. The search words are prepared the same way |
| Prefix | Typing the start of a word matches |
| Binned, spam, blocked | Stay indexed. Search filters by `placement` |
| Removal | Rows are deleted in the same transaction as their `message` row. The database runs with [`secure_delete`](https://www.sqlite.org/pragma.html#pragma_secure_delete), and the index is merged after deletes so removed words do not linger in old segments |
| Repair | The index can be rebuilt from Android's store at any time |

## Updates, damage and Android's own backup

### Migration rules (`DATA-26`)

| Data | On an app update | If damaged |
|------|------------------|------------|
| `derived.db` | Migrate, or delete and rebuild | Delete and rebuild. Receiving and decisions are unaffected |
| `user.db` | An explicit migration for every step, tested from every released version. Never a destructive fallback, also not on a downgrade | **Never deleted.** Android's [default corruption handling deletes the file](https://developer.android.com/reference/androidx/sqlite/db/SupportSQLiteOpenHelper.Callback), so it is replaced: set the file aside, keep it, tell the person, offer a restore |
| DataStore settings | Add keys; unknown keys are kept; missing means default | Use defaults and tell the person |
| `phone_state` | Same | Consent counts as not given, ask again for the folder |
| `alert_state`, held files | Versioned. A newer version of `alert_state` means alert. A held file is never discarded for its version | Held file kept and shown as unreadable |

While `user.db` is migrating or unavailable, actions that change it wait. Receiving and alerts do not.

### Android's cloud backup

All of SabSorted's files are excluded from [Android's cloud backup and device-to-device transfer](https://developer.android.com/identity/data/autobackup): databases, index, DataStore, held messages and temporary files (`DATA-27`). This does not cover Android's own SMS store, which the phone's backup settings may copy.

## Backup file

A backup is one encrypted file that can be opened on another phone with the passphrase.

| Item | Value |
|------|-------|
| Folder | `Documents/SabSorted/`, or a folder the person picks once. After a reinstall the folder [must be picked again](https://developer.android.com/training/data-storage/shared/media). Android 8 and 9 need [storage permission](https://developer.android.com/training/data-storage) to write there |
| Name | `sabsorted-backup-YYYY-MM-DD-HHmm.ssbak`, in the phone's local time. A name is never overwritten |
| Kept | The last two verified backups |

### Libraries

Encryption and key derivation come from established libraries. No cipher of our own. Versions were read from Maven Central in December 2026 and are looked up again when added.

| Library | Version | Licence | Role and reason |
|---------|---------|---------|-----------------|
| [Tink](https://developers.google.com/tink/streaming-aead) `com.google.crypto.tink:tink-android` | 1.24.0 | [Apache-2.0](https://repo1.maven.org/maven2/com/google/crypto/tink/tink-android/1.24.0/tink-android-1.24.0.pom) | **Proposed** for encryption: authenticated encryption of a stream in pieces, with a marked last piece. No passphrase derivation of its own |
| [Bouncy Castle](https://www.bouncycastle.org/) `org.bouncycastle:bcprov-jdk18on` | 1.87 | [MIT style](https://www.bouncycastle.org/about/license/) | **Proposed** for Argon2id: pure Java, so one build for every phone and no native code |
| argon2kt `com.lambdapioneer.argon2kt:argon2kt` | 1.6.0 | [MIT](https://repo1.maven.org/maven2/com/lambdapioneer/argon2kt/argon2kt/1.6.0/argon2kt-1.6.0.pom) | Alternative for Argon2id: faster native code, but native binaries and a last release in 2024 |
| lazysodium `com.goterl:lazysodium-android` | 5.2.0 | [MPL-2.0](https://repo1.maven.org/maven2/com/goterl/lazysodium-android/5.2.0/lazysodium-android-5.2.0.pom) | Alternative for both, through libsodium. Native code and a wrapper to keep current |

All three licences are [compatible with GPL-3.0](https://www.gnu.org/licenses/license-list.html).

### Key (`DATA-28`)

| Item | Value |
|------|-------|
| Passphrase | At least 8 characters **(Proposed)**, Unicode NFC normalised, then UTF-8, so the same Hindi passphrase works on any keyboard |
| Derivation | [Argon2id](https://www.rfc-editor.org/rfc/rfc9106.html), 64 MiB memory, 3 passes, 4 lanes, 16-byte random salt, 32-byte key **(Proposed)**. This is the RFC's second recommended setting |
| On the phone | The passphrase is not stored. The derived key, salt and settings are stored together, the key wrapped by an [Android Keystore](https://developer.android.com/privacy-and-security/keystore) key that needs no unlock prompt, so weekly backups run alone |
| Wrapped key unreadable | Ask for the passphrase again |
| New phone | The passphrase alone is enough. Nothing from the old phone is needed |
| Lost passphrase | The files cannot be opened by anyone |

**Changing the passphrase:** make a new salt and key, replace the stored set in one write, then back up at once. A crash before the write keeps the old set; after it, the new one. Older files still need the old passphrase until they rotate out.

### Layout

```text
header (readable)  |  encrypted stream of [ gzip of [ records ] ]
```

| Header field | Content |
|--------------|---------|
| `magic` | the 5 bytes `SSBAK` |
| `format_version` | 1 |
| `header_length` | at most 4 KiB |
| `kdf`, `kdf_version` | Argon2id, 0x13 |
| `memory_kib`, `iterations`, `lanes`, `salt` | derivation settings |
| `cipher` | Tink [AES-GCM-HKDF streaming](https://developers.google.com/tink/streaming-aead/aes_gcm_hkdf_streaming), 256-bit, 1 MiB segments |
| `compression` | gzip |
| `created_at`, `app_version` | for the restore screen |
| `key_check` | HMAC-SHA256 of a fixed label under the key, to tell a wrong passphrase from a damaged file |

- **The whole header, from the first byte, is passed to Tink as associated data.** Tink uses it in deriving the file's key, so changing any header byte makes decryption fail.
- Tink adds its own random salt and nonce prefix for each file, and marks the last segment, so reordered or cut files fail.
- Data is compressed before it is encrypted. Both are streamed; the whole backup is never held in memory.
- **Limits on reading (`DATA-29`):** a reader refuses, before deriving anything, a memory setting above 128 MiB, more than 10 passes, more than 8 lanes, a salt outside 16 to 32 bytes, or an unknown `kdf`, `cipher` or `compression`.
- **A newer `format_version`** is refused with "update the app", and nothing is changed. Within one version, unknown record types and unknown fields are skipped and counted, so only an incompatible change raises the version.

### Records

Each record is a 4-byte length, a 1-byte type and a payload. Payloads are UTF-8 JSON, except attachment data.

| Record | Holds |
|--------|-------|
| `MANIFEST` | First record: creation time, app version, rule version |
| `SMS` | address, text, `date`, `date_sent`, box, read state, SIM slot and label |
| `MMS` | addresses with roles, `date`, box, read state, subject, part list, SIM slot and label |
| `ATTACHMENT_CHUNK` | Bytes of one part, in pieces of 64 KiB, straight after its `MMS` |
| `MESSAGE_DECISION` | fingerprint, `date`, and the decision fields |
| `CHAT_DECISION`, `SENDER_RULE`, `SENDER_CORRECTION`, `SPAM_RULE` | as in the tables |
| `SETTINGS` | settings and category order |
| `END` | Last record: the count of each record type, and of messages |

**A file is complete only if** every segment authenticates, `END` is there, its counts match what was read, and nothing follows it.

The SIM number Android gives means nothing on another phone, so only the slot and a label are kept, and neither is ever used to send.

**Left out:** derived data (rebuilt after restore), operations, drafts, held messages, picture messages not yet downloaded (counted and reported), and phone-only state: consent, app lock, folder grant, wrapped key, import position, SIM choice per chat.

Messages still sending, failed or unknown are written as failed.

### `BACKUP` steps (`DATA-30`)

It runs weekly, only while charging, idle and with enough battery, and can be started by hand. A separate check runs it when it is 3 days overdue, asking only that the battery is not low. Battery savers may still delay it.

| Step | What happens | If the app dies here | Next start |
|------|--------------|----------------------|------------|
| 1 | Check role, key and folder. Missing: `PAUSED` or `FAILED` and the person is told | Nothing written | Try again |
| 2 | Create the file and record it in `backup_file`, unverified | An empty or unrecorded file | Unverified files are removed |
| 3 | Stream records, compressed and encrypted | A cut-off file | Removed; old backups untouched |
| 4 | Close, reopen, decrypt everything, check `END` and counts | Not verified | Removed, write again |
| 5 | Set `verified_at` | | |
| 6 | Delete verified backups beyond the newest two | Three files remain | Delete the extra one next run |

- **Nothing old is deleted until the new file is verified.** Full storage or a lost folder fails the run and leaves the old files.
- Rotation counts only verified files and deletes only files named by our pattern that we recorded, or whose `key_check` matches the current key. Other files are left alone.
- A backup reads Android's store by page. Messages arriving during a run go into the next one.

## Restore

Restore adds messages that are not already on the phone. It never sends, schedules or deletes a message of yours, never changes consent or app lock, and can be run again safely.

| Step (`DATA-31`, `RESTORE`) | What happens | If the app dies here | Next start |
|------|--------------|----------------------|------------|
| 1 | Open the file, check header limits, derive the key | Nothing written | Start again |
| 2 | Read the whole file once, checking it, and show counts. Messages deleted since the backup will return | Nothing written | Start again |
| 3 | After the person agrees: create the operation with the file grant, header hash and wrapped key. Needs the role | | Resume if the same file is still readable, else ask for it |
| 4 | Count the messages on the phone by fingerprint, after any clean-up from step 6 | | Count again |
| 5 | For the n-th copy of a fingerprint in the file, add it only if the phone has fewer than n. Written with `seen`=1 | Some added | Step 4 counts them, so they are not added again |
| 6 | A picture message is written with a transaction id of the restore's own. Record `writing_mms_id` after its first row, then add parts, then clear it | A half-written message | Delete the incomplete row that carries that transaction id, found by `writing_mms_id` or by the id itself, then add it again |
| 7 | Merge decisions, matched by `DATA-10` | Some merged | Merging again changes nothing |
| 8 | Sort the added messages, rewrite the alert snapshot, `DONE` | Unsorted messages show in All | The light pass sorts them |

- **Running twice adds nothing**, because step 5 compares counts and not a progress marker.
- Restored messages are only ever inbox, sent or failed, so no app will send them. Their SIM is written as unknown.
- A restored bin entry counts its days from the day of the restore, so a restore never leads straight to a delete **(Proposed)**.
- Where the phone already has a decision for a message or sender, the phone's wins. Settings from the file are applied only if the person ticks it **(Proposed)**.
- A damaged newest file is reported and the older one offered. Only on the person's say-so are the records that did authenticate restored from a damaged file **(Proposed)**.

### Limits against a hostile file (`DATA-32`)

A file from someone else is untrusted, even when the passphrase opens it.

| Limit **(Proposed)** | Value |
|-------|-------|
| One JSON record | 4 MiB |
| One attachment | 32 MiB |
| Parts in one message | 100 |
| Records in a file | 5 million |
| Space | Stop before free storage runs out; never fill the phone |

Lengths are checked before memory is taken. Attachment names in the file are never used as paths. A broken record stops the restore with a plain message and no text from the file in any log.

## XML import and export

SabSorted can read and write [the common XML format used by SMS backup tools](https://www.synctech.com.au/sms-backup-restore/fields-in-xml-backup-files/). It is **not encrypted**, and the person is told so before exporting.

| Element | Read | Written |
|---------|------|---------|
| `smses` | the root, with a `count` | yes |
| `sms` | required: `address`, `date`, `type`, `read`, `body`. Used if present: `date_sent`, `status` | those, plus `protocol`, `status`, `date_sent`, `sub_id` (as unknown), `readable_date`. `subject`, `toa`, `sc_toa`, `service_center` as `null` |
| `mms` | `msg_box`, `date`, `read`, `m_type`, `ct_t`, `address` (several are separated by `~`) | yes |
| `part` under `parts` | `seq`, `ct`, `cl`, `text`, `data` (Base64) | yes |
| `addr` under `addrs` | `address`, `type` (137 from, 151 to, 130 cc, 129 bcc), `charset` | yes |

- `type` and `msg_box`: 1 received, 2 sent, 3 draft, 4 outbox, 5 failed, and for SMS 6 queued. On import, 4, 5 and 6 become failed and drafts are skipped.
- Unknown elements and attributes are ignored. Contact names are not exported **(Proposed)**.
- A time below 100,000,000,000 is read as seconds, otherwise as milliseconds.
- Import uses the same counting rule as restore, so importing twice adds nothing, and the same resume rules. A message that cannot be read is skipped and counted.
- **Safe parsing (`DATA-33`):** streamed, never loaded whole. A document with a `DOCTYPE` is refused, so there are no outside or expanding entities. One element may take at most 48 MiB and the limits of `DATA-32` apply. Attachment names are never used as paths.

## Proposed choices

| Topic | Proposed answer |
|-------|-----------------|
| Databases | Two: derived and user |
| Phone numbers in keys and fingerprints | Last 10 digits |
| Sender rules for business senders | Ignore operator letters, keep the ending |
| Archive | Marks the messages there now; new ones arrive in the inbox |
| Light pass | After outside changes and on opening the app |
| Spam found after the alert | Alert withdrawn |
| Exact repeat already alerted | Kept, no second alert |
| Flash and replace messages | Saved as ordinary new messages |
| Missed alerts | Last 24 hours; above five, one summary, codes excepted |
| Drafts | In our database, not in Android's store, not in backups |
| No send result | "Not sure if sent" after 10 minutes |
| Search tokenizer | Our own text preparation and `simple` |
| Passphrase | At least 8 characters |
| Argon2id | 64 MiB, 3 passes, 4 lanes |
| Libraries | Tink for encryption, Bouncy Castle for Argon2id |
| Restore of settings | Only when ticked |
| Restored bin entries | Days counted from the restore |
| Damaged file | Partial restore only on request |
| Hostile file limits | As in the table above |
| Contact names in XML export | Left out |

## To be proven in Phase 2

Only real phones can show these. Some are confirmed again when the code is written.

| Topic | Question |
|-------|----------|
| Receive gap | How long from hand-over to stored message, cold and warm. Is anything redelivered after a crash, a forced stop or a reboot |
| Second chance | Does the later `SMS_RECEIVED` broadcast still start the app if it died while receiving. If so, use it to run the missed-alert check |
| `seen` column | Is it kept as written on each phone maker's store |
| Store refusal | What a full or failing store returns |
| Ids | Do ids get reused or changed by other apps, phone transfer tools or maker stores |
| Fingerprint | Do text, time and address survive a transfer and another SMS app unchanged |
| Send results | Delivery after the app is killed, after a force stop, after a reboot |
| SIM removed | Which error each phone returns |
| Picture messages | Fetch and result after the app dies; group messages; size limits |
| Sideloaded install | Are SMS permissions restricted |
| Role changes | Behaviour on losing and regaining the role, and hidden codes on Android 17 |
| Battery savers | Delivery of messages and the weekly backup under each maker's limits |
| Backup folder | Writing unattended, and finding files after a reinstall |
| Argon2id | Time and memory on a 4 GB phone and on Android 8 |
| XML | Real files from other tools, including emoji and picture messages |

## Related

- [Architecture](architecture.md) · [Roadmap](roadmap.md) · [Design handoff](../design/handoff.md)
