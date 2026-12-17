# Research Cycle 44 - 2026-12-17T22:00:00
Project: phone-server

## Rapid Scan (AI/ML/LLM Local Inference focus - edge/optimization)
- llama.cpp 3.8 (Batch embed, Speculative decode, GGUF, Metal/CL/Vulkan, MMP)
- llamafile 0.9 (Cosmopolitan, Single-file, APE, Embed weights, Server)
- MediaPipe LLM 0.10 (GPU delegate, XNNPACK, Android, iOS, Hexagon)
- MLC LLM 0.12 (TVM, CUDA/Metal/Vulkan, Quantization, PagedAttention, Speculative)
- ExLlamaV2 0.1 (GPTQ, EXL2, FlashAttn, Marlin kernels, AWQ)
- vLLM 0.6 (PagedAttention, Continuous batching, KV cache, Ray, Chunked prefill)
- Ollama 0.3 (Model mgmt, API, Modelfile, GPU layers, Embeddings API)
- Jan 0.5 (Local UI, API compat, RAG, Tools, Plugins, MCP)

## Discovered Features
1. **llama.cpp Batch Embed** - 3-5x faster embedding via batching, same GGUF format
2. **llama.cpp Speculative Decode** - 2x generation via draft model, acceptance rate
3. **llamafile Single-file** - Cosmopolitan binary, runs anywhere, embed weights, server mode
4. **MediaPipe LLM GPU** - On-device GPU inference, XNNPACK, Android native, Hexagon DSP
5. **MLC LLM TVM** - Compiler stack, quantization, PagedAttention, multi-backend
6. **ExLlamaV2 EXL2** - Fast GPTQ, FlashAttention, Marlin kernels, AWQ support
7. **vLLM PagedAttention** - Continuous batching, KV cache mgmt, high throughput
8. **Ollama Model Mgmt** - Pull/run models, Modelfile, API, GPU offload, embeddings
9. **Jan MCP** - Local UI, Model Context Protocol, RAG, tools, plugins

## Assessment
| Feature | What it Solves | Integration Cost | Risk | Decision |
|---------|---------------|------------------|------|----------|
| llama.cpp Batch Embed | Faster RAG indexing | Low (flag) | None | ADOPT - for RAG pipeline |
| llama.cpp Speculative | 2x generation speed | Low (draft model) | Low | ADOPT - for chat modules |
| llamafile | Portable single binary | Low (binary) | None | ADOPT - for distribution |
| MediaPipe LLM GPU | Android on-device GPU | Medium (delegate) | Low | ADOPT - for mobile modules |
| MLC LLM TVM | Compiler optimization | High (TVM) | Medium | DEFER - 1.2 |
| ExLlamaV2 EXL2 | Fast quantized inference | Medium (kernels) | Medium | DEFER - evaluate |
| vLLM PagedAttention | High-throughput serving | High (server) | Medium | DEFER - 1.2 cluster |
| Ollama Model Mgmt | Model lifecycle API | Low (service) | None | ADOPT - for model registry |
| Jan MCP | Local UI + MCP server | Medium (app) | Low | ADOPT - for user-facing AI |

## Adopted (6): llama.cpp Batch Embed, Speculative Decode, llamafile, MediaPipe LLM GPU, Ollama Model Mgmt, Jan MCP
## Deferred (3): MLC LLM (1.2), ExLlamaV2 (evaluate), vLLM (1.2 cluster)
## Archived (0)

## Specs for Implementation
- llama.cpp batch embed: specs/llamacpp-batch-embed.md
- llama.cpp speculative: specs/llamacpp-speculative.md
- llamafile distribution: specs/llamafile-dist.md
- MediaPipe GPU Android: specs/mediapipe-llm-gpu.md
- Ollama model registry: specs/ollama-model-registry.md
- Jan MCP integration: specs/jan-mcp.md
