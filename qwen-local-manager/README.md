# 本地 AI 管理器（Qwen Local Manager）

在安卓手机上**完全本地**运行大语言模型的模型管理器。基于
[llama.cpp](https://github.com/ggml-org/llama.cpp) + GGUF 量化模型，
界面遵循 Google Material Design 3（M3 配色令牌/字阶/圆角/底部导航，深浅色）。

## 特点

- **APK 不带模型**：安装包只有几十 MB。首次打开会弹出下载引导，
  选一个模型下载（支持断点续传、暂停/继续），之后推理**完全离线**，
  对话内容不离开手机。
- **模型库**：Qwen2.5-3B / 1.5B / 0.5B-Instruct（官方 GGUF，Q4_K_M）、
  SmolLM2-1.7B、DeepSeek-R1-Distill-Qwen-1.5B。
  > 注：Qwen2.5 没有 2.5B 这个规格，3B 是最接近的一档，默认推荐。
- **模型管理**：下载进度、暂停续传、导入本地 `.gguf`、加载/卸载、删除、
  设备内存与占用显示。
- **本地对话**：流式输出、停止生成、多轮上下文（用模型自带聊天模板）、
  温度与上下文长度（2048/4096）可调、显示生成速度 tok/s。
- **CPU 推理**：ggml 多 CPU 变体运行时自动选最优（NEON/dotprod/i8mm 等），
  arm64-v8a，Android 8.0+（API 26）。

## 内存建议

| 模型 | 下载大小 | 建议内存 |
|---|---|---|
| Qwen2.5-0.5B Q4_K_M | 0.49 GB | 4 GB |
| Qwen2.5-1.5B Q4_K_M | 1.12 GB | 6 GB |
| Qwen2.5-3B Q4_K_M | 2.10 GB | 8 GB |

## 从源码构建

需要 JDK 17、Android SDK（platform 34、build-tools 34、NDK 27、CMake 3.22.1）。

```bash
./scripts/fetch-llama.sh   # 拉取 llama.cpp 到 app/src/main/cpp/llama.cpp
# 方式一：Android Studio 打开工程直接 Run
# 方式二：命令行手工打包（不依赖 Gradle）
export JAVA_HOME=/path/to/jdk17 ANDROID_SDK_ROOT=/path/to/android-sdk
./scripts/build-apk.sh
# APK: build/qwen-local-manager.apk
```

## 结构

```
app/src/main/java/com/bingcx/localai/
  MainActivity.java    Material 3 界面（模型页 / 对话页）
  ModelCatalog.java    模型目录（Hugging Face 官方 GGUF 直链）
  Downloader.java      断点续传下载 + GGUF 校验
  LlamaEngine.java     JNI 接口
app/src/main/cpp/
  llama_jni.cpp        llama.cpp JNI 桥（加载/模板/流式生成）
  CMakeLists.txt
  llama.cpp/           上游源码（fetch 脚本拉取，不入库）
```

模型权重版权归各模型发布方（Qwen / Hugging Face / DeepSeek），
llama.cpp 为 MIT 协议。
