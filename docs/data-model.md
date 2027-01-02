# Data model

Status: draft. Fixed only after the device tests of Phase 2.

This page says what SabSorted stores, where, and what happens when something goes wrong half way. The one aim above all others is that no message is ever lost. What a person sees is in [requirements-v1.md](requirements-v1.md). How a message is sorted is in [sorting-rules.md](sorting-rules.md).

Parts of this page are built:

| State | Parts |
|-------|-------|
| Built, with tests. It runs while the app is open; no screen shows it yet | The two databases, reading and writing [Android's store](#keeping-in-step-with-androids-store), the person's decisions, first import, sync, rebuilding a lost or damaged `derived.db`, sorting old results again after a rule update or a changed contact (`DATA-24`), what is done at a start, search, and handling a damaged database |
| Built, with tests. It runs when a message comes, at a restart or update, when the app is opened and from alerts; no screen shows it yet | [Receiving](#receiving) and alerts, [sending](#sending) with drafts and quick reply, [download of picture messages](#downloading-a-picture-message), and the [operations](#operations) these need. Not proven on real networks, on real phones or with two SIMs at once |
| Not built | All screens, [removal from the recycle bin](#recycle-bin-and-delete-forever), [backup](#backup-file), [restore](#restore) and [XML](#xml-import-and-export) |

What is not yet proven is listed under [To be proven in Phase 2](#to-be-proven-in-phase-2). Choices marked **(Proposed)** are collected in [Proposed choices](#proposed-choices). Jobs and rules carry `DATA-number` ids, which are never reused.

Contents: [Rules](#rules-that-hold-everywhere) · [Kinds of data](#kinds-of-data) · [Message identity](#message-identity) · [Tables](#databases-and-tables) · [Sync](#keeping-in-step-with-androids-store) · [Operations](#operations) · [Receiving](#receiving) · [Picture messages](#downloading-a-picture-message) · [Sending](#sending) · [Recycle bin](#recycle-bin-and-delete-forever) · [Import and rebuild](#first-import-and-rebuild) · [Search](#search-index) · [Updates](#updates-damage-and-androids-own-backup) · [Backup file](#backup-file) · [Restore](#restore) · [XML](#xml-import-and-export)

## Rules that hold everywhere

In short: Android keeps the messages, SabSorted keeps notes about them, and when in doubt the app does nothing that cannot be undone.

| Id | Rule |
|----|------|
| `DATA-1` | Android's store is the main copy of every message. The inbox can be drawn from it alone |
| `DATA-2` | We add to or change Android's store only for something the person or the network caused |
| `DATA-3` | Every write to Android's store checks its result. An insert must return an id above 0, an update or delete must report the expected row count. Without the SMS role, writes [fail](https://android-developers.googleblog.com/2013/10/getting-your-sms-apps-ready-for-kitkat.html), and [raise no error](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android17-release/core/java/android/content/ContentProvider.java) |
| `DATA-4` | A delete, a box change or a decision applied by Android's id happens only when the message is also still **exactly** the same one (`DATA-42`), checked again in the write itself |
| `DATA-5` | Work that must survive a crash is written down before it starts, and every step can safely run again |
| `DATA-6` | Message text never goes into logs, crash reports, exception messages, navigation routes, WorkManager inputs or `toString()`. Only ids are passed |
| `DATA-7` | All times are stored in UTC milliseconds. "Today" is worked out from the phone's time zone when shown |
| `DATA-8` | Missing is not zero. An unknown value is stored as empty (null), never `0` or a text fragment |
| `DATA-34` | **One writer.** The app runs in one process **(Proposed)**. Applying decisions, sync, import, restore and rebuild write to `derived.db` under one lock, reading the decisions inside it. Each operation type has one worker under its own lock. The store write of an incoming message takes no lock. Whoever takes more than one of these takes them in this order: the writer lock, then `user.db`, then `derived.db`, never the other way round. The locks of sending, of downloading and of trying held messages come before all of these, and those of removal, restore and backup, in that order, before them. The decision lock, which puts a decision of the person wholly before or after a delete, is the innermost |
| `DATA-35` | **A state changes only from the state expected.** Every change to an operation or message state names the old state in its condition. If no row changed, someone else got there first and the step stops |
| `DATA-36` | **Recovery runs once per process start**, in the background, after any incoming message has been stored. It leaves alone a message in hand (`DATA-18`): one whose alert is not yet confirmed. It touches only work this process does not own, and first claims it by writing its own process mark over the old one. In the tables below, "next start" means this. Held messages (`DATA-19`) are also tried, by their own worker, each time the app is opened, or one held while the process lives would wait until Android ends it |
| `DATA-37` | **The clock is not trusted after a jump.** Waits are measured with [time since boot](https://developer.android.com/reference/android/os/SystemClock), which is also noted with "last seen". "Last seen" is the last wall-clock time the app saw; see [The clock](#the-clock). An alert floor later than now is set to now, but never past an unread, unseen row, not older than 24 hours, that is not another app's (`DATA-18`) |
| `DATA-38` | A file replaced by writing a new one and renaming it is flushed to disk before the rename, and its folder after it, or a power cut can undo the rename (held messages, `alert_state`, markers) |

### The clock

"Last seen" is kept in `phone_state`. It is updated at each process start, before a purge or a timeout, and on receive. When a message is being received, including one that started the process, it is updated only **after** that message is in Android's store. Every update first compares now with the old value, and writes what it finds in the same write as, or before, the new "last seen" **(Proposed)**:

| Now, against "last seen" | What happens to automatic bin removal |
|------|------|
| More than 7 days later | Suspended (`purge_suspended`) until the person opens the recycle bin or confirms the limit. Removal then waits for the next run. A hold starts too, as in the next row, so that no code is taken for a day old by the wrong time |
| Earlier, or 1 to 7 days later (exactly a day included) | A hold starts: `jump_seen_at` is set to now, with time since boot, and nothing is removed until a day after it. Any further jump starts it again, or two jumps could pass for a day. While the phone was not restarted the day is measured by time since boot. The first removal run at least a day after it goes ahead and clears it |
| Otherwise | Nothing changes |

**No jump** is when the phone was not restarted in between and time since boot went on by as much as the clock, give or take a minute; then nothing changes, however long the app did not run. Without this a phone that gets few messages would never empty its bin. A step back of less than a minute is an ordinary correction and changes nothing **(Proposed)**.

**Small steps are added up.** While the phone is not restarted, steps of more than a minute against time since boot are summed in `phone_state`, forward ones added and back ones taken off, never below nothing, in the same write as "last seen". When the sum reaches a day a hold starts, and when it passes 7 days removal is suspended, as for one jump of that size. Once such a hold is over the sum starts again **(Proposed)**.

So the first start after a jump never removes anything.

A step back is stored in `phone_state`: the time the clock went to and the time it came from (after several, the lowest and the first). Any forward step counts as a correction, also one that does not get as far as the time it came from: against time since boot or, after a restart, against "last seen". Anything binned in between then has `bin_at` set to that moment, so its days count from no earlier than the correction. The stored step stays, also through a further step back, until the clock is past the time it came from **(Proposed)**. Otherwise something could be due as soon as the clock is right. A correction only ever makes `bin_at` later.

## Kinds of data

There are five kinds. They differ in who may delete them and what a repair may do.

| Kind | What is in it | Where it lives | Who may delete it | A repair may | An app update may |
|------|---------------|----------------|-------------------|--------------|-------------------|
| Android's store | SMS, MMS, parts, threads | Android's telephony provider | The person (through us or another SMS app), and Android | Nothing. We never "clean" it | Nothing |
| Derived data | Category, reason, tags, warnings, extracted values, sender match, search index | `derived.db` | The app, at any time | Delete it all and rebuild | Migrate, or delete and rebuild |
| User decisions | Star, archive, pin, mute, correction, bin entry, "Not spam", blocked and trusted senders, spam rules, category order, settings | `user.db`, and DataStore for settings and category order | Only the person | Never delete. A damaged file is set aside and kept | Migrate only |
| Operations | Work in progress, drafts, held incoming messages | `user.db`, and small files | The app, when the work is finished | Never delete unfinished work | Migrate only |
| Phone-only state | Consent, app lock switch, backup folder grant, wrapped backup key, import position, SIM choice per chat, confirmed bin limit, last seen time, the clock steps added up, which backup alerts were told, whether the app has been the default before, `jump_seen_at`, `purge_suspended`, `restore_suspends_purge` (the same by a restore, which lifts only its own), `sim_country`, `own_number` with the sets of numbers there were before, `recent_searches`, a copy of the alert floor | DataStore file `phone_state`, `user.db` (SIM choice), `derived.db` (import position) | The app, or the person | Fall back to the safe value: consent not given, ask again | Migrate |

Message text also sits in the search index, in drafts and in a held incoming message. Those copies are deleted with the message.

Two things in `phone_state` are personal and stay on the phone: they are not in backups and never logged.

- `recent_searches`: what the person typed into search. The person can clear it.
- `own_number`, one per SIM: needed to tell who the others are in a group picture message. It is read [from the SIM](https://developer.android.com/reference/android/telephony/SubscriptionManager) where Android allows it and gives one, or typed by the person, and shown so it can be checked. An app that may read SMS [may read it](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android17-release/telephony/common/com/android/internal/telephony/TelephonyPermissions.java) without a further permission.

### Small private files

All are in the app's private storage and [in no backup](#updates-damage-and-androids-own-backup).

| File | What it holds |
|------|------|
| `alert_state`, `alert_floor` and two files beside it | The [alert snapshot](#the-alert-snapshot); the floor, that there has been one, and arrival times of messages whose quick check failed |
| `alert_summary`, `chat_group_key` | Tags, dates and marks of what the summary counts, no text; a random key, so that alert groups do not name a chat |
| `incoming_hold/`, `reserve` | Messages Android's store refused, with their text (`DATA-19`) |
| `draft_notes`, `draft_notes_key` | Which drafts of other apps and handed-in texts were taken into ours, as keyed hashes and ids |
| `quick_replies` | For each call screen reply or typed answer in hand: a keyed print, its date and the random id its sends are saved under (`operation.id`), for an hour. No text, no number |
| `open_replies` | Answers typed into an alert that are not yet sent or kept, **with their text**, and the random id their sends are saved under. One over 7 days old that still cannot be dealt with is told as not sent and then removed |
| `failed_sends` | Ids, attempts and times of sends that are watched or were told as failed, 7 days at most |
| `mms/`, `mms_send/` | Files of picture messages being fetched or sent |
| `ends` | When and in which step the app last ended after an error, no message content |
| `noted`, `warned` | Highest message ids noted before the clock went back; that low storage was warned of |
| `backup_key`, `backup_notes` | The key set (see [Key](#key-data-28)); counts and marks of the last backup runs, no text |
| `backup_spool/`, `export_spool/`, `restore/` | Working files of a backup, an export and a restore, with message content while in use |

## Message identity

SabSorted needs to know which of its notes belongs to which message. Android gives each message a number, but that number is not enough on its own: it can be used again after a delete, and another app or a phone transfer can change it. So two checks of the content are stored beside it: a loose one that finds candidates, and an exact one that decides.

### The four parts

| Part | Meaning |
|------|---------|
| `kind` | `SMS` or `MMS`. They are [separate tables with separate numbers](https://android.googlesource.com/platform/packages/providers/TelephonyProvider/+/refs/heads/android17-release/src/com/android/providers/telephony/MmsSmsDatabaseHelper.java) |
| `provider_id` | Android's `_id`. The SMS table has no auto-increment, so [an id can be reused](https://www.sqlite.org/autoinc.html) |
| `fingerprint` | Loose. SHA-256 over the fields below. It survives a phone transfer, but two different messages can share it, so it only finds candidates |
| `exact_print` | Exact. SHA-256 over the full fields (`DATA-42`) |

### Fingerprint fields (`DATA-9`)

Each field is written with its length in front, so that two different messages cannot produce the same bytes. A recipe version comes first and is stored beside every fingerprint, so the recipe can change later: a stored fingerprint is then recalculated from the message, never compared across versions. That recalculation is not built. Until it is, the recipe version is not raised: a note made with an older one could not be matched to any message.

| Field | SMS | MMS |
|-------|-----|-----|
| Recipe version | yes | yes |
| Direction | in, or out | in, or out |
| Address | the sender or recipient | incoming: the From address only. Outgoing: all To, Cc and Bcc addresses, sorted |
| Time | `date` in milliseconds, cut down to whole seconds | `date`, which is [already in seconds](https://android.googlesource.com/platform/packages/services/Mms/+/refs/heads/android17-release/src/com/android/mms/service/DownloadRequest.java) |
| Text | `body`, byte for byte | all `text/plain` parts joined in part order |
| Attachments | none | for every other part except the layout (SMIL) part: content type, byte length, SHA-256 of the bytes. The list is sorted by hash |

- **Address form**, used in fingerprints only. An address made only of digits, spaces, `+`, `-`, `(` and `)` is reduced to its digits, and to the last 10 when longer **(Proposed)**. Anything else is trimmed and upper-cased.
- **Direction, not box.** A message moving from "sending" to "sent" or "failed" keeps its fingerprint.
- **Not used:** `_id`, thread id, SIM, read state, `date_sent`. All can differ after a transfer or a restore.
- **A picture message not yet downloaded** has no content. Its fingerprint uses the sender, the time, the transaction id and the announced size.

### Is it the same message? (`DATA-42`)

`exact_print` is made like the fingerprint, with a recipe version, from: `kind`, direction, every address **as stored**, `date` as stored (SMS in milliseconds), the text, and for a picture message also the subject, all other participants with their roles, and its parts in order. For a picture message not yet downloaded: also its transaction id, content location and size. This phone's own number among the participants is left out, because tools write it in different ways. When that number becomes known or changes, stored prints are not made again: a print made by any set of own numbers this phone ever had is accepted as the same message, so a change that is cut short takes no note from its message. SIM, `date_sent`, box, read state and ids are left out: a transfer can lose them.

**A picture message part that cannot be read** (neither its text nor its bytes) proves nothing, so `exact_print` then also holds the message's id: such a message equals only itself. When the part can be read, the note keeps its link and takes the new `fingerprint` and `exact_print`. When a part that was readable cannot be read now, the note stays linked but is not applied until the part can be read again.

Two messages with the same fingerprint are then one of three things:

| Result | When | What it allows |
|--------|------|----------------|
| **Exact** | Same `exact_print` | Everything |
| **Compatible** | Nothing contradicts: addresses are equal, or one lacks its country code and the rest agree; times are equal, or one of them has no milliseconds and the seconds agree; participants are equal; the subject is equal, or missing only from what was noted before. An SMS's text is compared without the white space at its ends and with one kind of line end. Identical SMS on both sides pair in order | Restore may skip it, if it is the only candidate on both sides: a phone transfer can drop a country code or milliseconds, and without this every message would then come back twice. Of a note, only the star, the correction, "Not spam", `kept_at` and `country` may follow |
| **Different** | Anything contradicts, such as two country codes or two different milliseconds | Nothing. It is another message |

**Only an exact match may hide or delete.** A bin entry, a spam mark or an archive mark never follows a compatible match. With more than one candidate, or anything that contradicts, a restore adds the message: a copy too many is better than a message lost.

### Matching a note to a message (`DATA-10`)

| Case | What happens |
|------|--------------|
| Row at (`kind`, `provider_id`) has the same `exact_print` | Match |
| Row is missing, or differs | **The content wins.** The id is not trusted. Search that `kind` for the fingerprint |
| Exact match found | Point the note at the new id. Of several, the lowest id not already claimed. One note goes to one message |
| Only one compatible match in the whole store (of a time without milliseconds: in its whole second), claimed by no note | Point the note at it, with only the fields that may follow (`DATA-42`) |
| Not found | Keep the note, **empty its `provider_id`**, set `unmatched_since`, apply it to nothing, try again after the next sync or restore |

When id and content disagree, **no delete runs** in that pass, for that message. The note is re-pointed and waits.

**Every read and write of a decision by id also compares `exact_print`.** If the person acts on a message whose id still belongs to an older note of another message, the older note is first unlinked (its `provider_id` emptied) and a new one is made. Two notes are never merged. While a part of the message cannot be read, the older note may be of this very message, if it has the same date: it then also loses what would hide it (the bin entry, the archive and spam marks), as the person has just acted on a message that shows. Undo of that act puts the older note back as it was.

**Two notes for one message:** the newest decision holds, by `decided_seq`; of several waiting notes that fit one message, the newest is tried first. A newer note that fits it only compatibly claims it also when it has nothing that may follow, so an older note does not bring back what was taken off since, even one that fits exactly. A message whose note already records a decision keeps that note, and an older note that fits it too stays unlinked and waits.

**A bin entry is matched more strictly**, because it can lead to a delete. It stores `identical_count`, the number of messages with its `exact_print` when it was binned, and it is counted again whenever another such message is added, and each time it is matched again: the count only goes up. A count that could not be told is taken only while the entry is at a message. Undo of "take out of the bin" counts anew; where that cannot be done, the count is left unknown. It is re-pointed only to an exact match, and only if at least that many still exist. With fewer, the missing one may be the binned one, so the entry stays unmatched and nothing is hidden or deleted. **An entry that was unmatched and is matched again counts its days from that moment** **(Proposed)**, so a message that comes back is never deleted at once.

**Known limits:** an older note that already waits when the person acts on a message with a part unread keeps what hides it, and can apply after a later change of id; and a star that followed to another form of a message is lost when the first form comes back. A picture message that was sorted while a part could not be read is sorted again by the first pass that can read more of it; until then search may not find it by that text, and says nothing of it.

### Identical messages

Two real messages with the same sender, text and time stay two. Matching and restore pair messages one to one and never collapse them. Android itself drops an exact network repeat for [about an hour](https://android.googlesource.com/platform/frameworks/opt/telephony/+/refs/heads/android17-release/src/java/com/android/internal/telephony/InboundSmsHandler.java); later repeats reach the app and are kept.

### Sender and chat keys (`DATA-41`)

A key says who a person or sender is. Fingerprints may shorten a number; **keys never do**, because two people in two countries can share their last 10 digits, and blocking one must not hide the other.

A key starts with its sender kind ([sorting rules](sorting-rules.md#3-senders)), in every place it is made, stored and compared, so a business code `650001` and the short code `650001` differ. **An empty sender has no key:** it cannot be blocked, trusted, muted, or given a correction or a rule. Only single messages can be marked.

| Sender | After the kind, `sender_key` **(Proposed)** |
|--------|-------------------------|
| Phone number that starts with `+` | `+` and its digits |
| Phone number without a country code | The full international form, made by [`formatNumberToE164`](https://developer.android.com/reference/android/telephony/PhoneNumberUtils) with the country chosen below |
| A number Android says is not valid for that country, and every short code | The digits as they are, with no country added |
| `BUSINESS_HEADER` | The two operator letters and their hyphen are dropped and the ending is kept, with `a` to `z` upper-cased, so a rule follows a business across operators but blocking its `-P` messages does not block its `-T` messages |
| Anything else | Trimmed, with `a` to `z` upper-cased |

**Which country**, first that applies:

1. The one already recorded for this message (`message_decision.country`).
2. The one set for the SIM it came on or is sent from (`sim_country`, filled at first from the [SIM's country](https://developer.android.com/reference/android/telephony/SubscriptionInfo), and changeable).
3. India. The key is then **assumed**.

- A country taken from the SIM's setting is written to the message's note the first time, so a later change of the setting does not change that key. A stored rule keeps the key it was made with.
- **The SIM's country cannot always be known:** the SIM gives none, or the message has no SIM we know (restored or imported without a recorded country, or written by another app). India is assumed, and:
  - while any SIM on this phone is set to another country, **no blocked, muted, spam or category rule for a sender acts on an assumed key**. The message shows as normal;
  - blocking or marking from such a message first shows the full number, so the person can confirm or change the country.
- One function makes every key: received and sent messages, group members, typed and picked numbers, contacts, import and restore.
- **Contacts.** A contact's number is read with the message's country. Only an equal key shows the contact's name. To keep people from being marked "Possible scam", the check is deliberately wider: the same last 10 digits also counts as a contact, and as someone written to.
- A rule made from a typed or picked number is saved in full international form, shown before saving.

| `chat_key` | Used by |
|------------|---------|
| The keys of all other parties of the chat, sorted. A business header is kept whole. Messages with no sender share one fixed value, the chat "Unknown sender". `own_number` is left out; when it becomes known or changes, stored keys are rewritten, and pins and group mutes move to the new key. The new number is saved first with a mark that this is not finished, and each start goes on until it is | Grouping messages into chats, archive, pin, group mute, SIM choice, drafts, alert grouping |

**A chat is all messages with the same `chat_key`, never Android's thread id**, also when another app opens one. Android [matches numbers loosely](https://android.googlesource.com/platform/packages/providers/TelephonyProvider/+/refs/heads/android17-release/src/com/android/providers/telephony/MmsSmsProvider.java), so two people can share a thread and a reply could go to the wrong one; it is also not portable. A business name with other operator letters is a separate chat; block, trust and mute still cover both.

## Databases and tables

There are **two Room databases** **(Proposed)**. `derived.db` can be thrown away and rebuilt. `user.db` holds what cannot be rebuilt. One database would be simpler to query, but then a failed migration or a damaged search index could take the person's decisions down with it, and "wipe and rebuild" would need care in every table. Settings are in DataStore. The alert path opens neither database (see [the alert snapshot](#the-alert-snapshot)).

The cost of two databases: the effective category and placement are copied into `derived.db` so that lists can page. `user.db` is always the truth, and `DATA-11` repairs the copy.

### `derived.db`

**`message`**: one row per message in Android's store.

| Column | Meaning |
|--------|---------|
| `row_id` | Primary key, also the search index row |
| `kind`, `provider_id` | Unique together |
| `fingerprint`, `exact_print` | As above |
| `recipe` | The recipe version of the two |
| `chat_key`, `sender_key`, `key_assumed` | Grouping |
| `party_mark` | A 64-bit hash of the addresses and roles the keys were made from, to tell that the id holds others now |
| `date_ms`, `box`, `is_read`, `sim_sub_id`, `thread_id` | Copied from Android's store. `thread_id` never groups anything |
| `list_date_ms` | The time a person sees and every order they see: `date_ms`, or the sent time ([a message's time](#a-messages-time)) |
| `sender_kind`, `message_type`, `sender_check`, `brand_id` | Sender match |
| `rule_category`, `rule_reason`, `rule_warnings` | What the rules said |
| `scam_finding` | What a pattern matched when `warnings` has `POSSIBLE_SCAM` ([RULE-40](sorting-rules.md#8-possible-scam-and-warnings)), also while trust or "Not spam" keeps the mark away; empty when no pattern matched |
| `code_protected`, `code_alerted` | A code, or a clear code word ([RULE-63](sorting-rules.md#5-codes)); whether the codes channel has alerted it |
| `category`, `reason`, `placement` | The effective result after user decisions. `category` is empty until sorted |
| `tags`, `warnings` | Names from [sorting-rules.md](sorting-rules.md) |
| `word_rule_ids` | The person's word rules that catch this message |
| `rules_seq` | The `change_seq` of the newest word rule that sorting knew of, so that rows a newer one has not tried can be found |
| `held_seq` | Sender rules up to this `change_seq` do not move the message to Spam: it was showing when it was sorted or placed again without an act of the person ([RULE-51](sorting-rules.md#12-rule-version)) |
| `rule_version`, `sorted_at` | Which rules made this |
| `content_prints` | Of a picture message, a digest of its participants, its subject and each part, so that one with a part that cannot be read now can still be told by all the others |

Indexes: unique (`kind`, `provider_id`); (`placement`, `category`, `list_date_ms`); (`placement`, `chat_key`, `list_date_ms`); (`fingerprint`); (`sender_key`); (`placement`, `list_date_ms`); (`list_date_ms`); (`rule_version`, `list_date_ms`); (`chat_key`); (`rules_seq`).

**`extracted_value`**: codes, amounts, payees and dates found in a message.

| Column | Meaning |
|--------|---------|
| `row_id`, `name`, `position` | Primary key. `position` allows two codes in one message |
| `text_value`, `number_value`, `time_ms` | One is filled. Amounts are whole paise |
| `expires_at` | For codes |

**`search_index`**: full-text table, see [Search index](#search-index).

**`sync_state`**: `key`, `value`. Highest ids seen, import position and whether import finished, `applied_change`, and the `generation_id` of the `user.db` it was built against. Also:

- whether a SIM of another country was in the phone when rows were last placed. It is marked pending while every row is being placed again, so that a death half way means they are all placed again;
- how many times rows have been marked stale (to be sorted again), so that a write under way notices;
- whether the search index still has to be cleaned of removed words;
- how many rows were written while contacts could not be read, so that their names are added later;
- whether contacts access was withdrawn and the names are gone.

**`known_contact`**: `sender_key` and name, the contacts as they were when last compared, to find those that changed.

**Contacts that cannot be read, and access taken away.** The two are told apart by asking for the permission:

- A read that fails while access is allowed changes nothing. Rows sorted meanwhile have no name; once contacts can be read, every contact's messages are sorted again, also when the address book is as it was.
- When access is no longer allowed, `known_contact` is emptied and the names are cleared from the search index, in one transaction, and the index is cleaned of them (`DATA-25`). No message is read or sorted for this, so none changes its place, and it is also done while the SMS role is not held. When access returns, the names come back with the next comparison. Where something had been forgotten, that comparison marks every row to be sorted again: a contact deleted meanwhile is in neither list, and who counted as a contact is not kept.
- A name that is changed or removed while access stays is cleaned out of the index at the next start, not at each change.

### `user.db`

Rows in the decision tables are cleared or marked removed, not deleted, when the person undoes something. Each write takes the next number in `change_seq` (the last one given is `db_info.last_change`), so the copy in `derived.db` can catch up (`DATA-11`):

- At start, apply every change above `applied_change`.
- Whenever a `message` row is inserted (receive, sync, import, restore, XML import, rebuild), apply its decisions in the same step. A recorded `country` is a decision too: applying it remakes the keys.
- `user.db` carries a random `generation_id`, made when the file is created. If it differs from the one in `sync_state`, recompute the category and placement of **every** row, start `applied_change` again, and record the new id when all are done.
- If `derived.db` is lost or new, run `FIRST_IMPORT` again; the insert rule above applies the decisions. If `imported_at` shows it was filled before, write `derived_lost_at` first.

A committed state must survive a power cut, so `user.db` needs [`synchronous=FULL`](https://www.sqlite.org/pragma.html#pragma_synchronous) on every connection of the pool. Room 3 sets `synchronous` itself on each connection, to `NORMAL` with a write-ahead log and `FULL` otherwise ([source](https://dl.google.com/dl/android/maven2/androidx/room3/room3-runtime-android/3.0.3/room3-runtime-android-3.0.3-sources.jar)). So `user.db` uses the rollback journal (`TRUNCATE` mode) **(Proposed)**; `derived.db` uses a write-ahead log. In `TRUNCATE` mode with full sync, SQLite also [syncs the truncated journal at commit](https://sqlite.org/src/raw/src/pager.c?ci=release).

Room then gives `user.db` [one connection](https://dl.google.com/dl/android/maven2/androidx/room3/room3-runtime-android/3.0.3/room3-runtime-android-3.0.3-sources.jar), so the start-up check (`DATA-39`) holds up other work on it until it finishes. The alert path does not open it.

[`secure_delete`](https://www.sqlite.org/pragma.html#pragma_secure_delete) is also set on every connection of both databases, by wrapping the driver so that each connection it opens runs it. The pinned SQLite library already has it on by default; setting it stays as a guard.

The database holds `message_decision`, `chat_decision`, `sender_rule`, `sender_correction`, `spam_rule`, `db_info`, since version 2 `operation`, `send`, `send_part`, `draft`, `mms_download` and `chat_sim`, and since version 3 `delete_item`, `restore_state` and `backup_file`.

| Table | Columns | Key and indexes |
|-------|---------|-----------------|
| `message_decision` | `id` (never reused), `kind`, `provider_id` (empty when unmatched), `fingerprint`, `exact_print`, `recipe`, `date_ms`, `starred_at`, `archived_at`, `bin_at`, `identical_count`, `corrected_category`, `country`, `not_spam_at`, `marked_spam_at`, `decided_at`, `decided_seq`, `kept_at`, `unmatched_since`, `change_seq` | key `id`; unique (`kind`, `provider_id`); index `fingerprint`, `bin_at`, `starred_at`, `archived_at`, `change_seq` |
| `chat_decision` | `chat_key`, `pinned_at`, `muted_at` (group chats only), `change_seq` | key `chat_key` |
| `sender_rule` | `sender_key`, `list` (`BLOCKED`, `TRUSTED`, `MUTED`, `NOT_SPAM`), `created_at`, `removed_at`, `change_seq` | key (`sender_key`, `list`) |
| `sender_correction` | `sender_key`, `category`, `created_at`, `removed_at`, `change_seq` | key (`sender_key`, `created_at`). A new choice adds a row and sets `removed_at` on the one before |
| `spam_rule` | `id`, `rule_type` (`SENDER` for "Mark as spam"), `value`, `created_at`, `removed_at`, `change_seq` | key `id`; unique (`rule_type`, `value`) |
| `db_info` | `generation_id`, `last_change`, `imported_at`, `derived_lost_at` | one row |
| `operation` | `id` (random), `type`, `state`, `owner` (the process that runs it), `created_at`, `updated_at`, `attempts`, `next_try_at`, `error_code` | key `id`; index (`state`, `type`) |
| `send` | `id` (random, so that a late result never fits a send of a newer file), `operation_id`, `chat_key`, `recipient`, `kind`, `provider_id`, `fingerprint`, `exact_print`, `body`, `attachment_files`, `transaction_id`, `message_date_ms`, `sim_slot`, `sim_sub_id`, `state`, `attempt`, `part_count`, `undo_until`, `handed_at`, `handed_elapsed`, `boot_count`, `pdu_file`, `handed_uptime` (time awake since boot at the hand-over), `answered_elapsed` (time since boot when every part had its answer) | key `id`; index `state`, (`kind`, `provider_id`), `operation_id` |
| `send_part` | `send_id`, `attempt`, `part_index`, `sent_result`, `sent_error`, `delivery_result` | key (`send_id`, `attempt`, `part_index`) |
| `draft` | `chat_key`, `recipients`, `body`, `attachment_files`, `sim_slot`, `updated_at` | key `chat_key` |
| `mms_download` | `operation_id`, `provider_id`, `transaction_id`, `content_location`, `sim_sub_id`, `write_id`, `state`, `expires_at`, `pdu_file` (of the current attempt), `is_reported` (Android said it is whole), `asked_elapsed`, `boot_count`, `new_provider_id`, `code_alerted`, `ack_state` | key `operation_id`; unique (`provider_id`) |
| `delete_item` | `operation_id`, `decision_id`, `kind`, `provider_id`, `exact_print`, `automatic`, `bin_at`, `started`, `done` | key (`operation_id`, `decision_id`) |
| `restore_state` | `operation_id`, `source` (`BACKUP`, `XML`), `file_uri`, `header_hash`, `wrapped_key` (empty without a passphrase), `with_settings`, `messages_only`, `writing_record`, `writing_tr_id`, `added`, `skipped`, `blocked_senders` (how many senders of the file are newly blocked), `already_here` (messages of the file the phone had before the first was added) | key `operation_id` |
| `backup_file` | `seq` (running number), `name`, `uri`, `created_at`, `message_count`, `verified_at`, `needs_answer`, `bytes` (its size when it was read back), `protected` (made with a passphrase), `digest` (SHA-256 of the file as read back), `left_out_parts`, `not_downloaded`, `not_saved`, `unreadable`, `too_long`, `choices_left_out` (what this file is without, or holds but cannot put back; empty: not known) | key `seq`; unique `name` |
| `chat_sim` | `chat_key`, `sim_slot`, `sim_sub_id` | key `chat_key` |

`send.body` and `attachment_files` are kept while the state is anything but `SENT` or `DELIVERED`, also for `FAILED` and `UNKNOWN`: without the SMS role Android hides those rows, and the text must still show. They are cleared when the message is sent, goes back to a draft, or is deleted for good. With the role, the message is shown once, from Android's store.

`decided_at` is set when the person, or a setting they switched on, first changes a note, and is never cleared. It is empty on a note that only records a country. `decided_seq` is the change number of the person's latest act on the note, also one that clears a field or an Undo; sync never changes it, and a compatible match carries it along. It orders the notes that wait, so a backup holds it and a restore numbers the notes it adds anew, keeping their relative order. `kept_at` is set when the person takes a message out of the bin.

### Effective placement (`DATA-12`)

One placement per message, first match wins:

| Placement | When |
|-----------|------|
| `BIN` | `bin_at` set |
| `BLOCKED` | The sender is on the blocked list. In a group chat, that means the member who sent the message |
| `SPAM` | The message is sorted, or the person marked it and the quick check, on the same text as full sorting, finds no code; it is not protected as a code (RULE-63); and: the person marked it; or the sender is not trusted and a `spam_rule` matches. For a message that arrived before `derived_lost_at`, a `spam_rule` made before that time does not count. A "Not spam" on the message newer than the mark and every matching rule overrides this |
| `ARCHIVE` | `archived_at` set |
| `INBOX` | Otherwise |

- The category is `corrected_category`, else the sender correction **in force when the message arrived** (`created_at` before its time, `removed_at` empty or after it), else `rule_category`. So a later choice, an import of old messages or a rebuild never changes what an earlier message got. Leaving spam returns a message to its category.
- **"Mark as spam"** marks the chat's messages from that `sender_key` and adds a sender row to `spam_rule`, which the person can see and remove. It does not clear an earlier "Not spam": one older than the mark or the sender rule is ignored while they stand, and counts again after Undo or once they are removed.
- **A message with a code is never moved to Spam**, by that mark or by any rule. Only the blocked list moves it. Here and in every Spam, mute and alert rule below, "a code" includes a clear code word with no readable number ([RULE-63](sorting-rules.md#5-codes)).
- A trusted sender is skipped by every spam rule and is never marked "Possible scam". A rule made of words also skips money movements and government senders, as [sorting-rules.md](sorting-rules.md) says.
- **"Not spam"** sets `not_spam_at`, clears the mark, removes the person's own sender rule for that sender and puts the sender on the `NOT_SPAM` list, which takes the "Possible scam" mark away from its messages for good. The person's own word rules still apply. Undo takes all of this back. In a group it does only the first two: no member's rule or list entry changes. Only a newer "Not spam" replaces `not_spam_at`. A restore keeps the original `not_spam_at`, `marked_spam_at` and rule `created_at`, so the same order holds.
- No pattern places a message. A match only adds `POSSIBLE_SCAM` to `warnings`, and is never added while contacts or earlier sent messages cannot be checked. Trusting the sender, or "Not spam" on the message or on one of the sender's messages, takes the warning away when the decision is applied (`DATA-11`). `scam_finding` is kept, so that Undo brings the mark back.
- **Groups.** Blocking works on senders only: a group is never blocked, and a blocked member's messages in it get `BLOCKED`. "Mark as spam" in a group marks its messages and makes no sender rule, so no member is marked for what another sent.
- Muting a single sender is a `sender_rule`. Muting a group chat is `chat_decision.muted_at` and mutes only that group.
- Archiving a chat marks each message now in it. A chat is listed under Archive only when its newest message (by `list_date_ms`) in `INBOX` or `ARCHIVE` is archived; otherwise the whole chat shows in the inbox, archived messages included. A message newly received or sent by the person brings the chat back when its arrival (`date_ms`, never `list_date_ms`) is later than the newest archive mark in the chat; a mark later than now was made while the clock was wrong and does not count. A message read in by the first import does not do this. `archived_at` is then cleared on all the chat's messages, so binning the newest one cannot send the chat back to Archive. The marks go before the new message's row is written, so a death in between leaves a row still to be written, never a half archived chat **(Proposed)**.

## Keeping in step with Android's store

Other apps, and Android, can change messages while SabSorted is not running. The app catches up when it wakes. It never polls and keeps no permanent service.

| Trigger (`DATA-13`) | Notes |
|---------|-------|
| App opened or resumed | Always. Contacts are also compared with the last time, and a changed contact's messages are sorted again ([RULE-50](sorting-rules.md#12-rule-version)) |
| A message received or sent | Just that message |
| Another app changed messages | The default app is [told by a broadcast](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android17-release/core/java/android/provider/Telephony.java) (`ACTION_EXTERNAL_PROVIDER_CHANGE`) |
| While the app is on screen | A [content observer](https://developer.android.com/reference/android/database/ContentObserver) |
| SMS role regained | [Broadcast](https://developer.android.com/reference/android/provider/Telephony.Sms.Intents), and the role is checked on every resume anyway |

| Change | How it is found | What happens |
|--------|-----------------|--------------|
| New row | `_id` above the marker, per kind, or a row below it with no `message` entry | Insert into `message`, apply decisions, sort. `code_alerted` as in `DATA-16` |
| Reused or changed row | A light pass over `_id`, `date`, box, read state, thread id and address, page by page, and the participants of picture messages that may have changed ([who a picture message is from or to](#who-a-picture-message-is-from-or-to)) | A row whose date differs, that changed between incoming and outgoing, or that became a draft is a different message: recalculate, re-sort, re-match notes. For rows that are hidden or carry a decision the pass also reads the content and compares `exact_print`, because another app can change a message without changing its date. A row with other parties than the store's is read and compared in the same way, and written again. A row with another thread than the store's, or with none where the store has one, is read and compared in the same way, as Android can give messages new thread ids: the same message gets the new thread id and nothing else changes |
| Read or box changed | Same pass | Update the copy |
| Row gone | Same pass | Delete its `message`, extracted values and index rows. Decisions stay, unlinked and marked unmatched |
| Not yet sorted | A `message` row whose `category` is empty | Sort it |

A `message` row is used for a store row only if it fits it ([lists](#lists-data-43)). Otherwise the message shows as not yet sorted, so what was known about an earlier message with that id never hides it.

The new-row marker alone is not enough, because a reused id can sit below it. The light pass runs after an outside change, when the app is opened and when the first import finishes **(Proposed)**. It reads whole each picture message whose row was made while a part could not be read (`content_prints` tells), and writes the row again once more of it can be read, as sorting again does: no alert, and nothing leaves Archive. While an import has begun and is not finished, it takes only what the import will not come to.

It does not notice when another app changes only the text or subject of an ordinary inbox message. The list still shows such a message, with the text of the store, but as not yet sorted, and search does not find it. One whose sending time alone was changed stays at its old place in the list.

#### Who a picture message is from or to

It is not among the light columns and takes a query for each message, so it is asked of the store only for one that is dated within the last 7 days or ahead of now, or whose box or read state differs from its row. Android writes the addresses straight after the message. The light pass, the lists, a chat and an act on a chat follow this one rule. Each picture message is also checked once in each process, as the last step of the start, a page at a time with writers free in between; stopped, the check goes on where it was, and after a failed page it is all gone through again at the next start.

Until that check, an older one whose parties another app changed, with all light columns kept, stays in the chat of its row. A list that reads it whole shows it under its parties of now, and the chat then opens to it in the same run of the app; a chat opened by itself, and an act on a chat, can leave it out. It is not hidden.

**`DATA-14`: absence proves nothing without the role.** Nothing is removed from any table if the role is not held, a query failed, or it returned no cursor. Without the role Android hides drafts, failed and waiting messages ([source](https://android.googlesource.com/platform/packages/providers/TelephonyProvider/+/refs/heads/android17-release/src/com/android/providers/telephony/ProviderUtil.java)), and Android 17 [delays one-time codes](https://developer.android.com/about/versions/17/behavior-changes-17) from most apps other than the default one for three hours.

### Lists (`DATA-43`)

- **Android's store decides which messages there are.** Text is shown from the store only.
- All in the inbox goes down the store by date, newest first, and shows its first page at once. Messages listed by their sent time ([a message's time](#a-messages-time)) are asked of Android's store besides, a page at a time, and every other list asks it the same way; while changes to the store are watched the answer is shared. So every list meets a chat's messages in one order, and a chat is in one of the inbox and Archive. When the store does not tell them, those with a row are taken from `derived.db`; one without a row then comes late, and its chat can be in both until a later read.
- Starred and the recycle bin go through the notes. One chat goes through its rows, the messages that have none and the picture messages that may have changed.
- While messages have no row, as during the first import, who each is from or to is read first, without its text, and only those that the list can show are read whole. What this read cannot tell is read whole too, so nothing is left out because of it. It is not kept for a later list. An act on a whole chat narrows the messages in the same way.
- The other lists (Archive, Spam, Blocked and the category tabs) use one pass over the ids and dates of all messages, as Android's SMS table has [no index on date alone](https://android.googlesource.com/platform/packages/providers/TelephonyProvider/+/refs/heads/android17-release/src/com/android/providers/telephony/MmsSmsDatabaseHelper.java). The result is kept in memory only while changes to the store are watched, and is read again after one.
- A message is shown with what its row says only when kind, id, date, box, thread (where both are known), parties (`party_mark`) and `exact_print` agree (`DATA-42`). Otherwise it shows as not yet sorted, with the notes of exactly that message. A list leaves a message out on the word of its row alone only when the thread is known and agrees too. The sender or recipient of an SMS is among the light columns. Who a picture message is from or to is asked, without its text, for one that a row would leave out and that [may have changed](#who-a-picture-message-is-from-or-to). An act on a whole chat takes in the messages its reader shows.
- **A list that cannot be worked out says so.** It is never shown as empty.

### Role lost and regained

| Moment | What happens |
|--------|--------------|
| Role lost | Android may [stop the app](https://android.googlesource.com/platform/packages/modules/Permission/+/refs/heads/android17-release/PermissionController/role-controller/java/com/android/role/controller/model/Role.java). Nothing is sent, fetched or written to Android's store, and no message is alerted; the app tries to alert once that it lost the role. Unfinished work stays as it is. Removing for good, restoring and backing up become `PAUSED` |
| Role regained | Change no floor. Run the missed-alert check (`DATA-18`), which keeps what the other app saved silent where `creator` is known to work, and a full light pass, and do the whole [start](#operations) again, which goes on with unfinished work. Paused operations resume through their workers. If anything was read while we were not the default, read it again once the three hours have passed (this last reading is not built yet, `ROLE-6`) |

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

States are `WAITING`, `RUNNING`, `PAUSED`, `DONE`, `FAILED`. A `RUNNING` operation found at start was interrupted and is resumed as the tables below say.

**When is "the next start"?** The first time a process of the app receives an SMS or MMS, is opened by the person, or hears of a phone restart or an app update. A process that Android starts for anything else (a scheduled job, a send result, a button in an alert) does that work only. Until then, other interrupted work waits. While the process is alive, its own workers carry on and recovery does not run again, except as below.

**The order of a start.** One step that fails stops no other.

1. Held messages (`DATA-19`), the reserve, the clock, the alert floor, then missed alerts (`DATA-18`).
2. Full sorting of the message the process started for, if there is one, so that no alert waits for a database.
3. Unfinished sends, then picture downloads.
4. The work that needs the databases: the data layer's start; then unfinished removals, restore and backup, started in that order and not waited for; the [alert snapshot](#the-alert-snapshot), and what follows sorting.
5. The check for low storage.

| Later, in the same process | What runs again |
|------|------|
| An SMS or MMS received | After its alert: a check for missed alerts that could not finish, sorting, the download of a picture message, held messages if this one was held, the clock and storage |
| The app is opened | Held messages, the reserve, the clock, the floor, missed alerts and the data layer's work. Not sends and downloads |
| The time is set | The clock, the floor and missed alerts |
| The role is regained | The whole start |

A check for missed alerts that could not finish is also made once more by itself, after 30 seconds. In the [reduced state](#a-second-chance) the work that needs the databases, and sorting, are left out.

Only one unfinished `RESTORE` or `BACKUP` exists at a time; asking again joins the one there is. The [first import and the rebuild](#first-import-and-rebuild) have no operation row.

A restore from **another file** is the exception. Once the person confirms, the unfinished one is ended (`FAILED`, after removing any half-written message of its own) and a new one starts. Messages it already added stay, and pairing keeps the new one from adding them twice. A `PAUSED` restore never blocks a new one.

## Receiving

A new message is first put in Android's store. Then the person is alerted. Only then is it sorted.

### Why the store write comes first

Android does not deliver an SMS to the app a second time if the app dies while receiving it: the delivery is [marked failed and Android drops its own copy](https://android.googlesource.com/platform/frameworks/opt/telephony/+/refs/heads/android17-release/src/java/com/android/internal/telephony/InboundSmsHandler.java). So **`DATA-15`: nothing that can fail runs before the write.** No database of ours, no migration, no settings read, no contact lookup, and an application start that does no work of its own. The one exception is a picture notice: reading it, and looking in Android's store for the same notice, [have to happen first](#downloading-a-picture-message). If the look-up fails, the notice is saved. The [second chance](#a-second-chance) also reads before it writes, and a failed look-up there never stops the save.

The short gap between Android handing over the message and our write finishing cannot be fully closed by the app. A [second chance](#a-second-chance) covers one death in it, for an SMS and for a picture notice; a forced stop there still loses the message. The gap is kept as small as possible, and measured in Phase 2.

### SMS steps (`DATA-16`)

| Step | What happens | Saved before it | If the app dies here | Next start |
|------|--------------|-----------------|----------------------|------------|
| 1 | Join the parts of the message and insert it: inbox, `read`=0, `seen`=0, `date`=arrival time, `date_sent` from the network, SIM. The thread is left for Android to fill in | nothing | The [second chance](#a-second-chance) saves it. If that fails too, it is lost | Nothing to find |
| 2 | Read the alert snapshot, run the quick code check, apply the snapshot rules below, post the alert on the channel the quick check picks | the row in Android's store | Message is safe, not alerted | `DATA-18` alerts it |
| 3 | Set `seen`=1 on the row once Android shows the alert (below), or when the alert was held back on purpose. If the phone does not allow the alert, or it is not showing, leave it 0 | row and alert | Alert shown, row still `seen`=0 | `DATA-18` posts under the same notification tag. An alert still showing is updated silently; one already dismissed shows once more |
| 4 | Full sorting, write `message`, extracted values and index | row | Message shows in All, unsorted | The light pass finds it and sorts it, then checks for a recent code that has not sounded (below) |

- **An arrival time is never given twice.** It is now, or the next millisecond that this process has not given yet. So two messages with the same words can always be told apart. A wrong clock still leaves a wrong `date` in the store (see [a message's time](#a-messages-time)).
- Steps 2 and 3 run inside the time a broadcast receiver is allowed, about [10 seconds](https://developer.android.com/develop/background-work/background-tasks/broadcasts). Step 4 runs after the alert, with ids only. If the process ends first, the light pass sorts the message.
- **The alert waits for nothing:** not sorting, not a migration, not an import.
- **A message that cannot be read is never dropped or cut short without a word.**
  - *No part readable:* the raw parts are kept as a held file under `incoming_hold/`, the app alerts "A message could not be read", lists it in All, and tries again after an app update. It goes to the reserve if need be, like any held file (`DATA-19`), and the second chance knows it by its raw bytes. If neither can be written, the alert says that a message could not be read or kept, and to ask the sender to send it again.
  - *Some parts readable:* the row is inserted first (`DATA-15`), then the raw parts are kept in a file that holds the row's id. The message shows a note that a part is missing, read from that file, so it survives a restart. The file is never inserted by itself and is deleted with the message.
- **An alert counts only when Android shows it.** Android drops a notification over its limit for one app without saying so: 25 on Android 10 and 11, 50 on 8, 9 and 12 to 17 (read in Android's source; the 25 was seen on an Android 11 emulator). The group header Android adds counts too, and a phone maker may change the number. The app adds a header of its own only for a chat with two or more alerts, and only while less than half of the places are taken. Android 17 [adds a header from two alerts on](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android17-release/services/core/java/com/android/server/notification/GroupHelper.java) and gives it another id than older versions, so the app recognises its own alerts by their tags and never takes any other for one of them. So after posting, the app checks that the alert is there, without holding up the next message.
  - The app keeps room under the limit: a fifth of the places stay free, besides the summary's own. Ordinary alerts give way first, then warnings such as "Not sent", then the oldest code. Messages that give way are counted in one summary alert, "N more messages", and stay unread. A last-copy alert (`DATA-19`) never gives way, so if last-copy alerts alone fill the limit, a new code cannot show.
  - **The codes showing are always the newest ones.** Codes received since the process started are ordered by when they were received (time since boot) and count as newer than all others, so a code just received is the newest whatever the phone's clock says. All others are ordered by message time (`list_date_ms`). A code takes the place of the oldest showing code only if that one is older; one older than every code showing pushes out no code and no last copy: it takes a free place, or an ordinary alert's, else the summary counts it, else its row stays `seen`=0 without a sound. So a code the app never got to alert, because it died, is not silenced by older ones.
  - If a code's alert is not there, room is made by the rule above and it is posted again, up to three times in all. Any other that is not there is counted in the summary.
  - **The number in the summary** counts only messages whose own alert is not showing. An alert that Android lists late, after the summary has counted it, is taken out of the count again **(Proposed)**.
  - **Before the app removes an alert to make room**, it sets that row back to `seen`=0 (a held message's file is unmarked), and sets it again once the summary that counts it is showing. So a death in between never leaves a message marked as seen with no alert. Where the summary cannot be shown, for example with its channel switched off, an alert may be taken down without being counted. One that had already sounded stays `seen`=1, and the message stays unread in the inbox; one never alerted stays `seen`=0.
  - A row whose alert Android dropped, and that the summary does not count, goes back to `seen`=0 too, for `DATA-18`. One the person swiped away stays seen. It is not posted again by the same process, except for a code found in it since, and a later post that is not made is not taken for one that was heard.
  - Android 15 and later [quiet many alerts that come in a row](https://developer.android.com/develop/ui/views/notifications) themselves. The app does not work around that.
  - From Android 8.1 on, Android lets one app [make a sound once a second](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/services/core/java/com/android/server/notification/AlertRateLimiter.java). A code that comes within a second of another message of ours is shown, but may have no sound of its own.
- **The channel** **(Proposed)** comes from what is already in memory, first match wins: a code → codes; a sender in a `spam_rule` and not trusted → spam; ending `-P` with no money movement word (`RULE-27`) → offers; an ordinary phone number → people; a sender code the app's own list files under Money → money, under Orders → orders; anything else, or a list not loaded yet → other. If the quick check fails or runs out of time, the message is treated as one with a code (codes are never held back), its channel is other, and its arrival time is noted as unchecked. Sorting may later update the alert, without sound.
- **A code found late.** The quick check and full sorting read the same text by the same rules (RULE-17), so they normally agree. If the quick check failed or ran out of time and full sorting finds the message protected as a code, the sender is not blocked and the first alert made no sound, the app alerts once more on the codes channel, under the same tag. A message never gets more than this one extra alert; `code_alerted` in `message` is set once the codes channel has alerted it, by the first alert or by this one, and only once the alert is showing. Each start, and each light pass once it has sorted new rows, also looks for messages not older than 24 hours that are protected, not `code_alerted`, unread, at or after the alert floor, not another app's and not from a blocked sender, skips those in hand (`DATA-18`) or whose receive steps are still running in this process, and alerts the rest, so a crash in between does not silence a code. The check for missed alerts (`DATA-18`) does not go by this column, but by `seen` in Android's store. Import and restore write their rows as `code_alerted`, so old codes never ring. Sync does too, except for unread incoming rows, not older than 24 hours, at or after the floor that are not another app's (`DATA-18`): such a code may not have sounded yet. If it already had, it can sound once more.
- If full sorting then marks the message "Possible scam", the alert already posted is updated without sound, and its links and buttons follow the mark ([RULE-43](sorting-rules.md#8-possible-scam-and-warnings)). If a word rule places it in `SPAM`, the alert is updated without sound to say it moved to Spam. A message with a code is never treated either way.
- **Notification tag:** `kind`, `provider_id` and the arrival time in milliseconds (for picture messages the stored time, which Android keeps in whole seconds), so an alert can never be updated or removed for another message that reused the id. A held message has no id yet, so its alert has a tag of its own (`DATA-19`). Never the fingerprint: apps with notification access [can read tags](https://developer.android.com/reference/android/service/notification/StatusBarNotification), and could try every code against it.

| Snapshot rule, used on receive and by `DATA-18` | Alert |
|------|-------|
| Blocked sender | Held back on purpose, `seen`=1 |
| Exact repeat of an alerted message (a `date_sent` of 0 never counts) | Held back on purpose, `seen`=1 |
| Sender in a `spam_rule`, not trusted, no code | Silent |
| Muted sender or muted group chat, no code | Silent |
| Anything else, including any code from a sender not blocked | Alert |

- The same message can arrive twice after a power cut, because Android [redelivers what it had not finished](https://android.googlesource.com/platform/frameworks/opt/telephony/+/refs/heads/android17-release/src/java/com/android/internal/telephony/SmsBroadcastUndelivered.java). Both rows are kept, because a duplicate is better than a loss. After step 1, if an identical row (sender, text, `date_sent`) already has `seen`=1, the new one's alert is held back **(Proposed)**. A `date_sent` of 0 never counts as a repeat.
- Before the first unlock after a restart, Android [holds messages back](https://android.googlesource.com/platform/frameworks/opt/telephony/+/refs/heads/android17-release/src/java/com/android/internal/telephony/InboundSmsHandler.java) and shows its own generic alert. We alert after unlock.
- When storage is completely full, Android [refuses the SMS to the network](https://android.googlesource.com/platform/frameworks/opt/telephony/+/refs/heads/android17-release/src/java/com/android/internal/telephony/gsm/GsmInboundSmsHandler.java) before any app sees it. Where Android's announcement of that refusal (`SMS_REJECTED_ACTION`) reaches the app and gives lack of space as the reason, the app alerts without a text; for any other reason it does nothing **(Proposed)**. The app also warns once when its free space falls under 100 MB, and again only after it has been above 200 MB **(Proposed)**.
- A class 0 ("flash") message is saved like any other, and a "replace" type message is saved as a new row and never overwrites one **(Proposed)**.
- We never add to Android's system block list, because Android [deletes those messages before any app sees them](https://developer.android.com/reference/android/provider/BlockedNumberContract). Our blocked list is our own.

### Alert buttons

At most three, in this order: "Copy" for the first code, "Copy" for the second, "Reply", "Mark read". What does not fit is left out.

- **Copy** shows while "Copy button in alerts" is on. Where the content is hidden there is one "Copy", which does not tell how many codes there are. It asks to unlock first on a locked phone unless "Copy codes while the phone is locked" is on. Under app lock it asks the app to unlock (that page is not built yet). The copied text is marked as sensitive.
- **Automatic copying**, when on, copies the first code, once for a message, as it is received or as a code found late. It does not happen under app lock, or on a locked phone unless "Copy codes while the phone is locked" is on.
- **Reply** takes text in the alert only for a chat with one person and a settled SIM, and not under app lock. On a two-SIM phone the button names the SIM. The answer goes on the SIM the alert was built for, also on a phone with one. A SIM counts as the person's choice only if the button named it, and the button's intent says whether it did. Any other, as with an alert built with one SIM or before an update that added this, must also be the one the chat would use when the answer comes. If that SIM is gone or changed, or is not the chat's where it must be, or the alert names no SIM, nothing is sent, the text is kept and an alert asks to choose. An alert built while the SIMs could not be read has no SIM to name, and its "Reply" opens the app. Otherwise it opens the app (the chat screen is not built). There is no "Reply" for a sender that cannot be answered, for a message marked "Possible scam" or moved to Spam, for a held message, or in the reduced state. The alert of a downloaded picture message belongs to the chat that the inbox list files it under, with everyone in it, so a group's is grouped as the group and its "Reply" opens the app. Where the people cannot be read, it has no "Reply" at all. Until the download, the notice's alert goes by the sender alone, the only person the notice names.
- **A typed answer** is first written to a small private file, then handed to Android at most once. It leaves the chat's draft as it was. It is not sent, and is kept as the chat's draft with a "Not sent" alert, if it is for a group, app lock is on or cannot be read, the app is in the reduced state, or it is over 20,000 characters. One that an ended process left is kept and told at the next start, never sent. A message that was answered is marked read.
- **Mark read** marks the message read and removes the alert. Buttons that Android suggests by itself are switched off.
- **Lock screen and app lock.** A message's alert is private; what the lock screen shows of it is also up to the phone's own settings. Under app lock, or when built on a locked phone with "Hide content on the lock screen" on, the alert holds no message text and no code. While the app's process lives, alerts that are showing are built again when the screen goes off or on and when the phone is unlocked. All of them are, those with a code first and then the newest, about four a second because Android drops faster updates: with the most that Android shows, the last one changes after about twelve seconds. Once it has ended, or while Android has paused it (seen on Android 17 within a minute of leaving the app), an alert stays as it was last built: one built while the phone was unlocked can still show its text on the lock screen, if the phone's own setting is to show everything there, and one built while it was locked shows its text only in the app, or once a paused app runs again.
- Tapping an alert opens the app. Opening that exact message is not built yet.

### A second chance

The `SMS_DELIVER` broadcast that the default app saves from is followed by [`SMS_RECEIVED`](https://developer.android.com/reference/android/provider/Telephony.Sms.Intents), which carries the same message. If the delivery died before the save, the message is saved from that second broadcast (part of `DATA-16`). On emulators with Android 8, 11 and 17, Android announced the message once more after the process was ended, and an experiment app saved it, also for two messages back to back. The product does this; whether it holds on real phones is open.

| Case, with the SMS role | What happens |
|------|------|
| This process saved or held the delivery | Nothing. Deliveries are counted, so two equal messages are two |
| The same sender, text, sent time and SIM is in a held file, in the reserve, or on a message in Android's store that arrived in the last 10 minutes **(Proposed)** | Nothing |
| Anything else, or a look-up fails | Saved once, as in step 1, or held (`DATA-19`), and alerted |

- **When in doubt, store:** a double is better than a loss. A message with no sent time is always stored, so a double of it is possible.
- An identical message with the same sent second is taken for the same one.

**A picture notice** has the same second chance. `WAP_PUSH_DELIVER` is followed by `WAP_PUSH_RECEIVED` with the same bytes and SIM, sent to every app that may receive picture messages ([Android's code](https://android.googlesource.com/platform/frameworks/opt/telephony/+/refs/heads/android17-release/src/java/com/android/internal/telephony/InboundSmsHandler.java)). Read in Android's source, to be seen on emulators.

| Case, with the SMS role | What happens |
|------|------|
| Delivery reports, read reports and other push messages | Nothing |
| This process saved or held the delivery | Nothing. The delivery is known by a hash of its bytes and SIM, in memory |
| The notice is held in a file, waits in Android's store, or a message fetched from it arrived in the last 10 minutes | Not saved again. It is alerted if the first process ended before the alert (`DATA-18`, `DATA-19`) |
| Anything else, or a look-up fails | Saved once, as in [step 1](#downloading-a-picture-message), or held (`DATA-19`), and alerted |

- **A notice that was fetched is gone,** and the second chance may not read our database. So the fetched message carries the notice's content location and transaction id on its row in Android's store (`ct_l`, and `retr_txt` with its character set, which Android's own reader of a message accepts). The download address so stays on the row for as long as the message does, where an app that may read SMS can see it.
- **What stays open:** a fetched message that was removed for good before the second announcement, or one dated more than 10 minutes before it (a clock set forward), gives a second waiting notice. So does a waiting notice that the person or another app removed before the announcement reached a new process. A different notice that reuses the transaction id, content location and SIM of one fetched in those 10 minutes is taken for it, and is lost if its delivery died.
- **The app never crashes in Android's way.** It ends its own process instead. Android [skips an app that is crashing](https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-8.0.0_r1/services/core/java/com/android/server/am/BroadcastQueue.java) when it announces the message again: on Android 8 and 11 emulators, one crash before the save lost the message for good, while a process that was simply ended got it back. On Android 17 the message came back after a crash too. On Android 8, a crash after the save lost nothing, but the alert waited until the app next ran, where an ended process alerted at once. It is also not only about a message in hand: while the box that says the app has stopped is open, Android takes the app for one that is still crashing. On the Android 8 emulator a message that came while the box was open, after a crash that had nothing to do with messages, was lost for good; on Android 17 it came only after the box was closed. Android 8 shows the box at an ordinary crash with the screen on; Android 11's code shows it when an app crashes again soon after, though two crashes within a minute showed none on the emulator, and the messages after them were saved at once. So:
  - Anything thrown while receiving, before the save, is caught, and the message goes the way of a refused save (`DATA-19`): held file, reserve, last-copy alert. After the save it is caught too, and the alert is tried once more; if that fails as well, the row stays `seen`=0 for the check for missed alerts (`DATA-18`).
  - For anything else that fails, on any thread and at any time, the app's own handler for uncaught errors ends the process. It never passes the error on to Android, so no box appears, and the next message, or the second announcement of one in hand, finds an app that Android can start. It then saves the message, or the check for missed alerts brings the alert of one already saved.
  - **A message in hand goes first.** The process ends only when no message is in hand, or after 2 seconds at most **(Proposed)**: until then the receiving thread goes on to its save, held file or last-copy alert, and to its alert. At a start for an incoming message, no other work of the app runs before that message is safe, so an error in start-up work cannot take it along each time.
  - **An error that repeats must not lock the person out.** The handler notes the time, the kind of each error and the step that was running, never message content. After two such ends within 5 minutes **(Proposed)** the app starts in a **reduced state**:
    - It receives, saves and alerts, checks for missed alerts (`DATA-18`), retries held messages (`DATA-19`), fetches picture messages, and finishes sends already begun. It leaves out sorting, search, imports, backup and other upkeep, and any step that itself ended the process twice; receiving is never left out.
    - Its screen (not built yet) says that something keeps failing. Below that is a plain list of the newest messages, read from Android's store alone (`DATA-1`) and behind app lock if that is on, with "Try again" and a way to choose another SMS app. An alert opens this list. "Reply" in an alert is not offered; a reply that still comes in is kept and not sent, and the person is told: one from an alert as the chat's draft, one from the call screen as a "Not sent" message.
    - It ends with "Try again", an update of the app, or at the first start after 24 hours **(Proposed)**; the app then starts as usual.
  - The handler is set at the earliest point the app has, before its own content providers do any work. A crash reporter in the `play` version records the error and then calls this handler; neither calls Android's.
  - The next time the app is opened after such an end, it says once that it closed because of an error (the line on screen is not built yet).
- What can still lose a message: the app dying both times, a crash that the app's own handler cannot catch (in native code, for example), or a forced stop, before the save; and a message that comes while Android shows its box after such a crash.

### A message's time

A message received while the phone's clock was far behind keeps that old `date` for good. Android's row is not changed. But:

- When a message's arrival time is more than a day earlier than the network's sent time, lists, search, every newest-first order a person sees, message ages ("Delete old codes", "Clean inbox"), the 24-hour limit and the alert floor use the sent time (`list_date_ms`). A sent time within a day of arrival is not used. One more than a day after arrival is used also when it is later than now: while the clock is still behind, the right one always is; the cost is that a wrong future time from the network puts a message at the top, where it is seen.
- That heals **(Proposed)**: when a message arrives whose arrival and sent time are within a day of each other, the clock is right, so a row whose `list_date_ms` came from its sent time and is more than a day later than now goes back to its arrival time.
- An unread, unseen row saved by us whose arrival or sent time is within the last 24 hours counts as recent, so a clock less than a day behind silences nothing **(Proposed)**.
- With no sent time, an unread, unseen row of ours saved since the clock last went back counts as recent and as at or after the floor, whatever its date, also when the check that reads it is the first to see the clock corrected. The app tells such a row by its id, higher than the highest it had noted before the clock went back. Only a step back of more than an hour counts here, and for 24 hours after it, measured by time since boot or by the corrected clock **(Proposed)**.
- "Copy" in the list stays for 24 hours by the same time and rule as the alerts ([RULE-21](sorting-rules.md#5-codes)).
- `date_ms` stays for identity, fingerprints, the order of import and what is written to Android's store. A message shown straight from Android's store, not yet imported, gets its time the same way.

### The alert snapshot

`alert_state` is a small file in the app's private storage (`DATA-17`). It holds what the alert needs: a format version, the blocked, muted, trusted and `spam_rule` sender keys, the muted group chat keys, each SIM's country, the alert settings, the app lock switch, "Hide content on the lock screen", "Copy codes automatically", "Copy codes while the phone is locked" and "Copy button in alerts". It holds no message text. It is replaced whole (`DATA-38`).

The **alert floor** (the time from which missed alerts count) is not in it. It has a file of its own, `alert_floor`, with a copy in `phone_state`.

- **If it is missing, unreadable or from a newer version: alert**, with sound, and behave as if app lock is on: sender only, and "Copy" asks to unlock. Nothing is copied automatically.
- "Copy codes automatically" does nothing while app lock is on, or while the phone is locked unless "Copy codes while the phone is locked" is on.
- It is a copy of `user.db` and the settings, rewritten at every start once they are ready, and around each change. If a louder state cannot be written, the file is deleted, so that alerts err towards sound. A rewrite that failed is tried again after 5 seconds, 1 minute and 10 minutes.
- Write order, so that a crash always errs towards alerting. A change that makes alerts **quieter** (add to blocked, muted or spam, or mute a group; remove from trusted): database first, then file. A change that makes them **louder**: file first, then database. For the privacy settings, a change that hides more is written to the file first, one that shows more to the file last.

### A message saved but never alerted (`DATA-18`)

At every start, once any incoming message has been stored, when the role is regained, when the time is set and when the app is opened, look in Android's store for incoming rows that match **all** of these. The check needs the role.

| Condition | Why |
|-----------|-----|
| `seen`=0 and `read`=0 | No alert was recorded and nobody opened it |
| Not another app's | The other app saved it, and alerted it |
| Arrived at or after the alert floor | Messages from before we first became the default, or from before the first import, do not alert |
| Not older than 24 hours, so a row dated in the future after the clock went back still counts | An old backlog must not ring |

**Whose row it is.** Android's `creator` column names the app that inserted a row ([SMS](https://developer.android.com/reference/android/provider/Telephony.TextBasedSmsColumns#CREATOR), [picture messages](https://developer.android.com/reference/android/provider/Telephony.BaseMmsColumns#CREATOR)). The [SMS](https://android.googlesource.com/platform/packages/providers/TelephonyProvider/+/refs/heads/android17-release/src/com/android/providers/telephony/SmsProvider.java) and [picture message](https://android.googlesource.com/platform/packages/providers/TelephonyProvider/+/refs/heads/android17-release/src/com/android/providers/telephony/MmsProvider.java) stores fill it in on an ordinary app's inserts, into the inbox too. `creator` may silence a row only on a phone where it is known to work **(Proposed)**: after one of our own inserts, in each of the two stores, it is read back. Unless it is exactly our package, `creator` counts as unreadable on that phone, and until it has been read back it does too. The answer is kept in `phone_state`, never in a backup. A row is **another app's** only if `creator` can be trusted so and names another app. Such a row, unread and unseen, is marked `seen` without an alert. Every other row is treated as ours: an extra alert is better than a silent code. So rows SabSorted saved before losing the role still ring.

**At or after the floor** is compared at the row's own precision: a picture message's time is kept in whole seconds, so for it the floor is cut down to the second. This holds wherever this page compares a message with the floor.

A message is in hand until its alert is confirmed as showing (or is held back on purpose), not only until it is saved, and the check skips messages in hand. Each match goes through the snapshot rules above, and one already sorted into `SPAM` is silent. It is then marked `seen`, once its alert or the summary that counts it is showing, or when the alert is held back on purpose. More than five alerts together give one summary alert, except that a message with a code gets its own, as far as the limit allows (`DATA-16`). Missed codes are alerted oldest first (by `list_date_ms`), so the newest sounds last; which stay showing is the rule of `DATA-16`. Held messages with no row and no alert are alerted here too. Other unseen rows are marked `seen` without an alert and stay unread.

- The alert floor is set to now when the app becomes the default SMS app for the first time, but no later than a message SabSorted has already saved. If the app cannot tell that it is the first time, it sets none then, and the 24-hour rule below applies. **Regaining the role changes no floor.** The floor is also kept in `phone_state`. If `alert_floor` has none, that copy is used.
- **The floor is never later than an incoming message just received** (not a restored or sent one). If it is, it is lowered to that message's time.
- **A floor that was there and is lost is always written as the start of the 24-hour window**, never as a message's time and never as "now", either of which could silence a message saved but not alerted. The first floor of all, when a message writes it, is that message's arrival: before it the app had saved none. A floor is written right after an incoming message is saved or held, if not before, and by this check. A second small file beside it records that there has been one.
- What restore or XML import adds is written with `seen`=1, so neither rings.
- The first import writes nothing to Android's store. Old rows do not ring: they are another app's, from before the floor, or more than 24 hours old.

### When Android's store refuses the message (`DATA-19`, `INCOMING_HOLD`)

| Step | What happens | Saved before it | If the app dies here | Next start |
|------|--------------|-----------------|----------------------|------------|
| 1 | The insert fails or returns id 0 | nothing | The [second chance](#a-second-chance) saves or holds it | Nothing to find |
| 2 | Write one file under `incoming_hold/` (`DATA-38`): a random id, sender, text, both times, SIM. For a picture notice the notice as it came, which holds content location, transaction id, expiry and size. A repeat of a notice already held is not held again | nothing | A complete file, or none | A complete file is retried |
| 3 | Alert by the snapshot rules above, so a blocked sender stays quiet, under the held message's own tag; once the alert is showing, mark the file as alerted; show the message in All and in its chat as "Not saved yet" | the file | File is safe | Alert again if not marked |
| 4 | Retry the insert, on a growing delay (1, 5, 15 and 60 minutes, then every 6 hours, for as long as it takes), at every start and each time the app is opened, under the hold worker's lock. First mark the file as tried. Use the arrival time saved in the file, and set `seen`=1 if already alerted | the file, marked as tried | Maybe inserted, file still there | A file **not** marked as tried was never inserted: insert it. **For one marked as tried, look in the store first:** an SMS by sender, text, arrival time to the millisecond, sent time and SIM; a picture notice by transaction id, content location, SIM and arrival time together. One row answers for one file only. If present, do not insert again; if in doubt, insert |
| 5 | Note in the file that the message is stored, so that it is never inserted again, then delete it | the row | Both exist | Step 4 finds the row and deletes the file |

Once a held message has a row, its alert is either used for the row, under the same tag, or cancelled once the row's own alert shows, or the person has dismissed it, so one message never stays shown twice.

Whether a message is a repeat for the **alert** never decides whether it is **stored**: every delivery held here ends up as its own row.

**If a new file cannot be written** (for example, storage is full), the message goes into the **reserve**: a private file of 256 KB made in advance, with room for several messages, written in place, so it needs no new space **(Proposed)**. It is made when the role is gained and checked at each process start, never before an incoming message is stored. Each place in it has a length and a checksum and is forced to disk, so a half-written one is recognised. A message kept there is read back to check it, then treated like any held file. Whether this works on a full phone is to be proven in Phase 2.

**Only if the reserve fails too** is the alert the last copy, and the app says so:

- Android cuts alert text at [1,024 characters](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android17-release/core/java/android/app/Notification.java), so a longer message is posted as several numbered alerts, of 1,000 characters each. The app also keeps the text in memory while it runs, for the page a tap opens.
- Its content is shown even with app lock on, but is hidden on the lock screen. It is posted for a blocked sender too, then without sound.
- A picture notice has no text to keep. Its last-copy alert says who sent it, that a picture message is waiting and could not be kept, and to ask the sender to send it again.
- If last-copy alerts alone fill Android's limit, a further last copy, or a new code, cannot be shown.
- It is lost if dismissed, or if the phone restarts, and cannot be shown if notifications are blocked. The app never says the copy is complete unless it is.
- If a second try for the same message fails too, its last-copy alert replaces the first. If a later try saves or holds the message, the last-copy alert is removed, only after the message's own alert is confirmed (or held back on purpose). That holds only while the process that posted it still runs: after it has ended, the last-copy alert stays, also once the message is saved.

## Downloading a picture message

First a short notice arrives that a picture message is waiting. The app saves the notice, then fetches the message. The app must [store picture messages itself](https://android.googlesource.com/platform/packages/services/Mms/+/refs/heads/android17-release/src/com/android/mms/service/MmsService.java).

Incoming states: `MMS_WAITING`, `MMS_DOWNLOADING`, `MMS_READY`, `MMS_FAILED`, `MMS_UNSAVED` (fetched, not yet stored), `MMS_EXPIRED`, and `MMS_GONE` for a message the network's server says it no longer has.

| Step (`DATA-20`) | What happens | Saved before it | If the app dies here | Next start |
|------|--------------|-----------------|----------------------|------------|
| 1 | Read the notice and insert it into Android's store, `seen`=0, then its sender address, unless it is a repeat (below). If refused, hold it as in `DATA-19` | nothing | Before the row: the [second chance](#a-second-chance) saves it. If that fails too, it is lost. Between the two writes: a notice with no sender (below) | No row: nothing to find. A row: step 3 |
| 2 | Alert, set `seen` once it shows | the notice row | Safe | `DATA-18` |
| 3 | Create the operation, `MMS_WAITING` | notice row | Notice with no operation | Download recovery creates one, also for a notice that another app saved |
| 4 | Change `MMS_WAITING` to `MMS_DOWNLOADING` and [ask Android to fetch](https://developer.android.com/reference/android/telephony/SmsManager) into a private file, a new one for each attempt | operation | Android may finish without us | If the file is complete (below), use it. If nothing after 10 minutes of running time or a restart, back to `MMS_WAITING` |
| 5 | Save a random `write_id` in the operation. Then write the message to Android's store **as a draft**, with that id as its transaction id, recording `new_provider_id` first thing after the first row; add its addresses, subject and parts and check they are complete. The row also carries the notice's content location and transaction id, for the [second chance](#a-second-chance). Then one update moves it to the inbox, setting `read`=0 as well (Android [marks a row read](https://android.googlesource.com/platform/packages/providers/TelephonyProvider/+/refs/heads/android17-release/src/com/android/providers/telephony/MmsProvider.java) when it is inserted outside the inbox) and the notice's `seen` value | the fetched file | A hidden half-written or whole draft, or the visible message | A message with this `write_id` in the inbox: go to step 6. A whole draft: move it, then step 6. An incomplete one: delete it and write again from the file |
| 6 | Run the code check below, so that no code waits for a lock or for user.db; then move any decisions from the notice to the new id with its new `fingerprint`, `exact_print` and `identical_count`, delete the notice (identity checked), delete the files, `MMS_READY` | complete message | Notice and message both exist | Find the complete message by `write_id`, finish step 6. No second alert unless the code check asks for one |
| 7 | [Send](https://developer.android.com/reference/android/telephony/SmsManager) the acknowledgement ("retrieved") to the network's server and keep `ack_state`. Android's [download code](https://android.googlesource.com/platform/packages/services/Mms/+/refs/heads/android17-release/src/com/android/mms/service/DownloadRequest.java) does not do this | `MMS_READY` | The server has not been told, and may announce the message again | Send it again. A failure is retried on a growing delay until the notice's expiry (3 days if it named none), then given up; the message is not touched **(Proposed)** |

- **The network's transaction id can be used again**, so it never identifies a message by itself; Android's own Messaging app [compares it only among unexpired notices](https://android.googlesource.com/platform/packages/apps/Messaging/+/refs/heads/main/src/com/android/messaging/sms/MmsUtils.java). The fetched message is written with a random id of our own, and recovery looks for that id only. Notice and message also differ by [message type](https://developer.android.com/reference/android/provider/Telephony.BaseMmsColumns): a notification (130), a retrieved message (132).
- **A repeated notice is one notice:** same transaction id, content location and SIM as a notice still in the store or held in a file, not expired and not yet fetched. It is not inserted or alerted again. If that look-up fails, insert.
- **A notice can be left with no sender**, because the row and its address are two writes. It shows as "Unknown sender" until a repeat of the notice or the fetched message gives the sender.
- **The half-written draft is never shown**, by us or as a draft of the person's. The notice stays in the inbox until the whole message is there.
- **If the store refuses the fetched message** while the app runs, the state is `MMS_UNSAVED` and the fetched file is kept. The write is retried by the download job on a growing delay, at every start and by "Try again", which never fetches. Storing it and looking for a lost result need no network. Where something that does, such as an acknowledgement, is due first, they get a second job without that condition, so they never wait for the network. A job without that condition fetches nothing and sends no answer, so that nothing fails in it and waits longer for having been offline. It does not expire, and no acknowledgement is sent before it is stored. The code check after the fetch (below) runs once, alerting under the notice's tag; the operation records that it sounded, so the write that succeeds later does not sound again.
- **A fetched file is complete** when Android reported success for that attempt and it decodes to the end. Without that report, only a message that has every part it says it holds, each at full length, counts as complete; a single part cannot show that it was cut, so it is fetched again **(Proposed)**. If the server then says the message is gone, or the notice expires, a single-part file that decodes, fetched without a report, is written as the message.
- **If the notice is gone but the operation is still open**, a whole file is still written as the message; otherwise the hidden rows are removed. "Delete forever" and automatic bin removal end the download operation first (`DATA-22`), so a deleted message does not come back.
- **A notice that cannot be read** is not thrown away: its raw bytes are kept as a held file under `incoming_hold/`, the app alerts that a picture message could not be read, lists it in All, and tries again after an app update. Delivery reports and other push messages arrive by the same broadcast: their message type is read first, so one is never taken for an unreadable notice, and they are not shown as messages.
- Android has [no public decoder](https://android.googlesource.com/platform/packages/services/Mms/+/refs/heads/android17-release/src/com/android/mms/service/DownloadRequest.java) for these notices. The app reads and writes the format with its own code, in the form Android's [own reader](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android17-release/telephony/common/com/google/android/mms/pdu/PduParser.java) takes. Only the [table of content types](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android17-release/telephony/common/com/google/android/mms/pdu/PduContentTypes.java) comes from Android (Apache-2.0).
- **An optional field that cannot be read** (a subject in an odd character set, say) is left out. It never makes a message unreadable. A subject, To, Cc or transaction id in text form is read up to its closing zero byte, whatever its first byte is.
- **Code check after the fetch:** run the quick code check on the downloaded text. If it has a code (RULE-63), the sender is not blocked and the first alert made no sound, alert once with sound on the codes channel, under the new message's tag. The notice's own alert is removed when the message's alert is posted, so both never show. Whether the first alert made a sound is what the running process noted when it posted it, not what the mute settings say now. A sound on a channel that has none, or that cannot be asked, was not heard; on the codes channel one alert is enough whatever its sound. Where nothing was noted, as after the process ended, it counts as not heard, so a code may sound a second time rather than never.
- **Incomplete**, in Android's store, means: a message row (type 132, or 128 when sending) with fewer address rows or parts than its source, a part whose length differs, or a missing subject.
- A crash between the first row of step 5 and recording its id leaves such a row. It is found by `write_id` and rewritten. The notice is never touched by that clean-up.
- No fetched file is deleted before the message is stored (step 6), except when the person or automatic removal deletes it (`DATA-22`). The files live in app storage, not the cache. Each attempt has its own, because a fetch given up as lost can still write later.
- The notice names only the sender, so an alert for a muted group may sound before the group is known. Once fetched, it is updated without sound.
- A failed fetch becomes `MMS_FAILED` and is retried on a growing delay or by hand. A wait noted as begun later than now began before the clock was set back, and is over (`DATA-37`). Past the notice's expiry it becomes `MMS_EXPIRED`. If the server answers that it no longer has the message, it becomes `MMS_GONE` and is not retried by itself. In both cases a single-part file that decodes, fetched without a report, is written as the message first (see "complete" above). The notice stays visible in all these cases.
- When automatic download is off, including while roaming, or the settings cannot be read, it stays `MMS_WAITING`.
- **A fetched file comes from outside.** One over 8 MiB, with more than 200 parts or more than 100 recipients is not fetched again by itself. A file that cannot be read is fetched three times in all, then only by hand.
- Without the role nothing is fetched, written or removed.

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
| `DELIVERED` | A report of success for every part of one attempt | sent |
| `FAILED` | A definite failure, and no part of any attempt was accepted or is still unanswered | failed |
| `UNKNOWN` | No result, or parts disagree | failed, so that [no other app treats it as waiting](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android17-release/core/java/android/provider/Telephony.java) |

The "queued" box is never used.

### Steps (`DATA-21`)

| Step | What happens | Saved before it | If the app dies here | Next start |
|------|--------------|-----------------|----------------------|------------|
| 1 | In one transaction: create `send` as `UNDO_WAIT` with text, attachments, SIM, `message_date_ms`, both prints and, for a picture message, its own `transaction_id`. A send from the message box takes its text and attachments from the draft and deletes it here; a reply from an alert or the call screen brings its own text and leaves the draft alone. A text going to several people separately creates **all** its `send` rows in this transaction | the draft | Either a draft or a send, never neither | Draft, or step 2 |
| 2 | Insert the row in Android's store as failed, using `message_date_ms`. Record its id | `send` | Row may exist without its id saved | Look for the row (SMS: that `exact_print`, claimed by no other `send`; picture: the `transaction_id`, rewriting an incomplete one). Insert only if absent. State becomes `FAILED` ("Not sent") |
| 3 | Wait for the undo time (none when undo is off). `undo_until` is in time since boot | `send`, row | Nothing was sent | `FAILED`. It is never sent by itself |
| 4 | Check the role and that the chosen SIM is present | | | |
| 5 | Commit `UNDO_WAIT` (for a retry, `FAILED` or `UNKNOWN`) to `SENDING` with `handed_at`, then set the row to outbox. **If the commit fails, do not hand over.** If the outbox change fails after the commit: nothing is handed over, and the state is `FAILED`, or `UNKNOWN` if an earlier try may have gone | the above | We cannot know if it was handed over | `UNKNOWN` after the wait below. Never resent |
| 6 | Divide into parts and call [`sendMultipartTextMessage`](https://developer.android.com/reference/android/telephony/SmsManager), one result request per part. If the call throws: `UNKNOWN` | `SENDING` | Android [carries on sending](https://android.googlesource.com/platform/frameworks/opt/telephony/+/refs/heads/android17-release/src/java/com/android/internal/telephony/SMSDispatcher.java) and reports to us later | Results are recorded when they arrive |
| 7 | Record each part result in `send_part` | | Result delivered but not stored | `UNKNOWN` after the wait |
| 8 | Work out the state, update `send` and then the row's box | all part results | State and box disagree | Rewrite the box from `send` |

- **A send from the box needs its draft.** Typing not yet saved is saved first. No draft means no send, so a double tap sends once. A save of the box taken before the send but arriving after it is dropped, or the sent text would come back as a draft for a second tap to send.
- **Leaving the app ends the undo time and sends nothing.** When the app goes off screen, every send still in `UNDO_WAIT` that this process owns goes through the same steps as Undo (below) and its text becomes a draft again. The timer cannot be trusted there, because Android [freezes apps in the background](https://source.android.com/docs/core/perf/cached-apps-freezer), and an unsent message is easier to put right than a wrong one sent. The leaving is counted on the main thread as soon as the last screen stops, before any work that waits, so a timer that ends next sends nothing; only the giving back comes later. The number of leavings is taken at the tap and handed on with the send, also where a text goes through the picture sender first and is then sent as SMS. A send whose undo time has already ended and is being handed over is not stopped: there is no undo after that time. Turning the phone or changing its theme is not leaving. Nor is a see-through window over the app, such as a dialog of another app: the count goes on, though Undo may be covered. Leaving means the whole app goes off screen, not one of its screens. If the app dies before the draft is saved, the message shows "Not sent", as in step 3. If the timer fires more than 30 seconds late, by time since boot, the state becomes `FAILED` and nothing is sent. A reply from an alert or the call screen has no undo time. While the settings cannot be read, the undo time last read is used, or 3 seconds **(Proposed)**.
- With several recipients, step 2 runs for all before any is handed over.
- If an insert in step 2 is refused, none is sent: rows already made are removed, the text goes back to the draft and the person is told.
- If the commit in step 5 fails (full or damaged database), nothing more is handed over and the person is told.
  - **A first try, nobody handed over yet:** the text goes back in the box, as with Undo. If even that cannot be saved, the message stays in the chat as "Not sent".
  - **Some recipients already handed over:** the text is **not** given back. Each of the others shows "Not sent" with its own "Try again".
  - **A retry:** the message stays in the chat, in the state it had. Its text does not go back in the box.
- A send in `UNDO_WAIT` with no `undo_until`, or one in the past, shows as "Not sent"; a failed commit can leave one. Its "Try again" first commits `UNDO_WAIT` to `FAILED`, then goes on as any retry.
- **Text given back never overwrites newer text.** If the chat has a newer draft, the returned text goes first and the newer text follows on a new line; attachments of both are kept.
- At start, an outbox row with no `send` record is set to failed (role held, identity checked), so nothing is left looking as if it is being sent.
- **A failed or outbox row with no `send` record of ours is `UNKNOWN`** (after a damaged `user.db`, or left by another app). It says "Not sure if sent" and warns before trying again, because it may have gone.

**Undo** during step 3: in one transaction change `UNDO_WAIT` to `DRAFT` and put the text back in `draft`, then delete the store row (identity checked). Undo and the timer both run under the send worker's lock and both start from `UNDO_WAIT`, so only one wins (`DATA-35`). Undo is offered only for a send this process owns. A crash in between leaves a `DRAFT` send with a row; the next start deletes the row. The same holds if the store refuses the delete or the look-up fails: the send is kept and the delete is tried again at the next start, until the row is seen to be gone. The text is put back in `draft` only once.

### Results

- Each result request is an explicit `PendingIntent`, marked [mutable](https://developer.android.com/reference/android/app/PendingIntent) so Android can add the error code, and names the send, attempt, part and whether it is a sent or a delivery result. These four are in its **data address**, made of ids only, because Android [treats two requests that differ only in their extras as the same one](https://developer.android.com/reference/android/app/PendingIntent). The `send_part` rows of an attempt are created before the hand-over, so the number of parts is known for each attempt. A result for an old attempt is stored under that attempt.
- All parts accepted: `SENT`. All failed: `FAILED`, unless an earlier attempt has a part that was accepted or is unanswered, which makes it `UNKNOWN`. A mix: `UNKNOWN`.
- **No result** within 10 minutes of running time since hand-over, or a phone restart: `UNKNOWN` **(Proposed)**. This is checked at each start and by one delayed job, not by polling.
- **Late results** still count. `UNKNOWN` can become `SENT` when every part of an attempt is accepted, or `FAILED` when every part of every attempt has failed. If an earlier attempt turns out to be sent, the message shows `SENT`, even if a later try failed.
- **A delivery report can say "failed" or "still trying"**: Android [passes on every report](https://android.googlesource.com/platform/frameworks/opt/telephony/+/refs/heads/android17-release/src/java/com/android/internal/telephony/SmsDispatchersController.java). The app reads the [status inside](https://developer.android.com/reference/android/telephony/SmsMessage#getStatus()) and uses Android's own limits:

  | Status | `delivery_result` | Effect |
  |--------|-------------------|--------|
  | below 32 | delivered | `DELIVERED` when every part of the same attempt has it |
  | 32 to 63 | still trying | none, a later report may follow |
  | 64 and above | not delivered | stays `SENT`; the message says "Sent, but the network could not deliver it" |
  | no report, or not readable | unknown | none |

  Older CDMA networks use other numbers; Android's own reading of them is copied. Parts of different attempts are never added together. A final result is not replaced by a later "still trying". No report ever causes a new send.
- Part limits differ by script, so parts are [counted by Android](https://developer.android.com/reference/android/telephony/SmsMessage), never by counting characters.

### SIM and retry

- The send uses the [chosen SIM](https://developer.android.com/reference/android/telephony/SmsManager). If it is gone at step 4, the send is `FAILED`, or `UNKNOWN` if an earlier try may have gone; the message stays, and the person chooses again. If it is removed after the hand-over, only a result decides: without a clear one the send becomes `UNKNOWN`. **The app never switches SIM by itself.**
- `sim_sub_id` identifies a SIM on this phone only.
- "Try again" is always the person's act. It reuses the same row (a failed row with no record first gets a `send` record, as `UNKNOWN`; not built yet), raises `attempt` and starts at step 4, and only from `FAILED` or `UNKNOWN`, so a second tap does nothing. From `UNKNOWN` the person is warned it may arrive twice.
- **One risk remains:** if the SMS role moves to another app while a row is in outbox, that app may treat it as waiting and send it again. We cannot prevent it.
- A group message sent as separate SMS is one `send` per recipient, each with its own state.

### Picture and group messages

The same states and steps apply, with the differences below. The message and its parts are written to Android's store in step 2 as a send request (type 128) with the send's `transaction_id`. A half-written row has another fingerprint, so it is found by that id and rewritten, as in `DATA-20`. The encoded message goes to a private file, and `sendMultimediaMessage` replaces step 6. One result covers the whole message. The file is deleted when the message is sent, or with the message.

- **Made before the tap is saved.** Files are copied into private storage when attached: at most 10, and none over 64 MB. At the tap, outside every lock, pictures are made smaller and written anew, and the whole message is encoded within the network's size limit (300 KB where the network does not say). The person's own limit can only lower it. A GIF, video or other file goes as it is, except that place data is taken out of MP4 and 3GP files; where it may remain, the app marks the file so that the preview can say so.
- **Who it goes to.** One person and text only is an SMS. Several people are a group picture message or a separate SMS to each, by the setting; files cannot go as separate SMS. A group needs this phone's number on that SIM, so that it can be left out; if it is not known, the person is asked. A recipient in local form is read with the country of the SIM the message goes on, and this phone's number with that of its own SIM. With no known country none is assumed: only the same digits in the same form are one number. Separate SMS leaves this phone's number out too, unless the list holds nothing else; where the number is not known, they go to the list as it is.
- **Flight mode** with Wi-Fi off: nothing is handed over, and the message shows "Not sent".
- **A definite failure** is only one that says the message never left: Android could not connect for lack of setup, data or SIM, or the network's server refused it. Anything else is `UNKNOWN`, because Android may already have tried. So with no signal a picture message can show "Not sure if sent".
- **The wait for a result** is longer than for an SMS, because Android queues picture messages: 35 minutes of time awake, counted from when those ahead are done, and 6 hours at most. `handed_uptime` and `answered_elapsed` serve this count.

### Reply with a message on the call screen (`SEND-15`)

Android's own call service [sends such a reply itself](https://android.googlesource.com/platform/packages/services/Telecomm/+/refs/heads/android17-release/src/com/android/server/telecom/RespondViaSmsManager.java). The app is asked only by a call app, such as a phone maker's, that hands it to the SMS app.

- The SIM the request names is used if it is in the phone, also on a phone with one SIM; if it is not, nothing is sent: the text is kept in the chat and an alert asks to choose a SIM. A request that names two different SIMs is kept and asked about in the same way. Where none is named (no id, a negative one, or not a number), the only SIM is used, and with two nothing is sent and the same alert asks.
- It is handed over at most once. A request given again after the app died is only kept. The same text to the same numbers on the same SIM within 2 seconds of one that was sent is ignored.
- A text that was cut, or is for more people than can be sent to, is not sent in part. What cannot be sent is kept and told; what cannot be kept is told as lost.

### A send that fails afterwards

A send that Android had and that then failed gets a "Not sent" alert, once for each attempt. Up to three within 10 minutes are told one by one; more are counted in one alert. This alert is not posted for "Not sure if sent", or for a chat that is on screen (the chat screen is not built yet). An answer typed into an alert or given on the call screen that did not go, or may not have, is told by an alert of its own, which can say "Not sure if sent", also when it is settled at a later start. The alerts of one send go when it is tried again, found sent, given back or deleted.

## Recycle bin and Delete forever

Deleting moves a message to the recycle bin. It is **not copied**: it stays in Android's store and SabSorted hides it. Other SMS apps can still see it, and it comes back if SabSorted is uninstalled. It is removed for real when its time is up or the person chooses "Delete forever".

Moving to the bin sets `bin_at`. Taking it out clears `bin_at` and sets `kept_at`. The time limit is worked out from `bin_at` and the current setting. Due messages are removed when the app is opened and by the weekly job.

With "Delete old codes" on, the same two moments set `bin_at` on messages in the `OTP` category only (never `PEOPLE`), **in which a code was read**, that are older than 24 hours, read, not starred and have no `kept_at`. A message that is in `OTP` only because the person moved it there, or its sender, is never binned by this. This needs the role. Nothing is moved while a restore or import is unfinished, or while the clock is held (`DATA-37`).

**`DATA-40`: automatic removal needs a confirmed limit.** The limit the person chose or confirmed is also kept in `phone_state`. Automatic removal runs only when the settings read cleanly and match it. The first run confirms the default. It is suspended, and the kept limit cleared, until the person confirms again, after settings were unreadable or reset, or after a restore that did not save the file's bin limit, which includes every import of XML and every restore that was stopped or failed. It also waits or stays suspended after a clock jump ([The clock](#the-clock)), and while a restore or import is unfinished. "Delete forever" by hand always works.

### `DELETE_FOREVER` steps (`DATA-22`)

| Step | What happens | Saved before it | If the app dies here | Next start |
|------|--------------|-----------------|----------------------|------------|
| 1 | Create the operation and its `delete_item` rows in one transaction. Needs the role | the bin entries | All or nothing | Resume |
| 2 | For each item: is `bin_at` the **same** as in the item? An `automatic` one must also still be due under the present, confirmed limit (`DATA-40`). Is the row at (`kind`, `provider_id`) still exactly this message (`DATA-42`)? | items | Nothing changed | Check again |
| 2a | If the message has a download operation, take the download worker's lock and check step 2 again. Then end the operation and remove its fetched files and hidden rows. No operation is created or resumed for a notice with an unfinished delete item | items | Operation gone, message still there | Step 2 |
| 3 | Commit `started`. Delete through the **collection** address, with the id and date in the selection, for SMS also address and text, for a picture message its transaction id and message id, so a reused id cannot match. Empty values are compared with `IS`, because `=` never matches them. Require exactly one row | `started` | Row gone or still there, notes remain | `started` and that message is no longer at that id: go to step 4, **without searching elsewhere**, so an identical twin is never taken for it. Row still there: step 2 |
| 4 | Remove its `message`, extracted values, index rows and code only where `kind`, `provider_id` **and** `exact_print` match, its notification by tag, any text or attachment we kept for a send, then its decision row by `id`. Mark the item done | row gone | Partly cleaned | Repeating each removal is harmless |

- **Never delete an SMS through its own address** (`content://sms/<id>`): Android then [ignores the selection](https://android.googlesource.com/platform/packages/providers/TelephonyProvider/+/refs/heads/android17-release/src/com/android/providers/telephony/SmsProvider.java) and deletes whatever has that id. This holds for every delete in this document. Phase 2 checks that a wrong selection deletes nothing.
- Mismatch at step 2: **no delete**. Match the entry again by `DATA-10`. Its days start anew, so this run never deletes it.
- Restored from the bin, or binned again, since the item was made: the item is dropped.
- The last look at the decision and the limit, saving `started` and the delete are one step for every decision of the person: taking a message out of the bin comes before all of it, or after the message is gone **(Proposed)**.
- "Delete old codes" looks at the star, `kept_at` and the correction in the same transaction that sets `bin_at`.
- Without the role: `PAUSED`.

| After "Delete forever" | State |
|------------------------|-------|
| Android's store | Removed |
| Search index, extracted values, tags | Removed |
| Decisions about that message | Removed |
| Sender lists and sender corrections | Kept, they belong to the sender |
| Backups made afterwards | Do not contain it. One that is being made at that moment does if it had already read it |
| Older backup files | Still contain it until rotated out, and a restore would bring it back |

A message still in the bin **is** in backups, together with its bin entry.

## First import and rebuild

Import reads the messages already on the phone so they can be sorted and searched. It changes nothing in Android's store.

The import runs as unique background work and keeps its position in `sync_state`. There is no operation row.

| Step (`DATA-23`, `FIRST_IMPORT`) | Saved before it | If the app dies here | Next start |
|------|-----------------|----------------------|------------|
| Note the highest SMS and MMS ids, so new arrivals are handled by [sync](#keeping-in-step-with-androids-store) | nothing | Start again | Start again |
| Read a page of 500, newest first by time | the saved position | Page not saved | Read it again |
| Under the writer lock, in one `derived.db` transaction: insert or update rows by (`kind`, `provider_id`), apply decisions, add sort results and index, save the position | the saved position | All of the page or none | Continue from the position |
| Mark import finished in `sync_state` | all pages | Position at the end | Finds no more pages |

A message that cannot be sorted is stored with `GENERAL` and `SORTING_FAILED`, and the import goes on. The inbox shows messages not yet imported straight from Android's store, grouped by a `chat_key` worked out as they are read.

### Rebuild after a rule update (`DATA-24`)

Rows that a changed contact marked are sorted again in the same way. No position is saved: what is left is what still has an older `rule_version`.

| Step | Saved before it | If the app dies here | Next start |
|------|-----------------|----------------------|------------|
| Select rows with an older `rule_version`, newest first by `list_date_ms`, a batch at a time | nothing | Nothing changed | Select again |
| Sort the batch | `rule_version` on each row | Old results stay | Select again |
| Under the writer lock, in one transaction: read the decisions, then replace each row's result, extracted values and index with decisions applied | the old rows | Rows not replaced keep the old result | The rest are still on the old version |

The old result stays visible until the new one replaces it. A rebuild never alerts and never writes to Android's store. **A rebuild never hides a message that was showing** (RULE-51). A `POSSIBLE_SCAM` warning hides nothing, so sorting again may add or remove it. `code_protected` is never taken away, by a rebuild, a contact change or a restore. Only a new act of the person can move such a row to Spam.

**When `derived.db` was lost**, nobody knows what was showing. For messages that arrived before the loss, only the person's direct acts then hide a message: its own spam mark, the bin, archive and the blocked list. Spam rules made before the loss are not applied to them. So old spam may show in the inbox again, but no real message disappears. `derived_lost_at` keeps this true for every later recalculation (`DATA-12`).

## Search index

The index makes search fast. It is a copy of message text, so it follows the message and goes when the message goes (`DATA-25`).

| Topic | Rule |
|-------|------|
| Table | `search_index`, a Room full-text ([FTS4](https://www.sqlite.org/fts3.html)) table with columns `body`, `sender`, `extra`, `name`, one row per `message.row_id` |
| Contents | Message text, the sender address or business name, in `extra` the extracted amounts, dates and payee, and in `name` the names of contacts, apart from the rest so that they can be removed alone |
| What is found | What a list shows: never a binned message or a draft. A message with a part that cannot be read now is found only when all that can be read agrees with its row; otherwise it is left out and the answer is marked incomplete |
| Scripts | English and Hindi. Text is prepared in our own code: Unicode normalised, lower-cased, punctuation (including the Devanagari full stop) and symbols (such as the rupee sign) turned into spaces, so `500` finds an amount written with the sign. The `simple` tokenizer then keeps Hindi vowel marks inside their word **(Proposed)** |
| Digits | Devanagari digits are stored as 0 to 9. A grouped amount is indexed joined and without `.00`: `1,240.00` as `1240`, so `240` does not find it, and `100` does not find `100,200`. A masked account such as `XX1234` is stored also as `1234`. The search words are prepared the same way. A currency word beside a typed number is not asked for |
| Phone numbers | Found in the forms people type: with spaces, hyphens or brackets, with or without the country code. A part of a number typed with `+91` does not find it written without |
| Prefix | Typing the start of a word matches |
| Months | A month name or its short form, in English or Hindi, with or without a year, also becomes a date range on `list_date_ms`, in the phone's time zone. Without a year it means that month of any year. A message matches if it is dated in the range **or** holds the word; other words typed must still match **(Proposed)** |
| Order | Results are newest first by `list_date_ms`. A search without text gives nothing |
| Binned, spam, blocked | Stay indexed. Search filters by `placement` |
| Removal | Rows are deleted in the same transaction as their `message` row. Every connection runs with `secure_delete`. After each `DELETE_FOREVER` run, and each sync pass that removed rows, before the job is marked done, the app runs FTS4 [`optimize`](https://www.sqlite.org/fts3.html) (`INSERT INTO search_index(search_index) VALUES('optimize')`), which merges the whole index into one, so removed words do not linger in old segments. Removed words are still in the write-ahead log after that, so the app then runs `PRAGMA wal_checkpoint(TRUNCATE)`. If a reader holds the checkpoint up, the job is not marked done: the app tries again later, at the latest at the next start. Receiving and alerts do not wait for it |
| Complete or not | Search says that its answer is incomplete while old messages are being read in, and while the newest message has no row or there are fewer rows than messages, and while this phone's numbers cannot be read |
| Repair | The index can be rebuilt from Android's store at any time |

## Updates, damage and Android's own backup

### Migration rules (`DATA-26`)

| Data | On an app update | If damaged |
|------|------------------|------------|
| `derived.db` | Migrate, or delete and rebuild | Delete and rebuild. Receiving and decisions are unaffected |
| `user.db` | An explicit migration for every step, tested from every released version. Never a destructive fallback, also not on a downgrade. A failed migration leaves the file as it is | Set aside and kept, never deleted (`DATA-39`) |
| DataStore settings | Add keys; unknown keys are kept; missing means default | Use defaults, tell the person, suspend automatic removal (`DATA-40`) |
| `phone_state` | Same | Consent counts as not given, the app lock is on, ask again for the folder and the bin limit. While the file can be neither read nor replaced, as when the storage is full, lists and search go on with no own numbers known: a picture message still counts with its row or note when their print fits it with some of its own addresses taken as this phone's. No chat is pinned or muted then, and nothing that needs the numbers is written |
| `alert_state`, held files | Versioned. A newer version of `alert_state` means alert. A held file is never discarded for its version | Held file kept and shown as unreadable |

While `user.db` is migrating or unavailable, an act that would change it is refused with a clear answer and changes nothing; the person can do it again. Receiving and alerts do not wait.

### A damaged database (`DATA-39`)

The project uses Room 3, which [has no SupportSQLite callbacks](https://developer.android.com/jetpack/androidx/releases/room3) and needs a named SQLite driver. The platform-based `AndroidSQLiteDriver` opens with [`openOrCreateDatabase` and no error handler](https://dl.google.com/dl/android/maven2/androidx/sqlite/sqlite-framework-android/2.7.1/sqlite-framework-android-2.7.1-sources.jar), which leaves the platform's [default handler, which deletes a corrupt file](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android17-release/core/java/android/database/DefaultDatabaseErrorHandler.java). So it is not used.

Both databases use **`BundledSQLiteDriver`** (`androidx.sqlite:sqlite-bundled` 2.7.1, Apache-2.0) **(Proposed)**. Its [source](https://dl.google.com/dl/android/maven2/androidx/sqlite/sqlite-bundled-android/2.7.1/sqlite-bundled-android-2.7.1-sources.jar) opens the file for reading and writing and has no delete or error handler; SQLite [reports damage as an error](https://www.sqlite.org/rescode.html#corrupt).

| Topic | Rule |
|-------|------|
| Detection | `user.db` is set aside only on proof: SQLite code 11 (`SQLITE_CORRUPT`) or 26 (`SQLITE_NOTADB`) from an open or a query, or a [`quick_check`](https://www.sqlite.org/pragma.html#pragma_quick_check), run once per process start, in the background, that says so. A finding without such a code counts only when two separate connections report it. An empty `user.db`, or one without its tables, is damage too, as it would pass for a healthy one |
| Not damage | Full storage, a read or write error, a failed migration, a page that could not be read: the file stays, the action fails and the person is told |
| Set aside | Close every connection. Write a marker (`DATA-38`) that **names the new numbered folder** under `damaged/`. Move the database **with its `-journal`, `-wal` and `-shm` files**, whichever exist, into that folder. Remove the marker |
| Crash half way | While the marker exists, finish the move into the folder it names before opening any database, so an old journal or log is never applied to a new file |
| After | Create a new file with a new `generation_id`, tell the person, offer a restore. Recompute all placements (`DATA-11`): messages hidden by lost decisions show again |
| Old files | What is set aside is kept: never deleted by the app without the person asking |
| Without `derived.db` | Decisions are still saved, and applied when it is there again |
| Undo | An Undo offered before `user.db` was replaced changes nothing and says so |

### Android's cloud backup

All of SabSorted's files are excluded from [Android's cloud backup and device-to-device transfer](https://developer.android.com/identity/data/autobackup): databases, index, DataStore, held messages and temporary files (`DATA-27`). This does not cover Android's own SMS store, which the phone's backup settings may copy.

## Backup file

A backup is one file that can be opened on another phone: by itself, or with the passphrase if the person set one.

**What it protects against (`DATA-44`)**

| | Without a passphrase | With a passphrase |
|---|---|---|
| The app is removed, or its data is lost | Yes | Yes |
| The phone is lost or broken | Only if a copy of the file is kept elsewhere | The same |
| A file that is damaged or cut off | Noticed before anything is restored | The same |
| Somebody gets the file: another app that may read files, a shared folder, a lost card | **No. They can read every message in it** | Yes, as well as the passphrase is good |
| Somebody changes the file on purpose | **No.** They can make it anew. It is checked like any file from a stranger | Yes, it no longer opens |
| A forgotten passphrase | Nothing to forget | No. Nobody can open the file |

A file without a passphrase is not called encrypted or secure anywhere in the app. It goes through the same cipher only so that there is one format, one reader and the same proof that nothing is damaged; its key stands in its own header.

| Item | Value |
|------|-------|
| Folder | `Documents/SabSorted/`, or a folder the person picks once. After a reinstall the folder [must be picked again](https://developer.android.com/training/data-storage/shared/media). Android 8 and 9 need [storage permission](https://developer.android.com/training/data-storage) to write there. The app checks which folder was picked: Android 8's picker names Documents `home:`, not `primary:Documents`, so both are known |
| Name | `sabsorted-backup-YYYY-MM-DD-HHmm.ssbak`, in the phone's local time. A name is never overwritten: a second backup in the same minute adds `-2`, `-3` before `.ssbak`. Android may also rename a new file, for example with ` (1)`, so the name it gave is recorded, and restore accepts any name that starts with `sabsorted-backup-` and ends in `.ssbak`. Which file is newest is read from `created_at`, not from the name |
| Kept | The last two verified backups made by this install, ordered by running number, not by time; up to four while a sharp drop waits for an answer |

### Libraries

Encryption and key derivation come from established libraries. No cipher of our own. Versions were read from Maven Central in December 2026 and are looked up again when added.

| Library | Version | Licence | Role and reason |
|---------|---------|---------|-----------------|
| [Tink](https://developers.google.com/tink/streaming-aead) `com.google.crypto.tink:tink-android` | 1.24.0 | [Apache-2.0](https://repo1.maven.org/maven2/com/google/crypto/tink/tink-android/1.24.0/tink-android-1.24.0.pom) | Used for encryption: authenticated encryption of a stream in pieces, with a marked last piece. No passphrase derivation of its own |
| [Bouncy Castle](https://www.bouncycastle.org/) `org.bouncycastle:bcprov-jdk18on` | 1.87 | [MIT style](https://www.bouncycastle.org/about/license/) | Used for Argon2id: pure Java, so one build for every phone and no native code |
| argon2kt `com.lambdapioneer.argon2kt:argon2kt` | 1.6.0 | [MIT](https://repo1.maven.org/maven2/com/lambdapioneer/argon2kt/argon2kt/1.6.0/argon2kt-1.6.0.pom) | Alternative for Argon2id: faster native code, but native binaries and a last release in 2024 |
| lazysodium `com.goterl:lazysodium-android` | 5.2.0 | [MPL-2.0](https://repo1.maven.org/maven2/com/goterl/lazysodium-android/5.2.0/lazysodium-android-5.2.0.pom) | Alternative for both, through libsodium. Native code and a wrapper to keep current |

All three licences are [compatible with GPL-3.0](https://www.gnu.org/licenses/license-list.html).

### Key (`DATA-28`)

| Item | Value |
|------|-------|
| Passphrase | The person's choice; none is needed. At least 8 characters **(Proposed)**, Unicode NFC normalised, then UTF-8, so the same Hindi passphrase works on any keyboard |
| Derivation | [Argon2id](https://www.rfc-editor.org/rfc/rfc9106.html), 64 MiB memory, 3 passes, 4 lanes, 16-byte random salt, 32-byte key **(Proposed)**. This is the RFC's second recommended setting |
| No passphrase | `kdf` 0: a new random 32-byte key for every file, kept in the header as its `salt`. Nothing is derived, so it works on a phone with little memory |
| Hint | Optional, at most 100 characters and 400 bytes of UTF-8. Kept on the phone and readable in the header of each file. Refused when it contains the passphrase, upper and lower case taken as equal. Never logged |
| On the phone | One private file, `backup_key`, says which it is: no file, backup was never on (it turns itself on once, see below); "no passphrase"; or the key set. Turning backup off keeps it, so turning it on again never loses the passphrase in silence; only the person's own "remove the passphrase" does. It is replaced in one write (`DATA-38`). A file that is there but cannot be read counts as "passphrase lost", never as "no passphrase". The passphrase is not stored. The derived key, salt and settings are stored together, the key wrapped by an [Android Keystore](https://developer.android.com/privacy-and-security/keystore) key that needs no unlock prompt, so weekly backups run alone |
| Wrapped key unreadable | Ask for the passphrase again |
| New phone | The file, and the passphrase if it has one, are enough. Nothing from the old phone is needed |
| Lost passphrase | The files cannot be opened by anyone |
| Too little memory | The key step runs only if the app's memory limit leaves room for it (seen on an Android 8 emulator: it fails at a 48 MB limit and works from 80 MB). Otherwise no passphrase can be set there, and the person is told plainly. A restore of a protected file says the same and changes nothing. Never a weaker setting, and never a file without a passphrase, unless the person chooses it. The setting is stored in the file's header, so a smaller one could be allowed later |

**On by default.** A phone that never had backup gets the "no passphrase" file by itself, once: at a start when the first import has finished, or else at the daily look. It needs the SMS role, the switch on in settings that were read cleanly and never reset, and no unfinished restore. A key file that is there, also one that cannot be read, is never replaced this way. That the switch is off is also noted in `phone_state`, so that damaged settings do not switch it on again. Where that is damaged too it cannot be known, and a backup that had been on is on again. "Back up now" on a phone that was switched off before its first backup makes the file and that one backup, and the switch stays off. A restore of settings may switch the weekly backup off, never on. Before the first turn-on the status says that it will come, and switching it off then holds.

**Setting, changing or removing the passphrase:** make a new salt and key, or none, replace the stored set in one write, then back up at once. A crash before the write keeps the old set; after it, the new one. Older files still need the old passphrase, or stay open to anybody, until they rotate out. A backup that runs at that moment ends with the set it began with.

### Layout

```text
header (readable, header_length bytes)  |  Tink stream of [ gzip of [ records ] ]
```

All integers are unsigned and big-endian. Fields follow each other with no padding, in this order.

| Field | Bytes | Content |
|-------|-------|---------|
| `magic` | 5 | ASCII `SSBAK` |
| `format_version` | 2 | 1 |
| `header_length` | 4 | Length of the whole header, counted from the first byte of `magic`. At most 4096 |
| `kdf` | 1 | 0 = no passphrase, 1 = Argon2id |
| `kdf_version` | 1 | 0x13; 0 without a passphrase |
| `memory_kib` | 4 | 0 without a passphrase |
| `iterations` | 4 | 0 without a passphrase |
| `lanes` | 1 | 0 without a passphrase |
| `salt_length`, `salt` | 1 + n | n is 16 when written; without a passphrase 32, and these bytes are the key |
| `cipher` | 1 | 1 = Tink AES-GCM-HKDF streaming, 256-bit key, ciphertext segments of 1,048,576 bytes (tag included; the first segment's size includes Tink's 40-byte header), first segment offset 0 |
| `compression` | 1 | 1 = gzip |
| `created_at` | 8 | UTC milliseconds |
| `app_version` | 1 + n | length, then UTF-8 |
| `hint` | 2 + n | length, then UTF-8; n is 0 without a hint, and always 0 without a passphrase |
| `key_check` | 32 | HMAC-SHA256 under the key of the ASCII text `ssbak-key-check`, to check the key before decrypting. A mismatch is a wrong passphrase or a damaged header, which cannot be told apart, so the message is "Wrong passphrase, or the file is damaged". Without a passphrase a mismatch is damage |

- The encrypted part starts at byte `header_length`. It is Tink's [stream format](https://developers.google.com/tink/streaming-aead/aes_gcm_hkdf_streaming) unchanged: its own header (1 length byte, 32-byte salt, 7-byte nonce prefix), then the segments. **The HKDF hash is SHA-256.**
- **All `header_length` bytes, from the first, are passed to Tink as associated data.** Tink uses it in deriving the file's key, so changing any header byte makes decryption fail.
- Tink marks the last segment, so reordered or cut files fail.
- The gzip data is exactly one member, with no optional header fields.
- Data is compressed before it is encrypted. Both are streamed; the whole backup is never held in memory.
- **Limits on reading (`DATA-29`):** a reader refuses, before deriving anything, a memory setting above 128 MiB, more than 10 passes, more than 8 lanes, a salt outside 16 to 32 bytes, a `kdf` of 0 with anything but the values above, a hint over 400 bytes or not valid UTF-8, a `header_length` that does not match the fields, or an unknown `kdf`, `cipher` or `compression`.
- **A newer `format_version`** is refused with "update the app", and nothing is changed. Within one version, unknown record types are skipped and counted and unknown fields are passed over, so only an incompatible change raises the version.

### Records

Each record is a 4-byte payload length, a 1-byte type and the payload. Payloads are UTF-8 JSON, except attachment data.

| Type | Record | Holds |
|------|--------|-------|
| 1 | `MANIFEST` | First record: creation time, app version, rule version, `recipe` |
| 2 | `SMS` | `n` (number in this file, from 1), address, text, `date`, `date_sent`, box, read state, SIM slot and label, `send_state` if not sent |
| 3 | `MMS` | `n`, addresses with roles, `date`, box, read state, subject, part list, SIM slot and label, `send_state` if not sent, `more_left_out` if any, and, if something was left out, `content_print` and the `fingerprint` and `exact_print` of the whole message |
| 4 | `ATTACHMENT_CHUNK` | Raw bytes of one part, in pieces of 64 KiB, straight after its `MMS` |
| 5 | `MESSAGE_DECISION` | `n` of its message, so that identical messages keep their own decisions. Without a message in the file: `kind`, `fingerprint`, `exact_print`, `date`, `identical_count`. Then `country` and the decision fields |
| 6, 7, 8, 9 | `CHAT_DECISION`, `SENDER_RULE`, `SENDER_CORRECTION`, `SPAM_RULE` | as in the tables; sender keys start with their kind |
| 10 | `SETTINGS` | settings and category order |
| 11 | `END` | Last record. `counts`: an object from each record type present, its number as text, to how many records of it came before, `END` itself not counted, unknown types included. `messages`: the `SMS` and `MMS` records together |

Payload rules, the same for every record:

- Keys are the lower-case names used on this page. An unknown value is left out, never `null`, `0` or an empty text. A missing `body` means the text is empty. Times are UTC milliseconds, also for picture messages; the writer multiplies Android's seconds by 1000 and the reader divides.
- `n` starts at 1 or more and only rises. A repeated or falling `n` is damage, as a decision could otherwise reach another message.
- Messages come first, then decisions, lists, settings and `END`. A reader works out `fingerprint` and `exact_print` itself, from the fields of the record and the `recipe` in the manifest; an `SMS` record therefore carries neither. A decision with an unknown recipe and no `n` is skipped and counted.
- `ATTACHMENT_CHUNK` starts with the 4-byte `n`, the 2-byte part index and the 4-byte chunk index, then the raw bytes. Chunks follow their `MMS` directly, with no other record between, in part order and then chunk order, numbered from 0.
- A part whose content is in chunks states `size`, and its chunks add up to exactly that many bytes. A part left out states `size` and `"left_out":true`, and has no chunks. A part with its `text` in the record states no `size`, and a chunk for a part with no `size` is damage.

A made-up example, one record per line, type first:

```text
1  {"created_at":1798459200000,"app_version":"1.0.0","rule_version":1,"recipe":1}
2  {"n":1,"address":"+915550000001","body":"See you at six","date":1798455600123,"date_sent":1798455599000,"box":"inbox","read":true,"sim_slot":0}
3  {"n":2,"addresses":[{"role":"from","address":"+915550000002"},{"role":"to","address":"+915550000003"}],"date":1798455660000,"box":"inbox","read":false,"subject":"Photo","parts":[{"index":0,"type":"text/plain","text":"The garden"},{"index":1,"type":"image/jpeg","name":"garden.jpg","size":48213}]}
4  (n 2, part 1, chunk 0, then 48,213 bytes)
5  {"n":1,"starred_at":1798456000000,"decided_at":1798456000000}
11 {"messages":2,"counts":{"1":1,"2":1,"3":1,"4":1,"5":1}}
```

**A file is complete only if** every segment authenticates, every stated part size was reached, `END` is there, its counts match what was read, and nothing follows: no record after `END` and no byte after the one gzip member. A gzip reader stops at its own end, so the reader reads the decrypted stream to its very end, or extra data would pass unnoticed and later segments unchecked.

The SIM number Android gives means nothing on another phone, so only the slot and a label are kept, and neither is ever used to send.

**Left out:** derived data (rebuilt after restore), operations, drafts, held messages and picture messages not yet downloaded or stored (both counted and reported), and phone-only state: consent, app lock, folder grant, wrapped key, import position, SIM choice per chat, SIM countries, own numbers, recent searches.

The times and boot count of a `send` record (`handed_elapsed`, `handed_uptime`, `answered_elapsed`, `boot_count`) mean nothing on another phone, so a backup does not hold them. Messages still sending, failed or unknown are written in the failed box, with `send_state` `UNKNOWN` (sending, unknown, or no `send` record) or `FAILED` (a definite failure, or still in the undo time).

**The writer keeps to the reader's limits (`DATA-32`)**, so the app never makes a file it cannot read. A long text part is written in chunks like an attachment. An attachment over the size limit, or a part with content beyond the limit of 100, is **not dropped silently**: its entry is kept and marked `left_out` with its `size`, up to 1,000 such entries in one message. Entries beyond that are only counted, in `more_left_out` in the `MMS` record. A part whose bytes the phone's store can no longer give is marked `left_out` and `"unreadable":true`, or one broken picture would stop every backup **(Proposed)**. The person is shown how many were left out. The `MMS` record then also holds three prints (see [Restore](#restore)). A backup that would exceed the record limit fails and says so.

### `BACKUP` steps (`DATA-30`)

It runs weekly, only while charging, idle and with enough battery, and can be started by hand. A separate job looks once a day, asking only that the battery is not low. It makes a backup when the last good one is more than 10 days old (3 days late) or dated more than a day ahead, was made under another protection, or is no longer in the folder; it tries once a day for the same reason. One is also made at once when backup turns itself on or is turned on, the passphrase changes or a folder is picked, and one more try follows a run that ended with its process. Battery savers may still delay it. Android may stop a job [after about 10 minutes](https://developer.android.com/reference/android/app/job/JobScheduler): the run then counts as failed, for the reason of time, and says that "Back up now" with the app open has no such limit.

| Step | What happens | Saved before it | If the app dies here | Next start |
|------|--------------|-----------------|----------------------|------------|
| 1 | Check role, key, folder and free space. No restore or import is running. Missing role, key, folder or room: `PAUSED`; a restore: `WAITING`. On Android 8 and 9 a storage permission that is not given is its own reason. After an automatic run the person is told, except for the role, a restore, and that permission as long as no backup was ever made | the operation | Nothing written | Try again |
| 2 | Choose a name no file has. Record it in `backup_file`, unverified, **before** creating the file | the operation | A record, no file | Drop the record |
| 3 | Create the file and save its `uri`, and the name it was given, before writing into it. From Android 10, in `Documents`, it is made [pending](https://developer.android.com/reference/android/provider/MediaStore.MediaColumns), so no other app sees it | the record | An empty file known by name | Remove it (by name only if it is empty), drop the record |
| 4 | Stream records, compressed and encrypted | record with `uri` | A cut-off file | Remove that file; old backups untouched |
| 5 | Flush and close, reopen, decrypt everything, check `END` and counts against what was written, and take the SHA-256 of the whole file | | Not verified | Remove, write again |
| 6 | Check that no restore runs, make a pending file visible, check the role again. Then, in one step that no stop, switch-off, folder change or restore gets between, set `verified_at`, `digest`, what the file is without, and `needs_answer` if the file holds less than half the messages of the last verified one | the checked file | Not marked | Same as step 5 |
| 7 | Delete verified backups beyond the newest two, by `seq`, each only when it is certain which file it is, as below. While a record has `needs_answer`, none from before it; the mark moves on as below | `verified_at` | Three files remain | Delete the extra one next run |

- **A removal does not wait for a backup, nor stop it.** "Delete forever" and the emptying of the bin go ahead beside a running one. A message the backup has read stays in that file; one removed before it was read, or while its parts were copied, is left out whole and is not counted as unreadable. The next backup is without it. Nothing watches for removals, and no run is made again for one.
- The file that an unfinished restore reads is not removed by step 7, nor is the one of a restore whose settings are still to be saved.
- **Old files are tidied after the new backup is good**, until 8 minutes after the run began, and before it only when room is short, then for three minutes at most, so a slow tidy never stands in the way of a backup. The two to be kept are read whole in the same pass and compared with their `digest`; the one just made counts as read. An older one is removed only if its header carries the recorded time and its size is the recorded one, where the folder tells it. In doubt it stays and the status says so; where another file took its place only the record goes.
- **A phone with no message makes no backup and replaces none.** No alert is raised; the status says there was nothing to back up, and the last good backup keeps its date.
- An automatic run asks the switch again at each attempt and before the file is shown.
- Lack of room in the backup folder and lack of room on the phone to copy a picture are told apart.
- **The last good file is taken as gone** only when the folder lists all it holds without it, and opening it says not found. It is then not shown, and a new backup is due. In doubt nothing is forgotten.
- **Nothing old is deleted until the new file is verified.** Full storage or a lost folder fails the run and leaves the old files.
- **The app only ever removes a file it has a record of.** Files with no record, such as every backup after a reinstall, are never touched.
- A run that fails or is stopped removes its own unverified file and record. What a process that ended left is removed at the next start or by the next run.
- **Reading a store that changes.** The highest ids are noted first. Pages are read in `_id` order, each starting after the last id read, never by position, so a message added or deleted meanwhile cannot make another one be skipped. Messages arriving during a run go into the next one. A page that fails or returns no cursor fails the run.
- Decisions, lists and settings are read together in one transaction after the last page. A message that was removed for good after it was read keeps in the file the choices made on it before the run began, so that a binned message is not restored to the inbox. A choice first made during the run on such a message is not in the file.
- After the last page the rows up to the noted ids are looked at again. One not yet written, such as a newer message given the id of a removed one, is read then. If the store still holds it and does not give it, the run fails and nothing old is deleted.
- **A sharp drop asks first**: while `needs_answer` is set, the backups from before the drop are kept, and later runs replace only each other, keeping the newest two. When a record with the mark is removed, the mark and the number (`seq`) of the drop move to the next newer record in the same write, so it is never lost with the file. So at most four files are kept while the question waits. The person chooses to keep the old backups (their records are dropped, so the app never removes those files) or to go on (normal removal). Either answer clears the flag.

## Restore

Restore adds messages that are not already on the phone. It never sends, schedules or deletes a message of yours, never changes consent or app lock, and can be run again safely.

| Step (`DATA-31`, `RESTORE`) | What happens | Saved before it | If the app dies here | Next start |
|------|--------------|-----------------|----------------------|------------|
| 1 | Open the file, check header limits. With a passphrase, check memory (`DATA-28`) and derive the key | nothing | Nothing written | Start again |
| 2 | Read the whole file once, checking it, and show counts. Messages deleted since the backup will return | nothing | Nothing written | Start again |
| 3 | After the person agrees: create the operation with the file grant, header hash (over the header and the first 40 bytes after it, which differ in every file) and, with a passphrase, the wrapped key. Needs the role | nothing | Operation or none | Resume if the same file is still readable, else ask for it |
| 4 | After any clean-up from step 6, pair each message in the file with one on the phone, the surest likeness first and each over the whole file: exact matches of whole records, then of the print a record with parts left out claims for its whole message, then matches by what such a record does hold, then compatible ones that are the only candidate on both sides (`DATA-42`). Identical messages are paired in order: `n` in the file, id on the phone | the operation | Nothing changed | Pair again |
| 5 | Add every message left without a partner, with address, time and content as in the file. Written with `seen`=1; one with a `send_state` also gets a `send` record in that state. Each is inserted and given its `message` row, unsorted, with decisions applied and `code_alerted` set, in one hold of the writer lock, so sync cannot get in between | the operation | Some added | Step 4 finds the added ones as exact matches |
| 6 | A picture message: save its record number and a new random transaction id (`writing_record`, `writing_tr_id`) **before** its first row. Write the row with that id **as a draft**, then addresses and parts, check it is complete, move it to its box with one update that sets `read` as in the file and `seen`=1, and make its `message` row as in step 5, then clear both | the operation, with that id | A hidden half-written or whole draft, or the message in its box | Look for the row with `writing_tr_id`. In its box: keep it. A whole draft: move it the same way. An incomplete draft: delete it and add it again. No other row is touched. The draft is never shown |
| 7 | Merge decisions, under the writer lock. First match this phone's own unmatched notes to the added messages (`DATA-10`), so what the person did here comes first. Then each decision goes to the message its record number was paired with or added as, over a compatible pair only with the fields that may follow (`DATA-42`); one with no message in the file is matched by `DATA-10` | the added messages | Some merged | Merging again changes nothing |
| 8 | Sort the added messages, rewrite the alert snapshot, `DONE` | messages and decisions | Unsorted messages show in All | The light pass sorts them |

- **A kill between the insert and the `message` row** leaves the row to the light pass, which cannot know it was restored: a code not older than 24 hours may then ring once, and a chat whose archive mark is older than the message leaves the archive.
- **Running twice adds nothing**, because an added message is an exact match the next time. A record with parts left out matches the whole message on the phone by the `exact_print` it claims, which counts only where that message holds all the record holds; or an earlier restored copy by what the record holds. **Only the first is certain:** a pair made by what is left, or by fit, gets nothing that hides it. So where a restore ends between adding such a message and applying its choices, the message shows without its bin, archive or spam mark.
  - Two exceptions, each a copy too many and never a message lost **(Proposed)**. Where the phone's store drops the milliseconds, messages of one sender with the same text in the same second are added at every restore. A message with characters that XML cannot hold, imported from XML first, is added once more by a later restore of a backup.
- **Android may stop the job** after about 10 minutes. It is run again and goes through the file from the start; what is already on the phone is paired, not added again. A very large restore takes several runs.
- **An added SMS is noted under the id the store gave** if the row there is in the same box and at least two of sender, time and text agree: a store may change what it is given. Where not all three agree it gets nothing that hides it and no `send` record. Any other row is another message: then the added one is looked for among all rows written since, and added once more if it is not there **(Proposed)**.
- **The result tells four numbers apart:** added, already on the phone, refused by the store, and passed over (too long or not readable). How many the phone had is counted once, before the first is added, and kept over a restart.
- **Settings that could not be saved** leave the restore `DONE` with that noted on it. The result says so and offers to try again; automatic bin removal stays suspended until then, unless the person confirms a limit. Starting another restore drops the offer. A setting that was cleared is in the file as empty; a file that does not name a setting leaves it as it is here.
- **A restore that waits for storage** is tried again when storage is not low, after 15 minutes and then less often, at most 8 times. Starting the app or resuming also goes on and does not count **(Proposed)**.
- A backup is held off until a restore that begins or resumes is saved as running.
- **No automatic bin removal runs while a restore or import is unfinished.**
- **A restore or import suspends automatic bin removal from its start.** Only a finish that saved the file's bin limit lifts that. After any other end it stays until the person confirms a limit (`DATA-40`). A limit confirmed while it runs counts once it is done.
- Restored messages are only ever inbox, sent or failed, so no app will send them. Their SIM is written as unknown.
- **Among identical messages, a restore never leaves more binned, spam or archived than the file or the phone had**, so a run that was cut off cannot hide the second of two.
- **A file restored before hides nothing among identical messages that the person has decided on**, in any way, on this phone. Otherwise a message taken out of the bin would be made up for by binning its twin **(Proposed)**.
- A restored part keeps its name, but Android names the part's file after `cl`. That is cut to 100 bytes with its extension kept, and gets the part's index in front where two are equal or one is missing, as in receiving (`DATA-20`): Android refuses a longer one, and the whole message would be skipped.
- A half-written draft of a restore that is over, which Android's store would not delete at the time, is deleted at the next start.
- **Every bin entry a restore applies counts its days from the moment it is written to this phone**, whether the message was added or already on the phone, and whatever the settings **(Proposed)**. Resuming or running it again does not extend the time, because the phone then has its own note. An entry already on this phone, for a message the restore brought back, is matched again and also starts anew (`DATA-10`). So a restore never leads straight to a delete.
- Decisions are merged field by field, and the phone's value wins. **A cleared field is a value:** if the phone already has a note for a message (with `decided_at` set), chat or sender, its star, bin, archive, correction, spam mark and "Not spam" fields all stay as they are, even when empty. The file's apply only where the phone has no such note, and are written with the file's `decided_at`. A removed rule or list entry on the phone also wins. Spam rules are matched by type and value, never by `id`. Sender corrections are merged row by row, by sender and `created_at`; an older row still open ends where the next one begins. If a sender would end up both blocked and trusted, the later choice wins. A recorded `country` the phone lacks comes from the file, and keys are kept as stored in the file. Settings and category order from the file are applied only if the person ticks it **(Proposed)**; if not applied, automatic bin removal is suspended (`DATA-40`).
- **Blocked senders come back too**, also where this phone already shows their messages: blocking is the person's own act. Those messages go to Blocked, where they are kept, and the result names how many senders are blocked now **(Proposed)**. Spam rules of a file never move a message that already shows here.
- Sender lists and rules are merged before the messages are added, so an added message has its place from its first moment; notes on messages are merged after.
- A `send` record of the file goes only to a message this restore added, never to one that was already here.
- **The newest backup is found by itself** in the folder, by the time in the open header of each file, else by the time in its name, never by the date Android gives it, which a copy changes. At most 50 files are looked at. Left out are an empty file, one still hidden as being written, and one that this install has not read back and found good; under another address that one is known by its name and the time in its header. A file that cannot be opened is listed last.
- A damaged newest file is reported and the older one offered, also when it shows as "Wrong passphrase, or the file is damaged". Only on the person's say-so is anything taken from a damaged file, and then **only messages that are complete**: no decisions, lists or settings, so nothing can be hidden or deleted by half a file.

### Limits against a hostile file (`DATA-32`)

A file from someone else is untrusted, even when the passphrase opens it.

| Limit **(Proposed)** | Value |
|-------|-------|
| One JSON record | 4 MiB |
| One attachment | 32 MiB |
| Parts with content in one message | 100 |
| Entries marked left out in one message | 1,000 |
| Records in a file | 5 million |
| Chunked text of one message | 32 MiB |
| SMS body, or picture message text, put back | 500,000 characters |
| Rules, list entries or chats of one kind | 50,000 |
| Their characters, with settings | 8,000,000 |
| Space | Stop before free storage runs out; never fill the phone |

**The writer keeps to these too**, so that what was backed up can be restored. Too much text in chunks is left out like an attachment. A body over 500,000 characters is written whole, but its message cannot be put back; it is counted. Rules, list entries and chats beyond their limit are not written and are counted: blocked and trusted senders are kept first, then rules in force, then chats, then removed ones.

Lengths are checked before memory is taken. Attachment names in the file are never used as paths. A broken record stops the restore with a plain message and no text from the file in any log.

## XML import and export

SabSorted can read and write [the common XML format used by SMS backup tools](https://www.synctech.com.au/sms-backup-restore/fields-in-xml-backup-files/). It is **not encrypted**, and the person is told so before exporting.

The fields below follow that page. Whether real files from other tools read well is tested in the backup phase.

| Element | Read | Written |
|---------|------|---------|
| `smses` | the root, with a `count` | yes |
| `sms` | required: `address`, `date`, `type`, `read`, `body`. Used if present: `date_sent`, `status` | those, plus `protocol`, `status`, `date_sent`, `sub_id` (as unknown), `readable_date`. `subject`, `toa`, `sc_toa`, `service_center` as `null` |
| `mms` | `msg_box`, `date`, `read`, `m_type`, `ct_t`. Used if present: `sub` (subject), `date_sent`, `address` (several are separated by `~`) | yes |
| `part` under `parts` | `seq`, `ct`, `cl`, `text`, `data` (Base64) | yes |
| `addr` under `addrs` | `address`, `type` (137 from, 151 to, 130 cc, 129 bcc), `charset` | yes |

- `type` and `msg_box`: 1 received, 2 sent, 3 draft, 4 outbox, 5 failed, and for SMS 6 queued. On import, 4, 5 and 6 become failed and drafts are skipped. With no `send` record they show "Not sure if sent".
- On import, parts stand in the order of `seq`; equal numbers keep the file's order, a missing one is 0, and a layout part with none stays where it is. On export, `seq` is the part's place, and -1 for a layout that is first.
- On export, `count` is taken by a reading of its own. If it does not match what was written, the export fails and has to be made again.
- Unknown elements and attributes are ignored. Contact names are not exported **(Proposed)**.
- **Times are milliseconds in the file, for SMS and picture messages alike.** Android's store keeps picture message times in seconds, so export multiplies by 1000 and import divides. A time that is missing or 0 is unknown: the message is skipped and counted, never given a made-up date.
- **Who took part** in a picture message comes from its `addr` entries, which are more reliable than `address`; `address` is used only when there are none. The value `insert-address-token` means this phone's own number and is left out of the chat's members.
- A part with no `data` was exported without media: the message is added, the part is shown as missing, and it is counted.
- **Characters that XML cannot hold** (control characters, half of a surrogate pair) become U+FFFD, in export and import, and the export counts such messages. Pairing compares the phone's text with the same change made to it, so our own export adds nothing when imported again. The message on the phone is not changed.
- The word `null` as an attribute value means that there is none. A message whose text really is "null" is written with a character reference.
- Skipped and counted, because they are not SMS or picture messages: delivery receipts (`m_type` 134) and read reports (135, 136), and chat messages of other services (`s_chat`, or an address ending in `rcs.google.com`).
- Import uses the same pairing rule as restore, so importing twice adds nothing, and the same resume rules. What it adds is written with `seen`=1, and it makes the `message` rows itself, unsorted, as in `DATA-31` steps 5 and 6. A message that cannot be read is skipped and counted.
- **Safe parsing (`DATA-33`):** streamed, never loaded whole. A document with a `DOCTYPE` is refused, so there are no outside or expanding entities. One element may take at most 48 MiB, without the `data` of a part, and the limits of `DATA-32` apply. An attachment over its limit is read past and left out, so that one big video does not refuse a whole file. Reading stops before free storage runs out. Attachment names are never used as paths.

## Proposed choices

| Topic | Proposed answer |
|-------|-----------------|
| Databases | Two: derived and user |
| Process | One |
| Sender keys | Start with the sender kind; an empty sender has none |
| Alert channel | Picked by the quick check, before sorting |
| Undo time while settings cannot be read | The one last read, or 3 seconds |
| Low storage warning | Under 100 MB free; again only after more than 200 MB |
| Undo timer more than 30 seconds late | Sends nothing |
| SQLite driver | `BundledSQLiteDriver` |
| `user.db` durability | Rollback journal, so Room sets `synchronous=FULL` |
| Clock jump | Earlier, or 1 to 7 days later: removal waits a day |
| Clock more than 7 days ahead | Automatic removal suspended until the bin is opened or the limit confirmed |
| Phone numbers in fingerprints | Last 10 digits |
| Phone numbers in keys | Full international form; country from the SIM, else India |
| Assumed country | Sender rules that hide, quieten or move do not act on it while a SIM is set to another country |
| Month search | Date range or the word; no year means any year |
| Sender rules for business senders | Ignore operator letters, keep the ending |
| Archive | A chat is under Archive only when its newest message is archived; a new one brings it back by arrival, not by the time shown |
| Light pass | After outside changes and on opening the app |
| Exact repeat already alerted | Kept, no second alert |
| Second chance | Compare with messages that arrived in the last 10 minutes, fetched picture messages included |
| Ending after an error | At most 2 seconds for a message in hand; two ends within 5 minutes start the reduced state, which lasts until "Try again", an update or 24 hours |
| Single-part picture message with no fetch report | Fetched again |
| Picture acknowledgement | Retried until the notice expires, then given up |
| Trusting `creator` | Only after our own insert reads back our package |
| What counts as recent after a clock that was behind | No sent time: saved since a step back of over an hour, for 24 hours. Arrival or sent time within 24 hours |
| Sent time far ahead | Dropped once a later message shows the clock is right |
| Fetched picture message the store refuses | Its own state; the write is retried, never the fetch |
| Binned while the clock was behind | Days counted from no earlier than the correction |
| Flash and replace messages | Saved as ordinary new messages |
| Drafts | In our database, not in Android's store, not in backups |
| No send result | "Not sure if sent" after 10 minutes |
| Search tokenizer | Our own text preparation and `simple` |
| Turning backup on | On by itself, without a passphrase, once the first import has finished |
| Passphrase | The person's choice; at least 8 characters |
| A part the store can no longer read | Left out of a backup, marked and counted |
| Backup and removal at the same time | Neither waits; what the backup has read stays in that file |
| No jump of the clock | Told by time since boot; under a minute is none |
| Argon2id | 64 MiB, 3 passes, 4 lanes |
| Libraries | Tink for encryption, Bouncy Castle for Argon2id |
| Restore of settings | Only when ticked |
| Restored bin entries | Days counted from when they are written to this phone; an entry matched again starts anew |
| No room for a held message | A reserve file made in advance |
| Hostile file limits | As in the table above |
| Contact names in XML export | Left out |

## To be proven in Phase 2

Only real phones can show these. Some are confirmed again when the code is written.

| Topic | Question |
|-------|----------|
| Power cut during a commit | A state committed to `user.db` is still there, and the file opens |
| Receive gap | How long from hand-over to stored message, cold and warm. Is anything redelivered after a crash, a forced stop or a reboot |
| Second chance | On phones, does the later `SMS_RECEIVED` still arrive and start the app after it died while receiving (so far seen only with an experiment app on emulators with Android 8, 11 and 17) |
| Crashes | That ending the process at once, instead of crashing, brings the second announcement and the next messages on each Android version and phone; that a crash reporter still records the error; that the 2 seconds are enough on a slow phone; that an error repeating at every start still lets messages in; how phone makers' own crash boxes behave |
| Refused messages | Whether Android's announcement of a refused message (`SMS_REJECTED_ACTION`) reaches the app, and which reason it gives |
| Stopped or updating | What happens to messages that arrive while the app is already force stopped, and while it is being updated |
| Unreadable messages | Does Android ever hand over an SMS the app cannot read, whole or in part |
| Picture notice, second chance | Does `WAP_PUSH_RECEIVED` arrive and start the app after it died while receiving, on emulators and phones (so far read in Android's source only). Do `ct_l` and `retr_txt` of a fetched message read back as written, and do other SMS apps open that message |
| Who saved a message | Does each maker's store fill in `creator`: exactly SabSorted's name on what it inserts, and the other app's name on what that app inserts, SMS and picture messages. Where the read-back fails, the other app's recent messages ring again |
| Alert limit | What each maker's phone allows, and that a dropped alert is seen to be missing |
| `seen` column | Is it kept as written on each phone maker's store |
| Store refusal | What a full or failing store returns, and whether the reserve file can still be written |
| Last-copy alert | A long message in several alerts: how much can really be read back, locked and unlocked |
| Guarded delete | A delete with a wrong selection removes nothing, for SMS and picture messages |
| Delivery reports | Which statuses networks really send, also for long messages |
| Ids | Do ids get reused or changed by phone transfer tools or maker stores (an id used again after another app deleted the newest message is handled on emulators) |
| Fingerprint | Do text, time and address survive a transfer and another SMS app unchanged |
| Send results | Delivery after the app is killed, after a force stop, after a reboot |
| SIM removed | Which error each phone returns |
| Two SIMs | Receiving, sending, replying and fetching with two SIMs at once |
| Picture messages | Fetch and result after the app dies; group messages; size limits; that carriers' servers take the acknowledgement |
| Sideloaded install | Are SMS permissions restricted |
| Role changes | Behaviour on losing and regaining the role, and hidden codes on Android 17 |
| Battery savers | Delivery of messages and the weekly backup under each maker's limits |
| Backup folder | Writing unattended, and finding files after a reinstall |
| Argon2id | Time and memory on a 4 GB phone, and how much memory small phones give the app |
| SQLite driver | On phones, that a damaged file is reported and not deleted, and that full-text search and `quick_check` work (seen on emulators with Android 8 and 17, the latter with 16 KB pages); added app size |
| Numbers | `formatNumberToE164` on Indian numbers in their usual written forms, across Android versions |
| SIM details | Whether the SIM's country and own number can be read on each maker |
| Group picture messages | Whether the notice names other recipients |
| Clock changes | Behaviour when the phone's time jumps either way |
| Notification tag | A silent update changes the alert without sound on each maker |
| XML | Real files from other tools, including emoji and picture messages |
| Phone makers' block lists | Whether a maker's own list also drops messages before the app sees them |
| Leaving during undo | The text is saved as a draft when the app goes off screen, and nothing is handed over, also when the app is closed from recent apps or the screen is turned off |
| Picture notice | Content location and SIM read back as written, so a repeat is found |
| Search `optimize` | How long it and the checkpoint take on a large index on a phone (on emulators with 10,000 messages a removed word was in no byte of the database or its log within seconds) |
| Large message stores | How long the first import, a pass over all messages, and a list worked out from all ids and dates take on a phone with many messages. On emulators 50,000 messages were read in and sorted in 2 to 3 minutes, with no more memory than 10,000 needed. Too slow there, and to be improved with the screens: opening a very old chat while no message has a row yet (20 to 32 seconds), and archiving a chat and the first page of Archive, Spam and Blocked with 50,000 messages (2 to 4 seconds) |
| Lists during a long write | A list waits while `user.db` is being written. Every such write is short by design; how short on a slow phone is not known. Saving a message never waits for it |

## Related

- [Architecture](architecture.md) · [Roadmap](roadmap.md) · [Design handoff](../design/handoff.md)
