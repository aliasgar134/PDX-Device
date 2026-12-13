# AliOS OpenCode text client — owner gate

AliOS exposes an optional text-only phone page at `http://<TV-LAN-address>:8090/code`. The OpenCode engine must run on a trusted PC/server; it is not installed, bundled, forked, or proxied through Vercel/Supabase. Enter the PC/server origin, server username, and password in **TV Settings → OpenCode**. All three values are held in memory only, are not written to preferences or backups, and are never sent to the phone; re-enter them after AliOS restarts. A paired Phone Remote session is required to use `/code`.

## Important: live policy verification is required first

No OpenCode server URL or credentials were supplied for this work, and no live server test has been performed. **Do not connect or send a prompt until the owner has verified that the exact OpenCode server/version enforces a session-level wildcard deny against every tool call.** The TV UI requires an explicit owner attestation before connecting. That checkbox is not a test result and does not establish that the server is safe; it records the owner's external verification decision. Keep the feature disconnected if that verification has not been completed.

When connecting, the client creates a fresh session with exactly one rule:

```json
[{"action":"*","resource":"*","effect":"deny"}]
```

The server must echo that exact, singleton rule in the newly created session and in a subsequent session-info read. Before **each** prompt, AliOS reads session info again and disconnects if the rule is absent or changed. The prompt body contains only `text`; no files, attachments, agent attachments, command routes, shell routes, terminal routes, permission-reply routes, or file-browsing routes are called. The client reads completed assistant messages and returns text parts only; reasoning and tool contents are discarded. A session is deleted when the owner disconnects or the TV activity is destroyed (best effort if the PC/server is offline).

These checks are fail-closed protocol checks, not proof that an arbitrary or modified OpenCode server actually enforces its policy. Use HTTPS off the private LAN. Plain HTTP is accepted only for RFC1918 IPv4 addresses or `.local` names. Redirects are rejected so Basic credentials cannot be forwarded to another origin. Standard TLS certificate validation remains enabled.

## Owner verification checklist

1. Use a disposable, trusted PC/server instance, not a daily-driver project with valuable files or credentials. Review the exact OpenCode version and its permission enforcement behavior.
2. Configure the instance so a session created with the wildcard deny rule cannot execute **any** tool. Use a harmless isolated test setup; do not verify by granting access to real files or by running arbitrary shell commands.
3. Verify that the API echoes the exact session rule on creation and session-info reads, and that an attempted tool invocation is denied by the server. Record the exact version and result outside this repository.
4. Only after that check, connect from AliOS and check **“I tested this exact OpenCode server…”**. The client will still abort if the API shape or rule differs.
5. Confirm ordinary text prompts return assistant text, and confirm disconnect removes the AliOS-created session. Never enter passwords, secrets, device credentials, or private source into `/code`.

## Implemented endpoints and limits

The client calls only session create, session info, text prompt, session message list, and deletion endpoints. Phone routes are PIN-cookie protected and LAN-only: `GET /api/code/status` and `POST /api/code/message` (maximum 2,000 decoded characters and 32 KiB encoded body; three prompts per IP per minute). The phone has no connection form, server URL, username, password, session identifier, shell, terminal, tool, attachment, or file control. Replies are escaped as JSON on the TV and inserted as text in the browser.

## Current verification status

- Code path: implemented; no real-server test was possible.
- OpenCode connection, wildcard permission enforcement, PC connectivity, and prompt round-trip: **PENDING owner-side live verification**.
- Android build, APK signing, install, and physical-TV UI: **PENDING owner-side tool/device gates**; see `BUILD_STATUS.md` and `TESTPLAN.md`.
