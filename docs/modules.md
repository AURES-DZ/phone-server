# Modules index

Canonical module inventory lives in [MODULES-INVENTORY.md](MODULES-INVENTORY.md)
(generated from the catalog in `app/src/main/assets/apps.json`: 29 entries) and
in the live dashboard Modules pages (Installed / Available / Running / Stopped /
Needs Attention), which derive state from the same backend contract
(`ServiceControlCore` + supervisor daemons). This file exists so README and
website links resolve; use the inventory above for the per-module detail
(ports, storage, prerequisites, connection endpoints).
