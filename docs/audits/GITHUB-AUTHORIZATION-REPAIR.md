# GitHub Authorization Repair — GH-INTEGRATION-WRITE-403

Repository: AURES-DZ/phone-server | Target branch: my-main | Protected: main (untouched)
Date: 2026-12-18 | Identity used for tests: GAPGS vault PAT (mecheri-abdellatif-dz) — see limitation note.

## 1. Initial state
- ChatGPT connector: reads OK; update_file -> 403 "Resource not accessible by integration".
- Repo metadata for owner token: admin/push/maintain/triage/pull = true.
- GAPGS PAT path: contents writes + PR creation already proven (2026-12-18).
- Actions secret PHONE_SERVER_GITHUB_TOKEN: authenticated + read OK; git push denied (403)
  until rotated to the proven token via sealed-box API; verification run then SUCCEEDED.

## 2. Root cause
The failing identity is the ChatGPT connector's GitHub App installation token, NOT the
user's personal permissions. Installation tokens carry only the permissions granted to
the app installation on that repository at mint time; they do not inherit the owner's
admin rights. Evidence: identical operations succeed today with the user's own PAT
(contents update on docs/ROADMAP.md commit 4e897f52, PR #49 created+closed), while the
connector token is rejected with the integration-scoped 403. Effective app permissions
cannot be enumerated with a user PAT (installations API requires an app token: 403).

## 3. Permission matrix (effective, verified)
| Identity | Contents | Pull requests | Metadata | Refs create | Git push | Evidence |
|---|---|---|---|---|---|---|
| Owner PAT (GAPGS vault) | write | write | read | 403 via refs API (PAT limitation) | write | PUT 201/200; PR 201; dry-run+clone push |
| Actions secret (after rotation) | write | write | read | n/a (git transport) | write | run 50379732114 success |
| Actions secret (before rotation) | read-only effective | read-only | read | 403 | 403 denied | run 50379028315 failure logs |
| ChatGPT connector token | READ FAILS to write (403 integration) | unknown | read | unknown | unknown | user-reported update_file 403 |

## 4. Corrections applied
- GAPGS side: none needed (already full write via owner PAT).
- Actions secret: rotated via sealed-box API to the proven token (PUT 204); verified by workflow run.
- ChatGPT connector: NOT correctable from OpenCode (see limitations). Owner action below.

## 5. Commands / API checks (secrets redacted)
- GET /repos/AURES-DZ/phone-server -> perms admin/push true; owner type Organization.
- GET /user -> login mecheri-abdellatif-dz (scopes header absent: fine-grained/classic PAT).
- GET /user/installations -> 403 (app-authorized token required by design).
- PUT contents docs/ROADMAP.md @my-main (sha 973aa54491be) -> 200 commit 4e897f520026; readback OK.
- POST pulls my-main->main -> 201 PR #49; PATCH close -> merged=false.
- Actions workflow runs 50378759403 (refs 403), 50379028315 (push denied 403),
  50379732114 (success after rotation; temp branch created, file verified, branch deleted).
- Authorization repair controlled test: see section 6.

## 6. Write/read/delete test results
Controlled test via GAPGS identity (git transport, branch gapgs-authz-test-1797626308):
1. Created temp branch from my-main HEAD: OK.
2. Committed .gapgs-authz-test.txt on temp branch: OK (push [new branch]).
3. Read back via Contents API: 200, marker content matched (file sha prefix 22d4892e7964).
4. Deleted temp branch via git push --delete: OK; ref re-check returns 404 (gone).
5. main HEAD unchanged: 6138ed3a52f7 before and after.
Note: this proves the GAPGS PAT path. It is NOT proof of the ChatGPT connector's
own token (separate identity — see section 8). The Actions-secret path was
separately proven by workflow run 50379732114 (success).

## 7. main untouched confirmation
main HEAD before: 6138ed3a52f72b15f9a411493c9f4b472da1a44a — re-verified after tests: UNCHANGED.

## 8. Remaining limitations / owner action (smallest step)
In github.com: Settings -> Applications -> ChatGPT/OpenAI app -> Configure ->
Repository access: AURES-DZ/phone-server only; Contents = Read and write,
Pull requests = Read and write, Metadata = Read-only -> Save. Then in ChatGPT
reconnect the GitHub connector so a NEW installation token is minted (changing
settings does not update already-issued tokens). Retest update_file.

## 9. Final status
PARTIAL — GAPGS + Actions paths proven end-to-end with real write/read/delete tests;
ChatGPT connector boundary is external (owner UI grant + reconnect). No merge to main.
