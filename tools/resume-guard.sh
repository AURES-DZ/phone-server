#!/bin/sh
# Resume guard for a new session (ROADMAP, Review 15 December 2026).
# A stale checkout silently edits superseded files, so before starting work:
#   1. fast-forward this checkout to origin/my-main (refuses to diverge),
#   2. regenerate the machine-readable resume index,
#   3. print the ledger checkpoint to read next.
# Run from anywhere:  sh tools/resume-guard.sh
set -eu
cd "$(dirname "$0")/.."

if [ -n "$(git status --porcelain)" ]; then
  echo "resume-guard: working tree is dirty — commit or stash before resuming:" >&2
  git status --short >&2
  exit 1
fi

git fetch origin my-main
git merge --ff-only origin/my-main
node tools/handoff.mjs
echo
sed -n '/^## Current checkpoint/,/^## State vocabulary/p' docs/EXECUTION-MASTER-LEDGER.md | sed '$d'
