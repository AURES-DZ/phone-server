# go-jose v3 with the security fixes backported

This folder is `github.com/go-jose/go-jose/v3` **v3.0.5**, the last release of that line, with the
fixes from the maintained v4 line backported. It exists because upstream never shipped a v3 release
with these fixes, and caddy pulls v3 through `github.com/smallstep/certificates`.

`native/build.sh` builds caddy against this copy:

```
go mod edit -replace github.com/go-jose/go-jose/v3=$here/go-jose-v3-patched
```

## Patches applied

| Advisory | File | Change |
|---|---|---|
| GO-2026-6812 (stack exhaustion parsing nested JSON) | `json/scanner.go` | `maxNestingDepth = 10000`; `pushParseState` fails past it instead of recursing |
| GO-2026-6811 (panic in CBC-HMAC) | `cipher/cbc_hmac.go` | `unpadBuffer` rejects an empty buffer instead of slicing out of range |
| GO-2026-6813 (other CBC-HMAC panics) | `cipher/cbc_hmac.go` | `NewCBCHMAC` returns an error for an unsupported key size instead of leaving the hash nil |
| GO-2026-6810 (DoS parsing RSA JWKs) | `jwk.go` | `MaxRSAModulusBits = 4096`; RSA public and private keys with a larger modulus are refused |

Each change carries a comment naming its advisory. Nothing else was modified: the module path stays
`github.com/go-jose/go-jose/v3`, so existing imports keep working, and the public API is unchanged.

## Verified

With Go 1.27 on the host (`go build ./...` and `go vet ./...` are clean), a small program that
imports this module through a `replace` confirmed:

```
deep json      -> err=invalid character '[' exceeded max depth
cbc-hmac key   -> err=crypto/aes: invalid key size 4
rsa jwk huge   -> err=go-jose/go-jose: invalid RSA key, modulus too large
rsa jwk normal -> err=<nil>
```

Remove this folder and the `replace` once upstream ships a fixed v3 (or once caddy drops v3).

Licence: Apache-2.0, see `LICENSE` (upstream, unchanged).
