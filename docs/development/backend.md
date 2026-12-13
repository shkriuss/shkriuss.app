# Sync server

The server that the Sync app talks to: one Cloudflare Worker with a D1
database and an R2 bucket, in the user's own Cloudflare account. It
stores only ciphertext and is never trusted. Every byte of what it does
is in [sync-protocol.md](../architecture/sync-protocol.md).

- The code is [`backend/`](../../backend/), in TypeScript. Its licence
  is AGPL-3.0, in [`backend/LICENSE`](../../backend/LICENSE).
- The workflow is [`backend.yml`](../../.github/workflows/backend.yml).
- The tools are pinned in `.github/backend-tools/`, which is owner-only.
  The Worker's configuration, `wrangler.jsonc`, is there too: Wrangler
  runs whatever a configuration asks for, such as a build command, also
  in the step of the deploy that holds the token.
- Why it is built, tested and deployed this way:
  [ADR 0043](../adr/0043-backend-tools-tests-and-deploy.md). The
  protocol and the server: [ADR 0009](../adr/0009-sync-protocol-and-server.md).
- How to deploy, update and delete a server, and what it costs:
  the [self-hosting guide](../self-hosting/guide.md).

## What is in `backend/`

| Path | What it is |
|---|---|
| `src/index.ts` | The Worker. It passes the bindings and the clock to the server. |
| `src/server.ts` | The router, and the checks of a signed request in their order |
| `src/calls/` | One file for each group of calls: `info`, joining and the account, the devices, the records, the files |
| `src/call.ts` | What a call gets from the router, and the check of a request's time |
| `src/request.ts` | The three headers of a signed request, the query and the body, each read strictly |
| `src/bytes.ts` | The byte layouts: reading and writing a body, and hex |
| `src/answers.ts` | The answer bytes, and how a refusal becomes an answer |
| `src/store.ts` | The D1 tables, the guard, and how D1's refusals become answers |
| `src/signatures.ts` | The bytes that are signed, and the two signature checks |
| `src/limits.ts` | Every number of the protocol that the server keeps to |
| `test/` | The tests, and `entry.ts`, the Worker the tests start |
| `check.sh` | The type check, both builds and every test |

### How the server keeps the protocol's "one step"

D1 runs each batch of statements as one step, but a Worker cannot keep
a step open while it decides. So:

1. Every query is one batch.
2. A call that reads, decides, then writes puts a guard first in its
   write batch. The guard is an insert into the view `guard`, whose
   trigger stops the batch unless the condition holds: for example, that
   the server's row is still the one that was read. Then D1 rolls the
   whole batch back, and the call starts again from its first read. A
   call runs at most three times.
3. A rule of the protocol that a write must keep, such as "only if the
   copy's number is at or below the cursor", is in the SQL of the write
   itself. The code checks afterwards that D1 did what the rule says.
4. The cap of 70,000 row writes of the day for a comparison of
   everything is a second view, `day_cap`, in the same write batch, after
   the day's count took the records that the batch stored. A batch over
   the cap stops whole and is answered `07 01`.

Blobs and IDs go into D1 as hex, through `unhex(?)`, and come out as
hex, through `hex(column)`. D1 hands a blob to a Worker as an array of
numbers, one for each byte. A string of hex costs far less CPU time.
The database stores the bytes themselves.

Every table is `WITHOUT ROWID`, and only `record` has a second index. So
a stored record costs two row writes and every other write one, as
"What the server stores" says. The tests assert the row writes of each
call from D1's own count.

## Run it in the cloud environment

Claude runs these before every push that changes `backend/`. Install
the pinned tools into `backend/`, once for each session:

```bash
bash .github/backend-tools/install.sh backend
```

Then the checks: the type check, the build of the Worker as it is
deployed, the build of the test Worker, and every test.

```bash
backend/check.sh
```

The tests start each server in Miniflare, with its own D1 database and
R2 bucket. They play devices with real P-256 and Ed25519 keys. They set
the server's clock through a header that only the test Worker reads.

## What the workflow does

