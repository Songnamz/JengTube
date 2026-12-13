# Error-report Worker

Receives error reports from the app (`report/ErrorReporter.kt`) at
`https://jengtube.songnam.xyz/api/report` and files them as GitHub issues. Repeats of the same
error are added to the same issue as comments, and the title shows the count (`· ×5`).

Runs on the Cloudflare Workers free plan (100,000 requests a day). The GitHub token is a Worker
secret and is never in the app.

## Setup

1. **Private repo for reports:** create `JengTube-errors` (Private) on GitHub. Reports include video
   links and phone models, so keep them out of the public repo. In it, create the label `error-report`
   (Issues → Labels → New label).
2. **Token:** GitHub → Settings → Developer settings → Fine-grained tokens → Generate new token.
   Repository access: only `JengTube-errors`. Permissions: Issues → Read and write. Pick the longest
   expiry (or none) and copy the token.
3. **Worker:** Cloudflare dashboard → Workers & Pages → Create → Worker → name it `jengtube-report` →
   Deploy, then Edit code, paste `worker.js`, Deploy.
4. **Settings → Variables and Secrets:**
   - `REPO` (Text): `Songnamz/JengTube-errors`
   - `GITHUB_TOKEN` (Secret): the token from step 2
5. **Settings → Domains & Routes → Add → Route:** `jengtube.songnam.xyz/api/*`, zone `songnam.xyz`.
   The WAF skip rule for `jengtube.songnam.xyz` lets the app's requests through.

## Test

```
curl -X POST https://jengtube.songnam.xyz/api/report -H "X-JengTube-Report: 1" -H "Content-Type: application/json" -d "{\"stage\":\"test\",\"message\":\"Hello from curl\",\"appVersion\":\"test\"}"
```

It should answer `{"ok":true,"issue":1}` and the issue appears in `JengTube-errors`.
Sending it again adds a comment and changes the title to `· ×2`.
