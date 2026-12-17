# Research Cycle 49 - 2026-12-18T00:30:00
Project: phone-server

## Rapid Scan (Service Mesh/Zero Trust/Security focus - fresh area)
- Istio 1.23 (Ambient, Waypoint, ztunnel, Authorization, Telemetry)
- Linkerd 2.16 (Mesh, mTLS, TrafficSplit, Policy, Viz, Multi-cluster)
- Cilium 1.16 (eBPF, L7, NetworkPolicy, Hubble, Cluster Mesh, BGP)
- Consul 1.18 (Connect, Intentions, Mesh Gateway, L7, Terminating Gateways)
- SPIRE 1.8 (SPIFFE, Workload Identity, X.509, JWT, Attestation)
- OPA/Gatekeeper (Policy, Rego, Admission, Mutation, Audit)
- Kyverno 1.12 (Policy, Validate, Mutate, Generate, Verify, Report)
- cert-manager 1.14 (Certificates, Issuers, ACME, CSI, Trust)

## Discovered Features
1. **Istio Ambient** - Sidecar-less mesh, Waypoint proxies, ztunnel L4, L7 auth
2. **Linkerd mTLS** - Zero-config mutual TLS, traffic split, authorization policy
3. **Cilium eBPF** - Kernel datapath, L7 policy, Hubble observability, cluster mesh
4. **Consul Connect** - Service mesh, intentions, mesh gateway, terminating gateways
5. **SPIRE/SPIFFE** - Workload identity, X.509/JWT SVIDs, attestation, rotation
6. **OPA/Gatekeeper** - Admission policy, Rego, mutation, audit, external data
7. **Kyverno** - K8s-native policy, validate/mutate/generate, verify images
8. **cert-manager** - Certificate lifecycle, ACME, issuers, CSI driver, trust

## Assessment
| Feature | What it Solves | Integration Cost | Risk | Decision |
|---------|---------------|------------------|------|----------|
| Istio Ambient | Sidecar-less mesh | High (infra) | Medium | DEFER - 1.2 |
| Linkerd mTLS | Simple mesh mTLS | Medium (install) | Low | DEFER - evaluate |
| Cilium eBPF | Kernel networking | High (kernel) | Medium | DEFER - 1.2 |
| Consul Connect | Mesh with intentions | Medium (mesh) | Medium | DEFER - 1.2 |
| SPIRE/SPIFFE | Workload identity | Medium (deploy) | Low | ADOPT - for zero trust |
| OPA/Gatekeeper | Admission policy | Medium (controller) | Low | ADOPT - for policy engine |
| Kyverno | K8s-native policy | Low (controller) | None | ADOPT - for cluster policy |
| cert-manager | Certificate automation | Low (controller) | None | ADOPT - for TLS certs |

## Adopted (4): SPIRE/SPIFFE, OPA/Gatekeeper, Kyverno, cert-manager
## Deferred (4): Istio Ambient (1.2), Linkerd (evaluate), Cilium (1.2), Consul Connect (1.2)
## Archived (0)

## Specs for Implementation
- SPIRE workload identity: specs/spire-identity.md
- OPA policy engine: specs/opa-policy.md
- Kyverno cluster policy: specs/kyverno-policy.md
- cert-manager TLS: specs/cert-manager-tls.md
