'use strict';

// Shared helper for loading dashboard CSS from both inline <style> blocks
// and the extracted dashboard.css file (Phase E step 1).
// Tests should use this instead of parsing <style> blocks directly.

const {readFileSync} = require('node:fs');
const {join} = require('node:path');

const ROOT = join(__dirname, '..', '..');
const ASSETS = join(ROOT, 'app/src/main/assets');

/**
 * Load CSS text from a surface file (HTML with inline <style> blocks, or .css file).
 * @param {string} file - Relative path from ASSETS (e.g., 'dashboard.html', 'dashboard.css', 'shares.html')
 * @returns {string} Concatenated CSS text
 */
function loadCss(file) {
  const path = join(ASSETS, file);
  const content = readFileSync(path, 'utf8');

  if (file.endsWith('.css')) {
    return content;
  }

  // HTML file: extract <style> blocks
  const blocks = [...content.matchAll(/<style[^>]*>([\s\S]*?)<\/style>/gi)].map(m => m[1]);
  return blocks.join('\n');
}

/**
 * Load and parse CSS rules from a surface file.
 * @param {string} file - Relative path from ASSETS
 * @returns {Array} Array of parsed rule objects (from parseRules)
 */
function loadCssRules(file) {
  const css = loadCss(file);
  const {parseRules} = require('./css-parse.cjs');
  return parseRules(css).rules;
}

/**
 * Load tokens from a surface file (dashboard.html or dashboard.css).
 * Returns all properties needed by token-parity tests.
 * @param {string} file - Relative path from ASSETS
 * @returns {Object}
 */
function loadTokens(file) {
  const path = join(ASSETS, file);
  const html = readFileSync(path, 'utf8');

  // For dashboard.html, also load the extracted dashboard.css
  let css = loadCss(file);
  if (file === 'dashboard.html') {
    const dashboardCssPath = join(ASSETS, 'dashboard.css');
    const dashboardCss = readFileSync(dashboardCssPath, 'utf8');
    css = css + '\n' + dashboardCss;
  }
  const {parseRules} = require('./css-parse.cjs');
  const {text: cssText, rules} = parseRules(css);

  // Reuse the helper functions from token-parity
  function isTokenRule(rule) {
    return rule.decls.length > 0 &&
      rule.decls.every(d => d.name.startsWith('--') || d.name === 'color-scheme');
  }

  function isBareRoot(sel) { return sel === ':root'; }

  function skinOf(sel) {
    const m = /\[data-skin\s*=\s*["']([^"']+)["']\]/.exec(sel);
    return m ? m[1] : null;
  }

  function mergeInto(map, rule) {
    for (const d of rule.decls) if (d.name.startsWith('--')) map.set(d.name, d.value);
    return map;
  }

  const LIGHT_SKIN = 'ps-light';
  const DARK_SKIN = 'ps-dark';

  const defaultTokens = new Map();
  for (const r of rules) {
    if (r.media.length === 0 && r.selectors.some(isBareRoot)) mergeInto(defaultTokens, r);
  }

  const skinTokens = id => {
    const map = new Map();
    for (const r of rules) {
      if (r.media.length === 0 && r.selectors.some(s => skinOf(s) === id)) mergeInto(map, r);
    }
    return map;
  };

  const lightTokens = new Map([...defaultTokens, ...skinTokens(LIGHT_SKIN)]);

  const mediaDark = new Map();
  for (const r of rules) {
    if (r.media.some(m => /prefers-color-scheme:\s*dark/.test(m)) && r.selectors.some(isBareRoot)) mergeInto(mediaDark, r);
  }
  const skinDark = skinTokens(DARK_SKIN);
  const darkTokens = new Map([...mediaDark, ...skinDark]);

  const primarySkin = id => {
    const map = new Map();
    for (const r of rules) {
      if (r.media.length !== 0) continue;
      if (!r.selectors.some(s => skinOf(s) === id)) continue;
      if (!r.selectors.every(s => isBareRoot(s) || skinOf(s) === id)) continue;
      mergeInto(map, r);
    }
    return map;
  };

  // CSS text with token-definition bodies blanked: anything left is a
  // hardcoded value in a real rule, not a token definition.
  const outsideCss = (() => {
    const chars = [...cssText];
    for (const r of rules) {
      if (!isTokenRule(r)) continue;
      for (let i = r.bodyStart; i < r.bodyEnd; i++) chars[i] = ' ';
    }
    return chars.join('');
  })();

  const inlineStyles = [...html.replace(/<style[^>]*>[\s\S]*?<\/style>/gi, '').matchAll(/style\s*=\s*"([^"]*)"|style\s*=\s*'([^']*)'/g)]
    .map(m => m[1] ?? m[2]);

  return {
    file,
    html,
    rules,
    defaultTokens,
    lightTokens,
    darkTokens,
    primarySkin,
    mediaDark,
    skinDark,
    outsideCss,
    inlineStyles,
    css,
  };
}

module.exports = {loadCss, loadCssRules, loadTokens, ASSETS, ROOT};