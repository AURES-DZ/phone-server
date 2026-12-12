#!/usr/bin/env node
// Secret scan for CI: high-signal credential shapes only, so it cannot fail on prose, test
// fixtures or a documented example. History already contains test placeholders, so this scans the
// working tree; the GitHub Actions job still runs on every push and pull request.
//
// Run: node tools/secret-scan.mjs
import { readdir, readFile, stat } from "node:fs/promises";
import path from "node:path";

const ROOT = path.resolve(import.meta.dirname, "..");
const SKIP_DIRS = new Set([".git", "build", ".gradle", "node_modules", ".idea", "out", "dist"]);
const SKIP_FILES = new Set(["tools/secret-scan.mjs"]);
// Published fixtures and docs may contain realistic-looking placeholders; the source tree may not.
const SKIP_PREFIX = /^(app\/src\/(?:test|androidTest)\/|tests\/|docs\/|app\/src\/main\/assets\/)/;

const RULES = [
  { name: "GitHub token", pattern: /\bgh[pousr]_[A-Za-z0-9]{36,}\b/g },
  { name: "GitHub fine-grained token", pattern: /\bgithub_pat_[A-Za-z0-9_]{60,}\b/g },
  { name: "AWS access key", pattern: /\bAKIA[0-9A-Z]{16}\b/g },
  { name: "Slack token", pattern: /\bxox[baprs]-[A-Za-z0-9-]{20,}\b/g },
  { name: "Phone Server MCP token", pattern: /\b(?:ps|hdm)_[0-9a-f]{64}\b/g },
  { name: "Private key", pattern: /-----BEGIN (?:[A-Z ]* )?PRIVATE KEY-----([A-Za-z0-9+/=\s]{200,})-----END (?:[A-Z ]* )?PRIVATE KEY-----/g },
];

async function* walk(dir) {
  for (const entry of await readdir(dir, { withFileTypes: true })) {
    if (entry.isDirectory()) {
      if (!SKIP_DIRS.has(entry.name)) yield* walk(path.join(dir, entry.name));
    } else if (entry.isFile()) {
      yield path.join(dir, entry.name);
    }
  }
}

const findings = [];
for await (const file of walk(ROOT)) {
  const rel = path.relative(ROOT, file).replaceAll(path.sep, "/");
  if (SKIP_FILES.has(rel) || SKIP_PREFIX.test(rel)) continue;
  const info = await stat(file);
  if (info.size > 2_000_000) continue; // generated blobs are not source
  let text;
  try { text = await readFile(file, "utf8"); } catch { continue; }
  if (text.includes("\u0000")) continue;
  for (const rule of RULES) {
    for (const match of text.matchAll(rule.pattern)) {
      const line = text.slice(0, match.index).split("\n").length;
      findings.push({ file: rel, line, rule: rule.name, sample: match[0].slice(0, 12) + "…" });
    }
  }
}

if (findings.length) {
  console.error(`Found ${findings.length} possible secret(s):`);
  for (const f of findings) console.error(`  ${f.file}:${f.line}  ${f.rule}  ${f.sample}`);
  console.error("Remove the secret, rotate it, and keep only a documented placeholder.");
  process.exit(1);
}
console.log(`Secret scan clean: ${[...RULES.map(r => r.name)].join(", ")}.`);
