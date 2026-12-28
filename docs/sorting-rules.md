# Sorting rules

Status: draft. Fixed only after the device tests of Phase 2.

This is how SabSorted decides what a received message is, where it is shown and what it says about it. Everything happens on the phone. The pure Kotlin `:parser` module will be built from this page.

Related pages: [requirements](requirements-v1.md) (what you see and can do), [data model](data-model.md) (how results and your decisions are stored), [design handoff](../design/handoff.md) (how it looks and behaves).

Rules have ids (`RULE-1`). Ids are never reused or renumbered. "(Proposed)" marks a choice that is not settled; all of them are listed at the end. All messages on this page are made up.

## 1. Input and result

**RULE-1. Input.** The sorter is given:

| Field | Note |
|---|---|
| Sender | the originating address exactly as Android gives it; may be empty |
| Body | all parts joined, unchanged; for MMS, its text |
| Received time and phone time zone | used to read "today" and dates without a year |
| Saved contact | yes, no, or not known (no contacts permission, or not read yet). "Yes", which also gives the name, needs an equal sender key ([data model](data-model.md#sender-and-chat-keys-data-41)) |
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
| Warnings | any of `SUSPICIOUS_LINK`, `SENDER_MISMATCH` |
| Rule version | section 12 |

**RULE-3. Missing is not zero.** A value the message does not state is "Not found"; a payee that cannot be read is "Unknown". Zero is stored only when the message says zero. A missing value is never shown as `0`, an empty box or a piece of text.

**RULE-4. Category and placement are separate results.** A message in Spam or Blocked still has its category, and returns to it when it comes back.

## 2. Reading the text

**RULE-5. Working copy.** Rules read a copy of the body; the stored message is never changed. In the copy: Unicode is normalised (NFC); Latin letters are lower-cased; Devanagari digits `०`–`९` become `0`–`9`; the nukta is removed (`फ़` equals `फ`); chandrabindu `ँ` becomes anusvara `ं` (`कमाएँ` equals `कमाएं`); zero-width, control and text-direction characters are removed; line breaks are remembered as sentence ends; runs of spaces become one space. Word lists are prepared the same way. Codes made of letters and digits are matched on the original text, where capitals are still there.

**RULE-6. Words.** A word is a run of letters, combining marks and digits. These stay inside one word: the `/` in `a/c`, a comma or point between digits (`5,000.00`), an apostrophe between letters (`ward's`) and a `%` after a number. A masked number (`XX4821`) is one word. Hyphens split words. An amount with its currency marker counts as one word. Listed words match whole words only (`due` does not match `overdue`; list both where both are meant). "Within N words" means at most N words between, on either side.

**RULE-59. Sentences.** A sentence ends at a line break, or at `.`, `!`, `?` or `।` followed by a space or the end of the text. The point after `rs`, `re`, `no`, `dr`, `mr`, `mrs`, `ms`, `st`, `ref`, `avl`, `bal`, `acct`, `txn` or `रु` does not end a sentence.

**RULE-62. Verb and noun forms.** Hindi and Hinglish entries use these short forms. Spellings are compared after RULE-5.

| Written | Means |
|---|---|
| `stem~` | the stem alone or with an ending: `ा`, `ी`, `े`, `ें`, `ो`, `ों`, `ेगा`, `ेगी`, `ेंगे`, `ेंगी`, `ना`, `ने`, `या`, `यी`, `ये`, `एं`, `ओ`, `इए`, `एगा`, `एगी`, `एंगे`, `एंगी`; in Latin letters `a`, `i`, `e`, `ein`, `en`, `o`, `ega`, `egi`, `enge`, `engi`, `iye`, `na`, `ne`, `ya`, `yi`, `ye`, `yein`, `yega`, `yegi`, `yenge` |
| `stem{past}` | `ा`, `ी`, `े` or `a`, `i`, `e` only |
| `{hua}` | `हुआ`, `हुई`, `हुए`, `hua`, `hui`, `hue` |
| `{gaya}` | `गया`, `गई`, `गए`, `गये`, `gaya`, `gayi`, `gaye` |
| `{hoga}` | `होगा`, `होगी`, `होंगे`, `होंगी`, `hoga`, `hogi`, `honge` |
| `{jayega}` | `जाएगा`, `जाएगी`, `जाएंगे`, `जाएंगी`, `jayega`, `jayegi`, `jayenge` |
| `{wala}` | `होने वाला`, `होने वाली`, `होने वाले`, `hone wala`, `hone wali`, `hone wale` |
| `{karein}` | `करें`, `करे`, `करो`, `कीजिए`, `करिए`, `करना`, `karein`, `karen`, `kare`, `karo`, `kijiye`, `kariye`, `karna` |
| `{dein}` | `दें`, `दीजिए`, `दीजिये`, `दो`, `dein`, `den`, `dijiye`, `do` |

**RULE-7. English, Hindi and Hinglish** lists are always all applied, to every message. The language or script of a message is never itself a signal.

**RULE-8. Amounts.** An amount is a number with a currency marker before or after it (`rs`, `rs.`, `inr`, `₹`, `rupees`, `rupaye`, `रु`, `रुपये`, `रुपए`) or followed by `/-`. Indian grouping (`1,24,500.75`), international grouping and no grouping are read. `lakh`, `lac`, `लाख` multiply by 100,000; `crore`, `करोड़` by 10,000,000. A number directly after `debited by`, `debited with`, `credited by` or `credited with` is an amount too, with or without a marker. `Cr` or `Dr` directly after an amount means credit or debit, not crore; anywhere else `Dr` is not a money word. Amounts are kept in paise.

**RULE-9. Links and numbers.** A link is text with `http://`, `https://`, `www.`, or a domain name, with or without a path. A domain name is two or more dot-joined labels whose last label is in our bundled copy of the [list of domain endings](https://data.iana.org/TLD/tlds-alpha-by-domain.txt), or is `example` (used by the made-up messages). A call-back number is a run of 10 or more digits (spaces, hyphens and `+` allowed), or a number starting `1800` or `1860`.

## 3. Senders

**RULE-10. Sender kinds.** After trimming spaces:

| Kind | Rule |
|---|---|
| `UNKNOWN` | empty or hidden |
| `BUSINESS_HEADER` | two letters, hyphen, a code of 3 to 11 letters or digits, then optionally a hyphen and `P`, `S`, `T` or `G` |
| `SHORT_CODE` | digits only (a leading `+` and separators ignored), 8 or fewer (Proposed) |
| `PHONE_NUMBER` | digits only, 9 or more, same separators |
| `UNRECOGNISED_HEADER` | anything else |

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

**RULE-14. Brand match.** A brand name or logo is shown only when the whole sender is a `BUSINESS_HEADER` and its code equals a code in our bundled list exactly, letter case included (Proposed). The prefix and ending do not choose the brand. A `PHONE_NUMBER`, `SHORT_CODE`, `UNRECOGNISED_HEADER` or `UNKNOWN` sender never gets a brand, whatever the text says. No look-alike matching. Without a match: initials. A logo is shipped only with a recorded source and terms (Proposed).

The bundled list holds a code, brand name, source and default category per entry. Entries are recorded one by one with a source; the regulator's header list is not bundled (Proposed).

## 4. Order of decisions

**RULE-15.** Steps 1 to 7 decide the placement; if none matches, it is `INBOX`. Steps 8 to 24 decide the category. In each group the first match wins, and both groups always run.

The stored reason is the placement step's when steps 1 to 7 matched, otherwise the category step's. Steps 3 and 4 count as matched only when they actually held a message back from Spam. The quoted sentence is shown in "Why is this here?"; `{…}` is filled from the message.

1. `USER_BLOCKED_SENDER`: the sender is on the `BLOCKED` list. Placement `BLOCKED`. "You blocked {sender}."
2. `USER_MARKED_SPAM`: you marked this message as spam and it has no code (RULE-63). `SPAM`. "Mark as spam" never moves a message that has a code; it stays in the inbox. A later "Not spam" cancels the mark. "You marked this as spam."
3. `USER_NOT_SPAM`: you chose "Not spam" for this message, later than any spam mark or spam rule that matches it, or for its sender, which counts against steps 6 and 7 only; and a step it counts against would have matched if you had not said so. `INBOX`. "You said this is not spam."
4. `USER_TRUSTED_SENDER`: the sender is on the `TRUSTED` list, and step 5, 6 or 7 would have matched if you did not trust it. `INBOX`. "You trust {sender}."
5. `USER_SPAM_RULE`: one of your spam rules matches (section 9). A rule never matches a message with a code (RULE-63). `SPAM`. "It matches your spam rule “{rule}”."
6. `SPAM_SCAM_PATTERN`: automatic spam, scam patterns (section 8). `SPAM`. "It came from an unknown number and {found}, like a known scam."
7. `SPAM_BULK_NUMBER`: automatic spam, bulk patterns (section 8). `SPAM`. "It came from an unknown number and sells {thing}."
8. `USER_MOVED_MESSAGE`: you moved this message. That category. "You moved this message here."
9. `USER_MOVED_SENDER`: you chose "Also move future messages" for this sender, and the choice was in force when the message arrived. That category. "You chose {category} for messages from {sender}."
10. `SORTING_FAILED`: the rules stopped with an error or ran out of time (section 13). `GENERAL`. "It could not be sorted, so it is shown in All."
11. `SAVED_CONTACT`: the sender is a saved contact. `PEOPLE`. "{name} is in your contacts."
12. `OTP_FOUND`: a code was found (section 5). `OTP`. "It has a one-time code next to the words “{words}”."
13. `REFUND_UPDATE`: refund wording (RULE-29). `ORDERS`. "It says “{word}” about a refund."
14. `MONEY_MOVED`: money left or reached an account (RULE-27). `MONEY`. "It says “{word}” and has an amount."
15. `BILL_DUE`: a bill, instalment or recharge is due (RULE-28). `MONEY`. "It says “{word}” about a {bill}."
16. `TRAVEL_UPDATE`: a ticket or journey (RULE-30). `ORDERS`. "It is about a journey: it has “{word}”."
17. `DELIVERY_UPDATE`: a parcel on its way or delivered (RULE-31). `ORDERS`. "It is about a delivery: it says “{words}”."
18. `ORDER_UPDATE`: an order, booking or appointment (RULE-32). `ORDERS`. "It is about an order or booking: it says “{words}”."
19. `ENDING_GOVERNMENT`: the sender ends in `-G`. `GENERAL`. "The sender ends in -G, used for government messages."
20. `ENDING_PROMOTIONAL`: the sender ends in `-P`. `OFFERS`. "The sender ends in -P, used for promotions."
21. `OFFER_WORDS`: offer wording (RULE-33), sender not a `PHONE_NUMBER` (Proposed), and no movement word with an amount. `OFFERS`. "It says “{words}”, which is offer wording."
22. `SENDER_IN_LIST`: the sender's code is in our list (RULE-14). The listed category. "The sender code {code} belongs to {brand} in our list."
23. `PERSON_NUMBER`: the sender is a `PHONE_NUMBER`. `PEOPLE`. "It came from a phone number."
24. `NOTHING_MATCHED`: everything else. `GENERAL`. "No rule matched, so it is shown in All."

**RULE-16.** Under `-P`, steps 12 to 14 apply as written. Steps 15 to 18 also need a reference: for step 15 both an amount and a due date; for steps 16 to 18 a reference number: a word of 4 or more letters and digits, at least 3 of them digits, directly after `order`, `booking`, `tracking`, `awb`, `pnr` or `ऑर्डर`, with or without `id`, `no`, `number`, `#` or `:` (Proposed).

## 5. Codes

**RULE-17. Quick check.** A new message is checked for a code before full sorting, so that the alert is not delayed. The quick check uses only the sender text and the body, by the same code rules and on the same part of the text as full sorting (RULE-52), so both find the same codes. It does not wait for full sorting, a database migration, an import, the contacts, the sender list, your decisions or the network. It also picks the alert's channel, from what is already in memory (`ALERT-4` in the [requirements](requirements-v1.md)) (Proposed). Its time on real phones is to be proven in Phase 2. Whether to alert at all is in the [requirements](requirements-v1.md).

**RULE-18. Code words.**

| Strength | Words |
|---|---|
| Strong | `otp`, `one time password`, `one-time password`, `one time pin`, `verification code`, `security code`, `login code`, `passcode`, `ओटीपी`, `वन टाइम पासवर्ड`, `सत्यापन कोड` |
| Weak: needs a use word anywhere, unless a direct form (RULE-58) applies | `code`, `pin`, `password`, `कोड`, `पिन`, `पासवर्ड` |
| Use words | `use`, `enter`, `share`, `valid`, `expires`, `login`, `log in`, `sign in`, `verify`, `डाल~`, `दर्ज`, `साझा`, `बता~`, `मान्य`, `लॉगिन`, `daal~`, `dal~`, `bata~` |

**RULE-58. Direct forms.** These are enough alone. `…` is up to 3 words, `N` the code, and "code" also stands for `pin`, `password` and `otp`.

| Language | Forms |
|---|---|
| English | `N is your … code`; `your … code … is N` (all in one sentence, with up to 3 words before the code word and up to 6 after it; `pin code` is a postal code and is not matched); `use N to` or `enter N to` followed by `verify`, `log in`, `login`, `sign in`, `confirm` or `continue`; `use` or `enter`, then `code`, `otp` or `pin`, then `N to`, with any verb, unless the message has an offer signal (a percentage, an amount with `off`, `coupon`, `cashback` or `discount`); `pickup code N`, `delivery code N`, `collection code N` |
| Hindi | `आपका … कोड N है`; `N आपका … कोड है`; `सत्यापन के लिए N दर्ज {karein}`; `डिलीवरी कोड N`, `पिकअप कोड N` |
| Hinglish | `aapka … code N hai`; `N aapka … code hai`; `verify karne ke liye N daal~`, `login karne ke liye N dal~`; `delivery code N`, `pickup code N` |

A direct form does not apply when the word before `code` is `pin`, `postal`, `zip`, `area`, `promo`, `coupon`, `offer`, `discount`, `referral`, `employee`, `customer`, `student`, `product`, `branch` or `error`.

**RULE-19. What can be a code.** A run of 4 to 8 digits, also written in two equal halves (`482 915`, `4829-1573`), or after a prefix of 1 to 3 capitals and a hyphen (`G-482915`, the code is the digits). With a strong word or a direct form, also 5 to 8 capital letters and digits with at least two digits, read on the original text.

A number is a code when it survives the exclusions below and:
- it is in a direct form; or
- it is within 8 words of a code word (with a use word, for a weak one); or
- there is a strong word and no number passes the two tests above: then the nearest surviving number anywhere in the message.

It is never a code when it is:
- part of an amount (currency marker next to it, a comma group, a decimal, or after `debited by` and the like);
- part of a date, a time or a percentage (`27-12-2026`; a year from 1900 to 2099 next to a month or after `year`);
- directly before a time unit (`seconds`, `sec`, `minutes`, `mins`, `min`, `hours`, `hrs`, `days`, `सेकंड`, `मिनट`, `घंटे`, `दिन`);
- directly after `block`, `call`, `dial`, `sms` or `to`;
- a masked or last-digits number: a word starting `xx` or `**` (`XX1234`), or a number after `xx`, `**` or `ending`;
- directly after `account`, `a/c`, `acct`, `card` or `खाता`, with or without `no`, `number` or `id`. With a strong word this does not apply across `:` or `is`;
- directly after `order`, `ref`, `txn`, `booking`, `application`, `ticket`, `invoice` or `ऑर्डर` with `id`, `no`, `number` or `#` (also with `:`);
- a number directly after one of those words without `id`, `no`, `number` or `#` is never a code when another candidate remains. When it is the only one, it is a code only if a strong word stands before that word in the same sentence, and either the word is `txn` or a `:` follows it;
- directly after `pnr`, `awb` or `tracking`, with or without `id`, `no`, `number`, `#` or `:`;
- after `pin code`;
- part of a link or a call-back number;
- a `promo code`, `coupon code` or `offer code`; or the message has offer wording, no strong word and no direct form.

**Warnings about codes.** A code word within 3 words after `never share`, `do not share` or `don't share`, or within 3 words before `साझा न {karein}`, `साझा ना {karein}`, `किसी को न बता~`, `किसी को मत बता~`, `kisi ko na bata~`, `kisi ko mat bata~`, `share na {karein}` or `share mat {karein}`, is only a warning. It does not count as a strong word, and makes no number a code unless the number stands directly after it (also after `is`, `:` or `है`), or after a `:` later in the same sentence. So `482915 is your OTP. Do not share it`, `Do not share OTP 482915` and `Do not share this code with anyone: 482915` have a code; `Never share your OTP` does not.

**RULE-63. Protected as a code.** A message is protected when it has a code, or a strong code word (RULE-18) that is not only a warning, even if no number can be read (Proposed). Wherever a rule about Spam, muting or the alert says a message "has a code", it means a protected message. Without a readable code the message alerts on the codes channel but gets no Copy, no `CODE` tag and no `OTP` category. So `OTP for order 4821` is protected and offers no code.

**RULE-20. Several codes.** All that pass are kept, each with the words before it so they can be told apart. The order: a code from a direct form; then one directly after `is`, `:`, `है` or `hai` in a sentence with a strong word; then the one nearest a code word; then the order in the text. The alert offers the first two (`OTP-3` in the [requirements](requirements-v1.md)). "Copy codes automatically" copies only the first.

**RULE-21. How long Copy stays.**
- Stated in the message: `valid for N minutes` (also `valid for the next N`, `valid upto N`, `valid up to N`; units `min`, `mins`, `minutes`, `seconds`, `hours`), `expires in N`, `N मिनट के लिए मान्य`, `N मिनट तक वैध`, `N minute tak valid`, counted from arrival; or `valid till HH:MM`, the first such time after arrival. After it, Copy becomes the grey "Expired at …" tag ([handoff](../design/handoff.md#behaviour)).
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

## 6. Categories

The order in section 4 decides. This section gives the words and examples.

**RULE-22. `OTP`.** A message with a code (section 5) from anyone who is not a saved contact. A saved contact's message stays in People and still gets Copy (Proposed).

**RULE-23. `PEOPLE`.** Saved contacts, and phone numbers whose text matches none of steps 12 to 18. Not: a ticket, bank alert or delivery notice sent from a phone number by someone who is not a contact.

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

**RULE-26. `ORDERS`.** Orders, deliveries, refunds, bookings, appointments and trips. Trips and bookings belong here (Proposed). Not: "your cart is waiting" or "order now".

| Language | Message | Reason |
|---|---|---|
| English | `Your Kartly parcel is out for delivery and will arrive today by 7 pm.` | `DELIVERY_UPDATE` |
| Hindi | `आपका ऑर्डर 7714 डिलीवर कर दिया गया है।` | `DELIVERY_UPDATE` |
| Hinglish | `Safar Rail: ticket confirm ho gaya, coach B2 seat 14, PNR 0000.` | `TRAVEL_UPDATE` |

**RULE-27. Money moved** needs all three:
1. a movement word: debit (`debited`, `spent`, `withdrawn`, `deducted`, `paid`, `transferred`, `swiped`, `charged`, `डेबिट`, `debit {hua}`, `debit ho {gaya}`, `कट{past}`, `कट {gaya}`, `kata`, `kati`, `kate hain`, `kat {gaya}`, `निकाल{past}`, `nikal{past}`, `भेज{past}`, `bhej{past}`, `भुगतान किया`, `भुगतान {hua}`; `sent` with the amount within 2 words; `dr` directly after an amount) or credit (`credited`, `received`, `deposited`, `क्रेडिट`, `credit {hua}`, `credit ho {gaya}`, `जमा`, `jama`, `प्राप्त`, `मिल{past}`, `mila`, `mili`, `mile hain`; `cr` directly after an amount);
2. an amount within 8 words of it;
3. an account word anywhere: `a/c`, `acct`, `account`, `card`, `bank`, `atm`, `upi`, `wallet`, `खाता`, `खाते`, `कार्ड`, `वॉलेट`, `khata`, `khate`, or a masked or last-digits number (`XX4821`, `**4821`, `ending 4821`).

It does not count when:
- in the same sentence, within 4 words before the movement word, there is `will be`, `to be`, `would be`, `get`, `up to`, `upto`, `win`, `earn` or `if`. Words after it do not count, so "If not you, call" changes nothing;
- the word directly after it, or after a `हो`, `ho`, `कर` or `kar` that follows it, is a future or a request: `{hoga}`, `{jayega}` or `{karein}`;
- the same sentence has `failed`, `declined`, `requested`, `विफल` or `fail ho` ("as requested" does not count, and neither does one of these after `if`);
- the sender is a `PHONE_NUMBER` and `I`, `I've`, `I have`, `we`, `hum`, `हम`, `maine` or `मैंने` comes before the movement word in the same sentence, or that sentence starts with `Sent`: that is a person talking, and such a movement raises no `SENDER_MISMATCH`. `we` does not count this way when the message has `dear customer`, `प्रिय ग्राहक` or `debited`;
- `received` is followed by `your request`, `your application`, `your order`, `your complaint`, `your query` or `your documents`.

The first movement word that counts sets debit or credit.

**RULE-28. Bill due** needs a bill word, a due word, and an amount or a date.
- Bill words: `bill`, `emi`, `instalment`, `installment`, `premium`, `loan`, `card`, `recharge`, `plan`, `subscription`, `mandate`, `fee`, `fees`, `rent`, `tax`, `बिल`, `किस्त`, `प्रीमियम`, `रिचार्ज`, `फ़ीस`, `kist`; and `कार्ड` within 3 words of `बकाया` or `देय`.
- Due words: `due` (not `due to`), `overdue`, `outstanding`, `last date`, `pay by`, `bill generated`, `bill is ready`, `bill ban {gaya}`, `बिल बन {gaya}`, `expires`, `expiring`, `ends soon`, `recharge before`, `will be debited`, `auto-debit`, `autopay`, `डेबिट {hoga}`, `debit {hoga}`, `debit ho {jayega}`, `कटेगा`, `कटेगी`, `कटेंगे`, `katega`, `katenge`, `कट {jayega}`, `kat {jayega}`, `देय`, `बकाया`, `अंतिम तारीख`, `आखिरी तारीख`, `aakhri tareekh`, `aakhri tarikh`, `akhri tarikh`, `समाप्त होने`, `समाप्त {hoga}`, `समाप्त हो {jayega}`, `खत्म {hoga}`, `खत्म हो`, `खत्म होने`, `khatam {hoga}`, `khatam ho`, `khatam hone`, `due hai`, `bhar {dein}`, `भर {dein}`.
- `expires`, `expiring` and `ends soon` do not count within 4 words of `offer`, `sale`, `discount` or `ऑफ़र`.
- For a `PHONE_NUMBER`, `khatam ho {gaya}` and `खत्म हो {gaya}` are not due words.
- It does not count with `cash on delivery`, `cod` or `pay on delivery`.

**RULE-29. Refund** needs a refund word (`refund`, `refunded`, `reversal`, `reversed`, `रिफंड`, `पैसे वापस`, `paise wapas`, `paisa wapas`) and either an amount or a progress word (`initiated`, `processed`, `complete`, `completed`, `issued`, `credited`, `शुरू`, `जमा`, `हो {gaya}`, `shuru`, `ho {gaya}`). "Money back guarantee" is not a refund. A refund word does not count when `if`, `in case`, `अगर`, `यदि` or `agar` stands before it in the same sentence; nor, in a message that already has a movement counted by RULE-27, when `will be`, `to be` or `would be` is within 4 words before it. So a debit that says "If failed, amount will be reversed" stays a debit.

**RULE-30. Travel** needs one of:
- `pnr`;
- `train`, `trains`, `flight`, `flights`, `ट्रेन~` or `फ़्लाइट` with a journey word (`ticket`, `tickets`, `booking`, `seat`, `seats`, `berth`, `boarding`, `departure`, `departs`, `platform`, `gate`, `check-in`, `delayed`, `cancelled`, `टिकट~`, `सीट~`, `प्लेटफ़ॉर्म`, `रवाना`);
- `bus`, `buses`, `cab`, `coach`, `बस`, `बसें` or `बसों` with `ticket`, `tickets`, `seat`, `seats`, `टिकट~` or `सीट~`;
- `ticket`, `tickets` or `टिकट~` with a seat number (`seat`, `seats` or `सीट~`, then optionally `no`, `number`, `नंबर`, `#` or `:`, then a word with a digit, such as `14` or `23A`); or with a time and `departs`, `departure`, `dep`, `boarding`, `प्रस्थान` or `रवाना`.

So `School bus cancelled tomorrow` is not travel.

**RULE-31. Delivery** needs one of: `out for delivery`, `delivered`, `shipped`, `dispatched`, `handed to`; `parcel`, `package`, `shipment`, `courier` or `order` with `arriving`, `arrive`, `on the way`, `at your door`, `at your gate`, `reached`; `डिलीवरी के लिए`, `डिलीवर`; `पार्सल` or `ऑर्डर` with `भेज दिया`, `भेज दी`, `भेज दिए`, `भेज{past} {gaya}`, `पहुंच~`, `रास्ते में`, `आएगा`, `आएगी`, `आएंगे`, `आ रहा`, `आ रही`, `आ रहे`; `delivery ke liye`, `deliver ho`, `deliver {hua}`, `deliver {hoga}`; or `parcel` or `order` with `bhej diya`, `bhej di`, `bhej{past} {gaya}`, `pahunch~`, `raaste me`, `raaste mein`, `raste me`, `raste mein`, `aa raha`, `aa rahi`, `aa rahe`, `aayega`, `aayegi`, `aayenge`.

**RULE-32. Order or booking** needs `order`, `orders`, `booking`, `appointment`, `reservation`, `ticket`, `tickets`, `ऑर्डर`, `बुकिंग`, `अपॉइंटमेंट` or `टिकट~` with `placed`, `confirmed`, `received`, `cancelled`, `scheduled`, `rescheduled`, `packed`, `return`, `pickup`, `booked`, `बुक`, `book {hua}`, `book ho`, `मिल {gaya}`, `पक्का`, `पक्की`, `पक्के`, `कन्फ़र्म`, `रद्द`, `confirm ho`, `confirm {hua}`, `cancel ho`, `cancel {hua}`, within 8 words. `बुक` or `book` followed by `{karein}` is an invitation and does not count. For a `PHONE_NUMBER`, `ticket`, `tickets` and `टिकट~` do not count here.

**RULE-33. `OFFERS`** wording is either of these:
- enough alone: `% off`, `discount`, `cashback`, `कैशबैक`, `coupon`, `promo code`, `buy 1 get 1`, `for the price of`, `flat` with an amount and `off`, `pre-approved`; `free`, `मुफ़्त` or `muft` within 4 words of `get`, `buy`, `पाएं`, `पाओ`, `पाइए`, `paayein`, `payein` or `pao`;
- needs a second promotion signal: `use code`, `offer`, `sale`, `deal`, `ऑफ़र`, `सेल`, `छूट`, `chhoot`, `chhut`. A signal is a percentage, an amount, `coupon`, `apply now`, `shop now`, `buy now`, `last day`, `ends today`, `today only`, `limited period`, `valid till`, `अभी खरीद~`, `आज आखिरी दिन` or `aaj aakhri din`.

`offer letter`, `job offer`, `offer you the`, `sale deed` and `offer code` are not offer wording. A message with a movement word and an amount never becomes `OFFERS` through offer words (step 21).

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

**RULE-35. Which amount.** The transaction amount is the one nearest the movement word that is not labelled as a balance or limit. Balance follows `balance`, `bal`, `avl bal`, `बैलेंस`, `शेष`. Available limit follows `available limit`, `avl lmt`, `avl limit`, `उपलब्ध सीमा`. If none is labelled, both are "Not found". A stated balance of Rs 0.00 is zero.

**RULE-36. Dates.** Day comes first (`02/01/26` is 2 January). Month names are read in English and Hindi. A date without a year takes the year that puts it closest to arrival. "Today", `आज` and `aaj` mean the day of arrival. `tomorrow` means the day after arrival. `कल` and `kal` mean tomorrow next to due or delivery words and yesterday next to a movement word; otherwise no date.
- Due date: the date next to a due word. Never used as the transaction date.
- Transaction date: a date in the text next to the movement word that is not a due date. If none or unclear, the arrival time, marked as such. The arrival time is always kept.
- Expected delivery: a date or time next to delivery wording. Never invented.

**RULE-37. Payee.** For a debit, the name after `to`, `at` or `towards`; for a credit, after `from`. In Hindi and Hinglish, the name just before `को`, `से`, `ko` or `se`. It ends at punctuation, a date, `on`, `ref`, `balance` or `avl`. It is "Unknown" when nothing is left; it has only digits or symbols; it is longer than 40 characters; or it contains a link, a phone number, or a word such as `your`, `available`, `balance`, `account`, `a/c`, `खाते`, `आपके`. Never show a fragment.

**RULE-38. Tags.** The row shows at most one. A warning wins over any tag. Otherwise the first that applies: `CODE`, `REFUND`, `DEBIT`, `CREDIT`, `DUE`, `DELIVERY`, `TRAVEL`, `GOVERNMENT`, `OFFER`. `CODE` follows a found code; `GOVERNMENT` only the `-G` ending; `OFFER` the `OFFERS` category; the others follow steps 13 to 17.

**RULE-39. Delivery and due wording** follows ["Dates in tags" in the handoff](../design/handoff.md#dates-in-tags). The result stores dates and facts, not words. "Delivered" is set only when the message says so. In version 1 the delivery tag reads one message only (Proposed).

## 8. Automatic spam and warnings

**RULE-40. Automatic spam** is allowed only when all of these are true (Proposed). For 2 and 3 the check is wider than for showing a contact's name: a number with the same last 10 digits also counts as that contact, or as written to.
1. the sender is a `PHONE_NUMBER`;
2. it is known not to be a saved contact;
3. it is known that you never wrote to it;
4. it is not trusted, and you have not said "Not spam" for one of its messages (Proposed);
5. the message has no code (RULE-63);
6. a pattern below matches.

"Not known" for 2 or 3 (for example, no contacts permission) means no automatic spam.

It can therefore never put in Spam: any `BUSINESS_HEADER` with any ending or none; any government sender; a short code, unrecognised or empty sender; a saved contact; a number you wrote to; a trusted sender; a message with a code. Language or script is never a reason.

Scam patterns (`SPAM_SCAM_PATTERN`):

| Id | All of these |
|---|---|
| SCAM-1 account threat | `your`, `aapka`, `aapki`, `आपका` or `आपकी`, then within 2 words `account`, `a/c`, `card`, `kyc`, `sim`, `wallet`, `खाता`, `केवाईसी` or `khata`; then, in the same sentence, either within 5 words after that `blocked`, `suspended`, `deactivated`, `frozen`, `ब्लॉक` or `block ho` (for `kyc` also `expire`, `expired`), or within 3 words after it `बंद हो`, `बंद कर`, `बंद {hoga}`, `बंद {wala}`, `band ho`, `band {hoga}` or `band {wala}`; not with "as requested"; and a link or call-back number |
| SCAM-2 power cut | `electricity`, `power`, `बिजली` or `bijli`; disconnection wording (`disconnected`, `disconnection`, `will be cut`, `कट {jayega}`, `कटेगी`, `काट दी`, `काट दिया`, `kat {jayega}`, `kaat di`, `kaat diya`); unpaid or not-updated wording (`not paid`, `unpaid`, `not updated`, `previous month bill`, `pending bill`, `बकाया`, `जमा नहीं`, `अपडेट नहीं`, `jama nahi`, `update nahi`); and a call-back number or link |
| SCAM-3 prize | `you won`, `you have won`, `your number has won`, `lottery`, `lucky draw`, `आपने जीत{past}`, `aapne jeet{past}`, `लॉटरी`; an amount; and `claim`, `क्लेम` or a link |
| SCAM-4 easy money | `earn`, `kamao`, `kamaye`, `kamayein`, `kamaiye`, `कमाएं`, `कमाओ` or `कमाइए` with an amount within 6 words (not after `i`, `we`, `he`, `she` or `they`); and `daily`, `per day`, `a day`, `रोज़`, `roz`, `part time`, `work from home`, `घर बैठे` or `ghar baithe`; and a link or call-back number |
| SCAM-5 app file | a link whose path ends in `.apk` |

Bulk patterns (`SPAM_BULK_NUMBER`), each also needing a link or call-back number:

| Id | All of these |
|---|---|
| BULK-1 betting | `rummy`, `casino`, `betting`, `satta`, `teen patti`, `सट्टा`, `रमी`; and `bonus`, `बोनस`, `win cash` or `win` with an amount |
| BULK-2 loans and cards | `instant loan`, `instant personal loan`, `pre-approved loan`, `pre-approved personal loan`, `pre-approved credit card`, `तुरंत लोन`, `turant loan`; and `apply now`, `अभी अप्लाई`, `apply karein` or a link |
| BULK-3 property | `plot`, `flat`, `bhk`, `villa`, `प्लॉट`, `फ़्लैट` (singular or plural); sale wording (`flats for sale`, `plots for sale`, `villas for sale`, `booking open`, `bookings open`, `booking chalu`, `बुकिंग शुरू`, `बिक्री शुरू`); and an amount |

For the reason sentence, `{found}` is "warns that your account will stop" (SCAM-1), "warns that your power will be cut" (SCAM-2), "says you won a prize" (SCAM-3), "promises easy money" (SCAM-4) or "links to an app file" (SCAM-5). `{thing}` is "betting", "loans or cards" or "property". Unless a row says otherwise, its words may be anywhere in the message. The patterns are narrow on purpose: missing a spam message is better than hiding a real one. A forward from an unknown number can match; it stays in Spam, never deleted, until you say "Not spam".

Ordinary phone numbers that must stay out of Spam (each assumes no contact and no earlier reply):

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

The limit of this guard: a message from an ordinary number that threatens your account and gives a link or number is treated as a scam even when it says it is a bank. Registered senders are required for commercial messages ([TRAI regulation](https://trai.gov.in/sites/default/files/2026-11/CR_10112026.pdf), regulation 3), but small shops and schools do text from mobile numbers, so a pattern can be wrong.

A spam match, for contrast: `आपका खाता आज बंद हो जाएगा। अपडेट करें: nila-bank.example/kyc` from an unknown number matches SCAM-1.

**RULE-60. Spam and alerts.** The alert goes out before full sorting. If full sorting then finds automatic spam, or a match with one of your word rules, the alert already shown is updated without sound to say the message moved to Spam; it is not withdrawn (Proposed). A count shows on Spam in More, and messages stay until you delete them (Proposed). The rest of alert behaviour is in the [requirements](requirements-v1.md). In version 1 spam is only sorted on the phone; nothing is sent anywhere (Proposed).

**RULE-41. `SENDER_MISMATCH`.** The sender is a `PHONE_NUMBER`, not a saved contact, you never wrote to it, and one of:
- an institution phrase (`dear customer`, `your bank`, `your a/c`, `your account`, `your card`, `your kyc`, `प्रिय ग्राहक`, `आपका खाता`, `aapka account`, `aapka khata`) with a link, a movement counted by RULE-27, a request for a secret (`otp`, `pin`, `cvv`, `password` within 4 words of `share`, `send`, `tell`, `भेज~`, `बता~`, `bata~`), or a threat word from SCAM-1;
- a brand name from our list with a link or a request for a `pin`, `cvv`, `password` or card number.

**RULE-42. `SUSPICIOUS_LINK`.** The message has a link and one of:
- `SENDER_MISMATCH` applies, or a scam or bulk pattern matches;
- the address is a bare IP number, has `@` before the host, mixes scripts, or uses `xn--`;
- the path ends in `.apk`;
- it uses a link shortener from our list and the sender is not a `BUSINESS_HEADER` or a saved contact.

Registered senders' links are checked by operators under a [TRAI direction](https://trai.gov.in/sites/default/files/2024-09/Direction_30082024_0.pdf); that does not make a link safe, and no message is ever called safe.

**RULE-43. What warnings do.** A warning never moves or hides a message, and trusted senders still get warnings. In a message with a warning or in Spam, links and numbers cannot be tapped, and the app never offers to call, message, open or block using a number or link taken from the message. Help text comes from our own lists and may mention 1930, the [cybercrime helpline](https://sancharsaathi.gov.in/sfc/) for money lost to fraud.

## 9. Your spam rules

**RULE-44.** A rule is either:
- **a sender**: a business sender (RULE-61), a phone number, or another sender text, never an empty or hidden one. It catches every message from it that has no code (RULE-63);
- **words**: one or more words or phrases, matched as in RULE-5 and RULE-6, any one being enough. A word rule also skips money movements and `-G` senders.

No spam rule or spam mark ever moves a message with a code (RULE-63); only `BLOCKED` covers codes (Proposed). "Mark as spam" on a chat marks its messages that have no code and adds a sender rule that you can see and remove, so later messages without a code go to Spam. Messages with a code stay in the inbox.

A trusted sender is never caught by any rule (Proposed). Between "Not spam" and a spam rule, the later choice wins; making a sender rule does not clear an earlier "Not spam": one older than the spam mark or rule is ignored while that stands, and counts again after Undo or once it is removed. "Not spam" on a message also removes your sender rule for that sender, and stops automatic spam for it from then on (Proposed). It does not stop your own word rules: to do that, trust the sender or change the rule. In a group chat "Not spam" covers only the messages chosen. A sender cannot be both blocked and trusted; the later choice replaces the earlier.

**RULE-45. Test a rule.** You can type or paste a sample message, with an optional sender, and see whether the rule catches it and why, including when the code guard (any rule) or the money or government guard (word rules) stops it. The sample is not saved or sent.

## 10. Lists and muting

`BLOCKED` messages are kept, listed under Blocked and not alerted. `TRUSTED` stops Spam, not warnings. `MUTED` changes no sorting result: no sound, but a code (RULE-63) still alerts.

## 11. Corrections

**RULE-46.** "Why is this here?" moves one message. "Also move future messages" is off until ticked; ticked, it also stores a choice for the sender that applies to later messages (Proposed). It does not move older ones, and a later choice for the same sender does not change what messages got under the earlier one. A message moved to OTPs by hand is never binned by "Delete old codes", which needs a code that was read.

**RULE-47.** A correction changes the category only, never the code, amount, warnings or alert for a code. It survives every rule update.

**RULE-48. Conflicts.** A block beats everything. Between "Not spam" and a spam mark or spam rule, the later one wins, for that message. For its sender, "Not spam" stops automatic spam only. For every other choice, one made for a message beats one made for its sender, and between two for the same message the later one wins; between two for the same sender, the one in force when the message arrived.

**RULE-61. Same sender.** In every list, correction, trust and sender rule, a business sender is the code together with its ending, without the two operator letters, ignoring letter case (Proposed). So `NILABK-P` and `NILABK-T` are two senders: blocking promotions does not block codes. An older name without an ending is its own sender. The sender kind is part of the identity, so `AX-650001` and the short code `650001` are two senders. An empty or hidden sender has no identity: it cannot be blocked, trusted, muted or given a rule or a stored category; only single messages can be marked or moved. Brand match still uses the code alone (RULE-14). Matching and storage are in the [data model](data-model.md).

## 12. Rule version

**RULE-49.** A whole number that goes up whenever rules, word lists, patterns, the sender list, the brand list or the order could give a different result.

**RULE-50.** When it goes up, derived results with an older number are worked out again, in batches; the old result shows until replaced. Saving or deleting a contact re-sorts that sender's messages; the app notices it when it is opened.

**RULE-51.** Sorting again, after a rule update, a contact change or a restore, never changes message text or your decisions, never alerts again, and never moves an already sorted message from `INBOX` into `SPAM`; it may move one out (Proposed). This holds for your own spam rules too: a message protected as a code (RULE-63) stays protected even if newer rules no longer find the code. Only something you do yourself can move it. If the earlier results were lost, see the [data model](data-model.md#rebuild-after-a-rule-update-data-24-rebuild).

## 13. Hostile and broken input

**RULE-52.** The quick check and full sorting read the first 4,000 characters (Proposed). A longer text is cut back to the last space before that point, so a number is never cut in half, and nothing from the last 200 characters of an unfinished last sentence is offered as a code, because the words that would rule it out may be missing. What comes after the cut is not checked for codes. The whole message is kept, shown and searchable.

**RULE-53.** Broken characters are replaced in the working copy and never cause an error. An empty body, unreadable sender or unfamiliar script ends at `NOTHING_MATCHED` or the step its sender gives.

**RULE-54.** Full sorting has a time limit of 200 ms per message (Proposed, to be proven in Phase 2), and patterns must run in time proportional to the text. On a time-out or any error: `GENERAL`, `SORTING_FAILED`, placement `INBOX` unless your own decision says otherwise, and a code already found by the quick check is kept. If it was the quick check that failed and full sorting finds a code, the alert follows the [data model](data-model.md#sms-steps-data-16). It is tried again at the next rule version, not in a loop. Errors never contain message text.

## 14. Measuring sorting

**RULE-55.** Two sets of made-up messages, each with the expected result, in English, Hindi and Hinglish:
- **practice set**: may be read while writing rules;
- **held-out set**: not read while writing rules. A message opened to fix a rule moves to the practice set and a new one replaces it.

**RULE-56.** For each category and language, count **wrong** (given this category but expected another) and **missed** (expected this category but given another). Count codes, amounts, payees, dates, spam and warnings separately. A code counts as right only if it is the whole expected code; a message with two codes counts twice. The first run of the finished rules is saved as the baseline, for each set apart; "must not rise" in RULE-57 means the count is not above the baseline of the last release. Each message states whether the sender is a saved contact and whether the person ever wrote to it. Labels for how long a code is valid and for the kind of warning are added with the code that reads them. The output shows counts and ids, never message text.

**RULE-57.** Mistakes, worst first:

| Rank | Mistake | Release limit (Proposed) |
|---|---|---|
| 1 | a message that must not be spam put in Spam | none allowed, in either set |
| 2 | a real code missed, or the wrong number offered | none in the practice set |
| 3 | a real money, delivery or personal message put in Offers, where alerts are silent | counted, must not rise |
| 4 | a wrong amount, payee or date shown (worse than "Unknown") | counted, must not rise |
| 5 | a brand or tag that is wrong | brands: none allowed |
| 6 | other wrong category | counted |
| 7 | fell to `GENERAL` | counted; the least harm |

## Proposed, not settled

| Rule | Proposed |
|---|---|
| RULE-1 | a sent message is `PEOPLE` with no reason |
| RULE-10 | 8 or fewer digits is a short code |
| RULE-14 | brand codes match letter case exactly; logos only with recorded source and terms; sender list recorded entry by entry, regulator's list not bundled |
| step 21 | offer wording does not move a phone number's message to Offers |
| RULE-16 | under `-P`, bills, trips, deliveries and orders need a reference |
| RULE-17 | quick check picks the alert's channel |
| RULE-63 | a clear code word protects a message without a readable code |
| RULE-21 | no stated validity: Copy for 24 hours, then a plain "Code" tag |
| RULE-22 | a code from a saved contact stays in People |
| RULE-26 | trips and bookings are in Orders |
| RULE-39 | delivery tag reads one message only |
| RULE-40 | automatic spam is on, limited as written; spam is kept and sorted on the phone only; "Not spam" stops it for that sender |
| RULE-44 | no spam rule or mark moves a code; word rules also skip money movements and government senders; trusted senders skip all rules |
| RULE-46 | a correction moves one message unless ticked |
| RULE-60 | a shown alert is updated silently when the message is found to be spam |
| RULE-61 | business sender identity is the code with its ending |
| RULE-51 | re-sorting never moves a message into Spam |
| RULE-52 | the quick check and full sorting read 4,000 characters |
| RULE-54 | 200 ms per message |
| RULE-57 | release limits |

Whether a list called "Spam" on the phone is affected by the regulator's [rule on spam-marking apps](https://trai.gov.in/sites/default/files/2026-11/CR_10112026.pdf) (regulation 34A) needs a legal reading.
