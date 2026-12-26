// Fake phones for the dashboard mock server (see server.cjs). No dependencies.
//
// Each phone is a plain, mutable object. The view functions at the bottom build JSON in
// exactly the shapes the Kotlin handlers return (Dashboard.kt, Ai.kt, Routines.kt, ...), so
// the page behaves as it would against a real phone. To add data for a new page, add a field
// in createPhone() and a route in server.cjs that returns it.
'use strict';
const fs = require('node:fs');
const path = require('node:path');
const zlib = require('node:zlib');
const crypto = require('node:crypto');

const ASSETS = path.resolve(__dirname, '../../app/src/main/assets');
const VERSION = '1.0.16';
const now = () => Date.now();
const rand = (a, b) => a + Math.random() * (b - a);
const pick = a => a[Math.floor(Math.random() * a.length)];
const hex = n => crypto.randomBytes(Math.ceil(n / 2)).toString('hex').slice(0, n);
const clamp = (v, a, b) => Math.max(a, Math.min(b, v));
const round1 = v => Math.round(v * 10) / 10;
const stamp = () => new Date().toISOString().replace('T', ' ').slice(0, 19);

/** The real app catalog, so module cards match the shipped app. */
function catalog() {
  try { return JSON.parse(fs.readFileSync(path.join(ASSETS, 'apps.json'), 'utf8')); }
  catch (e) { return []; }
}
const serviceNames = a => a.services?.length ? a.services.map(s => `${a.id}-${s.name}`) : [a.id];

// The core modules from Dashboard.CORE, with their supervisor service names.
const CORE = [
  {id: 'ssh', name: 'SSH & SFTP', description: 'Shell and file transfer, public-key login only.', port: 8022, service: 'sshd'},
  {id: 'web', name: 'Web hosting', description: 'Caddy web server for ~/www and deployed sites.', port: 8080, service: 'caddy'},
  {id: 'tunnel', name: 'Cloudflare Tunnel', description: 'Publishes services on the internet, no port forwarding.', port: 0, service: 'cloudflared'},
  {id: 'tailscale', name: 'Tailscale', description: 'Private access from your own devices, anywhere. No VPN slot or root needed.', port: 0, service: 'tailscaled'},
];

// AiCore.CATALOG
const AI_CATALOG = [
  ['qwen2.5-0.5b', 'Qwen2.5 0.5B Instruct', 'qwen2.5-0.5b-instruct-q4_k_m.gguf', 491400032, 'Fastest; fine for short summaries'],
  ['qwen2.5-1.5b', 'Qwen2.5 1.5B Instruct', 'qwen2.5-1.5b-instruct-q4_k_m.gguf', 1117320736, 'Good balance for most phones'],
  ['qwen2.5-3b', 'Qwen2.5 3B Instruct', 'qwen2.5-3b-instruct-q4_k_m.gguf', 2104932768, 'Better answers; needs 6 GB of RAM or more'],
  ['llama3.2-1b', 'Llama 3.2 1B Instruct', 'Llama-3.2-1B-Instruct-Q4_K_M.gguf', 807694464, 'Small and quick'],
  ['llama3.2-3b', 'Llama 3.2 3B Instruct', 'Llama-3.2-3B-Instruct-Q4_K_M.gguf', 2019377696, 'Good writing; needs 6 GB of RAM or more'],
  ['gemma3-1b', 'Gemma 3 1B', 'gemma-3-1b-it-Q4_K_M.gguf', 806058240, 'Small, multilingual'],
  ['gemma4-e2b', 'Gemma 4 E2B', 'gemma-4-E2B_q4_0-it.gguf', 3349516256, 'Newest Gemma: smart for its speed, multilingual; runs like a 2B model'],
  ['gemma3-4b', 'Gemma 3 4B', 'gemma-3-4b-it-Q4_K_M.gguf', 2489757856, 'Best quality here; needs 8 GB of RAM'],
  ['qwen35-4b-heretic', 'Qwen3.5 4B Heretic (uncensored)', 'DeepSeek-V4-Pro-Qwen3.5-4B-UNCENSORED-heretic.Q4_K_M.gguf', 2783449152,
    'Apache-2.0; uncensored Qwen3.5-4B distill (not original DeepSeek); optional download, not auto-recommended; text-only (mmproj/vision not bundled, NOT VERIFIED)',
    {license: 'Apache-2.0', optIn: true}],
].map(([id, name, file, bytes, note, extra = {}]) => ({id, name, file, bytes, note, license: extra.license || '', optIn: !!extra.optIn, ramMb: Math.round(bytes / 1048576 * 1.25 + 300)}));
const aiAlias = file => file.replace(/\.gguf$/, '').toLowerCase();
const AI_FREE_ROUTES = [
  'nvidia/nvidia/nemotron-3.5-super-vl-120b-a12b',
  'opencode/deepseek-v4.1-flash-free',
  'tokenharbor/deepseek-v4.1-flash:free',
  'opencode/muse-ember-1.1-free',
  'opencode/nemotron-3.5-super-vl-free',
  'nvidia/nvidia/nemotron-3-nano-omni-30b-a3b-reasoning',
  'nvidia2/nvidia/nemotron-3-nano-omni-30b-a3b-reasoning',
  'opencode/nemotron-3.5-lightning-free',
  'opencode/mimo-v2.6-flash-free',
  'opencode/flint-v1.1-free',
  'opencode/iceman-free',
  'opencode/hy4-flash-free',
  'opencode/big-pickle',
  'nvidia3/nvidia/nemotron-3-nano-omni-30b-a3b-reasoning',
];
const PROVIDER_PRESETS = [
  {id: 'nvidia', name: 'NVIDIA NIM', type: 'compatible', baseUrl: 'https://integrate.api.nvidia.com/v1', hint: 'Free NVIDIA-hosted open models (free API tier); e.g. nvidia/nemotron-3.5-super-vl-120b-a12b', keyUrl: 'https://build.nvidia.com/settings/api-keys', needsKey: true},
  {id: 'tokenharbor', name: 'Token Harbor', type: 'compatible', baseUrl: 'https://tokenharbor.ai/v1', hint: 'Free-tier models marked :free (e.g. deepseek-v4.1-flash:free)', keyUrl: 'https://tokenharbor.ai', needsKey: true},
  {id: 'gemini', name: 'Google Gemini', type: 'gemini', baseUrl: '', hint: 'Gemini models; a free API key is available', keyUrl: 'https://aistudio.google.com/apikey', needsKey: true},
  {id: 'groq', name: 'Groq', type: 'compatible', baseUrl: 'https://api.groq.com/openai/v1', hint: 'Free-tier open models', keyUrl: 'https://console.groq.com/keys', needsKey: true},
  {id: 'mistral', name: 'Mistral AI', type: 'compatible', baseUrl: 'https://api.mistral.ai/v1', hint: 'European models with a free tier', keyUrl: 'https://console.mistral.ai/api-keys', needsKey: true},
  {id: 'openrouter', name: 'OpenRouter', type: 'compatible', baseUrl: 'https://openrouter.ai/api/v1', hint: 'Free models marked :free; one key for many companies', keyUrl: 'https://openrouter.ai/keys', needsKey: true},
  {id: 'ollama', name: 'Ollama on your network', type: 'compatible', baseUrl: 'http://192.168.1.10:11434/v1', hint: 'A PC, NAS or another phone running Ollama; no key', keyUrl: '', needsKey: false},
  {id: 'lmstudio', name: 'LM Studio on your network', type: 'compatible', baseUrl: 'http://192.168.1.10:1234/v1', hint: "A computer running LM Studio's local server; no key", keyUrl: '', needsKey: false},
  {id: 'omniroute', name: 'OmniRoute gateway', type: 'compatible', baseUrl: 'http://192.168.1.10:20128/v1', hint: 'Self-hosted router that falls back across free providers; use the key from its dashboard', keyUrl: 'https://github.com/cheaper-inference/OmniRoute', needsKey: true},
  {id: 'custom', name: 'Other OpenAI-compatible service', type: 'compatible', baseUrl: '', hint: 'vLLM, LocalAI, llama.cpp, a gateway or any other OpenAI API', keyUrl: '', needsKey: false},
];

// ---- Files: an in-memory tree per location ------------------------------------------------
const DAY = 86400000;
const f = (name, size, ageDays = 3) => ({name, dir: false, size, modified: now() - ageDays * DAY - Math.floor(rand(0, DAY))});
const d = (name, children = [], ageDays = 5) => ({name, dir: true, size: 0, modified: now() - ageDays * DAY, children});

