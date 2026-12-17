# Research Cycle 47 - 2026-12-17T23:30:00
Project: phone-server

## Rapid Scan (Developer Productivity/IDE/Editor focus - fresh area)
- Neovim 0.10 (LSP, Treesitter, Lua, Remote, UI, Snacks)
- VS Code Server (code-server, tunnel, extensions, settings sync, web)
- Zed Editor (GPU UI, CRDT collaboration, Rust, LSP, AI)
- Helix Editor (Modal, Treesitter, LSP, no config, multiple cursors)
- Lapce (Rust, GPU, LSP, plugin WASM, Rope, Floem)
- Kakoune (Modal, selections, Unix philosophy, client-server)
- Micro (Terminal, mouse, Lua, plugins, simple, no deps)
- Amp (Rust, AI-native, collaboration, Ghost, GPU)

## Discovered Features
1. **Neovim 0.10** - Native LSP client, incremental parsing, Lua config, snacks picker
2. **VS Code Server** - Browser IDE, extensions, settings sync, tunnel, web access
3. **Zed Editor** - GPU-accelerated UI, CRDT real-time collab, Rust, AI assistant
4. **Helix Editor** - Modal, Treesitter+LSP built-in, zero-config, multiple selections
5. **Lapce** - Rust, GPU rendering, LSP, WASM plugin system, Floem UI
6. **Kakoune** - Modal, multiple selections, Unix pipe composition
7. **Micro** - Terminal editor, mouse support, Lua plugins, simple
8. **Amp** - Rust, AI-native completion, real-time collaboration, Ghost

## Assessment
| Feature | What it Solves | Integration Cost | Risk | Decision |
|---------|---------------|------------------|------|----------|
| Neovim 0.10 | Terminal IDE, extensible | Low (package) | None | ADOPT - default terminal editor |
| VS Code Server | Browser-based full IDE | Medium (service) | Low | ADOPT - web dashboard integration |
| Zed Editor | GPU UI, collaboration | High (GPU) | Medium | DEFER - desktop |
| Helix Editor | Zero-config modal editor | Low (binary) | None | ADOPT - alternative to vim |
| Lapce | Modern Rust IDE | Medium (deps) | Medium | DEFER - early |
| Kakoune | Selection-based editing | Low (binary) | None | ARCHIVED - niche |
| Micro | Simple terminal editor | Low (binary) | None | ADOPT - fallback editor |
| Amp | AI-native collaboration | High (AI) | High | DEFER - 1.2 |

## Adopted (4): Neovim 0.10, VS Code Server, Helix Editor, Micro
## Deferred (3): Zed (desktop), Lapce (early), Amp (1.2)
## Archived (1): Kakoune (niche)

## Specs for Implementation
- Neovim config: specs/neovim-config.md
- VS Code Server: specs/vscode-server.md
- Helix Editor: specs/helix-editor.md
- Micro fallback: specs/micro-editor.md
