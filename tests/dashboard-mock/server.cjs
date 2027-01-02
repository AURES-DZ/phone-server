#!/usr/bin/env node
'use strict';
// Local, dependency-free simulation. It never executes commands, contacts providers,
// sends packets or writes uploaded files to disk. See README.md for API coverage.
const http = require('node:http');
const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const net = require('node:net');
const zlib = require('node:zlib');
const F = require('./fixtures.cjs');
const X = require('./extras.cjs');
const S = require('./direct-share.cjs');
const CSP = "default-src 'self'; img-src 'self' blob:; style-src 'self' 'unsafe-inline'; script-src 'self' 'unsafe-inline'; object-src 'none'; base-uri 'none'; frame-ancestors 'none'; form-action 'self'";
const MIME = {'.html': 'text/html; charset=utf-8', '.js': 'text/javascript', '.css': 'text/css', '.svg': 'image/svg+xml', '.woff2': 'font/woff2', '.png': 'image/png', '.wav': 'audio/wav', '.webm': 'video/webm'};
const fail = (code, message) => { throw Object.assign(new Error(message), {code}); };
const need = (value, message = 'Not found') => value || fail(404, message);
const ok = {ok: true};
function send(res, data, code = 200, headers = {}) {
  const binary = Buffer.isBuffer(data);
  const body = binary ? data : Buffer.from(JSON.stringify(data));
  res.writeHead(code, {'Content-Type': binary ? 'application/octet-stream' : 'application/json; charset=utf-8', 'Cache-Control': 'no-store', 'Content-Length': body.length, ...headers});
  res.end(body);
}
async function readBody(req) {
  const parts = []; let bytes = 0;
  for await (const part of req) { bytes += part.length; if (bytes > 32 * 1024 * 1024) fail(413, 'Mock uploads are limited to 32 MB'); parts.push(part); }
  const raw = Buffer.concat(parts);
  if (!(req.headers['content-type'] || '').toLowerCase().includes('application/json')) return {raw, body: {}};
  try { return {raw, body: raw.length ? JSON.parse(raw) : {}}; } catch { fail(400, 'Invalid JSON'); }
}
function zip(entries) {
  // Stored ZIP entries: enough to exercise a folder download without an archiver.
  const local = [], central = []; let offset = 0;
  for (const [name, data] of entries) {
    const n = Buffer.from(name), crc = F.crc32(data), h = Buffer.alloc(30), c = Buffer.alloc(46);
    h.writeUInt32LE(0x04034b50); h.writeUInt16LE(20, 4); h.writeUInt32LE(crc, 14); h.writeUInt32LE(data.length, 18); h.writeUInt32LE(data.length, 22); h.writeUInt16LE(n.length, 26);
    c.writeUInt32LE(0x02014b50); c.writeUInt16LE(20, 4); c.writeUInt16LE(20, 6); c.writeUInt32LE(crc, 16); c.writeUInt32LE(data.length, 20); c.writeUInt32LE(data.length, 24); c.writeUInt16LE(n.length, 28); c.writeUInt32LE(offset, 42);
    local.push(h, n, data); central.push(c, n); offset += h.length + n.length + data.length;
  }
  const directory = Buffer.concat(central), end = Buffer.alloc(22);
  end.writeUInt32LE(0x06054b50); end.writeUInt16LE(entries.length, 8); end.writeUInt16LE(entries.length, 10); end.writeUInt32LE(directory.length, 12); end.writeUInt32LE(offset, 16);
  return Buffer.concat([...local, directory, end]);
}
function download(req, res, url, name, data, type) {
  const headers = {'Content-Type': type, 'Accept-Ranges': 'bytes', 'Content-Disposition': `${url.searchParams.has('inline') ? 'inline' : 'attachment'}; filename*=UTF-8''${encodeURIComponent(name)}`};
  const range = /^bytes=(\d*)-(\d*)$/.exec(req.headers.range || '');
  if (range) {
    const start = range[1] ? +range[1] : Math.max(0, data.length - +range[2]);
    const end = range[1] && range[2] ? Math.min(+range[2], data.length - 1) : data.length - 1;
    if (start > end || start >= data.length) return send(res, Buffer.alloc(0), 416, {'Content-Range': `bytes */${data.length}`});
    return send(res, data.subarray(start, end + 1), 206, {...headers, 'Content-Range': `bytes ${start}-${end}/${data.length}`});
  }
  send(res, data, 200, headers);
}
// LAN DNS forwarding (wave 17): ports the RULES of DnsForwardCore.bindPlan /
// parseUpstreams / validateChain and Dashboard.dnsForward* under the mock's always-
// unrooted tier (Root.available is false here). The request body can never pick a
// tier, exactly like the phone; a :53 bind attempt is refused the way unrooted
// Android refuses it, so `running` stays false with mode 'unavailable'.
const DNS_FWD_NOTE = 'Listening state only: no DNS self-query was run, so whether LAN clients get answers is not verified by this endpoint.';
function dnsBindPlan(requestedPort, loopbackOnly) {
  const address = loopbackOnly ? '127.0.0.1' : '0.0.0.0';
  if (!Number.isInteger(requestedPort) || requestedPort < 1 || requestedPort > 65535)
    return {bindPort: 0, mode: 'unavailable', bindAddress: address, attemptBind: false,
      reason: `Port ${requestedPort} is not a usable DNS port (1-65535); nothing was bound.`};
  if (requestedPort >= 1024)
    return {bindPort: requestedPort, mode: 'high-port', bindAddress: address, attemptBind: true,
      reason: `High port ${requestedPort} can be bound without root, but standard DNS clients query port 53, so LAN clients must be pointed at ${requestedPort} explicitly; this does not serve DHCP-assigned :53 clients.`};
  if (requestedPort === 53)
    return {bindPort: 53, mode: 'unavailable', bindAddress: address, attemptBind: true,
      reason: 'Unrooted Android normally cannot bind port 53; the bridge attempts one bind and reports unavailable-unprivileged if this device refuses it. No fallback port is substituted.'};
  return {bindPort: 0, mode: 'unavailable', bindAddress: address, attemptBind: false,
    reason: `Port ${requestedPort} is below 1024 and the tier is unrooted, so nothing was bound. Configure a high port (>=1024) explicitly or use the root tier.`};
}
function dnsParseUpstreams(csv) {
  const out = [];
  for (const part of String(csv ?? '').split(',')) {
    const entry = part.trim(), cut = entry.lastIndexOf(':');
    if (cut <= 0 || cut === entry.length - 1) continue;
    const host = entry.slice(0, cut), port = Number(entry.slice(cut + 1));
    if (!host || /\s/.test(host) || !Number.isInteger(port) || port < 1 || port > 65535) continue;
    out.push({host, port});
  }
  return out;
}
const DNS_LOOPBACK_OR_ANY = new Set(['127.0.0.1', '0.0.0.0', '::1', '::']);
function dnsValidateChain(list, selfAddress, selfPort) {
  if (!list.length) return {ok: false, error: 'empty-chain'};
  const out = [];
  for (const u of list) {
    if (!u.host || !String(u.host).trim() || !(u.port >= 1 && u.port <= 65535)) return {ok: false, error: 'bad-upstream'};
    if (u.port === selfPort) {
      const self = selfAddress === '0.0.0.0' || selfAddress === '::' ? true
        : (DNS_LOOPBACK_OR_ANY.has(selfAddress) && DNS_LOOPBACK_OR_ANY.has(u.host)) || u.host === selfAddress;
      if (self) return {ok: false, error: 'self-reference'};
    }
    if (!out.some(x => x.host === u.host && x.port === u.port)) out.push(u);
  }
  return {ok: true, upstreams: out};
}
function dnsForwardState(p) {
  return p.dnsForward ||= {enabled: false, port: 53, loopbackOnly: false, upstreams: [{host: '127.0.0.1', port: 1053}],
    running: false, mode: 'unavailable', tier: 'unrooted', planReason: null, lastError: null,
    boundAddress: '0.0.0.0', boundPort: 0, queries: 0, forwarded: 0, droppedRate: 0, droppedBad: 0};
}
function dnsForwardStart(st) {
  if (st.running) return true;
  const plan = dnsBindPlan(st.port, st.loopbackOnly);
  st.planReason = plan.reason; st.tier = 'unrooted';
  if (!plan.attemptBind) { st.lastError = plan.reason; return false; }
  const configured = st.upstreams.length ? st.upstreams : [{host: '127.0.0.1', port: 1053}];
  const validation = dnsValidateChain(configured, plan.bindAddress, plan.bindPort);
  if (!validation.ok) {
    st.lastError = `DNS forwarding not started: the upstream chain was refused (${validation.error}); check the configured upstreams — the chain must be non-empty and must never point back at this listener.`;
    return false;
  }
  st.upstreams = validation.upstreams;
  if (plan.mode === 'unavailable') {
    st.mode = 'unavailable';
    st.lastError = `unavailable-unprivileged: cannot bind ${plan.bindAddress}:${plan.bindPort} (permission denied) — unrooted Android refuses privileged ports, so nothing is listening and LAN clients querying port 53 will not be answered. Configure a high port explicitly or enable the root tier; no fallback port was substituted.`;
    return false;
  }
  st.running = true; st.boundAddress = plan.bindAddress; st.boundPort = plan.bindPort; st.mode = plan.mode; st.lastError = null;
  return true;
}
function dnsForwardStop(st) { st.running = false; st.mode = 'unavailable'; }
function dnsForwardStatus(st) {
  const attempted = st.planReason != null || st.running;
  return {running: st.running, enabled: st.enabled,
    bindAddress: attempted ? st.boundAddress : (st.loopbackOnly ? '127.0.0.1' : '0.0.0.0'),
    bindPort: attempted ? st.boundPort : st.port,
    mode: st.mode, tier: 'unrooted', planReason: st.planReason,
    upstreams: st.upstreams.map(u => `${u.host}:${u.port}`),
    queries: st.queries, forwarded: st.forwarded, droppedRate: st.droppedRate, droppedBad: st.droppedBad,
    lastError: st.lastError};
}
const ragRedact = s => String(s || '')
  .replace(/bearer\s+[A-Za-z0-9._~+\/-]+=*/gi, 'Bearer [redacted]')
  .replace(/\b(password|passwd|secret|token|api[_-]?key|authorization)\b\s*[=:]\s*\S+/gi, (_, k) => k + '=[redacted]')
  .replace(/\b[A-Za-z0-9_-]{32,}\b/g, '[redacted]');