function fileRoots(variant) {
  const media = d('', [
    d('Movies', [d('Big Buck Bunny (2008)', [f('Big Buck Bunny (2008).mkv', 1_442_118_656, 40), f('Big Buck Bunny (2008).srt', 48_210, 40), f('poster.jpg', 312_004, 40)], 40),
      d('Sintel (2010)', [f('Sintel (2010).mp4', 812_331_008, 31)], 31)], 40),
    d('Shows', [d('Nature Docs', [d('Season 1', [f('S01E01.mkv', 734_003_200, 20), f('S01E02.mkv', 701_212_672, 19), f('S01E03.mkv', 719_847_424, 18)], 20)], 20)], 20),
    d('Music', [d('Lo-fi Beats', [f('01 Morning.flac', 31_208_448, 60), f('02 Rain.flac', 28_011_520, 60), f('cover.png', 1_204_224, 60)], 60)], 60),
    d('Downloads', [f('ubuntu-24.04-desktop-amd64.iso', 6_114_656_256, 2), f('notes.txt', 1_204, 1)], 1),
  ], 1);
  const home = d('', [
    d('www', [f('index.html', 2_318, 9), f('style.css', 1_022, 9), d('img', [f('logo.svg', 4_096, 9)], 9)], 9),
    d('backups', [f('router-config-2026-10-01.tar.gz', 812_440, 54), f('homeassistant-snapshot.tar', 92_334_080, 12)], 12),
    f('.profile', 412, 120), f('todo.md', 640, 1), f('server.log', 88_310, 0),
  ], 1);
  const phone = d('', [
    d('DCIM', [d('Camera', [f('IMG_20261102_091233.jpg', 3_410_022, 22), f('IMG_20261102_091240.jpg', 3_201_877, 22), f('VID_20261103_180501.mp4', 88_220_311, 21)], 21)], 21),
    d('Download', [f('invoice-october.pdf', 182_211, 25), f('phone-server-1.0.14.apk', 58_440_312, 33)], 25),
    d('Documents', [f('lease.pdf', 2_404_112, 200), f('recipes.txt', 6_002, 90)], 90),
    d('Music', [], 300),
  ], 1);
  const models = d('', variant === 'self' ? [f('qwen2.5-1.5b-instruct-q4_k_m.gguf', 1117320736, 15)] : [], 15);
  const roots = [
    {id: 'media', label: 'Media library (Jellyfin, qBittorrent)', free: 98_311_221_248, total: 238_370_684_928, tree: media},
    {id: 'home', label: 'Home (SSH, web hosting in www)', free: 98_311_221_248, total: 238_370_684_928, tree: home},
    {id: 'aimodels', label: 'AI models', free: 98_311_221_248, total: 238_370_684_928, tree: models},
    {id: 'phone', label: 'Phone storage', free: 98_311_221_248, total: 238_370_684_928, tree: phone},
  ];
  if (variant !== 'self') roots.splice(2, 1); // members have AI off
  return roots;
}

/** The node at [rel] in [root]'s tree, or null; with [parent], its folder and name instead. */
function walk(root, rel, parent = false) {
  const parts = String(rel || '').split('/').filter(Boolean);
  if (parts.some(p => p === '..' || p === '.')) return null;
  let node = root.tree;
  const last = parts.pop();
  for (const p of parts) {
    node = node.children?.find(c => c.dir && c.name === p);
    if (!node) return null;
  }
  if (parent) return last === undefined ? null : {dir: node, name: last};
  return last === undefined ? node : node.children?.find(c => c.name === last) || null;
}
const treeSize = n => n.dir ? n.children.reduce((s, c) => s + treeSize(c), 0) : n.size;

// ---- A phone -------------------------------------------------------------------------------
/**
 * variant 'self' is the phone serving the dashboard; 'member' a phone in its cluster.
 */
