# AI Director 0.8B v0.1

LoRA adapter (GGUF, f16) that turns Qwen3.5-0.8B into the Director. Trained 100 LoRA steps (rank 16, all linear layers) on CPU; see `../../eval/RESULTS.md` (94/100 with guards).

| file | bytes | sha256 |
|---|---|---|
| director-lora-f16.gguf | 21671520 | 9e7c07d2181664202d6098202b1bd2b2bff9c28df0cbff15b58863a0adab6e77 |
| base: [Qwen3.5-0.8B-Q4_K_M.gguf](https://huggingface.co/unsloth/Qwen3.5-0.8B-GGUF/resolve/6ab461498e2023f6e3c1baea90a8f0fe38ab64d0/Qwen3.5-0.8B-Q4_K_M.gguf) | 532517120 | bd258782e35f7f458f8aced1adc053e6e92e89bc735ba3be89d38a06121dc517 |

```bash
llama-server -m Qwen3.5-0.8B-Q4_K_M.gguf --lora director-lora-f16.gguf -c 4096
```

Base model and adapter: Apache-2.0.
