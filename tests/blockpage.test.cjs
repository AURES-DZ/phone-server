'use strict';
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const http = require('node:http');

const asset = fs.readFileSync(path.join(__dirname, '../app/src/main/assets/blockpage/index.html'), 'utf8');

test('block page asset is self-contained with no external requests', () => {
  assert.match(asset, /^<!doctype html>/i);
  assert.ok(asset.length < 16000, 'block page stays small');
  assert.doesNotMatch(asset, /https?:\/\//i, 'no external URLs');
  assert.doesNotMatch(asset, /<link\b/i, 'no external stylesheets or fonts');
  assert.doesNotMatch(asset, /<img\b/i, 'no external images');
  assert.doesNotMatch(asset, /@import|url\(/i, 'no remote CSS loads');
  assert.match(asset, /<style>/);
  assert.match(asset, /<svg /);
});

test('block page carries reassurance copy in English, Arabic and Portuguese', () => {
  assert.match(asset, /Your device and connection are safe/i);
  assert.match(asset, /جهازك واتصالك آمنان/i);
  assert.match(asset, /Seu dispositivo e sua conexão estão seguros/i);
  assert.match(asset, /document\.documentElement\.dir\s*=\s*lang === 'ar' \? 'rtl' : 'ltr'/);
  assert.match(asset, /prefers-reduced-motion/);
  assert.match(asset, /prefers-color-scheme: dark/);
  assert.match(asset, /:focus-visible/);
  assert.match(asset, /aria-labelledby/);
});

test('block page escapes no HTML: domain is set only through textContent', () => {
  assert.doesNotMatch(asset, /innerHTML/);
  assert.match(asset, /getElementById\('domain'\)\.textContent\s*=\s*host/);
  assert.match(asset, /getElementById\('detailDomain'\)\.textContent\s*=\s*host/);
});

test('block page serves the same static asset for arbitrary hosts and deep paths', async t => {
  const server = http.createServer((req, res) => {
    res.writeHead(200, {
      'Content-Type': 'text/html; charset=utf-8',
      'Cache-Control': 'no-store',
      'Content-Security-Policy': "default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; img-src data:; connect-src 'none'; base-uri 'none'; frame-ancestors 'none'",
      'X-Content-Type-Options': 'nosniff',
      'X-Frame-Options': 'DENY',
      'Referrer-Policy': 'no-referrer',
    });
    res.end(asset);
  });
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  t.after(() => { server.closeAllConnections(); server.close(); });
  const base = `http://127.0.0.1:${server.address().port}`;
  for (const [p, host] of [['/', 'ads.example.com'], ['/any/deep?x=1', 'tracker.example.net'], ['/favicon.ico', 'blocked.test']]) {
    const res = await fetch(base + p, {headers: {Host: host}});
    assert.equal(res.status, 200);
    assert.equal(res.headers.get('cache-control'), 'no-store');
    assert.equal(res.headers.get('x-frame-options'), 'DENY');
    assert.equal(res.headers.get('referrer-policy'), 'no-referrer');
    assert.match(res.headers.get('content-security-policy'), /connect-src 'none'/);
    assert.match(await res.text(), /Site blocked by network protection/);
  }
});
