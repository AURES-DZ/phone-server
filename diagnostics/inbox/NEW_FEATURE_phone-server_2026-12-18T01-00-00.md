# Research Cycle 50 - 2026-12-18T01:00:00
Project: phone-server

## Rapid Scan (Data Pipeline/Streaming/ETL focus - fresh area)
- Apache Flink 1.18 (Stream/Batch, State, Checkpoint, Savepoint, SQL)
- Apache Beam 2.57 (Unified, Runners, Transforms, State, Timers)
- Bytewax 0.20 (Python, Stateful, Recovery, Scaling, Kafka)
- RisingWave 1.9 (Streaming SQL, Materialized Views, PostgreSQL compat)
- Materialize 0.8 (Streaming SQL, Views, Sources, Sinks, TAIL)
- Kafka Streams 3.7 (DSL, Processor, State Stores, EOS, Interactive)
- Fluvio 0.14 (Rust, SmartModules, WASM, Connectors, Cluster)
- Redpanda Transforms (WASM, Inline, Schema, Iceberg, Kafka)

## Discovered Features
1. **Flink State/Checkpoint** - Exactly-once state, distributed snapshots, savepoints
2. **Beam Unified Model** - Batch/stream unified, multiple runners, state/timers
3. **Bytewax Python** - Python-native streaming, stateful, recovery, scaling
4. **RisingWave SQL** - Streaming SQL, materialized views, PostgreSQL wire
5. **Materialize SQL** - Streaming SQL, TAIL, sources/sinks, pgwire
6. **Kafka Streams** - Embedded stream processing, EOS, interactive queries
7. **Fluvio SmartModules** - Rust/WASM transforms, connectors, cluster
8. **Redpanda Transforms** - Inline WASM transforms, schema, Iceberg

## Assessment
| Feature | What it Solves | Integration Cost | Risk | Decision |
|---------|---------------|------------------|------|----------|
| Flink State | Exactly-once streaming | High (cluster) | Medium | DEFER - 1.2 |
| Beam Unified | Portable pipelines | Medium (runners) | Low | DEFER - evaluate |
| Bytewax Python | Python streaming | Low (library) | None | ADOPT - for Python modules |
| RisingWave SQL | Streaming SQL DB | Medium (cluster) | Low | ADOPT - for real-time views |
| Materialize SQL | Streaming SQL | Medium (cluster) | Low | DEFER - evaluate vs RisingWave |
| Kafka Streams | Embedded processing | Low (library) | None | ADOPT - for module pipelines |
| Fluvio SmartModules | WASM transforms | Medium (cluster) | Low | ADOPT - for stream transforms |
| Redpanda Transforms | Inline WASM | Low (Redpanda) | None | DEFER - needs Redpanda |

## Adopted (4): Bytewax Python, RisingWave SQL, Kafka Streams, Fluvio SmartModules
## Deferred (4): Flink (1.2), Beam (evaluate), Materialize (evaluate), Redpanda (needs Redpanda)
## Archived (0)

## Specs for Implementation
- Bytewax Python streaming: specs/bytewax-python.md
- RisingWave streaming SQL: specs/risingwave-sql.md
- Kafka Streams pipelines: specs/kafka-streams.md
- Fluvio SmartModules: specs/fluvio-smartmodules.md
