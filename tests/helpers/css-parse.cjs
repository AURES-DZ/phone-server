'use strict';

// Shared CSS parsing utilities for token-parity and other tests.
// Extracted from token-parity.test.cjs to be reusable.

function normalizeValue(value) {
  return String(value)
    .trim()
    .replace(/\s+/g, ' ')
    .replace(/,\s/g, ',')
    .replace(/\(\s/g, '(')
    .replace(/\s\)/g, ')')
    .toLowerCase()
    .replace(/#([0-9a-f]{3,8})(?![0-9a-f])/g, (m, h) => {
      if (h.length === 3 || h.length === 4) return '#' + [...h].map(c => c + c).join('');
      return '#' + h; // 6 or 8 digits: already canonical
    });
}

function findHexes(text) {
  return [...String(text).matchAll(/#(?:[0-9a-fA-F]{8}|[0-9a-fA-F]{6}|[0-9a-fA-F]{4}|[0-9a-fA-F]{3})(?![0-9a-zA-Z_-])/g)]
    .map(m => normalizeValue(m[0]));
}

function stripComments(css) {
  return css.replace(/\/\*[\s\S]*?\*\//g, '');
}

function blockEnd(text, open) {
  let depth = 0;
  for (let i = open; i < text.length; i++) {
    const ch = text[i];
    if (ch === '"' || ch === "'") {
      i++;
      while (i < text.length && text[i] !== ch) { if (text[i] === '\\') i++; i++; }
      continue;
    }
    if (ch === '{') depth++;
    else if (ch === '}' && --depth === 0) return i;
  }
  return text.length;
}

function parseDeclarations(body) {
  const decls = [];
  for (const part of body.split(';')) {
    const m = /^\s*(--[-\w]+|[a-z-]+)\s*:\s*([\s\S]+?)\s*$/.exec(part);
    if (m) decls.push({name: m[1], value: m[2]});
  }
  return decls;
}

function parseRules(css) {
  const text = stripComments(css);
  const rules = [];
  const walk = (start, end, media) => {
    let i = start;
    while (i < end) {
      while (i < end && /[\s;]/.test(text[i])) i++;
      if (i >= end) break;
      const brace = text.indexOf('{', i);
      const semi = text.indexOf(';', i);
      if (brace === -1 || brace >= end) break;
      if (semi !== -1 && semi < brace) { i = semi + 1; continue; }
      const prelude = text.slice(i, brace).trim();
      const close = blockEnd(text, brace);
      if (/^@media\b/i.test(prelude)) {
        walk(brace + 1, close, [...media, prelude]);
      } else if (!prelude.startsWith('@') && prelude) {
        const decls = parseDeclarations(text.slice(brace + 1, close));
        rules.push({
          selectorText: prelude,
          selectors: prelude.split(',').map(s => s.trim()).filter(Boolean),
          media,
          decls,
          bodyStart: brace + 1,
          bodyEnd: close,
        });
      }
      i = close + 1;
    }
  };
  walk(0, text.length, []);
  return {text, rules};
}

module.exports = {normalizeValue, findHexes, stripComments, blockEnd, parseDeclarations, parseRules};