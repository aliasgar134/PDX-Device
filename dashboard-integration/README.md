# Dashboard integration (into PerJarvis JARVIS app)

The JARVIS dashboard itself lives in `aliasgar134/PerJarvis`
(`dashboard/components/jarvis-app.tsx`). This folder holds the minimal,
additive Devices-section patch that connects it to this repo's backend:

- `jarvis-dashboard-devices.patch` — generated against PerJarvis `main`
  (`dashboard/` was unchanged by Session-2's v0.2 commits, so it applies
  cleanly). Adds: pairing-code generation (hash-only storage), cloud
  shared-files list + signed download, recent sync events, and device
  `device_key`/model/IP display. Loading is tolerant: before the
  `20261213120000` migration is applied live, the panels say so honestly
  instead of breaking the dashboard. Verified with typecheck + 6/6
  dashboard tests + `next build`.

Apply in a PerJarvis clone (on a feature branch, never force-push main):

```sh
git checkout -b session1/pdx-dashboard-devices
git apply /path/to/PDX-Device/dashboard-integration/jarvis-dashboard-devices.patch
cd dashboard && npm ci && npm run typecheck && npm test && npm run build
git commit -am "Devices: PDX pairing + cloud shared files (PDX-Device backend)"
```

Requires this repo's migration + functions deployed first
(`docs/PDX_DEVICE_API.md` §8) for the panels to become active.
