# 0047 A sync token for all Workers, in an account of its own

- Status: Accepted
- Date: 2026-12-06
- Source: the owner's answer at prompt R9, in the pull request of Sync
  step 5.5, the self-hosting guide. Claude asked what the guide says
  for an account that does not offer the scope Specified Workers, and
  the owner chose "All Workers, own account".

## Context

- Point 4 of [0043](0043-backend-tools-tests-and-deploy.md) says that
  the sync server's deploy token reaches one Worker only: an account
  API token with Editor on the Worker `shkriuss-sync` only, the scope
  that Cloudflare calls **Specified Workers**.
- It is not known whether every Cloudflare account offers that scope
  ([the self-hosting guide](../self-hosting/guide.md#known-limits)).
  Without it, the guide had no way on: it said to stop and report it.
- The hub site's token falls back to **All Workers** when the scope is
  missing ([0023](0023-hub-site-hosting-and-deploy.md),
  [site.md](../development/site.md#if-your-account-does-not-offer-specified-workers)).
  That token could change every Worker of the account, the sync server
  included.

## Decision

1. Where the account offers **Specified Workers**, nothing changes: the
   token has Editor on `shkriuss-sync` only.
2. Where it does not, the token has **All Workers** with **Editor**, and
   only in a Cloudflare account that holds no other Worker and is kept
   so. The token then still reaches one Worker.
3. The token still has no permission on D1, R2 or a zone.
4. As soon as the account offers **Specified Workers**, the user makes a
   new token with it and replaces the secret. Once a deploy works with
   it, the user deletes the old token: replacing the secret does not end
   it.

## Options rejected

- **All Workers in any account.** The token could change every Worker of
  that account, such as a site.
- **Stop and report.** People whose account lacks the scope could not
  deploy at all.

## Consequences

- This extends point 4 of 0043 for accounts without the scope.
- The self-hosting guide's token step says it, and that such a token
  could change any Worker added to the account later.
- Point 2 of the threat model's section on the site and the server
  still holds: each deploy token reaches one Worker.
- In shkriuss.app's own account, which holds the hub site, the sync
  token must have the scope **Specified Workers**.
