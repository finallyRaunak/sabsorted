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
| Saved contact | yes, no, or not known (no contacts permission, or not read yet) |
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

**RULE-5. Working copy.** Rules read a copy of the body; the stored message is never changed. In the copy: Unicode is normalised (NFC); Latin letters are lower-cased; Devanagari digits `०`–`९` become `0`–`9`; the nukta is removed (`फ़` equals `फ`); zero-width, control and text-direction characters are removed; runs of spaces and line breaks become one space. Word lists are prepared the same way.

**RULE-6. Words.** A word is a run of letters, combining marks and digits. Listed words match whole words only (`due` does not match `overdue`; list both where both are meant). "Within N words" means at most N words between, on either side.

**RULE-7. English, Hindi and Hinglish** lists are always all applied, to every message. The language or script of a message is never itself a signal.

**RULE-8. Amounts.** An amount is a number with a currency marker before or after it (`rs`, `rs.`, `inr`, `₹`, `rupees`, `rupaye`, `रु`, `रुपये`, `रुपए`) or followed by `/-`. Indian grouping (`1,24,500.75`), international grouping and no grouping are read. `lakh`, `lac`, `लाख` multiply by 100,000; `crore`, `करोड़` by 10,000,000. `Cr` or `Dr` after an amount means credit or debit, not crore. Amounts are kept in paise.

**RULE-9. Links and numbers.** A link is text with `http://`, `https://`, `www.`, or a domain name with a known ending, with or without a path. A call-back number is a run of 10 or more digits (spaces, hyphens and `+` allowed), or a number starting `1800` or `1860`.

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
2. `USER_MARKED_SPAM`: you put this message, or this sender, in Spam. `SPAM`. A later "Not spam" cancels it. "You marked this as spam."
3. `USER_NOT_SPAM`: you chose "Not spam" for this message or sender, and step 5, 6 or 7 would have matched. `INBOX`. "You said this is not spam."
4. `USER_TRUSTED_SENDER`: the sender is on the `TRUSTED` list, and step 5, 6 or 7 would have matched. `INBOX`. "You trust {sender}."
5. `USER_SPAM_RULE`: one of your spam rules matches (section 9). `SPAM`. "It matches your spam rule “{rule}”."
6. `SPAM_SCAM_PATTERN`: automatic spam, scam patterns (section 8). `SPAM`. "It came from an unknown number and {found}, like a known scam."
7. `SPAM_BULK_NUMBER`: automatic spam, bulk patterns (section 8). `SPAM`. "It came from an unknown number and sells {thing}."
8. `USER_MOVED_MESSAGE`: you moved this message. That category. "You moved this message here."
9. `USER_MOVED_SENDER`: you chose "Also move future messages" for this sender. That category. "You chose {category} for messages from {sender}."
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
21. `OFFER_WORDS`: offer wording (RULE-33), sender not a `PHONE_NUMBER` (Proposed). `OFFERS`. "It says “{words}”, which is offer wording."
22. `SENDER_IN_LIST`: the sender's code is in our list (RULE-14). The listed category. "The sender code {code} belongs to {brand} in our list."
23. `PERSON_NUMBER`: the sender is a `PHONE_NUMBER`. `PEOPLE`. "It came from a phone number."
24. `NOTHING_MATCHED`: everything else. `GENERAL`. "No rule matched, so it is shown in All."

**RULE-16.** Under `-P`, steps 12 to 14 apply as written. Steps 15 to 18 also need a reference: for step 15 both an amount and a due date; for steps 16 to 18 an order, booking, tracking or PNR number (Proposed).

## 5. Codes

**RULE-17. Quick check.** A new message is checked for a code before full sorting, so that the alert is not delayed. The quick check uses only the sender text and the first 2,000 characters of the body (Proposed). It does not wait for full sorting, a database migration, an import, the contacts, the sender list, your decisions or the network. Full sorting uses the same code rules and gives the same codes. Its time on real phones is to be proven in Phase 2. Whether to alert at all is in the [requirements](requirements-v1.md).

