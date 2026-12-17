# Research Cycle 36 - 2026-12-17T18:00:00
Project: phone-server

## Rapid Scan (Web/UI/Framework focus - deeper)
- React 19 (Compiler, Actions, Server Components, Use, Form)
- SolidJS 1.9 (Fine-grained, No VDOM, Signals, Resources)
- Svelte 5 (Runes, Compiler, Server-side, Snippets)
- Vue 3.5 (Vapor, Reactivity, Compiler, Suspense)
- Preact 10.24 (Signals, Compat, Tiny, Hooks)
- Qwik 1.8 (Resumable, Islands, Streaming, Prefetch)
- Astro 4.15 (Islands, Content, View Transitions, Actions)
- HTMX 2.0 (Hypermedia, SSE, WebSockets, Morphing, Boost)

## Discovered Features
1. **React 19 Compiler** - Auto-memoization, useMemo/useCallback elimination
2. **React Server Components** - Server-rendered components, zero-bundle client
3. **SolidJS Signals** - Fine-grained reactivity, no VDOM overhead
4. **Svelte 5 Runes** - Universal reactivity, compiler-optimized, snippets
5. **Vue Vapor** - Compiler-native, no runtime overhead, fine-grained
6. **Preact Signals** - Reactive primitives, React compat layer
7. **Qwik Resumability** - Zero-hydration, instant interactive, streaming
8. **Astro Islands** - Partial hydration, content collections, transitions
9. **HTMX 2.0** - Hypermedia-driven, SSE/WS, morphing, boost

## Assessment
| Feature | What it Solves | Integration Cost | Risk | Decision |
|---------|---------------|------------------|------|----------|
| React 19 Compiler | Auto-opt, less boilerplate | High (migration) | Medium | DEFER - dashboard is vanilla JS |
| React Server Components | Zero-bundle server components | High (arch) | High | ARCHIVED - no Node server |
| SolidJS Signals | Fine-grained reactivity | Medium (rewrite) | Medium | DEFER - evaluate |
| Svelte 5 Runes | Compiler reactivity | Medium (rewrite) | Medium | DEFER - evaluate |
| Vue Vapor | No-runtime compiler | Medium (rewrite) | Medium | DEFER - evaluate |
| Preact Signals | Reactive primitives | Low (add) | Low | ADOPT - for dashboard widgets |
| Qwik Resumability | Instant interactive | High (arch) | High | ARCHIVED - no SSR |
| Astro Islands | Partial hydration | Medium (arch) | Medium | DEFER - 1.1 |
| HTMX 2.0 | Hypermedia, no JS framework | Low (add) | None | ADOPT - for dashboard interactivity |

## Adopted (2): Preact Signals, HTMX 2.0
## Deferred (5): SolidJS, Svelte 5, Vue Vapor, Astro (evaluate/1.1)
## Archived (2): React Server Components, Qwik (arch mismatch - no SSR/Node)

## Specs for Implementation
- Preact Signals dashboard: specs/preact-signals-dashboard.md
- HTMX 2.0 interactivity: specs/htmx2-dashboard.md
