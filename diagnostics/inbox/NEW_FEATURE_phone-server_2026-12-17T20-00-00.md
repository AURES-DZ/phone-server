# Research Cycle 40 - 2026-12-17T20:00:00
Project: phone-server

## Rapid Scan (Configuration/Secrets/Feature Flags focus - deeper)
- Consul 1.18 (KV, Service Mesh, Connect, Intentions, Namespaces)
- etcd 3.6 (KV, Leases, Watch, Learners, Auth, PV)
- Vault 1.16 (Secrets, Transit, PKI, Database, Identity, KMIP)
- Doppler 3.0 (Secrets Sync, CLI, GitOps, Access, Change Logs)
- SOPS 3.8 (Encrypt Files, Age/PGP, Keys, CI, Editor)
- Age 1.1 (Modern Encryption, X25519, Scrypt, SSH keys)
- Confidant (Secrets, DynamoDB, KMS, IAM, Rotation)
- Unleash 5.15 (Feature Flags, Variants, Constraints, Segments, Experiments)

## Discovered Features
1. **Consul KV/Connect** - Service mesh, mTLS, intentions, KV config, namespaces
2. **etcd KV/Leases** - Distributed KV, leases, watch, learners, auth
3. **Vault Secrets/Transit** - Dynamic secrets, encryption as service, PKI, KMIP
4. **Doppler Sync** - Secrets injection, GitOps, access control, change logs
5. **SOPS Age/PGP** - Encrypt config files, version control friendly, editor integration
6. **Age Encryption** - Modern, simple, X25519/Scrypt, SSH key support
7. **Confidant** - AWS-native secrets, KMS, DynamoDB, IAM, rotation
8. **Unleash Feature Flags** - Gradual rollout, variants, constraints, segments, experiments

## Assessment
| Feature | What it Solves | Integration Cost | Risk | Decision |
|---------|---------------|------------------|------|----------|
| Consul Connect | Service mesh, mTLS | High (cluster) | Medium | DEFER - 1.2 |
| etcd KV | Distributed config | Medium (cluster) | Low | DEFER - 1.2 |
| Vault | Dynamic secrets, encryption | High (server) | Medium | DEFER - 1.2 |
| Doppler | Secrets sync, GitOps | Medium (service) | Low | DEFER - evaluate |
| SOPS Age | Encrypt config files | Low (CLI) | None | ADOPT - for config encryption |
| Age Encryption | Simple modern crypto | Low (lib) | None | ADOPT - for secrets at rest |
| Confidant | AWS secrets | High (AWS) | High | ARCHIVED - not AWS |
| Unleash Flags | Feature rollout | Medium (server) | Low | ADOPT - for module features |

## Adopted (3): SOPS Age, Age Encryption, Unleash Feature Flags
## Deferred (4): Consul (1.2), etcd (1.2), Vault (1.2), Doppler (evaluate)
## Archived (1): Confidant (AWS only)

## Specs for Implementation
- SOPS Age config encryption: specs/sops-age-config.md
- Age secrets encryption: specs/age-secrets.md
- Unleash feature flags: specs/unleash-flags.md
