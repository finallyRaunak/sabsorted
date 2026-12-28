# Handoff: from mockups to Compose

Open `mockups/components.html` in a browser. It shows every component in light and dark. The other files in `mockups/` show whole screens and can be tapped. Values come from `tokens/tokens.css`.

## Theme

| Token | Compose |
|---|---|
| `--color-*` | `ColorScheme` role with the same name (`--color-primary-container` → `primaryContainer`, `--color-surface-highest` → `surfaceContainerHighest`). `--color-surface-low`, `-lowest`, `-high` follow the same pattern. Every colour choice has the primary, secondary, tertiary and error sets. Use `surface` for `background` and `primary` for `surfaceTint`. |
| `--tag-*`, `--on-tag-*`, `--sender-*` | An extra colours class through a `CompositionLocal`. The same in all five colour choices. |
| `--text-*`, `--weight-*`, `--line-*` | `Typography`, in `sp`. See the table below. IBM Plex Sans Devanagari covers Latin and Devanagari. |
| `--space-*`, `--size-*` | `dp` constants |
| `--shape-*` | `Shapes`: small 8, medium 14, large 18, extra large 24, and `CircleShape` for full |
| `--motion-*`, `--ease` | `tween` with a `CubicBezierEasing`. Zero when the phone's animations are off. |

- Five colour choices: Blue (default), Mint, Iris, Rose, Amber. Wallpaper-based dynamic colour is not used.
- `--font-scale` only imitates the phone's text size setting. In Compose, `sp` does this. Bottom bar labels stop growing at 1.15 so they always fit.

### Type

Each size token is one Material 3 type style. Line height is the size times `--line-tight` (1.3) or `--line-body` (1.5), rounded to a whole `sp`.

| Token | Material 3 style | Size | Weight | Line height | Used for |
|---|---|---|---|---|---|
| `--text-display` | `displayMedium` | 44 sp | 600 | 57 sp (tight) | the big count while sorting |
| `--text-headline` | `headlineMedium` | 28 sp | 600 | 36 sp (tight) | page titles |
| `--text-code` | `headlineSmall` | 22 sp | 600 | 33 sp (body) | a code to copy |
| `--text-title` | `titleLarge` | 20 sp | 600 | 26 sp (tight) | sheet, dialog and empty state titles, avatar initials |
| `--text-name` | `titleMedium` | 16 sp | 500 | 24 sp (body) | sender names, settings rows |
| `--text-body` | `bodyMedium` | 14 sp | 400 | 21 sp (body) | previews, notes, explanations |
| `--text-label` | `bodySmall` | 13 sp | 400 | 20 sp (body) | times, tags, help under a field |
| `--text-nav` | `labelMedium` | 12 sp | 400 | 18 sp (body) | bottom bar labels, message status |

Material components pick some styles by themselves, so set these two as well. They reuse a size above.

| Material 3 style | Same size as | Weight | Line height | Used by |
|---|---|---|---|---|
| `bodyLarge` | `--text-name` | 400 | 24 sp | message text, text fields |
| `labelLarge` | `--text-body` | 600 | 21 sp | buttons, chips (500) |

- 600 for an unread sender, reminder titles and banner titles. 500 for tags. 600 for the open tab in the bottom bar.
- A name on two lines, such as a settings row, uses the tight line height.
- `AlertDialog` titles use `headlineSmall` by default. Pass `titleLarge` instead.
- Set the font on every other style too, so nothing falls back to the phone's font.

## Components

| Component | States | Material 3 base |
|---|---|---|
| Top bar | main tab, page with back, chat, selecting | `TopAppBar`, `LargeTopAppBar` |
| Bottom bar | each tab open, More lit for a page that lives in More | `NavigationBar`, `NavigationBarItem` |
| Selection bar | shown in place of the bottom bar | `BottomAppBar` |
| Floating buttons | search with write, search only, go to top, and from version 1.1 search with add reminder | `FloatingActionButton` in a `Column`, `AnimatedVisibility` |
| Message row | unread, read, pinned, muted, selected, loading | custom row on `ListItem` metrics, `combinedClickable` |
| Avatar | person, business initial, business logo, plain number with a warning | custom `Box` |
| Tag | debit, credit, refund, due, delivery, code, offer, government, SIM, warning, neutral | custom, not clickable |
| Copy a code | ready, copied, expired (becomes a tag) | `FilledTonalButton` with custom colours |
| Reminder (version 1.1) | on top of the inbox, in the list | `Card`, `ListItem` |
| Message bubble | in, out, code, picture, link warning, sending, sent, delivered, failed, not sure if sent | custom `Surface` |
| Message box | empty, text with SMS count, picture, SIM missing, cannot reply | `BasicTextField` in a `Surface`, `IconButton` |
| Button | filled, with icon, text, icon only, off | `Button`, `TextButton`, `IconButton` |
| Text field | empty, filled, error, passphrase hidden and shown | `OutlinedTextField`, `SearchBar` input field |
| Filter chip | on, off | `FilterChip` |
| Quick reply | one state | `SuggestionChip` |
| Switch, checkbox, radio | on, off, not available | `Switch`, `Checkbox`, `RadioButton`. The whole row is the touch target. |
| Settings row and header | with note, without note, not available, status | `ListItem` in a grouped `Surface` |
| Category row | shown, hidden | `ListItem` with a drag handle and a `Switch` |
| Bottom sheet | More, SIM choice, why here, sender check | `ModalBottomSheet` |
| Dialog | one state | `AlertDialog` |
| Menu | one state | `DropdownMenu` |
| Undo message | one state | `Snackbar` in a `SnackbarHost` |
| Banner | information, neutral, warning, danger, with actions | `Card` |
| Sender code | three parts | custom `Row` |
| Progress with counts | sorting, done, paused | `LinearProgressIndicator`, `ListItem` |
| Empty state | one for each tab | custom `Column` |
| Page dots, date label, search match | | custom, `SpanStyle` for the match |

