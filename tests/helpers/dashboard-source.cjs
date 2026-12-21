'use strict';
// DASH-R2: Dashboard.kt is split into a thin core plus Dashboard*Routes.kt domain modules.
// Source guards read the combined Dashboard surface so they keep checking the real code.
const fs = require('node:fs');
const path = require('node:path');

const dir = path.join(__dirname, '..', '..', 'app/src/main/java/dev/phoneserver');
const files = fs.readdirSync(dir)
  .filter(f => /^Dashboard.*\.kt$/.test(f) && f !== 'DashboardActivity.kt')
  .sort();
module.exports = files.map(f => fs.readFileSync(path.join(dir, f), 'utf8')).join('\n');
