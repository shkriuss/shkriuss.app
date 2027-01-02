# Trades changelog

Trades (`app.shkriuss.trades`) is a journal of your trades: what you
bought and sold at the prices and fees you type, why you did it, what came
of it and what you learned. Its specification is
[docs/apps/trades/spec.md](../../../docs/apps/trades/spec.md).

## Unreleased

Not released yet.

- **Trades** lists the open trades first, with what each holds or is
  short of, and then the closed ones by month, with their results. A tap
  opens a trade: its result or what is open, its reason and lesson, and
  its buys and sells. On a tablet it opens beside the list.
- **New trade** writes a trade with its first buy or sell and the reason.
  **Add a buy or sell** goes on with an open trade, and a trade, a buy and
  a sell can be changed later. While you type a quantity and a price, the
  form shows their value.
- **Results** has a card for each currency of the shown year, with its
  result, how many trades won, lost and were even, and the fees, and under
  them a row for each month.
- **Settings** has the currency that new trades start in, backup and
  restore, sync, the recovery key, the app lock, the version, and
  **Licences**: the parts made by others that Trades contains, each with
  its notice and its licence.
- **Make a backup** writes one encrypted file with every trade, its buys
  and sells, and the settings, to the place you pick, and reads it again
  to check it. What you deleted before is wiped first, so the new backup
  does not hold it. If Trades is closed before the backup or a restore is
  done, it says so when you open it again.
- **Restore a backup** checks the whole file, says when it was made and
  how many trades it holds, and asks. Of each record the newer edit stays,
  so nothing is lost and nothing is there twice, also when you restore the
  same file again. If it cannot finish, nothing changes.
- **Sync** keeps your trades the same on your phones, through the Sync
  app and a server of your own. It is off until you turn on **Sync with
  your server**. The server gets only locked records. Two buys typed on
  two phones both stay. Of two changes of the same trade, buy or sell the
  later one wins. A trade deleted on one phone goes on the others, with
  its buys and sells, once its **Undo** has ended.
- If a trade is changed on a phone that has not seen its deletion yet, it
  comes back on every phone, with only the buys and sells that were added
  or changed there after the deletion.
- The **recovery key** comes when it is first needed: for a backup, a
  restore, sync or the **app lock**. One made in another app of the suite works
  here too.
- A trade can change its currency only to one with as many decimal places,
  so that its fees stay right. The currency dialog then shows only those,
  and says so.
- If the file with the trades is damaged or gone, Trades says so, and asks
  before it starts empty. Then you can restore your latest backup, or turn
  on sync.
- TalkBack reads each trade, buy, sell and card as one item, and a result
  in words: "gain of 120.50 US dollars".
- Everything Trades stores is in one database on the phone: trades, their
  buys and sells, and the currency that new trades start in.
- Prices and quantities are whole numbers of hundred-millionths, and
  amounts whole cents, never floating point. A value is worked out exactly
  and rounded once.
- The result of a trade is its sells, minus its buys, minus every fee,
  once as much was sold as bought. Before that the trade is open and has
  none. Nothing is converted between currencies.
- Results moves to the new year on 1 January. The three forms ask before
  they close with changes, and write only what you changed. If a form
  cannot be saved, it stays or opens again, and shows why.
- Deleting a trade, or one buy or sell, offers **Undo**, also under the
  buttons of a form that you open meanwhile. When the Undo ends, what was
  deleted is wiped. At every start Trades wipes what a stop left.
- Every screen, sheet, dialog and menu of Trades is behind the app lock,
  and a test checks it for each.
- Permissions: the two of the app lock's screens
  ([permissions.md](../../../docs/security/permissions.md#trades-appshkriusstrades)).
  No network, no notifications, no storage. Trades never looks up a
  price.
- No other app can reach any part of Trades but its screen, the two parts
  of the handover between apps and the courier provider of sync. The
  handover gives another app of the suite its keys only when you allow it
  on Trades' screen, and the courier provider answers only the Sync app.
