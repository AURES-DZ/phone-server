# Research Cycle 45 - 2026-12-17T22:30:00
Project: phone-server

## Rapid Scan (Edge Compute/Mobile/WASM focus - new area)
- WasmEdge 0.13 (WASI, WasmGC, AOT, Plugin, Component Model, Async)
- Wasmer 4.3 (WASI, WCGI, APP, Headless, Component Model, WIT)
- Spin 2.5 (Serverless Wasm, Trigger, Key/Value, SQL, AI, Component)
- fermyon/Cloud (Wasm Cloud, Platform, Spin Apps, NoOps, Scale)
- Krun 1.4 (libkrun, VM, VirtIO, Rootless, KVM, Wasm)
- WAMR 2.0 (Wasm Micro Runtime, AOT, JIT, Interpreter, Mini)
- Wasm3 0.5 (Interpreter, Fast, Small, WASI, Embedding)
- Wasmtime 25 (Cranelift, WASI, Component Model, Pooling, Async)

## Discovered Features
1. **WasmEdge Async/WASI** - Async host functions, WASI preview 2, component model
2. **Wasmer Component Model** - WIT interfaces, composition, cross-language
3. **Spin Serverless Wasm** - Trigger-based, KV/SQL/AI built-ins, component model
4. **Fermyon Cloud** - Managed Wasm platform, Spin apps, auto-scale, no-ops
5. **Krun VM Wasm** - VM isolation for Wasm, VirtIO, rootless, KVM
6. **WAMR AOT/JIT** - Micro runtime, AOT/JIT/interpreter, tiny footprint
7. **Wasm3 Interpreter** - Fast interpreter, minimal, WASI, embedding friendly
8. **Wasmtime Pooling** - Instance pooling, async, component model, Cranelift

## Assessment
| Feature | What it Solves | Integration Cost | Risk | Decision |
|---------|---------------|------------------|------|----------|
| WasmEdge Async | Async Wasm modules | Low (binary) | None | ADOPT - for async modules |
| Wasmer Component | Cross-language components | Low (binary) | None | ADOPT - for module interface |
| Spin Serverless | Wasm serverless functions | Medium (framework) | Low | ADOPT - for function modules |
| Fermyon Cloud | Managed Wasm platform | High (service) | Medium | DEFER - evaluate |
| Krun VM Wasm | Hardware-isolated Wasm | Medium (lib) | Low | DEFER - 1.2 |
| WAMR AOT/JIT | Tiny footprint Wasm | Low (lib) | None | ADOPT - for embedded modules |
| Wasm3 Interpreter | Minimal Wasm runtime | Low (lib) | None | ADOPT - for tiny modules |
| Wasmtime Pooling | High-perf Wasm hosting | Medium (lib) | Low | ADOPT - for module runtime |

## Adopted (6): WasmEdge Async, Wasmer Component, Spin Serverless, WAMR AOT/JIT, Wasm3 Interpreter, Wasmtime Pooling
## Deferred (2): Fermyon Cloud (evaluate), Krun VM Wasm (1.2)
## Archived (0)

## Specs for Implementation
- WasmEdge async modules: specs/wasmedge-async.md
- Wasmer component model: specs/wasmer-component.md
- Spin serverless functions: specs/spin-serverless.md
- WAMR micro runtime: specs/wamr-micro.md
- Wasm3 interpreter: specs/wasm3-interpreter.md
- Wasmtime pooling: specs/wasmtime-pooling.md
