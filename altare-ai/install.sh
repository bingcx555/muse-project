#!/bin/bash
# Install Qwen2.5-0.5B web AI on Altare sandbox. Usage: WEB_PORT=xxxxx AI_PASSWORD=yyy bash install.sh
set -e
cd ~
mkdir -p ai && cd ai

echo "== download llama.cpp =="
if [ ! -x llama/llama-server ]; then
  TAG=$(curl -fsSL https://github.com/ggml-org/llama.cpp/releases/latest/download/nightly-tag.txt)
  echo "llama.cpp build: $TAG"
  mkdir -p llama
  curl -fL "https://github.com/ggml-org/llama.cpp/releases/download/$TAG/llama-$TAG-bin-ubuntu-x64.tar.gz" | tar xz -C llama --strip-components=1
fi
./llama/llama-server --version || true

echo "== download model =="
if [ ! -s model.gguf ]; then
  curl -fL -o model.gguf "https://huggingface.co/bartowski/DeepSeek-R1-Distill-Qwen-1.5B-GGUF/resolve/main/DeepSeek-R1-Distill-Qwen-1.5B-Q4_K_M.gguf"
fi
ls -lh model.gguf

cat > run.sh <<EOF
#!/bin/bash
cd ~/ai
export WEB_PORT="${WEB_PORT:?}"
export AI_PASSWORD="${AI_PASSWORD:?}"
while true; do
  ./llama/llama-server -m model.gguf -c 4096 -t 2 --parallel 1 --host 127.0.0.1 --port 8081 --no-webui >> llama.log 2>&1 &
  LLAMA_PID=\$!
  python3 app.py >> web.log 2>&1
  kill \$LLAMA_PID 2>/dev/null
  sleep 3
done
EOF
chmod +x run.sh
echo "== installed =="
