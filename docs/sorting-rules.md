# Sorting rules

Status: draft. Fixed only after the device tests of Phase 2.

This is how SabSorted decides what a received message is, where it is shown and what it says about it. Everything happens on the phone. The pure Kotlin `:parser` module applies these rules. Word lists too long to repeat here are in its source files, which are linked.

Related pages: [requirements](requirements-v1.md) (what you see and can do), [data model](data-model.md) (how results and your decisions are stored), [design handoff](../design/handoff.md) (how it looks and behaves).

Rules have ids (`RULE-1`). Ids are never reused or renumbered. "(Proposed)" marks a choice that is not settled; all of them are listed at the end. All messages on this page are made up.

## 1. Input and result

**RULE-1. Input.** The sorter is given:

| Field | Note |
|---|---|
| Sender | the originating address exactly as Android gives it; may be empty |
| Body | all parts joined, unchanged; for MMS, its text |
| Received time and phone time zone | used to read "today" and dates without a year |
| Saved contact | yes, no, or not known (no contacts permission, or not read yet). "Yes" needs an equal sender key ([data model](data-model.md#sender-and-chat-keys-data-41)) |
| Person has written to this sender | yes, no, or not known |
| Person's decisions | blocked and trusted lists, spam marks, "Not spam" marks, spam rules, corrections |

Only received messages are sorted. A message you send has category `PEOPLE` and no reason (Proposed).

**RULE-2. Result.**

| Field | Values |
|---|---|
| Category | exactly one of `PEOPLE`, `MONEY`, `ORDERS`, `OFFERS`, `OTP`, `GENERAL` |
| Reason | one reason code (section 4) |
| Placement suggestion | `INBOX`, `SPAM` or `BLOCKED`. `ARCHIVE` and `BIN` come only from your actions |
| Tags | any of `DEBIT`, `CREDIT`, `REFUND`, `DUE`, `DELIVERY`, `TRAVEL`, `CODE`, `OFFER`, `GOVERNMENT` |
| Codes | a list, maybe empty: each with its digits or characters, expiry time, and whether that time was stated or assumed |
| Money | amount, direction, payee, account or card digits, balance, available limit |
| Dates | transaction date (and whether it came from the text or the arrival time), due date, expected delivery date and time, delivered yes or no |
| Sender | sender kind, message type, sender check result, brand |
| Warnings | any of `SUSPICIOUS_LINK`, `SENDER_MISMATCH`, `POSSIBLE_SCAM` ("Possible scam") |
| Possible scam | with that warning, what matched: the pattern kind (scam or bulk) and what was found (RULE-40) |
| Rule version | section 12 |

**RULE-3. Missing is not zero.** A value the message does not state is "Not found"; a payee that cannot be read is "Unknown". Zero is stored only when the message says zero. A missing value is never shown as `0`, an empty box or a piece of text.

**RULE-4. Category and placement are separate results.** A message in Spam or Blocked still has its category, and returns to it when it comes back.

## 2. Reading the text

**RULE-5. Working copy.** Rules read a copy of the body; the stored message is never changed. In the copy: Unicode is normalised (NFC); capitals are lower-cased; digits of any script, such as `०`–`९`, become `0`–`9`; the nukta is ignored (`फ़` equals `फ`), though quoted words and payees keep it; chandrabindu `ँ` becomes anusvara `ं` (`कमाएँ` equals `कमाएं`); curly apostrophes become straight; zero-width, control and text-direction characters are removed; line breaks are remembered as sentence ends; runs of spaces become one space. Word lists are prepared the same way. Codes made of letters and digits are matched on the original text, where capitals are still there.

**RULE-6. Words.** A word is a run of letters, combining marks and digits. These stay inside one word: the `/` in `a/c`, a comma or point between digits (`5,000.00`), an apostrophe between letters (`ward's`) and a `%` after a number. A masked number (`XX4821`) is one word. A code word written with a point after each letter is one word, read without its points: `O.T.P.`, `O. T. P`, `ओ.टी.पी.`, `ओ. टी. पी.`, also with the Hindi sign `॰` for the point (`ओ॰टी॰पी॰`), and `P.I.N.` and `D.A.C.` alike, warnings included. Hyphens split words. An amount with its currency marker counts as one word. Listed words match whole words only (`due` does not match `overdue`; list both where both are meant). A listed phrase never crosses a sentence end, and a hyphen in it counts as a space. "Within N words" means at most N words between, on either side.

**RULE-59. Sentences.** A sentence ends at a line break, or at `.`, `!`, `?` or `।` followed by a space or the end of the text. The point after `rs`, `re`, `no`, `dr`, `mr`, `mrs`, `ms`, `st`, `ref`, `avl`, `bal`, `acct`, `txn`, `रु` or `रू` does not end a sentence, nor does the point in `500rs.` or `500 रु.`. The last point of `O.T.P.` (RULE-6) ends one only before a capitalised word such as `Call`, not `Is` or `Hai`.

**RULE-62. Verb and noun forms.** Hindi and Hinglish entries use these short forms. Spellings are compared after RULE-5.

| Written | Means |
|---|---|
| `stem~` | the stem alone or with an ending: `ा`, `ी`, `े`, `ें`, `ो`, `ों`, `ेगा`, `ेगी`, `ेंगे`, `ेंगी`, `ना`, `ने`, `या`, `यी`, `ये`, `एं`, `ओ`, `इए`, `िए`, `िये`, `एगा`, `एगी`, `एंगे`, `एंगी`; in Latin letters `a`, `i`, `e`, `ein`, `en`, `o`, `ega`, `egi`, `enge`, `engi`, `iye`, `na`, `ne`, `ya`, `yi`, `ye`, `yein`, `yega`, `yegi`, `yenge` |
| `stem{past}` | `ा`, `ी`, `े` or `a`, `i`, `e` only |
| `{hua}` | `हुआ`, `हुई`, `हुए`, `hua`, `hui`, `hue` |
| `{gaya}` | `गया`, `गई`, `गए`, `गये`, `gaya`, `gayi`, `gaye` |
| `{hoga}` | `होगा`, `होगी`, `होंगे`, `होंगी`, `hoga`, `hogi`, `honge` |
| `{jayega}` | `जाएगा`, `जाएगी`, `जाएंगे`, `जाएंगी`, `jayega`, `jayegi`, `jayenge` |
| `{wala}` | `होने वाला`, `होने वाली`, `होने वाले`, `hone wala`, `hone wali`, `hone wale` |
| `{karein}` | `करें`, `करे`, `करो`, `कीजिए`, `करिए`, `करना`, `karein`, `karen`, `kare`, `karo`, `kijiye`, `kariye`, `karna` |
| `{dein}` | `दें`, `दीजिए`, `दीजिये`, `दो`, `dein`, `den`, `dijiye`, `do` |

**RULE-7. English, Hindi and Hinglish** lists are always all applied, to every message. The language or script of a message is never itself a signal.

**RULE-8. Amounts.** An amount is a number with a currency marker before or after it, or followed by `/-`. Markers are `₹`, `rs`, `inr`, `रु`, `रू` and the spelled forms of rupee (`rupees`, `rupaye`, `rupiya`, `रुपये`, `रुपया` and the like: [NumberToken.kt](../parser/src/main/kotlin/com/itoolverse/sabsorted/parser/text/NumberToken.kt)). `rupay` counts only after a number, in a sentence about money, and not beside card words, because RuPay is a card network. Indian grouping (`1,24,500.75`), international grouping and no grouping are read, one of them throughout a number; wrong or mixed grouping (`1,234,56,789`) gives no amount. Amounts are kept in paise.

- `lakh`, `lakhs`, `lac`, `lacs`, `लाख` multiply by 100,000; `crore`, `crores`, `करोड़` by 10,000,000.
- `Cr` or `Dr` directly after an amount means credit or debit, not crore; anywhere else `Dr` is not a money word. A number under 100 directly before `Cr`, such as `₹2 Cr`, may mean crore and gives no amount.
- `Rs .50` gives no amount. `₹.500` reads as 500.
- With no marker, a number is still an amount directly after `debited by`, `debited with`, `credited by` or `credited with` (unless it is a date), and a number with two decimals directly after `dr`, `cr`, `wdl`, `pos`, `bal`, `lmt`, `dues`, `limit` or `balance` (under 100 only in a sentence that names an account; not before a unit such as `MB` or a `%`).
- A marker between two numbers goes to the one written against it (`500rs 2 din`, `Rs500`). Otherwise it goes to the one that can be money: not a masked, account or order number, a date, a time, a count such as `2 din`, a phone number, or a likely code. If both can be, the one with a comma or decimals; else `rs`, `inr`, `₹` and `रु` take the number after, spelled forms the number before.

**RULE-9. Links and numbers.**

- A link is text with `http://` or `https://`, or a domain name, with or without `www.` and a path. A domain name is two or more dot-joined labels whose last label is in our bundled copy of the [list of domain endings](https://data.iana.org/TLD/tlds-alpha-by-domain.txt), or is `example` (used by the made-up messages).
- Because people leave out the space after a full stop, a name without `www.` or a path is not a link when its ending is capitalised (`due.Rs`), the label before the ending is all digits (`482915.do`) or has digits and only capitals (`A7B92K.do`), or the ending is `no` or `id` (`Ref.no`). A word glued on after a domain is dropped (`nila-bank.example.Do` is `nila-bank.example`). A link ends where Latin letters meet Indian script. An email address is not a link.
- A call-back number is a run of 10 or more digits (spaces, hyphens and `+` allowed), or a number of 8 or more digits starting `1800` or `1860`. Two short groups with a space between, such as two codes, are not joined into one number unless it starts with `+`, `0`, `91` or a toll-free start, or a word such as `call` stands just before it. Dates are not part of a number.

Limit: a bare address that ends in `no` or `id`, or an IP address without `http://`, is not seen as a link.

## 3. Senders

**RULE-10. Sender kinds.** After trimming spaces:

| Kind | Rule |
|---|---|
| `UNKNOWN` | empty, hidden, or only invisible characters |
| `BUSINESS_HEADER` | two letters, hyphen, a code of 3 to 11 letters (`A` to `Z`) or digits, then optionally a hyphen and `P`, `S`, `T` or `G` |
| `SHORT_CODE` | digits only, 8 or fewer (Proposed) |
| `PHONE_NUMBER` | digits only, 9 or more |
| `UNRECOGNISED_HEADER` | anything else |

For a number, one `+` before the first digit, spaces, invisible characters and the separators `- . ( ) [ ] /` (and their other forms) are ignored, and digits of any script are read. In a business header only `0` to `9` are digits.

Parsing ignores letter case. The two letters name the operator and area; they are not checked against a list and say nothing about who sent the message. The code may be all digits.

**RULE-11. Endings.** The ending gives the message type. The format and endings are defined by the [TRAI regulation](https://trai.gov.in/sites/default/files/2026-11/CR_10112026.pdf) (Schedule I) and its [2025 amendment](https://trai.gov.in/sites/default/files/2025-02/Regulation_12022025.pdf); the two-letter prefix by TRAI's [prefix tables](https://www.trai.gov.in/sites/default/files/2024-09/Detail_Header_Prefixes_16062020.pdf).

| Ending | Type | It tells us | It does not tell us |
|---|---|---|---|
| `-P` | `PROMOTIONAL` | registered as promotional | that nothing in it matters; a real code is still a code |
| `-S` | `SERVICE` | registered as a service message | that it is safe, or not an offer. Operator guides say consented offers can be sent this way |
| `-T` | `TRANSACTIONAL` | registered as transactional | that it is a bank, a code, or safe |
| `-G` | `GOVERNMENT` | sent through a government registration | that links in it are safe |
| none | `NONE` | nothing | older messages have none |

Codes and bank alerts arrive with both `-S` and `-T`, so both are found from the text, under any ending. Operator guides say that all-digit codes are used for some promotional and government senders, so digits alone prove nothing.

**RULE-12. Foreign and old senders.** The regulation says [international messages with a letter sender must not be delivered](https://trai.gov.in/sites/default/files/2026-11/CR_10112026.pdf) (regulation 37), so foreign senders are expected as foreign numbers. Old messages may have no ending, or no prefix (`UNRECOGNISED_HEADER`). All are sorted by their text; none is an error. The exact sender text a phone receives is to be proven in Phase 2.

**RULE-13. Sender check result.** It checks the shape of the name, not who sent it.

| Result | Shown | When |
|---|---|---|
| `RECOGNISED` | "Recognised sender format" | `BUSINESS_HEADER` |
| `UNKNOWN_FORMAT` | "Unknown sender format" | `UNRECOGNISED_HEADER`, `SHORT_CODE`, `UNKNOWN` |
| `MISMATCH` | says it is a bank or business but came from an ordinary number | `PHONE_NUMBER` with the `SENDER_MISMATCH` warning (RULE-41) |

Any other `PHONE_NUMBER` has no sender check result.

**RULE-14. Brand match.** A brand name or logo is shown only when the whole sender is a `BUSINESS_HEADER` and its code equals a code in our bundled list exactly, letter case included (Proposed). The prefix and ending do not choose the brand. A `PHONE_NUMBER`, `SHORT_CODE`, `UNRECOGNISED_HEADER` or `UNKNOWN` sender never gets a brand, whatever the text says. No look-alike matching. Without a match: initials. A logo is shipped only with a recorded source and terms.

The bundled list holds a code, brand name, source and default category (Money, Orders or none) per entry. A government sender (`-G`) gets no category from the list. Entries are recorded one by one with a source: the company's own page, the regulator's public list of headers of June 2020, or `received`. From that list only codes of listed brands are taken; a code is left out when the name on it is not the brand's or one of its own services', or its registered owner differs. The list is not bundled whole (Proposed). A code from 2020 may have changed hands since. The list does not cover every business.

## 4. Order of decisions

**RULE-15.** Steps 1 to 5 decide the placement; if none matches, it is `INBOX`. Steps 8 to 24 decide the category. In each group the first match wins, and both groups always run.

The stored reason is the placement step's when steps 1 to 5 matched, otherwise the category step's. Steps 3 and 4 count as matched only when they actually held a message back from Spam. The quoted sentence is shown in "Why is this here?"; `{…}` is filled from the message.

1. `USER_BLOCKED_SENDER`: the sender is on the `BLOCKED` list. Placement `BLOCKED`. "You blocked {sender}."
2. `USER_MARKED_SPAM`: you marked this message as spam and it has no code (RULE-63). `SPAM`. "Mark as spam" never moves a message that has a code; it stays in the inbox. A later "Not spam" cancels the mark. "You marked this as spam."
3. `USER_NOT_SPAM`: you chose "Not spam" for this message, later than any spam mark or spam rule that matches it, and step 2 or 5 would have matched if you had not said so. `INBOX`. "You said this is not spam."
4. `USER_TRUSTED_SENDER`: the sender is on the `TRUSTED` list, and step 5 would have matched if you did not trust it. `INBOX`. "You trust {sender}."
5. `USER_SPAM_RULE`: one of your spam rules matches (section 9). A rule never matches a message with a code (RULE-63). `SPAM`. "It matches your spam rule “{rule}”." A sender rule has no words to quote.
Numbers 6 and 7 are not used: no pattern places a message (RULE-40).

8. `USER_MOVED_MESSAGE`: you moved this message. That category. "You moved this message here."
9. `USER_MOVED_SENDER`: you chose "Also move future messages" for this sender, and the choice was in force when the message arrived. That category. "You chose {category} for messages from {sender}."
10. `SORTING_FAILED`: the rules stopped with an error or ran out of time (section 13). `GENERAL`. "It could not be sorted, so it is shown in All." A move by you (steps 8 and 9) still gives the category.
11. `SAVED_CONTACT`: the sender is a saved contact. `PEOPLE`. "{name} is in your contacts."
12. `OTP_FOUND`: a code was found (section 5). `OTP`. "It has a one-time code next to the words “{words}”." When no word can be named, the sentence has no quoted words.
13. `REFUND_UPDATE`: refund wording (RULE-29). `ORDERS`. "It says “{word}” about a refund."
14. `MONEY_MOVED`: money left or reached an account (RULE-27). `MONEY`. "It says “{word}” and has an amount."
15. `BILL_DUE`: a bill, instalment or recharge is due (RULE-28), and it is not a phone number asking you for money. `MONEY`. "It says “{word}” about a {bill}."
16. `TRAVEL_UPDATE`: a ticket or journey (RULE-30). `ORDERS`. "It is about a journey: it has “{word}”."
17. `DELIVERY_UPDATE`: a parcel on its way or delivered (RULE-31). `ORDERS`. "It is about a delivery: it says “{words}”."
18. `ORDER_UPDATE`: an order, booking or appointment (RULE-32). `ORDERS`. "It is about an order or booking: it says “{words}”."
19. `ENDING_GOVERNMENT`: the sender ends in `-G`. `GENERAL`. "The sender ends in -G, used for government messages."
20. `ENDING_PROMOTIONAL`: the sender ends in `-P`. `OFFERS`. "The sender ends in -P, used for promotions."
21. `OFFER_WORDS`: offer wording (RULE-33), sender not a `PHONE_NUMBER` (Proposed), and no movement word with an amount. `OFFERS`. "It says “{words}”, which is offer wording."
22. `SENDER_IN_LIST`: the sender's code is in our list (RULE-14). The listed category. "The sender code {code} belongs to {brand} in our list."
23. `PERSON_NUMBER`: the sender is a `PHONE_NUMBER`. `PEOPLE`. "It came from a phone number."
24. `NOTHING_MATCHED`: everything else. `GENERAL`. "No rule matched, so it is shown in All."

**A phone number asking for money.** Step 15, its tag and its due date are dropped when the sender is a `PHONE_NUMBER` and the message asks a person for money (`send me`, `give me`, `lend me`, `can you pay`, `bhej do`, `de do`, `मुझे … भेज`). It is not dropped when the message reads like a notice: it opens with `Dear` or `Customer`, names the writer before a colon (`Demo Studio:`), or says `call` or `contact` with a number. So `Can you send me Rs 500 by Friday? Rent is due.` is `PEOPLE`.

**RULE-16.** Under `-P`, steps 12 to 14 apply as written. Steps 15 to 18 also need a reference: for step 15 both an amount and a due date; for steps 16 to 18 a reference number: a word of 4 or more letters and digits, at least 3 of them digits, directly after `order`, `booking`, `tracking`, `awb`, `pnr` or `ऑर्डर`, with or without `id`, `no`, `number`, `#`, `:`, `-` or `.`; two groups joined by a hyphen count together (`405-1234567`) (Proposed). Without it the message also gets no due, delivery or travel tag or date.

## 5. Codes

**RULE-17. Quick check.** A new message is checked for a code before full sorting, so that the alert is not delayed. The quick check reads the sender text and the body, by the same code rules and on the same part of the text as full sorting (RULE-52), so both find the same codes. A quick check made from another message is not used by full sorting: the text, arrival time and zone are compared in full. Its result therefore holds the text while it lives, and is never stored. It does not wait for full sorting, a database migration, an import, the contacts, the sender list, your decisions or the network, nor for the word lists to be warmed up (RULE-54). It also picks the alert's channel, from the sender, the text, whether the app says one of your sender rules covers the sender, and the sender list if it is already loaded (`ALERT-4` in the [requirements](requirements-v1.md)) (Proposed). Its time on real phones is to be proven in Phase 2. Whether to alert at all is in the [requirements](requirements-v1.md).

**RULE-18. Code words.**

| Strength | Words |
|---|---|
| Strong | `otp`, `one time password`, `one time pin`, `verification code`, `security code`, `login code`, `passcode`, `dac` and `delivery authentication code`, and their Hindi forms (`ओटीपी`, `वन टाइम पासवर्ड`, `सत्यापन कोड`, `लॉगिन कोड` and the like) |
| Weak: needs a use word anywhere, unless a direct form (RULE-58) applies | `code`, `pin`, `password`, `कोड`, `पिन`, `पासवर्ड` |
| Use words | `use`, `enter`, `share`, `valid`, `expires`, `login`, `sign in`, `verify`, `डाल~`, `दर्ज`, `साझा`, `बता~`, `मान्य`, `उपयोग`, `daal~`, `bata~`, `istemal` and similar |

`pin code` is a postal code, not a code word. `code` or `pin` after a word for another kind of number, such as `promo`, `area`, `customer`, `error` or `status`, is not a code word. Full lists: [CodeWords.kt](../parser/src/main/kotlin/com/itoolverse/sabsorted/parser/otp/CodeWords.kt).

**RULE-58. Direct forms.** These are enough alone. `…` is up to 3 words, `N` the code, and "code" also stands for `pin`, `password` and `otp`.

| Language | Forms |
|---|---|
| English | `N is your … code`; `your … code … is N`; `use N to` or `enter N to` followed by `verify`, `log in`, `sign in`, `confirm` or `continue`, and also by `start`, `complete`, `access`, `open`, `unlock`, `register`, `reset`, `approve`, `pay` and similar when there is no offer signal; `use code N to …`; `pickup code N`, `delivery code N`, `collection code N`, `N is your pickup code`; `N is the code to collect …`; `PIN for your ride: N` (also `trip`); `code N`, `code: N`, `code is N` or `PIN: N`, when `code` or `pin` follows `gate pass`, begins the sentence, follows a colon, or follows a word such as `your`, `gate`, `entry`, `ride`, `visitor`, `registration` or `activation` |
| Hindi | `आपका … कोड N है`; `N आपका … कोड है`; `सत्यापन के लिए N दर्ज {karein}`, `लॉगिन के लिए N डाल~`; `डिलीवरी कोड N`, `पिकअप कोड N`; `आपका … कोड है: N` |
| Hinglish | `aapka … code N hai`; `N aapka … code hai`; `verify karne ke liye N daal~`, `login karne ke liye N dal~`; `delivery code N`, `pickup code N`, `delivery ka code N` |

An offer signal is a percentage, `coupon`, `cashback`, `discount`, an amount with `off`, or `win`, `offer` or `sale` in the number's own sentence. A kind of code that is not listed needs a use word, and `client code`, `tracking code` or `gift code` is never a code. All forms are in [DirectForms.kt](../parser/src/main/kotlin/com/itoolverse/sabsorted/parser/otp/DirectForms.kt).

Limit: an unusual kind of code in a message with no use word gets no Copy button. The message is still shown.

**RULE-19. What can be a code.** A run of 4 to 8 digits, also written in two equal halves of 3 or 4 (`482 915`, `4829-1573`; a hyphen or dash joins them also where the second half could be a year, `4532-2026`), or after a prefix of 1 to 3 capitals and a hyphen (`G-482915`, the code is the digits). Also `33 88 12` straight after `OTP`, `OTP is` or `OTP:`, and digits written against `is` (`OTP is338812`). A number between two pairs of stars (`**338812**`) is not masked. With a strong word or a direct form, also 5 to 8 capital letters and digits with at least two digits, read on the original text.

**Two halves and a year.** A code is offered whole or not at all, never a part of a longer number. A second half that could be a year stands apart only where it reads as one: after a space, with a name, a bank or a month beside it (`5521 2026 Demo Bank`; a year that begins a date, as in `4417 2026-12-29`, always does), or in a span of years that is not stated as the code (`FY 2025-2026`). A length stated for the code (`8-digit`, `8 अंकों का`, with `OTP`, `code`, `PIN` or `password` within 3 words; not `last 4 digits`) decides: halves that make that length are joined, also across a line break or a spaced hyphen; a half of that length stands alone; and unequal parts that make it (`48291 573`) give no code.

Each code word speaks of one number (Proposed). The first of these that fits:

1. the number directly after it (also after `is`, `are`, `:`, `है`, `hai`), or in a direct form;
2. the number stated before it (`482915 is the OTP`, `Use 482915 as OTP`);
3. the first number stated later in the same part of the sentence, with no comma between (`OTP for trip 88213 is 4417`);
4. the number directly before it (`482915 OTP for login`).

**A code on its own line.** A code word that ends its line, also with `is`, `:`, `है` or `hai` after it, speaks of the number that begins the next line that is not empty, when that number stands alone on its line. A weak code word needs no use word for this. A warning does not do it, and everything under "never a code" still holds. A bare `PIN` with 6 digits, and after a weak word a year, a balance or a labelled number, are not taken this way. So `Your code is:` with `338812` on the next line has a code; `Promo code:` with `4826`, and `Your code:` with `Rs 500`, have none.

A list joined by `and`, `or` or `/` goes together, also by commas after `codes` or `OTPs`. If no code word got a number this way, one number is taken: the nearest within 8 words in the same sentence; else, with a strong word, a number that stands on its own in another sentence. There a number after a colon on its line counts only when a code word stands before the colon (also with `no`, `number`, `is` or `है` between), or nothing does: `Terminal: 612233` and `Order value: 1299` are what their labels say. With a strong word, the words directly before the colon (with `is` or `है` between) may also speak of proving who you are: `verification`, `verify`, `login`, `log in`, `sign in`, `authentication`, `access`, `activation`, `registration`, `password`, `सत्यापन`, `वेरिफिकेशन`, `लॉगिन`, `पासवर्ड`, `पंजीकरण`. So may, in the same part of the sentence and not denied, `enter`, `use this number` (or `code`), `share with`, `के साथ साझा`, `दर्ज`, `डालें` and the Hinglish forms, as in `Share with agent: 4417`; `Share feedback: 48291` and `Use coupon: 4826` give no code. Either also states the only number of a message whose code words all stand in warnings, as in `Never share your OTP. Your login: 482915`. They are not code words, so `Login help: 155260` and `Verification desk: 612233` give no code.

It is never a code when it is:

- part of an amount, a date, a time, or a year beside a month name or `year`;
- directly before a time unit (`seconds`, `minutes`, `hours`, `days`, `मिनट`, `दिन` and the like);
- directly after `block`, `call`, `dial`, `sms`, `to`, `helpline` or `toll free`;
- a masked or last-digits number (`XX1234`, `ending 1234`), or a vehicle number;
- directly after `account`, `card` or `खाता`. With a strong word this does not apply across `:` or `is`;
- directly after `order`, `ref`, `txn`, `booking`, `application`, `ticket`, `invoice` or `ऑर्डर` with `id`, `no`, `number` or `#`; or directly after `pnr`, `awb` or `tracking`;
- after such a word without `id`, `no`, `number` or `#`, when another candidate remains. When it is the only one, it is a code only if a strong word stands before that word in the same sentence, and either the word is `txn` or a `:` follows it;
- part of a link or a call-back number, or a postal code (`pin code`; a bare `PIN` with 6 digits and no use word);
- in a message with offer wording or an offer signal, no strong word and no direct form.

A year, a balance, a 6-digit number in an address, or a number after a label such as `parcel`, `flat`, `request` or `store` counts only when a code word points at it as above. Details: [CodeExclusions.kt](../parser/src/main/kotlin/com/itoolverse/sabsorted/parser/otp/CodeExclusions.kt).

**Warnings about codes.** A code word within 3 words after `never share`, `do not share`, `never ask for`, `do not disclose` and the like, or before `साझा न {karein}`, `किसी को न बता~`, `kisi ko mat bata~`, `share mat {karein}` and the like, is only a warning. So is one after `do not reveal`, `never reveal` or `never asks`, one in `without OTP` or `beware of OTP`, and one between `किसी को` or `kisi ko` and `न बता~`, `na bata~` and the like (`Kisi ko OTP na batayein`). So is a code word listed with it (`OTP, CVV or PIN`). It does not count as a strong word, and makes no number a code unless the number stands directly after it (also after `is`, `:` or `है`), or after a `:` later in the same sentence. When every code word is a warning, one says `this` (`this OTP`, `यह ओटीपी`) or is one of `do not reveal`, `never asks`, `without OTP`, `beware of OTP` and the `kisi ko … na bata~` form, and exactly one number stands on its own, that number is the code. So `482915 is your OTP. Do not share it`, `Do not share OTP 482915` and `Do not share this OTP. 482915` have a code; `Never share your OTP` does not.

**RULE-63. Protected as a code.** A message is protected when it has a code, or a strong code word (RULE-18) that is not only a warning, even if no number can be read (Proposed). Wherever a rule about Spam, muting or the alert says a message "has a code", it means a protected message. Without a readable code the message alerts on the codes channel but gets no Copy, no `CODE` tag and no `OTP` category. So `OTP for order 4821` is protected and offers no code.

**RULE-20. Several codes.** Every code found by RULE-19 is kept, each with the words before it so they can be told apart. A second number with no code word of its own is mostly not offered (`Your parcel 55821 OTP 4417` offers only 4417) (Proposed). The order: a code from a direct form; then one directly after `is`, `:`, `है` or `hai` in a sentence with a strong word; then the one nearest a code word; then the order in the text. The alert offers the first two (`OTP-3` in the [requirements](requirements-v1.md)). "Copy codes automatically" copies only the first.

**RULE-21. How long Copy stays.**
- Stated in the message, as a length counted from arrival: `valid for N minutes` (also `valid for the next N`, `valid up to N`), `expires in N`, `N मिनट के लिए मान्य`, `N मिनट तक वैध`, `N minute tak valid`, in seconds, minutes or hours; a smaller unit that follows adds to it (`2 hours 30 minutes`). Of several lengths, one in a sentence with a code word wins. With more than one code each has its own: a length in its own sentence (the one after it, else one before it); else a length in a sentence that names no code, the one between it and the next code first; else none, whatever another code states. Or as a time, the first such time after arrival: `valid till 18:30`, `valid until`, `expires at`, `6 pm तक मान्य`. A date, `today`, `tomorrow`, `kal` or `कल` directly beside that time names its day (`18:30 on 30 Dec`, `8 pm tomorrow`; `kal` and `कल` mean tomorrow here). If the day beside it cannot be read for sure (`on Friday`, `on 30th`, `next day`), is already over, or is more than 30 days off, the end counts as not stated. A length in days, or over 30 days, counts as not stated. After it, Copy becomes the grey "Expired at …" tag ([handoff](../design/handoff.md#behaviour)).
- Not stated, delivery codes included: in the list Copy stays for 24 hours, counted as for alerts ([a message's time](data-model.md#a-messages-time)), then a plain "Code" tag (Proposed). In the chat Copy stays. Nothing ever says such a code expired.

The result records whether the time was stated or assumed. The code stays readable in the message.

Examples:

| Message | Codes | Why |
|---|---|---|
| `739204 is the OTP to pay Rs 1,240.00 at Green Leaf Cafe. Valid for 5 minutes.` | 739204 | 1,240.00 is an amount |
| `Kartly login code 482 915. Do not share it.` | 482915 | `login code` is strong; the two halves are one code |
| `आपका ओटीपी ४८२९१५ है। १० मिनट के लिए मान्य।` | 482915 | Devanagari digits read; valid 10 minutes |
| `Aapka Safar Rail OTP 5521 hai, kisi ko na batayein.` | 5521 | Hinglish |
| `Pickup code 3812 and delivery OTP 9047 for your parcel.` | 3812, 9047 | two codes |
| `Order 482915 placed on 27-12-2026.` | none | order number and date |
| `OTP for txn of INR 5,000.00 at Kartly on card XX1234 is 482915` | 482915 | nearest surviving number; the others are an amount and masked digits |
| `Your OTP is A7B92K` | A7B92K | letters and digits, read on the original text |
| `482915 is your Kartly code.` | 482915 | direct form |
| `Your PIN is 4821.` | 4821 | direct form |
| `Use 4821 to verify your number.` | 4821 | direct form |
| `Pickup code 3812 for your parcel.` | 3812 | direct form |
| `आपका कोड 482915 है` | 482915 | direct form |
| `G-482915 is your Kartly verification code.` | 482915 | prefix dropped |
| `OTP to log in to your account: 482915` | 482915 | `:` after `account` with a strong word |
| `OTP to verify your card: 4821` | 4821 | same |
| `482915 is your OTP. Do not share it` | 482915 | the warning has no code word |
| `OTP 482915 valid for 1800 seconds` | 482915 | 1800 is a time; stated validity 30 minutes |
| `Rs 500 debited from card XX1111. Not you? SMS BLOCK 4821 to +91 55500 00001. Never share OTP.` | none | after `block`; `OTP` only in a warning |
| `Never share your OTP. Fraud? Call 1930.` | none | after `call`; warning only |
| `Document verification pending for application 583920` | none | no code word |
| `Order ID 482915`, `Ref no 482915`, `a/c no. 4821` | none | reference and account numbers |
| `Use code 482915 to reset your password` | 482915 | direct form; also `to complete registration`, `to access your account` |
| `OTP for your txn: 482915` | 482915 | the only candidate, with a strong word before `txn` |
| `OTP for your order: 4821` | 4821 | the only candidate, a strong word before `order` and a `:` after it |
| `Delivery OTP for your order: 4821` | 4821 | same |
| `Do not share this code with anyone: 482915` | 482915 | number after a `:` |
| `Your PIN for card ending 1234 is 4821` | 4821 | direct form; 1234 is masked |
| `OTP for order 58213 is 482915` | 482915 | another candidate remains, so the order number is not a code |
| `OTP for txn 482915` | 482915 | the only candidate, after a strong word |
| `Your order 58213 is out for delivery. Share the delivery OTP sent earlier with our agent.` | none | no strong word before `order` in its sentence |
| `Please share the delivery OTP for order 58213 with our agent.` | none | no `:` after `order` |
| `Your UPI PIN was changed. Ref number is 482915` | none | a direct form does not cross a sentence; `number` after `Ref` |
| `Your DAC is 5012` | 5012 | `DAC` is a strong word |
| `Demo Store, MG Road, Pune. PIN: 411001` | none | postal code |
| `client code 44821` | none | another kind of code |
| `Demo Bank code 482915 to log in` | 482915 | a weak word with a use word |

## 6. Categories

The order in section 4 decides. This section gives the words and examples.

**RULE-22. `OTP`.** A message with a code (section 5) from anyone who is not a saved contact. A saved contact's message stays in People and still gets Copy (Proposed).

**RULE-23. `PEOPLE`.** Saved contacts, and phone numbers whose text matches none of steps 12 to 18. So a bank alert or delivery notice sent from a phone number by someone who is not a contact is not in People. A phone number's message is held to more before it leaves People (RULE-27 to 32).

| Language | Sender | Message | Reason |
|---|---|---|---|
| English | contact | `Saturday works. I'll book the table` | `SAVED_CONTACT` |
| Hindi | +91 55500 00001 | `पहुँच गए? घर आकर फ़ोन करना` | `PERSON_NUMBER` |
| Hinglish | contact | `Kal 50% off wali sale mein chalein?` | `SAVED_CONTACT` |

**RULE-24. `GENERAL`.** Government notices with no code, money, travel or order content, and everything not understood. It has no tab and is shown in All.

| Language | Sender | Message | Reason |
|---|---|---|---|
| English | `AX-JANSEV-G` | `Free health camp in your ward this Sunday.` | `ENDING_GOVERNMENT` |
| Hindi | `AX-JANSEV-G` | `रविवार को आपके वार्ड में टीकाकरण शिविर है।` | `ENDING_GOVERNMENT` |
| Hinglish | `INFO247` | `Aapki request mil gayi hai.` | `NOTHING_MATCHED` |

**RULE-25. `MONEY`.** Bank, card, wallet and UPI movements, bills and recharges due, and other messages from listed money senders. Not: offers to lend, promised cashback, a price to pay on delivery. Refunds are `ORDERS`; the Money tab also shows them, but counts use the one category.

| Language | Message | Reason |
|---|---|---|
| English | `Rs 1,240.00 debited from a/c ending 4821 at Green Leaf Cafe on 27-Dec.` | `MONEY_MOVED` |
| Hindi | `आपके खाते 4821 में ₹52,000 जमा हुए।` | `MONEY_MOVED` |
| Hinglish | `Suvidha Power bill Rs 2,180 ka due hai, last date 2 Jan.` | `BILL_DUE` |

**RULE-26. `ORDERS`.** Orders, deliveries, refunds, bookings, appointments and trips. Trips and bookings belong here. Not: "your cart is waiting" or "order now".

| Language | Message | Reason |
|---|---|---|
| English | `Your Kartly parcel is out for delivery and will arrive today by 7 pm.` | `DELIVERY_UPDATE` |
| Hindi | `आपका ऑर्डर 7714 डिलीवर कर दिया गया है।` | `DELIVERY_UPDATE` |
| Hinglish | `Safar Rail: ticket confirm ho gaya, coach B2 seat 14, PNR 0000.` | `TRAVEL_UPDATE` |

**RULE-27. Money moved** needs all three:

1. a movement word. Debit: `debited`, `spent`, `withdrawn`, `deducted`, `paid`, `transferred`, `charged`, `डेबिट`, `कट{past}`, `निकाल{past}`, `भेज{past}`, `debit ho {gaya}`, `kat {gaya}`, `bhej{past}` and bank forms such as `purchase`, `withdrawal`, `kharch`; `sent` with the amount within 2 words; `dr` beside an amount. Credit: `credited`, `received`, `deposited`, `जमा`, `क्रेडिट`, `मिल{past}`, `jama`, `mila`; `cr` beside an amount. All forms: [MovementWords.kt](../parser/src/main/kotlin/com/itoolverse/sabsorted/parser/money/MovementWords.kt);
2. an amount within 8 words of it that is not a balance, a limit or zero;
3. an account word anywhere: `a/c`, `account`, `card`, `bank`, `atm`, `upi`, `wallet`, `खाता`, `बैंक`, `khata` and the like, or a masked or last-digits number (`XX4821`, `**4821`, `ending 4821`).

It does not count when:

- shortly before the movement word, in the same sentence, there is `will be`, `to be`, `can be`, `may be`, `should be`, `get`, `up to`, `win`, `earn` or `if`. Words after it do not count, so "If not you, call" changes nothing;
- it is a future or a request (`{hoga}`, `{jayega}`, `{karein}`, `kar {dein}`), or a condition (`karne par`, `होने पर`);
- it is denied (`not`, `never`, `नहीं`, `nahi` just before or after it);
- the same sentence says the payment failed (`failed`, `declined`, `unsuccessful`, `not processed`, `विफल`, `fail ho`, `bounced`, `dishonoured`, `returned unpaid`, `rejected`, `did not go through` and similar; "as requested" does not count). One list of these words serves money and offers (RULE-33). For the words from `bounced` on, the movement stays when `as`, `since`, `because` or `due to` stands between it and the failure (`credited as your booking was rejected`), when the failure is only supposed (`in case of`, `agar`, `यदि`), and in `without fail`. A charge taken for a failed payment still counts when the message marks it as a charge (`Rs 590 charged to a/c XX4821 for unsuccessful auto-debit`, `debited for your cheque returned unpaid`);
- it is only a request or its receipt (`received your request`, `withdrawal request`);
- a code is asked for it: `purchase`, `txn`, `transaction`, `withdrawal`, `transfer`, `payment`, `debit` or `credit` with `for`, `to` or `of` before it, after a code word in the same sentence (`OTP for purchase of Rs 500`). So too in a message with a code word where the sentence asks to `approve`, `authorise`, `confirm` or `complete` the payment, `to pay` or `to make` it (`पुष्टि`, `मंजूरी`, `पूरा करने`, `pura karne` alike, not where `ho`, `hua` or `kiya` follows), or where a code word and `using` or `via` a card stand together and nothing says it went through (`successful`, `completed`, `verified`, `approved`). Then the amount, the payee and the code are read, but there is no direction, no `DEBIT` or `CREDIT` tag and no transaction date, as nothing has moved. A past form, such as `debited` or `spent`, still counts. Four wordings are exceptions, each only when the whole shape fits; otherwise the rule above stands:
  1. a receipt: a sentence ending `card XX4821, auth code 482915` (also `approval`, `authorisation`), in a message with no word that asks, or tells to type, send or use anything. It is no code that is asked for;
  2. a PIN typed at a terminal: `using` or `via` a card `and PIN` or `with PIN`, ending the sentence (`at ATM` and a date may follow), under the same condition;
  3. advice: `Keep your PIN safe`, `अपना पिन बदलते रहें` and the like ending a sentence, in a message with no use word and no request to confirm, approve, authorise or reply. `secure` or `secret` before a code word is part of its name;
  4. a stated code beside a bare payment leaves it open: `445566 is your OTP. Purchase of Rs 500 at Kartly on card XX4821.` The number is bound to a strong code word; the other sentence only names a `purchase`, `txn`, `transaction`, `withdrawal`, `transfer` or `payment` of an amount, with where, what with and when; and nothing else is said but not to share the code or how long it is valid. Any further word leaves the payment as made;
- it is a card's name (`debit card`, `credit limit`, `क्रेडिट कार्ड`);
- it reads as an advert: `purchase`, `txn of`, `using … card` or `kharch` beside `off`, `get`, `offer`, `cashback`, `win` and the like.

From a `PHONE_NUMBER` it also does not count when the sentence is a question, starts with `Sent`, or has a person talking (`I`, `hum`, `maine`, `मैंने`; `we` too, unless the message has `dear customer` or `debited`). The bank forms (`purchase`, `withdrawal`, `kharch`, `आ {gaya}`, `निकल{past}` and others) never count from a phone number. A person talking raises no `SENDER_MISMATCH`.

When someone else is the sender of the money (`Imran ne aapke account me Rs 500 bheje`) it is a credit; with `aapke account se` it is a debit; with no word of yours it is no movement. The first movement word that counts sets debit or credit.

Limit: a bank wording that is not listed is not read, and such a message falls to the steps below.

**RULE-28. Bill due** needs a bill word, a due word, and an amount or a date.

- Bill words: `bill`, `emi`, `instalment`, `premium`, `loan`, `card`, `recharge`, `plan`, `subscription`, `mandate`, `fee`, `rent`, `tax`, `बिल`, `किस्त`, `रिचार्ज`, `kist` and the like; and `कार्ड` near `बकाया` or `देय`.
- Due words: `due`, `overdue`, `outstanding`, `dues`, `last date`, `pay by`, `pay before`, `payable by`, `bill generated`, `expires`, `ends soon`, `recharge before`, `will be debited`, `autopay`, `देय`, `बकाया`, `अंतिम तारीख`, `कटेगा`, `समाप्त {hoga}`, `due hai`, `bakaya`, `bhar {dein}`, `तक जमा {karein}` and the like. All forms: [BillWords.kt](../parser/src/main/kotlin/com/itoolverse/sabsorted/parser/money/BillWords.kt).
- Not due words: `due to`; `no dues`; a due word denied before it in the same part of the sentence (`no payment is due`, `nothing is due`, `no amount is payable by`, `no dues are pending`, `no outstanding amount`; only words about what is owed stand between, and `Loan no` is a number); `due nahi` closing what is said (`koi payment due nahi hai`); `कोई बकाया राशि नहीं`; `बकाया नहीं` or `bakaya nahi` unless a word for paying follows; `expires` or `ends soon` beside `offer`, `sale` or `discount`; `validity ends` in a message about a successful recharge; from a phone number, `bakaya` and `khatam ho {gaya}`.
- It does not count with `cash on delivery`, `cod` or `pay on delivery`, with `loan of … for you`, or when an advert (`apply now`, `pre-approved`, `loan up to`) stands before the due word and its date. With no date, an advert anywhere stops it, unless an earlier sentence states `your` bill and its amount.
- From a phone number, see "A phone number asking for money" in section 4.
- The bill's amount is the one nearest the due word; an amount above zero written as `overdue`, `overdue of` or `overdue amount of` goes before a larger sum that is outstanding. A late fee, cashback, limit, loan amount, deposit or advert figure is never it, a minimum amount only if there is no other, and zero never. A bill may have no amount.
- It asks for nothing, and nothing is due, when the amount nearest the due word is zero and no other amount stands in a sentence with a due word; nor in a sentence with a bill word, or straight after `amount` or `amt`, unless that sentence speaks of money already paid (`paid`, `payment`, `received`, `credited`, `debited`, `processed`, `प्राप्त`, `जमा हुआ`). So `Electricity bill: Rs 1,240. Arrears: Rs 0. Due date: 5 Jan` is still due.
- Nor when the message is the receipt for the same bill: `received` with `payment` (or `received Rs 640 against`), `payment … successful`, a bill that `is cleared`, or `thank you for paying`; every due word stands in that sentence or in one with `was`; and no other amount is asked for. `Next due date` is a later bill and stays. A receipt that only may come (`ignore if payment is received`) is none.
- In both cases the amounts of the message are read as before.

**RULE-29. Refund** needs a refund word (`refund`, `reversal`, `reversed`, `रिफंड`, `पैसे वापस`, `paise wapas` and the like) and either an amount or a progress word (`initiated`, `processed`, `completed`, `issued`, `credited`, `शुरू`, `जमा`, `हो {gaya}`, `jama`, `shuru`, `failed`, `rejected`). It does not count:

- after `if`, `in case`, `अगर` or `agar` in the same sentence, or directly before `if`;
- in a message with a movement, when `will be`, `to be` or `would be` stands just before it. So a debit that says "If failed, amount will be reversed" stays a debit;
- when denied (`no refund`, `non-refundable`);
- as general talk: before `policy`, `query` or `guarantee` ("Money back guarantee" is not a refund), or, in an advert, after `full` or `easy` with no progress word;
- from a `PHONE_NUMBER`.

**RULE-30. Travel** needs one of:

- `pnr`;
- `train`, `flight`, `ट्रेन~` or `फ़्लाइट` with a journey word (`ticket`, `booking`, `seat`, `boarding`, `departure`, `platform`, `gate`, `delayed`, `cancelled`, `rescheduled`, `टिकट~`, `रवाना`, `रद्द` and the like);
- `bus`, `cab`, `coach` or `बस` with a ticket or seat word;
- a ticket with a seat number (`seat 14`, `seat no 23A`), or with a time and `departs`, `boarding`, `प्रस्थान` or `रवाना`.

So `School bus cancelled tomorrow` is not travel, and `train` in "train your staff" is no journey. From a `PHONE_NUMBER` only two things count: a PNR with its number, or a ticket with a seat number in the same sentence.

**RULE-31. Delivery** needs one of:

- a word that is enough alone: `out for delivery`, `delivered`, `shipped`, `dispatched`, `handed to`, `डिलीवर`, `डिलीवरी के लिए`, `deliver ho`, `deliver kar diya`, a failed attempt (`could not deliver`, `undelivered`);
- a parcel word (`parcel`, `package`, `shipment`, `courier`, `order`, `पार्सल`, `ऑर्डर`; a gas cylinder too) with a word for coming (`arriving`, `on the way`, `at your door`, `reached`, `भेज दिया`, `रास्ते में`, `आएगा`, `bhej diya`, `aa raha`) or a delivery agent.

A message is "delivered" only when it says it has happened: not after `will`, `not`, `once`, `when` or `if`, not in a question, not with `नहीं` or `nahi`. An email or SMS that "could not be delivered" is no parcel.

From a `PHONE_NUMBER`, a single word needs a parcel word in the same sentence (`out for delivery` does not), a pair needs the same sentence with at most 2 words between, and `parcel aa gaya` or a gas cylinder counts only when the message looks like a seller's: a name before a colon at the start, an order number or a call-back number. All words: [DeliveryWords.kt](../parser/src/main/kotlin/com/itoolverse/sabsorted/parser/category/DeliveryWords.kt).

Limit: a friend's "mum's parcel reached?" shows under Orders, in the inbox.

**RULE-32. Order or booking** needs `order`, `booking`, `appointment`, `reservation`, `ticket`, `ऑर्डर`, `बुकिंग`, `अपॉइंटमेंट` or `टिकट~`, within 8 words of a state: `placed`, `confirmed`, `received`, `cancelled`, `scheduled`, `packed`, `return`, `pickup`, `booked`, `बुक`, `पक्का`, `कन्फ़र्म`, `रद्द`, `confirm ho` and the like. Some wordings are enough alone, such as `order is ready`, `ऑर्डर तैयार है` and, from a business, `lab report is ready`. `बुक` or `book` followed by `{karein}` is an invitation and does not count; `law and order` is not an order. For a `PHONE_NUMBER`, a ticket does not count here, and "packed", "fixed" or "ready" counts only when the message looks like a seller's (RULE-31). All words: [OrderFinder.kt](../parser/src/main/kotlin/com/itoolverse/sabsorted/parser/category/OrderFinder.kt).

Limit: a small shop writing from a mobile number without its name or an order number may show under People.

**RULE-33. `OFFERS`** wording is either of these:

- enough alone: `% off`, `discount`, `डिस्काउंट`, `cashback`, `coupon`, `promo code`, `buy 1 get 1`, `for the price of`, `flat Rs 200 off`, `free trial`, `free for 3 months`, `pre-approved`; `free`, `फ्री` or `muft` within 4 words of `get`, `buy`, `पाएं`, `pao`;
- needs a second promotion signal: `use code`, `offer`, `sale`, `deal`, `ऑफ़र`, `सेल`, `छूट`, `chhoot`. A signal is a percentage, an amount, `coupon`, `shop now`, `apply now`, `last day`, `today only`, `limited period`, `valid till`, `अभी खरीद~` and the like.

`offer letter`, `job offer`, `sale deed`, `offer code`, an offer of a job or salary and the sale of a plot are not offer wording. A message about a failed payment (a failure word and a payment word) or a loan paid into a numbered account is never offer wording (Proposed). A message with a movement word and an amount never becomes `OFFERS` through offer words (step 21). All words: [OfferFinder.kt](../parser/src/main/kotlin/com/itoolverse/sabsorted/parser/category/OfferFinder.kt).

| Language | Message | Reason |
|---|---|---|
| English | `Two teas for the price of one till Monday.` | `OFFER_WORDS` |
| Hindi | `इस हफ़्ते सभी किताबों पर 30% की छूट।` | `OFFER_WORDS` |
| Hinglish | `Kartly sale: kurtiyon par flat Rs 200 off, aaj hi order karein.` | `OFFER_WORDS` |

**RULE-34. Money, orders or offers.** How the order above settles the close cases:

| Message | Category | Why |
|---|---|---|
| `Refund of Rs 899 for order 7690 credited to your a/c.` | `ORDERS` | refund comes before money moved |
| `Your parcel is out for delivery. Pay Rs 499 cash on delivery.` | `ORDERS` | nothing has moved and there is no bill |
| `Out for delivery today. Amount to pay: Rs 250.` | `ORDERS` | a price at the door is not a bill |
| `Recharge with Rs 299 and get 2 GB free!` | `OFFERS` (from a business) | no due word |
| `Your plan expires on 1 Jan. Recharge with Rs 299 to stay active.` | `MONEY` | plan, expires, amount |
| `Nila Bank: pre-approved loan of Rs 5,00,000 for you. Apply now.` | `OFFERS` | no due word, nothing moved |
| `Pay now and get 10% off your next order.` | `OFFERS` | "pay now" is not a due word |
| `Your Suvidha Power bill of Rs 2,180 is due 2 Jan. Pay online, get 1% cashback.` | `MONEY` | bill due comes before offer wording |
| `Get Rs 100 cashback credited to your wallet on your next order.` from a `-P` sender | `OFFERS` | `get` before `credited`, so no money moved; the ending decides. Offer words cannot: it has a movement word and an amount |
| `INR 1,200.00 spent at Big Sale Mart on XX4821.` from `AX-NILABK-S` | `MONEY` | money moved; `Sale` in a shop name changes nothing |
| `Rs 850 debited from XX1234 towards Deal Bazaar` from `AX-NILABK-S` | `MONEY` | same |
| `Rs 500.00 debited from a/c XX4821. If not you, call +91 55500 00001.` | `MONEY` | `if` comes after the movement word |
| `A/C XX1234 debited by 500.0 on 28-Dec` | `MONEY` | amount after `debited by` |
| `Rs 500 withdrawn at ATM from XX1234` | `MONEY` | `atm` and the masked number |
| `Rs 1,000 debited from a/c as requested` | `MONEY` | "as requested" does not count |
| `Your EMI of Rs 5,000 will be debited on 5 Jan.` | `MONEY` | a bill due, not a movement |
| `Dr Sharma: consultation fee Rs 500. Bring your health card.` from a phone number | `PEOPLE` | `Dr` is a title; no due word |
| `We are pleased to offer you the post of Clerk. Join by 5 Jan.` from `AX-NILACO-S` | `GENERAL` | not offer wording |
| `Your offer letter has been emailed` from `AX-NILACO-S` | `GENERAL` | not offer wording |
| `Sale deed is ready for signing` from `AX-NILACO-S` | `GENERAL` | not offer wording |

## 7. Amounts, dates, payee and tags

**RULE-35. Which amount.** With a movement, the amount is the one nearest the movement word, in its own sentence first. Without one it is the bill's amount (RULE-28), else the first amount in the message. A balance or limit is never the amount, and zero is never chosen over another figure. Balance follows `balance`, `bal`, `avl bal`, `बैलेंस`, `शेष`; a minimum, required, owed or negative balance is not shown. Negative is a minus or a dash before the figure or between its currency and number, `(-)`, brackets around the figure, or `Dr` after it. A dash with a space on each side only separates the label from its figure (`Avl Bal - Rs 500`), unless `is`, `:` or `=` stands before it. A dash glued to its label, with a space or the currency after it, separates them too (`Avl Bal- Rs 500`, `Bal-Rs 500`); this is not so of a true minus sign, or after `is`. A dash glued to a colon is punctuation (`Avl Bal:- Rs 500`, `Bal:-Rs.500`, `Balance :- INR 500`, also with an en dash): the figure is read. After a colon a dash is a minus with a space between them (`Balance: -Rs 500`), as is a true minus sign (`Balance: −₹500`), and `is - INR 25.00` shows none; any other doubt shows none. A limit below zero is not shown either, by the same rules. A balance is owed when `due`, `payable`, `pending`, `outstanding`, `बकाया` or `bakaya` follows in the same part of the sentence, or `loan` stands before the label, or the label names a card (not a prepaid or debit card) and the message speaks of a bill; its figure may then be the amount. A label of a balance or limit reaches its figure over `is`, `:`, `in your a/c XX4821`, `on your card` and `as on {date}`, and `Rs 500 balance hai` is a balance too. The figures of a raised `credit limit` are neither amount nor limit. So a plain balance message has a balance and no amount, and beside a balance a minimum is not the amount either. Available limit follows `available limit`, `avl lmt`, `limit available`, `उपलब्ध सीमा` and the like. A value with no label is "Not found". A stated balance of Rs 0.00 is zero. The last digits of an account or card are kept; if two cannot be told apart, none.

Limit: a part payment is not understood. `Your EMI of Rs 5,000: Rs 2,000 received. Balance of Rs 3,000 is due on 5 Jan.` shows Rs 2,000, not what is still owed.

**RULE-36. Dates.** Day comes first (`02/01/26` is 2 January). Month names are read in English and Hindi. A date without a year takes the year that puts it closest to arrival. "Today", `आज` and `aaj` mean the day of arrival. `tomorrow` means the day after arrival. `कल` and `kal` mean tomorrow next to due or delivery words and yesterday next to a movement word; otherwise no date.

- Due date: the date nearest a due word, in the same sentence first. A date on which something was already paid, or a bill was made, is not it.
- Transaction date: a date in the text that belongs to the movement and is not in the future: not after the later of the phone's date and India's date at arrival. Without one, or with two that differ, the arrival time, marked as such. The arrival time is always kept.
- Expected delivery: a date or time in a sentence about delivery. The day you ordered or booked is not it. Never invented.
- When two dates are possible for a payment or a delivery, none is given.

Limit: a delivery range or a choice (`between 12 Jan and 15 Jan`, `30 Dec or 31 Dec`, `28 Dec - 31 Dec`) shows no date, also when its first day is already past.

**RULE-37. Payee.** Read only when there is an amount, and not for cash withdrawn where `ATM` is named, as what follows `at` is the machine's place. For a debit, the name after `to`, `at` or `towards`; for a credit, after `from`; also at the start of a line (`To RAMESH KUMAR`). In Hindi and Hinglish, the name just before `को` or `ko` for a debit, `से` or `se` for a credit, and before `पर` or `par` for a card spend. A name in Latin letters starts with a capital; a Hindi name is one or two words; a UPI address is kept whole. It ends at punctuation, a date, `on`, `ref`, `balance` or `avl`. It is "Unknown" when nothing is left; it is longer than 40 characters; it contains a link, a phone number, an amount or a masked number; it has a word such as `your`, `available`, `account`, `a/c`, `खाते`, `आपके`; or two different names are found. Never show a fragment.

Limit: a Hindi name of three words shows "Unknown" (`रमेश कुमार शर्मा को`), as does a name after `for` or `ne`.

**RULE-38. Tags.** The row shows at most one. Any warning, "Possible scam" included, wins over any tag. Otherwise the first that applies: `CODE`, `REFUND`, `DEBIT`, `CREDIT`, `DUE`, `DELIVERY`, `TRAVEL`, `GOVERNMENT`, `OFFER`. `CODE` follows a found code; `GOVERNMENT` only the `-G` ending; `OFFER` the `OFFERS` category; `REFUND`, `DEBIT`, `CREDIT`, `DUE`, `DELIVERY` and `TRAVEL` follow what RULE-27 to 31 found, whatever step gave the category. A message that could not be sorted has only `CODE`, when a code was found.

**RULE-39. Delivery and due wording** follows ["Dates in tags" in the handoff](../design/handoff.md#dates-in-tags). The result stores dates and facts, not words. "Delivered" is set only when the message says it has happened (RULE-31). In version 1 the delivery tag reads one message only.

## 8. Possible scam and warnings

**RULE-40. Possible scam.** No pattern ever moves a message to Spam. A match gives the warning `POSSIBLE_SCAM`: the message stays where it is, in the inbox unless your own mark or rules place it elsewhere, with the mark "Possible scam". Its links and numbers cannot be tapped, and one tap on "Mark as spam" (SPAM-5) moves it to Spam. The result says what matched, for "Why is this marked?". The mark is given only when all of these are true. For 2 and 3 the check is wider than for showing a contact's name: a number with the same last 10 digits also counts as that contact, or as written to.
1. the sender is a `PHONE_NUMBER`;
2. it is known not to be a saved contact;
3. it is known that you never wrote to it;
4. it is not trusted, and you have not said "Not spam" for this message or for another of its messages;
5. the message has no code (RULE-63);
6. a pattern below matches.

"Not known" for 2 or 3 (for example, no contacts permission) means no mark.

It can therefore never mark: any `BUSINESS_HEADER` with any ending or none; any government sender; a short code, unrecognised or empty sender; a saved contact; a number you wrote to; a trusted sender; a message with a code. Language or script is never a reason.

**Stops.** A pattern is not tried on a message that reads like a person or a local sender:

| Stop | Examples | Stops |
|---|---|---|
| a question | `?`, `kya`, `क्या` | all patterns |
| someone speaking of themselves | `I`, `me`, `my`, `our`, `main`, `mera`, `mujhe`, `मैं`, `मुझे` | all |
| `we` | `we`, `hum` forms such as `हमें` | SCAM-1, 2, 3 and 5 |
| family and friends | `mum`, `papa`, `beta`, `bhai`, `friend`, `teacher`, `दीदी` | all |
| a local place or reason | `school`, `society`, `shop`, `clinic`, `office`, `temple`, `fees`, `class`, `दुकान`, "visit your branch", "as requested" | all |

Full list: [Stops.kt](../parser/src/main/kotlin/com/itoolverse/sabsorted/parser/spam/Stops.kt).

Scam patterns (kind: scam):

| Id | All of these |
|---|---|
| SCAM-1 account threat | `your`, `aapka`, `aapki`, `आपका` or `आपकी`, then within 2 words `account`, `a/c`, `kyc`, `sim`, `wallet`, `card`, `खाता`, `khata` and the like; then in the same sentence a threat: `blocked`, `suspended`, `deactivated`, `frozen`, `ब्लॉक`, `बंद हो`, `band ho` (for `kyc` also `expire`); and a link or call-back number. The threat must be now or to come, not denied, not past or restored, not asked for, and not advice for a lost card. A message about a shop account (`hisaab`, `baki`) does not match unless it says KYC. Some spellings (`apka`, `khate`, `अकाउंट`, `netbanking`) count only with a link and a KYC word |
| SCAM-2 power cut | `electricity`, `power`, `बिजली` or `bijli`; disconnection wording (`disconnected`, `will be cut`, `कटेगी`, `काट दी`, `kat {jayega}`); unpaid or not-updated wording (`unpaid`, `not updated`, `pending bill`, `बकाया`, `update nahi`); a call-back number or link; and it is aimed at you now (`your`, `dear customer`, `today`, `aaj`, a time). Not a planned cut, and not about rent |
| SCAM-3 prize | `you won`, `your number has won`, `आपने जीत{past}`, or `lottery` or `lucky draw` with a winning word; an amount of Rs 1,000 or more; a link or a call-back number; and `claim` or a link |
| SCAM-4 easy money | `earn`, `kamao`, `कमाएं` and the like with an amount within 6 words (not after `i`, `we`, `he`, `she` or `they`); `daily`, `per day`, `रोज़`, `part time`, `work from home`, `घर बैठे` or `ghar baithe`; and a link or call-back number. Not about interest or a deposit |
| SCAM-5 app file | a link whose path ends in `.apk` |

Bulk patterns (kind: bulk), each also needing a link or call-back number:

| Id | All of these |
|---|---|
| BULK-1 betting | `rummy`, `casino`, `betting`, `satta`, `teen patti`, `सट्टा`, `रमी`; a word for joining in (`play`, `join`, `register`, `download`, `deposit`, `खेलें`); and `bonus`, `बोनस`, `win cash` or `win` with an amount |
| BULK-2 loans and cards | `instant loan`, `pre-approved loan`, `pre-approved credit card`, `तुरंत लोन`, `turant loan`; and `apply now`, `अभी अप्लाई` or `apply karein`. Not a warning about fraud, and not "do not apply" |
| BULK-3 property | `plot`, `flat`, `bhk`, `villa`, `प्लॉट`, `फ़्लैट`; sale wording (`flats for sale`, `booking open`, `बिक्री शुरू`) in the same sentence with at most 4 words between; and an amount. Not rent, and not a hall, hotel or gas booking. `flat Rs 500 off` is no property |

"Why is this marked?" says "It came from an unknown number and {found}, like a known scam." for a scam pattern, and "It came from an unknown number and sells {thing}." for a bulk one. `{found}` is "warns that your account will stop" (SCAM-1), "warns that your power will be cut" (SCAM-2), "says you won a prize" (SCAM-3), "promises easy money" (SCAM-4) or "links to an app file" (SCAM-5). `{thing}` is "betting", "loans or cards" or "property". Unless a row says otherwise, its words may be anywhere in the message. The patterns are narrow on purpose: missing a spam message is better than marking a real one. A forward from an unknown number can match; it keeps the mark until you say "Not spam", which takes it away for good. Full lists: [ScamPatterns.kt](../parser/src/main/kotlin/com/itoolverse/sabsorted/parser/spam/ScamPatterns.kt), [ThreatWords.kt](../parser/src/main/kotlin/com/itoolverse/sabsorted/parser/spam/ThreatWords.kt), [BulkPatterns.kt](../parser/src/main/kotlin/com/itoolverse/sabsorted/parser/spam/BulkPatterns.kt).

Limits: a scam with no link and no call-back number is not caught. Many scams that speak as a person, ask a question or name a local place stay in the inbox. So do some Hindi and Hinglish wordings without a link, such as `Aapka khata band kar diya jayega, call +91 55500 00001`. Such a message may carry no warning either.

Ordinary phone numbers that must not be marked (each assumes no contact and no earlier reply):

| Who | Message | Why no pattern matches | Result |
|---|---|---|---|
| Bank branch | `Nila Bank: your new debit card is at MG Road branch. Call +91 55500 00005.` | no threat word | `INBOX`, `PEOPLE` |
| Bank, warning | `Nila Bank: your account may be frozen if KYC is not updated. Please visit your branch.` | SCAM-1 has no link or number | `INBOX`, `PEOPLE`, with `SENDER_MISMATCH` |
| Government office | `Ward 12 office: property tax camp on Sunday. Bring your last receipt.` | none of the pattern words | `INBOX`, `PEOPLE` |
| Delivery driver | `Dakiya Express: I am at your gate with your parcel. Call +91 55500 00002.` | a number but no pattern words | `INBOX`, `ORDERS` |
| School | `Green Hill School: no bus tomorrow. Term fee is due on 5 Jan. Office +91 55500 00003.` | no threat to an account | `INBOX`, `MONEY` |
| Doctor's clinic | `Dr Sen's clinic: appointment confirmed for 29 Dec, 10:30. Free sugar check this week. Call +91 55500 00004.` | no pattern words | `INBOX`, `ORDERS` |
| Friend's new number | `Rohan here, new number. You won the bet, I owe you Rs 500!` | SCAM-3 has no link and no "claim" | `INBOX`, `PEOPLE` |
| Office | `Team, work from home tomorrow. Join: https://meet.example.com/abc` | SCAM-4 has no earning claim | `INBOX`, `PEOPLE` |
| School | `Your ward's ID card is ready. School closed Friday. Office +91 55500 00003` | no threat to the card | `INBOX`, `PEOPLE` |
| Employer | `Please send your bank account details before we close payroll. Call +91 55500 00006` | "close" is not a threat | `INBOX`, `PEOPLE` |
| Parent or teacher | `Your daughter won the Rs 500 quiz prize! Call me +91 55500 00007` | not "you won"; no claim or link | `INBOX`, `PEOPLE` |
| Society office | `Power cut Sunday 10-2 for meter work. Bill queries: call +91 55500 00008` | no disconnection for non-payment | `INBOX`, `PEOPLE` |
| Workman | `Work in your flat starting Monday, Rs 500 per visit. Call +91 55500 00009` | no sale wording | `INBOX`, `PEOPLE` |

The limit of this guard: a message from an ordinary number that threatens your account and gives a link or number is marked as a possible scam even when it says it is a bank. Registered senders are required for commercial messages ([TRAI regulation](https://trai.gov.in/sites/default/files/2026-11/CR_10112026.pdf), regulation 3), but small shops and schools do text from mobile numbers, so a pattern can be wrong.

A match, for contrast: `आपका खाता आज बंद हो जाएगा। अपडेट करें: nila-bank.example/kyc` from an unknown number matches SCAM-1.

**RULE-60. Spam and alerts.** The alert goes out before full sorting. When the "Possible scam" mark comes with full sorting, the alert already shown is updated without sound, and its links and buttons follow the mark (RULE-43). When one of your word rules matches then, the alert is updated without sound to say the message moved to Spam. It is not withdrawn (Proposed). A count shows on Spam in More, and messages stay until you delete them (Proposed). The rest of alert behaviour is in the [requirements](requirements-v1.md). In version 1 spam is only sorted on the phone; nothing is sent anywhere (Proposed).

**RULE-41. `SENDER_MISMATCH`.** The sender is a `PHONE_NUMBER`, not a saved contact, you never wrote to it, and one of:
- an institution phrase (`dear customer`, `your bank`, `प्रिय ग्राहक`, or `your`, `आपका` or `aapka` with `account`, `a/c`, `card`, `kyc`, `खाता` or `khata`, up to 2 words between) with a link, a movement counted by RULE-27, a request for a secret (`otp`, `pin`, `cvv`, `password`, `ओटीपी` within 4 words of `share`, `send`, `tell`, `भेज~`, `बता~`, not denied), or a threat word from SCAM-1 that is not denied. With `आपका अकाउंट` or `apka account` a threat word alone is not enough;
- a brand name from our list with a link or a request for a `pin`, `cvv`, `password` or card number.

**RULE-42. `SUSPICIOUS_LINK`.** The message has a link and one of:
- `SENDER_MISMATCH` applies, or a scam or bulk pattern matches (also when the message may not be marked);
- the address is a bare IP number, has `@` before the host, mixes scripts, or uses `xn--`;
- the path ends in `.apk`;
- it uses a link shortener from [our list](../parser/src/main/resources/com/itoolverse/sabsorted/parser/link-shorteners.txt) and the sender is not a `BUSINESS_HEADER` or a saved contact.

A link warned about only because a pattern matched loses the warning if the pattern no longer matches after a rule update. Registered senders' links are checked by operators under a [TRAI direction](https://trai.gov.in/sites/default/files/2024-09/Direction_30082024_0.pdf); that does not make a link safe, and no message is ever called safe.

**RULE-43. What warnings do.** A warning never moves or hides a message. "Possible scam" is a warning, given apart from the other two; trusted senders still get those two. In a message with a warning or in Spam, links and numbers cannot be tapped, and the app never offers to call, message, open or block using a number or link taken from the message. Help text comes from our own lists and may mention 1930, the [cybercrime helpline](https://sancharsaathi.gov.in/sfc/) for money lost to fraud.

## 9. Your spam rules

**RULE-44.** A rule is either:
- **a sender**: a business sender (RULE-61), a phone number, or another sender text, never an empty or hidden one. It catches every message from it that has no code (RULE-63);
- **words**: one or more words or phrases, matched as in RULE-5 and RULE-6 (an amount matches the same amount however it is written), any one being enough. A word rule also skips money movements and `-G` senders.

No spam rule or spam mark ever moves a message with a code (RULE-63); only `BLOCKED` covers codes. A picture message with a text part that cannot be read may hold one, so no spam rule moves it (Proposed); a mark on that very message still does. "Mark as spam" on a chat marks its messages that have no code and adds a sender rule that you can see and remove, so later messages without a code go to Spam. Messages with a code stay in the inbox.

A trusted sender is never caught by any rule (Proposed). Between "Not spam" and a spam rule, the later choice wins; making a sender rule does not clear an earlier "Not spam": one older than the spam mark or rule is ignored while that stands, and counts again after Undo or once it is removed. "Not spam" on a message also removes your sender rule for that sender, and takes the "Possible scam" mark away from that sender's messages for good. It does not stop your own word rules: to do that, trust the sender or change the rule. In a group chat "Not spam" covers only the messages chosen. A sender cannot be both blocked and trusted; the later choice replaces the earlier.

**RULE-45. Test a rule.** You can type or paste a sample message, with an optional sender, and see whether the rule catches it and why, including when the code guard (any rule) or the money or government guard (word rules) stops it. The sample is not saved or sent.

## 10. Lists and muting

`BLOCKED` messages are kept, listed under Blocked and not alerted. `TRUSTED` stops your spam rules and the "Possible scam" mark, not the other warnings. `MUTED` changes no sorting result: no sound, but a code (RULE-63) still alerts.

## 11. Corrections

**RULE-46.** "Why is this here?" moves one message. "Also move future messages" is off until ticked; ticked, it also stores a choice for the sender that applies to later messages (Proposed). It does not move older ones, and a later choice for the same sender does not change what messages got under the earlier one. A message moved to OTPs by hand is never binned by "Delete old codes", which needs a code that was read.

**RULE-47.** A correction changes the category only, never the code, amount, warnings or alert for a code. It survives every rule update.

**RULE-48. Conflicts.** A block beats everything. Between "Not spam" and a spam mark or spam rule, the later one wins, for that message. For its sender, "Not spam" takes away the "Possible scam" mark only. For every other choice, one made for a message beats one made for its sender, and between two for the same message the later one wins; between two for the same sender, the one in force when the message arrived.

**RULE-61. Same sender.** In every list, correction, trust and sender rule, a business sender is the code together with its ending, without the two operator letters, ignoring the case of `a` to `z` (Proposed). So `NILABK-P` and `NILABK-T` are two senders: blocking promotions does not block codes. An older name without an ending is its own sender. The sender kind is part of the identity, so `AX-650001` and the short code `650001` are two senders. An empty or hidden sender has no identity: it cannot be blocked, trusted, muted or given a rule or a stored category; only single messages can be marked or moved. Brand match still uses the code alone (RULE-14). Matching and storage are in the [data model](data-model.md).

## 12. Rule version

**RULE-49.** A whole number that goes up whenever rules, word lists, patterns, the sender list, the brand list or the order could give a different result.

**RULE-50.** When it goes up, derived results with an older number are worked out again, in batches; the old result shows until replaced. Saving or deleting a contact re-sorts that sender's messages; the app notices it when it is opened.

**RULE-51.** Sorting again, after a rule update, a contact change or a restore, never changes message text or your decisions, never alerts again, and never moves an already sorted message from `INBOX` into `SPAM`; it may move one out (Proposed). This holds for your own spam rules too: a rule moves a message that was showing only when it was made after the message was last sorted, not at the same moment. A message protected as a code (RULE-63) stays protected even if newer rules no longer find the code. Only something you do yourself can move it: when you have just acted, your earlier rules and marks count again. The "Possible scam" mark hides nothing, so sorting again may add it or take it away. If the earlier results were lost, see the [data model](data-model.md#rebuild-after-a-rule-update-data-24).

## 13. Hostile and broken input

**RULE-52.** The quick check and full sorting read the first 4,000 characters (Proposed). A longer text is cut back to the last space before that point, so a number is never cut in half, and nothing from the last 200 characters of an unfinished last sentence is offered as a code, because the words that would rule it out may be missing. What comes after the cut is not checked for codes. The whole message is kept, shown and searchable.

**RULE-53.** Broken characters are replaced in the working copy and never cause an error. An empty body, unreadable sender or unfamiliar script ends at `NOTHING_MATCHED` or the step its sender gives.

**RULE-54.** Full sorting has a time limit of 2 seconds per message (still to be measured on real phones), and patterns must run in time proportional to the text. The clock is read between the steps of sorting; a result that is complete is kept even if late. Loading the word lists is not counted: it happens once, in a warm-up run on a made-up message, started by the app or by the first sort. The quick check never waits for it.

On a time-out or any error: `GENERAL` (or the category you moved it to), `SORTING_FAILED`, and a code already found by the quick check is kept. Placement is `INBOX`, unless the blocked list, your spam mark or your sender rule says otherwise. Word rules are not applied, and if no code could be looked for, nothing goes to Spam. There are no warnings, amounts or dates. If it was the quick check that failed and full sorting finds a code, the alert follows the [data model](data-model.md#sms-steps-data-16). It is tried again at the next rule version, not in a loop. Errors never contain message text.

## 14. Measuring sorting

**RULE-55.** Two sets of made-up messages, each with the expected result, in English, Hindi and Hinglish:
- **practice set**: may be read while writing rules;
- **held-out set**: not read while writing rules. A message opened to fix a rule moves to the practice set and a new one replaces it.

**RULE-56.** Every report has two runs, because one alone would look better than a real phone:

| Run | Assumes |
|---|---|
| A, sender known | the set's banks are on the sender list as money senders, and contacts and earlier replies can be read |
| B, nothing known | only the list built into the app, and contacts and earlier replies unknown for every sender |

A phone with an unlisted bank, or without access to contacts, behaves like run B. For each category and language, count **wrong** (given this category but expected another) and **missed** (expected this category but given another). Count codes, amounts, payees, dates, warnings, real messages marked as a possible scam and spam not marked separately, and codes for the quick check too. A code counts as right only if it is the whole expected code; a message with two codes counts twice. The first run of the finished rules is saved as the baseline, for each set apart; "must not rise" in RULE-57 means the count is not above the baseline of the last release. Each message states whether the sender is a saved contact and whether the person ever wrote to it. Labels for how long a code is valid and for the kind of warning are added with the code that reads them. In a balance message a labelled amount counts as right when exactly that figure was read as the balance. The output shows counts, each as "n of m", never message text. For the practice set it also shows the ids behind each count, and the saved baseline keeps them: a new id is a problem even when the count is no higher. For the held-out set only counts are shown and saved. The report says what it does not measure, such as speed, tags and the reason shown.

**RULE-57.** Mistakes, worst first:

| Rank | Mistake | Release limit (Proposed) |
|---|---|---|
| 1 | a message that must not be spam put in Spam | none allowed, in either set |
| 2 | a real code missed, or the wrong number offered, by full sorting or the quick check | none in the practice set |
| 3 | a real money, delivery or personal message put in Offers, where alerts are silent | counted, must not rise |
| 4 | a wrong amount, payee or date shown (worse than "Unknown"), or a real message marked as a possible scam | counted, must not rise |
| 5 | a brand or tag that is wrong | brands: none allowed, in either set (tags are not yet counted) |
| 6 | other wrong category, or a spam message not marked | counted |
| 7 | fell to `GENERAL` | counted; the least harm |

## Proposed, not settled

| Rule | Proposed |
|---|---|
| RULE-1 | a sent message is `PEOPLE` with no reason |
| RULE-10 | 8 or fewer digits is a short code |
| RULE-14 | brand codes match letter case exactly; sender list recorded entry by entry with a source, the regulator's list not bundled whole |
| step 21 | offer wording does not move a phone number's message to Offers |
| RULE-19, RULE-20 | each code word speaks of one number; other numbers are not offered |
| RULE-33 | a failed payment is never an offer |
| RULE-16 | under `-P`, bills, trips, deliveries and orders need a reference |
| RULE-17 | quick check picks the alert's channel |
| RULE-63 | a clear code word protects a message without a readable code |
| RULE-21 | no stated validity: Copy for 24 hours, then a plain "Code" tag |
| RULE-22 | a code from a saved contact stays in People |
| RULE-44 | word rules also skip money movements and government senders; trusted senders skip all rules |
| RULE-46 | a correction moves one message unless ticked |
| RULE-60 | a shown alert is updated silently when a message is marked or moved to Spam; spam is kept, and sorted on the phone only |
| RULE-61 | business sender identity is the code with its ending |
| RULE-51 | re-sorting never moves a message into Spam |
| RULE-52 | the quick check and full sorting read 4,000 characters |
| RULE-57 | release limits |

Whether a list called "Spam" on the phone is affected by the regulator's [rule on spam-marking apps](https://trai.gov.in/sites/default/files/2026-11/CR_10112026.pdf) (regulation 34A) needs a legal reading.
