# Research Cycle 42 - 2026-12-17T21:00:00
Project: phone-server

## Rapid Scan (Observability/Telemetry/Debugging focus - deeper)
- OpenTelemetry 1.28 (Metrics, Traces, Logs, SDK, Collector, SemConv)
- Prometheus 2.53 (Native Histograms, Exemplars, Remote Write, OTLP)
- Grafana 11.1 (Provisioning, Alerting, Loki, Tempo, Pyroscope, OnCall)
- Loki 3.1 (Structured Metadata, Tenant, BoltDB, Querier, Index Gateway)
- Tempo 2.5 (TraceQL, Blocklist, Search, Apache Parquet, Compactor)
- Pyroscope 1.7 (Continuous Profiling, Flamegraphs, Delta, Symbolization)
- Alertmanager 0.27 (Inhibition, Silences, Templates, HA, Webhook)
- VictoriaMetrics vmagent (Remote Write, Scraping, Relay, HA, Prometheus)

## Discovered Features
1. **OTel Unified** - Single SDK for metrics/traces/logs, auto-instrumentation, SemConv
2. **Prometheus Native Histograms** - High-res buckets, no client config, exemplars
3. **Grafana Provisioning** - Dashboards/alerts/datasources as code, GitOps
4. **Loki Structured Metadata** - Labels on log lines, faster queries, tenant isolation
5. **Tempo TraceQL** - SQL-like trace queries, search, no index needed, Parquet
6. **Pyroscope Continuous Profiling** - CPU/memory/lock profiles, flamegraphs, delta
7. **Alertmanager Inhibition** - Suppress alerts by rules, reduce noise, HA
8. **vmagent Remote Write** - Lightweight scraper, relay, HA, Prometheus compat

## Assessment
| Feature | What it Solves | Integration Cost | Risk | Decision |
|---------|---------------|------------------|------|----------|
| OTel Unified | Single telemetry pipeline | Medium (SDK) | Low | ADOPT - replace custom |
| Prom Native Histograms | Better latency data | Low (config) | None | ADOPT - enable on metrics |
| Grafana Provisioning | GitOps observability | Low (files) | None | ADOPT - dashboards as code |
| Loki Structured Metadata | Rich log queries | Low (config) | None | ADOPT - enhance logging |
| Tempo TraceQL | Ad-hoc trace analysis | Medium (deploy) | Low | ADOPT - for debugging |
| Pyroscope Profiling | Continuous perf insight | Medium (agent) | Low | ADOPT - for bottlenecks |
| Alertmanager Inhibition | Alert noise reduction | Low (rules) | None | ADOPT - for on-call |
| vmagent | Lightweight scraping | Low (binary) | None | ADOPT - replace node_exporter |

## Adopted (8): OTel Unified, Prom Native Histograms, Grafana Provisioning, Loki Structured Metadata, Tempo TraceQL, Pyroscope, Alertmanager Inhibition, vmagent
## Deferred (0)
## Archived (0)

## Specs for Implementation
- OTel pipeline: specs/otel-unified.md
- Prometheus histograms: specs/prom-native-histograms.md
- Grafana provisioning: specs/grafana-provisioning.md
- Loki metadata: specs/loki-structured-metadata.md
- Tempo TraceQL: specs/tempo-traceql.md
- Pyroscope profiling: specs/pyroscope-profiling.md
- Alertmanager inhibition: specs/alertmanager-inhibition.md
- vmagent scraper: specs/vmagent-scraper.md
