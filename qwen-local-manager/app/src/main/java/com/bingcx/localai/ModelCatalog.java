package com.bingcx.localai;

import java.util.Arrays;
import java.util.List;

/** Curated GGUF models. Sizes verified against Hugging Face on 2027-01-01.
 *  Nothing is bundled in the APK; models download on first use. */
public final class ModelCatalog {
    public static final class Model {
        public final String id, name, desc, fileName, url, ramHint;
        public final long sizeBytes;
        public final boolean recommended;
        Model(String id, String name, String desc, String fileName, String url,
              long sizeBytes, String ramHint, boolean recommended) {
            this.id = id; this.name = name; this.desc = desc; this.fileName = fileName;
            this.url = url; this.sizeBytes = sizeBytes; this.ramHint = ramHint;
            this.recommended = recommended;
        }
    }

    public static final List<Model> MODELS = Arrays.asList(
        new Model("qwen25-3b", "Qwen2.5-3B-Instruct",
            "通义千问 2.5 · 3B 参数 · Q4_K_M 量化。中文效果最好的一档，接近你说的规格。",
            "qwen2.5-3b-instruct-q4_k_m.gguf",
            "https://huggingface.co/Qwen/Qwen2.5-3B-Instruct-GGUF/resolve/main/qwen2.5-3b-instruct-q4_k_m.gguf",
            2104932768L, "建议 8GB 以上内存", true),
        new Model("qwen25-15b", "Qwen2.5-1.5B-Instruct",
            "通义千问 2.5 · 1.5B 参数 · Q4_K_M。速度快、省内存，日常问答够用。",
            "qwen2.5-1.5b-instruct-q4_k_m.gguf",
            "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf",
            1117320736L, "建议 6GB 以上内存", false),
        new Model("qwen25-05b", "Qwen2.5-0.5B-Instruct",
            "通义千问 2.5 · 0.5B 参数 · Q4_K_M。最小最快，老手机也能跑，效果有限。",
            "qwen2.5-0.5b-instruct-q4_k_m.gguf",
            "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf",
            491400032L, "4GB 内存可跑", false),
        new Model("smollm2-17b", "SmolLM2-1.7B-Instruct",
            "Hugging Face 出品 · 1.7B · Q4_K_M。英文和代码不错，中文一般。",
            "smollm2-1.7b-instruct-q4_k_m.gguf",
            "https://huggingface.co/HuggingFaceTB/SmolLM2-1.7B-Instruct-GGUF/resolve/main/smollm2-1.7b-instruct-q4_k_m.gguf",
            1055609536L, "建议 6GB 以上内存", false),
        new Model("r1-distill-15b", "DeepSeek-R1-Distill-Qwen-1.5B",
            "DeepSeek R1 蒸馏版 · 1.5B · Q4_K_M。会先思考再回答，推理题有意思。",
            "DeepSeek-R1-Distill-Qwen-1.5B-Q4_K_M.gguf",
            "https://huggingface.co/bartowski/DeepSeek-R1-Distill-Qwen-1.5B-GGUF/resolve/main/DeepSeek-R1-Distill-Qwen-1.5B-Q4_K_M.gguf",
            1117320800L, "建议 6GB 以上内存", false)
    );

    private ModelCatalog() {}
}
