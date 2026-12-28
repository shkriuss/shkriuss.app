# Self-hosting guide

How to run your own sync server, from a phone browser: deploy it, join
your phones, keep it up to date, what it costs, and how to delete
everything. The [Sync app](../user/sync.md) talks only to a server that
you run. Nobody else runs one for you.

The server is one Cloudflare Worker with a D1 database and an R2
bucket, in your own Cloudflare account. Your items and files reach it
locked with your recovery key, and it can never open them. It can still
see some facts about them, such as which apps you sync, how many items
there are, how large each is and when it changed
([Privacy](../user/privacy.md#sync-and-your-server) lists them).

Nobody has followed these steps on a live Cloudflare account yet. The
labels of the Cloudflare dashboard and of GitHub may differ from the
ones here. [Known limits](#known-limits) lists what is not checked yet.

## What you need

- A Cloudflare account. The free plan is enough
  ([What it costs](#what-it-costs)).
- A GitHub account.
- A phone or tablet browser. No computer.
- The [Sync app](../user/sync.md), and one app of shkriuss.app that has
  your recovery key ([Your recovery key](../user/recovery-key.md)). All
  of them need Android 15 or newer.

Sync can join a server only through an app that can allow a join. Water,
Reminders, Tasks and Notes can from version 1.1.0 on, and Budget and
Meals in every version. Older versions of the first four cannot: update
them ([Known problems of Sync](../user/sync.md#known-problems), point
11).

## Deploy your server

You make the server's three parts in your Cloudflare account by hand. A
workflow on GitHub then deploys the server's code into them. It runs in
your own copy of the repository, with a token that only you hold.

| What | Kind | Where |
|---|---|---|
| The Worker `shkriuss-sync` | Made by you, by hand | Cloudflare dashboard |
| The D1 database `shkriuss-sync` | Made by you, by hand | Cloudflare dashboard |
| The R2 bucket `shkriuss-sync` | Made by you, by hand | Cloudflare dashboard |
| `CLOUDFLARE_SYNC_API_TOKEN` | Secret | Environment secret of the `cloudflare` environment of your fork |
| `CLOUDFLARE_ACCOUNT_ID` | Not secret | Environment variable of the same environment |
| `SYNC_D1_DATABASE_ID` | Not secret | Environment variable of the same environment |

Never paste the token, or a setup code, into a chat, an issue, a pull
request or a Claude session. The account ID and the database ID may
appear in the public logs of your fork. That is fine: they do nothing
without the token.

The owner of shkriuss.app deploys from the repository itself and skips
steps 1 and 2. That repository already has the account ID, the
`workers.dev` subdomain and the environment with its rule for `main`,
from the hub site's set-up
([site.md](../development/site.md#set-up-cloudflare)). In step 7 the
owner adds only the token and the database's ID.

### 1. Fork the repository

1. Sign in at `github.com`, and open `github.com/shkriuss/shkriuss.app`.
2. Tap **Fork**. Leave the name as it is, and leave **Copy the main
   branch only** ticked. Tap **Create fork**.

Your fork is `github.com/YOUR-NAME/shkriuss.app`, with your GitHub name.
It is public, as the repository is. Nothing secret goes into it: the
token stays in the environment of step 7, and no log names the server's
address.

### 2. Turn on Backend, and only Backend

A fork starts with its workflows off. Your server needs only
**Backend**. The others would run the apps' checks for about half an hour
at each update, and **Site** would fail each time, because your fork has
no site to deploy.

1. In your fork, tap **Actions**.
2. Tap **I understand my workflows, go ahead and enable them**.
3. In the list of workflows, tap **CI**. Open the **...** menu at the
   top and tap **Disable workflow**.
4. Do the same for **Site**, **Dependency graph**, **PR preview**,
   **Protected paths** and **Release**.

Only **Backend** stays on. If your browser does not show the list of
workflows, ask it for the desktop site.

### 3. The Worker and your account ID

The token may only edit this one Worker, and cannot create it. So you
make it first, empty.

1. Open `dash.cloudflare.com` and sign in, or create an account. A
   takeover of shkriuss.app could reach anything else that the account
   stores ([Known limits](#known-limits), point 12).
2. Open **Workers & Pages** from the menu.
3. Tap **Create application**.
4. Tap **Start with Hello World!**, then **Get started**. Do not pick an
   option that connects a Git repository.
5. Name the Worker `shkriuss-sync`. Exactly this name: the workflow
   deploys only to it.
6. Tap **Deploy**.
7. If Cloudflare asks you to choose your `workers.dev` subdomain, choose
   one. It becomes part of the server's address.
8. Look at the browser's address bar. It reads `dash.cloudflare.com/`
   followed by your account ID: 32 characters, digits and letters `a`
   to `f`. Copy it for step 7.

The server's address is
`https://shkriuss-sync.YOUR-SUBDOMAIN.workers.dev`. It says "Hello
World!" until the first deploy. To find it again: open **Workers &
Pages**, then `shkriuss-sync`, **Settings**, **Domains & Routes**. It
is the `workers.dev` entry. Keep it on: the deploy checks the server
there, and the Sync app uses it.

### 4. The database

1. In the Cloudflare dashboard, open **Storage & databases**, then
   **D1 SQL database**.
2. Tap **Create database**.
3. Name it `shkriuss-sync`. Leave the location to Cloudflare.
4. Tap **Create**.
5. Copy the database's ID for step 7: 36 characters, digits, letters
   `a` to `f` and four hyphens. It is shown on the database's page.
6. Leave **Read replication** off. A copy in another region that lags
   behind would show a phone older data than it had seen.

The server makes its own tables on its first request. You add nothing
to the database.

### 5. The bucket

1. In the Cloudflare dashboard, open **R2 object storage**.
2. If Cloudflare asks you to turn on R2 first, follow its steps. It may
   ask for a payment method, also for the free plan
   ([What it costs](#what-it-costs)).
3. Tap **Create bucket**.
4. Name it `shkriuss-sync`. Leave the location and the storage class as
   they are.
5. Tap **Create bucket**.

### 6. The token

It must be an account API token, not a user token.

1. In the Cloudflare dashboard, open **Manage account**, then **Account
   API tokens**. If **Manage account** shows **Settings** instead, open
   **Settings**, then **Account API tokens** under **Account settings**.
2. Tap **Create Token**. If Cloudflare offers templates, tap **Start
   from scratch**.
3. Name it `shkriuss.app sync deploy`.
4. Add one permission: **Workers**, with the scope **Specified
   Workers**. Pick `shkriuss-sync`. Pick the role **Editor**. Cloudflare
   offers this scope to every customer. If it is not there, stop here
   and report it on the repository's issues. Do not pick **All
   Workers**: that token could change every Worker of your account,
   also one added later.
5. Add no other permission: no D1, no R2, no zone. The server reaches
   its database and its bucket by itself, once deployed.
6. Leave **Client IP Address Filtering** empty. GitHub's runners have no
   fixed address.
7. You may set an end date. Then make a new token before it ends, and
   replace the secret.
8. Tap **Review token**, or **Continue to summary**. Check that it shows
   only Editor on `shkriuss-sync`. Tap **Create Token**.
9. Copy the token. Cloudflare shows it only once.

### 7. The environment

Make the environment before the first deploy. A run that names an
environment that does not exist makes it, with no protection.

1. In your fork, open **Settings**, then **Environments**.
2. If `cloudflare` is listed, tap it. Otherwise tap **New environment**,
   type `cloudflare` and tap **Configure environment**.
3. Under **Deployment branches and tags**, pick **Selected branches and
   tags**. Tap **Add deployment branch or tag rule**, pick **Branch**,
   type `main` and tap **Add rule**.
4. Under **Environment secrets**, tap **Add environment secret**. Name:
   `CLOUDFLARE_SYNC_API_TOKEN`. Value: the token. Tap **Add secret**.
5. Under **Environment variables**, tap **Add environment variable**.
   Name: `CLOUDFLARE_ACCOUNT_ID`. Value: the account ID. Tap **Add
   variable**.
6. Add one more variable. Name: `SYNC_D1_DATABASE_ID`. Value: the ID of
   the database `shkriuss-sync`, from step 4. Not the ID of another
   database: the server makes its tables in whichever database the ID
   names, and the deploy cannot tell them apart.

If the secret or a variable is already there, as after a new database,
a new token or a move to another account, open it and replace its
value.

### 8. The first deploy

1. In your fork, open **Actions**, then **Backend**. Tap **Run
   workflow**, leave the branch at `main` and tap **Run workflow**.
2. Wait for **Deploy the server** to finish. It takes a few minutes. Its
   summary says "Deployed the sync server", names the version, and says
   "The live server answers info as this version does." It does not
   name the address, because the runs of a public repository are public.
   This shows that the server is reachable and speaks this version. It
   does not show that a phone can join: a server that was closed still
   answers it, and takes no phone again. After a close, deploy with a
   new database ([Move to another server](#move-to-another-server)).
3. The log of the step **Deploy to the Cloudflare Worker** may warn:
   "Skipping automatic provisioning for the following bindings because
   Wrangler does not have permission to check whether the resource
   exists", naming R2. That is expected: the token may not read R2.
   Check in the dashboard that the bucket `shkriuss-sync` exists.

If a step fails, see [When the deploy fails](#when-the-deploy-fails).
Your server is ready. Now join your first phone.

## Join your server

The Sync app leads you through it, and its guide shows each step
([Join a server](../user/sync.md#join-a-server)). This is what happens in
the Cloudflare dashboard.

The first phone joins with a setup code:

1. In Sync, tap **Join a server**, type the server's address and tap
   **Next**. Pick **A setup code in the Cloudflare dashboard**.
2. Sync shows a code of 26 characters. Tap **Copy**.
3. In the Cloudflare dashboard, open **Workers & Pages**, then
   `shkriuss-sync`, **Settings**, **Variables and Secrets**. Tap
   **Add**.
4. Pick the type **Secret**. Name: `SETUP_CODE`. Value: the code, with
   no spaces. Tap **Deploy**.
5. Go back to Sync and tap **Continue**. Allow the join in an app with
   your recovery key, as Sync asks.
6. Sync says "This phone has joined. Now delete the secret SETUP_CODE
   of your Worker in the Cloudflare dashboard, so that no one can use it
   again." Open **Variables and Secrets** again, delete `SETUP_CODE`,
   and tap **Deploy**.
7. Tap **Done** in Sync.

Delete the secret even though a used code does not work again. The
server remembers a used code in its database, and a database put back
to an earlier day forgets it. Until you tap **Done**, Sync reminds you
under "Setup codes".

Your other phones join with a code from a phone that has joined: on it,
open Sync, **Devices**, **Add a device**, then **Show the code**. A code
works once, for 10 minutes, so each new phone needs a new one. That
needs nothing in the dashboard.

The first phone that joins an empty server with its setup code owns
it. If Sync says "This server belongs to another recovery key", and you
never joined this server with another recovery key, someone else used
your setup code. Then delete the server, its token included
([Delete everything](#delete-everything), steps 2 to 5). Deploy a new
one ([Deploy your server](#deploy-your-server), steps 3 to 8), with a
new token and the new database's ID.

## When the deploy fails

Open the failed run, and tap the failed step to see the message.

| Message | What to do |
|---|---|
| The sync server is not set up yet, so nothing was deployed. | Not an error. The environment has neither the token nor the database ID. Follow [Deploy your server](#deploy-your-server). |
| The cloudflare environment has no secret CLOUDFLARE_SYNC_API_TOKEN. | Add it ([The environment](#7-the-environment), step 4). |
| The cloudflare environment needs the variable CLOUDFLARE_ACCOUNT_ID ... | Add it, or check that it is the account ID exactly ([The environment](#7-the-environment), step 5). |
| The cloudflare environment needs the variable SYNC_D1_DATABASE_ID ... | Add it, or check that it is the database's ID exactly ([The environment](#7-the-environment), step 6). |
| The Worker shkriuss-sync does not exist. ... | Make it ([The Worker and your account ID](#3-the-worker-and-your-account-id)). The name must be exactly `shkriuss-sync`. |
| The token cannot reach the Worker shkriuss-sync. ... | The Worker `shkriuss-sync` does not exist yet ([The Worker and your account ID](#3-the-worker-and-your-account-id)), or the token is wrong: ended, for another account, a user token, made before the Worker was made again, or without Editor on `shkriuss-sync`. Make a new one ([The token](#6-the-token)) and replace the secret. |
| Wrangler could not deploy the Worker shkriuss-sync. Its message is above. | Read Wrangler's message just above it. If it names D1, R2, a binding, "Authentication error" or code 10000, see the next row. Otherwise run the workflow again. |
| A Wrangler error that names D1, R2, a binding, "Authentication error" or code 10000 | Check that the database and the bucket are named exactly `shkriuss-sync`, and that the database's ID is right. Cloudflare says that Editor on the Worker is enough to deploy it with them, so do not widen the token. If the names and the ID are right, report it on the repository's issues, with the message and no secret. |
| The self-test of this step fails: the sample ... | Nothing was deployed. The filter that keeps the server's address out of the log no longer works. Report it, with the message. |
| The Worker built here is not the one the job Check the server tested. | Nothing was deployed. Run the workflow again. |
| The self-test of the live check fails: ..., or the step ends just after "Self-test of the live check: a try that gets no answer." | The new version is deployed, but the step can no longer tell an answer from none. Report it, with the message. |
| The live server did not answer info as the sync server within two minutes. | The new version may need longer. Run the workflow again. |
| A newer commit is on main. | Not an error. The newer commit's run deploys. |
| Any other message | Run the workflow again. If it happens again, report it, with the message. |

To stop the server:

1. To stop it at once, open the Worker in the Cloudflare dashboard,
   then **Settings**, **Domains & Routes**, and turn off the
   `workers.dev` address. This lasts only until the next deploy: each
   deploy turns the address on again.
2. To keep it stopped, turn off **Backend** in your fork's **Actions**,
   as in [step 2](#2-turn-on-backend-and-only-backend). A run that has
   started goes on, so open **Backend**, open each run that has not
   finished, and tap **Cancel workflow**. Wait until none is left.
3. Open **Domains & Routes** again. If the `workers.dev` address is on,
   a run deployed meanwhile: turn it off again.

Rolling back to an older version does not stop the server: an older
version still serves sync.

## Update your server

When shkriuss.app changes the server, your fork needs the change too.
Update the server whenever you update the Sync app, and do it first: a
new server keeps speaking to every Sync app that has been released, but
a new Sync app may need a new server. When Sync says "Update your
server.", this is what it means.

1. Open shkriuss.app on GitHub, then **Security**, then **Advisories**.
   On a narrow screen, swipe the row of tabs sideways to find
   **Security**. If an advisory says that shkriuss.app's `main` or its
   owner's account was taken over, do what it says first. Then follow
   [After a takeover](#after-a-takeover) instead of the steps below.
2. Open your fork on GitHub. If it is behind, it says so above the list
   of files. Tap **Sync fork**, then **Update branch**.
3. Open **Actions**, then **Backend**. If no run started with the
   update, tap **Run workflow**, leave the branch at `main` and tap
   **Run workflow**.
4. Wait for **Deploy the server** to finish, as after the first deploy.
5. Look at the list of workflows. If the update brought a new one, turn
   it off as in [step 2](#2-turn-on-backend-and-only-backend).
6. Then update the Sync app, as
   [Install with Obtainium](../user/install.md#updates) says.

Each update runs shkriuss.app's newest Backend workflow with your
token. If shkriuss.app's `main` were taken over, a changed workflow
could deploy a server of its own and copy the token. The token deploys
only your server's Worker. There the attacker cannot open your items
and files, but sees the facts about them that the server sees
([Privacy](../user/privacy.md#sync-and-your-server)). The deployed server can
also read, change or delete anything else that your Cloudflare account
stores, such as another database or bucket, if the attacker knows its
name or ID. The attacker could keep using the token after shkriuss.app
is repaired.
[After a takeover](#after-a-takeover) ends that: the old token goes
before your fork is repaired, and a new server with a new token comes
only after.

The server moves its tables forward by itself, on its first request
after the deploy. An older version that finds tables of a newer one
answers every request with an error. So do not roll back to undo an
update.

### After a takeover

Your fork may still hold the changed workflow, and whoever changed it
may hold your token. So the old token goes first, then your fork is
repaired, and only then does a new token come in. Your server's
database may also hold what the attacker's server wrote into it, such
as a device of its own, which your server would accept after a new
deploy. So you move to a new server instead of deploying the old one
again.

1. In the Cloudflare dashboard, open **Account API tokens**
   ([The token](#6-the-token), step 1), and delete the token of your
   server. From then on, nobody can deploy with it.
2. Delete your server's Worker at once: in the dashboard, open
   **Workers & Pages**, then `shkriuss-sync`, **Settings**, and delete
   the Worker. Turning off its address is not enough: a Worker that the
   old token put in place can also run on a schedule, or answer at
   other addresses. Your phones then cannot reach the server, and say
   so.
3. In your fork, open **Settings**, then **Environments**, then
   `cloudflare`. Under **Environment secrets**, delete
   `CLOUDFLARE_SYNC_API_TOKEN`. Then no workflow of your fork has a
   token to copy.
4. Open your fork's page. Tap **Sync fork**, then **Update branch**.
   Above the list of files, it must now say that it is up to date with
   shkriuss.app. If it says that it is ahead, your fork holds changes
   that shkriuss.app no longer has: stop here and report it on the
   repository's issues. If **Backend** starts, it fails with "The
   cloudflare environment has no secret CLOUDFLARE_SYNC_API_TOKEN.",
   because the secret is gone.
5. Look at the list of workflows. Only **Backend** may be on
   ([step 2](#2-turn-on-backend-and-only-backend)).
6. Open **Actions**. Open each run that has not finished, of any
   workflow, and tap **Cancel workflow**. Wait until none is left. A run
   that the changed workflow started earlier reads the secret only when
   its job starts, so it could still read the new one.
7. Update the Sync app on every phone, as
   [Install with Obtainium](../user/install.md#updates) says.
8. Move to a new server, as for a server that someone else took:
   [Move to another server](#move-to-another-server), from step 2.
   There you clear Sync on every phone, delete the rest of the old
   server, and deploy a new one with a new token and a new database.
   Your phones keep everything, and the new server fills from them.
9. If your Cloudflare account stores anything else, such as another
   database or bucket, check it. The attacker's server could have read,
   changed or deleted it. Restore it from your own copies where you
   need to.

## What it costs

Nothing, on Cloudflare's free plan, as long as the server keeps to its
limits ([The limits](#the-limits)).

- Workers and D1 stop at the limits of the free plan. They never bill
  you.
- R2 is different: past its free amounts it bills the payment method
  you gave it, with no limit. In normal use it stays far below them.
  Notes and Meals, the apps with files, let you add up to 1 GB of
  files and 2 GB of photos on a phone, and fetch them only within those
  limits. A restore can bring more, and they send them all. R2's free
  storage is 10 GB-month a month:
  10 GB kept all month, or more for less of it
  ([The limits](#the-limits)).
- To hear of a bill before it grows, add a budget alert, once your
  account has a payment method. In the Cloudflare dashboard, open
  **Manage account**, **Billing**, then **Billable Usage**, and add a
  budget alert of a small amount, such as 1 US dollar. Cloudflare then
  sends you an email when your usage costs more. It only tells you. It
  stops nothing.
- On the paid Workers plan, also set a spending limit
  ([When the server is full](#when-the-server-is-full)). It stops the
  server, and does not only tell you.

Cloudflare's own pages give its plans and prices. They can change.

## The limits

The server is built for Cloudflare's free plan.
[sync-protocol.md](../architecture/sync-protocol.md#the-free-plan) says
how each request uses them.

| Limit | What you notice |
|---|---|
| 100,000 requests a day, for every Worker of the account together | Three phones that sync every 15 minutes use under 300. A first sync of many files uses more: a phone fetches one file a request, so 100,000 small files take each phone more than a day. |
| 10 ms of CPU time for a request | Usually nothing: Sync sends less at a time when the server runs out of time. If a single item is still too much, Sync leaves out its app, says so at that app, and goes on with your other apps. The first request of each run cannot get smaller, so it ends the run. If that goes on, Sync says "Could not reach the server." ([Known limits](#known-limits), point 4) |
| 100,000 row writes a day in D1, for every database of the account together | About 49,000 changed items a day when they go 100 at a time, and up to about 20,000 when each goes alone, fewer with more devices: about 14,000 with three. This holds if the server's database is the only one that writes. The first sync of an app with very many items takes days: 5,000 notes with 100,000 small files take a little over three. It goes on by itself. Large items fill the database first ([When the server is full](#when-the-server-is-full), point 2). |
| 5,000,000 row reads a day in D1, for every database of the account together | Nothing in normal use |
| 500 MB in one D1 database | Then the server is full ([When the server is full](#when-the-server-is-full)) |
| 5 GB in D1, for every database of the account together | Then the server is full too, even when its own database is smaller |
| 10 GB-month of storage a month in R2, for every bucket of the account together | The files. R2 counts what is stored over the month: 10 GB kept all month, or 20 GB for half of it. Deleting files later does not take back what was counted. Past it, R2 bills. |
| 1,000,000 writes and 10,000,000 reads a month in R2, for every bucket of the account together | One write for each part of a file sent, and at least one for each file deleted: R2 counts the listing of its parts as a write. One read for each part fetched, or asked about. Past them, R2 bills. |

When a day's limit is used, Sync says "The server's limit for today is
used. Sync goes on at 04:00." The time is midnight UTC, in your phone's
time. Nothing is lost: the changes wait in your apps.

Your server's address is not a secret. It is the Worker's name,
`shkriuss-sync`, and your account's `workers.dev` subdomain, which
every other Worker of your account shows too. Anyone who has the address
can ask the server whether it is in use. They can also use up its
requests for the day with requests that fail. Your data stays safe. On
the free plan, sync goes on the next day. On the paid plan, such
requests add to your bill instead, up to your spending limit, and then
stop the server ([When the server is full](#when-the-server-is-full)).
There is no rate limit that you can turn on:
Cloudflare's rate-limiting rules work only on a domain of your own, and
the server keeps its `workers.dev` address
([Known limits](#known-limits)).

## When the server is full

Sync says "The server is full. Changes wait on this phone. The
self-hosting guide says what to do."

1. Nothing is lost. The changes wait on your phones. Your phones go on
   fetching what the server has while it can still answer, but a full
   database can refuse a fetch too, so a phone may lack what the others
   sent. Sync tries to send once a day, and when you tap **Try again**.
2. The database keeps the newest version of every item you ever synced,
   and a mark for each deleted one. It never shrinks by itself.
   500 MB holds, for example, 1,200 notes of the largest size, or
   millions of small items.
3. On the free plan, all D1 databases of your account together hold
   at most 5 GB, and the server says it is full when they reach that
   too. In the Cloudflare dashboard, open **Storage & databases**, then
   **D1 SQL database**, and look at the size of each database. If they
   come to nearly 5 GB together, and `shkriuss-sync` is well under
   500 MB, the others fill the account. Delete what you no longer need
   there, and tap **Try again** in Sync. You do not need the paid plan
   then. If `shkriuss-sync` is near 500 MB, it is full itself, also a
   little under it: one send can need more room than is left.
4. To go on, your Cloudflare account needs the paid Workers plan,
   which allows a database of up to 10 GB, and no more. It has a
   monthly fee. Past the amounts it includes, Workers and D1 then bill
   for what the server uses, with no limit of their own. There is no
   rate limit, so anyone who has the address can then add to your bill.
5. Before you move, set a spending limit for Workers. In the
   Cloudflare dashboard, open **Manage account**, **Billing**, then
   **Spend Management**. In the Workers row, tap **Edit the spending
   limit**. Under **Monthly limit (USD)**, enter a small amount, such
   as 1 US dollar, and tap **Save limit**. Check that it is **On**.
   - In normal use the server stays within the amounts the plan
     includes, so it never reaches the limit.
   - At the limit, Cloudflare stops every Worker of your account that
     runs code, until the next billing month, or until you raise the
     limit. Static files that need no code stay up, such as the hub
     site in shkriuss.app's own account.
   - The limit can lag a little behind the use.
   - It leaves out the monthly fee, D1 and R2. D1 is used only through
     the server, so its reads and writes stop with it. But what the
     database stores past 5 GB bills each month, limit or not.
   - Also add a budget alert ([What it costs](#what-it-costs)).
6. Then move your account to the paid Workers plan, and tap **Try
   again** in Sync.

A new server does not help: it fills with the same items. On the paid
plan, a database that reaches 10 GB is full for good: this version has
no way on ([Known limits](#known-limits)).

## A lost device

1. On another device, open Sync, then **Devices**. Tap the lost device,
   then **Remove**, and **Remove** again to confirm. Its row goes once
   the server took the removal. If Sync says "Could not reach the
   server. Try again." or "Sync could not save. Try again.", the device
   is still in: remove it again. Also
   remove every device that you do not know, or that was added after
   you lost the phone: someone who can unlock the lost phone can add
   one. From then on the server takes nothing from them and gives them
   nothing.
2. Then tap **Add a device**, **Show the code** and **Done**. A code
   that the lost phone showed works for 10 minutes, and the new code
   ends it. Wait a minute: Sync reads the list again only once it is a
   minute old. Then open **Apps**, open **Devices** again, and remove
   any device that was added meanwhile. If you removed one, do this
   step again: such a device could have shown a code of its own, which
   works even after it is removed, until a new code ends it. If Devices
   says "Could not read the list of devices.", the list it shows is
   old: go back to **Apps**, open **Devices** again, and wait for a list
   without that line. Stop only when such a list shows no device that
   was added meanwhile.
3. If you have no device left that has joined, set up a new phone: an
   app of shkriuss.app with your 24 words, and the Sync app. Join with a
   setup code, as for the first phone
   ([Join your server](#join-your-server)). Then do steps 1 and 2 on
   it.
4. Removing does not take back keys. The lost phone still holds the keys
   of its apps, behind its screen lock. Someone who can unlock it can
   read what its apps hold. The apps cannot move to a new recovery key
   yet, so there is no way to make those keys useless
   ([Known limits](#known-limits)).
5. A removed device keeps its data and works as before, without sync.

## Move to another server

For example to another Cloudflare account, or to start again after
someone else took your server.

1. If your devices still sync with the old server, bring them all up
   to date first. The new server gets only what your devices hold, so
   the old server's copy of anything else goes when you delete it.
   - Every app that ever synced with the old server must be on a device
     that joins the new server, with sync on, also an app that only a
     phone you no longer have used. Sync lists only the apps on its own
     phone, so it cannot warn you of one that is missing. Install such
     an app on a device, set it up with your recovery key, and turn on
     its sync.
   - On each device, open Sync and tap **Sync now**. Wait until the top
     says "Synced", with a time after your tap, and every app with sync
     on reads "Up to date." If the time does not move, the run failed:
     tap **Sync now** again. An app that reads "Sync is off in Water."
     takes no part.
   - Then do it once more on each device, so that each has what the
     others sent.

   A device that does not join the new server then holds nothing that
   the others lack, except in these cases. In each, join every device
   to the new server, so that each brings what it holds:
   - A line under an app says "not sent", "skipped" or "did not match".
     Before you move, if a line says "not sent" or "skipped", update the
     apps on every device and tap **Sync now** on each again. Do not
     move while an app still says "Update Water.": the old server may
     hold the only copy of what it skipped. What stays skipped after
     that is damaged, not valid or locked with another recovery key, and
     no app of this version takes it, from the old server or the new
     one.
   - Notes shows "Not on this phone" for a file, on any device. Notes
     fetches files only while the phone holds less than 1 GB of them,
     so a file past that is only on the devices that hold it, and Sync
     still reads "Up to date." If
     it shows "Not on this phone" on every device that will join, only
     the old server holds it, and it goes when you delete the old
     server. To keep it, make room on one device first: use **Save a
     copy** on other files, then **Remove** them, which removes them on
     every phone. The copies you saved stay outside Notes. Once their
     **Undo** has ended, the file comes at Sync's next run.
   - Meals shows "Not on this phone" for a photo, on any device. It is
     the same as in Notes, with 2 GB of photos. To make room, use
     **Save a copy** on other photos, then remove them from their meal
     and tap **Save**, or delete meals. Once the **Save** is done, or
     the **Undo** of the deleted meal has ended, the photo comes at
     Sync's next run.

   If someone else took the old server, skip this step and join every
   device to the new server: such a server can say "Up to date." while
   it holds things back.
2. If someone else took the old server, do not close it: it can answer
   as it likes, and tell one phone that it closed while it goes on
   serving the others. Clear Sync's storage on every phone instead: in
   Android's Settings, open **Apps**, then **Sync**, **Storage**, and
   tap **Clear storage**. Your apps keep everything. Otherwise, if one
   of your phones has joined the old server, open Sync on it, then
   **Settings**, **Close the server**, and confirm. Then open Sync on
   each other phone and tap **Sync now**, until it too says "This
   server was closed. Nothing on this phone changed." Your apps keep
   everything. If Sync says "Could not reach the server" instead, for
   example because the old server was deleted, the close cannot end.
   Then leave the old server on each phone: open Sync, **Devices**, tap
   this phone, then **Leave the server**, **Leave** and **Leave
   anyway**. If Devices shows only "Could not read the list of
   devices.", with no device to tap, or Sync shows another problem
   instead, clear Sync's storage on that phone, as above.
3. If the new server is to be in the same Cloudflare account, delete the
   old one first ([Delete everything](#delete-everything), steps 2 to
   5): the names are fixed, so one account holds one server. The old
   token was made for the old Worker, so it goes too.
4. If the new server is to be in another account, first note the
   value of `SYNC_D1_DATABASE_ID` in the environment: step 8 checks it.
   Then deploy the new server from the same fork, or, for the owner,
   from shkriuss.app itself
   ([Deploy your server](#deploy-your-server), steps 3 to 8), with a
   new token. In the environment, replace the token and the database's
   ID. In another account, also replace the account ID
   ([The environment](#7-the-environment)). In shkriuss.app itself,
   that account ID is also the hub site's, so there the new server
   stays in the same account.
5. On one phone, tap **Join another server**, or **Join a server**, and
   join the new server with a setup code
   ([Join your server](#join-your-server)).
6. On each other phone, tap **Join another server**, or **Join a
   server** on a phone that left or was cleared, and join with a code
   from the first phone. A phone that says "The server does not know
   this phone." shows **Join again** instead: tap that.
7. Every app sees a new server and compares everything. The new server
   fills from your phones. This can take a day or more.
8. If the old server is in another account, delete it now
   ([Delete everything](#delete-everything), steps 2 to 5). Keep your
   fork and its environment: the new server needs them. If that account
   has the paid Workers plan only for the old server, end it too
   ([Delete everything](#delete-everything), step 8).

## Delete everything

1. In Sync, open **Settings**, then **Close the server**, and confirm.
   Every device stops syncing with it. Nothing on any phone is deleted.
2. In the Cloudflare dashboard, open **Workers & Pages**, then
   `shkriuss-sync`, **Settings**, and delete the Worker.
3. Open **Storage & databases**, **D1 SQL database**, `shkriuss-sync`.
   Check that its ID is the one the server used: the value of
   `SYNC_D1_DATABASE_ID` in the `cloudflare` environment on GitHub, or,
   for the old server after a move to another account, the ID you noted
   ([Move to another server](#move-to-another-server), step 4).
   - If it is, open **Settings**, and delete the database. This removes
     the locked items. For 7 days, whoever controls your Cloudflare
     account can still restore the database.
   - If it is another ID, the server used the database of that ID, and
     the locked items are there. That database is in this same
     account: a database of another account, such as the new server's
     after a move, is never the one to delete here. Open it and look
     at its tables. Delete it, as above, only if it holds nothing but the
     server's tables: `server`, `device`, `app`, `told`, `record`,
     `device_code`, `used_setup_code`, `day_writes`, `guard` and
     `day_cap`. If it holds data of your own, keep it: this guide has
     no steps to take out only the server's tables
     ([Known limits](#known-limits), point 13). Then delete
     `shkriuss-sync` too: the server never used it.
4. Open **R2 object storage**, then the bucket `shkriuss-sync`,
   **Settings**. Under **Empty Bucket**, tap **Empty** and confirm. When
   it is empty, under **Delete Bucket**, tap **Delete** and confirm.
   This removes the locked files. A bucket must be empty before it can
   be deleted.
5. Open **Account API tokens** ([The token](#6-the-token), step 1), and
   delete the token `shkriuss.app sync deploy`.
6. On GitHub, delete the environment `cloudflare` of your fork, or the
   whole fork: **Settings**, then **Delete this repository** at the
   end. In shkriuss.app itself, delete only the secret
   `CLOUDFLARE_SYNC_API_TOKEN` and the variable `SYNC_D1_DATABASE_ID`:
   the environment also holds the hub site's token and account ID.
7. On each phone, clear Sync's storage, or uninstall it. Your apps keep
   everything. To delete their data too, see "Your data" in each app's
   guide, such as [Water](../user/water.md#your-data).
8. If your account has the paid Workers plan only for this server, end
   it: deleting the Worker does not. In the Cloudflare dashboard, open
   **Manage account**, **Billing**, then **Subscriptions**. Find
   Workers Paid, tap **Cancel**, pick a reason and tap **Confirm**. It
   ends at the end of the billing period, and Cloudflare pays nothing
   back for the rest of it. Do it at least a day before the billing
   date, or the next period may be billed.

Closing alone leaves your locked items and files on the server. It
removes only your devices, the codes and the public key of your recovery
key. After it, the server refuses every request but the one that tells
Sync that it is closed. Deleting the database and the bucket is what
removes your data. That also works without closing first: your phones
then cannot reach the server, and say so. Deleting is a request:
whoever controls the server, Cloudflare included, could keep a copy.

## Known limits

Not checked on a live server yet:

1. The labels of the Cloudflare dashboard and of GitHub on this page.
   Only the token's scope and role are confirmed, from the hub site's
   set-up.
2. Whether R2 asks for a payment method on the free plan, and the steps
   of a budget alert, of a spending limit and of ending the paid plan.
3. Whether the dashboard shows the scope **Specified Workers** as this
   guide says. Cloudflare says that every customer has it, and that
   Editor on the Worker is enough to deploy it with its database and its
   bucket, but nobody has deployed it yet.
4. The CPU time a request takes on the free plan. The server's limits
   may become lower once it is measured
   ([sync-protocol.md](../architecture/sync-protocol.md#open-questions),
   question 3).
5. That Cloudflare answers a used-up day and a lack of CPU time as the
   Sync app expects, and that the server knows a full database from
   D1's own messages.

Limits of this version:

6. There is no rate limit. Anyone who has the address can use up the
   day's requests. On the paid plan, they add to your bill, up to your
   spending limit.
7. Cloudflare Access cannot guard the server: the Sync app cannot send
   its token.
8. The marks of deleted items stay on the server for good. So do the
   parts of a file that a phone sent before it was lost, if it never
   sent the file's item.
9. The apps cannot move to a new recovery key yet, and Sync cannot
   move a server to one. An app that is set up again with new words
   stops syncing with the server and says so. Moving to a new server
   and joining it with the new key is the way out, but nobody has tried
   it yet.
10. The name `shkriuss-sync` is fixed, so one Cloudflare account holds
    one server.
11. A database that reaches 10 GB on the paid plan stays full. It never
    shrinks, and a new server fills with the same items.
12. Each update runs shkriuss.app's newest Backend workflow with your
    token. A takeover of shkriuss.app's `main` can deploy a server of
    its own and copy the token. That server can also read, change or
    delete anything else that your Cloudflare account stores, such as
    another database or bucket, if the attacker knows its name or ID.
    Cloudflare needs no permission on a database or bucket to give a
    Worker access to it
    ([Bindings](https://developers.cloudflare.com/workers/authorization/#bindings)).
    The token keeps working until you delete it. That server can also
    write into your database, for example a device of its own, which
    your server would accept after a new deploy. So after a takeover
    you move to a new server ([After a takeover](#after-a-takeover)).
13. If `SYNC_D1_DATABASE_ID` named a database that holds data of your
    own, the server made its tables there. This guide has no steps to
    take out only those tables, so the locked items stay in that
    database while you keep it.
