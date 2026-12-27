# Contributing to SabSorted

Thank you for helping. The project is at an early stage and the app does not handle messages yet. Issues and ideas are welcome now. Code contributions open once the first build is published.

## Licence of contributions

By contributing you agree that your contribution is licensed under **GPL-3.0-or-later together with the additional permission in `LICENSE-EXCEPTION.md`**, the same terms as the rest of the project.

## Privacy rules

- **Never share a real SMS.** Not in issues, pull requests, tests, fixtures, logs or screenshots. Write a made-up message with the same shape: change names, numbers, amounts, account endings, links and codes.
- Do not add analytics events, new permissions or network calls without discussing it in an issue first.
- Nothing taken from a message may reach a crash report or a log.

## Code rules

- Sorting and parsing live in the pure-Kotlin `:parser` module. Every new bank or sender format comes with made-up test messages.
- No hardcoded user-facing text. Add English and Hindi strings.
- Run the tests for the code you changed. CI runs the rest on your pull request. See [building and testing](docs/building.md).
- Brand logos belong to their owners. Add one only unaltered, with its source and terms recorded in `THIRD_PARTY_NOTICES.md`. Every sender must still look right with initials alone.

## Forks

Forks are welcome. Please read `BRANDING.md` first.

## Security

Report security or privacy problems privately. See `SECURITY.md`.
