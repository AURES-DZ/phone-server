# Remote access guide

Access your Android home server remotely with Tailscale or Cloudflare Tunnel,
following the setup video and steps for private access from anywhere.

- Web guide (video + steps): https://mecheri-abdellatif-dz.github.io/phone-server/guides/remote-access/
- Arabic: https://mecheri-abdellatif-dz.github.io/phone-server/ar/guides/remote-access/
- In-app: Dashboard -> Modules -> Tailscale / Tunnel settings; the exact
  endpoint and authentication requirements come from the module metadata
  (never from hard-coded URLs).
- Security: never expose the dashboard port directly to the internet without
  the tunnel/authentication configured by the module; tokens and keys are
  never shown in the UI or logs.
