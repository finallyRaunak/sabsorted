# Requirements for version 1

Status: draft. Fixed only after the device tests of Phase 2.

This page says what a person sees and can do in version 1, and what happens when something goes wrong. It is not ready for use: no screen shows messages yet. Much of what lies underneath, receiving and sending among it, is built ([architecture](architecture.md#what-exists-now)). See the [roadmap](roadmap.md) for when each part arrives.

- How data is stored, and how the app recovers from a crash: [data model](data-model.md).
- How a message is put in a category, and when a warning is shown: [sorting rules](sorting-rules.md).
- How screens look and move: [design handoff](../design/handoff.md).

## What version 1 is

SabSorted is an Android SMS app. It becomes the phone's default SMS app, sends and receives SMS and picture messages (MMS), and sorts messages on the phone. India first, English and Hindi. No login and no ads.

Three rules come before everything else, in this order:

1. Never lose an SMS.
2. Never delay an OTP (one-time code).
3. Never hide a real message.

## Not in version 1

Reminders, scheduled messages, an accounts or transactions view, daily summaries, money totals, a fraud help screen, a backup viewer, choosing which chats to restore, custom categories and sorting rules, widgets, translation, reporting spam to anyone, budgets and manual expense entry, iOS.

In version 1, with their requirements still to be written before the screens they belong to: choosing an app icon, a true black theme, starring whole chats, deleting a code right after it is used, searching settings, choosing the opening tab, choosing list layout and grouping, a "Today" filter, a separate language page in the first run, and a 12 or 24 hour setting.

## How to read this page

- Each requirement has an id such as `RECV-3`. An id is never reused or renumbered.
- "If ... then ..." lines are failure cases.
- **(Proposed)** marks a choice that is not settled. All of them are listed [at the end](#proposed-not-settled).
- "To be proven in Phase 2" means only a test on a real phone can show it.
- Names in `CODE STYLE` are the states and categories used in code. The person sees the words in quotes.

## FIRST: first run and import

- **FIRST-1** First run goes: three welcome pages, the privacy page, the default SMS app request, then sorting. "Skip" goes to the privacy page, never past it.
- **FIRST-2** The app starts in the phone's language, English or Hindi. Any other phone language gets English. It can be changed in Settings. **(Proposed)**
- **FIRST-3** The default SMS app page says, before the person switches: old messages are kept and any SMS app can show them; they can switch back at any time; RCS chats stay in the app they use for them now.
  - No official way was found for another app to send or receive RCS chats ([Android's IMS classes](https://developer.android.com/reference/android/telephony/ims/ImsRcsManager)). Whether old RCS chats show up here is to be proven in Phase 2, so the app does not promise it.
- **FIRST-4** If the person says no to being the SMS app, the inbox says "SabSorted is not your SMS app", explains that new messages go to the other app and that sorting, sending and code alerts are off, and offers "Set as SMS app". It shows no messages from the phone, only drafts, unsent messages and any held message marked "Not saved yet" (see `RECV-6`).
  - If Android will not let a copy installed outside an app store become the SMS app, the screen explains how to allow it. Seen on an Android 17 emulator: a copy installed from a downloaded file was refused, with "App was denied access to be default SMS app" and a link that explains how to allow it. Phone makers' versions: to be proven in Phase 2.
- **FIRST-5** Contacts access is asked separately and is optional. Android may already give it with the SMS role ([Android's role list](https://android.googlesource.com/platform/packages/modules/Permission/+/refs/heads/android17-release/PermissionController/res/xml/roles.xml)), and then no second question is shown. It did so on emulators with Android 8, 11 and 17; phone makers' versions are to be proven in Phase 2.
  - If contacts access is refused or turned off, the app works fully: numbers show instead of names, and a new message is written by typing the number.
  - When contacts access is turned off, the app forgets the contact names it had kept, and search no longer finds messages by them.
- **FIRST-6** Newer Android versions can turn notifications off ([notification permission](https://developer.android.com/develop/ui/views/notifications/notification-permission)). The app asks only if they are not already allowed.
  - If notifications are refused or later turned off, messages still arrive and are sorted. A banner says "Alerts are off, so you will not hear about new messages or codes" and opens the phone's settings.
- **FIRST-7** With no SIM, setup still works and old messages are sorted.
  - If there is no SIM, the message box says so and Send is off. Nothing else is blocked.
- **FIRST-8** If SabSorted is already the SMS app, for example after clearing its data, the default app page is skipped.
- **FIRST-9** If the phone has no messages, sorting is skipped and the inbox shows "No messages yet" with "Write a message".
- **FIRST-10** Import sorts the newest messages first and shows live counts for each category. "Open inbox" works at once; messages not yet sorted show in All without a tag.
  - If one message cannot be sorted, it stays in All and the import goes on.
  - Import never moves or deletes a message.
- **FIRST-11** Import pauses when the battery is low and shows "Sorting is paused" with "Resume now". It goes on by itself once the phone is charging or Android no longer counts the battery as low; Android decides the exact moment.
- **FIRST-12** After a restart, a crash or a lost role, import carries on from where it stopped, with no gaps and no doubles.
- **FIRST-13** A message that arrives during import is saved, alerted and sorted as usual. It does not wait for the import, and it is counted once.
- **FIRST-14** After the SMS app step, the app offers "Restore from a backup" (see `BACKUP-13`). Skipping it loses nothing; restore stays in Settings. **(Proposed)**
- **FIRST-15** A short battery guide for the phone's maker explains how to stop the phone from delaying alerts and backups. It is offered, never forced, and stays in Settings.
- **FIRST-16** A person coming from another SMS app is told that their messages stay, and that the other app's own settings, labels and reminders do not move over.

## ROLE: default SMS app

- **ROLE-1** Only the default SMS app can change the phone's SMS store ([Android's notes](https://android-developers.googleblog.com/2013/10/getting-your-sms-apps-ready-for-kitkat.html)). The app checks that it still is, each time it is opened and before each write.
  - If a write is refused without an error, the app notices it and does not show the action as done.
- **ROLE-2** If another app becomes the SMS app, SabSorted stops SMS work at once: no alerts, no sending, no sorting of new messages, no restore, no emptying of the recycle bin. Android may close the app at that moment.
- **ROLE-3** A person who removes the app from default gets no more code or message alerts from SabSorted. Their new SMS app shows them. When SabSorted is next opened, it shows the screen of `FIRST-4`.
  - The app also tries to show one notification: "SabSorted is no longer your SMS app. Its alerts are off." **(Proposed)** It may not be possible: when the app stops being the SMS app, Android can take away its permission to show notifications ([Android's role code](https://android.googlesource.com/platform/packages/modules/Permission/+/refs/heads/android17-release/PermissionController/role-controller/java/com/android/role/controller/model/Role.java)). To be proven in Phase 2. The screen in the app is the sure place to learn it.
- **ROLE-4** Drafts and unsent messages written in SabSorted are kept, and still show without the role, as do held messages marked "Not saved yet".
  - A message that was in the undo time becomes "Not sent". A message already handed to Android may still go out.
- **ROLE-5** When the role comes back, the app picks up every message that arrived or was deleted in between. Messages the other app saved do not ring again where the phone reliably says who saved them; elsewhere, one from the last 24 hours may ring once. Messages SabSorted saved before losing the role, and never alerted, still ring. **(Proposed)**
- **ROLE-6** On Android 17, some codes less than 3 hours old are hidden from apps that are not the SMS app ([Android 17 changes](https://developer.android.com/about/versions/17/behavior-changes-17)). After regaining the role, the app reads again once they are older, so none stay missing. The reading 3 hours later is not built yet: until then these codes are expected to show when the app is next opened, which has not been tried on Android 17.
- **ROLE-7** If only the permission to receive SMS is taken away while SabSorted is still the SMS app, Android does not hand new messages over. The app never sees them, so it can neither save them nor find them later. It must say so clearly when it starts without that permission. The warning is not built yet. **(Proposed)**

## RECV: receiving

- **RECV-1** An incoming SMS is saved to the phone's shared SMS store before anything else. Then comes the quick code check and the alert, then full sorting. An alert never waits for full sorting, an update of the app's data, or an import.
- **RECV-2** A saved message always shows in the inbox, under All, even if sorting failed or has not run.
- **RECV-3** A long message sent in parts appears as one message once all parts are in ([Android's receive code](https://android.googlesource.com/platform/frameworks/opt/telephony/+/refs/heads/android17-release/src/java/com/android/internal/telephony/InboundSmsHandler.java)).
  - If parts are still missing, Android holds the message and the app cannot see it. Android may delete the parts after about 7 days; the app never gets them.
- **RECV-4** Two genuine messages with the same text are both kept and both alerted. If the sender, text and sent time are all the same, and the network gave a sent time, it is one message delivered twice: both copies are kept, with one alert. Android may itself drop an exact network repeat of one message.
- **RECV-5** If the phone's storage is full, Android may refuse a message before any app sees it ([Android's receive code](https://android.googlesource.com/platform/frameworks/opt/telephony/+/refs/heads/android17-release/src/java/com/android/internal/telephony/gsm/GsmInboundSmsHandler.java)). Seen on Android 11 and 17 emulators, once Android had noticed that storage was full: the message was not handed to the app. Whether the network sends it again is to be proven in Phase 2.
  - The app shows a low storage warning when space is nearly gone. **(Proposed)**
  - Android has [an announcement that it refused a message](https://developer.android.com/reference/android/provider/Telephony.Sms.Intents#SMS_REJECTED_ACTION), without its text. Where it reaches the app and gives lack of space as the reason, the app alerts: "A message could not be received. Storage is full." For any other reason it does nothing. **(Proposed)** Whether it reaches the app is to be proven in Phase 2.
- **RECV-6** If the phone's store refuses to save a message that reached the app, the app keeps it itself and alerts. The message shows in All and in its chat, marked "Not saved yet". The app tries again after a growing delay, each time it starts and each time it is opened, until the store takes it. The alert follows the usual rules, so a blocked sender stays quiet.
  - The app keeps a small reserve of space, made when it becomes the SMS app and checked each time it starts, so that this works even when the phone is full. **(Proposed)** To be proven in Phase 2.
  - If even that fails, the alert carries the text and is then the last copy, and it says so. A long message needs several alerts, because Android limits their length. It is lost if the alert is cleared or the phone restarts. Opening the alert shows the text while the app is still running. The app never says the text is complete unless it is.
  - A second failed try replaces this alert. If the message is saved later, the alert is removed once the message's own alert shows.
  - This last-copy alert shows its text even with app lock on, because hiding it could lose the message. It is posted even for a blocked sender, then without sound. The text is hidden on the lock screen and readable once the phone is unlocked. If the phone blocks the app's notifications, it cannot be shown. Nor can it, or a new code, if such alerts alone fill Android's limit for one app.
- **RECV-7** If the app is closed or crashes **before** the message is saved, Android does not deliver it for saving again ([Android's receive code](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android17-release/services/core/java/com/android/server/am/BroadcastQueueImpl.java)). SabSorted is to save and alert it from a second announcement. On emulators with Android 8, 11 and 17, Android announced the message once more after the app's process was ended, and an experiment app saved it. The product does this; for real phones, to be proven in Phase 2. A picture notice has a second announcement too (read in Android's source, to be seen on emulators).
  - Android skips an app that is crashing, and one whose "has stopped" box is still open, so messages could be lost after any crash (seen on emulators: a crash before the save lost the message on Android 8 and 11, and a message that came while the box was open was lost on Android 8 and late on Android 17). The app therefore catches its own errors before the save and keeps the message (`RECV-6`). For any other error it first lets a message in hand be saved, then ends itself without that box, and says so once the next time it is opened. If errors keep coming, it opens in a reduced state that still receives, saves and alerts, says that something keeps failing, and shows a plain list of the newest messages.
  - It can still be lost if the app dies both times, crashes in a way it cannot catch, or is force stopped, before the save; or if it comes while Android's box is open after a crash the app could not catch. SabSorted keeps that gap as short as it can: it saves the message first, before doing any other work that could go wrong.
  - In any doubt it is saved, so it can show twice. An identical message sent in the same second is taken for the same one.
- **RECV-8** If the app dies **after saving but before the alert**, it notices the saved message the next time it runs. When that will be is not promised. If the app died in the moment between showing an alert and noting that it did, the same alert can show once more, even if it was cleared.
  - An error of the app between the save and the alert is caught as well, or ends the app instead of crashing, so that Android's second announcement starts it again and the alert comes without delay (`RECV-7`).
  - If the message arrived in the last 24 hours, it alerts once then. Older ones stay unread, without a sound. Messages another app saved do not alert where the phone reliably says who saved them; elsewhere, a recent one may alert once. **(Proposed)**
  - More than five missed messages at once give one summary alert, but every message with a code gets its own, as far as Android's limit allows (`ALERT-7`).
- **RECV-9** If the app dies **after the alert but before sorting**, the message is sorted the next time the app runs, with no second alert, except for a code found only then (`ALERT-4`). If the app cannot tell that a recent unread code already sounded, it may sound once more.
- **RECV-10** After a restart and before the first unlock, Android holds new messages and shows its own general "new message" notice ([Android's receive code](https://android.googlesource.com/platform/frameworks/opt/telephony/+/refs/heads/android17-release/src/java/com/android/internal/telephony/InboundSmsHandler.java)). SabSorted saves and alerts them after unlock.
- **RECV-11** Numbers already blocked in the phone's own call or message app are dropped by Android before SabSorted sees them ([blocked numbers](https://developer.android.com/reference/android/provider/BlockedNumberContract)). The Blocked page says this. Some phone makers may keep their own block list. To be proven in Phase 2.
- **RECV-12** A "flash" message and a message that asks to replace an earlier one are saved and alerted as ordinary new messages. Nothing is overwritten. **(Proposed)**
- **RECV-13** A message with an empty body, or an old, foreign or odd sender name, is shown like any other and goes to `GENERAL` if nothing else fits.
  - If no part of a message can be read, the app keeps it as it arrived, alerts "A message could not be read", lists it in All and tries again after an app update.
  - If only some parts can be read, they are saved and shown with a note that a part is missing, and the message is also kept as it arrived.
- **RECV-14** If the phone's clock was more than a day behind the network's time when a message arrived, the list and search show and order it by the network's time, and it still counts as recent for alerts. A wrong future time from the network then puts a message at the top, where it is seen, until a later message shows the phone's clock is right **(Proposed)**. An unread message that arrived or was sent in the last 24 hours counts as recent too **(Proposed)**.

## ALERT: notifications

- **ALERT-1** Each kind of alert is its own notification channel: codes, people, money, orders, offers, other messages, spam, and problems (not sent, backup). The person sets sound and pop-up in the phone's settings, and the app cannot change them afterwards ([channels](https://developer.android.com/develop/ui/views/notifications/channels)).
- **ALERT-2** Offers are silent by default. A promotion the first quick check cannot recognise may still ring once (see `ALERT-4`).
- **ALERT-3** Spam makes no sound and no pop-up, and a count shows on Spam in More.
  - The alert goes out before full sorting. A message that turns out to be a possible scam (`SPAM-1`) has therefore alerted as an ordinary message. The alert is then updated without sound, and its links and buttons follow the mark. It is not spam, so it moves nowhere.
  - A message caught by your own word rule, which is checked during full sorting, may have alerted once too. That alert is updated without sound to say it moved to Spam. It is not withdrawn.
- **ALERT-4** The alert is posted with what is known at that moment. When sorting finishes, it is updated quietly and does not sound again. The one exception: if a code is found only then, and the first alert made no sound, it alerts once more on the codes channel.
  - A quick check picks the channel without waiting, first match wins **(Proposed)**: a code (or a clear code word, `OTP-10`): codes. A sender covered by your spam rule: spam. A sender ending in -P, unless the text says money moved (such as "debited" or "credited"): offers. An ordinary phone number: people. A sender the app's own list knows as a bank: money; as a shop or delivery company: orders. Anything else, or the list not loaded yet: other.
  - For a mark or a rule match found later, see `ALERT-3`.
  - If the app cannot read its sender lists and alert settings, it alerts anyway and behaves as if app lock were on (`LOCK-4`).
- **ALERT-5** If a category's alerts are turned off, its messages still arrive and show unread. A code always uses the codes channel, whatever the sender's category.
  - If the codes channel is off or silent, Settings under OTPs says so and links to the phone's settings.
- **ALERT-6** Tapping an alert opens that exact message.
  - If the message has since been deleted, the chat opens.
- **ALERT-7** Alerts from several chats are grouped, one entry for each chat. While many alerts are showing, the group entries are left out to make room.
  - Android shows only so many alerts from one app. When there are many, ordinary message alerts give way to one summary first, then the oldest code; all stay unread. The codes showing are always the newest ones: codes received since the app's process started go by when they were received, all others by message time, so a code just received is the newest whatever the phone's clock says.
- **ALERT-8** An alert offers "Mark read", and "Reply" when the sender can get replies. Android shows [at most three buttons](https://developer.android.com/develop/ui/views/notifications). The order is: "Copy" for the first code, "Copy" for the second, "Reply", "Mark read"; what does not fit is left out. So only an alert with two codes from someone who can get replies has no "Mark read". A reply from an alert follows the same send rules as `SEND`, using the SIM of that chat. It leaves the chat's draft as it was. An answer to a group is not sent from the alert: the button opens the chat, and a text typed anyway is kept as the chat's draft.
  - On a two-SIM phone the Reply button names the SIM it will use (`SEND-10`). If no SIM is settled, Reply opens the chat.
  - If the reply cannot be sent, a "Not sent" alert appears and the text is kept in the chat.
- **ALERT-9** By default the lock screen shows the sender but not the message or the code; the person unlocks to see it. **(Proposed)** "Hide content on the lock screen" can be turned off. The phone's own lock screen settings also apply. An alert that came while the phone was unlocked can keep its text when the phone is locked later, if Android has ended or paused the app by then and the phone's own setting shows everything on the lock screen. In the same way, an alert hidden at locking can stay without its text after unlocking until the app runs again, for example when it is opened. The last-copy alert of `RECV-6` is always hidden there.
- **ALERT-10** No alert ever covers the whole screen.

## OTP: codes

- **OTP-1** A message with a code alerts with a "Copy" button (see `OTP-11`), and the chat and list show the code with "Copy". The copied code is marked as sensitive so the phone does not preview it ([clipboard guidance](https://developer.android.com/privacy-and-security/risks/secure-clipboard-handling)).
  - If the code is not recognised, the message still alerts and shows in full. The text can be copied.
- **OTP-2** Where the message says what the code is for, the app shows that line above it.
  - If it does not say, no purpose is shown.
- **OTP-3** When a message holds several codes, each is shown with its own "Copy". The alert offers the first two; the rest are copied from the message. **(Proposed)** Each button shows which code it copies, unless codes are hidden.
- **OTP-4** If the message states how long the code is valid, "Copy" shows until then, and after that a grey "Expired at" tag.
- **OTP-5** If no time is stated, the app makes none up and never says "Expired". The chat keeps "Copy"; the list row shows "Copy" for 24 hours and then a plain "Code" tag. **(Proposed)**
- **OTP-6** "Copy codes automatically" is off by default. When on, it says that it replaces whatever was copied last. It does nothing while app lock is on, or while the phone is locked unless `OTP-8` is on.
  - If Android does not allow copying in the background, the alert's "Copy" button still works. To be proven in Phase 2.
- **OTP-7** "Delete old codes" is off by default. When on, the whole message moves to the recycle bin after 24 hours, with any payment details in it, and the setting says so. **(Proposed)**
  - Only messages in the OTPs category are moved, never one in People. Unread and starred messages are not moved. **(Proposed)** Nor is a message in which no code was read, for example one moved to OTPs by hand. A message you take back out of the bin is not moved again.
- **OTP-8** "Copy codes while the phone is locked" is off by default. **(Proposed)** When off, "Copy" asks to unlock first. This is about the phone's own lock only; for app lock see `LOCK-4`.
- **OTP-9** "Lock the OTP list" asks for unlock before the OTPs tab opens. It is off, and can be turned on only when app lock is on.
- **OTP-10** A code is never marked as a possible scam, never put in spam by the person's own spam rules or "Mark as spam", and never held back by a mute. Only blocking the sender stops it.
  - The same protection covers a message that clearly speaks of a code, such as "OTP for order 4821", even when the app cannot read a code from it. It alerts on the codes channel, without "Copy". A warning such as "never share your OTP" does not count. **(Proposed)**
- **OTP-11** "Copy button in alerts" is on by default. When off, the alert has no "Copy"; the chat and list still do.

## INBOX: list, tabs and selecting

- **INBOX-1** All is always the first tab and shows every category. The other tabs are People, Money, Orders, Offers and OTPs. Messages in `GENERAL` show only in All. Government notices are among them and have no tab of their own.
- **INBOX-2** The bottom bar holds All, the first three visible categories, and More. The other categories sit in More. More also holds Starred, Archive, Spam, Blocked, Recycle bin and Settings.
- **INBOX-3** Each row is one chat: sender, newest message of that tab, time, unread mark, and at most one tag. A warning wins over a tag. On a phone with two SIMs the SIM is marked where it matters.
- **INBOX-4** Money also shows refunds, which belong to Orders. Counts use each message's one category, so they add up.
- **INBOX-5** The app opens on All, unless the person chose another tab.
- **INBOX-6** "Pin" keeps a chat at the top of All and of each tab where it shows, with no limit on how many. **(Proposed)**
  - A new message in a pinned chat does not unpin it.
- **INBOX-7** Holding a row starts selecting. The person can select many chats and mark read or unread, archive, pin, mute, delete or block them (for a group, see `SENDER-8`). In a chat, messages can be selected to copy, forward or star.
- **INBOX-8** Swiping a row right marks it read and left archives it. Each side can be set to: mark read or unread, archive, delete, or nothing. **(Proposed)**
  - Every swipe can be undone from the bar that appears.
- **INBOX-9** Deleting or archiving shows an "Undo" bar. Delete moves to the recycle bin, never straight out.
- **INBOX-10** The menu offers "Mark all read" and "Show unread only".
- **INBOX-11** Each tab has its own empty state. While old messages are still being sorted, the list says so with a count.
- **INBOX-12** Scrolling, floating buttons and the go-to-top button follow the [design handoff](../design/handoff.md).
  - If the list cannot be loaded, the screen says so and offers "Try again". It never shows "No messages yet" for an error.

## CHAT: conversation

- **CHAT-1** A chat shows all messages with one sender or group, oldest to newest, with day labels, the time, and the SIM on a two-SIM phone. It loads older messages as the person scrolls.
  - A business that sends with different operator letters (the first two letters of its name) shows as separate chats. Block, trust and mute still cover all of them.
  - Messages with no sender are one chat called "Unknown sender".
- **CHAT-2** Each sent message shows its state: see `SEND-6`.
- **CHAT-3** Holding a message offers copy, forward, star, delete, details and "Why is this here?".
- **CHAT-4** Links open only when tapped. A link marked suspicious, and every link and number in a message marked "Possible scam", is switched off (see [sorting rules](sorting-rules.md)).
  - If no app can open a link, the app says so.
- **CHAT-5** Chats with people offer a few short quick replies. Tapping one puts it in the box; the person still taps Send. **(Proposed)**
- **CHAT-6** Whether a chat has a message box depends on the kind of sender.

  | Who sent it | Replies | Name in code |
  |---|---|---|
  | An ordinary phone number | yes | `PHONE_NUMBER` |
  | A short code: a number of only a few digits | yes, unless Android refuses (to be proven in Phase 2) | `SHORT_CODE` |
  | A business name, any other name in letters, or no sender at all | no; the chat says "This sender can't receive replies" | `BUSINESS_HEADER`, `UNRECOGNISED_HEADER`, `UNKNOWN` |
- **CHAT-7** A message with no text and nothing attached shows as "Empty message".
  - If a message holds broken characters, the rest still shows.
- **CHAT-8** Opening a chat marks its messages read.

## SEND: compose, drafts, undo and SIM

- **SEND-1** A new message starts from a list of recent people, a contact search, or a typed number.
  - If the number is too short or not a number, the box says why and Send stays off.
  - If the number is not saved, the app offers "Send to" that number and says it is not in contacts.
- **SEND-2** Send is off while there is nothing to send.
- **SEND-3** The box shows the characters left and how many SMS the text needs. Hindi and many emoji fit far fewer characters per SMS than plain English: about 70 instead of 160, and less in each part of a long message ([Android's limits](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android17-release/telephony/java/android/telephony/SmsMessage.java)).
- **SEND-4** Unfinished text is kept as a draft, one for each chat. It survives leaving the chat, closing the app and a restart, and the list shows "Draft". Drafts stay visible in SabSorted even when it is not the SMS app.
  - If a draft cannot be saved, the app says so while the text is still on screen.
- **SEND-5** "Undo before send" is off by default; choices are off, 3, 5 and 10 seconds. While it counts, the message says "Sending" with "Undo". Undo returns the text to the box; if something new has been typed there, the returned text goes first and the new text after it. There is no undo after that time.
  - Leaving the app, or the screen turning off, stops the count and nothing is sent. The text goes back in the box as a draft, as with Undo, and the list shows "Draft". So a message left behind too early waits there until the person taps Send again.
  - A see-through window of another app over SabSorted is not leaving: the count goes on.
  - A reply from an alert or the call screen has no undo time and goes at once.
  - If the phone held the timer up by more than 30 seconds, the message shows "Not sent" and nothing goes.
  - If the app dies during the undo time, nothing was sent. The message shows "Not sent" and is never sent by itself.
- **SEND-6** A sent message shows one of these states.

  | The person sees | What it means | Name in code |
  |---|---|---|
  | "Sending" with Undo | nothing has been given to Android yet | `UNDO_WAIT` |
  | "Sending" | given to Android, no answer yet | `SENDING` |
  | "Sent" | the network accepted every part | `SENT` |
  | "Delivered" | a delivery report said every part arrived | `DELIVERED` |
  | "Not sent" | it definitely failed, and no earlier try may have gone; with "Tap to try again" | `FAILED` |
  | "Not sure if sent" | no clear answer, with "Send again" | `UNKNOWN` |

- **SEND-7** With no signal or in flight mode, the message shows "Not sent" with the reason "No signal", or stays "Not sure if sent" if an earlier try may have gone. It is sent again only when the person taps. A picture message with no signal can also show "Not sure if sent", because Android may already have tried.
- **SEND-8** If no result comes, the parts disagree, or the phone restarted or the app died while sending, the message shows "Not sure if sent". The app warns that it may have arrived, and **never resends by itself**.
  - The same if Android's send call itself fails with an error.
  - A later try that fails leaves it "Not sure if sent" while an earlier try may have gone.
  - If a result arrives later, the state is corrected. If an earlier try turns out to have been sent, the message shows "Sent", even if a later try failed.
  - An unsent message that SabSorted has no record of sending, for example one left by another app, also shows "Not sure if sent" and warns before it is tried again.
  - No other SMS app should send it by itself either; it is saved in the phone's store as not sent.
- **SEND-9** "Delivery reports" is off by default, because some networks charge for them.
  - If no report comes, or it says the network is still trying, the message stays "Sent". That does not mean it failed.
  - If a report says it could not be delivered, the message shows "Sent, but the network could not deliver it". It is never sent again by itself.
- **SEND-10** On a two-SIM phone the chosen SIM is always visible. A new chat uses the phone's default SMS SIM, or asks if the phone has none; after that a chat keeps the SIM last chosen in it. **(Proposed)** The setting "SIM for new chats" offers: the phone's default, SIM 1, SIM 2, or ask each time. **(Proposed)** The app never switches SIM by itself.
- **SEND-11** If the chosen SIM was removed or turned off, the draft stays and the person chooses again. Nothing goes from another SIM without that choice.
  - If it is removed after Send was tapped but before the message was given to Android, it shows "Not sent", or stays "Not sure if sent" if an earlier try may have gone. After that, without a clear answer, it shows "Not sure if sent".
- **SEND-12** A message to several people is sent either as a group picture message or as a separate SMS to each (see `MMS-5`). With separate SMS, each person's copy has its own state, and no copy goes to this phone's own number, in any form that the country of its SIM shows to be the same; a message written to oneself alone is sent. Where the phone's number is not known, the list is sent as it is.
  - If some people were already sent to and the rest could not be, the rest show "Not sent", each with its own "Tap to try again".
- **SEND-13** "Forward" opens a new message with the text filled in. Nothing is sent until the person picks who and taps Send.
- **SEND-14** Other apps can open a new message with `sms:`, `smsto:`, `mms:` and `mmsto:` links or shares. The number, text and attachment are filled in, and **nothing is sent without a tap on Send**.
  - If a draft already exists for that person, it is kept and the new text is added after it. **(Proposed)**
  - If SabSorted is not the SMS app, or app lock is on, it asks for that first.
- **SEND-15** "Reply with a message" on the phone's call screen sends that text as an SMS to the caller. Android's own call service [sends it itself](https://android.googlesource.com/platform/packages/services/Telecomm/+/refs/heads/android17-release/src/com/android/server/telecom/RespondViaSmsManager.java). A call app, such as a phone maker's, may ask SabSorted to send it ([Android's SMS intents](https://developer.android.com/reference/android/provider/Telephony)); what follows is for that case. The person's choice on the call screen is the tap. A SIM that the request names is used, also on a phone with one SIM; if it is not in the phone, nothing is sent, the text is kept and the person is asked (`SEND-11`). A request that names two different SIMs, or gives something that cannot be read as the id of a SIM, is treated as one whose SIM is not there. Where none is named, the only SIM is used; with two, the SIM of the call is used where Android tells us (to be proven in Phase 2).
  - If Android does not say which SIM and the phone has two, nothing is sent. The text is kept in the chat and an alert asks the person to choose the SIM. **(Proposed)**
  - If it cannot be sent, a "Not sent" alert appears and the text is kept in the chat.
- **SEND-16** Android may ask the person to confirm a message to a paid short code.
  - If the person says no, or Android refuses, the message shows "Not sent", unless an earlier try may have gone.
- **SEND-17** A signature can be added to outgoing messages. It is off by default.
- **SEND-18** If the phone is too full to save a message before sending, it is not sent, the text stays in the box and the app says why.
- **SEND-19** "Sound when a message is sent" is off by default. **(Proposed)**

## MMS: pictures and groups

- **MMS-1** The person can attach a picture or file, preview it, remove it, and see its size. Received attachments can be opened, saved and shared.
- **MMS-2** Each mobile network limits the size of a picture message ([carrier settings](https://developer.android.com/reference/android/telephony/CarrierConfigManager)). A large picture is made smaller to fit, and the person sees the result before sending. The "MMS size limit" setting defaults to the network's limit. **(Proposed)** "Try again" is held to the limits of the SIM it would go on, size and number of people, and to the setting as it is then; over one of them nothing is sent and the message stays.
  - If a file cannot be made small enough, it is not attached and the app says the limit.
- **MMS-3** Sending uses the states of `SEND-6`.
  - A definite failure, such as mobile data being off, shows "Not sent" with the reason and "Tap to try again", unless an earlier try may have gone: then it shows "Not sure if sent".
  - Anything else that is not a clear success, including the app dying while sending, shows "Not sure if sent" until a result comes. It is never resent by itself.
- **MMS-4** An incoming picture message appears at once with sender and time, even before the content is downloaded. It shows as waiting (`MMS_WAITING`), downloading (`MMS_DOWNLOADING`), ready (`MMS_READY`), failed (`MMS_FAILED`), expired (`MMS_EXPIRED`) or no longer on the network's server (`MMS_GONE`).
- **MMS-5** Group messages show one chat with all members and each sender's name. "Group messages" is set to group picture message by default, or separate SMS to each. **(Proposed)**
  - A group message lists everyone in it, including this phone's own number. If the app does not know that number, it cannot tell which one is you, so it asks. To be proven in Phase 2.
  - If the network does not allow group picture messages, the app says so and offers separate SMS.
- **MMS-6** "Download automatically" is on by default, and off while roaming. **(Proposed)** When off, the message shows "Download".
- **MMS-7** While roaming, a waiting message says that downloading may cost money; the person can download it by hand.
- **MMS-8** If a download fails, the message stays with "Try again". The reason is shown, for example that mobile data is off.
  - If the app dies while downloading, the message is not lost: it goes back to waiting and can be downloaded again.
  - If the download works but saving fails, for example on a full phone, the message stays as failed. The app keeps what it downloaded, and it tries to save it again, also on "Try again", without downloading again. A code in it alerts once. **(Proposed)**
- **MMS-9** If the network's holding time has passed, the message shows "Expired" and suggests asking the sender to send it again. It is not deleted by itself.
  - If the network's server says it no longer has the message, the app says so and suggests the same. **(Proposed)**
- **MMS-10** The alert for a picture message that is not downloaded says so. It never waits for the download.
  - If the downloaded text has a code and the first alert made no sound, it alerts once with sound on the codes channel, unless the sender is blocked.
- **MMS-11** The phone first gets a short notice of a picture message ([Android's MMS receive code](https://android.googlesource.com/platform/frameworks/opt/telephony/+/refs/heads/android17-release/src/java/com/android/internal/telephony/WapPushOverSms.java)). The app saves that notice before anything else, then alerts, then downloads.
  - If the notice cannot be read, the app keeps it as it arrived and alerts that a picture message could not be read.
  - A notice the network repeats before it is downloaded shows once.
  - A detail that cannot be read, such as an odd subject, is left out; the message still shows.
  - After it has saved a downloaded message, the app tells the network's server that it has it. If that fails, it tries again until the network's holding time ends; the message stays. **(Proposed)**
- **MMS-12** If the app dies before the notice is saved, Android may not hand it over again, and the picture message can be lost. No app can close this gap; SabSorted keeps it as short as it can. To be proven in Phase 2.
- **MMS-13** If the phone's store refuses the notice, the app keeps it itself and alerts. It shows in All and in its chat, marked "Not saved yet", as in `RECV-6`. The app tries again after a growing delay, each time it starts and each time it is opened.
  - If the app cannot keep it either, the alert says who sent it, that a picture message is waiting and could not be kept, and to ask them to send it again.
- **MMS-14** If the app dies after saving the notice but before the alert, the missed alert comes the next time it runs, under the same rules as `RECV-8`. **(Proposed)**

## SORT: what sorting shows and how to correct it

- **SORT-1** Each message has exactly one category.

  | Category | Tab | Holds |
  |---|---|---|
  | `PEOPLE` | People | messages from and to people |
  | `MONEY` | Money | bank, card, wallet, UPI, bills, recharges due |
  | `ORDERS` | Orders | orders, deliveries, refunds, bookings and trips **(Proposed)** |
  | `OFFERS` | Offers | promotions |
  | `OTP` | OTPs | one-time codes |
  | `GENERAL` | none | government notices and everything else, including anything not understood |

  Spam is not a category; see `SPAM`.
- **SORT-2** Anything unknown, or a failure while sorting, goes to `GENERAL`. It is never hidden.
- **SORT-3** A row shows at most one tag, such as Debited, Credited, Refund, Due, a delivery date, Offer or Government. Date wording follows the [design handoff](../design/handoff.md). Government notices show in All only, with "Government".
- **SORT-4** A delivery tag comes from its own message only; a later "delivered" message does not change an earlier one.
- **SORT-5** If a payee cannot be read, the app shows "Unknown". If a stated value such as a limit cannot be found, it shows "Not found". It never shows a text fragment or a made-up 0.
- **SORT-6** "Why is this here?" shows the category, exactly one reason in a sentence, and the words that decided it.
  - If the reason is that nothing matched, it says so plainly.
- **SORT-7** From that sheet the person moves the message to another category. This moves only that message unless "Also move future messages" is ticked; the tick starts off. **(Proposed)** "Future" means messages that arrive after the tick; older ones, imported or already here, do not move.
  - A correction survives a restart, an app update, re-sorting and restore.
- **SORT-8** Settings under Categories changes the order and visibility of tabs. All stays first and cannot be hidden. Hiding a category hides its tab, never its messages. The default order is People, Money, Orders, Offers, OTPs. **(Proposed)** "Move up" and "Move down" work without dragging.
- **SORT-9** When an app update improves the rules, old messages are sorted again in the background. This never moves a message from the inbox to Spam. The old result stays visible until replaced, and the person's choices are kept.
- **SORT-10** "Show tags" is on by default.

## SENDER: sender check, blocked, trusted and muted

- **SENDER-1** Tapping the sender's name opens the sender check, with one of three results. An ordinary number with no mismatch warning has no result, and the check shows only the number. The result comes from the sender's name; the mismatch warning also looks at whether the message says it is from a bank or business. It never checks links or whether the message is true.

  | Result | Meaning |
  |---|---|
  | "Recognised sender format" | the official Indian business format, explained part by part |
  | "Unknown sender format" | not that format; may be foreign or old |
  | A mismatch warning | it says it is a bank or business but came from an ordinary number |

- **SENDER-2** The app never calls a sender or message safe. A recognised format does not prove that.
- **SENDER-3** A mismatch warning stays on the message and offers "Block sender" and "See why". The explanation gives the cybercrime helpline 1930 for lost money ([Sanchar Saathi](https://sancharsaathi.gov.in/sfc/)). The app never offers a number or link taken from a suspicious message.
- **SENDER-4** A known business shows its logo only when the whole sender is in the official format and its code matches exactly. An ordinary phone number never gets a logo, whatever the text says. Logos are used only with a recorded source and terms; initials otherwise. Several sender codes of one business share one name and logo.
- **SENDER-5** A saved contact shows its name and photo. A business with no logo shows initials.
- **SENDER-6** "Block" keeps the sender's messages, lists them under Blocked, and sends no alert. SabSorted uses its own block list, so nothing is thrown away.
  - If the person unblocks, the kept messages return to the inbox.
  - If the app is not sure which country a number is from, it shows the full number first, so the person can confirm or change the country before blocking.
- **SENDER-7** "Trust" means the sender is never caught by a spam rule or marked "Possible scam". Other warnings still show.
- **SENDER-8** "Mute" keeps a chat in the inbox with no sound. A code from it still alerts.
  - Muting a group chat mutes only that group. A group cannot be blocked as a whole; the app offers to block a member, whose messages in the group then go to Blocked.
- **SENDER-9** One Settings page lists blocked, trusted and muted senders, with add and remove for each. It also lists senders the person said are not spam, with remove.
  - A message with no sender cannot be blocked, trusted or muted, and no rule or "Also move future messages" can be made for it. Single messages can still be marked as spam or moved.
- **SENDER-10** A business name is shown instead of the code only when the whole sender is in the official format and its code matches our list exactly. The code stays visible in the chat header and the sender check. Otherwise the sender text itself is shown. An ordinary number never gets a business name.
- **SENDER-11** For a business sender, block, trust, mute, corrections and spam rules cover that sender code with that ending (promotional, service and so on), whatever the two operator letters. **(Proposed)** Blocking a bank's promotions does not block codes it sends with another ending. The block dialog says which kind is blocked. For example, blocking `AX-NILABK-P` also blocks `BV-NILABK-P`, but not `AX-NILABK-T`.

## SPAM

- **SPAM-1** No message is moved to Spam by an automatic pattern. A message that matches a strong scam or bulk pattern stays in the inbox with the mark "Possible scam". Its links and numbers cannot be tapped, one tap on "Mark as spam" (`SPAM-5`) moves it to Spam, and "Why is this marked?" says what matched. The mark is narrow: only for an ordinary phone number that is not a contact, that the person never wrote to and has not trusted. See [sorting rules](sorting-rules.md).
  - If contacts or "never wrote to" cannot be checked, for example contacts access is refused or the first import has not finished, there is no mark.
- **SPAM-2** Never marked "Possible scam": a government sender, a trusted sender, a message with a code. Language or script never raises the risk. Also never: a business sender in the official format. "A message with a code" includes one that clearly speaks of a code (`OTP-10`).
- **SPAM-3** Spam, which holds only what the person marked or their rules caught, is kept until the person deletes it. **(Proposed)** It is listed under Spam in More, with a count, and search still finds it.
- **SPAM-4** "Not spam" returns the message to its own category, and it stays out after updates and re-sorting. It also removes a spam rule the person made for that sender, and takes the "Possible scam" mark away from that sender's messages for good.
  - The person's own word rules still work. If one caught the message, the app says which, and offers to change it or to trust the sender.
  - In a group chat it covers only the chosen messages; no rule for a member changes.
- **SPAM-5** "Mark as spam" moves the chat's messages to Spam, with "Undo". Later messages from that sender go there too: it adds a sender spam rule that the person can see and remove. "Undo" removes that rule too.
  - A message with a code is the exception: it stays in the inbox and alerts, including codes already in the chat. Only "Block" stops codes.
  - In a group chat, "Mark as spam" moves the messages but adds no rule for any member.
- **SPAM-6** The person can make their own spam rules by sender or by words, and test a rule on a sample message before saving.
  - No rule of the person, by sender or by words, ever catches a message with a code.
  - Word rules also skip money movements and government senders.
- **SPAM-7** Version 1 only sorts spam on the phone. Nothing is sent to anyone, and the app never uses the word "report" for it. **(Proposed)**

## BIN: archive, star, recycle bin and clean inbox

- **BIN-1** "Archive" hides a chat from the inbox. It is listed under Archive and can be moved back. A new message brings the whole chat back to the inbox; a chat is never in both Archive and the inbox. This goes by when the message arrives, not by the time shown for it. **(Proposed)**
- **BIN-2** "Star" marks a message. Starring never moves it. Starred lists messages only, not chats, in version 1. **(Proposed)**
- **BIN-3** "Delete" moves messages to the recycle bin. They stay in the phone's shared store and are only hidden in SabSorted. The page says: other SMS apps can still see them, and uninstalling SabSorted brings them back.
- **BIN-4** A binned message can be restored to where it was.
- **BIN-5** The bin is emptied 30 days after deleting. Choices are 7, 30, 90 days, or never.
  - If SabSorted is not the SMS app when the time comes, nothing is deleted until it is again.
  - A message deleted while the phone's clock was behind counts its days from no earlier than when the clock was put right. **(Proposed)**
  - Automatic emptying also waits, and the Recycle bin page says so, when settings were damaged, while a restore or import is unfinished, after an import or a restore that did not bring the bin setting or did not finish, or when the phone's clock is more than 7 days ahead of when the app last ran (also after the phone was off that long). It goes on once the person opens the recycle bin or confirms the limit. After a smaller jump of the clock, or the clock being set back, it waits a day and then goes on by itself. **(Proposed)**
- **BIN-6** "Delete forever" asks first. It removes the message from the phone's store, from search and from backups made afterwards. A backup being made at that moment, and backups already made, may still hold it until they are replaced.
  - If the app dies part way, it finishes the job the next time it runs.
  - If the message in the store is not exactly the one the person chose, it is not deleted.
- **BIN-7** "Clean inbox" offers three groups: old codes (`OTP`), offers (`OFFERS`) and order updates (`ORDERS`), older than a chosen age: 1, 3, 6 or 12 months. **(Proposed)** Old codes can be from any sender, including a government one. Money messages, people's messages and government notices are never offered. Refunds are never counted as order updates. It shows the count for each group before anything moves, then moves them to the recycle bin with "Undo".
  - Starred, unread and pinned messages are never included. **(Proposed)**
  - If nothing matches, it says so.

## SEARCH

- **SEARCH-1** Search looks through message text and sender names, shows the newest first, and opens a result at the matching message.
- **SEARCH-2** English and Hindi both work, and Devanagari digits match ordinary digits. **(Proposed)** A word is matched in the script the message uses; there is no translation.
- **SEARCH-3** Typing an amount finds it however it is written: 1240 finds "Rs 1,240.00" and "₹1,240".
- **SEARCH-4** Typing a month, in English or Hindi, finds messages from that month and messages that mention it. Without a year it means that month of any year.
- **SEARCH-5** While old messages are still being indexed, results show with "Still going through older messages. More results may appear."
- **SEARCH-6** Results include archived, spam and blocked messages, labelled, and never the recycle bin. **(Proposed)**
- **SEARCH-7** Recent searches are kept on the phone only and can be cleared.
  - If nothing is found, the screen suggests checking the spelling or trying part of a name, an amount or a month.
- **SEARCH-8** Results can be filtered by category and by month.

## BACKUP: backup, restore and XML

The file format is in the [data model](data-model.md).

- **BACKUP-1** Backup needs no passphrase. It is on by default: once the app is the SMS app and the first sorting is done, it turns itself on, with nothing to answer, and runs by itself. Switched off, also before it ever ran, it stays off.
  - **A passphrase is a choice** for those who want more safety: at least 8 characters **(Proposed)**, typed twice, with a hint if the person wants one. They confirm that nobody can reset it. It can be set, changed or taken away at any time, and the next backup is made at once.
  - The hint is shown when the passphrase is asked for. It is stored readable in the file, so the app says that anyone with the file can read it, and refuses a hint that contains the passphrase.
  - **What the page says about a backup without a passphrase:** "Protects your messages if the app is removed or the phone is reset and you kept a copy. Anyone who gets this file can read your messages." And with one: "Only someone who knows the passphrase can read this file."
  - After a passphrase is set, backups made before it stay readable by anyone until new ones replace them. The page says so.
  - Too little memory for a passphrase (a few small phones): the app says that this phone cannot protect a backup with a passphrase. It never makes an unprotected one instead by itself; the person can choose that. Restoring a protected file there says the same and changes nothing.
- **BACKUP-2** A backup holds SMS and picture messages and the person's choices: stars, archive, pins, recycle bin entries, corrections, "Not spam" and spam marks, blocked, trusted and muted senders, spam rules, category order and settings. It is compressed. With a passphrase only that opens it; without one anybody can.
  - Categories are not in the file: they are worked out again after a restore, and the corrections are applied. Drafts are not in it.
  - Picture messages not yet downloaded or saved, and messages marked "Not saved yet" or that could not be read, are not in the file. The Backup page counts them.
  - An attachment over 32 MiB, or one that the phone can no longer read, is left out. The Backup page counts such attachments and says so; they are never dropped silently.
  - A message whose text is over 500,000 characters is kept in the file but cannot be put back. The Backup page counts such messages. **(Proposed)**
- **BACKUP-3** The app backs up every week by itself (see `BACKUP-19`) and keeps the last two. **(Proposed)** A new backup is checked before the oldest is removed, and see `BACKUP-21`. "Back up now" runs one at any time. A phone with no message makes no backup and replaces none. **(Proposed)**
  - If the phone is busy, idle limits or battery saving may delay it.
  - If the app dies during a backup, the last good backup is untouched.
- **BACKUP-4** Backups go to `Documents/SabSorted`, which stays after uninstalling. If the phone does not allow that, the person picks a folder once. On an Android 11 emulator the reinstalled app found the old backups only after the person picked the folder. Real phones: to be proven in Phase 2. Android 8 and 9 need the storage permission ([shared storage](https://developer.android.com/training/data-storage)).
  - Until the storage permission is given on Android 8 and 9, backup waits and the page says why, without an alert.
- **BACKUP-5** The Backup page shows the last good backup and says it is on this phone only: if the phone is lost, so is the backup. "Save a copy elsewhere" opens the share menu.
- **BACKUP-6** Once a month the app reminds the person to save a copy elsewhere. It can be turned off. **(Proposed)**
- **BACKUP-7** If a backup is overdue, the app says since when and offers "Back up now".
- **BACKUP-8** If a backup fails, the page says why in plain words, confirms that the last backup is still safe, and offers "Try again".
  - **Not enough storage:** the page shows "Backup is paused. Your phone is low on storage.", how much is needed and free, and that deleting some files lets it go on. The next run tries again by itself. Too little memory for the passphrase is said in the same place, as its own reason.
  - When an automatic backup fails, one alert on the problems channel says so, and one more if there has been no good backup for two weeks. **(Proposed)**
- **BACKUP-9** If the backup folder was moved or deleted, or access was lost, it asks the person to choose a folder again ([folder access](https://developer.android.com/training/data-storage/shared/documents-files)).
- **BACKUP-10** A lost passphrase cannot be recovered; only the hint can help. The person can set a new one; older files still need the old one.
- **BACKUP-11** Weekly backups do not ask for the passphrase again on the same phone.
  - If the phone's saved key is lost, the app asks for the passphrase and backs up nothing until then. It never goes on without one in silence.
- **BACKUP-12** Without the SMS role, weekly backup and restore wait, and the page says why. **(Proposed)**
- **BACKUP-13** Restore looks for the newest backup. After a reinstall or on a new phone, the person allows the folder once or chooses the file. "Choose another file" is always offered.
  - Starting a restore from another file ends an unfinished one. Messages already added stay.
- **BACKUP-14** After the passphrase, if the file has one, and before anything is added, restore shows how many messages the file holds, how many are already on the phone and how many will be added. It warns that messages deleted since that backup will come back. Nothing on the phone is removed, and what you changed on this phone stays: for example, a message you took out of the recycle bin stays out. Messages the backup puts in the recycle bin get the full number of days again, counted from when the restore puts them there. **(Proposed)**
  - A message is skipped only if the same one is on the phone. A missing country code or a time without milliseconds does not count as a difference when only one message fits. In any other doubt the app adds the one from the backup, because a double is better than a loss.
  - If the newest file is damaged or cut off, the app says so and offers the older one. If the person asks for it, the complete messages of a damaged file can be added, without its choices and settings.
  - If a passphrase is needed, the hint in the file is shown.
  - If the passphrase does not open the file, the app says "Wrong passphrase, or the file is damaged". Nothing changes, and the person can try again or choose another file.
  - If the file was made by a newer version that this one cannot read, it says to update the app.
- **BACKUP-15** An interrupted restore carries on later. Running the same restore twice adds nothing. At the end it shows how many messages were added, how many were already on the phone, how many the phone refused and how many were passed over.
  - If the phone fills up, restore stops, says why, and carries on once there is space: by itself a few times, and after that when the app is next started.
- **BACKUP-16** Restore never sends a message and never raises alerts for old ones. Only a code less than a day old may ring once, if the app died while adding it. Settings and category order from a backup are applied only if the person ticks that. They may switch the weekly backup off, never on. App lock and the usage-data switch never change.
- **BACKUP-17** "Export a readable file" writes plain XML in a layout that widely used SMS backup tools can read. A warning first says that anyone with the file can read it.
  - If the export fails or is cut off, the app says so and does not show it as done.
- **BACKUP-18** "Import XML" adds messages from such a file, shows counts first, skips messages already on the phone, and can be interrupted like restore. Import never sends and never alerts, except that a code less than a day old may ring once if the app died while adding it. What it adds counts as already seen; waiting or unsent entries are stored as not sent and show "Not sure if sent".
  - If the file is broken or too large to be safe, the app says so and does not crash. Any messages already added stay, and the count is shown.
- **BACKUP-19** "Back up every week" is a switch, on by default. When off, "Back up now" still works.
- **BACKUP-20** After the first sorting is done, the inbox shows one card, once: the weekly backup is on, where it is kept, that anyone who gets the file can read it, and the way to a passphrase or to switch it off. Closing it is final. **(Proposed)**
- **BACKUP-21** If a new backup holds less than half as many messages as the one before, the app removes no old backup and asks, on the Backup page and in one alert: keep the old backups, or go on as usual. Until the person answers, the old backups are kept, and new ones replace only each other, so there are never more than four.

## LOCK: app lock

- **LOCK-1** App lock is off by default. When on, it asks for fingerprint or face, with the phone's PIN, pattern or password as fallback ([Android's limits on older versions](https://developer.android.com/identity/sign-in/biometric-auth)).
  - If the phone has no screen lock, app lock cannot be turned on and the app says why.
  - If no fingerprint is set up or it fails, the phone's PIN works.
  - If the screen lock is later removed, app lock turns off. The app opens as usual and says nothing about it. So too when the file with the app lock setting was damaged: app lock is then on, as it may have been, but not on a phone without a screen lock.
- **LOCK-2** It locks again after a chosen time away: at once, 1 minute (default) or 5 minutes. **(Proposed)**
- **LOCK-3** With app lock on, the recent apps view shows no message content. To be proven in Phase 2 on older Android.
- **LOCK-4** With app lock on, alerts hide the text and the code, and "Reply" opens the app, which asks to unlock first. If "Copy button in alerts" (`OTP-11`) is on, "Copy" is still offered and always asks to unlock first, whatever `OTP-8` says. **(Proposed)**
  - The exception is the last-copy alert of `RECV-6`.
  - If the app cannot read its alert settings, alerts behave as if app lock were on.
- **LOCK-5** Export, saving a copy of a backup, and links or shares from other apps all ask to unlock first.
- **LOCK-6** The lock page says that it does not lock other SMS apps, which can still read the same messages.
- **LOCK-7** "Block screenshots" and "Hide amounts until tapped" are separate settings, both off by default. **(Proposed)**

## PRIV: privacy page and usage data

- **PRIV-1** The first-run privacy page says: "SabSorted sorts your messages on this phone. We never upload them to our servers." Nothing is collected before "Continue" is tapped there.
- **PRIV-2** In the Google Play version (`play`), one switch covers crash reports and basic usage data. It starts on, sits above "Continue", and can be turned off there or later. Turning it off stops both and deletes unsent crash reports.
- **PRIV-3** The privacy page of the Google Play version lists what is shared (what went wrong, phone model, Android version, app opens and time, installs, updates, removal, rough location from the internet connection), that Google Firebase handles it, and what is never collected: messages, codes, amounts, names, contacts and phone numbers.
- **PRIV-4** The version without Google services (`foss`) has no crash reporting or usage data. Its page says so and has no switch.
- **PRIV-5** Settings under Privacy shows the same facts, plus the permissions the app holds and why, and a link to the source code.
- **PRIV-6** The page says where messages can still go: they are sent when the person sends, shares or copies a backup, and Android's own backup, if it is on, includes SMS and MMS messages ([Android backup](https://support.google.com/android/answer/2819582)). SabSorted's own data is kept out of Android's backup and device transfer ([auto backup](https://developer.android.com/identity/data/autobackup)).

## SET: settings, language, help and feedback

- **SET-1** Settings shows whether SabSorted is the SMS app, then groups: Inbox (OTPs, categories, swipe actions), Look and language, Alerts and sending, Privacy and safety, Backup, About.
- **SET-2** Theme is light, dark or same as phone (default). Colour is Blue (default), Mint, Iris, Rose or Amber.
- **SET-3** Language is English, Hindi or same as phone (default). "SabSorted" stays in English. **(Proposed)**
- **SET-4** Time shows in the phone's 12 or 24 hour style, unless the person chose one.
- **SET-5** Every screen works in light and dark, in both languages, with large text and a screen reader. Nothing is shown by colour alone, and motion stops when the phone's animations are off.
- **SET-6** "Country for each SIM" tells the app how to read numbers without a country code. It defaults to the SIM's own country, or India if unknown. **(Proposed)**
- **SET-7** "Help and feedback" lets the person write feedback and send it with an app of their choice. It never attaches messages, numbers or codes. It may add the app and Android version, shown before sending.
  - If no app can send it, the text stays and a public link for feedback is shown.
- **SET-8** "About" shows the version, what is new, licences, a link to the source code and a link to the page of released versions, and offers "Share" and "Rate". The app does not check for updates itself.
  - "Rate" opens the app's store page, and is not shown if there is none.
- **SET-9** Amounts show with the rupee sign and Indian grouping, such as ₹1,00,000. There is no setting for this. **(Proposed)**

## PERF: limits

These are targets, to be confirmed in Phase 2, mainly on a phone with 4 GB of memory.

| Id | Measure | Target |
|---|---|---|
| **PERF-1** | New SMS handed over by Android to alert posted | half of them under 0.5 seconds, 95 out of 100 under 2 seconds. Judged on at least 100 deliveries, with the app already running and not running measured apart |
| **PERF-2** | App start from closed | under 1 second |
| **PERF-3** | Memory with the app open | under 150 MB |
| **PERF-4** | Memory while handling an SMS in the background | under 60 MB |
| **PERF-5** | Image memory in the background | under 5 MB |
| **PERF-6** | Time the app is awake in the background | under 1 minute a day |
| **PERF-7** | Scrolling 50,000 messages | at least 99% of frames on time |
| **PERF-8** | Download size | under 15 MB |
| **PERF-9** | First import of 10,000 messages | a usable first page less than 1 minute after the privacy page is accepted |

- **PERF-10** The app never polls and keeps no permanent service. It wakes for a new message, a user action, a result from Android, the weekly backup job and its separate overdue check, the 10-minute check on a message being sent, a retry of a picture download, of its acknowledgement or of a held message, one more try of a backup that a process left, a restore that waits for storage, and the second reading 3 hours later (`ROLE-6`). Emptying the recycle bin, deleting old codes and the monthly reminder run with the weekly job or when the app opens, so they can be later than the stated time.

## Proposed, not settled

| Id | Proposed |
|---|---|
| `FIRST-2` | Start in the phone's language, else English |
| `FIRST-14` | Offer restore right after the SMS app step |
| `ROLE-3` | One notification when the role is lost |
| `ROLE-5` | Who saved a message is trusted only where the phone says it reliably |
| `RECV-5` | Low storage warning; an alert when Android refused a message because storage is full |
| `RECV-8` | What another app saved stays silent only where the phone reliably says who saved it |
| `RECV-12` | Flash and replace messages saved as ordinary messages |
| `RECV-14` | The network's time is dropped once a later message shows the clock is right; what counts as recent |
| `RECV-6` | A reserve of space for messages the phone cannot save |
| `ALERT-4` | The channel is picked by a quick check, before sorting |
| `ALERT-9` | Content hidden on the lock screen |
| `OTP-3` | Alert offers Copy for two codes at most |
| `OTP-5` | No stated time: Copy in the list for 24 hours, then "Code" |
| `OTP-7` | Old codes deleted after 24 hours; unread and starred kept |
| `OTP-8` | Copy while locked off |
| `OTP-10` | A clear code word protects a message even when no code can be read |
| `INBOX-6` | Pinned in every tab where the chat shows, no limit |
| `INBOX-8` | Swipe defaults and choices |
| `CHAT-5` | Quick replies only fill the box |
| `SEND-10` | SIM rule for new and existing chats, and its setting |
| `SEND-14` | Shared text added after an existing draft |
| `SEND-15` | Two SIMs and the call's SIM unknown: nothing sent, the person chooses |
| `SEND-19` | Sound on sending off |
| `MMS-2` | Pictures shrunk to the network's limit |
| `MMS-5` | Group picture messages by default |
| `MMS-6` | Auto-download on, off while roaming |
| `MMS-9` | A message gone from the server is said to be gone |
| `MMS-11` | The download is acknowledged until the holding time ends |
| `MMS-14` | Missed picture message alerts follow `RECV-8` |
| `SORT-7` | A correction moves one message unless ticked |
| `SORT-8` | Default category order |
| `SENDER-11` | Block, trust, mute, corrections and spam rules cover one sender code with one ending |
| `SPAM-3` | Spam kept until deleted |
| `SPAM-7` | No spam reporting. Indian rules limit call-management apps that offer it without passing reports to operators ([TRAI regulations](https://trai.gov.in/sites/default/files/2026-11/CR_10112026.pdf), regulation 34A); whether a local Spam list is affected needs a legal reading |
| `BIN-1` | A new message brings an archived chat back, decided by arrival |
| `BIN-2` | Starred lists messages only |
| `BIN-5` | When automatic emptying waits; days not counted from a clock that was behind |
| `BIN-7` | Clean-up groups, ages and what is never included |
| `SEARCH-2` | Devanagari and ordinary digits match |
| `SEARCH-6` | Search covers archive, spam and blocked, not the bin |
| `BACKUP-1` | A passphrase has at least 8 characters |
| `BACKUP-2` | Attachments over 32 MiB left out, and said so |
| `BACKUP-3` | Weekly, keep two |
| `BACKUP-6` | Monthly reminder to save a copy |
| `BACKUP-8` | Alert on a failed automatic backup, and again after two weeks without one |
| `BACKUP-12` | Backup and restore wait without the SMS role |
| `BACKUP-14` | Restored bin entries start their days again |
| `BACKUP-20` | One card after first sorting says that backup is on |
| `LOCK-2` | Lock after 1 minute away |
| `LOCK-4` | Locked alerts show no text; reply opens the app; Copy asks to unlock |
| `LOCK-7` | Block screenshots and hide amounts, both off |
| `SET-3` | Language choices and default |
| `SET-6` | Country from the SIM, else India |
| `SET-9` | Rupee sign and Indian grouping, no setting |
