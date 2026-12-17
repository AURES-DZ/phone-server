# Research Cycle 39 - 2026-12-17T19:30:00
Project: phone-server

## Rapid Scan (Container/Runtime/Sandbox focus - deeper)
- containerd 1.7 (CRI, Snapshots, Content Store, NRI, Wasm)
- runc 1.1 (OCI Runtime, Rootless, Seccomp, Cgroups v2, Wasm)
- gVisor 2026 (User-space Kernel, ptrace/KVM, OCI, VMM)
- Kata Containers 3.0 (Lightweight VM, Hardware Isolation, VMM)
- Firecracker 1.5 (MicroVM, Jailer, Snapshot, API, KVM)
- WasmEdge 0.13 (WASI, WasmGC, AOT, Plugin, Component Model)
- Wasmer 4.3 (WASI, WCGI, APP, Headless, Component Model)
- Krun 1.4 (libkrun, VM, VirtIO, Rootless, KVM)

## Discovered Features
1. **containerd CRI/NRI** - Container runtime interface, network resource injection, Wasm shim
2. **runc Rootless/Cgroups v2** - Unprivileged containers, unified hierarchy, Wasm support
3. **gVisor User-space Kernel** - Syscall interception, strong isolation, OCI compatible, VMM
4. **Kata Containers** - Hardware-isolated VMs, KVM/QEMU, pod sandbox, confidential
5. **Firecracker MicroVM** - Minimal VM, fast boot, snapshot/restore, KVM, API
6. **WasmEdge WASI/WasmGC** - WebAssembly runtime, GC, AOT, plugins, Component Model
7. **Wasmer WASI/WCGI** - Universal WASM, CGI interface, headless, Component Model
8. **Krun libkrun** - VM-based isolation, VirtIO, rootless, KVM

## Assessment
| Feature | What it Solves | Integration Cost | Risk | Decision |
|---------|---------------|------------------|------|----------|
| containerd CRI | Standard container runtime | High (daemon) | Medium | DEFER - 1.2 |
| runc Rootless | Unprivileged containers | Low (binary) | None | ADOPT - for proot alternative |
| gVisor | Strong isolation, no root | Medium (runsc) | Low | ADOPT - for untrusted modules |
| Kata Containers | Hardware isolation | High (VM) | Medium | DEFER - 1.2 |
| Firecracker | MicroVM, fast snapshots | High (KVM) | Medium | DEFER - 1.2 |
| WasmEdge WASI | WASM modules, sandboxed | Low (binary) | None | ADOPT - for WASM modules |
| Wasmer WCGI | WASM CGI interface | Low (binary) | None | DEFER - evaluate |
| Krun | VM isolation, rootless | Medium (lib) | Low | DEFER - 1.2 |

## Adopted (3): runc Rootless, gVisor, WasmEdge WASI
## Deferred (5): containerd (1.2), Kata (1.2), Firecracker (1.2), Wasmer, Krun (1.2)
## Archived (0)

## Specs for Implementation
- runc rootless: specs/runc-rootless.md
- gVisor sandbox: specs/gvisor-sandbox.md
- WasmEdge WASI: specs/wasmedge-wasi.md
