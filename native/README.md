# Native binaries — dependency and security policy

`build-all.sh` fetches upstream release tags and compiles them into `app/src/main/jniLibs`, one
shared object per ABI. Upstream tags routinely lag dependency security fixes, so the committed
manifests are **not** the last word:

1. `native/go-security-deps.txt` pins the fixed version of every dependency the build must
   override, per service (caddy, cloudflared, tailscaled, sshd). `patchdeps()` in `build.sh`
   applies them with `go get` inside each fetched source tree before an
   `-mod=mod` build, and `sshd/` runs `go mod tidy` first.
2. `native/go-jose-v3-patched/` is a backported copy of `go-jose/v3`: the last upstream release
   (v3.0.5) is still affected by its JSON, CBC-HMAC and RSA-modulus advisories. Caddy builds
   against this copy through a `replace` directive added in `build.sh`.
3. `native/sshd/go.mod` pins `github.com/pkg/sftp` at the version that fixes GO-2026-7077 (data
   race on `Request.Method`), so a scanner reading the committed manifest sees the fixed release.

## Why OSV still reports the archived manifests

OSV-Scanner reads the *committed* `go.mod`/`go.sum` of the three fetched upstream trees only if
they are committed here; they are not. The only committed manifests are `native/sshd/go.mod`,
`native/go-jose-v3-patched/go.mod` and `native/go-security-deps.txt`. The latter is a pin list,
not a module graph, so a scanner may report its versions as if they were unresolved requirements.
The effective build inputs are the versions applied by `patchdeps()`; they are the ones that
matter for the shipped binaries.

## Verification

- `grep -n . native/go-security-deps.txt` — the effective pins.
- `native/build.sh` — the two places that rewrite module graphs (`go mod tidy`, `patchdeps`).
- The `apk` CI job builds every ABI from these inputs, so a pin that does not resolve fails there
  rather than shipping silently.

When an advisory is fixed upstream in a release that is already newer than the pin, lower the
entry in `go-security-deps.txt` rather than editing a fetched tree by hand.