**RULE-18. Code words.**

| Strength | Words |
|---|---|
| Strong: enough alone | `otp`, `one time password`, `one-time password`, `one time pin`, `verification code`, `verification`, `security code`, `login code`, `passcode`, `ओटीपी`, `वन टाइम पासवर्ड`, `सत्यापन कोड` |
| Weak: also needs a use word anywhere | `code`, `pin`, `password`, `कोड`, `पिन`, `पासवर्ड` |
| Use words | `use`, `enter`, `share`, `valid`, `expires`, `login`, `log in`, `sign in`, `verify`, `डालें`, `दर्ज`, `साझा`, `बताएं`, `मान्य`, `लॉगिन`, `daalein`, `dalein`, `batayein`, `batana` |

**RULE-19. What can be a code.** A run of 4 to 8 digits, also written in two equal halves (`482 915`, `4829-1573`). With a strong word, also 5 to 8 capital letters and digits with at least two digits. It must be within 8 words of a code word.

It is never a code when it is:
- part of an amount (currency marker next to it, a comma group or a decimal);
- part of a date, a time or a percentage (`27-12-2026`; a year from 1900 to 2099 next to a month or after `year`);
- right after `a/c`, `account`, `card`, `ending`, `xx`, `order`, `ref`, `txn`, `pnr`, `awb`, `tracking`, `pin code`, `खाता`, `ऑर्डर`;
- part of a link or a call-back number;
- a `promo code`, `coupon code` or `offer code`; or the message has offer wording and no strong word.

A warning such as "never share your OTP" with no number gives no code.

**RULE-20. Several codes.** All that pass are kept, in the order they appear, each with the words before it so they can be told apart. The first one is offered in the alert.

**RULE-21. How long Copy stays.**
- Stated in the message: `valid for N minutes` (or `mins`, `seconds`, `hours`), `expires in N`, `N मिनट के लिए मान्य`, `N मिनट तक वैध`, `N minute tak valid`, counted from arrival; or `valid till HH:MM`, the first such time after arrival.
- Not stated: 30 minutes from arrival; for a code with delivery wording, until the end of that day (Proposed).