function createPhone({id, name, model, ips, variant = 'self', online = true, android = '15', ramTotalMb = 11_811, edition = 'full'}) {
  const apps = catalog();
  const self = variant === 'self';
  const p = {
    id, name, model, ips, variant, online, android, ramTotalMb, edition,
    fingerprint: crypto.createHash('sha256').update(id).digest('hex'),
    bootAt: now() - (self ? 3 * DAY + 4.2 * 3600_000 : 11 * 3600_000),
    password: 'demo',
    // High-availability app ids this phone owns; the cluster leader starts them.
    config: {haApps: new Set()},
    sessions: new Set(),
    battery: self ? 82 : 64, charging: self,
    storageTotalMb: 228_000, storageFreeMb: self ? 93_760 : 140_200,
    metrics: {cpu: 6, cpuTemp: 41, batteryTemp: 33.5, rx: 42_000, tx: 9_000, cores: 8},
    autostart: true, sshPort: 8022, appsDns: '', sensitiveApproval: 'ask',
    cameraEnabled: true, wolEnabled: self, solverEnabled: false,
    core: {ssh: true, web: true, tunnel: false, tailscale: self},
    tunnelToken: '',
    tailscale: {hostname: id === 'self' ? 'phoneserver' : name.toLowerCase().replace(/[^a-z0-9]+/g, '-'), hasAuthKey: false, exitNode: false,
      routes: '', tags: '', serve: 'tailnet', proxy: false},
    apps: apps.map(a => ({
      def: a,
      installed: self ? ['jellyfin', 'qbittorrent', 'adguard', 'homeassistant'].includes(a.id) : a.id === 'adguard',
      enabled: true,
      storageDir: a.storage?.label === 'Media library' && self ? '/storage/7A1B-22F0/Phone Server/Media' : null,
      update: !self ? (a.id === 'adguard' ? {status: 'current', installedVersion: '0.107.56-r0', availableVersion: '0.107.56-r0', error: null, checkedAt: Math.floor(now() / 1000) - 300} : null)
        : a.id === 'jellyfin' ? {status: 'outdated', installedVersion: '10.10.6-r0', availableVersion: '10.10.7-r0', error: null, checkedAt: Math.floor(now() / 1000) - 300}
        : a.id === 'qbittorrent' ? {status: 'current', installedVersion: '5.1.0-r0', availableVersion: '5.1.0-r0', error: null, checkedAt: Math.floor(now() / 1000) - 300}
        : a.id === 'adguard' ? {status: 'outdated', installedVersion: '0.107.55-r0', availableVersion: '0.107.56-r0', error: null, checkedAt: Math.floor(now() / 1000) - 300}
        : a.id === 'homeassistant' ? {status: 'error', installedVersion: '2026.10.4', availableVersion: null, error: 'PyPI request timed out', checkedAt: Math.floor(now() / 1000) - 300}
        : null,
    })),
    updateChecking: false,
    // Per-service runtime state: {state, restarts, startingUntil}
    svc: {},
    // Designated protected services + a hash of their password (never the password itself).
    servicesProtection: {services: [], passwordHash: null},
    logs: {},
    job: {title: null, running: false, error: null, log: []},
    deploys: self ? [
      {id: 'my-blog', name: 'my-blog', repo: 'https://github.com/example/my-blog', branch: 'main', port: 3000, runtime: 'auto',
        build: 'npm run build', start: 'npm start', env: {NODE_ENV: '***'}, autoDeploy: true, replicated: true, token: 'hd_demo', webhookSecret: 'whsec_demo', pipeline: [{name: 'Install', run: 'npm ci'}, {name: 'Test', run: 'npm test'}, {name: 'Lint', run: 'npm run lint'}], commit: '9f3c2a1d4b5e6f708192a3b4c5d6e7f809102b3c', detected: 'node', error: null},
      {id: 'status-page', name: 'status-page', repo: 'https://github.com/example/status-page', branch: 'main', port: 3100, runtime: 'static',
        build: '', start: '', env: {}, autoDeploy: false, balanced: {port: 9000, policy: 'round_robin', healthUri: '/', interval: 10}, commit: 'a1b2c3d4e5f60718293a4b5c6d7e8f9012345678', detected: 'static', error: null},
      {id: 'docs-site', name: 'docs-site', source: 'upload', repo: '', branch: 'main', port: 3200, runtime: 'static', build: '', start: '', env: {}, autoDeploy: false, token: 'hd_demo2', commit: 'upload-3fa91c27d0b4', detected: 'static', error: null},
      {id: 'api-server', name: 'api-server', repo: 'https://***@github.com/example/api-server', branch: 'develop', port: 5000, runtime: 'python',
        build: 'pip install -r requirements.txt', start: 'python app.py', env: {DATABASE_URL: '***', SECRET_KEY: '***'}, autoDeploy: false,
        commit: null, detected: 'python', error: 'build failed'},
    ] : [],
    files: fileRoots(variant),
    transfers: [], nextTransfer: 1,
    ssh: {
      keys: self ? [
        {type: 'ssh-ed25519', fingerprint: 'SHA256:3v1q8Tz0ZJm7dXk2b5Wl0yQyM4cY8oKfN1rUeP6sHgA', name: 'laptop'},
        {type: 'ssh-rsa', fingerprint: 'SHA256:Qk8r0Lz2bN6vT1yM5xW3cJ7hF9dS4aP0eR2uI8oK6gY', name: 'work-desktop'},
      ] : [],
      sessions: self ? [
        {start: Math.floor(now() / 1000) - 600, end: 0, ip: '192.168.1.23', key: 'laptop', user: 'u0_a312', via: 'ssh', shells: 1, sftp: false, forwards: [], commands: ['htop', 'ls -la www']},
        {start: Math.floor(now() / 1000) - 7200, end: Math.floor(now() / 1000) - 5400, ip: '192.168.1.23', key: 'laptop', user: 'u0_a312', via: 'ssh', shells: 0, sftp: true, forwards: ['localhost:8096'], commands: []},
        {start: Math.floor(now() / 1000) - 86400, end: Math.floor(now() / 1000) - 86000, ip: '127.0.0.1', via: 'web', shells: 1, sftp: false, forwards: [], commands: ['df -h', 'top -n 1']},
        {start: Math.floor(now() / 1000) - 90000, end: Math.floor(now() / 1000) - 90000, ip: '203.0.113.77', user: 'root', failed: 'no matching key'},
      ] : [],
      history: {
        phone: self ? [[3600, 'htop'], [3700, 'ls -la www'], [86400, 'df -h'], [86500, 'top -n 1'], [90000, 'cat /proc/cpuinfo']]
          .map(([ago, command]) => ({time: Math.floor(now() / 1000) - ago, command})) : [],
        alpine: self ? ['apk update', 'apk add htop', 'python3 --version'].map(command => ({command})) : [],
      },
    },
    update: {state: 'idle', error: null, done: 0, total: 0, checkedAt: Math.floor(now() / 1000) - 1200,
      latest: {version: '1.0.16', published: '2026-12-08T10:12:00Z', apk: 'phone-server-1.0.16-arm64-v8a.apk', size: 58_912_331,
        notes: 'Reliable restart after a reboot\nPer-app HA with automatic failover\nPhone app control, open or stop any app\nClearer firewall with presets and simulation'},
      releases: [
        {version: '1.0.16', published: '2026-12-08T10:12:00Z', apk: 'phone-server-1.0.16-arm64-v8a.apk', size: 58_912_331, prerelease: false, notes: 'Reboot recovery, per-app HA, phone app control'},
        {version: '1.0.14', published: '2026-12-07T09:00:00Z', apk: 'phone-server-1.0.14-arm64-v8a.apk', size: 58_800_000, prerelease: false, notes: 'Previous release'},
        {version: '1.0.13', published: '2026-12-01T09:00:00Z', apk: 'phone-server-1.0.13-arm64-v8a.apk', size: 58_700_000, prerelease: false, notes: 'Older release'},
      ]},
    version: VERSION,
    ai: {
      enabled: self, key: 'PS-' + hex(40), localSupported: true, runtimeInstalled: self, runtimeOutdated: false, runtimeBytes: 17_301_504,
      device: 'auto', devices: self ? [{id: 'Vulkan0', name: 'Adreno (TM) 740'}] : [],
      benchmark: self ? {model: 'qwen2.5-1.5b-instruct-q4_k_m.gguf', bytes: 1117320736, at: now() - 6 * DAY,
        cpu: {pp: 61.4, tg: 11.8}, gpu: {pp: 142.9, tg: 17.3, device: 'Vulkan0', name: 'Adreno (TM) 740'}} : null,
      localModel: self ? 'qwen2.5-1.5b-instruct-q4_k_m.gguf' : null,
      files: self ? [{file: 'qwen2.5-1.5b-instruct-q4_k_m.gguf', bytes: 1117320736}] : [],
      contextSize: 4096, threads: 0, hibernateMinutes: 10, localSleeping: false, localSleepReason: '', localSleepSince: 0, fallback: self ? 'openai/gpt-4o-mini' : '', routingMode: 'MANUAL',
      chain: self ? JSON.stringify({default: ['openai/gpt-4o-mini'], chat: ['local/qwen2.5-1.5b-instruct-q4_k_m']}) : '{}',
      usage: self ? {totalRequests: 128, totalTokens: 342000, inputTokens: 260000, outputTokens: 82000, totalCost: 0.42, avgLatencyMs: 940, errors: 3,
        byProvider: {'OpenAI · gpt-4o-mini': {provider: 'OpenAI', model: 'gpt-4o-mini', requests: 96, inputTokens: 200000, outputTokens: 60000, cost: 0.39, avgLatencyMs: 820, errors: 1},
          'On this phone · qwen2.5-1.5b-instruct-q4_k_m': {provider: 'On this phone', model: 'qwen2.5-1.5b-instruct-q4_k_m', requests: 32, inputTokens: 60000, outputTokens: 22000, cost: 0.03, avgLatencyMs: 2100, errors: 2}}}
        : {totalRequests: 0, totalTokens: 0, inputTokens: 0, outputTokens: 0, totalCost: 0, avgLatencyMs: 0, errors: 0, byProvider: {}},
      modelsDir: '/data/user/0/dev.phoneserver/files/ai/models',
      download: null, benchmarking: false,
      providers: self ? [{id: 'openai', type: 'openai', name: 'OpenAI', baseUrl: 'https://api.openai.com/v1', hasKey: true, hidden: ['o4-mini'], models: ['gpt-4o-mini', 'gpt-4.1', 'o4-mini'], priceIn: 0.15, priceOut: 0.6},
        {id: 'ollama-desktop', type: 'compatible', name: 'Ollama desktop', baseUrl: 'http://192.168.1.23:11434/v1', hasKey: false, hidden: [], models: ['llama3.1:8b', 'qwen2.5-coder:14b'], priceIn: 0, priceOut: 0}] : [],
      providerPresets: self ? PROVIDER_PRESETS : [],
    },
    routines: self ? [
      {id: 'm8k2q1', name: 'Morning brief', enabled: true, schedule: {type: 'weekdays', time: '07:00', hours: 3},
        sources: [{type: 'weather', place: 'London, England, United Kingdom', lat: 51.50853, lon: -0.12574}, {type: 'rss', url: 'https://feeds.bbci.co.uk/news/world/rss.xml'}, {type: 'email'}, {type: 'phone'}],
        instruction: 'Give me my morning brief: the weather and what to wear, the five most important news stories in one line each, emails that need a reply today, and anything wrong with my phone server. Keep it under 200 words so it can be read aloud.',
        model: 'local/qwen2.5-1.5b-instruct-q4_k_m', cloudEmail: false, speak: 'self', ntfy: true, telegram: false, lastRun: now() - 26 * 3600_000, lastError: null},
      {id: 'm8k2q2', name: 'Inbox skim', enabled: false, schedule: {type: 'interval', time: '00:00', hours: 3}, sources: [{type: 'email'}],
        instruction: 'List the unread emails that need my attention, most important first, one line each.',
        model: 'openai/gpt-4o-mini', cloudEmail: true, speak: '', ntfy: false, telegram: true, lastRun: now() - 3 * DAY, lastError: 'IMAP login failed: authentication failed'},
    ] : [],
    routineRunning: null,
    routineSettings: {email: {host: 'imap.example.com', port: 993, user: 'me@example.com', hasPassword: true, hours: 12},
      ntfy: {server: 'https://ntfy.sh', topic: 'phoneserver-demo', hasToken: false}, telegram: {chat: '', hasToken: false}},
    briefs: self ? [
      {id: String(now() - 26 * 3600_000), routine: 'm8k2q1', name: 'Morning brief', time: now() - 26 * 3600_000, seconds: 38, model: 'local/qwen2.5-1.5b-instruct-q4_k_m', where: 'local',
        text: '**Weather:** 9 °C and cloudy, light rain after 3 pm. Take a jacket and an umbrella.\n\n**News:**\n- Markets steady ahead of central bank meeting\n- New climate agreement signed by 40 countries\n- Rail strike called off\n\n**Email:** Your landlord asked about the boiler visit; reply today.\n\n**Phone:** All services running, battery 82%, 94 GB free.',
        delivery: {speak: 'sent', ntfy: 'sent'}},
      {id: String(now() - 3 * DAY), routine: 'm8k2q2', name: 'Inbox skim', time: now() - 3 * DAY, seconds: 4, error: 'IMAP login failed: authentication failed'},
    ] : [],
    notifications: {
      enabled: self, minSeverity: 'info', quiet: false, quietStart: '22:00', quietEnd: '07:00', cooldownMinutes: 30,
      events: {'server.started': true, 'job.done': false, 'job.failed': true, 'updates.available': true, 'battery.low': true, 'disk.low': true, 'module.down': true},
      routes: {}, webhook: '', digest: '', policies: {'com.whatsapp': 'mute', 'com.android.chrome': 'allow'},
      history: self ? [
        {id: 'n1', title: 'Phone Server: updates are waiting', body: '2 installed apps can be updated from the dashboard.', severity: 'warning', at: now() - 2 * 3600_000, results: {ntfy: 'sent'}, read: false},
        {id: 'n2', title: 'Phone Server is online', body: 'The dashboard and its modules are running.', severity: 'info', at: now() - 26 * 3600_000, results: {ntfy: 'sent', telegram: 'sent'}, read: true},
      ] : [],
    },
    wol: self ? [
      {id: 'a1b2c3d4e5f6', name: 'Gaming PC', mac: '3c:7c:3f:12:34:56', host: '192.168.1.40', broadcast: ''},
      {id: 'b2c3d4e5f6a1', name: 'NAS', mac: '00:11:32:aa:bb:cc', host: '192.168.1.10', broadcast: '192.168.1.255'},
      {id: 'c3d4e5f6a1b2', name: 'Office workstation', mac: 'd8:bb:c1:01:02:03', host: '', broadcast: ''},
    ] : [],
    network: {enabled: self, installing: false, jobs: {}, discovery: {running: false, devices: [], started: 0}, serverUntil: 0},
    camera: {
      cameras: [
        {id: '0', name: 'Back camera (0)', flash: true, rotation: 90, front: false},
        {id: '1', name: 'Front camera (1)', flash: false, rotation: 270, front: true},
      ],
      settings: {},
      quotaMb: 4096, armed: true, busy: false, recording: false, selected: null, torch: null, live: null,
      monitor: {id: null, recording: false}, error: null, frame: 0,
      mic: {running: false, recording: false, error: null, startedAt: 0},
      files: self ? [
        {name: `${now() - 2 * 3600_000}-${crypto.randomUUID()}.jpg`, bytes: 412_331},
        {name: `${now() - 20 * 3600_000}-${crypto.randomUUID()}.mp4`, bytes: 18_220_114},
        {name: `${now() - 30 * 3600_000}-${crypto.randomUUID()}.wav`, bytes: 1_920_044},
      ] : [{name: `${now() - 5 * 3600_000}-${crypto.randomUUID()}.jpg`, bytes: 388_101}],
    },
  };
  for (const c of p.camera.cameras) p.camera.settings[c.id] = {resolution: 480, fps: 5, rotation: 0, mode: 'motion', sensitivity: 10, quietSeconds: 10, clipSeconds: 60};
  // Something to look at in "keeps crashing" styles.
  if (self) p.svc.homeassistant = {state: 'backoff', restarts: 4};
  if (self) p.svc['deploy-my-blog'] = {state: 'running', restarts: 1};
  return p;
}

