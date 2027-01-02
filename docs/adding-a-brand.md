# Adding a brand or a sender code

You can add a name or a code without writing any Kotlin. You edit one or two text files.

Both files are in `parser/src/main/resources/com/itoolverse/sabsorted/parser/`.

- `brands.tsv` lists brand names.
- `sender-codes.tsv` lists sender codes and says which brand each one belongs to.

The parts of a line are separated by one **tab**, not by spaces. A line that starts with `#` is a comment.

## Add a name

Add one line to `brands.tsv`: an id, the name, then other names separated by `|`. The last part may be left out.

```
example_bank	Example Bank	Example Bk|EXB
```

- A name is made of whole words. A name with a money amount (`₹500 Club`) or a full stop between words is rejected.
- The id uses only small letters `a` to `z`, digits and `_`. Each id is used once.
- A name shorter than four letters is found in a message only when it is written in capitals.
- Put `!` before a name that is never looked for in message text: an ordinary word, everyday talk, or a name that is not looked for yet. Brands listed only for their sender codes have it.

```
example_pay	!Mango	Mango Pay
```

## Add sender codes

A business sender looks like `AX-EXMPLB-S`. The code is the middle part, here `EXMPLB`.

Add one line for each code to `sender-codes.tsv`: the code, the brand id, the category, then where the code comes from. Several codes can point to one brand, so they share one name and one logo. These codes are made up:

```
EXMPLB	example_bank	MONEY	https://bank.example/sms-headers
EXMPLC	example_bank	MONEY	https://bank.example/sms-headers
EXMPLP	example_bank	-	https://bank.example/sms-headers
```

- A code has 3 to 11 letters or digits.
- Category is `MONEY` (a bank, card or wallet uses the code for its service messages), `ORDERS` (shops, delivery, travel) or `-`. Use `-` if the code is also used for offers, or if you are not sure.
- Write the code with the same capital and small letters as the page does. The match is exact.
- Each code appears once.

## Where the code must come from

The last part of the line is the address of a public page, starting with `https://`, or the word `received`.

A page must be a page of the company itself, of a regulator or of a government body, and it must state that exact code. The regulator's public list of headers of June 2020 (`https://trai.gov.in/node/7411`) counts when the registered owner of the code is the brand's company and the name on the code is the brand's or one of its own services'. Read the source before you add the line.

`received` is for a code with no public page that a maintainer has seen on a message received on their own phone. Only maintainers use it. Write the word alone: no message, number or person.

Do not take a code from memory, a blog, a forum or another app. Do not copy a message from your phone into an issue or a pull request.

## Raise the rule version

When you change either file, add one to `RULE_VERSION` in `RuleVersion.kt`. Saved sorting results are worked out again only when that number goes up, so without it your change does not reach messages already on the phone.

## Logos

Logos are not shown yet. The app uses initials, which always work.

A logo is one file named after the brand id, with the artwork unaltered. A logo without a recorded source and terms is not added. It goes in three places:

1. The file, in `app/src/main/res/drawable/`.
2. One line in `BUNDLED_LOGOS` in `app/src/main/kotlin/com/itoolverse/sabsorted/ui/brand/BrandLogo.kt`:

   ```kotlin
   "example_bank" to BrandLogo(R.drawable.example_bank),
   ```

3. One row in [`THIRD_PARTY_NOTICES.md`](../THIRD_PARTY_NOTICES.md), with its source and terms.

A logo is shown only when the whole sender is a business header with a listed code and an ending (`-S`, `-T`, `-P` or `-G`). A phone number never has one.

## Check your change

Run these two test classes. [Building and testing](building.md) says how to set up your computer.

```
./gradlew :parser:test --tests "com.itoolverse.sabsorted.parser.brand.BrandFileTest" \
  --tests "com.itoolverse.sabsorted.parser.brand.SenderCodeListTest"
```

If a line is wrong, `BrandFileTest` tells you its line number. `SenderCodeListTest` holds the list as it is meant to be, so any change to `sender-codes.tsv` makes it fail until you update it: the brand's number of codes, the codes with a category if you changed one, and `DIGEST` (the failure shows the new value).
