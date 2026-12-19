#!/usr/bin/env bash
# Merge a LoRA run into its base model and export GGUF files for llama.cpp.
#
#   LLAMA_CPP=~/llama.cpp ./train/export_gguf.sh Qwen/Qwen3.5-2B runs/director-2b out/director-2b
#
# Produces in OUT:
#   director-f16.gguf      full precision (for re-quantising)
#   director-Q4_K_M.gguf   the file to ship to phones (~1.3 GB for 2B, ~0.5 GB for 0.8B)
#   director-lora-f16.gguf the LoRA alone (load on top of the stock base GGUF with --lora)
set -euo pipefail
BASE=${1:?base model id or path}
RUN=${2:?LoRA run directory}
OUT=${3:?output directory}
LLAMA_CPP=${LLAMA_CPP:-$HOME/llama.cpp}
PY=${PYTHON:-python3}
HERE=$(cd "$(dirname "$0")" && pwd)
mkdir -p "$OUT"
"$PY" "$HERE/merge_lora.py" --base "$BASE" --run "$RUN" --out "$OUT/merged"
"$PY" "$LLAMA_CPP/convert_hf_to_gguf.py" "$OUT/merged" --outtype f16 --outfile "$OUT/director-f16.gguf"
"$LLAMA_CPP/build/bin/llama-quantize" "$OUT/director-f16.gguf" "$OUT/director-Q4_K_M.gguf" Q4_K_M
"$PY" "$LLAMA_CPP/convert_lora_to_gguf.py" "$RUN" --base "$OUT/merged" --outtype f16 --outfile "$OUT/director-lora-f16.gguf" || \
  echo "LoRA-only export skipped"
sha256sum "$OUT"/*.gguf | tee "$OUT/SHA256SUMS"
ls -lh "$OUT"/*.gguf