// ---- Simulated background work ----------------------------------------------------------------
/** Runs a fake job (the Modules/Deployments log card); returns an error message if one runs already. */
function startJob(p, title, lines, {stepMs = 450, fail = null, onDone} = {}) {
  if (p.job.running) return 'another install is running';
  p.job = {title, running: true, error: null, log: []};
  const job = p.job;
  let i = 0;
  const t = setInterval(() => {
    if (i < lines.length) { job.log.push(lines[i++]); return; }
    clearInterval(t);
    job.running = false;
    if (fail) { job.error = fail; job.log.push('error: ' + fail); }
    else onDone?.();
  }, stepMs);
  return null;
}
const installLines = title => { const name = String(title).replace(/^(Installing|Updating|Removing|Clearing|Moving)\s+/, ''); return [`==> ${/^Removing/.test(title) ? 'Removing' : 'Installing'} ${name}`, 'Alpine: up to date', 'fetch https://dl-cdn.alpinelinux.org/alpine/v3.21/main/aarch64/APKINDEX.tar.gz',
  `Downloading ${name}…`, '  12% ━━━━━━━━━━━━━━━━━━', '  47% ━━━━━━━━━━━━━━━━━━', '  83% ━━━━━━━━━━━━━━━━━━', ' 100% ━━━━━━━━━━━━━━━━━━',
  'Unpacking', 'Writing configuration', `Starting ${name}`, 'Done']; };

/** A service just (re)started: "starting" for a couple of seconds, then running. */
function bump(p, name, restart = false) {
  const s = p.svc[name] ||= {state: 'running', restarts: 0};
  s.state = 'running'; s.startingUntil = now() + 2500;
  if (restart) s.restarts++;
}

// ---- Views: the JSON shapes of the Kotlin handlers ---------------------------------------------
function sampleMetrics(p) {
  const m = p.metrics;
  m.cpu = clamp(m.cpu + rand(-3, 3.2) + (p.job.running ? 4 : 0), 0.3, p.job.running ? 85 : 45);
  m.cpuTemp = clamp(m.cpuTemp + rand(-0.6, 0.6) + (m.cpu - 15) * 0.02, 34, 58);
  m.batteryTemp = clamp(m.batteryTemp + rand(-0.15, 0.15), 29, 40);
  m.rx = Math.round(clamp(m.rx * rand(0.6, 1.5) + rand(-4000, 4000), 300, 4_500_000));
  m.tx = Math.round(clamp(m.tx * rand(0.6, 1.5) + rand(-1500, 1500), 120, 1_200_000));
  if (Math.random() < 0.04) m.rx = Math.round(rand(800_000, 3_500_000)); // occasional burst
  const thermal = m.cpuTemp > 55 ? 'hot' : m.cpuTemp > 49 ? 'warm' : 'normal';
  return {cpu: round1(m.cpu), cores: m.cores, rxBps: m.rx, txBps: m.tx, cpuTemp: round1(m.cpuTemp), thermal};
}

/** Compact module counts, mirroring Dashboard.moduleSummary() (unified devices card). */
function moduleSummary(p) {
  const m = modules(p), list = [...(m.core || []), ...(m.apps || [])];
  return {total: list.length, installed: list.filter(x => x.installed).length,
    enabled: list.filter(x => x.enabled).length, running: list.filter(x => ['running', 'ready'].includes(x.state)).length};
}

function status(p) {
  const metrics = sampleMetrics(p);
  if (Math.random() < 0.05) p.battery = clamp(p.battery + (p.charging ? 1 : -1), 5, 100);
  return {
    model: p.model, android: p.android, battery: p.battery, batteryTemp: round1(p.metrics.batteryTemp), charging: p.charging,
    hot: metrics.thermal === 'hot', ramFreeMb: Math.round(p.ramTotalMb * rand(0.36, 0.4)), ramTotalMb: p.ramTotalMb,
    storageFreeMb: p.storageFreeMb, storageTotalMb: p.storageTotalMb, ips: p.ips, uptime: Math.floor((now() - p.bootAt) / 1000),
    running: true, version: p.version, edition: p.edition || 'full', metrics, modules: moduleSummary(p),
    job: {title: p.job.title, running: p.job.running, error: p.job.error}, notifications: {count: (p.notifications?.history || []).filter(n => !n.read).length, latestAgeMs: 60000},
    node: {id: p.id, name: p.name},
  };
}

/** Supervisor daemons that would run with the current configuration. */
function serviceList(p) {
  const names = [];
  for (const c of CORE) if (p.core[c.id]) names.push(c.service);
  for (const a of p.apps) if (a.installed && a.enabled) names.push(...serviceNames(a.def));
  for (const dep of p.deploys) if (dep.commit) names.push('deploy-' + dep.id);
  if (p.ai.enabled && p.ai.localModel && p.ai.runtimeInstalled && !p.ai.benchmarking) names.push('ai-llama');
  return names;
}
function daemon(p, name) {
  if (!serviceList(p).includes(name)) return null;
  const s = p.svc[name] ||= {state: 'running', restarts: 0};
  return {name, state: s.startingUntil > now() ? 'starting' : s.state, restarts: s.restarts};
}
const services = p => serviceList(p).map(n => daemon(p, n));

