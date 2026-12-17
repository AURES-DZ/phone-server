# Research Cycle 48 - 2026-12-18T00:00:00
Project: phone-server

## Rapid Scan (Distributed Consensus/State Machine focus - fresh area)
- Raft (Leader election, Log replication, Membership changes, Snapshots)
- Multi-Paxos (Multi-decree, Leader lease, Fast path, Flexible quorums)
- EPaxos (Generalized, Dependency graph, No leader, Wide-area)
- Viewstamped Replication (Views, Checkpoints, Recovery, VRR)
- CRDTs (State-based, Operation-based, Delta, Commutative)
- Automerge (JSON CRDT, Automerge 2.0, Sync, Perf)
- Yjs (Yjs 13, CRDT, Awareness, Providers, Binding)
- Redis CRDT (Redis 7.4, CRDT types, Active-Active, Geo)

## Discovered Features
1. **Raft Consensus** - Leader election, log replication, membership changes, snapshots
2. **Multi-Paxos** - Multi-decree consensus, leader lease, fast path, flexible quorums
3. **EPaxos** - Generalized consensus, dependency graph, leaderless, wide-area
4. **Viewstamped Replication** - View changes, checkpoints, recovery, VRR
5. **CRDTs** - Conflict-free replicated data types, state/op/delta-based
6. **Automerge** - JSON-like CRDT, v2 performance, sync protocol, binary format
7. **Yjs** - Shared editing CRDT, awareness, providers (WebRTC, WebSocket)
8. **Redis CRDT** - Native CRDT types, active-active replication, geo-distribution

## Assessment
| Feature | What it Solves | Integration Cost | Risk | Decision |
|---------|---------------|------------------|------|----------|
| Raft | Understandable consensus | Low (lib) | None | ADOPT - for cluster state |
| Multi-Paxos | High-throughput consensus | Medium (impl) | Low | DEFER - evaluate vs Raft |
| EPaxos | Wide-area leaderless | High (complex) | Medium | DEFER - 1.2 |
| Viewstamped Replication | Classic replication | Medium (impl) | Low | ARCHIVED - superseded by Raft |
| CRDTs | Conflict-free sync | Low (lib) | None | ADOPT - for offline-first |
| Automerge | JSON CRDT, sync | Medium (lib) | Low | ADOPT - for document sync |
| Yjs | Collaborative editing | Low (lib) | None | ADOPT - for real-time UI |
| Redis CRDT | Active-active Redis | Low (Redis) | None | ADOPT - for distributed cache |

## Adopted (5): Raft, CRDTs, Automerge, Yjs, Redis CRDT
## Deferred (2): Multi-Paxos (evaluate), EPaxos (1.2)
## Archived (1): Viewstamped Replication (superseded)

## Specs for Implementation
- Raft cluster state: specs/raft-consensus.md
- CRDT offline-first: specs/crdt-offline.md
- Automerge document sync: specs/automerge-sync.md
- Yjs collaborative: specs/yjs-collaborative.md
- Redis CRDT cache: specs/redis-crdt.md
