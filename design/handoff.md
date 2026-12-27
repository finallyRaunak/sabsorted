# Handoff: from mockups to Compose

Open `mockups/components.html` in a browser. It shows every component in light and dark. The other files in `mockups/` show whole screens and can be tapped. Values come from `tokens/tokens.css`.

## Theme

| Token | Compose |
|---|---|
| `--color-*` | `ColorScheme` role with the same name (`--color-primary-container` → `primaryContainer`, `--color-surface-highest` → `surfaceContainerHighest`). `--color-surface-low`, `-lowest`, `-high` follow the same pattern. |
| `--tag-*`, `--on-tag-*`, `--sender-*` | An extra colours class through a `CompositionLocal`. The same in all five colour choices. |
| `--text-*`, `--weight-*`, `--line-*` | `Typography`, in `sp`. IBM Plex Sans Devanagari covers Latin and Devanagari. |
| `--space-*`, `--size-*` | `dp` constants |
| `--shape-*` | `Shapes`: small 8, medium 14, large 18, extra large 24, and `CircleShape` for full |
| `--motion-*`, `--ease` | `tween` with a `CubicBezierEasing`. Zero when the phone's animations are off. |

- Five colour choices: Blue (default), Mint, Iris, Rose, Amber. Wallpaper-based dynamic colour is not used.
- `--font-scale` only imitates the phone's text size setting. In Compose, `sp` does this. Bottom bar labels stop growing at 1.15 so they always fit.

## Components

| Component | States | Material 3 base |
|---|---|---|
| Top bar | main tab, page with back, chat, selecting | `TopAppBar`, `LargeTopAppBar` |
| Bottom bar | each tab open, More lit for Orders, Offers and OTPs | `NavigationBar`, `NavigationBarItem` |
| Selection bar | shown in place of the bottom bar | `BottomAppBar` |
| Floating buttons | search with write, search with add reminder, search only, go to top | `FloatingActionButton` in a `Column`, `AnimatedVisibility` |
| Message row | unread, read, pinned, muted, selected, loading | custom row on `ListItem` metrics, `combinedClickable` |
| Avatar | person, business initial, business logo, plain number with a warning | custom `Box` |
| Tag | debit, credit, refund, due, delivery, code, offer, government, SIM, warning, neutral | custom, not clickable |
| Copy a code | ready, copied, expired (becomes a tag) | `FilledTonalButton` with custom colours |
| Reminder | on top of the inbox, in the list | `Card`, `ListItem` |
| Message bubble | in, out, code, picture, link warning, sending, sent, delivered, failed, not sure if sent | custom `Surface` |
| Message box | empty, text with SMS count, picture, SIM missing, cannot reply | `BasicTextField` in a `Surface`, `IconButton` |
| Button | filled, with icon, text, icon only, off | `Button`, `TextButton`, `IconButton` |
| Text field | empty, filled, error, passphrase hidden and shown | `OutlinedTextField`, `SearchBar` input field |
| Filter chip | on, off | `FilterChip` |
| Quick reply | one state | `SuggestionChip` |
| Switch, checkbox, radio | on, off, not available | `Switch`, `Checkbox`, `RadioButton`. The whole row is the touch target. |
| Settings row and header | with note, without note, not available, status | `ListItem` in a grouped `Surface` |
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

**Scrolling.** The bottom bar never hides. While a list moves, search and write give way to one go-to-top button. It stays 1.8 seconds after the list stops, so it can be tapped. Tapping the open tab again also goes to the top.

**Floating action by tab.** Write in All and People, add a reminder in Reminders, search alone everywhere else.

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
| A delivered message arrived for the same order | Delivered | green |
| No date in the message | Out for delivery on the day it came, then no tag | blue |

- Never say "Delivered" or "Late" from the date alone. The parcel may have come, or may still be on its way.
- Never make up a time. If the message gave none, show none.
- A new date in a later message for the same order replaces the old one.
- Once the day is over, the delivery leaves the reminder on top of the inbox and the Reminders list. The message and its grey tag stay.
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

- Trip and bill reminders are planned for v1.1. Until they ship, leave out the Reminders tab and the card on top of the inbox.
- The first-run privacy page is not designed yet.
- The welcome page shows three page dots, but only one welcome page is designed.
- Hindi wording needs a check by a native reader.