function tailscaleJson(p) {
  const t = p.tailscale;
  return {enabled: p.core.tailscale, hostname: t.hostname, hasAuthKey: t.hasAuthKey, exitNode: t.exitNode, routes: t.routes, tags: t.tags,
    serve: t.serve, proxy: t.proxy, doh: !!t.doh, dohPath: '/dns-query', proxyPort: 1055,
    status: !p.core.tailscale ? {state: 'Stopped'} : t.loggedOut
      ? {error: null, state: 'NeedsLogin', authUrl: 'https://login.tailscale.com/a/1a2b3c4d5e6f', ips: [], dnsName: '', tailnet: '', peers: 0, peersOnline: 0, version: '1.90.4'}
      : {error: null, state: 'Running', authUrl: '', ips: ['100.101.102.103', 'fd7a:115c:a1e0::6a01:6667'], dnsName: `${t.hostname}.tail1234.ts.net.`.replace(/\.$/, ''),
        tailnet: 'you@example.com', peers: 5, peersOnline: 3, version: '1.90.4', ...(t.serve !== 'off' ? {serveUrl: `https://${t.hostname}.tail1234.ts.net`} : {}),
        ...(t.serve === 'tailnet' && t.doh ? {dohUrl: `https://${t.hostname}.tail1234.ts.net/dns-query`} : {})}};
}

function modules(p) {
  const core = CORE.map(c => {
    const d = daemon(p, c.service);
    const o = {id: c.id, name: c.name, description: c.description, port: c.id === 'ssh' ? p.sshPort : c.port, kind: 'core', installed: true, enabled: p.core[c.id]};
    if (c.id === 'tailscale') o.tailscale = tailscaleJson(p);
    return d ? {...o, state: d.state, restarts: d.restarts} : {...o, state: 'stopped'};
  });
  core.push({id: 'camera', name: 'IPCam', description: 'Remote photos, video, flash, microphone and speaker announcements. Enable access in the phone app.',
    port: 0, kind: 'core', installed: true, enabled: p.cameraEnabled, state: p.cameraEnabled ? 'ready' : 'needs phone setup'});
  core.push({id: 'ai', name: 'AI', description: 'Chat and an OpenAI-compatible API for your other apps, with models on this phone or cloud services you connect.',
    port: 8090, kind: 'core', installed: true, enabled: p.ai.enabled, state: p.ai.enabled ? 'running' : 'stopped'});
  core.push({id: 'wol', name: 'Wake on LAN', description: 'Wake computers at home from anywhere: the phone sends the magic packet on your network.',
    port: 0, kind: 'core', installed: true, enabled: p.wolEnabled, state: p.wolEnabled ? 'ready' : 'stopped'});
  core.push({id: 'solver', name: 'Cloudflare solver', description: "Passes Cloudflare's browser checks for Prowlarr with this phone's own WebView, so indexers behind them work. A FlareSolverr stand-in that only this phone can reach; Prowlarr and its indexers are connected to it for you.",
    port: 0, kind: 'core', installed: true, enabled: p.solverEnabled, state: p.solverEnabled ? 'running' : 'stopped'});
  core.push({id: 'network', name: 'Network tools', description: 'Phone network, device discovery, DNS, TCP scans and speed tests.',
    port: 0, kind: 'core', installed: true, enabled: p.network.enabled, state: p.network.installing ? 'installing' : p.network.enabled ? 'ready' : 'stopped'});
  const apps = p.apps.map(a => {
    const def = a.def;
    const shared = def.storage?.shared ? p.apps.filter(x => x !== a && x.installed && x.def.storage?.shared === def.storage.shared).map(x => x.def.name) : [];
    const o = {id: def.id, name: def.name, description: def.description, port: def.port, openable: def.openable !== false, size: def.size || '', kind: 'app',
      category: def.category || 'other', installed: a.installed, enabled: a.enabled, hasConnection: a.installed && !!def.connection, storageLabel: def.storage?.label ?? null, storageDir: a.storageDir, sharedWith: shared};
    if (a.installed) o.update = a.update || {status: 'unknown', installedVersion: null, availableVersion: null, error: null, checkedAt: Math.floor(now() / 1000)};
    if (a.installed && a.enabled && def.id === 'qbittorrent') o.notice = 'Use Connection details for the Web UI login · set your own password under Tools → Options → Web UI';
    if (a.installed && a.enabled && def.id === 'adguard') o.notice = 'Use Connection details for the Web UI login · DNS on port 1053 (Tailscale devices reach it on 53, each device shown as its own client)';
    if (a.installed && a.enabled && def.id === 'syncthing') o.notice = "Use Connection details for the Web UI login · show the device ID under Actions → Show ID to pair devices";
    if (a.installed && a.enabled && def.id === 'vaultwarden') o.notice = 'HTTPS required (Cloudflare Tunnel or Tailscale) · use Connection details for the admin token · open Setup guide';
    o.services = serviceNames(def);
    const ds = o.services.map(n => daemon(p, n));
    if (ds.some(x => !x)) return {...o, state: 'stopped'};
    const order = ['running', 'starting', 'stopped', 'backoff'];
    const worst = ds.reduce((w, x) => order.indexOf(x.state) > order.indexOf(w.state) ? x : w);
    return {...o, state: worst.state, restarts: ds.reduce((s, x) => s + x.restarts, 0)};
  });
  // Typical memory and CPU use, as Dashboard.kt adds it from assets/resources.json.
  const res = JSON.parse(fs.readFileSync(path.join(ASSETS, 'resources.json'), 'utf8'));
  for (const m of [...core, ...apps]) if (res[m.id]) m.resources = res[m.id];
  return {core, apps, job: job(p), updateChecking: !!p.updateChecking};
}
const job = p => ({title: p.job.title, running: p.job.running, error: p.job.error, log: p.job.log.slice(-200)});

function deployJson(p, x, withState = true) {
  const dmn = daemon(p, 'deploy-' + x.id);
  const o = {id: x.id, name: x.name, repo: (x.repo || '').replace(/:\/\/[^@/]+@/, '://***@'), branch: x.branch, port: x.port, runtime: x.runtime, build: x.build,
    start: x.start, env: Object.fromEntries(Object.keys(x.env).map(k => [k, '***'])), autoDeploy: x.autoDeploy,
    source: x.source || 'git', replicated: !!x.replicated, replica: !!x.replica, balanced: x.balanced || null, pipeline: x.pipeline || [],
    hasToken: !!x.token, hasWebhookSecret: !!x.webhookSecret,
    hooks: {deploy: `/hooks/deploy/${x.id}`, artifact: `/hooks/deploy/${x.id}/artifact`, github: `/hooks/github/${x.id}`},
    state: dmn?.state || 'stopped', restarts: dmn?.restarts || 0};
  return withState ? {...o, commit: x.commit, detected: x.detected, error: x.error} : o;
}
const deploys = p => p.deploys.map(x => deployJson(p, x));

const settings = p => ({autostart: p.autostart, cameraEnabled: p.cameraEnabled, wolEnabled: p.wolEnabled, dashboardPort: 8800, sshPort: p.sshPort, appsDns: p.appsDns, sensitiveApproval: p.sensitiveApproval || 'ask', connAlertsEnabled: p.connAlertsEnabled !== false, webPort: 8080, timedStop: p.timedStop || {enabled: false, mode: 'daily', time: '23:00', stopAt: 0, resumeMinutes: 0, lastFireAt: 0, lastAction: '', resumeAt: 0, nextFireAt: 0, exactAlarmsAllowed: false}});