| Job | Runs on | Secrets | Project code |
|---|---|---|---|
| Check the server | Pull requests that change `backend/`, its tools or the workflow, and every push to `main` | None | The type check, both builds and every test |
| Deploy the server | `main` only, environment `cloudflare` | `CLOUDFLARE_SYNC_API_TOKEN`, in one step | None |

Check the server installs the tools, runs `check.sh`, and notes the
SHA-256 of the built Worker. It is not a required check: it runs only
when a pull request changes the server.

Deploy the server:

1. stops unless its commit is still the newest on `main`;
2. ends with a notice, and deploys nothing, until the `cloudflare`
   environment has the token and the database ID;
3. checks out only `.github/backend-tools/`, with the tools and the
   Worker's configuration, and `backend/src`;
4. builds the Worker again, and stops unless it is byte for byte the one
   that Check the server tested;
5. puts the database ID in place of the zero ID of the configuration;
6. tests the filter that keeps the server's address out of the log, on
   samples, then checks that the Worker exists;
7. uploads that Worker unchanged, as a new version, and deploys it;
8. checks what Wrangler reports, tests on samples how it reads an
   answer and that a try that gets no answer does not end the step, then
   asks the live server for `info` until it answers, for up to two
   minutes. A try that gets no answer at all is one more try.

Its summary names the version of the Worker, and that the live server
answers `info` as this version does. The repository and its runs are
public, so no log, summary or deployment of this workflow names the
server's address or whether the server has an account. That does not
keep the address private. Both Workers are in one Cloudflare account,
so the server has the site's subdomain, and the site's deployments name
the site's address ([site.md](site.md)). Nor is the state private:
anyone who has the address can ask the server for `info`, which says
whether it has an account
([`info`](../architecture/sync-protocol.md#info)). The address is in
the Cloudflare dashboard ([The Worker](#1-the-worker)).

## Set up Cloudflare

The steps are in the self-hosting guide, the same for this repository
as for a fork
([Deploy your server](../self-hosting/guide.md#deploy-your-server)).
Only you can do them, because Claude has no Cloudflare access and
cannot change repository settings. Until you do, every run on `main`
ends with "The sync server is not set up yet" and deploys nothing.

In this repository:

1. Skip steps 1 and 2 of the guide. There is no fork, and the
   repository's workflows stay on.
2. The account ID, the `workers.dev` subdomain and the environment
   `cloudflare`, with its rule for `main`, are already there from the
   site's set-up ([site.md](site.md#set-up-cloudflare)). So the server
   has the site's subdomain.
3. In the environment, add only the secret `CLOUDFLARE_SYNC_API_TOKEN`
   and the variable `SYNC_D1_DATABASE_ID`.
4. Write down any label of the dashboard that differs from the guide,
   so Claude can fix it.

What to do when a step of **Deploy the server** fails is in the guide
too ([When the deploy fails](../self-hosting/guide.md#when-the-deploy-fails)).

### 1. The Worker

The workflow never creates the Worker `shkriuss-sync`: the token may
only edit it. Make it by hand, empty
([The Worker and your account ID](../self-hosting/guide.md#3-the-worker-and-your-account-id)).
Its address, `https://shkriuss-sync.<your subdomain>.workers.dev`, is
in the dashboard: open **Workers & Pages**, then `shkriuss-sync`,
**Settings**, **Domains & Routes**. It is the `workers.dev` entry.

## Update the tools

The files in `.github/backend-tools/` are owner-only. Claude changes them
only when you ask for exactly that.

1. Keep Wrangler at the site's version, so that both lockfiles hold the
   same packages ([Update Wrangler](site.md#update-wrangler)). Pick
   `@cloudflare/workers-types` at the version that Wrangler asks for, and
   TypeScript at a release more than a month old.
2. Change the versions in `.github/backend-tools/package.json`.
3. In `.github/backend-tools/`, run
   `npm install --package-lock-only --ignore-scripts --no-audit --no-fund`.
   It rewrites `package-lock.json`.
4. Check that `install.sh` installs them:
   `bash .github/backend-tools/install.sh backend`. It installs only from
   the lockfile, and stops on a checksum that differs from it.
5. Run `backend/check.sh`, then open a pull request. The job **Check the
   server** installs and checks them again on GitHub.