const ragNormalize = raw => ragRedact(raw).replace(/\s+/g, ' ').trim().slice(0, 500);
const ragTerms = raw => [...new Set((ragNormalize(raw).match(/[A-Za-z0-9_-]+/g) || []).map(t => t.toLowerCase()).filter(t => t.length >= 2))].slice(0, 12);
function ragChunk(title, text) {
  const clean = text.replace(/\r\n/g, '\n').replace(/\r/g, '\n');
  if (!clean.trim()) return [];
  const id = crypto.createHash('sha256').update(title.trim() + '\n' + clean).digest('hex').slice(0, 24);
  const step = 1000, ov = 150, out = [];
  let start = 0, ordinal = 0;
  while (start < clean.length) {
    let end = Math.min(start + step, clean.length);
    if (end < clean.length) { const cut = clean.lastIndexOf('\n', end - 1); if (cut > start + step / 2) end = cut + 1; }
    const piece = clean.slice(start, end).trim();
    if (piece) {
      out.push({id: `${id}-${ordinal}`, docId: id, ordinal, title, heading: (piece.split('\n')[0] || '').trim().slice(0, 80), text: piece, start, end});
      ordinal++;
    }
    if (end >= clean.length) break;
    start = Math.max(end - ov, start + 1);
  }
  return out;
}
function createMockServer({log = console.warn, jobStepMs = 350, delayMs = 800, shizuku, dbRegistryOptions} = {}) {
  const cluster = F.createCluster(), timers = new Set(), extras = X.createExtras(cluster);
  const wakeListener = {state: 'alive', port: 8899, enabled: true, hasPeers: true, batteryExempt: true, lastWakeAt: 0, lastReject: '', lastError: '', lastPath: '', updatedAt: Date.now()};
  // Per-phone wake settings (REQ-20261222-003) the mock keeps in memory, keyed by peer id.
  const wakeTargets = {};
  const rag = {docs: [], chunks: []};
  const normWakeMac = v => { const hex = String(v || '').trim().toLowerCase().replace(/[:\-.\s]/g, ''); return /^[0-9a-f]{12}$/.test(hex) && hex !== '000000000000' && hex !== 'ffffffffffff' ? hex.match(/../g).join(':') : null; };
  const normWakePhone = v => { const s = String(v || '').trim(); const d = s.replace(/\D/g, ''); return d.length >= 7 && d.length <= 15 && !d.startsWith('1900') && !d.startsWith('1976') ? (s.startsWith('+') ? '+' : '') + d : null; };
  const wakeForceStop = 'If that phone was force-stopped, Android blocks every wake path until Phone Server is opened on it once.';
  // A test can start with Shizuku not granted (elevated cluster actions are gated on it).
  if (shizuku) extras.shizuku = shizuku;
  // Wave-21 registry knobs: password readability / app.ini texts / descriptor overrides.
  if (dbRegistryOptions) extras.dbRegistryOptions = dbRegistryOptions;
  const directShare = S.createDirectShare();
  // Edition-aware settings/catalog (wave 15, U8 parity gate; additive, default Full):
  // mirrors Dashboard.kt — settings() carries cfg.editionMode, and modules() serves
  // apps.catalogFor(cfg.editionMode), i.e. Lite drops apps.json entries marked
  // "edition": "full" (EditionCore.isCoreApp keeps the rest). The edition itself is
  // switched at runtime through the existing POST /api/cluster/edition route below
  // (p.edition on the self phone + members; status().edition already follows it).
  // Installed-but-hidden apps are only removed from the catalog payload, never
  // stopped: services() still lists their daemons, as on the phone.
  const liteAppIds = new Set(JSON.parse(fs.readFileSync(path.join(F.ASSETS, 'apps.json'), 'utf8'))
    .filter(a => a.edition !== 'full').map(a => a.id));
  const editionModules = p => { const m = F.modules(p); return (p.edition || 'full') === 'lite' ? {...m, apps: m.apps.filter(a => liteAppIds.has(a.id))} : m; };
  const editionSettings = p => ({...F.settings(p), edition: p.edition || 'full'});
  const later = (fn, ms = delayMs) => { const t = setTimeout(() => { timers.delete(t); fn(); }, ms); timers.add(t); return t; };
  const voiceInstalled = p => (p.ai.voiceInstalled ||= {'tinyasr-ar': true, 'tinyasr-en': true, 'tinyasr-fr': false});
  const voiceTg = p => (p.ai.voiceTelegram ||= {hasToken: false, allowlist: [], language: 'ar', model: 'tinyasr-ar', offset: 0});
  const voiceTgStatus = p => { const c = voiceTg(p); return {enabled: c.hasToken && c.allowlist.length > 0, hasToken: c.hasToken, allowedChats: c.allowlist.length, language: c.language, model: c.model, offset: c.offset, running: true, hint: c.allowlist.length ? '' : 'allowlist-empty'}; };
  const govSettings = p => (p.ai.governor ||= {enabled: true, cpuPercentLimit: 80, ramLimitMb: 2048, maxConcurrentTokens: 2048, maxCpuTempC: 80, batteryProfile: 'balanced', perModelLimits: {}});
  const governorJson = p => {
    const g = govSettings(p), hw = p.ai.hardware || {ramMb: 6144}, ramUsed = Math.round((hw.ramMb || 6144) * 0.45);
    return {settings: g, telemetry: {tokensPerSecond: 6.5, cpuPercent: 22, ramUsedMb: ramUsed, activeModel: p.ai.localModel || null, isThrottled: false, throttleReason: null, batteryPercent: 82, charging: true}, check: {ok: g.enabled, error: g.enabled ? null : 'AI disabled by governor', wouldThrottle: false}, enforcement: {cpuAffinityMask: null, memoryLimitBytes: g.ramLimitMb * 1024 * 1024, wakeLockLevel: 1, maxConcurrentRequests: Math.max(1, Math.min(16, Math.floor(g.maxConcurrentTokens / 256)))}, thermal: {tempC: 42.5, maxCpuTempC: g.maxCpuTempC, hysteresisC: 5, resumeAtC: g.maxCpuTempC - 5, paused: false, action: 'none'}, model: (p.ai.localModel || 'local').replace(/\.gguf$/, '').toLowerCase()};
  };
  const parseAllowlistMock = raw => [...new Set(String(raw || '').split(/[,\s]+/).map(x => x.trim()).filter(x => /^-?\d{1,20}$/.test(x) || /^@[A-Za-z0-9_]{4,64}$/.test(x)))];
  const voiceModels = p => [
    {id: 'tinyasr-ar', language: 'ar', kind: 'asr', engine: 'tinyasr', bytes: 48500000, ramMb: 128, license: 'Apache-2.0', commercialUse: true, version: '1.0', sha256: 'placeholder-ar', installed: voiceInstalled(p)['tinyasr-ar']},
    {id: 'tinyasr-en', language: 'en', kind: 'asr', engine: 'tinyasr', bytes: 45200000, ramMb: 128, license: 'Apache-2.0', commercialUse: true, version: '1.0', sha256: 'placeholder-en', installed: voiceInstalled(p)['tinyasr-en']},
    {id: 'tinyasr-fr', language: 'fr', kind: 'asr', engine: 'tinyasr', bytes: 46800000, ramMb: 128, license: 'Apache-2.0', commercialUse: true, version: '1.0', sha256: 'placeholder-fr', installed: voiceInstalled(p)['tinyasr-fr']}
  ];
  const phones = () => [cluster.self, ...cluster.members];
  const phoneById = id => need(phones().find(p => p.id === id), 'No such phone');
  const session = req => /(?:^|;\s*)phoneserver_session=([^;]+)/.exec(req.headers.cookie || '')?.[1];
  const authorized = req => cluster.self.sessions.has(session(req)) || req.headers.authorization === 'Bearer ' + cluster.self.password;
  // Mirrors Dashboard.newSession: persistent Max-Age only when remembered
  // (clamped to 30d), Secure only on same-authority https origins.
  const secureCookie = req => { try { const u = new URL(req.headers.origin || ''); return u.protocol === 'https:' && u.host === req.headers.host; } catch { return false; } };
  const cookie = (token, ttlMs = 24 * 3600e3, persistent = true, secure = false) =>
    token ? `phoneserver_session=${token}${persistent ? `; Max-Age=${Math.min(Math.max(Math.round(ttlMs / 1000), 1), 2592000)}` : ''}; Path=/; HttpOnly; SameSite=Strict${secure ? '; Secure' : ''}`
          : 'phoneserver_session=; Max-Age=0; Path=/; HttpOnly; SameSite=Strict';
  const newSession = (res, req, ttlMs = 24 * 3600e3, persistent = true) => { const token = F.hex(40); cluster.self.sessions.add(token); send(res, ok, 200, {'Set-Cookie': cookie(token, ttlMs, persistent, req ? secureCookie(req) : false)}); };
  const job = (p, title, done, lines = F.installLines(title)) => {
    const error = F.startJob(p, title, lines, {stepMs: jobStepMs, onDone: done});
    if (error) fail(409, error); return ok;
  };
  function clusterJson() {
    const p = cluster.self;
    const now = Date.now();
    // The unified devices list reads identity, item16 presence, modules and the battery/storage
    // snapshot from this one payload; self carries the same live status as a member.
    const memberJson = m => {
      const st = m.online ? F.status(m) : null;
      return {id: m.id, name: m.name, model: m.model, address: m.ips[0], port: 8801, online: m.online,
        lastSeen: m.lastSeen || (m.online ? now : now - 3600_000),
        lastSeenAgeMs: m.online ? 0 : now - (m.lastSeen || now - 3600_000),
        fingerprint: m.fingerprint.slice(0, 16), modules: st ? st.modules : null, status: st,
        error: m.online ? null : 'Phone is offline or unreachable'};
    };
    const selfStatus = F.status(p);
    return {self: {id: p.id, name: p.name, model: p.model, version: p.version, fingerprint: p.fingerprint.slice(0, 16), ips: p.ips,
        online: true, lastSeen: now, lastSeenAgeMs: 0, modules: selfStatus.modules, status: selfStatus},
      members: cluster.members.map(memberJson),
      memberHealth: [p, ...cluster.members].map(m => ({id: m.id, name: m.name, online: m.online !== false,
        lastSeen: m.lastSeen || (m === p ? now : now - 3600_000), rttMs: m === p ? 0 : (m.online ? 50 : 0)})),
      pending: cluster.pending, outgoing: cluster.outgoing, discovering: cluster.discovering, discovered: cluster.discovered};
  }
  function saveSettings(p, b, req, res) {
    if (b.password && b.currentPassword !== p.password) fail(403, 'Wrong current password');
    if (b.password && (b.password.length < 12 || b.password.length > 128 || /[\x00-\x1f\x7f]/.test(b.password))) fail(400, 'Use 12–128 characters without control characters');
    if ('autostart' in b && typeof b.autostart !== 'boolean') fail(400, 'Invalid startup preference');
    if ('connAlertsEnabled' in b) {
      if (typeof b.connAlertsEnabled !== 'boolean') fail(400, 'Invalid connection-alerts preference');
      p.connAlertsEnabled = b.connAlertsEnabled;
    }
    if ('sensitiveApproval' in b) {
      if (!['ask', 'approved'].includes(b.sensitiveApproval)) fail(400, 'sensitiveApproval must be ask or approved');
      p.sensitiveApproval = b.sensitiveApproval;
    }
    if ('sshPort' in b) {
      if (!Number.isInteger(b.sshPort) || b.sshPort < 1024 || b.sshPort > 65535 || [8800, 8801, 8080].includes(b.sshPort)) fail(400, "Choose a port between 1024 and 65535 that Phone Server doesn't use");
      if (p.apps.some(a => a.installed && a.enabled && a.def.port === b.sshPort)) fail(409, `Another app on the phone is already using port ${b.sshPort}`);
    }
    if ('appsDns' in b) {
      const ips = String(b.appsDns).trim().split(/[,\s]+/).filter(Boolean);
      if (ips.length > 3 || ips.some(ip => !net.isIP(ip))) fail(400, 'Enter up to three IP addresses, like 1.1.1.1, 9.9.9.9');
      p.appsDns = ips.join(', ');
    }
    if ('timedStop' in b) {
      const ts = b.timedStop;
      if (!ts || typeof ts !== 'object' || Array.isArray(ts)) fail(400, 'Invalid timed-stop settings');
      if ('enabled' in ts && typeof ts.enabled !== 'boolean') fail(400, 'Invalid timed-stop switch');
      const cur = p.timedStop || {enabled: false, mode: 'daily', time: '23:00', stopAt: 0, resumeMinutes: 0, lastFireAt: 0, lastAction: '', nextFireAt: 0, exactAlarmsAllowed: false};
      if (!('enabled' in ts ? ts.enabled : cur.enabled)) {
        p.timedStop = {...cur, enabled: false, stopAt: 0, lastAction: 'cancelled', nextFireAt: 0};
      } else {
        if (!b.confirm) fail(400, 'Confirm to enable timed stop');
        const mode = ts.mode || cur.mode || 'daily';
        if (!['once', 'daily', 'countdown'].includes(mode)) fail(400, 'Pick a stop mode: once, daily or countdown');
        const resumeMinutes = Number.isInteger(ts.resumeMinutes) ? ts.resumeMinutes : (cur.resumeMinutes || 0);
        if (resumeMinutes < 0 || resumeMinutes > 1440) fail(400, 'Auto-resume must be 0 to 1440 minutes');
        let time = ts.time || cur.time || '23:00';
        let stopAt = 0;
        if (mode === 'once') {
          stopAt = Number(ts.stopAt || 0);
          if (!(stopAt > Date.now())) fail(400, 'Pick a stop time in the future');
        } else if (mode === 'daily') {
          const m = /^([01]?\d|2[0-3]):([0-5]\d)$/.exec(String(time).trim());
          if (!m) fail(400, 'Enter a time like 23:00');
          time = String(m[1]).padStart(2, '0') + ':' + m[2];
          const d = new Date(); d.setHours(Number(m[1]), Number(m[2]), 0, 0);
          if (d.getTime() <= Date.now()) d.setDate(d.getDate() + 1);
          stopAt = d.getTime();
        } else {
          const mins = Number.isInteger(ts.countdownMinutes) ? ts.countdownMinutes : 0;
          if (mins < 1 || mins > 1440) fail(400, 'Countdown must be 1 to 1440 minutes');
          stopAt = Date.now() + mins * 60000;
        }
        p.timedStop = {...cur, enabled: true, mode, time, stopAt, resumeMinutes, lastAction: 'armed', nextFireAt: stopAt, lastFireAt: cur.lastFireAt || 0};
      }
    }
    for (const k of ['autostart', 'sshPort']) if (k in b) p[k] = b[k];
    if (b.password) {
      p.password = b.password;
      if (p === cluster.self) { p.sessions.clear(); newSession(res, req); return; }
    }
    send(res, ok);
  }
  function moduleAction(p, id, action, b) {
    if (action === 'move') {
      const source = phoneById(b.from), from = need(source.apps.find(a => a.def.id === id && a.installed)), to = need(p.apps.find(a => a.def.id === id));
      return job(p, `Moving ${to.def.name}`, () => { to.installed = to.enabled = true; from.enabled = false; if (b.removeSource) from.installed = false; });
    }
    const core = F.CORE.find(c => c.id === id);
    if (core || ['ai', 'camera', 'wol', 'solver', 'network'].includes(id)) {
      if (!['enable', 'disable'].includes(action)) fail(400, 'Built-in modules can only be enabled or disabled');
      const on = action === 'enable';
      if (core) { p.core[id] = on; if (id === 'tailscale') Object.assign(p.tailscale, b); if (id === 'tunnel' && b.token) p.tunnelToken = b.token; }
      else if (id === 'camera') p.cameraEnabled = on;
      else if (id === 'wol') p.wolEnabled = on;
      else if (id === 'solver') p.solverEnabled = on;
      else p[id].enabled = on;
      return ok;
    }
    const a = need(p.apps.find(x => x.def.id === id), 'No such module');
    if (action === 'enable' || action === 'disable') { a.enabled = action === 'enable'; return ok; }
    if (!['install', 'update', 'remove', 'clear'].includes(action)) fail(404, 'Unknown module action');
    if (['update', 'clear'].includes(action) && !a.installed) fail(409, `${a.def.name} isn't installed`);
    // As LibraryDeleteCore: deleting a library takes the typed word too.
    if (['remove', 'clear'].includes(action) && b.deleteLibrary && String(b.confirmLibrary ?? '').trim().toLowerCase() !== 'delete') {
      fail(400, 'Type "delete" to confirm deleting everything in the library');
    }
    const verb = {install: 'Installing', update: 'Updating', remove: 'Removing', clear: 'Clearing'}[action];
    return job(p, `${verb} ${a.def.name}`, () => {
      a.installed = action !== 'remove'; if (action === 'install') a.enabled = true;
      if (action === 'update') {
        a.updatedAt = Date.now();
        const ver = a.update?.availableVersion || a.update?.installedVersion || 'latest';
        a.update = {status: 'current', installedVersion: ver, availableVersion: ver, error: null, checkedAt: Math.floor(Date.now() / 1000)};
      } else if (action === 'install') {
        a.update = {status: 'current', installedVersion: 'latest', availableVersion: 'latest', error: null, checkedAt: Math.floor(Date.now() / 1000)};
      } else if (action === 'remove') {
        a.update = null;
      }
      F.serviceNames(a.def).forEach(n => F.bump(p, n));
    });
  }
  function parent(root, rel, create = false) {
    const parts = rel.split('/').filter(Boolean), name = parts.pop(); let dir = root.tree;
    if (!name || [...parts, name].some(x => x === '.' || x === '..')) fail(403, 'Invalid path');
    for (const part of parts) {
      let next = dir.children.find(x => x.name === part);
      if (!next && create) { next = {name: part, dir: true, size: 0, modified: Date.now(), children: []}; dir.children.push(next); }
      if (!next?.dir) fail(404, 'Parent folder not found'); dir = next;
    }
    return {dir, name};
  }
  function fileData(file) {
    if (file.data) return Buffer.from(file.data);
    if (/\.(jpg|png)$/i.test(file.name)) return F.frame(8);
    if (/\.wav$/i.test(file.name)) return F.wav();
    if (/\.(mp4|webm)$/i.test(file.name)) return fs.readFileSync(path.join(__dirname, 'sample.webm'));
    return Buffer.from(`# ${file.name}\nPhone Server mock file. Uploads preserve their actual contents in memory.\n`);
  }
  function fileType(name) { return /\.(jpg|png)$/i.test(name) ? 'image/png' : /\.(mp4|webm)$/i.test(name) ? 'video/webm' : /\.wav$/i.test(name) ? 'audio/wav' : 'text/plain; charset=utf-8'; }
  function filesRoute(p, s, method, b, raw, req, res, url) {
    if (!s.length && method === 'GET') return send(res, p.files.map(({tree, ...r}) => r));
    if (s[0] === 'transfers' && method === 'GET') return send(res, p.transfers);
    const root = need(p.files.find(x => x.id === s[0]), 'No such location'), rel = url.searchParams.get('path') || '';
    if (rel.split('/').some(x => x === '..' || x === '.')) fail(403, 'Outside this location');
    const f = F.walk(root, rel), action = s[1];
    if (method === 'GET' && !action) {
      if (!f?.dir) fail(404, 'No such folder');
      return send(res, {root: root.id, label: root.label, free: root.free, entries: f.children.map(({children, data, ...e}) => e)});
    }
    if (method === 'GET' && action === 'download') {
      need(f, 'No such file');
      if (f.dir) {
        const entries = []; const visit = (n, prefix) => n.dir ? n.children.forEach(c => visit(c, prefix + n.name + '/')) : entries.push([prefix + n.name, fileData(n)]);
        visit(f, ''); if (!entries.length) entries.push([f.name + '/', Buffer.alloc(0)]);
        return download(req, res, url, (f.name || root.id) + '.zip', zip(entries), 'application/zip');
      }
      return download(req, res, url, f.name, fileData(f), fileType(f.name));
    }
    if (method === 'PUT' && !action) {
      if (f && !url.searchParams.has('overwrite')) fail(409, 'File already exists');
      if (f?.dir) fail(409, 'A folder has this name');
      const {dir, name} = parent(root, rel, true);
      dir.children = dir.children.filter(x => x.name !== name);
      dir.children.push({name, dir: false, size: raw.length, modified: Date.now(), data: raw});
      return send(res, ok, 201);
    }
    if (method === 'POST' && action === 'mkdir') {
      if (f) fail(409, 'Already exists');
      const {dir, name} = parent(root, rel, true); dir.children.push({name, dir: true, size: 0, modified: Date.now(), children: []}); return send(res, ok);
    }
    if (method === 'POST' && action === 'move') {
      need(f); if (F.walk(root, b.to)) fail(409, 'Destination already exists');
      if (b.to.startsWith(rel + '/')) fail(400, 'Cannot move a folder inside itself');
      const dest = parent(root, b.to, true), src = parent(root, rel); src.dir.children = src.dir.children.filter(x => x !== f); f.name = dest.name; dest.dir.children.push(f); return send(res, ok);
    }
    if (method === 'DELETE' && !action) { need(f); const src = parent(root, rel); src.dir.children = src.dir.children.filter(x => x !== f); return send(res, ok); }
    if (method === 'POST' && action === 'fetch') {
      const from = phoneById(b.from), sourceRoot = need(from.files.find(r => r.id === b.root)), source = need(F.walk(sourceRoot, b.path));
      if (f) fail(409, 'Destination already exists');
      const dest = parent(root, rel, true), transfer = {id: String(p.nextTransfer++), name: dest.name, state: 'running', done: 0, total: F.treeSize(source), move: !!b.move, error: null};
      p.transfers.push(transfer);
      later(() => { const copy = structuredClone(source); copy.name = dest.name; dest.dir.children.push(copy); transfer.state = 'done'; transfer.done = transfer.total;
        if (b.move) { const src = parent(sourceRoot, b.path); src.dir.children = src.dir.children.filter(x => x !== source); } });
      return send(res, transfer);
    }
    return false;
  }
  function addCapture(p, ext) { const name = `${Date.now()}-${crypto.randomUUID()}.${ext}`; p.camera.files.unshift({name, bytes: ext === 'jpg' ? 412331 : ext === 'wav' ? 64044 : 18220114}); return name; }
  async function cameraRoute(p, s, method, b, req, res, url) {
    if (!p.cameraEnabled) fail(409, 'Enable the IPCam module first');
    const c = p.camera, action = s.join('/');
    if (method === 'GET' && !action) return send(res, F.cameraState(p));
    if (method === 'GET' && s[0] === 'files') { const f = need(c.files.find(x => x.name === s[1]), 'No such capture'); return download(req, res, url, f.name, fileData(f), fileType(f.name)); }
    if (method === 'DELETE' && s[0] === 'files') {
      const i = c.files.findIndex(x => x.name === s[1]);
      if (i === -1) fail(404, 'No such capture');
      c.files.splice(i, 1);
      return send(res, {deleted: s[1]});
    }
    if (method === 'GET' && action === 'audio') {
      const sequence = Math.floor((Date.now() - c.mic.startedAt) / 100), after = +(url.searchParams.get('after') || sequence);
      return send(res, {running: c.mic.running, rate: 16000, sequence, chunks: c.mic.running ? Array.from({length: Math.min(4, Math.max(0, sequence - after))}, (_, i) => ({sequence: sequence - i, pcm: F.pcm(1600, (sequence - i) * 1600).toString('base64')})).reverse() : []});
    }
    if (method === 'GET' && action === 'live/frame') {
      await new Promise(resolve => later(resolve, 180));
      if (!c.live && !c.monitor.id) return send(res, Buffer.alloc(0), 204);
      return send(res, F.frame(++c.frame, p.variant === 'self' ? 0 : 40), 200, {'Content-Type': 'image/png', 'X-Frame': String(c.frame)});
    }
    if (method !== 'POST') return false;
    if (!['photo', 'record', 'stop', 'torch', 'live/start', 'live/stop', 'microphone/start', 'microphone/stop', 'announce', 'talk', 'settings', 'storage', 'monitor/start', 'monitor/stop'].includes(action)) return false;
    if (action === 'announce' && 'volume' in b && (!Number.isInteger(b.volume) || b.volume < 0 || b.volume > 100)) fail(400, 'volume must be 0-100');
    if (['photo', 'record', 'torch', 'live/start', 'monitor/start', 'settings'].includes(action)) need(c.cameras.find(x => x.id === b.id), 'Unknown camera');
    if (!c.armed && !['settings', 'storage'].includes(action)) fail(409, 'Enable IPCam access in the phone app');
    switch (action) {
      case 'photo': if (c.busy || c.recording || c.monitor.id) fail(409, 'Camera is busy'); c.busy = true; later(() => { c.busy = false; addCapture(p, 'jpg'); }); break;
      case 'record': if (c.busy || c.recording || c.monitor.id) fail(409, 'Camera is busy'); c.recording = true; c.selected = b.id; break;
      case 'stop': if (c.recording) addCapture(p, 'mp4'); c.recording = c.busy = false; c.selected = null; break;
      case 'torch': c.torch = b.enabled ? b.id : null; break;
      case 'live/start': c.live = b.id; break;
      case 'live/stop': c.live = null; break;
      case 'monitor/start': c.monitor.id = c.live = b.id; break;
      case 'monitor/stop': c.monitor.id = null; c.monitor.recording = false; break;
      case 'microphone/start': Object.assign(c.mic, {running: true, recording: !!b.record, startedAt: Date.now()}); break;
      case 'microphone/stop': if (c.mic.recording) addCapture(p, 'wav'); c.mic.running = c.mic.recording = false; break;
      case 'announce': if (!b.text?.trim() || b.text.length > 500) fail(400, 'Enter a message of up to 500 characters'); break;
      case 'talk': {
        if (!['start', 'chunk', 'stop'].includes(b.op)) fail(400, 'talk op must be start, chunk or stop');
        if (b.op === 'chunk') {
          const bytes = Buffer.from(String(b.pcm || ''), 'base64');
          if (!Number.isInteger(b.seq) || b.seq < 0) fail(400, 'Talk chunk needs a sequence number');
          if (!bytes.length || bytes.length > 8192 || bytes.length % 2) fail(400, 'Talk chunk must be 1-8192 bytes of PCM16');
        }
        break;
      }
      case 'settings': { const {id, ...settings} = b; Object.assign(c.settings[id], settings); return send(res, {saved: true}); }
      case 'storage': if (!Number.isInteger(b.quotaMb) || b.quotaMb < 128 || b.quotaMb > 102400) fail(400, 'Storage must be between 128 and 102400 MB'); c.quotaMb = b.quotaMb; return send(res, {saved: true});
    }
    send(res, F.cameraJson(p));
  }
  function notifyRoute(p, s, method, b, res) {
    const n = p.notifications, action = s.join('/');
    if (method === 'GET' && !action) return send(res, F.notifyJson(p));
    if (method !== 'POST') return false;
    if (action === 'settings') {
      if (!Array.isArray(b.events)) fail(400, 'Send the events to keep');
      if (!/^\d\d:\d\d$/.test(b.quietStart || '') || !/^\d\d:\d\d$/.test(b.quietEnd || '')) fail(400, 'Enter quiet hours as HH:mm');
      n.enabled = !!b.enabled;
      n.minSeverity = ['info', 'warning', 'critical'].includes(b.minSeverity) ? b.minSeverity : 'info';
      n.quiet = !!b.quiet;
      n.quietStart = b.quietStart; n.quietEnd = b.quietEnd;
      n.cooldownMinutes = Math.max(0, Math.min(1440, Number(b.cooldownMinutes) || 0));
      for (const id of Object.keys(n.events)) n.events[id] = b.events.includes(id);
      if (b.routes && typeof b.routes === 'object') {        const known = Object.keys(n.events);
        n.routes = {};
        for (const [id, list] of Object.entries(b.routes)) {
          if (!known.includes(id) || !Array.isArray(list)) continue;
          const chans = list.filter(c => ['ntfy', 'telegram'].includes(c));
          if (chans.length && chans.length < 2) n.routes[id] = chans;
        }
      }
      if ('webhook' in b) n.webhook = typeof b.webhook === 'string' && /^https?:\/\//.test(b.webhook.trim()) ? b.webhook.trim() : '';
      if ('digest' in b) n.digest = /^\d\d:\d\d$/.test(b.digest || '') ? b.digest : '';
      return send(res, F.notifyJson(p));
    }
    if (action === 'test') {
      const channels = F.notifyJson(p).channels;
      if (!channels.ntfy && !channels.telegram) fail(409, 'Configure ntfy or Telegram first, in the routines settings');
      const results = {};
      if (channels.ntfy) results.ntfy = 'sent';
      if (channels.telegram) results.telegram = 'sent';
      n.history.unshift({id: 'n' + Date.now(), title: 'Phone Server test', body: 'If you can read this, notifications from the phone work.', severity: 'info', at: Date.now(), results, read: false});
      return send(res, {ok: true, results});
    }
    if (action === 'read') { n.history.forEach(h => { h.read = true; }); return send(res, F.notifyJson(p)); }
    if (action === 'clear') { n.history = []; return send(res, F.notifyJson(p)); }
    return false;
  }
  function aiRoute(p, s, method, b, req, res) {
    const a = p.ai, action = s.join('/');
    if (method === 'GET' && !action) return send(res, F.aiJson(p));
    if (method === 'GET' && action === 'governor') return send(res, governorJson(p));
    if (method === 'GET' && action === 'routines') return send(res, F.routinesJson(p));
    if (method === 'GET' && action === 'briefs') return send(res, p.briefs);
    if (method === 'GET' && action === 'usage') return send(res, a.usage || {totalRequests: 0, totalTokens: 0, inputTokens: 0, outputTokens: 0, totalCost: 0, avgLatencyMs: 0, errors: 0, byProvider: {}});
    if (method === 'DELETE' && s[0] === 'briefs') { p.briefs = s[1] ? p.briefs.filter(x => x.id !== s[1]) : []; return send(res, ok); }
    if (method === 'DELETE' && s.length === 2) {
      if (s[0] === 'routines') p.routines = p.routines.filter(x => x.id !== s[1]);
      else if (s[0] === 'providers') { a.providers = a.providers.filter(x => x.id !== s[1]); if (a.fallback.startsWith(s[1] + '/')) a.fallback = ''; }
      else if (s[0] === 'files') { a.files = a.files.filter(x => x.file !== s[1]); if (a.localModel === s[1]) a.localModel = null; }
      else return false;
      return send(res, ok);
    }
    // Voice Gateway (TinyASR / VOICEAI) — GET routes (before POST guard)
    if (method === 'GET' && s[0] === 'voice' && s[1] === 'status') {
      if (!a.enabled) fail(409, 'Turn on AI first');
      const hw = p.ai.hardware || {arch: 'aarch64', cores: 8, ramMb: 6144, storageFreeMb: 12000, gpu: 'Adreno', gpuMemMb: 2048, thermal: 'nominal', load: 15, ramBudgetMb: 2048};
      const profile = p.ai.voiceProfile || 'balanced';
      const limits = {ultra: {maxJobs: 1, ramMb: 256, minFreeStorageMb: 1024, maxLoad: 80, thermalCap: 'warm'}, balanced: {maxJobs: 2, ramMb: 512, minFreeStorageMb: 1024, maxLoad: 70, thermalCap: 'nominal'}, quality: {maxJobs: 1, ramMb: 1024, minFreeStorageMb: 2048, maxLoad: 60, thermalCap: 'nominal'}, high: {maxJobs: 3, ramMb: 2048, minFreeStorageMb: 1024, maxLoad: 85, thermalCap: 'warm'}, custom: {maxJobs: 4, ramMb: 4096, minFreeStorageMb: 512, maxLoad: 90, thermalCap: 'hot'}}[profile] || {maxJobs: 2, ramMb: 512, minFreeStorageMb: 1024, maxLoad: 70, thermalCap: 'nominal'};
      const jobs = p.ai.voiceJobs || [];
      const models = voiceModels(p);
      return send(res, {state: p.ai.voiceState || 'running', profile, hardware: hw, limits, jobs, models, stats: {total: jobs.length, running: jobs.filter(j => j.state === 'running').length, succeeded: jobs.filter(j => j.state === 'done' || j.state === 'succeeded').length, failed: jobs.filter(j => j.state === 'failed').length}});
    }
    if (method === 'GET' && s[0] === 'voice' && s[1] === 'jobs' && s[2] && s.length === 3) {
      const job = (p.ai.voiceJobs || []).find(j => j.id === s[2]);
      if (!job) return send(res, {error: 'not found'}, 404);
      return send(res, job);
    }
    if (method === 'GET' && s[0] === 'voice' && s[1] === 'packs' && s.length === 2) {
      return send(res, voiceModels(p).map(m => ({...m, url: 'https://example.com/' + m.id + '.bin'})));
    }
    if (method === 'GET' && s[0] === 'voice' && s[1] === 'telegram' && s.length === 2) {
      if (!a.enabled) fail(409, 'Turn on AI first');
      return send(res, voiceTgStatus(p));
    }
    if (method !== 'POST') return false;
    if (action === 'governor/toggle') {
      const g = govSettings(p); g.enabled = !!(b && b.enabled);
      return send(res, governorJson(p));
    }
    if (action === 'governor/settings') {
      const g = govSettings(p), inc = (b && b.settings) || b || {};
      const next = {...g};
      for (const k of ['enabled', 'cpuPercentLimit', 'ramLimitMb', 'maxConcurrentTokens', 'maxCpuTempC', 'batteryProfile', 'perModelLimits']) if (k in inc) next[k] = inc[k];
      if (next.cpuPercentLimit < 10 || next.cpuPercentLimit > 100) fail(400, 'cpuPercentLimit must be 10–100');
      if (next.ramLimitMb < 256 || next.ramLimitMb > 8192) fail(400, 'ramLimitMb must be 256–8192');
      if (next.maxConcurrentTokens < 256 || next.maxConcurrentTokens > 8192) fail(400, 'maxConcurrentTokens must be 256–8192');
      if (typeof next.maxCpuTempC !== 'number' || !Number.isFinite(next.maxCpuTempC) || next.maxCpuTempC < 40 || next.maxCpuTempC > 100) fail(400, 'maxCpuTempC must be 40–100');
      if (!['performance', 'balanced', 'power_save', 'offline_only'].includes(next.batteryProfile)) fail(400, 'batteryProfile must be performance, balanced, power_save or offline_only');
      p.ai.governor = next;
      return send(res, governorJson(p));
    }
    if (s.length === 3 && s[0] === 'providers' && s[2] === 'health') {
      const pr = need(a.providers.find(x => x.id === s[1]), 'No such service');
      const cloud = (F.aiJson(p).models || []).filter(m => !m.local).length;
      // `{"fail": true}` lets a test see the red state; the real endpoint probes the service.
      const h = b && b.fail
        ? {ok: false, ms: 8, models: 0, error: 'connect failed: simulated unreachable', checkedAt: Date.now()}
        : {ok: true, ms: 42, models: cloud || 1, error: null, checkedAt: Date.now()};
      pr.health = h;
      return send(res, h);
    }
    if (action === 'chat') {
      if (!a.enabled) fail(409, 'Turn on AI first');
      const model = need(F.aiModels(p).find(x => x.id === b.model), 'No such model');
      res.writeHead(200, {'Content-Type': 'text/event-stream', 'Cache-Control': 'no-store', 'X-PhoneServer-Where': model.local ? 'local' : 'cloud', 'X-PhoneServer-Model': model.name, 'X-PhoneServer-Note': 'Simulated response for visual testing'});
      const words = 'This is a simulated reply from your Phone Server demo. **Your server is online.** You can manage services in Modules, browse Files, or check the Cluster for other phones. No message was sent to a cloud service.'.split(' ');
      let i = 0;
      const tick = () => { if (res.destroyed) return; if (i === words.length) return res.end('data: [DONE]\n\n'); res.write('data: ' + JSON.stringify({choices: [{delta: {content: words[i++] + ' '}}]}) + '\n\n'); later(tick, 35); }; tick(); return;
    }
    if (action === 'settings') {
      if (b.localModel && !a.files.some(x => x.file === b.localModel)) fail(400, 'Download that model first');
      if ('contextSize' in b && (b.contextSize < 512 || b.contextSize > 32768)) fail(400, 'Context must be 512–32768 tokens');
      if ('routingMode' in b && !['MANUAL', 'OMNIROUTE_ONLY', 'OMNIROUTE_FIRST'].includes(b.routingMode)) fail(400, 'Invalid routing mode');
      if ('hibernateMinutes' in b && (b.hibernateMinutes < 0 || b.hibernateMinutes > 1440)) fail(400, 'Idle unload must be 0–1440 minutes');
      for (const k of ['localModel', 'contextSize', 'threads', 'device', 'modelsDir', 'fallback', 'routingMode', 'hibernateMinutes']) if (k in b) a[k] = b[k];
      a.loadingUntil = Date.now() + delayMs; return send(res, ok);
    }
    if (['local/start', 'local/stop', 'local/hibernate'].includes(action)) {
      if (action === 'local/hibernate') { a.localSleeping = true; a.localSleepReason = 'manual'; a.localSleepSince = Date.now(); }
      else {
        a.localSleeping = false; a.localSleepReason = ''; a.localSleepSince = 0;
        a.loadingUntil = action === 'local/start' ? Date.now() + delayMs : 0;
      }
      return send(res, F.aiJson(p));
    }
    if (action === 'key') { a.key = 'PS-' + F.hex(40); return send(res, ok); }
    if (action === 'usage/reset') { a.usage = {totalRequests: 0, totalTokens: 0, inputTokens: 0, outputTokens: 0, totalCost: 0, avgLatencyMs: 0, errors: 0, byProvider: {}}; return send(res, ok); }
    if (action === 'chain') {
      if (!b.tasks || typeof b.tasks !== 'object') fail(400, 'Send the routing chain');
      const known = new Set(F.aiModels(p).map(x => x.id)), saved = {};
      for (const task of ['default', 'chat', 'brief', 'coding']) {
        const arr = b.tasks[task]; if (!Array.isArray(arr)) continue;
        const clean = [...new Set(arr.filter(x => typeof x === 'string' && known.has(x)))].slice(0, 8);
        if (clean.length) saved[task] = clean;
      }
      a.chain = JSON.stringify(saved); return send(res, {chain: a.chain});
    }
    if (action === 'providers') {
      if (!['openai', 'gemini', 'compatible'].includes(b.type)) fail(400, 'Pick a service type');
      if (b.type !== 'compatible' && !b.apiKey) fail(400, 'Paste an API key');
      const provider = {id: b.id || F.hex(8), type: b.type, name: b.name || (b.type === 'gemini' ? 'Google Gemini' : 'OpenAI'), baseUrl: b.baseUrl || 'https://api.openai.com/v1', hasKey: !!b.apiKey, hidden: [], models: ['demo-model']};
      a.providers = a.providers.filter(x => x.id !== provider.id).concat(provider); return send(res, provider);
    }
    if (s[0] === 'providers' && s[2] === 'refresh') return send(res, need(a.providers.find(x => x.id === s[1])));
    if (s[0] === 'providers' && s[2] === 'models') {
      const provider = need(a.providers.find(x => x.id === s[1]));
      if (!Array.isArray(b.hidden)) fail(400, 'Send the models to hide');
      provider.hidden = b.hidden.filter(x => provider.models.includes(x));
      if (a.fallback.startsWith(provider.id + '/') && provider.hidden.includes(a.fallback.slice(provider.id.length + 1))) a.fallback = '';
      return send(res, provider);
    }
    if (s[0] === 'providers' && s[2] === 'prices') {
      const provider = need(a.providers.find(x => x.id === s[1]));
      for (const k of ['priceIn', 'priceOut']) {
        if (k in b && (typeof b[k] !== 'number' || !Number.isFinite(b[k]) || b[k] < 0 || b[k] > 10000)) fail(400, 'Prices are dollars per million tokens, between 0 and 10000');
        if (k in b) provider[k] = b[k];
      }
      return send(res, provider);
    }
    if (action === 'download') {
      if (a.download?.state === 'running') fail(409, 'Another model is downloading');
      const entry = F.AI_CATALOG.find(x => x.id === b.id);
      if (entry?.optIn && b.confirm !== true) fail(409, 'This optional uncensored model needs explicit confirmation (confirm: true)');
      const file = entry?.file || String(b.url || '').split('/').pop().split('?')[0];
      if (!entry && (!String(b.url).startsWith('https://') || !/^[\w.-]+\.gguf$/.test(file))) fail(400, 'Paste an https:// link to a .gguf file');
      if (a.files.some(x => x.file === file)) fail(409, 'Model already downloaded');
      const d = a.download = {name: entry?.name || file, file, state: 'running', done: 0, total: entry?.bytes || 100000000, error: null};
      const tick = () => { if (d.state !== 'running') return; d.done = Math.min(d.total, d.done + Math.ceil(d.total / 5)); if (d.done === d.total) { d.state = 'done'; a.files.push({file, bytes: d.total}); } else later(tick); }; later(tick);
      return send(res, d);
    }
    if (action === 'download/cancel') { if (a.download) a.download.state = 'cancelled'; return send(res, ok); }
    if (action === 'runtime/install' || action === 'runtime/upload') return send(res, job(p, 'Installing llama.cpp', () => { a.runtimeInstalled = true; a.runtimeOutdated = false; }));
    if (action === 'benchmark') {
      const result = job(p, 'Benchmarking AI', () => { a.benchmarking = false; a.benchmark = {model: a.localModel, bytes: 1117320736, at: Date.now(), cpu: {pp: 61, tg: 12}, gpu: {pp: 142, tg: 17, name: 'Demo GPU', device: 'Vulkan0'}}; });
      a.benchmarking = true; return send(res, result);
    }
    if (action === 'speak') { p.lastSpoken = b.text; return send(res, ok); }
    // Voice Gateway (TinyASR / VOICEAI)
    if (s[0] === 'voice' && s[1] === 'telegram' && s[2] === 'settings') {
      if (!a.enabled) fail(409, 'Turn on AI first');
      const c = voiceTg(p);
      if (b.token) {
        if (!/^\d{5,15}:[A-Za-z0-9_\-]{20,64}$/.test(String(b.token))) fail(400, "That bot token doesn't look right");
        c.hasToken = true;
      }
      if ('allowlist' in b) c.allowlist = parseAllowlistMock(b.allowlist);
      if (['ar', 'en', 'fr'].includes(b.language)) c.language = b.language;
      if (b.model) c.model = String(b.model);
      return send(res, {ok: true, status: voiceTgStatus(p)});
    }
    if (s[0] === 'voice' && s[1] === 'telegram' && s[2] === 'simulate') {
      // Mock-only test hook (like providers/health {"fail":true}): proves the allowlist gate.
      if (!a.enabled) fail(409, 'Turn on AI first');
      const c = voiceTg(p);
      const chatId = String(b.chatId || '');
      if (!c.allowlist.includes(chatId)) return send(res, {processed: false, reason: 'not-allowed'});
      return send(res, {processed: true, reason: '', reply: b.voice ? '[NOT VERIFIED: mock transcript]' : 'ok'});
    }
    if (s[0] === 'voice' && s[1] === 'transcribe') {
      if (!a.enabled) fail(409, 'Turn on AI first');
      const language = ['ar', 'en', 'fr'].includes(b.language) ? b.language : 'en';
      const modelId = b.model;
      if (!modelId || !voiceModels(p).find(m => m.id === modelId && m.installed)) fail(400, 'Model not installed or not specified');
      if (!b.audioBase64) fail(400, 'audioBase64 required (WAV/PCM 16kHz mono)');
      if (!/^[A-Za-z0-9+/]*={0,2}$/.test(String(b.audioBase64))) fail(400, 'Invalid base64 audio');
      const job = {id: 'asr-' + Date.now() + '-' + Math.random().toString(36).slice(2, 6), kind: 'asr', priority: 5, params: {language, model: modelId, audio: '/cache/asr-' + Date.now() + '.wav'}, state: 'queued', createdAt: Date.now()};
      p.ai.voiceJobs = (p.ai.voiceJobs || []).concat(job);
      later(() => { if (job.state === 'queued' || job.state === 'running') { job.state = 'done'; job.progress = 100; job.checkpoint = {text: '[NOT VERIFIED: mock transcript for ' + language + ']', language, durationSec: 0, model: modelId}; job.finishedAt = Date.now(); } }, 20);
      return send(res, {jobId: job.id, status: 'queued'});
    }
    if (s[0] === 'voice' && s[1] === 'jobs' && s[2] && s[3] === 'cancel') {
      const idx = (p.ai.voiceJobs || []).findIndex(j => j.id === s[2]);
      if (idx === -1) return send(res, {ok: false});
      p.ai.voiceJobs[idx].state = 'cancelled';
      p.ai.voiceJobs[idx].finishedAt = Date.now();
      return send(res, {ok: true});
    }
    if (s[0] === 'voice' && s[1] === 'packs' && s[2] === 'install') {
      const packId = b.id || b.packId;
      const installed = voiceInstalled(p);
      if (!(packId in installed)) return send(res, {ok: false, reason: 'unknown-pack'}, 400);
      if (installed[packId]) return send(res, {ok: false, reason: 'already-installed'}, 400);
      if (packId.includes('fr')) return send(res, {ok: false, reason: 'placeholder-hash'}, 400); // simulate placeholder hash
      installed[packId] = true;
      return send(res, {ok: true, reason: ''});
    }
    if (s[0] === 'voice' && s[1] === 'packs' && s[2] === 'remove') {
      const packId = b.id || b.packId;
      const installed = voiceInstalled(p);
      if (!(packId in installed)) return send(res, {ok: false, reason: 'unknown-model'}, 400);
      if (!installed[packId]) return send(res, {ok: false, reason: 'not-installed'}, 400);
      installed[packId] = false;
      return send(res, {ok: true, reason: ''});
    }
    if (s[0] === 'voice' && s[1] === 'profile') {
      if (!['ultra', 'balanced', 'quality', 'high', 'custom'].includes(b.profile)) return send(res, {ok: false, reason: 'unknown-profile'}, 400);
      p.ai.voiceProfile = b.profile;
      return send(res, {ok: true, reason: ''});
    }
    if (action === 'routines') {
      if (!b.name?.trim()) fail(400, 'Enter a name');
      const routine = {...b, id: b.id || F.hex(8)};
      p.routines = p.routines.filter(x => x.id !== routine.id).concat(routine); return send(res, routine);
    }
    if (action === 'routines/place') { if (!b.name?.trim()) fail(400, 'Enter a place'); return send(res, {place: b.name + ' (demo result)', lat: 51.50853, lon: -0.12574}); }
    if (action === 'routines/settings') {
      for (const k of ['email', 'ntfy', 'telegram']) if (b[k]) {
        const {password, token, ...safe} = b[k]; Object.assign(p.routineSettings[k], safe);
        if (password) p.routineSettings[k].hasPassword = true;
        if (token) p.routineSettings[k].hasToken = true;
      }
      return send(res, ok);
    }
    if (s[0] === 'routines' && s[2] === 'run') {
      const r = need(p.routines.find(x => x.id === s[1])); if (p.routineRunning) fail(409, 'A routine is running');
      p.routineRunning = r.id;
      later(() => { p.routineRunning = null; r.lastRun = Date.now(); r.lastError = null; p.briefs.unshift({id: F.hex(8), routine: r.id, name: r.name, time: Date.now(), seconds: 2, model: r.model, where: 'local', text: '**Demo brief:** Your phone is online. Check Modules for services that need attention.', delivery: {}}); });
      return send(res, ok);
    }
    return false;
  }
  function networkRoute(p, s, method, b, res) {
    const n = p.network, action = s.join('/');
    if (method === 'GET' && action === 'enabled') return send(res, {enabled: n.enabled});
    if (method === 'GET' && !action) {
      if (n.serverUntil < Date.now() && n.jobs.server) n.jobs.server.running = false;
      return send(res, F.networkJson(p));
    }
    if (!n.enabled) fail(409, 'Turn on Network tools in Modules first');
    if (method !== 'POST') return false;
    if (action === 'discover') {
      n.discovery.running = true; n.discovery.started = Date.now();
      later(() => { if (!n.discovery.running) return; n.discovery.running = false; n.discovery.devices = [
        {ip: '192.168.1.1', name: 'Home router', sources: ['ssdp', 'tcp'], ports: [80, 443], lastSeen: Date.now()},
        {ip: '192.168.1.10', name: 'Living room NAS', sources: ['mdns', 'tcp'], ports: [22, 443, 5000], lastSeen: Date.now()},
        {ip: '192.168.1.40', name: 'Gaming PC', sources: ['tcp'], ports: [3389], lastSeen: Date.now() - 86400000}]; }); return send(res, ok);
    }
    if (action === 'discover/cancel') { n.discovery.running = false; return send(res, ok); }
    if (action === 'server') { n.serverUntil = Date.now() + 15000; n.jobs.server = {kind: 'server', running: !!b.enabled, cancelled: false, output: b.enabled ? 'Server listening on 5201\nWaiting for a demo client…' : 'Server stopped', error: null}; return send(res, ok); }
    if (s[0] === 'cancel') { const j = need(n.jobs[s[1]]); j.running = false; j.cancelled = true; return send(res, ok); }
    if (s[0] === 'run' && ['ping', 'tcp', 'traceroute', 'dns', 'scan', 'http', 'whois', 'iperf', 'speed'].includes(s[1])) {
      const kind = s[1]; if (n.jobs[kind]?.running) fail(409, 'Tool is already running');
      if (kind !== 'speed' && !String(b.host || b.url || '').trim()) fail(400, 'Enter a host or URL');
      const j = n.jobs[kind] = {kind, running: true, cancelled: false, output: `Starting ${kind} (simulated)\n`, error: null, tcpFallback: false, result: null};
      later(() => {
        if (j.cancelled) return; j.running = false;
        const outputs = {ping: '4 packets transmitted, 4 received, 0% packet loss\nrtt min/avg/max = 1.2/2.1/3.4 ms', tcp: 'Connected to port ' + (b.port || 443) + ' in 2.4 ms', traceroute: '1 192.168.1.1  1.4 ms\n2 10.10.0.1  5.2 ms\n3 destination  12.1 ms', dns: 'example.com. 300 IN A 93.184.215.14', scan: '22/tcp open ssh\n80/tcp open http\n443/tcp open https', http: 'HTTP/2 200\nserver: demo\ncontent-type: text/html', whois: 'Domain Name: EXAMPLE.COM\nRegistry: IANA (simulated)', iperf: '[SUM] sender 412 Mbits/sec\n[SUM] receiver 398 Mbits/sec', speed: 'Download 92.4 Mbps; upload 24.8 Mbps; connection latency 12 ms'};
        j.output += outputs[kind];
        if (kind === 'http') j.result = {Status: 200, DNS: .004, Connect: .012, TLS: .024, FirstByte: .055, Total: .082, certExpiry: '2027-05-01'};
        if (kind === 'iperf') j.result = {sentMbps: 412, receivedMbps: 398};
        if (kind === 'ping' && b.host === 'denied') { j.error = 'Operation not permitted'; j.tcpFallback = true; j.output = 'This phone does not allow ping from apps.'; }
      }); return send(res, ok);
    }
    return false;
  }
  async function route(req, res) {
    const url = new URL(req.url, 'http://localhost'), method = req.method;
    const shareAsset = S.ASSETS[url.pathname];
    if (shareAsset && method === 'GET') {
      const body = fs.readFileSync(path.join(F.ASSETS, shareAsset));
      return send(res, body, 200, {...S.PAGE_HEADERS, 'Content-Type': MIME[path.extname(shareAsset)]});
    }
    if (url.pathname === S.API || url.pathname.startsWith(`${S.API}/`)) {
      const action = url.pathname.slice(S.API.length + 1);
      if (method !== 'POST' || !S.ACTIONS.has(action)) fail(404, 'No such share endpoint');
      if (!S.browserAllowed(req.headers)) fail(403, 'Use the share page from its own address');
      const length = +req.headers['content-length'];
      if (url.search || !(length >= 2 && length <= 64 * 1024) || req.headers['content-type']?.split(';')[0].trim().toLowerCase() !== 'application/json') {
        fail(400, 'Expected a small JSON share request');
      }
      if (action === 'create' && !authorized(req)) fail(401, 'Log in first');
      const {body} = await readBody(req);
      const scope = S.LOBBY_ACTIONS.has(action) && !req.headers['cf-connecting-ip'] ? req.headers.origin : null;
      return send(res, directShare(action, body, scope), 200, S.NO_STORE);
    }
    if (!url.pathname.startsWith('/api/')) {
      if (method !== 'GET') fail(404, 'Not found');
      const rel = ['/', '/index.html', '/dashboard.html'].includes(url.pathname) ? 'dashboard.html' : decodeURIComponent(url.pathname.slice(1));
      const moduleIcon = /^module-icons\/[a-z0-9-]+\.png$/.test(rel);
      if (rel !== 'dashboard.html' && rel !== 'favicon.svg' && rel !== 'dashboard-i18n.js' && rel !== 'dashboard.css' && rel !== 'tokens.css' && rel !== 'shares.js' && rel !== 'shares.html' && !moduleIcon && !/^(vendor|guides)\/[\w.-]+$/.test(rel)) fail(404, 'Not found');
      const filename = path.join(F.ASSETS, rel); if (!fs.existsSync(filename)) fail(404, 'Not found');
      const stat = fs.statSync(filename), key = stat.mtimeMs + ':' + stat.size;
      let entry = assets.get(filename);
      if (!entry || entry.key !== key) { const raw = fs.readFileSync(filename); entry = {key, raw, gzip: zlib.gzipSync(raw)}; assets.set(filename, entry); }
      const etag = '"' + key + '"', headers = {'Content-Type': MIME[path.extname(filename)] || 'application/octet-stream', 'Content-Security-Policy': CSP, 'X-Frame-Options': 'DENY', 'Referrer-Policy': 'no-referrer', ETag: etag, 'Cache-Control': 'no-cache', Vary: 'Accept-Encoding'};
      if (req.headers['if-none-match'] === etag) return send(res, Buffer.alloc(0), 304, headers);
      const gzip = /gzip/.test(req.headers['accept-encoding'] || ''); if (gzip) headers['Content-Encoding'] = 'gzip';
      return send(res, gzip ? entry.gzip : entry.raw, 200, headers);
    }
    const {body: b, raw} = await readBody(req);
    if (url.pathname === '/api/login' && method === 'POST') { if (b.password !== cluster.self.password) fail(401, 'Wrong password'); const hours = Math.min(Math.max(parseInt(b.durationHours) || 24, 1), 720); return newSession(res, req, hours * 3600e3, !!b.remember); }
    if (!authorized(req)) fail(401, 'Log in first');
    let s = url.pathname.slice(5).split('/').filter(Boolean).map(decodeURIComponent), p = cluster.self;
    if (s[0] === 'nodes') { p = phoneById(s[1]); if (!p.online) fail(502, `${p.name} is offline or unreachable`); s = s.slice(2); }
    const action = s.join('/');
    if (method === 'POST' && action === 'logout') { cluster.self.sessions.delete(session(req)); return send(res, ok, 200, {'Set-Cookie': cookie('')}); }
    if (s[0] === 'opencode') {
      // Phase 2 Slice 1 (REQ-20261228-006): mirrors OpenCode.kt/OpenCodeCore.kt — one lifecycle
      // (stopped/starting/running/failed + reason), configured-provider-only catalog, vault keys
      // never returned. State lives on the phone fixture like servicesProtection.
      const oc = p.opencodeState ||= {configured: {}, running: false, installed: true};
      const OC_SPECS = [
        {id: 'nvidia', name: 'NVIDIA NIM', baseUrl: 'https://integrate.api.nvidia.com/v1', requiresKey: true, models: ['nvidia/nemotron-3-super-120b-a12b', 'nvidia/nemotron-3-nano-30b-a3b']},
        {id: 'tokenharbor', name: 'Token Harbor', baseUrl: 'https://tokenharbor.com/api/v1', requiresKey: true, models: ['deepseek-v4-flash:free', 'deepseek-v3.2:free']},
        {id: 'groq', name: 'Groq', baseUrl: 'https://api.groq.com/openai/v1', requiresKey: true, models: ['llama-3.1-8b-instant', 'llama-3.3-70b-versatile']},
        {id: 'mistral', name: 'Mistral', baseUrl: 'https://api.mistral.ai/v1', requiresKey: true, models: ['mistral-small-latest']},
        {id: 'gemini', name: 'Google Gemini', baseUrl: 'https://generativelanguage.googleapis.com/v1beta', requiresKey: true, models: ['gemini-2.0-flash']},
        {id: 'ollama', name: 'Ollama / local', baseUrl: 'http://127.0.0.1:11434/v1', requiresKey: false, models: ['qwen2.5:0.5b']},
        {id: 'custom', name: 'Custom OpenAI-compatible', baseUrl: '', requiresKey: true, models: ['default']},
      ];
      const ocAudit = (tool, args) => extras.mcp.audit.push({time: Date.now(), client: '127.0.0.1', via: 'dashboard', tool, args: JSON.stringify(args), ok: true});
      const ocStatus = () => {
        const providers = Object.keys(oc.configured).sort();
        const freeRef = providers.filter(id => (OC_SPECS.find(x => x.id === id)?.models || []).some(m => m.endsWith(':free')))
          .map(id => id + '/' + OC_SPECS.find(x => x.id === id).models.find(m => m.endsWith(':free')))[0];
        const firstRef = providers.length ? providers[0] + '/' + (OC_SPECS.find(x => x.id === providers[0])?.models[0] || 'default') : null;
        const status = oc.running ? 'running' : 'stopped';
        const reason = oc.running ? '' : (providers.length ? 'not-running' : 'no-provider');
        return {ok: true, installed: oc.installed, busy: false, status, reason, port: 4096,
          defaultModel: freeRef || firstRef, providers, catalogSource: oc.running ? 'health' : '',
          message: oc.running ? 'Running' : (providers.length ? 'Stopped' : 'Configure a provider key first.'),
          hasPassword: true};
      };
      if (method === 'GET' && (s.length === 1 || action === 'opencode/status')) return send(res, ocStatus());
      if (method === 'GET' && action === 'opencode/catalog') return send(res, {...ocStatus(), specs: OC_SPECS.map(x => ({...x, configured: !!oc.configured[x.id]}))});
      if (method === 'POST' && action === 'opencode/check') return send(res, ocStatus());
      if (method === 'POST' && action === 'opencode/start') {
        if (!Object.keys(oc.configured).length) return send(res, {ok: false, error: 'no-provider', message: 'Configure a provider key first.'}, 400);
        oc.running = true; ocAudit('opencode.start', {});
        return send(res, {...ocStatus(), ok: true, audited: 'start'});
      }
      if (method === 'POST' && action === 'opencode/stop') {
        oc.running = false; ocAudit('opencode.stop', {});
        return send(res, {...ocStatus(), ok: true, audited: 'stop'});
      }
      if (method === 'POST' && action === 'opencode/provider') {
        const id = String(b.provider || '').trim().toLowerCase();
        if (!/^[a-z0-9][a-z0-9_-]{0,63}$/.test(id)) return send(res, {ok: false, error: 'bad-provider'}, 400);
        const spec = OC_SPECS.find(x => x.id === id);
        if (!spec) return send(res, {ok: false, error: 'unknown-provider'}, 400);
        const key = String(b.apiKey || '').trim();
        if (spec.requiresKey) {
          if (!key) return send(res, {ok: false, error: 'bad-key', message: 'Enter an API key.'}, 400);
          if (key.length < 10) return send(res, {ok: false, error: 'bad-key', message: 'The API key is too short.'}, 400);
          if (/\s/.test(key)) return send(res, {ok: false, error: 'bad-key', message: 'The API key must not contain spaces.'}, 400);
        }
        oc.configured[id] = {baseUrl: String(b.baseUrl || spec.baseUrl || '')}; // key itself is never stored in the fixture nor returned
        ocAudit('opencode.provider_set', {provider: id});
        return send(res, {...ocStatus(), ok: true, saved: id});
      }
      if (method === 'POST' && action === 'opencode/provider/remove') {
        const id = String(b.provider || '').trim().toLowerCase();
        if (!/^[a-z0-9][a-z0-9_-]{0,63}$/.test(id)) return send(res, {ok: false, error: 'bad-provider'}, 400);
        delete oc.configured[id];
        ocAudit('opencode.provider_remove', {provider: id});
        return send(res, {...ocStatus(), ok: true, removed: id});
      }
      // Phase 2 Slice 2: chat sessions + streaming (REQ-20261228-006).
      const ocSessions = p.ocSessions ||= {};
      if (method === 'GET' && action === 'opencode/chat-models') {
        const configured = Object.keys(oc.configured);
        const refs = configured.flatMap(id => (OC_SPECS.find(x => x.id === id)?.models || []).map(m => id + '/' + m));
        const freeFirst = [...refs].sort((a, b) => {
          const af = a.endsWith(':free') || a.includes('-free') ? 0 : 1;
          const bf = b.endsWith(':free') || b.includes('-free') ? 0 : 1;
          return af - bf || a.localeCompare(b);
        });
        return send(res, {ok: true, models: freeFirst.map(ref => {
          const slash = ref.indexOf('/'); const id = ref.slice(0, slash); const model = ref.slice(slash + 1);
          const spec = OC_SPECS.find(x => x.id === id);
          return {id: ref, provider: id, name: (spec && spec.name) || id, free: model.endsWith(':free') || model.includes('-free')};
        })});
      }
      if (method === 'GET' && action === 'opencode/sessions') {
        const list = Object.values(ocSessions).sort((a, b) => b.at - a.at);
        return send(res, {ok: true, sessions: list.map(s => ({id: s.id, title: s.title, model: s.model, at: s.at, msgCount: (s.msgs || []).length}))});
      }
      if (method === 'POST' && action === 'opencode/sessions') {
        const id = 's' + Date.now().toString(36) + Math.random().toString(36).slice(2, 4);
        const now = Date.now();
        ocSessions[id] = {id, title: String(b.title || 'New chat'), model: b.model || null, at: now, msgs: []};
        return send(res, {ok: true, session: ocSessions[id]});
      }
      if (method === 'GET' && s.length === 4 && s[0] === 'opencode' && s[1] === 'sessions' && s[3] === 'messages') {
        const s2 = ocSessions[s[2]];
        if (!s2) return send(res, {ok: false, error: 'not-found'}, 404);
        return send(res, {ok: true, session: s2});
      }
      if (method === 'POST' && s.length === 5 && s[0] === 'opencode' && s[1] === 'sessions' && s[3] === 'messages' && s[4] === 'stream') {
        const s2 = ocSessions[s[2]];
        if (!s2) return send(res, {ok: false, error: 'not-found'}, 404);
        s2.msgs = [...(s2.msgs || []), {role: 'user', content: String(b.content || ''), at: Date.now()}];
        const reply = 'This is a canned OpenCode mock reply. Your provider is configured and the stream works.';
        const sse = 'data: {"delta":"This is a canned OpenCode mock reply. "}\n\n' +
          'data: {"delta":"Your provider is configured and the stream works."}\n\n' +
          'data: [DONE]\n\n';
        s2.msgs.push({role: 'assistant', content: reply, at: Date.now()});
        return send(res, sse, 200, {'Content-Type': 'text/event-stream', 'Cache-Control': 'no-cache'});
      }
      if (method === 'POST' && s.length === 4 && s[0] === 'opencode' && s[1] === 'sessions' && s[3] === 'abort') {
        const s2 = ocSessions[s[2]];
        if (!s2) return send(res, {ok: false, error: 'not-found'}, 404);
        s2.aborted = true; s2.at = Date.now();
        return send(res, {ok: true, aborted: true, id: s2.id});
      }
      return unknown(req, res);
    }
    if (s[0] === 'smooth') {
      // Phase 1 Smooth pairing/registry contract (REQ-20261229-006 P2, SMOOTH-1).
      // Mirrors DashboardSmoothRoutes.kt + SmoothCore.kt: single-use ticket (TTL <= 5 min),
      // session-bound, rate-limited, scoped approval subset, revoke/rotate, audit ids only.
      const sm = p.smoothState ||= {tickets:{}, regs:{}, connections:{}, cmdCache:{}, resultCache:{}, notifCache:{}, ackCache:{}, notifDedup:{}};
      sm.notifCache ||= {}; sm.ackCache ||= {}; sm.notifDedup ||= {};
      const now = Date.now();
      const nowIso = () => new Date().toISOString();
      const scopesOk = (arr) => Array.isArray(arr) && arr.length > 0 && arr.every(x => typeof x === 'string' && ['status.read','notifications.receive','notifications.send','commands.execute','mcp.invoke.read','mcp.write'].includes(x));
      const codeOk = (c) => typeof c === 'string' && c.length >= 16 && c.length <= 128 && /^[A-Za-z0-9\-_.]+$/.test(c);
      const fpOk = (f) => typeof f === 'string' && /^sha256:[0-9a-f]{64}$/.test(f);
      const clean = (t) => { if (!t) return null; if (t.state === 'pending' && t.expiresAt <= now) t.state = 'expired'; return t; };
      const activeRegs = () => Object.values(sm.regs).filter(r => !r.revokedAt).sort((a,b)=>a.registeredAt.localeCompare(b.registeredAt));
      if (method === 'GET' && action === 'smooth/pairing-ticket') {
        // dashboard-session gated by the global authorized(req) above
        const code = String(url.searchParams.get('code') || '');
        const clientNonce = String(url.searchParams.get('client_nonce') || '');
        const desktopName = String(url.searchParams.get('desktop_name') || 'unknown').slice(0,64);
        const platform = String(url.searchParams.get('platform') || 'windows').slice(0,32);
        const deviceFingerprint = String(url.searchParams.get('device_fingerprint') || '');
        const requestedScopes = String(url.searchParams.get('requested_scopes') || 'status.read').split(',').map(x=>x.trim()).filter(Boolean);
        if (!codeOk(code)) return send(res, {ok:false, error:'invalid_pairing_code'}, 400);
        if (clientNonce.length < 24) return send(res, {ok:false, error:'invalid_client_nonce'}, 400);
        if (!fpOk(deviceFingerprint)) return send(res, {ok:false, error:'invalid_device_fingerprint'}, 400);
        if (!scopesOk(requestedScopes)) return send(res, {ok:false, error:'invalid_scope'}, 400);
        const recent = Object.values(sm.tickets).filter(t => t.sessionId === (session(req) || '') && (now - t.createdMs) < 60000).length;
        if (recent >= 5) return send(res, {ok:false, error:'rate_limited'}, 429);
        const ticketId = 'pr_' + crypto.randomUUID();
        const ticket = {ticketId, pairingCode: code, sessionId: session(req) || '', clientNonce, desktopName, platform, deviceFingerprint,
          requestedScopes, sentAt: nowIso(), expiresAt: new Date(now + 5*60*1000).toISOString(), createdMs: now, state: 'pending', consumedAt: null};
        sm.tickets[ticketId] = ticket;
        extras.mcp.audit.push({time: now, client: req.socket?.remoteAddress || '127.0.0.1', via: 'dashboard', tool: 'pairing.request', args: JSON.stringify({ticket_id: ticketId, scopes: requestedScopes}), ok: true});
        return send(res, {ok:true, ticket_id: ticketId, pairing_code: code, expires_at: ticket.expiresAt, requested_scopes: requestedScopes});
      }
      if (method === 'GET' && s.length === 3 && s[1] === 'pairing-ticket') {
        const t = clean(sm.tickets[s[2]]);
        if (!t || t.state !== 'pending') return send(res, {ok:false, error:'not_found'});
        return send(res, {ok:true, ticket_id: t.ticketId, state: t.state, desktop_name: t.desktopName, platform: t.platform,
          device_fingerprint: t.deviceFingerprint, requested_scopes: t.requestedScopes, expires_at: t.expiresAt});
      }
      if (method === 'POST' && s.length === 4 && s[1] === 'pairing-ticket' && s[3] === 'approve') {
        const t = clean(sm.tickets[s[2]]);
        if (!t || t.state !== 'pending') return send(res, {ok:false, error:'cannot_approve'}, 409);
        t.state = 'consumed'; t.consumedAt = nowIso();
        const policy = new Set(['status.read','notifications.receive','commands.execute','mcp.invoke.read']);
        const approvedScopes = t.requestedScopes.filter(x => policy.has(x));
        const deviceId = 'dev_' + t.ticketId;
        const credentialId = 'cred_' + t.ticketId;
        sm.regs[deviceId] = {deviceId, name: t.desktopName, fingerprint: t.deviceFingerprint, scopes: approvedScopes, credentialId, registeredAt: nowIso(), revokedAt: null};
        extras.mcp.audit.push({time: now, client: req.socket?.remoteAddress || '127.0.0.1', via: 'dashboard', tool: 'pairing.approve', args: JSON.stringify({ticket_id: t.ticketId, device_id: deviceId, approved_scopes: approvedScopes}), ok: true});
        return send(res, {ok:true, device_id: deviceId, credential_id: credentialId, approved_scopes: approvedScopes, registered_at: sm.regs[deviceId].registeredAt});
      }
      if (method === 'POST' && s.length === 4 && s[1] === 'pairing-ticket' && s[3] === 'deny') {
        const t = sm.tickets[s[2]];
        if (!t) return send(res, {ok:false, error:'not_found'}, 404);
        t.state = 'denied';
        extras.mcp.audit.push({time: now, client: req.socket?.remoteAddress || '127.0.0.1', via: 'dashboard', tool: 'pairing.deny', args: JSON.stringify({ticket_id: t.ticketId}), ok: true});
        return send(res, {ok:true, decision:'denied'});
      }
      if (method === 'GET' && action === 'smooth/registrations') {
        return send(res, {ok:true, registrations: activeRegs().map(r => ({device_id:r.deviceId, name:r.name, fingerprint:r.fingerprint, scopes:r.scopes, registered_at:r.registeredAt, revoked_at:r.revokedAt, state: r.revokedAt ? 'revoked':'connected'}))});
      }
      if (method === 'POST' && s.length === 4 && s[1] === 'registrations' && s[3] === 'revoke') {
        const reg = sm.regs[s[2]];
        if (!reg) return send(res, {ok:false, error:'not_found'}, 404);
        reg.revokedAt = nowIso();
        extras.mcp.audit.push({time: now, client: req.socket?.remoteAddress || '127.0.0.1', via: 'dashboard', tool: 'device.revoke', args: JSON.stringify({device_id: reg.deviceId}), ok: true});
        return send(res, {ok:true, decision:'revoked'});
      }
      if (method === 'POST' && s.length === 4 && s[1] === 'registrations' && s[3] === 'rotate') {
        const reg = sm.regs[s[2]];
        if (!reg || reg.revokedAt) return send(res, {ok:false, error:'not_found'}, 404);
        reg.credentialId = 'cred_' + reg.deviceId + '_rotated_' + now;
        reg.rotationDueAt = new Date(now + 7*24*3600*1000).toISOString();
        extras.mcp.audit.push({time: now, client: req.socket?.remoteAddress || '127.0.0.1', via: 'dashboard', tool: 'device.rotate', args: JSON.stringify({device_id: reg.deviceId, credential_id: reg.credentialId}), ok: true});
        return send(res, {ok:true, device_id: reg.deviceId, credential_id: reg.credentialId, rotation_due_at: reg.rotationDueAt});
      }
      // --- Connection / heartbeat (protocol §5.2 / §5.4) ---
      if (method === 'POST' && action === 'smooth/connection') {
        const deviceId = b && b.device_id;
        const status = b && b.status === 'disconnected' ? 'disconnected' : 'connected';
        if (typeof deviceId !== 'string' || !deviceId.trim()) return send(res, {ok:false, error:'missing_device_id'}, 400);
        const reg = sm.regs[deviceId];
        if (!reg || reg.revokedAt) return send(res, {ok:false, error:'not_found'}, 404);
        const connectionId = 'cs_' + crypto.randomUUID();
        const connection = {connectionId, deviceId, status, lastHeartbeatAt: nowIso(), expiresAt: new Date(now + 5*60*1000).toISOString()};
        sm.connections[connectionId] = connection;
        extras.mcp.audit.push({time: now, client: req.socket?.remoteAddress || '127.0.0.1', via: 'dashboard', tool: 'smooth.connection', args: JSON.stringify({connection_id: connectionId, device_id: deviceId, status}), ok: true});
        return send(res, {ok:true, connection_id: connectionId, device_id: deviceId, status, last_heartbeat_at: connection.lastHeartbeatAt, expires_at: connection.expiresAt});
      }
      if (method === 'GET' && s.length === 3 && s[1] === 'connection') {
        const deviceId = s[2];
        const conn = Object.values(sm.connections).find(c => c.deviceId === deviceId && c.status === 'connected' && Date.parse(c.expiresAt) > now);
        if (!conn) return send(res, {ok:false, error:'not_found'}, 404);
        return send(res, {ok:true, connection_id: conn.connectionId, device_id: conn.deviceId, status: conn.status, last_heartbeat_at: conn.lastHeartbeatAt, expires_at: conn.expiresAt});
      }
      if (method === 'GET' && action === 'smooth/connections') {
        const conns = Object.values(sm.connections).filter(c => c.status === 'connected' && Date.parse(c.expiresAt) > now);
        return send(res, {ok:true, connections: conns.map(c => ({connection_id: c.connectionId, device_id: c.deviceId, status: c.status, last_heartbeat_at: c.lastHeartbeatAt, expires_at: c.expiresAt}))});
      }
      if (method === 'POST' && action === 'smooth/heartbeat') {
        const connectionId = b && b.connection_id;
        if (typeof connectionId !== 'string' || !connectionId.trim()) return send(res, {ok:false, error:'missing_connection_id'}, 400);
        const conn = sm.connections[connectionId];
        if (!conn || conn.status !== 'connected' || conn.expiresAt <= now) return send(res, {ok:false, error:'not_found'}, 404);
        const hbId = 'hb_' + crypto.randomUUID();
        conn.lastHeartbeatAt = nowIso();
        return send(res, {ok:true, heartbeat_id: hbId, connection_id: connectionId, received_at: conn.lastHeartbeatAt});
      }
      // --- Phone→desktop commands (protocol §5.10 DesktopCommand) ---
      if (method === 'POST' && action === 'smooth/commands') {
        const commandId = b ? b.command_id : undefined;
        const deviceId = b ? b.device_id : undefined;
        if (typeof deviceId !== 'string' || !deviceId.trim()) return send(res, {ok:false, error:'not_found'}, 404);
        const reg = sm.regs[deviceId];
        if (!reg || reg.revokedAt) return send(res, {ok:false, error:'not_found'}, 404);
        // idempotency: same command_id returns the cached check
        if (typeof commandId === 'string' && commandId.trim() && sm.cmdCache[commandId]) {
          const c = sm.cmdCache[commandId];
          return send(res, {ok:true, command_id: c.command_id, device_id: c.device_id, action: c.action || '', status: c.status});
        }
        const CMD_SPECS = {
          'status.get': {requiredScope: 'status.read', paramNames: [], requiresConfirmation: false},
          'notification.dismiss': {requiredScope: 'notifications.receive', paramNames: ['local_note_id'], requiresConfirmation: false},
          'notification.clear': {requiredScope: 'notifications.receive', paramNames: [], requiresConfirmation: false},
          'media.transport': {requiredScope: 'commands.execute', paramNames: ['action'], requiresConfirmation: true},
          'taskbar.restore': {requiredScope: 'commands.execute', paramNames: [], requiresConfirmation: true}
        };
        let status = 'ok';
        let checkAction = (b && b.action) || '';
        const spec = CMD_SPECS[b && b.action];
        if (typeof commandId !== 'string' || commandId.trim() === '') {
          status = 'invalid_input';
        } else if (!spec) {
          status = 'unknown_action';
          checkAction = '';
        } else if (b.required_scope !== spec.requiredScope) {
          status = 'invalid_required_scope';
        } else if (!reg.scopes.includes(spec.requiredScope)) {
          status = 'scope_missing';
        } else {
          const params = b.params || {};
          const keys = Object.keys(params);
          if (keys.length !== spec.paramNames.length || spec.paramNames.some(n => !(n in params))) {
            status = 'invalid_params';
          } else if (b.action === 'notification.dismiss' && (typeof params.local_note_id !== 'string' || params.local_note_id.length < 1 || params.local_note_id.length > 128)) {
            status = 'invalid_params';
          } else if (b.action === 'media.transport' && !['play_pause', 'next', 'previous'].includes(params.action)) {
            status = 'invalid_params';
          } else if (spec.requiresConfirmation && !(b.confirmation && typeof b.confirmation.confirmed_by === 'string' && b.confirmation.confirmed_by.trim() !== '' && ['dashboard', 'mcp'].includes(b.confirmation.channel))) {
            status = 'missing_confirmation';
          }
        }
        const check = {command_id: (typeof commandId === 'string' ? commandId : ''), device_id: deviceId, action: checkAction, status};
        if (typeof commandId === 'string' && commandId.trim()) { sm.cmdCache[commandId] = check; }
        return send(res, {ok:true, command_id: check.command_id, device_id: check.device_id, action: check.action, status: check.status});
      }
      // --- Desktop command results (protocol 5.11 CommandResult) ---
      if (method === 'POST' && action === 'smooth/command-result') {
        const resultId = b ? b.result_id : undefined;
        const commandId = b ? b.command_id : undefined;
        const deviceId = b ? b.device_id : undefined;
        if (typeof deviceId !== 'string' || !deviceId.trim()) return send(res, {ok:false, error:'not_found'}, 404);
        const reg = sm.regs[deviceId];
        if (!reg || reg.revokedAt) return send(res, {ok:false, error:'not_found'}, 404);
        // idempotency: same result_id returns the cached check, never re-recorded
        if (typeof resultId === 'string' && resultId.trim() && sm.resultCache[resultId]) {
          const c = sm.resultCache[resultId];
          return send(res, {ok:true, result_id: c.result_id, command_id: c.command_id, device_id: c.device_id, status: c.status});
        }
        const RESULT_STATUSES = ['ok', 'denied', 'failed', 'expired', 'unsupported'];
        const bad = (status) => ({result_id: (typeof resultId === 'string' ? resultId : ''), command_id: (typeof commandId === 'string' ? commandId : ''), device_id: deviceId, status});
        const parseMs = (v) => (typeof v === 'string' && v.trim() !== '') ? Date.parse(v) : null;
        const completedMs = b ? parseMs(b.completed_at) : null;
        const expiresMs = b ? parseMs(b.expires_at) : null;
        const malformed = (b && b.completed_at != null && completedMs === null) || (b && b.expires_at != null && expiresMs === null);
        const issued = (typeof commandId === 'string' && sm.cmdCache[commandId]) ? sm.cmdCache[commandId] : null;
        let status;
        let accepted = false;
        if (typeof resultId !== 'string' || !resultId.trim() || typeof commandId !== 'string' || !commandId.trim()) {
          status = 'invalid_input';
        } else if (malformed) {
          status = 'invalid_input';
        } else if (issued && issued.device_id !== deviceId) {
          status = 'invalid_input';
        } else if (!RESULT_STATUSES.includes(b.status)) {
          status = 'invalid_status';
        } else if (b.duration_ms != null && (typeof b.duration_ms !== 'number' || b.duration_ms < 0)) {
          status = 'invalid_input';
        } else if (completedMs !== null && expiresMs !== null && expiresMs > completedMs + 600000) {
          status = 'invalid_input';
        } else if (expiresMs !== null && now > expiresMs) {
          status = 'expired';
        } else if (b.status !== 'ok') {
          if (b.result != null) {
            status = 'invalid_result';
          } else if (b.error == null) {
            status = 'missing_error';
          } else if (typeof b.error !== 'object' || Array.isArray(b.error) || typeof b.error.code !== 'string' || b.error.code.trim() === '' || b.error.code.length > 64 || typeof b.error.message !== 'string' || b.error.message.trim() === '' || b.error.message.length > 256) {
            status = 'invalid_error';
          } else {
            status = b.status;
            accepted = true;
          }
        } else {
          if (b.error != null) {
            status = 'invalid_error';
          } else if (b.result != null && (typeof b.result !== 'object' || Array.isArray(b.result))) {
            status = 'invalid_result';
          } else if (b.result != null && JSON.stringify(b.result).length > 8192) {
            status = 'invalid_result';
          } else {
            status = 'ok';
            accepted = true;
          }
        }
        const check = bad(status);
        if (accepted && typeof resultId === 'string' && resultId.trim()) {
          sm.resultCache[resultId] = check;
          const tool = status === 'ok' ? 'command.executed' : status === 'denied' ? 'command.denied' : 'command.result';
          const args = {result_id: check.result_id, command_id: check.command_id, device_id: check.device_id, status: check.status};
          if (b.duration_ms != null) args.duration_ms = b.duration_ms;
          extras.mcp.audit.push({time: now, client: req.socket?.remoteAddress || '127.0.0.1', via: 'dashboard', tool, args: JSON.stringify(args), ok: true});
        }
        return send(res, {ok:true, result_id: check.result_id, command_id: check.command_id, device_id: check.device_id, status: check.status});
      }
      // --- Notification events / acks (protocol 5.8 / 5.9) ---
      if (method === 'POST' && action === 'smooth/notification') {
        const eventId = b ? b.event_id : undefined;
        const deviceId = b ? b.device_id : undefined;
        if (typeof deviceId !== 'string' || !deviceId.trim()) return send(res, {ok:false, error:'not_found'}, 404);
        const reg = sm.regs[deviceId];
        if (!reg || reg.revokedAt) return send(res, {ok:false, error:'not_found'}, 404);
        if (typeof eventId === 'string' && eventId.trim() && sm.notifCache[eventId]) {
          const c = sm.notifCache[eventId];
          return send(res, {ok:true, event_id: c.event_id, device_id: c.device_id, origin: c.origin || '', status: 'duplicate'});
        }
        const MODES = ['off','app_only','title_only','full'];
        const POLICIES = ['allowlist','user_forward','test'];
        const PRIORITIES = ['low','normal','high','critical'];
        const KINDS = ['none','open_app','open_link'];
        let status = 'accepted';
        let checkOrigin = (b && b.origin) || '';
        const nowMs = Date.now();
        const parseMs = (v) => (typeof v === 'string' && v.trim() !== '') ? Date.parse(v) : null;
        const malformed = (b && b.expires_at != null && parseMs(b.expires_at) === null);
        if (typeof eventId !== 'string' || !eventId.trim() || typeof deviceId !== 'string' || !deviceId.trim() || typeof b.origin !== 'string' || !['phone','desktop'].includes(b.origin)) {
          status = 'invalid_input';
          checkOrigin = '';
        } else if (typeof b.source !== 'string' || !['phone_relay','smooth_windows','test'].includes(b.source)) {
          status = 'invalid_source';
        } else {
          const hop = (typeof b.hop === 'number') ? b.hop : 1;
          const maxHops = (typeof b.max_hops === 'number') ? b.max_hops : 2;
          if (hop < 1 || maxHops < 1 || maxHops > 4 || hop > maxHops) {
            status = 'invalid_input';
          } else if (malformed || (parseMs(b.expires_at) !== null && nowMs > parseMs(b.expires_at))) {
            status = 'expired';
          } else if (b.receiver_opt_in !== true) {
            status = 'opt_out';
          } else {
            const priv = b.privacy || {};
            const mode = (typeof priv.mode === 'string' && priv.mode.trim() !== '') ? priv.mode : 'off';
            const policy = (typeof priv.policy === 'string' && priv.policy.trim() !== '') ? priv.policy : 'allowlist';
            const redacted = priv.redacted === true;
            const rev = (typeof priv.redaction_version === 'number') ? priv.redaction_version : 1;
            if (!MODES.includes(mode)) status = 'invalid_mode';
            else if (!POLICIES.includes(policy)) status = 'invalid_policy';
            else if (mode === 'off') status = 'invalid_privacy';
            else if (!redacted && !(mode === 'full' && policy !== 'test')) status = 'invalid_privacy';
            else if (rev < 1) status = 'invalid_privacy';
            else {
              const pkg = (typeof b.package === 'string' ? b.package : '');
              const app = (typeof b.app_name === 'string' ? b.app_name : '');
              const title = (typeof b.title === 'string' ? b.title : '');
              const body = (typeof b.body === 'string' ? b.body : '');
              const enc = (s) => new TextEncoder().encode(s).length;
              if (!pkg || enc(pkg) > 256) status = 'invalid_input';
              else if (app !== '' && enc(app) > 128) status = 'invalid_input';
              else if (enc(title) > 256) status = 'invalid_input';
              else if (enc(body) > 2048) status = 'invalid_input';
              else if ((mode === 'app_only' || mode === 'title_only') && body !== '') status = 'invalid_privacy';
              else {
                const dk = (typeof b.dedup_key === 'string' ? b.dedup_key : '');
                if (!dk.startsWith('sha256:') || dk.length !== 71) status = 'invalid_dedup';
                else {
                  const link = (typeof b.link === 'string' && b.link !== null ? b.link : null);
                  if (link != null && link !== '' && !link.startsWith('https://')) status = 'invalid_link';
                  else {
                    const act = (typeof b.action === 'object' && b.action !== null && !Array.isArray(b.action) ? b.action : null);
                    if (act !== null) {
                      const kind = (typeof act.kind === 'string' ? act.kind : '');
                      const target = (typeof act.target === 'string' ? act.target : null);
                      if (!KINDS.includes(kind)) status = 'invalid_action';
                      else if (kind === 'none' && target !== null) status = 'invalid_action';
                      else if (kind === 'open_link' && (target === null || !target.startsWith('https://'))) status = 'invalid_action';
                    }
                    const red = (typeof b.redaction === 'object' && b.redaction !== null && !Array.isArray(b.redaction) ? b.redaction : null);
                    if (status === 'accepted' && red !== null) {
                      const rm = (typeof red.mode === 'string' ? red.mode : '');
                      const dropped = red.dropped === true;
                      if (rm !== '' && rm !== mode) status = 'invalid_privacy';
                      else if (dropped) status = 'invalid_privacy';
                    }
                  }
                }
              }
            }
          }
        }
        if (status === 'accepted') {
          const privSec = !!(b && b.privacy && b.privacy.secret === true);
          const redSec = !!(b && b.redaction && b.redaction.secret === true);
          if (privSec || redSec) { status = 'secret_dropped'; }
        }
        if (status === 'accepted') {
          const dk = (typeof b.dedup_key === 'string' ? b.dedup_key : '');
          const dedupSeen = sm.notifDedup ||= {};
          if (dedupSeen[dk]) { status = 'duplicate'; }
          else { dedupSeen[dk] = nowMs; }
        }
        const check = {event_id: (typeof eventId === 'string' ? eventId : ''), device_id: deviceId, origin: checkOrigin, status};
        if (status === 'accepted') {
          sm.notifCache[eventId] = check;
          extras.mcp.audit.push({time: nowMs, client: req.socket?.remoteAddress || '127.0.0.1', via: 'dashboard', tool: 'notification.event', args: JSON.stringify({event_id: check.event_id, device_id: check.device_id, origin: check.origin, mode: ((b.privacy||{}).mode), policy: ((b.privacy||{}).policy), priority: (b.priority||null), status: check.status}), ok: true});
        }
        return send(res, {ok:true, event_id: check.event_id, device_id: check.device_id, origin: check.origin, status: check.status});
      }
      if (method === 'POST' && action === 'smooth/ack') {
        const ackId = b ? b.ack_id : undefined;
        const eventId2 = (b && typeof b.event_id === 'string' ? b.event_id : null);
        if (typeof ackId === 'string' && ackId.trim() && sm.ackCache[ackId]) {
          const c = sm.ackCache[ackId];
          return send(res, {ok:true, ack_id: c.ack_id, event_id: c.event_id || null, status: c.status});
        }
        if (typeof ackId !== 'string' || !ackId.trim()) {
          return send(res, {ok:true, ack_id: ackId || '', event_id: eventId2, status: 'invalid_input'});
        }
        const STATUSES = ['accepted','duplicate','rejected','expired'];
        const ERROR_CODES = ['schema_rejected','expired','dedup_rejected','opt_out','rate_limited','loop_detected','secret_dropped','unsupported_protocol','invalid_link'];
        let status = 'accepted';
        const nowMs = Date.now();
        const parseMs2 = (v) => (typeof v === 'string' && v.trim() !== '') ? Date.parse(v) : null;
        const malformed2 = (b && b.received_at != null && parseMs2(b.received_at) === null) || (b && b.expires_at != null && parseMs2(b.expires_at) === null);
        const receivedMs = parseMs2(b && b.received_at) || nowMs;
        const expiresMs = parseMs2(b && b.expires_at);
        if (malformed2) {
          status = 'invalid_input';
        } else if (expiresMs !== null && expiresMs > receivedMs + 600 * 1000) {
          status = 'invalid_input';
        } else if (expiresMs !== null && nowMs > expiresMs) {
          status = 'expired';
        } else if (!STATUSES.includes(b.status)) {
          status = 'invalid_status';
        } else {
          const ec = (typeof b.error_code === 'string' ? b.error_code : null);
          const needs = (b.status === 'rejected' || b.status === 'expired');
          if (needs && (!ec || ec === '')) status = 'missing_error_code';
          else if (needs && !ERROR_CODES.includes(ec)) status = 'invalid_error_code';
          else if (!needs && ec !== null && ec !== '') status = 'invalid_error_code';
          else status = b.status;
        }
        const check = {ack_id: ackId, event_id: eventId2, status};
        if (STATUSES.includes(status)) {
          sm.ackCache[ackId] = check;
          extras.mcp.audit.push({time: nowMs, client: req.socket?.remoteAddress || '127.0.0.1', via: 'dashboard', tool: 'event.ack', args: JSON.stringify({ack_id: check.ack_id, event_id: check.event_id, status: check.status}), ok: true});
        }
        return send(res, {ok:true, ack_id: check.ack_id, event_id: check.event_id, status: check.status});
      }
      return unknown(req, res);
    }
    if (action === 'ui/prefs') {
      // Dashboard customization, as the phone stores it. MOCK_NO_PREFS=1 behaves like an older phone without the endpoint.
      if (process.env.MOCK_NO_PREFS) fail(404, 'Not found');
      if (method === 'GET') return send(res, cluster.uiPrefs || {});
      if ((req.headers['x-phoneserver-request'] || req.headers['x-phoneserver-request']) !== '1') fail(403, 'Missing X-PhoneServer-Request header');
      if (method === 'PUT') {
        if (!b || typeof b !== 'object' || Array.isArray(b)) fail(400, 'Preferences must be a JSON object');
        if (raw.length > 256 * 1024) fail(413, 'Preferences are limited to 256 KB');
        cluster.uiPrefs = {...b, updated: Date.now()};
        return send(res, cluster.uiPrefs);
      }
      if (method === 'DELETE') { cluster.uiPrefs = null; return send(res, {}); }
      return unknown(req, res);
    }
    if (action === 'services-protection') {
      // Mirrors Dashboard.saveServicesProtection: {services, required}; only a hash of the
      // password is kept (SHA-256 here, PBKDF2 on the phone). Changing the set while a
      // password is set — including clearing it — needs currentPassword.
      const protection = p.servicesProtection ||= {services: [], passwordHash: null};
      if (method === 'GET') return send(res, F.servicesProtectionJson(p));
      if (method === 'PUT') {
        if (!Array.isArray(b.services)) fail(400, 'services must be a list of service names');
        const names = [];
        for (const entry of b.services) {
          const name = typeof entry === 'string' ? entry.trim() : '';
          if (!name || !/^[A-Za-z0-9._-]{1,64}$/.test(name)) fail(400, "Each protected service must be a non-empty service name (letters, digits, '.', '_' or '-')");
          if (!names.includes(name)) names.push(name);
        }
        names.sort();
        const auditProtection = (okAudit, error) => extras.mcp.audit.push({time: Date.now(), client: '127.0.0.1', via: 'dashboard', tool: 'services.protection_set', args: JSON.stringify({services: names}), ok: okAudit, ...(error ? {error} : {})});
        const hash = value => crypto.createHash('sha256').update(String(value || '')).digest('hex');
        if (protection.passwordHash && hash(b.currentPassword) !== protection.passwordHash) { auditProtection(false, 'Current service password is incorrect'); fail(403, 'Current service password is incorrect'); }
        if (!names.length) { p.servicesProtection = {services: [], passwordHash: null}; auditProtection(true); return send(res, F.servicesProtectionJson(p)); }
        if (typeof b.password !== 'string' || b.password.length < 12 || b.password.length > 128 || /[\x00-\x1f\x7f]/.test(b.password)) fail(400, 'Use 12–128 characters without control characters');
        p.servicesProtection = {services: names, passwordHash: hash(b.password)};
        auditProtection(true);
        return send(res, F.servicesProtectionJson(p));
      }
      return unknown(req, res);
    }
    if (action === 'notify-policies') {
      // Mirrors Dashboard.notifyPoliciesJson/saveNotifyPolicies: base families, then this
      // phone's daemon names, then configured keys; only wires all/errors/never, all clears.
      const base = ['updates', 'backup', 'cluster', 'power', 'battery', 'camera', 'service', 'job', 'test'];
      const store = p.notifyPolicies ||= {};
      const payload = () => {
        const known = new Map(base.map(k => [k, k]));
        for (const name of F.serviceList(p)) {
          const key = String(name).trim().toLowerCase();
          if (/^[A-Za-z0-9._-]{1,64}$/.test(key) && !known.has(key)) known.set(key, String(name).trim());
        }
        for (const key of Object.keys(store).sort()) if (!known.has(key)) known.set(key, key);
        const policies = {};
        for (const k of Object.keys(store).sort()) policies[k] = store[k];
        return {policies, services: [...known].map(([key, label]) => ({key, label})), valid: ['all', 'errors', 'never']};
      };
      if (method === 'GET') return send(res, payload());
      if (method === 'PUT') {
        if (!b.policies || typeof b.policies !== 'object' || Array.isArray(b.policies)) fail(400, 'policies must be an object mapping service names to all, errors or never');
        const parsed = {};
        for (const [rawKey, rawVal] of Object.entries(b.policies)) {
          const service = String(rawKey).trim().toLowerCase();
          if (!/^[A-Za-z0-9._-]{1,64}$/.test(service)) fail(400, "Each notification policy service must be a non-empty service name (letters, digits, '.', '_' or '-')");
          const wire = typeof rawVal === 'string' ? rawVal.trim().toLowerCase() : '';
          if (!['all', 'errors', 'never'].includes(wire)) fail(400, `Policy for ${service} must be one of: all, errors, never`);
          parsed[service] = wire;
        }
        for (const [service, wire] of Object.entries(parsed)) {
          if (wire === 'all') delete store[service]; else store[service] = wire;
        }
        extras.mcp.audit.push({time: Date.now(), client: '127.0.0.1', via: 'dashboard', tool: 'notify.policies_set', args: JSON.stringify({services: Object.keys(parsed).sort()}), ok: true});
        return send(res, payload());
      }
      return unknown(req, res);
    }
    if (action.startsWith('dns-forward')) {
      // Mirrors Dashboard.dnsForward + DnsForwardBridge.status; GET carries no note,
      // the POSTs append the listening-state-only note like dnsForwardStatusWithNote.
      const st = dnsForwardState(p);
      const withNote = status => ({...status, note: DNS_FWD_NOTE});
      const audit = (tool, args, error) => extras.mcp.audit.push({time: Date.now(), client: '127.0.0.1', via: 'dashboard', tool, args: JSON.stringify(args), ok: !error, ...(error ? {error} : {})});
      if (method === 'GET' && action === 'dns-forward/status') return send(res, dnsForwardStatus(st));
      if (method === 'POST' && action === 'dns-forward/enable') {
        if (!('enabled' in b)) fail(400, 'enabled (true or false) is required');
        const on = b.enabled === true || b.enabled === 'true';
        st.enabled = on;
        if (on) dnsForwardStart(st); else dnsForwardStop(st);
        const status = dnsForwardStatus(st);
        audit('dns_forward.enable', {enabled: on, tier: 'unrooted', running: status.running, mode: status.mode},
          on && !status.running && status.lastError ? status.lastError : null);
        return send(res, withNote(status));
      }
      if (method === 'POST' && action === 'dns-forward/config') {
        const port = 'port' in b ? (typeof b.port === 'number' ? Math.trunc(b.port) : -1) : st.port;
        const loopbackOnly = 'loopbackOnly' in b ? (b.loopbackOnly === true || b.loopbackOnly === 'true') : st.loopbackOnly;
        let upstreamsCsv = null;
        if ('upstreams' in b) {
          if (Array.isArray(b.upstreams)) {
            for (const entry of b.upstreams) if (typeof entry !== 'string') fail(400, 'Each upstream must be a "host:port" string');
            upstreamsCsv = b.upstreams.join(',');
          } else if (typeof b.upstreams === 'string') upstreamsCsv = b.upstreams;
          else fail(400, 'upstreams must be a "host:port" string or a list of "host:port" strings');
        }
        const plan = dnsBindPlan(port, loopbackOnly);
        if (!plan.attemptBind) fail(400, plan.reason);
        const parsed = dnsParseUpstreams(upstreamsCsv ?? st.upstreams.map(u => `${u.host}:${u.port}`).join(','));
        const validation = dnsValidateChain(parsed, plan.bindAddress, plan.bindPort);
        if (!validation.ok) fail(400, `DNS upstream chain refused (${validation.error}): it must be non-empty and must never point back at this listener (${plan.bindAddress}:${plan.bindPort}).`);
        st.port = port; st.loopbackOnly = loopbackOnly; st.upstreams = validation.upstreams;
        if (st.running) { dnsForwardStop(st); dnsForwardStart(st); }
        const status = dnsForwardStatus(st);
        audit('dns_forward.config', {port, loopbackOnly, upstreams: validation.upstreams.map(u => `${u.host}:${u.port}`), tier: 'unrooted', running: status.running, mode: status.mode},
          status.enabled && !status.running && status.lastError ? status.lastError : null);
        return send(res, withNote(status));
      }
      return unknown(req, res);
    }
    if (action === 'developer/folder' && method === 'GET') {
      // Mirrors Dashboard's developer-folder status shape (path/access/exists/resolved/guest/default).
      return send(res, {path: '/storage/emulated/0/Projects', access: true, exists: true,
        resolved: '/storage/emulated/0/Projects', guest: 'phone/', default: '/storage/emulated/0/Projects'});
    }
    if (s[0] === 'telemetry') {
      // Mirrors TelemetryService: fingerprints list (status filter), detail, alerts since.
      const now = Date.now();
      const fps = [
        {fingerprint: 'a'.repeat(64), toolId: 'sanad-core', taskType: 'runtime', errorCode: 'E_CONN_RESET', errorSignature: 'conn-reset-after-304', versionWindow: '1.4', firstSeen: now - 3600_000, lastSeen: now - 60_000, totalCount: 120, totalFailures: 96, windowCount: 40, windowFailures: 32, windowRate: 0.8, p95Ms: 2400, queueMax: 12, status: 'critical', trendPerMin: 1.5, lastAlertAt: now - 120_000},
        {fingerprint: 'b'.repeat(64), toolId: 'wasl-bridge', taskType: 'sync', errorCode: null, errorSignature: null, versionWindow: '0.9', firstSeen: now - 7200_000, lastSeen: now - 300_000, totalCount: 30, totalFailures: 2, windowCount: 3, windowFailures: 0, windowRate: 0, p95Ms: 800, queueMax: 3, status: 'open', trendPerMin: -0.5, lastAlertAt: null},
      ];
      if (method === 'GET' && s[1] === 'fingerprints') {
        const status = new URL(req.url, 'http://x').searchParams.get('status');
        return send(res, {fingerprints: status ? fps.filter(f => f.status === status) : fps});
      }
      if (method === 'GET' && s[1] === 'fingerprint') {
        const hit = fps.find(f => f.fingerprint === s[2]);
        if (!hit) fail(404, 'unknown fingerprint');
        return send(res, hit);
      }
      if (method === 'GET' && s[1] === 'alerts') {
        const since = Number(new URL(req.url, 'http://x').searchParams.get('since') || 0);
        const alerts = [{fingerprint: fps[0].fingerprint, at: now - 120_000, reason: 'failures>=20 rate>=25%'}].filter(a => a.at >= since);
        return send(res, {alerts});
      }
    }
    if (s[0] === 'wake' && s[1] === 'send' && method === 'POST') {
      // Mirrors WakeClient.send: known peer -> multi-path result (UDP verified by default, plus
      // WOL/SMS when saved); unknown -> named refusal with a next step.
      const peer = cluster.members.find(m => m.id === b.peerId);
      const t = wakeTargets[b.peerId] || {};
      const attempts = [];
      if (peer) {
        let paths = ['udp'];
        if (t.mac) paths.push('wol');
        if (t.phone) paths.push('sms');
        if (b.prefer && paths.includes(b.prefer)) paths = [b.prefer, ...paths.filter(p => p !== b.prefer)];
        for (const path of paths) {
          if (path === 'udp') attempts.push({path, state: 'verified', reason: '', detail: 'verified ack (started)'});
          else if (path === 'wol') attempts.push({path, state: 'sent', reason: '', detail: 'magic packet sent — no acknowledgement'});
          else attempts.push({path, state: 'sent', reason: '', detail: 'signed wake message sent — no delivery acknowledgement'});
        }
      }
      extras.mcp.audit.push({time: Date.now(), client: '127.0.0.1', via: 'dashboard', tool: 'wake.send', args: JSON.stringify({peerId: String(b.peerId || '').slice(0, 16), ok: !!peer, path: peer ? 'udp' : '', verified: !!peer, delivered: !!peer}), ok: !!peer});
      if (!peer) return send(res, {ok: false, delivered: false, verified: false, path: '', reason: 'unknown-peer', nextStep: 'That phone is no longer in the cluster. Pair it again from Devices.', forceStop: wakeForceStop, attempts: []});
      return send(res, {ok: true, delivered: true, verified: true, path: 'udp', peer: peer.name, address: peer.address || '', rttMs: 12, ackStatus: 'started', ackVerified: true, reason: '', nextStep: '', forceStop: wakeForceStop, attempts});
    }
    if (s[0] === 'wake' && s[1] === 'targets') {
      // Mirrors GET/POST/DELETE /api/wake/targets with the same validation as WakeTargets.save.
      if (method === 'GET') {
        const report = {};
        for (const [id, t] of Object.entries(wakeTargets)) {
          const m = id === cluster.self.id ? cluster.self : cluster.members.find(x => x.id === id);
          report[id] = {...t, name: m ? m.name : '', paired: !!m, certKnown: !!m};
        }
        return send(res, {targets: report, order: ['udp', 'wol', 'sms', 'adb']});
      }
      if (method === 'POST') {
        const peerId = String(b.peerId || '').trim();
        if (!(peerId === cluster.self.id || cluster.members.some(m => m.id === peerId))) fail(400, 'Unknown phone');
        const macRaw = String(b.mac || '').trim();
        const mac = macRaw ? normWakeMac(macRaw) : '';
        if (macRaw && !mac) fail(400, 'The MAC address should look like 3c:7c:3f:12:34:56');
        const phoneRaw = String(b.phone || '').trim();
        const phone = phoneRaw ? normWakePhone(phoneRaw) : '';
        if (phoneRaw && !phone) fail(400, 'Enter the number with its country code, like +213555123456');
        const broadcast = String(b.broadcast || '').trim();
        if (broadcast && !/^(25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)(\.(25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)){3}$/.test(broadcast)) fail(400, 'The broadcast address should look like 192.168.1.255');
        const port = Number(b.port === undefined || b.port === '' ? 9 : b.port);
        if (!Number.isInteger(port) || port < 1 || port > 65535) fail(400, 'The port should be between 1 and 65535');
        const target = {mac, phone, broadcast, port, updatedAt: Date.now()};
        wakeTargets[peerId] = target;
        extras.mcp.audit.push({time: Date.now(), client: '127.0.0.1', via: 'dashboard', tool: 'wake.targets.set', args: JSON.stringify({peerId: peerId.slice(0, 16), hasMac: !!mac, hasPhone: !!phone}), ok: true});
        return send(res, {ok: true, target});
      }
      if (method === 'DELETE') {
        const peerId = String(new URL(req.url, 'http://x').searchParams.get('peerId') || b.peerId || '').trim();
        if (!peerId) fail(400, 'Unknown phone');
        delete wakeTargets[peerId];
        extras.mcp.audit.push({time: Date.now(), client: '127.0.0.1', via: 'dashboard', tool: 'wake.targets.remove', args: JSON.stringify({peerId: peerId.slice(0, 16)}), ok: true});
        return send(res, {ok: true});
      }
    }
    if (s[0] === 'wake-listener') {
      // Mirrors Dashboard: GET status heartbeat, POST {enabled} toggles the listener.
      if (method === 'GET') return send(res, {...wakeListener, updatedAt: Date.now()});
      if (method === 'POST') {
        wakeListener.enabled = b.enabled !== false;
        wakeListener.state = wakeListener.enabled ? 'alive' : 'stopped';
        extras.mcp.audit.push({time: Date.now(), client: '127.0.0.1', via: 'dashboard', tool: 'wake_listener.set', args: JSON.stringify({enabled: wakeListener.enabled}), ok: true});
        return send(res, wakeListener);
      }
    }
    if (s[0] === 'cluster') {
      if (method === 'GET' && s.length === 1) return send(res, clusterJson());
      if (method === 'GET' && action === 'cluster/edition') return send(res, {mode: p.edition || 'full'});
      if (method === 'GET' && action === 'cluster/commands') return send(res, F.clusterCommands());
      if (method === 'POST') {
        if (action === 'cluster/edition') {
          if (!['full', 'lite'].includes(b.mode)) fail(400, 'Unknown edition: use full or lite');
          p.edition = b.mode;
          // The real server broadcasts the switch to every online peer (Cluster.setEdition).
          const applied = cluster.members.filter(m => m.online !== false).length;
          for (const m of cluster.members) m.edition = b.mode;
          return send(res, {mode: p.edition, applied});
        }
        if (action === 'cluster/name') { if (!b.name?.trim()) fail(400, 'Enter a name'); cluster.self.name = b.name.trim(); }
        else if (action === 'cluster/discover') { cluster.discovering = true; later(() => { cluster.discovering = false; cluster.discovered = [{id: 'new-phone', name: 'Kitchen phone', address: '192.168.1.52', port: 8801, member: cluster.members.some(m => m.id === 'new-phone')}]; }); }
        else if (action === 'cluster/pair') {
          if (!b.address?.trim()) fail(400, 'Enter the other phone’s address');
          const outgoing = cluster.outgoing = {name: 'Kitchen phone', state: 'waiting', code: '482916'};
          later(() => { if (cluster.outgoing !== outgoing) return; outgoing.state = 'approved'; if (!cluster.members.some(m => m.id === 'new-phone')) cluster.members.push(F.createPhone({id: 'new-phone', name: 'Kitchen phone', model: 'Google Pixel 6', ips: ['192.168.1.52'], variant: 'member'})); }, delayMs * 3);
        } else if (action === 'cluster/pair/cancel') cluster.outgoing = null;
        else if (action === 'cluster/leave') cluster.members = [];
        else if (s[1] === 'members' && s[3] === 'remove') { phoneById(s[2]); cluster.members = cluster.members.filter(m => m.id !== s[2]); }
        else if (s[1] === 'requests' && ['approve', 'reject'].includes(s[3])) { const r = need(cluster.pending.find(x => x.id === s[2])); if (s[3] === 'approve') cluster.members.push(F.createPhone({id: r.id, name: r.name, model: r.model, ips: [r.address], variant: 'member'})); cluster.pending = cluster.pending.filter(x => x !== r); }
        else if (action === 'cluster/exec') {
          // Mirror the real gate: the client only picks an id from the catalog, and elevated
          // actions need Shizuku granted on the target. Every run lands in the audit log.
          const act = F.clusterCommands().actions.find(a => a.id === String(b.action || ''));
          if (!act) fail(400, 'Unknown quick action; see GET /api/cluster/commands');
          const target = String(b.target || 'self');
          if (act.elevated && extras.shizuku !== 'ready')
            return send(res, {ok: false, action: act.id, target, error: "Shizuku isn't granted on this phone; grant it under Phone control first"});
          extras.mcp.audit.push({time: Date.now(), client: '127.0.0.1', via: 'cluster', tool: 'quick:' + act.id, args: JSON.stringify({action: act.id, target}), ok: true});
          return send(res, {ok: true, action: act.id, target, result: {ran: act.dryRun, mock: true}});
        }
        else if (action === 'cluster/update-rollout') {
          // Mirrors Dashboard.clusterUpdateRollout: online members only, followers sorted,
          // leader (smallest online id) last, one at a time; 409 while one is running.
          if (cluster.updateRollout) fail(409, 'A cluster update rollout is already running');
          const online = phones().filter(x => x === cluster.self || x.online !== false);
          const leader = online.map(x => x.id).sort()[0];
          const order = [...online.map(x => x.id).filter(id => id !== leader).sort(), leader];
          const version = typeof b.version === 'string' && b.version.trim() ? b.version.trim() : null;
          const target = version || cluster.self.update.latest.version;
          cluster.updateRollout = {order, leader, version};
          extras.mcp.audit.push({time: Date.now(), client: '127.0.0.1', via: 'cluster', tool: 'update_rollout.start', args: JSON.stringify({order, leader, version}), ok: true});
          const updated = [], failed = [];
          const step = i => {
            if (i >= order.length) {
              cluster.updateRollout = null;
              extras.mcp.audit.push({time: Date.now(), client: '127.0.0.1', via: 'cluster', tool: 'update_rollout.finish', args: JSON.stringify({order, leader, updated, failed}), ok: !failed.length, ...(failed.length ? {error: `${failed.length} phone(s) did not update`} : {})});
              return;
            }
            const phone = phones().find(x => x.id === order[i]);
            later(() => { if (phone && phone.online !== false) { phone.version = target; updated.push(phone.id); } else failed.push(order[i]); step(i + 1); });
          };
          step(0);
          return send(res, {ok: true, running: true, order, leader, version, skipped: phones().filter(x => !order.includes(x.id)).map(x => x.id)});
        }
        else return unknown(req, res);
        return send(res, ok);
      }
    }
    if (method === 'GET') {
      const views = {status: F.status, overview: p => ({status: F.status(p), modules: editionModules(p), deploys: F.deploys(p), services: F.services(p)}), settings: editionSettings, modules: editionModules, job: F.job, services: F.services, deploys: F.deploys, update: F.updateJson, 'update/prefs': F.updatePrefsJson, tailscale: F.tailscaleJson, diagnostics: F.diagnosticsJson};
      if (views[action]) { if (action === 'update' && url.searchParams.has('refresh')) p.update.checkedAt = Math.floor(Date.now() / 1000); const payload = views[action](p); return send(res, action === 'update' ? {...payload, transport: p.update.transport || 'STOCK_PROMPT'} : payload); }
      if (action === 'adguard/watchdog') return send(res, cluster.watchdog || {ok: true, available: true, problems: [], actions: [], health: {running: true, protectionEnabled: true, filteringEnabled: true, enabledFilters: 64, rulesTotal: 4871782, nonGlobalClients: 0, dnsPort: 1053, dnsListening: true, tlsWant: true, tlsListening: true}, lastRun: Date.now(), lastRepair: 0});
      if (action === 'adguard/tls') return send(res, cluster.adguardTls || {enabled: true, httpsPort: 8443, dotPort: 8854, listening: true, certs: true, dnsName: 'phone.ts.net', certDomains: ['phone.ts.net'], error: null});
      if (action === 'adguard/status') return send(res, cluster.adguardStatus || {enabled: true, tls: true, listening: true, certs: true, upstream: '127.0.0.1:1053', httpsPort: 8443, dotPort: 8854, filteringBlock: true, filteringEnabled: true, protectionEnabled: true, filtersPresent: true, enabledFilters: 2, tlsPortsCorrect: true, lastRepair: '', apiAvailable: true, apiFilteringEnabled: true, apiEnabledFilters: 2, apiRulesTotal: 210687, apiError: null, healthy: true, filteringVerified: true, domain: 'doubleclick.net', result: '0.0.0.0'});
      if (action === 'adguard/verify') return send(res, {filteringVerified: true, domain: 'doubleclick.net', result: '0.0.0.0'});
      if (action === 'maintenance/cleanup') return send(res, cluster.cleanupScan || (cluster.cleanupScan = {categories: [{id: 'logs', items: [{id: 'logs:aa11', category: 'logs', label: 'adguard.log.1', path: '/data/user/0/dev.phoneserver/files/logs/adguard.log.1', size: 524288, kind: 'file'}], reclaimable: 524288}, {id: 'temp', items: [{id: 'temp:bb22', category: 'temp', label: 'update.apk', path: '/data/user/0/dev.phoneserver/cache/update.apk', size: 98304, kind: 'file'}], reclaimable: 98304}], totalReclaimable: 622592, scannedAt: Date.now()}));
    }
    if (method === 'POST' && (action === 'adguard/tls/enable' || action === 'adguard/tls/disable')) {
      cluster.adguardTls = {...(cluster.adguardTls || {enabled: false, httpsPort: 8443, dotPort: 8854, listening: false, certs: true, dnsName: 'phone.ts.net', certDomains: ['phone.ts.net'], error: null}), enabled: action.endsWith('/enable'), listening: action.endsWith('/enable')};
      return send(res, {ok: true});
    }
    if (method === 'POST' && action === 'adguard/repair') {
      return send(res, {changed: false, changedKeys: [], healthy: true});
    }
    if (method === 'POST' && action === 'adguard/watchdog') {
      if ((req.headers['x-phoneserver-request'] || req.headers['x-phoneserver-request']) !== '1') fail(403, 'Missing X-PhoneServer-Request header');
      cluster.watchdog = {ok: true, available: true, problems: [], actions: b && b.force ? ['forced pass'] : [], health: {running: true, protectionEnabled: true, filteringEnabled: true, enabledFilters: 64, rulesTotal: 4871782, nonGlobalClients: 0, dnsPort: 1053, dnsListening: true, tlsWant: true, tlsListening: true}, lastRun: Date.now(), lastRepair: Date.now()};
      return send(res, cluster.watchdog);
    }
    if (method === 'POST' && action === 'maintenance/cleanup') {
      if ((req.headers['x-phoneserver-request'] || req.headers['x-phoneserver-request']) !== '1') fail(403, 'Missing X-PhoneServer-Request header');
      const ids = Array.isArray(b && b.apply) ? b.apply : [];
      if (!ids.length) fail(400, 'no items selected');
      const scan = cluster.cleanupScan || (cluster.cleanupScan = {categories: [{id: 'logs', items: [{id: 'logs:aa11', category: 'logs', label: 'adguard.log.1', path: '/x/adguard.log.1', size: 524288, kind: 'file'}], reclaimable: 524288}], totalReclaimable: 524288});
      const known = new Set(scan.categories.flatMap(c => c.items.map(i => i.id)));
      const deleted = ids.filter(id => known.has(id));
      const bytes = scan.categories.flatMap(c => c.items).filter(i => deleted.includes(i.id)).reduce((s, i) => s + (i.size || 0), 0);
      return send(res, {deleted, restarted: [], bytes, count: deleted.length});
    }
    if (method === 'GET' && action === 'metrics') {
      // Mirror Dashboard.prometheusMetrics(): Prometheus text, families in name order.
      const esc = v => String(v).replace(/\\/g, '\\\\').replace(/"/g, '\\"').replace(/\n/g, '\\n');
      const fam = (name, help, samples, type = 'gauge') => [`# HELP ${name} ${help}`, `# TYPE ${name} ${type}`, ...samples];
      const lines = [];
      const backupAt = extras.backup?.done ? (extras.backup.createdAt || 0) : 0;
      if (backupAt) lines.push(...fam('phoneserver_backup_last_run_age_seconds', 'Seconds since the last finished backup.', [`phoneserver_backup_last_run_age_seconds ${Math.max(0, Math.floor((Date.now() - backupAt) / 1000))}`]));
      lines.push(...fam('phoneserver_build_info', 'Phone Server build information.', [`phoneserver_build_info{version="${esc(F.status(p).version)}"} 1`]));
      const online = [cluster.self, ...cluster.members].filter(m => m.online !== false).length;
      lines.push(...fam('phoneserver_cluster_members_online', 'Cluster members online now, including this phone.', [`phoneserver_cluster_members_online ${online}`]));
      // RED families mirroring MetricsCore.histogramFamilies (route classes/counts are
      // illustrative in the mock; the real ones come from HttpMetrics, budget <= 144 series).
      const redBuckets = [[0.005, 1], [0.01, 1], [0.025, 2], [0.05, 2], [0.1, 3], [0.25, 3], [0.5, 3], [1, 3], [2.5, 3], [5, 3], [10, 3], ['+Inf', 3]];
      lines.push(...fam('phoneserver_http_request_duration_seconds', 'HTTP request duration in seconds by route class.',
        [...redBuckets.map(([le, v]) => `phoneserver_http_request_duration_seconds_bucket{le="${le}",route="api"} ${v}`),
         'phoneserver_http_request_duration_seconds_sum{route="api"} 0.123', 'phoneserver_http_request_duration_seconds_count{route="api"} 3'], 'histogram'));
      lines.push(...fam('phoneserver_http_requests_total', 'HTTP requests served by route class and status class.',
        ['phoneserver_http_requests_total{code="2xx",route="api"} 3'], 'counter'));
      lines.push(...fam('phoneserver_job_running', '1 while a background job is running.', [`phoneserver_job_running ${p.job?.running ? 1 : 0}`]));
      const svcs = F.services(p).map(d => `phoneserver_service_up{service="${esc(d.name)}"} ${d.state === 'running' ? 1 : d.state === 'starting' ? 0.5 : 0}`);
      if (svcs.length) lines.push(...fam('phoneserver_service_up', '1 when the service is running, 0.5 while it is starting, 0 otherwise.', svcs));
      return send(res, Buffer.from(lines.join('\n') + '\n'), 200, {'Content-Type': 'text/plain; version=0.0.4; charset=utf-8'});
    }
    if (method === 'POST' && action === 'settings') return saveSettings(p, b, req, res);
    if (method === 'POST' && action === 'modules/check-updates') {
      if (p.job.running) fail(409, 'another install is running');
      if (!p.updateChecking) {
        p.updateChecking = true;
        later(() => {
          p.updateChecking = false;
          const t = Math.floor(Date.now() / 1000);
          for (const a of p.apps) if (a.installed && a.update) {
            if (a.update.status === 'error') a.update = {status: 'outdated', installedVersion: a.update.installedVersion || '2026.10.4', availableVersion: '2026.11.2', error: null, checkedAt: t};
            else a.update.checkedAt = t;
          }
        }, delayMs);
      }
      return send(res, editionModules(p));
    }
    if (method === 'POST' && action === 'modules/update-all') {
      if (p.job.running) fail(409, 'another install is running');
      const requested = Array.isArray(b.ids) && b.ids.length ? new Set(b.ids) : null;
      const targets = p.apps.filter(a => a.installed && a.update?.status === 'outdated' && (!requested || requested.has(a.def.id)));
      if (!targets.length) fail(409, 'No apps have updates available');
      const lines = targets.flatMap((a, i) => [`── Updating (${i + 1}/${targets.length}): ${a.def.name}`, ...F.installLines(a.def.name)]);
      job(p, `Updating ${targets.length} app${targets.length === 1 ? '' : 's'}`, () => {
        const t = Math.floor(Date.now() / 1000);
        for (const a of targets) {
          a.updatedAt = Date.now();
          const ver = a.update?.availableVersion || a.update?.installedVersion || 'latest';
          a.update = {status: 'current', installedVersion: ver, availableVersion: ver, error: null, checkedAt: t};
          F.serviceNames(a.def).forEach(n => F.bump(p, n));
        }
      }, lines);
      return send(res, {ok: true, ids: targets.map(a => a.def.id)});
    }
    if (method === 'GET' && s[0] === 'databases' && s[1] === 'presets') {
      // Mirror Dashboard.kt + DbRegistryCore (wave 21): engine records are presets whether or
      // not their password is readable (readable spells the mock-default-password DSN in
      // memory, no-store; unreadable names `password-unreadable`), linked records ride under
      // `linked`, and every unregistered candidate is a named `skipped` entry.
      const reg = X.dbRegistry(p, extras);
      const recordJson = (r, password, dsn) => ({id: r.id, name: r.name, port: r.port, host: r.host, user: r.user,
        password, database: r.database, dsn, engine: r.engine, kind: r.kind, owner: r.owner, state: r.state,
        running: r.running, health: r.health, source: r.source, databases: r.databases,
        passwordAvailable: r.passwordAvailable, diagnostics: r.diagnostics, passwordFile: r.passwordFile,
        filePresent: r.filePresent, path: r.path});
      const presets = reg.records.filter(r => r.kind === 'server').map(r => {
        const pw = r.passwordAvailable ? 'mock-default-password' : '';
        const dsn = !pw ? '' : r.engine === 'mariadb' ? `mysql://${r.user}:${pw}@${r.host}:${r.port}/`
          : `postgresql://${r.user}:${pw}@${r.host}:${r.port}/${r.database || 'postgres'}`;
        return recordJson(r, pw, dsn);
      });
      const linked = reg.records.filter(r => r.kind === 'linked').map(r => recordJson(r, '', ''));
      return send(res, {presets, linked, skipped: reg.skipped}, 200, {'Cache-Control': 'no-store'});
    }
    if (s[0] === 'modules' && s.length === 3 && s[1] === 'immich' && s[2] === 'ml') {
      if (method !== 'GET' && method !== 'POST') return false;
      const ml = p.apps.find(a => a.def.id === 'immich-ml'), im = p.apps.find(a => a.def.id === 'immich');
      const mlInstalled = !!(ml && ml.installed), immichInstalled = !!(im && im.installed);
      if (method === 'POST') {
        const on = !!(b && b.enabled === true);
        if (on && !mlInstalled) fail(409, 'Install the Immich ML companion first (immich-ml)');
        p.immichMl = on;
        extras.mcp.audit.push({time: Date.now(), client: '127.0.0.1', via: 'dashboard', tool: 'immich.ml.set', args: JSON.stringify({enabled: on}), ok: true});
      }
      const on = p.immichMl === true;
      const effective = on && mlInstalled && immichInstalled;
      const reason = !on ? '' : !immichInstalled ? 'immich-missing' : !mlInstalled ? 'ml-missing' : '';
      const env = effective ? {'IMMICH_MACHINE_LEARNING_ENABLED': 'true', 'IMMICH_MACHINE_LEARNING_URL': 'http://127.0.0.1:3003'} : {'IMMICH_MACHINE_LEARNING_ENABLED': 'false'};
      return send(res, {enabled: on, effective, mlInstalled, immichInstalled, blocked: on && !effective, reason, port: 3003, env});
    }
    if (s[0] === 'photorec') {
      if (method === 'GET' && s.length === 1) {
        const app = p.apps.find(a => a.def.id === 'photorec');
        return send(res, {installed: !!(app && app.installed), package: 'testdisk', families: ['jpg','png','mp4','pdf','zip','doc','audio','other'], defaultMode: 'image', privileged: false, blockSupported: false, execution: 'dry-run', running: false});
      }
      if (method === 'POST' && s.length === 2 && s[1] === 'scan') {
        const app = p.apps.find(a => a.def.id === 'photorec');
        if (!(app && app.installed)) fail(409, 'Install PhotoRec first (Modules -> PhotoRec)');
        if (p.job && p.job.running) fail(409, 'Wait for the current job to finish');
        if (!b || typeof b !== 'object') fail(400, 'Expected a JSON object');
        if (b.mode === 'block') fail(403, 'Raw block mode needs privileged access and is not enabled in this slice; use an image file');
        if (!b.confirmed) fail(400, 'confirmation-required');
        const src = String(b.source || '').trim(), out = String(b.outputDir || '').trim();
        if (!src) fail(400, 'missing-source');
        if (!out) fail(400, 'missing-output');
        if (src.replace(/\/+$/, '') === out.replace(/\/+$/, '')) fail(400, 'same-path');
        const need = Math.ceil((Number(b.sourceBytes) || 0) * 1.2);
        if ((Number(b.freeBytes) || 0) < need) fail(400, 'insufficient-space');
        const allowed = ['jpg','png','mp4','pdf','zip','doc','audio','other'];
        const fam = (Array.isArray(b.fileFamilies) ? b.fileFamilies : allowed).map(x => String(x).toLowerCase());
        if (!fam.length || fam.some(x => !allowed.includes(x))) fail(400, 'invalid-families');
        return send(res, {ok: true, dryRun: true, readOnly: true, requiredFreeBytes: need, command: ['/d', out, '/cmd', src, 'fileopt,' + fam.join(',')]});
      }
      return false;
    }
    if (s[0] === 'rag') {
      const audit = (tool, args) => extras.mcp.audit.push({time: Date.now(), client: '127.0.0.1', via: 'dashboard', tool, args: JSON.stringify(args), ok: true});
      if (method === 'GET' && s.length === 2 && s[1] === 'status') {
        return send(res, {ready: true, fts: 'fts5', docs: rag.docs.length, chunks: rag.chunks.length, embedding: {configured: false, available: false}});
      }
      if (method === 'GET' && s.length === 2 && s[1] === 'sources') {
        return send(res, {sources: rag.docs.map(d => ({docId: d.docId, title: d.title, path: d.path, indexedAt: d.indexedAt, chunks: rag.chunks.filter(c => c.docId === d.docId).length}))});
      }
      if (method === 'POST' && s.length === 2 && s[1] === 'ingest') {
        if (!b || typeof b !== 'object' || Array.isArray(b)) fail(400, 'Expected a JSON object');
        if (b.confirm !== true) fail(400, 'confirm-required');
        const text = typeof b.text === 'string' ? b.text : '';
        if (!text.trim()) fail(400, 'empty-document');
        if (text.length > 2000000) fail(413, 'Document is too large (2 MB cap)');
        const title = String(b.title || 'Untitled').trim().slice(0, 200) || 'Untitled';
        const safeText = ragRedact(text.replace(/\r\n/g, '\n').replace(/\r/g, '\n'));
        const chunks = ragChunk(title, safeText);
        if (!chunks.length) fail(400, 'empty-document');
        const docId = chunks[0].docId;
        rag.docs = rag.docs.filter(d => d.docId !== docId);
        rag.chunks = rag.chunks.filter(c => c.docId !== docId);
        rag.docs.push({docId, title, path: String(b.path || '').trim().slice(0, 1024), indexedAt: Date.now()});
        rag.chunks.push(...chunks);
        audit('rag.ingest', {docId, chunks: chunks.length});
        return send(res, {ok: true, docId, title, chunks: chunks.length});
      }
      if (method === 'POST' && s.length === 2 && s[1] === 'query') {
        if (!b || typeof b !== 'object' || Array.isArray(b)) fail(400, 'Expected a JSON object');
        const q = ragNormalize(b.query);
        if (!q) fail(400, 'query-required');
        const k = Math.min(20, Math.max(1, Number.isInteger(b.topK) ? b.topK : 5));
        const terms = ragTerms(q);
        const hits = [];
        for (const c of rag.chunks) {
          const hay = (c.title + ' ' + c.heading + ' ' + c.text).toLowerCase();
          const matched = terms.filter(t => hay.includes(t));
          if (!matched.length) continue;
          const doc = rag.docs.find(d => d.docId === c.docId) || {title: c.title, path: ''};
          hits.push({chunkId: c.id, docId: c.docId, title: doc.title, path: doc.path, heading: c.heading, snippet: c.text.slice(0, 280), score: Number((matched.length / terms.length).toFixed(4))});
        }
        hits.sort((x, y) => y.score - x.score || x.chunkId.localeCompare(y.chunkId));
        const results = hits.slice(0, k);
        audit('rag.query', {topK: k, hits: results.length});
        return send(res, {query: q, answerMode: 'extractive', insufficientEvidence: results.length === 0, results});
      }
      if (method === 'POST' && s.length === 2 && s[1] === 'delete') {
        if (!b || typeof b !== 'object' || Array.isArray(b)) fail(400, 'Expected a JSON object');
        if (b.confirm !== true) fail(400, 'confirm-required');
        const id = String(b.docId || '');
        if (!rag.docs.some(d => d.docId === id)) fail(404, 'No such document');
        rag.docs = rag.docs.filter(d => d.docId !== id);
        rag.chunks = rag.chunks.filter(c => c.docId !== id);
        audit('rag.delete', {docId: id});
        return send(res, {ok: true, docId: id});
      }
      if (method === 'POST' && s.length === 2 && s[1] === 'clear') {
        if (!b || typeof b !== 'object' || Array.isArray(b)) fail(400, 'Expected a JSON object');
        if (b.confirm !== true) fail(400, 'confirm-required');
        const cleared = rag.docs.length;
        rag.docs = []; rag.chunks = [];
        audit('rag.clear', {clearedDocs: cleared});
        return send(res, {ok: true, clearedDocs: cleared});
      }
      return false;
    }
    if (method === 'GET' && s[0] === 'modules' && s.length === 3 && s[2] === 'connection') {
      const a = need(p.apps.find(a => a.def.id === s[1] && a.installed && a.def.connection), 'No module connection details');
      return send(res, {port: a.def.port, username: a.def.connection.username || '', password: 'mock-default-password',
        label: a.def.connection.label || 'Default password'}, 200, {'Cache-Control': 'no-store'});
    }
    if (method === 'POST' && s[0] === 'modules' && s.length === 3 && s[2] === 'db-test') {
      // Mirror Dashboard.dbTest + DbTestCore: loopback only, passwords never accepted, a real
      // client login (CLIENT_PING) only for the module's stored superuser, TCP-only otherwise.
      const a = need(p.apps.find(x => x.def.id === s[1] && x.installed), "That module isn't installed");
      if (!['mariadb', 'postgres'].includes(a.def.id)) fail(404, `No database connection to test for ${a.def.name}`);
      if ('password' in b) fail(400, 'Passwords are never accepted here. Test with the values saved on this phone, or check the TCP endpoint only.');
      const host = String(b.host ?? '').trim().toLowerCase().replace(/^\[|\]$/g, '') || '127.0.0.1';
      if (!['127.0.0.1', 'localhost', '::1'].includes(host)) fail(400, 'host must be 127.0.0.1, localhost or ::1 on this phone');
      const defUser = a.def.id === 'mariadb' ? 'root' : 'postgres';
      const user = String(b.username ?? b.user ?? '').trim() || defUser;
      if (!/^[A-Za-z0-9_][A-Za-z0-9_@.\-]{0,63}$/.test(user)) fail(400, 'invalid username');
      const port = b.port === undefined ? a.def.port : b.port;
      if (!Number.isInteger(port) || port < 1 || port > 65535) fail(400, 'port must be between 1 and 65535');
      const database = String(b.database ?? '').trim() || (a.def.id === 'postgres' ? 'postgres' : '');
      if (database && !/^[A-Za-z0-9_][A-Za-z0-9_.\-]{0,127}$/.test(database)) fail(400, 'invalid database name');
      const client = user === defUser;
      const reachable = port === a.def.port;
      const kind = client ? 'CLIENT_PING' : 'TCP';
      const latencyMs = reachable ? 9 : 3000;
      const detailCode = reachable ? (client ? 'ok' : 'tcp_ok') : 'unreachable';
      const engineName = a.def.id === 'mariadb' ? 'MariaDB' : 'PostgreSQL';
      const detail = !reachable ? `Could not connect to ${host}:${port} within 3000 ms.`
        : client ? `Connected to ${engineName} at ${host}:${port} as ${user}; SELECT 1 succeeded.`
        : `TCP connection to ${host}:${port} succeeded. Login not checked: passwords are never accepted here, and no stored credential for this user is available on this phone.`;
      extras.mcp.audit.push({time: Date.now(), client: '127.0.0.1', via: 'dashboard', tool: 'db.test', args: JSON.stringify({module: a.def.id, engine: a.def.id, kind, ok: reachable, port, detail: detailCode}), ok: reachable, ...(reachable ? {} : {error: detailCode})});
      return send(res, {ok: reachable, kind, engine: a.def.id, host, port, user, database, latencyMs, detailCode, detail}, 200, {'Cache-Control': 'no-store'});
    }
    if (method === 'POST' && s[0] === 'modules' && s.length === 3) return send(res, moduleAction(p, s[1], s[2], b));
    if (s[0] === 'services' && s.length === 3 && s[1] === 'solver' && s[2] === 'logs' && method === 'GET') {
      return send(res, {name: 'solver', lines: p.solverEnabled ? ['04:12:01 Listening on 127.0.0.1:8191', '04:12:09 GET example.org (up to 60s)', '04:12:09   page: challenge', '04:12:13   page: clear', '04:12:13   page ready, 2 cookies (cf_clearance included)', '04:12:13 example.org: answered in 4120 ms'] : []});
    }
    if (s[0] === 'services' && s.length === 3) {
      if (method === 'GET' && s[2] === 'logs') return send(res, need(F.logs(p, s[1]), 'Service is not running'));
      if (method === 'POST' && ['restart', 'stop', 'start'].includes(s[2])) {
        // Mirrors Dashboard.protectedServiceAction: a designated service needs the
        // X-Service-Password header; every protected attempt is audited, allowed or not.
        const protection = p.servicesProtection;
        if (protection?.services.includes(s[1])) {
          const auditService = (okAudit, error) => extras.mcp.audit.push({time: Date.now(), client: '127.0.0.1', via: 'dashboard', tool: `service.${s[2]}`, args: JSON.stringify({service: s[1], action: s[2], protected: true}), ok: okAudit, ...(error ? {error} : {})});
          const given = req.headers['x-service-password'];
          if (!given) { const msg = `Service ${s[1]} is protected; send its password in the X-Service-Password header`; auditService(false, msg); fail(401, msg); }
          if (!protection.passwordHash || crypto.createHash('sha256').update(given).digest('hex') !== protection.passwordHash) { const msg = `Incorrect service password for ${s[1]}`; auditService(false, msg); fail(403, msg); }
          auditService(true);
        }
      }
      if (method === 'POST' && s[2] === 'restart') { need(F.daemon(p, s[1]), 'Service is not running'); F.bump(p, s[1], true); return send(res, ok); }
      if (method === 'POST' && s[2] === 'stop') { need(F.daemon(p, s[1]), 'Service is not running'); p.svc[s[1]] = {...(p.svc[s[1]] || {}), state: 'stopped'}; return send(res, ok); }
      if (method === 'POST' && s[2] === 'start') { need(F.daemon(p, s[1]), 'Service is not running'); p.svc[s[1]] = {...(p.svc[s[1]] || {}), state: 'running'}; return send(res, ok); }
    }
    // CP-R3 control exposure: the new confirmed controls have mock parity with the phone.
    if (action === 'server/restart' && method === 'POST') {
      extras.mcp.audit.push({time: Date.now(), client: '127.0.0.1', via: 'dashboard', tool: 'server.restart', args: '{}', ok: true});
      return send(res, ok);
    }
    if (action === 'printers' && method === 'GET') return send(res, {
      saved: [{id: 'pt-demo', name: 'Front desk', kind: 'network', address: '192.168.1.50', port: 9100, status: 'saved', saved: true}],
      usb: [{name: '/dev/bus/usb/001/002', address: '/dev/bus/usb/001/002', kind: 'usb', product: 'USB Printer', manufacturer: 'Demo', vendorId: 1, productId: 2, hasPermission: false}],
      bluetooth: {available: true, devices: [{name: 'BT Printer', address: 'AA:BB:CC:DD:EE:FF', kind: 'bluetooth', status: 'bonded'}]},
      ports: [9100, 631, 515], maxPayload: 65536, usbPrinting: false,
    });
    if (action === 'printers/discover' && method === 'POST') return send(res, {ok: true, hosts: 2,
      found: [{id: 'net-192.168.1.50-9100', name: '192.168.1.50:9100', kind: 'network', address: '192.168.1.50', port: 9100, status: 'found', saved: false}],
      saved: [{id: 'pt-demo', name: 'Front desk', kind: 'network', address: '192.168.1.50', port: 9100, status: 'found', saved: true}]});
    if (action === 'printers/add' && method === 'POST') {
      if (!/^(10\.|192\.168\.|172\.(1[6-9]|2[0-9]|3[01])\.|127\.)/.test(String(b.address || ''))) return send(res, {ok: false, error: 'Printers are local: use a private LAN address'}, 400);
      return send(res, {ok: true, printer: {id: 'pt-new', name: b.name || b.address, kind: b.kind || 'network', address: b.address, port: b.port || 9100, status: 'saved', saved: true}});
    }
    if (action === 'printers/remove' && method === 'POST') return send(res, {ok: true, saved: []});
    if (action === 'printers/test' && method === 'POST') return send(res, {ok: b.id === 'pt-demo', status: b.id === 'pt-demo' ? 'reachable' : 'error', error: b.id === 'pt-demo' ? null : 'Unknown printer'});
    if (action === 'printers/print' && method === 'POST') {
      if (!String(b.text || '').trim()) return send(res, {ok: false, error: 'Nothing to print', bytes: 0, truncated: false});
      return send(res, {ok: true, bytes: Math.min(String(b.text).length + 8, 65536), truncated: false, error: null});
    }
    if (action === 'printers/usb' && method === 'POST') return send(res, {ok: true, pending: true, granted: false, message: 'Android is asking; the device shows the answer on the next read'});
    if (action === 'ha/analyze' && method === 'GET') return send(res, {ok: true, verdict: 'healthy', findings: [], checkedAt: Date.now()});
    if (action === 'ha/recommend' && method === 'GET') return send(res, {ok: true, focus: url.searchParams.get('focus') || 'all', recommendations: [], checkedAt: Date.now()});
    if (action === 'ha/replication' && method === 'GET') return send(res, {apps: (p.haApps || []).map(id => ({id, state: 'synced', lagSec: 0, lastSnapshot: Date.now() - 60_000}))});
    if (action === 'phone/telephony/placement' && method === 'POST') {
      p.callPlacement = b.enabled === true || b.enabled === 'true';
      extras.mcp.audit.push({time: Date.now(), client: '127.0.0.1', via: 'dashboard', tool: 'telephony.placement', args: JSON.stringify({enabled: p.callPlacement}), ok: true});
      return send(res, {ok: true, enabled: p.callPlacement});
    }
    if (action === 'phone/telephony/audit' && method === 'GET') return send(res, {entries: [
      {kind: 'call.request', result: 'requested', number: '+213 ••• •• 56', at: Date.now() - 60000},
      {kind: 'sms.request', result: 'requested', address: '+213 ••• •• 56', at: Date.now() - 30000},
    ]});
    if (action === 'update/install/shizuku' && method === 'POST') {
      extras.mcp.audit.push({time: Date.now(), client: '127.0.0.1', via: 'dashboard', tool: 'update.install.shizuku', args: '{}', ok: true});
      return send(res, ok);
    }
    // File Transfer hub (REQ-20261230-011): mock parity for /api/filetransfer/*. State lives on the
    // phone fixture (`p.filetransfer`), users are PBKDF2 verifier metadata only — never passwords.
    if (s[0] === 'filetransfer') {
      const ft = p.filetransfer || (p.filetransfer = {
        enabled: false, ftpEnabled: false, ftpPlainEnabled: false, webdavEnabled: false,
        ftpPort: 2121, webdavPort: 8444, bindHost: '127.0.0.1', readOnly: true, roots: ['home', 'www'],
        users: [], sshEnabled: true, sshPort: 8022, tailscaleEnabled: false, tailscaleHostname: null,
      });
      const userJson = u => ({name: u.name, readOnly: u.readOnly, createdAt: u.createdAt});
      if (method === 'GET' && s.length === 2 && s[1] === 'status') {
        return send(res, {
          enabled: ft.enabled, ftpEnabled: ft.ftpEnabled, ftpPlainEnabled: ft.ftpPlainEnabled,
          webdavEnabled: ft.webdavEnabled, ftpPort: ft.ftpPort, webdavPort: ft.webdavPort,
          bindHost: ft.bindHost, readOnly: ft.readOnly, roots: ft.roots, running: false,
          userCount: ft.users.length, users: ft.users.map(userJson),
          sftp: {enabled: ft.sshEnabled, port: ft.sshPort},
          tlsFingerprint: null,
          endpoints: [],
          security: {anonymousLoginAllowed: false, plaintextFtpRequiresAcknowledgement: ft.ftpPlainEnabled},
        });
      }
      if (method === 'POST' && s.length === 2 && s[1] === 'settings') {
        ft.enabled = b.enabled === true; ft.ftpEnabled = b.ftpEnabled === true;
        ft.ftpPlainEnabled = b.ftpPlainEnabled === true; ft.webdavEnabled = b.webdavEnabled === true;
        if (Number.isInteger(b.ftpPort)) ft.ftpPort = b.ftpPort;
        if (Number.isInteger(b.webdavPort)) ft.webdavPort = b.webdavPort;
        if (typeof b.bindHost === 'string') ft.bindHost = b.bindHost;
        if (typeof b.readOnly === 'boolean') ft.readOnly = b.readOnly;
        if (Array.isArray(b.roots)) ft.roots = b.roots;
        extras.mcp.audit.push({time: Date.now(), client: '127.0.0.1', via: 'dashboard', tool: 'filetransfer.settings', args: JSON.stringify({enabled: ft.enabled}), ok: true});
        return send(res, {ok: true, saved: true});
      }
      if (method === 'POST' && s.length === 2 && s[1] === 'users') {
        const name = String(b.name || '').trim();
        if (!/^[A-Za-z0-9][A-Za-z0-9._-]{0,31}$/.test(name)) fail(400, 'invalid username');
        if (name.toLowerCase() === 'anonymous' || name.toLowerCase() === 'ftp') fail(400, 'reserved username');
        if (ft.users.some(u => u.name.toLowerCase() === name.toLowerCase())) fail(409, 'user exists');
        const provided = typeof b.password === 'string' && b.password.length > 0;
        const password = provided ? b.password : (Math.random().toString(36).slice(-24));
        if (password.length < 12) fail(400, 'password must be at least 12 characters');
        const readOnly = typeof b.readOnly === 'boolean' ? b.readOnly : false;
        const user = {name, salt: 'mock-salt', hash: 'mock-hash', iterations: 120000, readOnly, createdAt: Math.floor(Date.now() / 1000)};
        ft.users.push(user);
        extras.mcp.audit.push({time: Date.now(), client: '127.0.0.1', via: 'dashboard', tool: 'filetransfer.user.create', args: JSON.stringify({name}), ok: true});
        const resp = {ok: true, user: {name, readOnly, createdAt: user.createdAt}};
        const headers = {};
        if (!provided) { resp.password = password; headers['Cache-Control'] = 'no-store'; }
        return send(res, resp, 200, headers);
      }
      if (method === 'POST' && s.length === 4 && s[1] === 'users' && s[3] === 'rotate') {
        const name = s[2];
        const idx = ft.users.findIndex(u => u.name.toLowerCase() === name.toLowerCase());
        if (idx < 0) fail(404, 'no such user');
        const provided = typeof b.password === 'string' && b.password.length > 0;
        const password = provided ? b.password : (Math.random().toString(36).slice(-24));
        if (password.length < 12) fail(400, 'password must be at least 12 characters');
        const readOnly = typeof b.readOnly === 'boolean' ? b.readOnly : ft.users[idx].readOnly;
        ft.users[idx] = {...ft.users[idx], readOnly, hash: 'mock-hash'};
        extras.mcp.audit.push({time: Date.now(), client: '127.0.0.1', via: 'dashboard', tool: 'filetransfer.user.rotate', args: JSON.stringify({name}), ok: true});
        const resp = {ok: true, user: {name, readOnly}};
        const headers = {};
        if (!provided) { resp.password = password; headers['Cache-Control'] = 'no-store'; }
        return send(res, resp, 200, headers);
      }
      if (method === 'DELETE' && s.length === 3 && s[1] === 'users') {
        const name = s[2];
        const before = ft.users.length;
        ft.users = ft.users.filter(u => u.name.toLowerCase() !== name.toLowerCase());
        if (ft.users.length === before) fail(404, 'no such user');
        extras.mcp.audit.push({time: Date.now(), client: '127.0.0.1', via: 'dashboard', tool: 'filetransfer.user.delete', args: JSON.stringify({name}), ok: true});
        return send(res, {ok: true});
      }
      if (method === 'GET' && s.length === 2 && s[1] === 'audit') {
        return send(res, {events: []});
      }
      fail(404, 'no such file transfer endpoint');
    }
    // Nginx path-proxy mock parity (REQ-20261230-021): /api/nginx-proxy/{status,settings,routes}.
    // State lives on the phone fixture (`p.nginxProxy`); routes are plain route objects, no secrets.
    if (s[0] === 'nginx-proxy') {
      const np = p.nginxProxy || (p.nginxProxy = {
        enabled: false, port: 8089, bindHost: '127.0.0.1', maxBodyMb: 1024,
        blockPageEnabled: false, blockPagePort: 8088, blockPageBind: '127.0.0.1',
        routes: [],
      });
      if (method === 'GET' && s.length === 2 && s[1] === 'status') {
        return send(res, {
          enabled: np.enabled, port: np.port, bindHost: np.bindHost, maxBodyMb: np.maxBodyMb,
          blockPageEnabled: !!np.blockPageEnabled, blockPagePort: np.blockPagePort || 8088, blockPageBind: np.blockPageBind || '127.0.0.1',
          running: false, routeCount: np.routes.length,
          routes: np.routes.map(r => ({
            id: r.id, prefix: r.prefix, upstreamHost: r.upstreamHost, upstreamPort: r.upstreamPort,
            stripPrefix: !!r.stripPrefix, websocket: !!r.websocket, readTimeoutSec: r.readTimeoutSec,
            enabled: r.enabled, note: r.note,
          })),
          health: '/_nginx-health',
          config: [],
        });
      }
      if (method === 'POST' && s.length === 2 && s[1] === 'settings') {
        if (b.enabled !== undefined) np.enabled = b.enabled === true;
        if (Number.isInteger(b.port) && b.port >= 1024 && b.port <= 65535) np.port = b.port;
        if (typeof b.bindHost === 'string') np.bindHost = b.bindHost;
        if (Number.isInteger(b.maxBodyMb)) np.maxBodyMb = b.maxBodyMb;
        if (b.blockPageEnabled !== undefined) np.blockPageEnabled = b.blockPageEnabled === true;
        if (Number.isInteger(b.blockPagePort) && b.blockPagePort >= 1024 && b.blockPagePort <= 65535) np.blockPagePort = b.blockPagePort;
        if (typeof b.blockPageBind === 'string') np.blockPageBind = b.blockPageBind;
        extras.mcp.audit.push({time: Date.now(), client: '127.0.0.1', via: 'dashboard', tool: 'nginx-proxy.settings', args: JSON.stringify({enabled: np.enabled, port: np.port, blockPageEnabled: np.blockPageEnabled}), ok: true});
        return send(res, {saved: true});
      }
      if (method === 'POST' && s.length === 2 && s[1] === 'routes') {
        const incoming = Array.isArray(b.routes) ? b.routes : [];
        np.routes = incoming.filter(r => r && r.prefix && r.upstreamPort).map((r, i) => ({
          id: String(r.id || 'r' + i),
          prefix: String(r.prefix).replace(/\/+$/, '').replace(/^([^/])/, '/$1'),
          upstreamHost: String(r.upstreamHost || '127.0.0.1'),
          upstreamPort: Number(r.upstreamPort),
          stripPrefix: !!r.stripPrefix, websocket: !!r.websocket,
          readTimeoutSec: Number.isInteger(r.readTimeoutSec) ? r.readTimeoutSec : 60,
          enabled: r.enabled !== false, note: String(r.note || ''),
        }));
        extras.mcp.audit.push({time: Date.now(), client: '127.0.0.1', via: 'dashboard', tool: 'nginx-proxy.routes', args: JSON.stringify({routeCount: np.routes.length}), ok: true});
        return send(res, {ok: true, routes: np.routes});
      }
      if (method === 'DELETE' && s.length === 3 && s[1] === 'routes') {
        const id = s[2];
        const before = np.routes.length;
        np.routes = np.routes.filter(r => r.id !== id);
        if (np.routes.length === before) fail(404, 'no such route');
        extras.mcp.audit.push({time: Date.now(), client: '127.0.0.1', via: 'dashboard', tool: 'nginx-proxy.route.delete', args: JSON.stringify({id}), ok: true});
        return send(res, {ok: true});
      }
      fail(404, 'no such nginx proxy endpoint');
    }
    // Console pages: databases, documents, domains, logs, DDNS, firewall, MCP, deployment settings and hooks, MacroPads, desktop.
    if (['db', 'docs', 'domains', 'ddns', 'firewall', 'mcp', 'macropads', 'desktop', 'mail', 'repeater', 'power', 'phone', 'shizuku', 'backup', 'ha', 'vault', 'emergency'].includes(s[0]) || (s[0] === 'deploys' && s.length >= 3 && ['settings', 'token', 'upload', 'pipeline', 'runs'].includes(s[2]))) {
      const handled = await X.route(extras, p, s, method, b, raw, url, res, send, {later, stepMs: jobStepMs, headers: req.headers});
      if (handled !== false) return;
    }
    if (s[0] === 'deploys') {
      if (method === 'POST' && s.length === 1) {
        const upload = b.source === 'upload';
        if (!b.name?.trim() || (!upload && !b.repo) || !(b.port >= 1024 && b.port <= 65535)) fail(400, upload ? 'Enter a name and port' : 'Enter a name, repository URL and port');
        if (p.deploys.some(x => x.port === b.port || x.balanced?.port === b.port)) fail(400, `port ${b.port} is already used`);
        if (p.job.running) fail(409, 'Another job is running');
        const d = {...b, id: b.name.toLowerCase().replace(/[^\w-]/g, '-'), repo: upload ? '' : b.repo, source: b.source || 'git', branch: b.branch || 'main', env: b.env || {}, commit: null, detected: b.runtime === 'auto' ? 'node' : b.runtime, error: null,
          token: 'hd_' + F.hex(40), webhookSecret: upload ? '' : 'whsec_' + F.hex(40), balanced: b.balanced || null, pipeline: b.pipeline || []};
        if (p.deploys.some(x => x.id === d.id)) fail(400, `a deployment called ${d.id} already exists`); p.deploys.push(d);
        const created = {...F.deployJson(p, d), token: d.token, webhookSecret: d.webhookSecret};
        if (!upload) job(p, `Deploying ${d.name}`, () => { d.commit = F.hex(40); });
        return send(res, created);
      }
      if (method === 'POST' && s[2] === 'move') {
        const from = phoneById(b.from), d = need(from.deploys.find(x => x.id === s[1]));
        return send(res, job(p, `Moving ${d.name}`, () => { p.deploys.push(structuredClone(d)); if (b.removeSource) from.deploys = from.deploys.filter(x => x !== d); }));
      }
      if (method === 'POST' && s[2] === 'redeploy') { const d = need(p.deploys.find(x => x.id === s[1])); return send(res, job(p, `Deploying ${d.name}`, () => { d.commit = F.hex(40); d.error = null; F.bump(p, 'deploy-' + d.id); })); }
      if (method === 'POST' && s.length === 3 && ['stop', 'start', 'restart'].includes(s[2])) {
        const d = need(p.deploys.find(x => x.id === s[1])), name = 'deploy-' + d.id;
        if (s[2] === 'stop') {
          if (!F.daemon(p, name)) fail(409, `${d.name} is not running`);
          p.svc[name] = {...(p.svc[name] || {}), state: 'stopped', startingUntil: 0}; return send(res, ok);
        }
        if (!d.commit) fail(409, `${d.name} hasn't been deployed yet`);
        if (s[2] === 'start' && p.svc[name]?.state !== 'stopped') return send(res, ok);
        p.svc[name] = {...(p.svc[name] || {state: 'running', restarts: 0}), state: 'running'};
        F.bump(p, name, s[2] === 'restart'); return send(res, ok);
      }
      if (method === 'DELETE' && s.length === 2) { need(p.deploys.find(x => x.id === s[1])); p.deploys = p.deploys.filter(x => x.id !== s[1]); return send(res, ok); }
    }
    if (s[0] === 'ssh' && s.length === 2 && ['keys', 'sessions', 'history'].includes(s[1])) {
      const key = s[1];
      if (method === 'GET') return send(res, p.ssh[key]);
      if (method === 'DELETE') { p.ssh[key] = key === 'keys' ? p.ssh.keys.filter(k => k.fingerprint !== url.searchParams.get('fingerprint')) : key === 'history' ? {phone: [], alpine: []} : []; return send(res, ok); }
      if (method === 'POST' && key === 'keys') {
        if (!/^ssh-(ed25519|rsa)\s+\S+/.test(b.key || '')) fail(400, 'Paste an SSH public key');
        const entry = {type: b.key.split(' ')[0], name: b.name || '', fingerprint: 'SHA256:' + crypto.createHash('sha256').update(b.key).digest('base64')}; p.ssh.keys.push(entry); return send(res, {fingerprint: entry.fingerprint, name: entry.name}, 201);
      }
    }
    if (s[0] === 'tailscale' && method === 'POST') {
      if (s.length === 1) { const {authKey, clearAuthKey, ...safe} = b; Object.assign(p.tailscale, safe); if (authKey) p.tailscale.hasAuthKey = true; if (clearAuthKey) p.tailscale.hasAuthKey = false; }
      else if (s[1] === 'login') p.tailscale.loggedOut = false;
      else if (s[1] === 'logout') p.tailscale.loggedOut = true;
      else if (s[1] === 'doh-test') return send(res, {ok: true, bytes: 73, rcode: 0, path: '/dns-query'});
      else return unknown(req, res); return send(res, ok);
    }
    if (s[0] === 'wol') {
      if (!p.wolEnabled) fail(409, 'Enable Wake on LAN first');
      if (method === 'GET' && s.length === 1) return send(res, F.wolJson(p));
      if (method === 'POST' && s[1] === 'devices') {
        if (!b.name?.trim() || !/^([\da-f]{2}[:-]){5}[\da-f]{2}$/i.test(b.mac || '')) fail(400, 'Enter a name and a valid MAC address');
        const d = {...b, id: b.id || F.hex(12)}; p.wol = p.wol.filter(x => x.id !== d.id).concat(d); return send(res, d);
      }
      if (method === 'DELETE' && s[1] === 'devices' && s.length === 3) { p.wol = p.wol.filter(x => x.id !== s[2]); return send(res, ok); }
      if (method === 'POST' && s[1] === 'wake') { if (b.id) need(p.wol.find(x => x.id === b.id)); return send(res, {sent: ['192.168.1.255']}); }
    }
    if (s[0] === 'update' && s[1] === 'prefs' && method === 'POST') {
      if (b.reset) { p.updatePrefs = undefined; return send(res, F.updatePrefsJson(p)); }
      const d = F.updatePrefsJson(p);
      Object.assign(d, b || {});
      delete d.intervals;
      delete d.recommended;
      p.updatePrefs = d;
      return send(res, F.updatePrefsJson(p));
    }
    if (s[0] === 'update' && s[1] === 'apply' && method === 'POST') {
      if (p.update.state !== 'ready') fail(409, 'No downloaded update yet; download one first');
      p.update.state = 'installing';
      later(() => { p.version = p.update.latest.version; p.update.state = 'idle'; });
      return send(res, ok);
    }
    if (s[0] === 'update' && method === 'POST' && ['install', 'upload'].includes(s[1])) {
      if (['downloading', 'installing'].includes(p.update.state)) fail(409, 'An update is already running');
      const wanted = url.searchParams.get('version');
      const target = wanted ? (p.update.releases || []).find(r => r.version === wanted) : p.update.latest;
      if (!target) fail(404, `Version ${wanted} is not in the release list`);
      const downloadOnly = url.searchParams.get('download') === '1';
      p.update.state = 'downloading'; p.update.done = 0; p.update.total = target.size;
      later(() => { p.update.done = p.update.total; p.update.state = downloadOnly ? 'ready' : 'installing'; later(() => { if (!downloadOnly) { p.version = target.version; p.update.state = 'idle'; } }); }); return send(res, ok);
    }
    if (s[0] === 'files' && filesRoute(p, s.slice(1), method, b, raw, req, res, url) !== false) return;
    if (s[0] === 'camera' && await cameraRoute(p, s.slice(1), method, b, req, res, url) !== false) return;
    if (s[0] === 'ai' && aiRoute(p, s.slice(1), method, b, req, res) !== false) return;
    if (s[0] === 'notify' && notifyRoute(p, s.slice(1), method, b, res) !== false) return;
    if (s[0] === 'notifications') {
      const n = p.notifications, action = s.slice(1).join('/');
      const policies = () => ({packages: n.policies || {}, modes: ['allow', 'mute'], access: true});
      if (method === 'GET' && !action) return send(res, {
        entries: n.history.map((x, i) => ({key: x.id || `n${i}`, packageName: i ? 'com.android.chrome' : 'com.whatsapp', title: x.title, text: x.body, time: x.at, category: 'msg'})),
        total: n.history.length, filtered: n.history.length, access: true});
      if (method === 'GET' && action === 'summary') return send(res, {access: true, packages: Object.entries(n.policies || {}).map(([packageName, mode]) => ({packageName, count: mode === 'mute' ? 2 : 1, lastTime: Date.now(), lastTitle: packageName, lastText: mode}))});
      if (method === 'GET' && action === 'policies') return send(res, policies());
      if (method === 'POST' && action === 'policies') {
        if (!/^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+$/.test(String(b.package || ''))) fail(400, 'package must be an Android package name');
        n.policies = {...(n.policies || {}), [b.package]: b.mode === 'mute' ? 'mute' : 'allow'};
        return send(res, policies());
      }
    }
    if (s[0] === 'alerts') {
      // Mirrors Alerts.api: inbox list/ack/clear, source secrets (shown once), test alert.
      const inbox = p.alertInbox ||= [];
      const sources = p.alertSources ||= {};
      if (method === 'GET' && s[1] === 'inbox') return send(res, {alerts: inbox});
      if (method === 'POST' && s[1] === 'inbox' && s[2] === 'ack') {
        const hit = inbox.find(a => a.id === b.id);
        if (!hit) fail(404, 'unknown alert id');
        hit.read = true;
        return send(res, {ok: true});
      }
      if (method === 'POST' && s[1] === 'inbox' && s[2] === 'clear') {
        p.alertInbox = inbox.filter(a => !a.read);
        return send(res, {ok: true});
      }
      if (method === 'GET' && s[1] === 'sources')
        return send(res, {sources: ['aures', 'ci', 'modem', 'monitor', 'phone', 'sanad', 'wasl'].map(source => ({source, configured: source in sources}))});
      if (method === 'POST' && s[1] === 'sources') {
        if (!['monitor', 'phone', 'sanad', 'aures', 'wasl', 'modem', 'ci'].includes(b.source)) fail(400, 'unknown source');
        sources[b.source] = 'mock-secret-for-' + b.source;
        extras.mcp.audit.push({time: Date.now(), client: '127.0.0.1', via: 'alerts', tool: 'alert.ingest:' + b.source, args: JSON.stringify({provisioned: true}), ok: true});
        return send(res, {source: b.source, secret: sources[b.source], note: 'Shown once'});
      }
      if (method === 'POST' && s[1] === 'test') {
        const entry = {id: 'mock-test-' + Date.now(), at: Date.now(), source: 'phone', severity: 'info', title: 'Test alert', body: 'mock', dedupKey: 'selftest', decision: 'filed', reason: 'ok', read: false, repeats: 0};
        inbox.unshift(entry);
        return send(res, {ok: true, decision: 'filed', reason: 'ok', id: entry.id});
      }
    }
    if (method === 'POST' && s[0] === 'alerts' && s.length === 1) {
      // Signed ingest (mock accepts any provisioned source; signature detail is JVM-tested).
      fail(401, 'unauthorized');
    }
    if (s[0] === 'network' && networkRoute(p, s.slice(1), method, b, res) !== false) return;
    if (action === 'terminal' && method === 'GET') return send(res, {error: 'WebSocket upgrade required'}, 426);
    unknown(req, res);
  }
  const assets = new Map();
  function unknown(req, res) { log(`[dashboard-mock] Unhandled ${req.method} ${req.url}`); send(res, {error: 'No such mock endpoint'}, 404); }
  const server = http.createServer((req, res) => route(req, res).catch(e => {
    if (!e.code || typeof e.code !== 'number') log(e.stack);
    if (!res.headersSent) send(res, {error: e.message || 'Mock server error'}, typeof e.code === 'number' ? e.code : 500,
      req.url.startsWith(S.API) ? S.NO_STORE : undefined);
    else res.end();
  }));
  // Minimal RFC 6455 terminal simulation. No PTY or host shell is ever opened.
  server.on('upgrade', (req, socket, head) => {
    const url = new URL(req.url, 'http://localhost');
    const match = /^\/api\/(?:nodes\/([^/]+)\/)?terminal$/.exec(url.pathname);
    let p = match?.[1] ? phones().find(x => x.id === decodeURIComponent(match[1])) : cluster.self;
    if (!match || !authorized(req) || !p?.online || !p.core.ssh) { socket.end('HTTP/1.1 403 Forbidden\r\nConnection: close\r\n\r\n'); return; }
    const accept = crypto.createHash('sha1').update(req.headers['sec-websocket-key'] + '258EAFA5-E914-47DA-95CA-C5AB0DC85B11').digest('base64');
    socket.write('HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: ' + accept + '\r\n\r\n');
    const frame = (data, op = 2) => { data = Buffer.from(data); const h = Buffer.alloc(data.length < 126 ? 2 : 4); h[0] = 0x80 | op; h[1] = data.length < 126 ? data.length : 126; if (h.length === 4) h.writeUInt16BE(data.length, 2); if (!socket.destroyed) socket.write(Buffer.concat([h, data])); };
    frame('\x1b[36mPhone Server demo terminal\x1b[0m\r\nSimulated shell; try help, whoami, uptime or ls.\r\n$ ');
    let buffer = head, line = '';
    const parse = () => {
      while (buffer.length >= 2) {
        const opcode = buffer[0] & 15, masked = buffer[1] & 128; let size = buffer[1] & 127, offset = 2;
        if (size === 127) { socket.destroy(); return; }
        if (size === 126) { if (buffer.length < 4) return; size = buffer.readUInt16BE(2); offset = 4; }
        if (!masked) { socket.destroy(); return; }
        if (buffer.length < offset + 4 + size) return;
        const mask = buffer.subarray(offset, offset + 4), data = Buffer.from(buffer.subarray(offset + 4, offset + 4 + size)); buffer = buffer.subarray(offset + 4 + size);
        for (let i = 0; i < size; i++) data[i] ^= mask[i % 4];
        if (opcode === 8) { frame(data, 8); socket.end(); return; }
        if (opcode === 9) { frame(data, 10); continue; }
        if (opcode !== 2) continue; // Text messages are terminal resize JSON.
        for (const ch of data.toString()) {
          if (ch === '\r' || ch === '\n') {
            frame('\r\n'); const cmd = line.trim(); line = '';
            if (cmd === 'exit') { frame(Buffer.from([3, 232]), 8); socket.end(); return; }
            if (cmd === 'clear') frame('\x1b[2J\x1b[H');
            else if (cmd) { const out = {help: 'help  whoami  uptime  ls  clear  exit', whoami: 'u0_a312', uptime: 'up ' + Math.floor((Date.now() - p.bootAt) / 3600000) + ' hours', ls: 'www  backups  todo.md  server.log'}[cmd] || 'Demo only: no command was executed.'; frame(out + '\r\n'); p.ssh.history.phone.unshift({time: Math.floor(Date.now() / 1000), command: cmd}); }
            frame('$ ');
          } else if (ch === '\x7f') { if (line) { line = line.slice(0, -1); frame('\b \b'); } }
          else if (ch >= ' ') { line += ch; frame(ch); }
        }
      }
    };
    socket.on('data', data => { buffer = Buffer.concat([buffer, data]); parse(); }); socket.on('error', () => {}); if (head.length) parse();
  });
  server.on('close', () => { for (const timer of timers) clearTimeout(timer); });
  server.state = cluster;
  return server;
}
module.exports = {createMockServer, CSP};
if (require.main === module) {
  const port = Number(process.env.PORT || 8787), host = process.env.HOST || '127.0.0.1';
  const server = createMockServer();
  server.listen(port, host, () => console.log(`Phone Server mock: http://${host}:${server.address().port} - password: demo`));
  for (const sig of ['SIGINT', 'SIGTERM']) process.on(sig, () => { server.close(); server.closeAllConnections(); });
}