const LOG_LINES = {
  sshd: () => pick(['Accepted publickey for u0_a312 from 192.168.1.23', 'session opened', 'sftp subsystem started', 'Connection closed by 192.168.1.23']),
  caddy: () => `{"level":"info","ts":${(now() / 1000).toFixed(3)},"logger":"http.log.access","msg":"handled request","request":{"method":"GET","uri":"${pick(['/', '/style.css', '/img/logo.svg'])}"},"status":200}`,
  tailscaled: () => pick(['magicsock: endpoints changed', 'wgengine: Reconfig: configuring router', 'netmap: peers=5', 'health(warnable=network-status): ok']),
  jellyfin: () => `[${stamp()}] [INF] ${pick(['Playback started: Sintel (2010)', 'Library scan finished in 00:00:04', 'Transcoding with h264_mediacodec'])}`,
  qbittorrent: () => `(N) ${stamp()} - ${pick(['Torrent finished: ubuntu-24.04-desktop-amd64.iso', 'Successfully listening on IP: 0.0.0.0, port: 6881', 'UPnP/NAT-PMP support: ON'])}`,
  homeassistant: () => pick(['ERROR (MainThread) [homeassistant.setup] Setup failed for bluetooth: Unable to set up dependencies', 'Traceback (most recent call last):', 'exit status 1; restarting in 30 s']),
  adguard: () => `${stamp()} [info] ${pick(['dnsproxy: starting', 'blocked doubleclick.net for 192.168.1.23', 'filter list updated: 142,331 rules'])}`,
  syncthing: () => `${stamp()} INF ${pick(['GUI and API listening (address="[::]:8384")', 'TCP listener starting (address="[::]:22000")', 'Completed initial scan of sendreceive folder "Notes"'])}`,
  vaultwarden: () => `[${stamp()}][vaultwarden::api::core][INFO] ${pick(['Rocket has launched from http://127.0.0.1:8000', 'POST /identity/connect/token => 200 OK', 'GET /api/sync => 200 OK'])}`,
  'ai-llama': () => pick(['srv  update_slots: all slots are idle', 'slot launch_slot_: id 0 | task 41 | processing task', 'prompt eval time = 812.11 ms / 211 tokens', 'eval time = 4120.07 ms / 72 tokens (17.47 tokens per second)']),
};
function logs(p, name) {
  if (!serviceList(p).includes(name)) return null;
  const l = p.logs[name] ||= {lines: [], at: now() - 60_000};
  const gen = LOG_LINES[name] || (() => name.startsWith('deploy-') ? pick(['GET / 200 3ms', 'GET /api/health 200 1ms', 'listening on :' + (p.deploys.find(x => 'deploy-' + x.id === name)?.port || 3000)]) : `${name}: ${pick(['ok', 'heartbeat', 'listening'])}`);
  if (!l.lines.length) for (let i = 0; i < 25; i++) l.lines.push(gen());
  while (l.at < now() - 3000) { l.at += rand(2000, 6000); l.lines.push(gen()); }
  l.lines = l.lines.slice(-200);
  return {name, lines: l.lines};
}

const AI_PAID_PROVIDERS = new Set(['openai', 'anthropic', 'deepseek', 'xai', 'together', 'fireworks']);
const AI_FREE_TIER_PROVIDERS = new Set(['gemini', 'groq', 'mistral']);
const AI_LOCAL_PROVIDERS = new Set(['ollama', 'lmstudio', 'custom', 'omniroute', 'local', 'llama']);
const aiNorm = s => String(s || '').trim().toLowerCase().replace(/:free$/, '').replace(/:latest$/, '');
function aiKnownFree(id) {
  const n = String(id || '').trim().toLowerCase();
  if (!n) return false;
  return AI_FREE_ROUTES.some(r => { const full = String(r).trim().toLowerCase(), tail = full.split('/').slice(1).join('/'); return full === n || tail === n; });
}
function aiIsFreeModel(providerId, model, priceIn = 0, priceOut = 0) {
  const prov = String(providerId || '').trim().toLowerCase(), m = String(model || '').trim().toLowerCase();
  if (!prov || !m) return false;
  if (AI_LOCAL_PROVIDERS.has(prov)) return true;
  if (priceIn > 0 || priceOut > 0) return false;
  const full = `${prov}/${m}`;
  if (aiKnownFree(full) || aiKnownFree(m)) return true;
  if (m.endsWith(':free') || m.includes('-free') || m === 'big-pickle') return true;
  if (AI_PAID_PROVIDERS.has(prov)) return false;
  if (AI_FREE_TIER_PROVIDERS.has(prov)) return true;
  return false;
}
function aiModelRank(providerId, model) {
  const prov = String(providerId || '').toLowerCase(), m = String(model || '').toLowerCase();
  const full = aiNorm(`${prov}/${m}`), only = aiNorm(m);
  const idx = AI_FREE_ROUTES.findIndex(r => {
    const n = aiNorm(r), tail = n.split('/').slice(1).join('/');
    return n === full || tail === full || n === only || tail === only;
  });
  if (idx >= 0) return idx;
  return aiIsFreeModel(prov, m) ? 1000 : 10000;
}
function aiModels(p) {
  const out = [];
  let order = 0;
  if (p.ai.localModel && p.ai.files.some(x => x.file === p.ai.localModel)) {
    const a = aiAlias(p.ai.localModel);
    out.push({id: 'local/' + a, name: a, local: true, label: 'On this phone', free: true, paid: false, rank: 1000, order: order++});
  }
  for (const pr of p.ai.providers) for (const m of pr.models) {
    if ((pr.hidden || []).includes(m)) continue;
    const free = aiIsFreeModel(pr.id, m, pr.priceIn || 0, pr.priceOut || 0);
    out.push({id: `${pr.id}/${m}`, name: m, local: false, label: pr.name, free, paid: !free, rank: free ? aiModelRank(pr.id, m) : 10000, order: order++});
  }
  out.sort((a, b) => Number(b.local) - Number(a.local) || Number(b.free) - Number(a.free) || a.rank - b.rank || a.order - b.order);
  return out.map(({rank, order, ...m}) => m);
}
function aiJson(p) {
  const a = p.ai, ram = p.ramTotalMb, free = 98_311_221_248;
  const localState = !a.localModel ? 'none' : a.benchmarking ? 'benchmarking' : a.localSleeping ? 'sleeping' : !a.enabled || !a.runtimeInstalled ? 'stopped'
    : a.loadingUntil > now() ? 'loading' : 'ready';
  const speed = a.benchmark ? Math.max(a.benchmark.cpu?.tg || 0, a.benchmark.gpu?.tg || 0) : null;
  let recommended = null;
  const cat = AI_CATALOG.map(m => {
    const fit = m.bytes > free ? 'no-space' : m.ramMb < ram * 0.55 ? 'fits' : m.ramMb < ram * 0.75 ? 'tight' : 'too-big';
    const wps = speed ? round1(speed * 1117320736 / m.bytes * 0.75) : null;
    const out = {id: m.id, name: m.name, bytes: m.bytes, ramMb: m.ramMb, note: m.note, file: m.file, license: m.license || '', optIn: !!m.optIn, downloaded: a.files.some(x => x.file === m.file),
      fit, recommended: false, reason: fit === 'fits' ? (wps ? `about ${wps.toFixed(1)} words/s on this phone` : 'fits in memory') : fit === 'tight' ? 'leaves little memory for other apps' : 'needs more memory than this phone has',
      wordsPerSecond: wps};
    if (m.optIn) out.reason = 'Optional model: download only if you choose; never recommended automatically';
    return out;
  });
  recommended = cat.filter(c => !c.optIn && c.fit === 'fits' && (c.wordsPerSecond ?? 10) >= 8).sort((x, y) => y.bytes - x.bytes)[0];
  if (recommended) { recommended.recommended = true; recommended.reason = 'The best model this phone runs comfortably and quickly enough'; }
  return {
    enabled: a.enabled, running: a.enabled, port: 8090, key: a.key, ips: p.ips, ramTotalMb: ram, cores: p.metrics.cores,
    localSupported: a.localSupported, runtimeInstalled: a.runtimeInstalled, runtimeOutdated: a.runtimeOutdated, runtimeBytes: a.runtimeBytes,
    runtimeAbi: 'arm64-v8a', device: a.device, devices: a.runtimeInstalled ? a.devices : [], benchmark: a.benchmark,
    localModel: a.localModel, localState, localError: localState === 'loading' ? 'Loading model' : null,
    localSleeping: !!a.localSleeping, localSleepReason: a.localSleepReason || '', localSleepSince: a.localSleepSince || 0,
    localDaemonState: a.localSleeping ? 'sleeping' : localState === 'ready' ? 'running' : 'stopped',
    localModelBytes: a.localModel ? (a.files.find(x => x.file === a.localModel)?.bytes || 0) : 0,
    hibernateMinutes: a.hibernateMinutes ?? 10,
    contextSize: a.contextSize, threads: a.threads, effectiveThreads: a.threads || 4, fallback: a.fallback, routingMode: a.routingMode || 'MANUAL',
    modelsDir: a.modelsDir, modelsFree: free,
    modelsDirs: [{path: null, label: 'Inside the app'}, {path: '/storage/7A1B-22F0/Android/data/dev.phoneserver/files/models', label: 'SD card'}],
    files: a.files, catalog: cat, download: a.download, providers: a.providers,
    providerPresets: a.providerPresets || [], models: aiModels(p),
    chain: a.chain || '{}', tasks: ['default', 'chat', 'brief', 'coding'],
  };
}

