#!/usr/bin/env bash
# Fetch llama.cpp (pinned) into the native source tree.
set -euo pipefail
cd "$(dirname "$0")/.."
DEST=app/src/main/cpp/llama.cpp
PIN=2836c22f36f803f83b7bf6804f52f3d8ace96562
if [ -d "$DEST/.git" ]; then
  echo "llama.cpp already present: $(git -C "$DEST" rev-parse HEAD)"
  exit 0
fi
git clone https://github.com/ggml-org/llama.cpp.git "$DEST"
git -C "$DEST" checkout "$PIN"
echo "llama.cpp pinned at $PIN"
