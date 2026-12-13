# AliOS private library — deployment gate

This is a deployment runbook, not a deployment record. No Vercel project or Supabase project was present in the connected accounts when this source was checked. No cloud URL, credential, database, deployment, or health result is established. **Do not invent or substitute one.**

## Architecture and guardrails

- `web/` is a Node 20 Vercel project containing a static owner-only library and small serverless APIs.
- APK bodies are uploaded from the browser directly to a **private** Supabase Storage bucket using a signed upload URL. Downloads use a short-lived signed Storage URL. Vercel Functions only handle metadata and signed-link requests; they never proxy APK bytes.
- Supabase Auth magic links are used for the single configured owner. Every API verifies the access token with Supabase Auth and compares the user UUID with `ALIOS_OWNER_USER_ID`.
- The Storage bucket and database are private. Do not expose the service-role key to browser JavaScript, the TV, or the public repository.
- Cloud commands are limited to `publish_release` and `revoke_release`. PostgreSQL issues one-use command records that expire after 60 seconds, applies a per-owner rate limit, enforces idempotency keys, and writes audit events transactionally. There is no shell, Terminal, root, arbitrary file browsing, or arbitrary command API.
- The browser calculates and displays a SHA-256 before upload; a privileged owner remains responsible for verifying the APK signature and hash independently before publishing or installing.

## Supabase owner setup

1. Create a Supabase project in the owner’s account and create/confirm the one owner Auth user. Do not enable public sign-up. Enable email OTP/magic-link sign-in.
2. Apply `supabase/migrations/202610200001_alios_cloud.sql` once in the project SQL editor. It creates the private `alios-apks` bucket, owner-scoped release metadata, private command/audit/rate-limit tables, and the service-role-only RPCs.
3. In Auth URL configuration, set the Site URL to the eventual production origin and allow only the exact production redirect URL. Add a preview URL only if it is explicitly needed and isolated from production data.
4. Configure Storage CORS for the exact Vercel origin(s) that will upload. Permit `PUT`/preflight and the `content-type` and `x-upsert` headers. Keep the bucket private; do not create public read policies.
5. Record the project URL, public anon key, service-role key, and the owner user UUID from Supabase Auth. Treat the service-role key as a server secret.

## Vercel configuration

1. Create a Vercel project only after the Supabase project is ready. Set the project root directory to `web`, framework preset to **Other**, output directory to `public`, and Node runtime to 20 or newer. No frontend build or package dependency is required.
2. Add these environment variables to **Production only** by default:

   | Name | Value / handling |
   |------|------------------|
   | `SUPABASE_URL` | The actual project URL (`https://…supabase.co`) |
   | `SUPABASE_ANON_KEY` | Supabase public anon key; server configuration only |
   | `SUPABASE_SERVICE_ROLE_KEY` | Service-role key; mark sensitive/encrypted, never expose to the browser |
   | `ALIOS_OWNER_USER_ID` | UUID of the confirmed owner Auth user |
   | `ALIOS_STORAGE_BUCKET` | Optional; use `alios-apks` if unset |

   Do not set production service credentials on Preview or Development targets. Use a separate non-production Supabase project for previews if those environments are ever needed.
3. Configure Supabase Auth’s allowed redirect URL to the exact final Vercel production origin before testing the magic-link flow. The site uses restrictive same-origin browser policy and expects the default `*.supabase.co` project hostname.
4. Deploy only after a signed 0.9.0 APK has passed the owner-side build, signature, package/version and hash checks. No deploy command is included here because no real project or credentials were available.

## Local checks

From the repository root:

```sh
cd web
npm test
find . -name '*.js' -type f -print0 | xargs -0 -n1 node --check
```

These checks validate pure input rules and JavaScript syntax only. They do not test Vercel routing, Supabase Auth, Storage CORS, SQL execution, email delivery, signed links, actual APK transfer, production security headers, or deployment health. Those remain **PENDING** until the owner configures real projects and credentials.

## Required live verification

- The owner’s magic link signs in; any other Auth user receives 403.
- Anonymous requests cannot list releases, mint download/upload links, or issue/execute commands.
- Upload a known signed test APK and confirm the browser sends its bytes to Supabase Storage directly; inspect Vercel function/network traffic to confirm no APK bytes pass through Vercel.
- Verify the stored object remains private, link expiry is 60 seconds for downloads, and revoke prevents new download links.
- Verify publish/revoke commands reject arbitrary action names, expire after 60 seconds, replay idempotently, rate-limit issuance, and create audit rows.
- Confirm the displayed SHA-256 against an independent local hash and confirm the APK signature with the owner’s existing key before any install.
- Check CSP, HTTPS, redirects, CORS, and logs. Do not copy secrets or the Android keystore into `web/`.