function routinesJson(p) {
  return {routines: p.routines.map(r => ({...r, nextRun: nextRun(r.schedule), running: p.routineRunning === r.id})), settings: p.routineSettings};
}
function notifyJson(p) {
  const n = p.notifications, at = m => m || ['ntfy', 'telegram'];
  const sev = {'server.started': 'info', 'job.done': 'info', 'job.failed': 'critical', 'updates.available': 'warning', 'battery.low': 'warning', 'disk.low': 'warning', 'module.down': 'warning'};
  return {
    enabled: n.enabled, minSeverity: n.minSeverity, quiet: n.quiet, quietStart: n.quietStart, quietEnd: n.quietEnd,
    cooldownMinutes: n.cooldownMinutes,
    webhook: n.webhook || '',
    digest: n.digest || '',
    events: Object.entries(n.events).map(([id, on]) => ({id, severity: sev[id] || 'info', on, channels: at(n.routes?.[id])})),
    channels: {ntfy: !!p.routineSettings?.ntfy?.topic, telegram: !!p.routineSettings?.telegram?.hasToken && !!p.routineSettings?.telegram?.chat},
    unread: n.history.filter(h => !h.read).length,
    history: n.history,
  };
}
function nextRun(s) {
  if (s.type === 'interval') return now() + (s.hours || 3) * 3600_000 - (now() % ((s.hours || 3) * 3600_000));
  const [h, m] = String(s.time || '08:00').split(':').map(Number);
  const t = new Date(); t.setHours(h, m, 0, 0);
  if (t.getTime() <= now()) t.setDate(t.getDate() + 1);
  if (s.type === 'weekdays') while ([0, 6].includes(t.getDay())) t.setDate(t.getDate() + 1);
  return t.getTime();
}

function wolJson(p) {
  return {devices: p.wol.map(x => ({...x, ...(x.host ? {online: x.host.endsWith('.40') ? Math.random() < 0.9 : x.host.endsWith('.10')} : {})})),
    broadcasts: ['192.168.1.255']};
}

function networkJson(p) {
  const n = p.network;
  return {
    enabled: n.enabled,
    interfaces: [{name: 'lo', addresses: ['::1/128', '127.0.0.1/8']}, {name: 'wlan0', addresses: [`fe80::a8b3:${p.id.length}ff:fe21:9c4d/64`, ...p.ips.map(ip => ip + '/24')]},
      {name: 'rmnet_data2', addresses: ['10.140.22.9/30']}],
    ssid: p.variant === 'self' ? 'Home WiFi 5G' : 'Home WiFi', gateway: ['192.168.1.1'], dns: ['192.168.1.1', '1.1.1.1'],
    metrics: sampleMetrics(p),
    discovery: {running: n.discovery.running, devices: n.discovery.devices.map(x => ({ip: x.ip, name: x.name, sources: x.sources, ports: x.ports, lastSeen: x.lastSeen, found: x.lastSeen >= n.discovery.started}))},
    jobs: Object.values(n.jobs).sort((a, b) => a.kind.localeCompare(b.kind)).map(j => ({kind: j.kind, running: j.running, cancelled: j.cancelled,
      output: j.output, result: j.result ?? null, error: j.error, tcpFallback: j.tcpFallback})),
  };
}

function cameraJson(p) {
  const c = p.camera;
  return {armed: c.armed, busy: c.busy, recording: c.recording, selected: c.live ? null : c.selected, torch: c.torch, live: c.live,
    monitor: {id: c.monitor.id, recording: c.monitor.recording, width: c.monitor.id ? 640 : 0, height: c.monitor.id ? 480 : 0, fpsMin: c.monitor.id ? 5 : 0, fpsMax: c.monitor.id ? 30 : 0},
    error: c.error, microphone: {running: c.mic.running, recording: c.mic.recording, error: c.mic.error}};
}
function cameraState(p) {
  const c = p.camera;
  return {...cameraJson(p), cameras: c.cameras.map(x => ({...x, settings: c.settings[x.id]})),
    storage: {quotaMb: c.quotaMb, usedBytes: c.files.reduce((s, x) => s + x.bytes, 0), freeBytes: 218 * 1024 * 1024 * 1024},
    files: [...c.files].sort((a, b) => b.name.localeCompare(a.name)).slice(0, 100)};
}

function updateJson(p) {
  const u = p.update;
  return {version: p.version, versionCode: 10015, latest: u.latest, releases: u.releases || [], available: !!u.latest && u.latest.version !== p.version && newer(u.latest.version, p.version),
    checkError: null, checkedAt: u.checkedAt, state: u.state, ready: u.state === 'ready', error: u.error, done: u.done, total: u.total, allowed: true, silent: false};
}
const newer = (a, b) => { const x = a.split('-')[0].split('.').map(Number), y = b.split('-')[0].split('.').map(Number); const n = Math.max(x.length, y.length); for (let i = 0; i < n; i++) if ((x[i] || 0) !== (y[i] || 0)) return (x[i] || 0) > (y[i] || 0); return false; };
const UPDATE_PREFS_DEFAULTS = {channel: 'stable', checkEveryHours: 6, notify: true, autoDownload: false, autoInstall: false, checkOnStart: true, checkOnWifi: true, wifiOnly: true, allowMeteredDownload: false, keepApk: true, sound: true};
function updatePrefsJson(p) {
  const d = p.updatePrefs || UPDATE_PREFS_DEFAULTS;
  return {...d, intervals: [0, 1, 3, 6, 12, 24], recommended: UPDATE_PREFS_DEFAULTS};
}

/** GET /api/diagnostics shape: live sections with the same tones as DiagnosticsCore.kt. */
function diagnosticsJson(p) {
  const worst = tones => tones.includes('bad') ? 'bad' : tones.includes('warn') ? 'warn' : 'ok';
  const daemons = services(p).map(d => ({name: d.name, state: d.state}));
  const running = daemons.filter(d => d.state === 'running').length;
  const servicesTone = !daemons.length ? 'warn' : daemons.every(d => d.state === 'running') ? 'ok' : 'warn';
  const ts = p.core.tailscale ? (p.tailscale.loggedOut ? {state: 'NeedsLogin'} : {state: 'Running', dnsName: `${p.tailscale.hostname}.tail1234.ts.net`, peers: 5, peersOnline: 3, warnings: [], error: null}) : {state: 'Stopped'};
  const networkTone = ts.state === 'Running' && !(ts.warnings || []).length ? 'ok' : 'warn';
  const storageTone = p.storageTotalMb <= 0 ? 'warn' : p.storageFreeMb / p.storageTotalMb < 0.05 ? 'bad' : p.storageFreeMb / p.storageTotalMb < 0.10 ? 'warn' : 'ok';
  const u = updateJson(p);
  const updatesTone = u.available || u.cleanInstallRequired || u.checkError ? 'warn' : 'ok';
  const sections = [
    {id: 'services', tone: servicesTone, fields: {total: daemons.length, running, serverRunning: true, daemons}},
    {id: 'network', tone: networkTone, fields: {enabled: p.core.tailscale, state: ts.state, dnsName: ts.dnsName || '', peers: ts.peers || 0, peersOnline: ts.peersOnline || 0, dnsPort: 1053, warnings: (ts.warnings || []).length, error: ts.error || ''}},
    {id: 'storage', tone: storageTone, fields: {freeMb: p.storageFreeMb, totalMb: p.storageTotalMb, freePercent: p.storageTotalMb > 0 ? p.storageFreeMb * 100 / p.storageTotalMb : 0, dataDirMb: 12}},
    {id: 'updates', tone: updatesTone, fields: {version: p.version, latest: u.latest?.version || '', available: u.available, cleanInstallRequired: !!u.cleanInstallRequired, state: u.state, checkError: u.checkError || '', checkedAt: u.checkedAt}},
    {id: 'permissions', tone: 'warn', fields: {done: 4, total: 6, complete: false, next: 'SHIZUKU', steps: []}},
  ];
  return {status: worst(sections.map(s => s.tone)), generatedAt: Date.now(), version: p.version, model: p.model, android: p.android, sections};
}

/** GET /api/services-protection shape: {services, required}. The password hash never leaves the phone. */
function servicesProtectionJson(p) {
  const services = [...(p.servicesProtection?.services || [])].sort();
  return {services, required: services.length > 0};
}

// ---- Media: a moving test pattern (PNG) and a tone (WAV), made without dependencies -------------
const CRC = new Int32Array(256).map((_, n) => { let c = n; for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1; return c; });
function crc32(buf) { let c = -1; for (const b of buf) c = CRC[(c ^ b) & 0xff] ^ (c >>> 8); return (c ^ -1) >>> 0; }
function chunk(type, data) {
  const len = Buffer.alloc(4); len.writeUInt32BE(data.length);
  const td = Buffer.concat([Buffer.from(type, 'ascii'), data]);
  const crc = Buffer.alloc(4); crc.writeUInt32BE(crc32(td));
  return Buffer.concat([len, td, crc]);
}
// 5x7 digits for the frame counter
const DIGITS = ['01110100011001110101110011000101110', '00100011000010000100001000010001110', '01110100010000100010001000100011111', '11111000100010000010000011000101110',
  '00010001100101010010111110001000010', '11111100001111000001000011000101110', '00110010001000011110100011000101110', '11111000010001000100010000100001000',
  '01110100011000101110100011000101110', '01110100011000101111000010001001100'];