After the time, Copy becomes the grey expired tag ([handoff](../design/handoff.md#behaviour)). The result records whether the time was stated or assumed, and no text says the message gave a time when it did not. The code stays readable in the message.

Examples:

| Message | Codes | Why |
|---|---|---|
| `739204 is the OTP to pay Rs 1,240.00 at Green Leaf Cafe. Valid for 5 minutes.` | 739204 | 1,240.00 is an amount |
| `Kartly login code 482 915. Do not share it.` | 482915 | `login code` is strong; the two halves are one code |
| `आपका ओटीपी ४८२९१५ है। १० मिनट के लिए मान्य।` | 482915 | Devanagari digits read; valid 10 minutes |
| `Aapka Safar Rail OTP 5521 hai, kisi ko na batayein.` | 5521 | Hinglish |
| `Pickup code 3812 and delivery OTP 9047 for your parcel.` | 3812, 9047 | two codes |
| `Order 482915 placed on 27-12-2026.` | none | order number and date |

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
1. a movement word: debit (`debited`, `spent`, `withdrawn`, `deducted`, `paid`, `sent`, `transferred`, `dr`, `डेबिट`, `कटे`, `कट गए`, `निकाले`, `भेजे`, `भुगतान किया`, `kate`, `kat gaye`, `nikale`, `bheje`) or credit (`credited`, `received`, `deposited`, `cr`, `क्रेडिट`, `जमा`, `प्राप्त`, `jama`, `mila`, `mile`);
2. an amount within 8 words of it;
3. an account word anywhere: `a/c`, `acct`, `account`, `card`, `upi`, `wallet`, `खाता`, `खाते`, `कार्ड`, `वॉलेट`, `khata`, `khate`.

It does not count when, within 4 words before or after the movement word, there is `will be`, `to be`, `would be`, `get`, `up to`, `upto`, `win`, `earn`, `if`, `होगा`, `होंगे`, `जाएंगे`, `hoga`, `honge`, `jayega`, `milega`; or when the message says `failed`, `declined`, `requested`, `विफल`, `fail ho`. The first movement word in the text sets debit or credit.

**RULE-28. Bill due** needs a bill word, a due word, and an amount or a date.
- Bill words: `bill`, `emi`, `instalment`, `installment`, `premium`, `loan`, `card`, `recharge`, `plan`, `fee`, `fees`, `rent`, `tax`, `बिल`, `किस्त`, `प्रीमियम`, `रिचार्ज`, `फ़ीस`, `kist`.
- Due words: `due` (not `due to`), `overdue`, `outstanding`, `last date`, `pay by`, `bill generated`, `bill is ready`, `expires`, `expiring`, `ends soon`, `recharge before`, `देय`, `बकाया`, `अंतिम तारीख`, `आखिरी तारीख`, `समाप्त होने`, `due hai`, `bhar dein`, `khatam ho`.
- `expires`, `expiring` and `ends soon` do not count within 4 words of `offer`, `sale`, `discount` or `ऑफ़र`.
- It does not count with `cash on delivery`, `cod` or `pay on delivery`.

**RULE-29. Refund** needs a refund word (`refund`, `refunded`, `reversal`, `reversed`, `रिफंड`, `पैसे वापस`, `paise wapas`, `paisa wapas`) and either an amount or a progress word (`initiated`, `processed`, `complete`, `completed`, `issued`, `credited`, `शुरू`, `जमा`, `हो गया`, `shuru`, `ho gaya`). "Money back guarantee" is not a refund.

**RULE-30. Travel** needs `pnr`; or a travel word (`train`, `flight`, `bus`, `cab`, `coach`, `ट्रेन`, `फ़्लाइट`, `बस`) with a journey word (`ticket`, `booking`, `seat`, `berth`, `boarding`, `departure`, `departs`, `platform`, `gate`, `check-in`, `delayed`, `cancelled`, `टिकट`, `सीट`, `प्लेटफ़ॉर्म`, `रवाना`).

**RULE-31. Delivery** needs one of: `out for delivery`, `delivered`, `shipped`, `dispatched`, `handed to`; `parcel`, `package`, `shipment`, `courier` or `order` with `arriving`, `arrive`, `on the way`, `at your door`, `at your gate`, `reached`; `डिलीवरी के लिए`, `डिलीवर`, `भेज दिया`; `पार्सल` or `ऑर्डर` with `पहुँच`, `रास्ते में`, `आएगा`; `delivery ke liye`, `deliver ho`, or `parcel` or `order` with `pahunch`, `aa raha`, `aayega`.

**RULE-32. Order or booking** needs `order`, `booking`, `appointment`, `reservation`, `ऑर्डर`, `बुकिंग` or `अपॉइंटमेंट` with `placed`, `confirmed`, `received`, `cancelled`, `scheduled`, `rescheduled`, `packed`, `return`, `pickup`, `मिल गया`, `पक्का`, `कन्फ़र्म`, `रद्द`, `confirm ho`, `cancel ho`, within 8 words.

**RULE-33. `OFFERS`** wording: `% off`, `discount`, `sale`, `offer`, `cashback`, `coupon`, `promo code`, `use code`, `deal`, `flat` followed by an amount, `buy 1 get 1`, `for the price of`, `free` near `get` or `buy`, `pre-approved`, `apply now`, `limited period`, `ऑफ़र`, `छूट`, `सेल`, `कैशबैक`, `मुफ़्त`, `chhoot`, `chhut`, `muft`.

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
| `Get Rs 100 cashback credited to your wallet on your next order.` | `OFFERS` | `get` before `credited` |

## 7. Amounts, dates, payee and tags

**RULE-35. Which amount.** The transaction amount is the one nearest the movement word that is not labelled as a balance or limit. Balance follows `balance`, `bal`, `avl bal`, `बैलेंस`, `शेष`. Available limit follows `available limit`, `avl lmt`, `avl limit`, `उपलब्ध सीमा`. If none is labelled, both are "Not found". A stated balance of Rs 0.00 is zero.

**RULE-36. Dates.** Day comes first (`02/01/26` is 2 January). Month names are read in English and Hindi. A date without a year takes the year that puts it closest to arrival. "Today", `आज` and `aaj` mean the day of arrival. `कल` and `kal` mean tomorrow next to due or delivery words and yesterday next to a movement word; otherwise no date.
- Due date: the date next to a due word. Never used as the transaction date.
- Transaction date: a date in the text next to the movement word that is not a due date. If none or unclear, the arrival time, marked as such. The arrival time is always kept.
- Expected delivery: a date or time next to delivery wording. Never invented.

**RULE-37. Payee.** For a debit, the name after `to`, `at` or `towards`; for a credit, after `from`. In Hindi and Hinglish, the name just before `को`, `से`, `ko` or `se`. It ends at punctuation, a date, `on`, `ref`, `balance` or `avl`. It is "Unknown" when nothing is left; it has only digits or symbols; it is longer than 40 characters; or it contains a link, a phone number, or a word such as `your`, `available`, `balance`, `account`, `a/c`, `खाते`, `आपके`. Never show a fragment.

**RULE-38. Tags.** The row shows at most one. A warning wins over any tag. Otherwise the first that applies: `CODE`, `REFUND`, `DEBIT`, `CREDIT`, `DUE`, `DELIVERY`, `TRAVEL`, `GOVERNMENT`, `OFFER`. `CODE` follows a found code; `GOVERNMENT` only the `-G` ending; `OFFER` the `OFFERS` category; the others follow steps 13 to 17.

**RULE-39. Delivery and due wording** follows ["Dates in tags" in the handoff](../design/handoff.md#dates-in-tags). The result stores dates and facts, not words. "Delivered" is set only when the message says so. In version 1 the delivery tag reads one message only (Proposed).

## 8. Automatic spam and warnings

**RULE-40. Automatic spam** is allowed only when all of these are true (Proposed):
1. the sender is a `PHONE_NUMBER`;
2. it is known not to be a saved contact;
3. it is known that you never wrote to it;
4. it is not trusted, and you have not said "Not spam" for it;
5. the message has no code;
6. a pattern below matches.

"Not known" for 2 or 3 (for example, no contacts permission) means no automatic spam.

It can therefore never put in Spam: any `BUSINESS_HEADER` with any ending or none; any government sender; a short code, unrecognised or empty sender; a saved contact; a number you wrote to; a trusted sender; a message with a code. Language or script is never a reason.

Scam patterns (`SPAM_SCAM_PATTERN`):

| Id | All of these |
|---|---|
| SCAM-1 account threat | `your`, `aapka`, `aapki` or `आपका`, `आपकी`, followed within 3 words by `account`, `a/c`, `card`, `kyc`, `sim`, `wallet`, `खाता`, `केवाईसी`, `khata`; and `blocked`, `block`, `suspended`, `closed`, `close`, `deactivated`, `frozen`, `expired`, `expire`, `बंद`, `ब्लॉक`, `band ho`; and a link or call-back number |
| SCAM-2 power cut | `electricity`, `power`, `बिजली`, `bijli`; and `disconnected`, `disconnect`, `cut`, `कट`, `kat`; and `bill`, `previous month`, `not updated`, `बिल`, `पिछले महीने`; and a call-back number or link |
| SCAM-3 prize | `won`, `winner`, `lottery`, `lucky draw`, `prize`, `जीता`, `जीते`, `लॉटरी`, `इनाम`, `jeeta`, `jeete`, `inaam`; and an amount; and a link, a call-back number or `claim` |
| SCAM-4 easy money | `earn` or `kamaye`, `kamayein`, `कमाएं` with an amount and `daily`, `per day`, `रोज़`, `roz`, or `part time job`, `work from home`, `घर बैठे`, `ghar baithe`; and a link or call-back number |
| SCAM-5 app file | a link whose path ends in `.apk` |

Bulk patterns (`SPAM_BULK_NUMBER`), each also needing a link or call-back number:

| Id | All of these |
|---|---|
| BULK-1 betting | `rummy`, `casino`, `betting`, `satta`, `teen patti`, `सट्टा`, `रमी` with `bonus`, `play`, `win`, `join`, `खेलें`, `khelo` |
| BULK-2 loans and cards | `loan`, `credit card`, `लोन` with `instant`, `pre-approved`, `apply`, `approved`, `मंज़ूर`, `तुरंत`, `turant` |
| BULK-3 property | `plot`, `flat`, `bhk`, `villa`, `प्लॉट`, `फ़्लैट` with `booking open`, `starting`, `onwards`, `site visit`, `बुकिंग शुरू`, and an amount |

For the reason sentence, `{found}` is "warns that your account will stop" (SCAM-1), "warns that your power will be cut" (SCAM-2), "says you won a prize" (SCAM-3), "promises easy money" (SCAM-4) or "links to an app file" (SCAM-5). `{thing}` is "betting", "loans or cards" or "property". Words in one row may be anywhere in the message. A forward from an unknown number can match; it stays in Spam, never deleted, until you say "Not spam".

Ordinary phone numbers that must stay out of Spam (each assumes no contact and no earlier reply):

| Who | Message | Why no pattern matches | Result |
|---|---|---|---|
| Bank branch | `Nila Bank: your new debit card is at MG Road branch. Call +91 55500 00005.` | no threat word | `INBOX`, `PEOPLE` |
| Bank, warning | `Nila Bank: your account may be frozen if KYC is not updated. Please visit your branch.` | SCAM-1 has no link or number | `INBOX`, `PEOPLE`, with `SENDER_MISMATCH` |
| Government office | `Ward 12 office: property tax camp on Sunday. Bring your last receipt.` | none of the pattern words | `INBOX`, `PEOPLE` |
| Delivery driver | `Dakiya Express: I am at your gate with your parcel. Call +91 55500 00002.` | a number but no pattern words | `INBOX`, `ORDERS` |
| School | `Green Hill School: no bus tomorrow. Term fee is due on 5 Jan. Office +91 55500 00003.` | no threat to an account | `INBOX`, `MONEY` |
| Doctor's clinic | `Dr Sen's clinic: appointment confirmed for 29 Dec, 10:30. Free sugar check this week. Call +91 55500 00004.` | no pattern words | `INBOX`, `ORDERS` |
| Friend's new number | `Rohan here, new number. You won the bet, I owe you Rs 500!` | SCAM-3 has no link, number or "claim" | `INBOX`, `PEOPLE` |

The limit of this guard: a message from an ordinary number that threatens your account and gives a link or number is treated as a scam even when it says it is a bank. Registered business messages do not come from phone numbers ([TRAI regulation](https://trai.gov.in/sites/default/files/2026-11/CR_10112026.pdf), regulation 3).

A spam match, for contrast: `आपका खाता आज बंद हो जाएगा। अपडेट करें: nila-bank.example/kyc` from an unknown number matches SCAM-1.

Spam makes no sound and no pop-up; a count shows on Spam in More, and messages stay until you delete them (Proposed). In version 1 spam is only sorted on the phone; nothing is sent anywhere (Proposed).

**RULE-41. `SENDER_MISMATCH`.** The sender is a `PHONE_NUMBER`, not a saved contact, you never wrote to it, and one of:
- an institution phrase (`dear customer`, `your bank`, `your a/c`, `your account`, `your card`, `your kyc`, `प्रिय ग्राहक`, `आपका खाता`, `aapka account`, `aapka khata`) with a link, a movement word with an amount, a request for a secret (`otp`, `pin`, `cvv`, `password` near `share`, `send`, `tell`, `भेजें`, `बताएं`, `batayein`), or a threat word from SCAM-1;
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
- **a sender**: a business code (whatever the prefix and ending), a phone number, or another sender text. It catches every message from it, codes included, because you chose that sender;
- **words**: one or more words or phrases, matched as in RULE-5 and RULE-6, any one being enough. A word rule never catches a message with a code, a money movement or a `-G` sender (Proposed).

A trusted sender is never caught by any rule (Proposed). A sender cannot be both blocked and trusted; the later choice replaces the earlier.

**RULE-45. Test a rule.** You can type or paste a sample message, with an optional sender, and see whether the rule catches it and why, including when the code, money or government guard stops it. The sample is not saved or sent.

## 10. Lists and muting

`BLOCKED` messages are kept, listed under Blocked and not alerted. `TRUSTED` stops Spam, not warnings. `MUTED` changes no sorting result: no sound, but a code still alerts.

## 11. Corrections

**RULE-46.** "Why is this here?" moves one message. "Also move future messages" is off until ticked; ticked, it also stores a choice for the sender that applies to later messages (Proposed). It does not move older ones.

**RULE-47.** A correction changes the category only, never the code, amount, warnings or alert for a code. It survives every rule update.

**RULE-48. Conflicts.** A choice for one message beats a choice for its sender. Between two of the same kind, the later one wins. A block beats everything; spam marks and "Not spam" follow the same two rules.

For corrections and lists, a business sender is the same sender when the code matches, whatever the prefix and ending (Proposed). Matching and storage are in the [data model](data-model.md).

## 12. Rule version

**RULE-49.** A whole number that goes up whenever rules, word lists, patterns, the sender list, the brand list or the order could give a different result.

**RULE-50.** When it goes up, derived results with an older number are worked out again, in batches; the old result shows until replaced. Saving or deleting a contact re-sorts that sender's messages.

**RULE-51.** Sorting again never changes message text or your decisions, never alerts again, and never moves an already sorted message from `INBOX` into `SPAM`; it may move one out (Proposed).

## 13. Hostile and broken input

**RULE-52.** Full sorting reads the first 4,000 characters (Proposed). The whole message is kept, shown and searchable.

**RULE-53.** Broken characters are replaced in the working copy and never cause an error. An empty body, unreadable sender or unfamiliar script ends at `NOTHING_MATCHED` or the step its sender gives.

**RULE-54.** Full sorting has a time limit of 200 ms per message (Proposed, to be proven in Phase 2), and patterns must run in time proportional to the text. On a time-out or any error: `GENERAL`, `SORTING_FAILED`, placement `INBOX` unless your own decision says otherwise, and a code already found by the quick check is kept. It is tried again at the next rule version, not in a loop. Errors never contain message text.

## 14. Measuring sorting

**RULE-55.** Two sets of made-up messages, each with the expected result, in English, Hindi and Hinglish:
- **practice set**: may be read while writing rules;
- **held-out set**: not read while writing rules. A message opened to fix a rule moves to the practice set and a new one replaces it.

**RULE-56.** For each category and language, count **wrong** (given this category but expected another) and **missed** (expected this category but given another). Count codes, amounts, payees, dates, spam and warnings separately. The output shows counts and ids, never message text.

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
| RULE-17 | quick check reads 2,000 characters |
| RULE-21 | no stated validity: 30 minutes, or the rest of the day for a delivery code |
| RULE-22 | a code from a saved contact stays in People |
| RULE-26 | trips and bookings are in Orders |
| RULE-39 | delivery tag reads one message only |
| RULE-40 | automatic spam is on, limited as written; spam alerts silent and kept; sorted on the phone only |
| RULE-44 | word rules skip codes, money movements and government senders; trusted senders skip all rules |
| RULE-46 | a correction moves one message unless ticked |
| section 11 | business sender identity is the code alone |
| RULE-51 | re-sorting never moves a message into Spam |
| RULE-52 | full sorting reads 4,000 characters |
| RULE-54 | 200 ms per message |
| RULE-57 | release limits |

Whether a list called "Spam" on the phone is affected by the regulator's [rule on spam-marking apps](https://trai.gov.in/sites/default/files/2026-11/CR_10112026.pdf) (regulation 34A) needs a legal reading.
