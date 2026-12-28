# Held-out messages

These made-up messages measure how well the sorting rules work on wording they were not written for.

- Do not read the message files while writing or changing a rule.
- A report prints counts and message ids, never the text of a message.
- A message that someone has looked at to fix a rule moves to the practice set, and a new one, worded differently, replaces it.

Main code, test code and test fixtures cannot see this source set. Run its tests with:

```bash
./gradlew :parser:heldOutTest
```