/** A 320x240 PNG test card; [seq] moves the bar and is printed in the corner, [hue] tints it per camera. */
function frame(seq, hue = 0, w = 320, h = 240) {
  const raw = Buffer.alloc((w * 3 + 1) * h);
  const bar = (seq * 7) % w;
  const text = String(seq);
  for (let y = 0; y < h; y++) {
    const row = y * (w * 3 + 1);
    raw[row] = 0;
    for (let x = 0; x < w; x++) {
      let r = 30 + Math.round(90 * x / w), g = 40 + Math.round(80 * y / h), b = 90 + hue;
      if (Math.abs(x - bar) < 6) { r = 240; g = 240; b = 240; }
      if ((x % 40 === 0) || (y % 40 === 0)) { r += 25; g += 25; b += 25; }
      // frame number at (10,10), 3x scale
      const tx = Math.floor((x - 10) / 3), ty = Math.floor((y - 10) / 3);
      if (ty >= 0 && ty < 7 && tx >= 0 && tx < text.length * 6) {
        const di = Math.floor(tx / 6), cx = tx % 6;
        if (cx < 5 && DIGITS[+text[di]][ty * 5 + cx] === '1') { r = 255; g = 220; b = 60; }
      }
      const o = row + 1 + x * 3;
      raw[o] = Math.min(255, r); raw[o + 1] = Math.min(255, g); raw[o + 2] = Math.min(255, b);
    }
  }
  const ihdr = Buffer.alloc(13);
  ihdr.writeUInt32BE(w, 0); ihdr.writeUInt32BE(h, 4); ihdr[8] = 8; ihdr[9] = 2; ihdr[10] = 0; ihdr[11] = 0; ihdr[12] = 0;
  return Buffer.concat([Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]), chunk('IHDR', ihdr), chunk('IDAT', zlib.deflateSync(raw, {level: 1})), chunk('IEND', Buffer.alloc(0))]);
}
/** 16-bit mono PCM: a quiet two-tone chime, [offset] samples in. */
function pcm(samples, offset = 0, rate = 16000) {
  const b = Buffer.alloc(samples * 2);
  for (let i = 0; i < samples; i++) {
    const t = (offset + i) / rate, f0 = Math.floor(t) % 2 ? 660 : 440;
    b.writeInt16LE(Math.round(Math.sin(2 * Math.PI * f0 * t) * 2500 * (1 - (t % 1) * 0.8)), i * 2);
  }
  return b;
}
function wav(seconds = 2, rate = 16000) {
  const data = pcm(seconds * rate, 0, rate), h = Buffer.alloc(44);
  h.write('RIFF', 0); h.writeUInt32LE(36 + data.length, 4); h.write('WAVEfmt ', 8); h.writeUInt32LE(16, 16); h.writeUInt16LE(1, 20); h.writeUInt16LE(1, 22);
  h.writeUInt32LE(rate, 24); h.writeUInt32LE(rate * 2, 28); h.writeUInt16LE(2, 32); h.writeUInt16LE(16, 34); h.write('data', 36); h.writeUInt32LE(data.length, 40);
  return Buffer.concat([h, data]);
}

/** The phones: this one plus a cluster of two others (one online, one offline). */
function createCluster() {
  const self = createPhone({id: 'p7c1e0a2b9d4', name: 'Pixel 8 Pro', model: 'Google Pixel 8 Pro', ips: ['192.168.1.5'], variant: 'self'});
  const den = createPhone({id: 'q3f8d2c6e1a7', name: 'Den phone', model: 'Samsung SM-G991B', ips: ['192.168.1.31'], variant: 'member', android: '14', ramTotalMb: 7_680});
  const garage = createPhone({id: 'r9b4a7e3c2f5', name: 'Garage cam', model: 'Xiaomi Redmi Note 10', ips: ['192.168.1.44'], variant: 'member', online: false, android: '13', ramTotalMb: 3_840});
  den.version = VERSION;
  garage.version = '0.9.3';
  return {
    self, members: [den, garage],
    outgoing: null, discovering: false, discovered: [],
    pending: [],
    updateRollout: null,
  };
}

// ---- MacroPads look fixtures --------------------------------------------------------------------------------------
/** Uploaded-asset ids the starter deck refers to, and a tiny wallpaper (a PNG test card) the mock serves for them. */
const MACRO_ASSET_IDS = {wallpaper: 'a-0ba11e7500000001'};
function macroAssets() {
  return new Map([[MACRO_ASSET_IDS.wallpaper, {id: MACRO_ASSET_IDS.wallpaper, kind: 'image', name: 'wallpaper.png', mime: 'image/png', data: frame(0, 70, 640, 360)}]]);
}
/** Looks on the starter deck: a gradient deck look, and a streaming profile with a blurred, dimmed picture and glowing keys. */
function macroLooks() {
  return {
    deck: {theme: 'studio', bg: {type: 'gradient', colors: ['#1B2230', '#0E121A'], angle: 180}, font: {family: 'system', weight: 500}, key: {radius: 20, gap: 6, border: 1, gradient: true, shadow: 30}, icon: {size: 30}},
    streaming: {bg: {type: 'image', image: MACRO_ASSET_IDS.wallpaper, blur: 6, dim: 35}, font: {family: 'mono', weight: 700, upper: true, scale: 90}, key: {radius: 30, gap: 10, border: 2, borderColor: '#FFFFFF', glow: 40, gradient: false}, icon: {size: 34, tint: '#FFFFFF'}},
  };
}

/**
 * The cluster quick-action catalog, mirroring ClusterCommandsCore.kt so the dashboard's control
 * center can be exercised against the mock exactly like against a real phone.
 */
function clusterCommands() {
  const A = (id, category, risk, extra = {}) => ({id, category, risk, elevated: !!extra.shell, dryRun: extra.shell ? `shizuku shell: ${extra.shell} (timeout ${extra.timeoutMs / 1000}s)` : `${extra.method || 'GET'} ${extra.path || ''}`.trim(), method: extra.method || 'GET', path: extra.path || '', shell: extra.shell || null, timeoutMs: extra.timeoutMs || 20000});
  const actions = [
    A('restart-server', 'system', 'medium', {method: 'POST', path: '/api/server/restart'}),
    A('check-app-updates', 'system', 'low', {path: '/api/update'}),
    A('check-module-updates', 'services', 'low', {method: 'POST', path: '/api/modules/check-updates'}),
    A('update-all-modules', 'services', 'medium', {method: 'POST', path: '/api/modules/update-all'}),
    A('backup-now', 'services', 'medium', {method: 'POST', path: '/api/backup/prepare'}),
    A('adguard-dns', 'network', 'low', {path: '/api/adguard/tls'}),
    A('status', 'diagnostics', 'low', {path: '/api/status'}),
    A('services', 'diagnostics', 'low', {path: '/api/services'}),
    A('job', 'diagnostics', 'low', {path: '/api/job'}),
    A('audit-log', 'security', 'low', {path: '/api/mcp/audit'}),
    A('shizuku-status', 'device', 'low', {path: '/api/shizuku'}),
    A('power-saver', 'device', 'medium', {method: 'POST', path: '/api/power/apply'}),
    A('reboot', 'device', 'high', {shell: 'svc power reboot', timeoutMs: 15000}),
    A('ha-status', 'cluster', 'low', {path: '/api/ha'}),
    A('discover', 'cluster', 'low', {method: 'POST', path: '/api/cluster/discover'}),
  ];
  return {actions, categories: ['system', 'services', 'network', 'diagnostics', 'security', 'device', 'cluster']};
}

module.exports = {
  MACRO_ASSET_IDS, macroAssets, macroLooks, clusterCommands,
  ASSETS, VERSION, CORE, AI_CATALOG, now, rand, pick, hex, clamp,
  createPhone, createCluster, startJob, installLines, bump, walk, treeSize,
  status, moduleSummary, services, serviceList, daemon, modules, job, deploys, deployJson, settings, logs, tailscaleJson,
  aiJson, aiModels, aiAlias, routinesJson, notifyJson, nextRun, wolJson, networkJson, cameraJson, cameraState, updateJson, updatePrefsJson, servicesProtectionJson, diagnosticsJson,
  frame, pcm, wav, crc32, serviceNames,
};

