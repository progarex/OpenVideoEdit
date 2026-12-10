# Public privacy policy

Deployed with the user's authorization on 2026-12-03:

**https://corto-studio-privacy.broken-spirals.workers.dev/**

The equivalent clean path `/privacy-policy` also serves the policy.
Use the root HTTPS address as the privacy-policy URL in Play Console.

**0.2.1 policy refresh pending (2026-12-03):** the canonical local HTML now
describes Studio-only0.2.1 and retained historical Classic data. A redeploy
dry-run passed, but the live deployment failed because the CLI could not
refresh its OAuth token. The live page/version/hash recorded below is the
earlier policy, not the new local file. Reauthenticate the account named in
the configuration and rerun the documented deployment; do not replace the
site from a different Cloudflare account.

## What was published

- Canonical source: [privacy-policy.html](../privacy-policy.html).
- Cloudflare Worker: `corto-studio-privacy`, static assets only.
- Current deployment version: `ad4981ba-0fb9-4497-afee-d560b6bb1891`.
- Account: the currently authenticated CLI/integration account explicitly
  selected in [cloudflare.config.ts](cloudflare.config.ts).
- No subscription, domain purchase, DNS record, database, KV, R2 bucket,
  application server, analytics script or Android permission was added.
- Requests are served as static assets, which Cloudflare documents as free
  and unlimited; no paid plan was enabled. No custom Worker code is invoked.
- The policy uses the existing public `progarex/OpenVideoEdit` issue tracker
  as a contact mechanism and warns against posting sensitive information.
  No account-login email or invented legal identity was published.

The app's own offline processing and this website's Cloudflare connection/
security metadata are described separately. The policy does not invent an
age rating, support-email retention period, privacy certification or Google
approval. The owner still needs a working public support email for the Play
listing and must confirm that the public maintainer identity matches that
listing. A dedicated private privacy-contact channel can replace the public
tracker when the owner supplies one.

## Redeploy

Use the already installed Cloudflare `cf` CLI and its existing authenticated
profile. Do not copy tokens or OAuth files into this repository.
Run from the repository root in PowerShell:

```powershell
$root = (Get-Location).Path
$assets = Join-Path $root 'app\build\privacy-site'
New-Item -ItemType Directory -Force -Path $assets | Out-Null
Copy-Item -LiteralPath 'docs\google-play\privacy-policy.html' -Destination (Join-Path $assets 'index.html')
Copy-Item -LiteralPath 'docs\google-play\privacy-policy.html' -Destination (Join-Path $assets 'privacy-policy.html')
Copy-Item -LiteralPath 'docs\google-play\privacy-site\_headers' -Destination (Join-Path $assets '_headers')
Push-Location 'docs\google-play\privacy-site'
try {
    cf.cmd deploy $assets --dry-run --no-provision
    if ($LASTEXITCODE -ne 0) { throw 'Privacy deployment validation failed.' }
    cf.cmd deploy $assets --no-provision --message 'Update Corto Studio privacy policy'
    if ($LASTEXITCODE -ne 0) { throw 'Privacy deployment failed.' }
} finally {
    Pop-Location
}
```

Only the generated three-file assets folder is uploaded, not the repository,
release APK, credentials, screenshots or developer documentation. No npm
package installation or separate build framework is needed. Generated CLI
output under `.cloudflare/` is ignored. Do not add a Worker entrypoint,
`run_worker_first`, analytics or paid bindings incidentally.

## Verification actually performed

- Public anonymous browser, web-fetch and curl access succeeded, without
  login, to the root and `/privacy-policy`.
- Both routes returned HTTP200 `text/html` and exact source bytes:
  SHA256 `239b8332848a61f7fae692eab7cb17ea011b61127e05da556aeef749ada7fa02`.
- The response has CSP, `nosniff`, frame denial, no-referrer and restrictive
  camera/microphone/geolocation headers; no `Set-Cookie` or attachment header.
- Unknown routes return404; no success-shaped fallback.
- Browser rendering checked at390x844 and1440x1000 with no horizontal
  overflow. One main heading, no client scripts and no forms.
- Cloudflare account subscriptions remained empty after deployment; existing
  unrelated Workers were not changed.
- A default Python `urllib` client was rejected by Cloudflare error1010.
  Cloudflare documents this browser-signature filtering for `workers.dev`;
  it cannot be disabled there. Normal browser and curl checks succeeded.
  Do not misreport that Python check as passed or weaken unrelated security.
  If a specific reviewer/client is blocked, use an owner-supplied custom
  domain with reviewed security settings rather than promising every bot access.

Official references:

- [Static asset billing](https://developers.cloudflare.com/workers/static-assets/billing-and-limitations/)
- [Cloudflare CLI static deploy](https://developers.cloudflare.com/cf/projects/#deploy-a-static-assets-directory)
- [Cloudflare error1010](https://developers.cloudflare.com/support/troubleshooting/http-status-codes/cloudflare-1xxx-errors/error-1010/)

## Remaining submission work

Hosting the policy does not add a policy link inside the signed Android app.
That in-app surface, Play listing contact, audience/IARC, legal/rights and
other release gates remain separate. The signed release/old submission ZIP
were not rebuilt or replaced for this website-only task; their bundled draft
is historical and should not be used as the current hosted policy.
