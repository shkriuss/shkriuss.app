# shkriuss.app

An open-source suite of native Android apps, built from shared core modules.
Every app has an ID of the form `app.shkriuss.<name>`.

**Status: early development.** Eight apps are released:

- Water 1.1.0 logs the water you drink and reminds you.
- Reminders 1.1.1 shows one-time and repeating reminders with a title at
  their time.
- Tasks 1.1.1 keeps the things you have to do in lists, with a due date,
  a repeat and a reminder if you want them.
- Notes 1.1.2 keeps notes with simple formatting and the files you
  attach, encrypts every file, and finds them again with search.
- Sync 1.1.1 keeps the apps the same on your phones and tablets,
  through a server in your own Cloudflare account. It is the only app
  with network access. Water, Reminders, Tasks and Notes, above, and
  Budget and Meals, below, can sync.
- Budget 1.1.2 keeps what you spend and what you receive, each in a
  category and in its own currency, and shows each month against the
  limits you plan.
- Meals 1.0.1 keeps a log of what you eat, meal by meal, with photos if
  you want them, and encrypts every photo.
- Catalog 0.3.0 is a gallery of the design components and shared screens
  for development.

## What it is

- **Local-first.** Every app works fully with no account and no network.
- **No Google services.** No Google Play services, Firebase, analytics, ads
  or trackers. No WebView.
- **No network in data apps.** A separate Sync app does all networking.
- **Optional sync.** End-to-end encrypted sync through a backend that each
  user deploys to their own Cloudflare account. The server only sees
  encrypted data.
- **GrapheneOS first.** Other Android systems come second. Minimum Android 15.

## Planned apps

In the order of the roadmap:

1. Catalog: a gallery of the shared design components, for development.
2. Water: the pilot app.
3. Reminders, then Tasks.
4. Notes.
5. Sync: the only app with network access. It moves your data locked:
   your server sees some facts about it, but cannot read it.
6. Budget, Meals, Repairs, Shelf and Trades.
7. Calendar, with Georgian public holidays and Orthodox feasts computed on
   the device.
8. Drive, then Photos: encrypted vaults on the device, with optional sync.
9. Grammar: on-device grammar checking with the Harper engine.

## Documentation

- [Project plan](docs/plan/PLAN.md)
- [All documentation](docs/README.md)
- [User guides](docs/user/README.md)
- [Self-hosting the sync backend](docs/self-hosting/README.md)
- [Security](docs/security/README.md)
- [Architecture](docs/architecture/README.md)
- [Decision records](docs/adr/README.md)
- [Development](docs/development/README.md)

## Security

Please report security problems privately. See [SECURITY.md](SECURITY.md).

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md).

## Licence

- Apps: GPL-3.0. The full text is in [LICENSE](LICENSE).
- Sync backend: AGPL-3.0. The full text is in [backend/LICENSE](backend/LICENSE).

Open: whether the apps use "GPL-3.0-only" or "GPL-3.0-or-later", and
whether the sync backend uses "AGPL-3.0-only" or "AGPL-3.0-or-later".
