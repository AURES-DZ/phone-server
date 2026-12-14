// Unified Guides System — single schema for all guides, progress tracking, auto-completion checks
// Runs in the dashboard, same component on Android (WebView) and web

(() => {
  const $ = (sel, root = document) => root.querySelector(sel);
  const $$ = (sel, root = document) => [...root.querySelectorAll(sel)];
  const dt = (key, fb) => { const i18n = window.DashboardI18n; const v = i18n?.t(key); return v && v !== key ? v : fb; };
  const esc = s => String(s).replace(/[&<>"']/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));

  // Guide Schema:
  // {
  //   id: "setup-wifi",
  //   title: "guide.wifi.title",
  //   category: "network",
  //   why: "guide.wifi.why",
  //   requires: ["shizuku"], // or ["root"], ["device_admin"], []
  //   steps: [
  //     {
  //       id: "step1",
  //       title: "guide.wifi.step1.title",
  //       text: "guide.wifi.step1.text",
  //       action: { type: "open_settings", target: "wifi" }, // or "run_command", "open_page", "check_condition"
  //       check: { type: "wifi_enabled" }, // auto-completion check
  //       troubleshoot: "guide.wifi.step1.troubleshoot"
  //     }
  //   ],
  //   troubleshooting: "guide.wifi.troubleshooting"
  // }

  const GUIDES = {
    // Network guides
    "setup-wifi": {
      id: "setup-wifi",
      title: "guide.wifi.title",
      category: "network",
      why: "guide.wifi.why",
      requires: [],
      steps: [
        { id: "open", title: "guide.wifi.step1.title", text: "guide.wifi.step1.text", action: { type: "open_page", target: "network" }, check: { type: "page", target: "network" } },
        { id: "scan", title: "guide.wifi.step2.title", text: "guide.wifi.step2.text", action: { type: "run_command", cmd: "wifi_scan" }, check: { type: "wifi_connected" } },
        { id: "connect", title: "guide.wifi.step3.title", text: "guide.wifi.step3.text", action: { type: "open_settings", target: "wifi" }, check: { type: "wifi_connected" } },
      ],
      troubleshooting: "guide.wifi.troubleshooting"
    },
    "setup-tailscale": {
      id: "setup-tailscale",
      title: "guide.tailscale.title",
      category: "network",
      why: "guide.tailscale.why",
      requires: ["shizuku"],
      steps: [
        { id: "install", title: "guide.tailscale.step1.title", text: "guide.tailscale.step1.text", action: { type: "install_module", module: "tailscale" }, check: { type: "module_installed", module: "tailscale" } },
        { id: "auth", title: "guide.tailscale.step2.title", text: "guide.tailscale.step2.text", action: { type: "run_command", cmd: "tailscale_up" }, check: { type: "tailscale_connected" } },
      ],
      troubleshooting: "guide.tailscale.troubleshooting"
    },

    // HA guides
    "ha-cluster": {
      id: "ha-cluster",
      title: "guide.ha.cluster.title",
      category: "ha",
      why: "guide.ha.cluster.why",
      requires: ["shizuku"],
      steps: [
        { id: "enable", title: "guide.ha.cluster.step1.title", text: "guide.ha.cluster.step1.text", action: { type: "open_page", target: "cluster" }, check: { type: "page", target: "cluster" } },
        { id: "pair", title: "guide.ha.cluster.step2.title", text: "guide.ha.cluster.step2.text", action: { type: "run_command", cmd: "ha_pair" }, check: { type: "ha_paired" } },
        { id: "verify", title: "guide.ha.cluster.step3.title", text: "guide.ha.cluster.step3.text", action: { type: "run_command", cmd: "ha_status" }, check: { type: "ha_healthy" } },
      ],
      troubleshooting: "guide.ha.cluster.troubleshooting"
    },
    "ha-failover": {
      id: "ha-failover",
      title: "guide.ha.failover.title",
      category: "ha",
      why: "guide.ha.failover.why",
      requires: ["shizuku"],
      steps: [
        { id: "test", title: "guide.ha.failover.step1.title", text: "guide.ha.failover.step1.text", action: { type: "run_command", cmd: "ha_test_failover" }, check: { type: "ha_failover_ok" } },
      ],
      troubleshooting: "guide.ha.failover.troubleshooting"
    },

    // Direct Share guides
    "share-basics": {
      id: "share-basics",
      title: "guide.share.basics.title",
      category: "share",
      why: "guide.share.basics.why",
      requires: [],
      steps: [
        { id: "open", title: "guide.share.basics.step1.title", text: "guide.share.basics.step1.text", action: { type: "open_page", target: "shares" }, check: { type: "page", target: "shares" } },
        { id: "select", title: "guide.share.basics.step2.title", text: "guide.share.basics.step2.text", action: { type: "none" }, check: { type: "files_selected" } },
        { id: "connect", title: "guide.share.basics.step3.title", text: "guide.share.basics.step3.text", action: { type: "none" }, check: { type: "peer_connected" } },
        { id: "transfer", title: "guide.share.basics.step4.title", text: "guide.share.basics.step4.text", action: { type: "none" }, check: { type: "transfer_complete" } },
      ],
      troubleshooting: "guide.share.basics.troubleshooting"
    },

    // Phone Control guides
    "phone-battery": {
      id: "phone-battery",
      title: "guide.phone.battery.title",
      category: "phone",
      why: "guide.phone.battery.why",
      requires: [],
      steps: [
        { id: "open", title: "guide.phone.battery.step1.title", text: "guide.phone.battery.step1.text", action: { type: "open_page", target: "phone" }, check: { type: "page", target: "phone" } },
        { id: "exempt", title: "guide.phone.battery.step2.title", text: "guide.phone.battery.step2.text", action: { type: "run_command", cmd: "battery_exempt" }, check: { type: "battery_exempt" } },
        { id: "profile", title: "guide.phone.battery.step3.title", text: "guide.phone.battery.step3.text", action: { type: "run_command", cmd: "power_profile_balanced" }, check: { type: "profile_applied" } },
      ],
      troubleshooting: "guide.phone.battery.troubleshooting"
    },
    "phone-shizuku": {
      id: "phone-shizuku",
      title: "guide.phone.shizuku.title",
      category: "phone",
      why: "guide.phone.shizuku.why",
      requires: [],
      steps: [
        { id: "install", title: "guide.phone.shizuku.step1.title", text: "guide.phone.shizuku.step1.text", action: { type: "open_url", url: "https://shizuku.rikka.app/download/" }, check: { type: "shizuku_installed" } },
        { id: "start", title: "guide.phone.shizuku.step2.title", text: "guide.phone.shizuku.step2.text", action: { type: "run_command", cmd: "shizuku_start" }, check: { type: "shizuku_running" } },
        { id: "grant", title: "guide.phone.shizuku.step3.title", text: "guide.phone.shizuku.step3.text", action: { type: "run_command", cmd: "shizuku_grant" }, check: { type: "shizuku_granted" } },
      ],
      troubleshooting: "guide.phone.shizuku.troubleshooting"
    },

    // Module guides
    "install-module": {
      id: "install-module",
      title: "guide.module.install.title",
      category: "modules",
      why: "guide.module.install.why",
      requires: [],
      steps: [
        { id: "open", title: "guide.module.install.step1.title", text: "guide.module.install.step1.text", action: { type: "open_page", target: "modules" }, check: { type: "page", target: "modules" } },
        { id: "search", title: "guide.module.install.step2.title", text: "guide.module.install.step2.text", action: { type: "none" }, check: { type: "module_found" } },
        { id: "install", title: "guide.module.install.step3.title", text: "guide.module.install.step3.text", action: { type: "run_command", cmd: "install_module" }, check: { type: "module_installed" } },
      ],
      troubleshooting: "guide.module.install.troubleshooting"
    },

    // Backup guides
    "backup-create": {
      id: "backup-create",
      title: "guide.backup.create.title",
      category: "backup",
      why: "guide.backup.create.why",
      requires: [],
      steps: [
        { id: "open", title: "guide.backup.create.step1.title", text: "guide.backup.create.step1.text", action: { type: "open_page", target: "settings/backup" }, check: { type: "page", target: "settings/backup" } },
        { id: "create", title: "guide.backup.create.step2.title", text: "guide.backup.create.step2.text", action: { type: "run_command", cmd: "backup_create" }, check: { type: "backup_created" } },
        { id: "save", title: "guide.backup.create.step3.title", text: "guide.backup.create.step3.text", action: { type: "run_command", cmd: "backup_save" }, check: { type: "backup_saved" } },
      ],
      troubleshooting: "guide.backup.create.troubleshooting"
    },

    // AI guides
    "ai-setup": {
      id: "ai-setup",
      title: "guide.ai.setup.title",
      category: "ai",
      why: "guide.ai.setup.why",
      requires: [],
      steps: [
        { id: "open", title: "guide.ai.setup.step1.title", text: "guide.ai.setup.step1.text", action: { type: "open_page", target: "ai" }, check: { type: "page", target: "ai" } },
        { id: "provider", title: "guide.ai.setup.step2.title", text: "guide.ai.setup.step2.text", action: { type: "open_page", target: "ai" }, check: { type: "provider_configured" } },
        { id: "chat", title: "guide.ai.setup.step3.title", text: "guide.ai.setup.step3.text", action: { type: "run_command", cmd: "ai_chat_test" }, check: { type: "chat_works" } },
      ],
      troubleshooting: "guide.ai.setup.troubleshooting"
    },
    "mcp-setup": {
      id: "mcp-setup",
      title: "guide.mcp.setup.title",
      category: "mcp",
      why: "guide.mcp.setup.why",
      requires: [],
      steps: [
        { id: "open", title: "guide.mcp.setup.step1.title", text: "guide.mcp.setup.step1.text", action: { type: "open_page", target: "mcp" }, check: { type: "page", target: "mcp" } },
        { id: "token", title: "guide.mcp.setup.step2.title", text: "guide.mcp.setup.step2.text", action: { type: "run_command", cmd: "mcp_create_token" }, check: { type: "token_created" } },
        { id: "configure", title: "guide.mcp.setup.step3.title", text: "guide.mcp.setup.step3.text", action: { type: "none" }, check: { type: "mcp_configured" } },
      ],
      troubleshooting: "guide.mcp.setup.troubleshooting"
    },

    // Dock guides
    "dock-setup": {
      id: "dock-setup",
      title: "guide.dock.setup.title",
      category: "dock",
      why: "guide.dock.setup.why",
      requires: [],
      steps: [
        { id: "enable", title: "guide.dock.setup.step1.title", text: "guide.dock.setup.step1.text", action: { type: "run_command", cmd: "dock_enable" }, check: { type: "dock_enabled" } },
        { id: "layout", title: "guide.dock.setup.step2.title", text: "guide.dock.setup.step2.text", action: { type: "open_page", target: "settings/appearance" }, check: { type: "dock_layout_set" } },
      ],
      troubleshooting: "guide.dock.setup.troubleshooting"
    }
  };

  // Progress storage
  const STORAGE_KEY = 'hd.guideProgress';
  function loadProgress() { try { return JSON.parse(localStorage.getItem(STORAGE_KEY) || '{}'); } catch { return {}; } }
  function saveProgress(p) { localStorage.setItem(STORAGE_KEY, JSON.stringify(p)); }

  // Check functions
  const CHECKS = {
    page: (params) => location.hash.slice(1).split('/')[0] === params.target,
    wifi_connected: () => { /* would check actual wifi */ return false; },
    wifi_enabled: () => false,
    module_installed: (params) => { /* check module */ return false; },
    tailscale_connected: () => false,
    ha_paired: () => false,
    ha_healthy: () => false,
    ha_failover_ok: () => false,
    files_selected: () => false,
    peer_connected: () => false,
    transfer_complete: () => false,
    battery_exempt: () => false,
    profile_applied: () => false,
    shizuku_installed: () => false,
    shizuku_running: () => false,
    shizuku_granted: () => false,
    backup_created: () => false,
    backup_saved: () => false,
    provider_configured: () => false,
    chat_works: () => false,
    token_created: () => false,
    mcp_configured: () => false,
    dock_enabled: () => false,
    dock_layout_set: () => false,
    module_found: () => false,
  };

  // Action handlers
  const ACTIONS = {
    open_page: (params) => { location.hash = '#' + params.target; },
    open_url: (params) => { window.open(params.url, '_blank'); },
    open_settings: (params) => { /* Android intent */ },
    run_command: (params) => { runCommand(params.cmd); },
    install_module: (params) => { /* install module */ },
    none: () => {},
  };

  async function runCommand(cmd) {
    try { await fetch('/api/phone/device/' + cmd, { method: 'POST', headers: { 'X-PhoneServer-Request': '1' } }); } catch {}
  }

  // Guide renderer
  function renderGuide(guideId) {
    const guide = GUIDES[guideId];
    if (!guide) return;
    const progress = loadProgress()[guideId] || { step: 0, completed: false, started: Date.now() };

    const container = $('#guideBody');
    if (!container) return;

    const step = guide.steps[progress.step] || guide.steps[0];
    const completed = guide.steps.every((_, i) => (loadProgress()[guideId]?.completedSteps || []).includes(i));

    container.innerHTML = `
      <div class="guide-header">
        <h3>${dt(guide.title)}</h3>
        <div class="guide-progress">
          <div class="progress-bar" role="progressbar" aria-valuenow="${Math.round(100 * progress.step / guide.steps.length)}" aria-valuemin="0" aria-valuemax="100">
            <div class="progress-fill" style="width: ${100 * progress.step / guide.steps.length}%"></div>
          </div>
          <span class="progress-text">${dt('guide.step')} ${progress.step + 1} / ${guide.steps.length}</span>
        </div>
      </div>
      <div class="guide-content">
        ${guide.why ? `<p class="guide-why">${dt(guide.why)}</p>` : ''}
        <div class="guide-step">
          <h4>${dt(step.title)}</h4>
          <p>${dt(step.text)}</p>
          <div class="guide-actions">
            ${renderActionButton(step.action)}
            ${step.check ? `<button class="btn ghost sm" data-act="guideCheck" data-step="${progress.step}">${dt('guide.check')}</button>` : ''}
          </div>
        </div>
        ${guide.steps.map((s, i) => `
          <div class="guide-step-mini ${i < progress.step ? 'done' : i === progress.step ? 'current' : ''}" data-step="${i}">
            <span class="step-num">${i + 1}</span>
            <span class="step-title">${dt(s.title)}</span>
            <span class="step-status">${i < progress.step ? '✓' : i === progress.step ? '▶' : '○'}</span>
          </div>
        `).join('')}
      </div>
      ${guide.troubleshooting ? `<details class="guide-troubleshoot"><summary>${dt('guide.troubleshooting')}</summary><div class="troubleshoot-body">${dt(guide.troubleshooting)}</div></details>` : ''}
    `;

    // Auto-check
    if (step.check && CHECKS[step.check.type]) {
      setTimeout(() => {
        if (CHECKS[step.check.type](step.check)) {
          completeStep(guideId, progress.step);
        }
      }, 1000);
    }
  }

  function renderActionButton(action) {
    if (!action || action.type === 'none') return '';
    const label = action.type === 'open_page' ? 'guide.openPage' :
                  action.type === 'open_url' ? 'guide.openUrl' :
                  action.type === 'run_command' ? 'guide.runCommand' :
                  action.type === 'install_module' ? 'guide.install' : 'guide.next';
    return `<button class="btn primary" data-act="guideAction" data-action='${esc(JSON.stringify(action))}'>${dt(label)}</button>`;
  }

  function completeStep(guideId, stepIndex) {
    const p = loadProgress()[guideId] || { step: 0, completedSteps: [] };
    if (!p.completedSteps.includes(stepIndex)) {
      p.completedSteps = [...p.completedSteps, stepIndex].sort((a,b)=>a-b);
    }
    p.step = Math.max(p.step, stepIndex + 1);
    if (p.completedSteps.length >= GUIDES[guideId]?.steps.length) {
      p.completed = true;
      p.completedAt = Date.now();
    }
    saveProgress({ ...loadProgress(), [guideId]: p });
    renderGuide(guideId);
  }

  function prevStep(guideId) {
    const p = loadProgress()[guideId] || { step: 0 };
    if (p.step > 0) {
      p.step--;
      saveProgress({ ...loadProgress(), [guideId]: p });
      renderGuide(guideId);
    }
  }

  // Public API
  window.Guides = {
    list: () => Object.values(GUIDES),
    get: (id) => GUIDES[id],
    start: (id) => { const p = loadProgress(); p[id] = { step: 0, completedSteps: [] }; saveProgress(p); renderGuide(id); },
    render: renderGuide,
    next: (id) => { const p = loadProgress()[id]; if (p && p.step < (GUIDES[id]?.steps.length || 0) - 1) { p.step++; saveProgress({...loadProgress(), [id]: p}); renderGuide(id); } },
    prev: prevStep,
    completeStep,
    getProgress: (id) => loadProgress()[id],
    reset: (id) => { const p = loadProgress(); delete p[id]; saveProgress(p); }
  };

  // Delegated handlers
  document.addEventListener('click', e => {
    const actionBtn = e.target.closest('[data-act="guideAction"]');
    if (actionBtn) { const action = JSON.parse(actionBtn.dataset.action); ACTIONS[action.type]?.(action); }
    const checkBtn = e.target.closest('[data-act="guideCheck"]');
    if (checkBtn) { const guideId = new URLSearchParams(location.search).get('guide'); completeStep(guideId, +checkBtn.dataset.step); }
    const stepMini = e.target.closest('.guide-step-mini[data-step]');
    if (stepMini) { const guideId = new URLSearchParams(location.search).get('guide'); const p = loadProgress()[guideId] || { step: 0 }; p.step = +stepMini.dataset.step; saveProgress({...loadProgress(), [guideId]: p}); renderGuide(guideId); }
  });

  // Expose for Android WebView
  if (window.AndroidBridge) {
    window.AndroidBridge.setGuideAPI(window.Guides);
  }
})();