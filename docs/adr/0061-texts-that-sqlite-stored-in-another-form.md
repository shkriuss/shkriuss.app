# 0061 Texts that SQLite stored in another form

- Status: Accepted
- Date: 2027-01-01
- Source: the final review of
  [pull request 390](https://github.com/shkriuss/shkriuss.app/pull/390#issuecomment-8268238756)
  found the fault. Claude proposed the decision in the pull request that
  adds this record. Point 5 changes a sentence of five approved
  specifications. On 2027-01-01 the owner chose it: "Clean the text and
  restore".

## Context

- Android gives SQLite a text as UTF-16. SQLite drops a U+FEFF, the byte
  order mark, at the start of it. After a U+FFFE there, it reads every
  other character with its two bytes swapped. It makes half an emoji and
  the character after it into one.
- U+FEFF is invisible. A text copied from a file or a web page can start
  with one.
- An app checks a text before it stores it, and again when it reads a
  backup. So "U+FEFF chair" passed the first check, was stored as
  " chair", and failed the second: no title starts with a space. A lone
  U+FEFF was stored as an empty title.
- While a phone holds such a record, every backup it makes says "This
  backup cannot be used", until the user finds and changes that one
  record. Other phones skip the record in sync as "not valid".
- Reminders, Tasks, Notes, Budget and Meals were released with the fault.
  Water stores no text.

## Decision

1. The shared driver gives SQLite a text so that it stores the text that
   the app checked: one more U+FEFF in front of a text that starts with
   U+FEFF or U+FFFE. SQLite drops that one. Half an emoji becomes "?", as
   it always did in a backup and in sync.
2. At every start, Reminders, Tasks, Notes, Budget and Meals repair each
   text that an older version stored outside its limits. Notes, Budget
   and Meals do it in their sweep, so also before a backup.
3. The repair cleans the text as the app cleans a typed one, and cuts it
   at its limit. A name or a title that must not be empty becomes "?".
   The record keeps its `updatedAt`, so a newer edit on another phone
   wins. It gets a new change number, so sync sends it.
4. The repair never stops an **Undo** that is open. Where a new change
   number would stop it, the record is left for the next time.
5. The check of a backup and a restore take a text with a space or a line
   break at an end, or an empty name, and clean it. Everything else
   outside the limits is refused as before. Sync still refuses such a
   record: the other phone repairs it and sends it again.

## Options rejected

- **Only a check that accepts such a text.** The backup could be used,
  but other phones would still skip the record, and an older version
  would refuse the backup.
- **Put the U+FEFF back in front of a text that lost it.** Nobody knows
  which texts had one. An older version that gets the text by sync would
  lose it again, and then refuse its own backups.
- **Remove U+FEFF from every text.** It changes what a stored text may
  hold, so a record of an older version would be refused. An emoji or a
  word in some languages can hold invisible characters, and a rule for
  one of them invites more.
- **Leave such a record out of a backup.** The user would lose it without
  a word.
- **Keep refusing a backup made before.** Someone may have only that file
  left, and one title would keep everything else in it out of reach.

## Consequences

- The format of a backup and of sync does not change. A version from
  before this decision still refuses a backup that holds such a text.
- A phone with an older version can still store a text in another form
  that came from a phone with a newer one. If that breaks a limit, its
  backups fail until it is updated too. Its update then repairs the
  text and sends it, and both phones hold the same version, by the order
  of the conflict rules. If it breaks no limit, the phone lacks only the
  U+FEFF, which nobody sees, until the next edit of that record. After a
  U+FFFE, which no keyboard types, it keeps the changed letters, and a
  comparison of everything can bring them to the other phone.
- Calendar, Trades, Shelf and Repairs need no repair: no released version
  of them stored such a text.
- A new app needs nothing for this. Every text goes through the driver.