The default SMS app prompt is Android's own dialog. Its look is decided by the phone. The keyboard is only a picture.

## Behaviour

**Version 1 and Reminders.** Version 1 has no reminders of any kind. Drawings marked "Version 1.1" are for later.

| | Version 1 | Version 1.1 |
|---|---|---|
| Bottom bar | All, People, Money, Orders, More | All, People, Money, Reminders, More |
| More | Offers, OTPs, Starred, Archive, Spam, Blocked, Recycle bin, Settings | the same, with Orders first |
| Top of the inbox | messages | the next reminder, when it is within a day |
| Settings | no Reminders row | Reminders row after OTPs, and "Next reminder on top" in Appearance |

**First run.** Welcome 1, 2 and 3, then privacy, then the default SMS app, then sorting. Skip goes to privacy, never past it.

**Privacy page.** Nothing is collected before Continue is tapped here. The switch starts on, so what it shares comes first on the page, and the switch stays above Continue without scrolling. One switch covers usage data and crash reports. Turning it off, here or later in Settings under Privacy, stops both and deletes crash reports that were not sent yet. The build without Google services shows the same page with no switch.

**Categories.** The settings page offers order and visibility only. All is always first and can't be hidden. Hiding a category hides its tab, never its messages. Dragging also needs "Move up" and "Move down" as accessibility actions.

**Scrolling.** The bottom bar never hides. While a list moves, search and write give way to one go-to-top button. It stays 1.8 seconds after the list stops, so it can be tapped. Tapping the open tab again also goes to the top.

**Floating action by tab.** Write in All and People, search alone everywhere else. From version 1.1, add a reminder in Reminders.

**Sending.** Send is off while there is nothing to send. The chosen SIM is always visible. If it is taken out, the draft stays and the person chooses again. When the network gives no answer, the message says "Not sure if sent" and is never resent automatically.

**Moving a message.** "Why is this here?" moves only that message unless "Also move future messages" is ticked. The tick starts off.

**Codes.** A code shows Copy until it expires. After that it is a grey "Expired at" tag.

### Dates in tags

Words like "today" go stale, so a tag is worked out when it is shown and never stored as text. Store the expected date, and the time only if the message gave one. "Today" in a message means the day it was **received**, in the phone's time zone.

| Situation | Tag | Look |
|---|---|---|
| Expected today, time given | Today by 7 pm | blue |
| Expected today, no time given | Arriving today | blue |
| Expected on a later day | Arriving 29 Dec | blue |
| The time has passed, still the same day | Expected today | grey |
| The day after, no news | Expected yesterday | grey |
| Later, no news | Expected 26 Dec | grey |
| The message itself says delivered. From version 1.1, also when a later one says so for the same order | Delivered | green |
| No date in the message | Out for delivery on the day it came, then no tag | blue |

- Never say "Delivered" or "Late" from the date alone. The parcel may have come, or may still be on its way.
- Never make up a time. If the message gave none, show none.
- From version 1.1, a new date in a later message for the same order replaces the old one. In version 1 a tag reads its own message only.
- From version 1.1, once the day is over the delivery leaves the reminder on top of the inbox and the Reminders list. The message and its grey tag stay.
- Refresh at midnight and when the app opens. No background polling.
- Bills follow the same idea: after the due date, "Was due 2 Jan". Never "Unpaid" or "Overdue", because the bill may have been paid elsewhere.

## Accessibility

- Touch targets are at least 48 dp. Every tag has an icon and words.
- Unread, copied and progress finished are announced.
- A sheet keeps focus inside, closes with Back, and returns focus to what opened it.
- Check each screen in Hindi with large text. It is the tightest case.

## Icon

| File | Use |
|---|---|
| `icon/icon.svg` | full icon |
| `icon/adaptive-foreground.svg`, `icon/adaptive-background.svg` | adaptive icon layers, 108 × 108, artwork inside the safe zone |
| `icon/monochrome.svg` | themed icon layer |

## Not settled

- The Categories page is drawn so that the first three categories sit in the bottom bar and the rest in More. To be confirmed.
- Hindi wording needs a check by a native reader.
