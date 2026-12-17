# Research Cycle 38 - 2026-12-17T19:00:00
Project: phone-server

## Rapid Scan (Messaging/Event/Streaming focus - deeper)
- NATS 2.10 (JetStream, Consumer Pull, Mirror, Replication, Leafnodes)
- Kafka 3.7 (KRaft, Tiered Storage, Share Groups, Quorum)
- Redpanda 24.10 (Kafka-compatible, WASM, Schema Registry, Iceberg)
- RabbitMQ 3.13 (Quorum Queues, Streams, MQTT, Shovel)
- Pulsar 3.2 (Tiered Storage, Geo-replication, Functions, Schema)
- Redis 7.4 (Streams, Cluster, Functions, Vector, Probabilistic)
- MQTT 5.0 (Shared Subs, Props, Auth, Flow Control, Aliases)
- gRPC Streaming (Unary, Server/Client/Bidi, Flow Control)

## Discovered Features
1. **NATS JetStream** - Persistent streams, consumer pull, mirror replication, leafnodes
2. **Kafka KRaft** - No ZooKeeper, tiered storage, share groups, quorum
3. **Redpanda** - Kafka API, WASM transforms, built-in schema registry, Iceberg
4. **RabbitMQ Streams** - Log-based streams, quorum queues, MQTT, shovel
5. **Pulsar Tiered Storage** - Infinite retention, geo-replication, functions
6. **Redis Streams** - Consumer groups, blocking reads, vector similarity
7. **MQTT 5.0** - Shared subscriptions, properties, flow control, topic aliases
8. **gRPC Streaming** - Native streaming, flow control, interceptors

## Assessment
| Feature | What it Solves | Integration Cost | Risk | Decision |
|---------|---------------|------------------|------|----------|
| NATS JetStream | Lightweight event streaming | Medium (binary) | Low | ADOPT - for module events |
| Kafka KRaft | High-throughput log | High (cluster) | Medium | DEFER - 1.2 |
| Redpanda | Kafka API simpler | High (cluster) | Medium | DEFER - 1.2 |
| RabbitMQ Streams | AMQP + streams | Medium (broker) | Low | DEFER - 1.1 |
| Pulsar | Multi-tenant, geo | High (cluster) | High | ARCHIVED - overkill |
| Redis Streams | Fast streams, vector | Low (embedded) | None | ADOPT - for real-time |
| MQTT 5.0 | IoT messaging | Low (lib) | None | ADOPT - for device comms |
| gRPC Streaming | Service-to-service | Low (built-in) | None | ADOPT - internal RPC |

## Adopted (4): NATS JetStream, Redis Streams, MQTT 5.0, gRPC Streaming
## Deferred (3): Kafka KRaft (1.2), Redpanda (1.2), RabbitMQ Streams (1.1)
## Archived (1): Pulsar (overkill)

## Specs for Implementation
- NATS JetStream: specs/nats-jetstream.md
- Redis Streams: specs/redis-streams.md
- MQTT 5.0: specs/mqtt5-device.md
- gRPC Streaming: specs/grpc-streaming.md
