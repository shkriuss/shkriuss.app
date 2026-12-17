# Budget

Documents for Budget (`app.shkriuss.budget`): keep what you spend and
what you receive, in categories and in any currency, and see each month
against the limits you plan.

Pages:

- [Specification](spec.md): every screen, how money is kept exact, the
  data and its limits, monthly limits, deleting and the wipe, what
  happens when something goes wrong, backup contents, sync, permissions
  and TalkBack notes, and what is out of scope for version 1.

For users:

- The user guide: [budget.md](../../user/budget.md), with the known
  problems.
- What Budget stores, and what leaves the phone:
  [data-inventory.md](../../security/data-inventory.md#budget-appshkriussbudget).

Decisions:

- [ADR 0048](../../adr/0048-money-as-whole-minor-units.md): money as
  whole minor units.

Code:

- `android/feature/budget`: the data and logic, the screens, backup
  and restore, and sync.
- `android/app/budget`: the app.
- What changed: [CHANGELOG.md](../../../android/app/budget/CHANGELOG.md).
- How the modules fit together:
  [modules.md](../../architecture/modules.md).
