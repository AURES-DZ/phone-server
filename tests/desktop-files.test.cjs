'use strict';
// DESKTOP2-R2: read-only Files via phone DesktopLink + desktop Rust proxy + UI card.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');

test('phone exposes read-only desktop files and download through FileBrowser safety checks', () => {
  const link = read('app/src/main/java/dev/phoneserver/DesktopLink.kt');
  assert.match(link, /"GET" to "\/desktop\/v1\/files" -> desktopFiles\(r\)/);
  assert.match(link, /"GET" to "\/desktop\/v1\/files\/download" -> desktopFileDownload\(r\)/);
  assert.match(link, /private fun desktopFiles\(r: Request\): Response/);
  assert.match(link, /private fun desktopFileDownload\(r: Request\): Response/);
  assert.match(link, /files\.handle\(r, emptyList\(\)\)/);
  assert.match(link, /files\.handle\(r, listOf\(root\)\)/);
  assert.match(link, /files\.handle\(r, listOf\(root, "download"\)\)/);
  assert.match(link, /"features", JSONArray\(listOf\("webcam", "macros", "cluster", "files"\)\)/);
  assert.match(link, /FileBrowser\(ctx, Paths\(ctx\)\)/);
  assert.doesNotMatch(link, /"PUT" to "\/desktop\/v1\/files|"DELETE" to "\/desktop\/v1\/files|"POST" to "\/desktop\/v1\/files/, 'desktop files stay read-only');
});

test('desktop proxy reads /api/files and streams /api/file without exposing the pairing token', () => {
  const app = read('desktop/src/app.rs');
  assert.match(app, /pub fn files\(&self, root: Option<&str>, path: Option<&str>\) -> Value/);
  assert.match(app, /pub fn file_download\(&self, root: &str, path: &str\) -> io::Result<http::Response>/);
  assert.match(app, /"\/desktop\/v1\/files"/);
  assert.match(app, /"\/desktop\/v1\/files\/download\?root=\{root\}&path=\{path\}"/);
  assert.match(app, /pub fn percent_encode\(/);
  assert.match(app, /pub fn percent_decode\(/);
  assert.match(app, /pub fn query_param\(/);
  const ui = read('desktop/src/ui.rs');
  assert.match(ui, /route == "\/api\/files"/);
  assert.match(ui, /route == "\/api\/file"/);
  assert.match(ui, /fn file_reply\(s: &mut TcpStream, app: &Arc<App>, query: &str\) -> io::Result<\(\)>/);
  assert.match(ui, /std::io::copy\(&mut r\.body, s\)\?/);
  assert.doesNotMatch(ui, /pairing token|bearer token/i, 'token never rendered to the page');
});

test('desktop UI shows a read-only Files card with roots, navigation and download links', () => {
  const ui = read('desktop/src/ui.html');
  for (const id of ['filesCard', 'filesRoot', 'filesStatus', 'filesList']) assert.ok(ui.includes(`id="${id}"`), id);
  assert.match(ui, /async function loadFiles\(\)/);
  assert.match(ui, /fetch\(url\)/, 'loads /api/files');
  assert.match(ui, /'\/api\/files'/);
  assert.match(ui, /'\/api\/file\?root='/);
  assert.match(ui, /encodeURIComponent\(filesRoot\)/);
  assert.match(ui, /location\(s\) available \(read-only\)/);
  assert.match(ui, /entries \(read-only\)/);
  assert.match(ui, /filesRoot'\)\.onchange/);
  assert.doesNotMatch(ui, /upload|delete file|rename folder/i, 'no write controls in the Files card');
  const doc = read('docs/desktop-protocol.md');
  assert.match(doc, /GET \/desktop\/v1\/files/);
  assert.match(doc, /GET \/desktop\/v1\/files\/download/);
  assert.match(read('docs/DESKTOP-PARITY-AUDIT.md'), /R2 read-only Files slice \(26 December 2026\)/);
});
