package com.apktrial.app.data


data class AiProviderSpec(
    val id: String,
    val name: String,
    val baseUrl: String,
    val baseUrlVerified: Boolean,

    val openAiCompatible: Boolean = true
)

object AiProviderCatalog {
    val all: List<AiProviderSpec> = listOf(
        AiProviderSpec("github", "GitHub Models", "https://models.github.ai/inference", true),
        AiProviderSpec("openai", "OpenAI", "https://api.openai.com/v1", true),
        AiProviderSpec("anthropic", "Anthropic (Claude)", "https://api.anthropic.com/v1", false, openAiCompatible = false),
        AiProviderSpec("google", "Google Gemini", "https://generativelanguage.googleapis.com/v1beta/openai/", true),
        AiProviderSpec("xai", "xAI (Grok)", "https://api.x.ai/v1", false),
        AiProviderSpec("mistral", "Mistral", "https://api.mistral.ai/v1", false),
        AiProviderSpec("deepseek", "DeepSeek", "https://api.deepseek.com", true),
        AiProviderSpec("groq", "Groq", "https://api.groq.com/openai/v1", false),
        AiProviderSpec("openrouter", "OpenRouter", "https://openrouter.ai/api/v1", false),
        AiProviderSpec("together", "Together AI", "https://api.together.xyz/v1", false),
        AiProviderSpec("fireworks", "Fireworks AI", "https://api.fireworks.ai/inference/v1", false),
        AiProviderSpec("perplexity", "Perplexity", "https://api.perplexity.ai", false),
        AiProviderSpec("cohere", "Cohere", "https://api.cohere.com/compatibility/v1", false),
        AiProviderSpec("moonshot", "Moonshot (Kimi)", "https://api.moonshot.ai/v1", false),
        AiProviderSpec("zai", "Z.ai (GLM)", "https://api.z.ai/api/paas/v4", false),
        AiProviderSpec("qwen", "Qwen (Alibaba)", "https://dashscope-intl.aliyuncs.com/compatible-mode/v1", false),
        AiProviderSpec("huggingface", "Hugging Face", "https://router.huggingface.co/v1", false),
        AiProviderSpec("cerebras", "Cerebras", "https://api.cerebras.ai/v1", false),
        AiProviderSpec("deepinfra", "DeepInfra", "https://api.deepinfra.com/v1/openai", false),
        AiProviderSpec("nebius", "Nebius", "https://api.studio.nebius.ai/v1", false),
        AiProviderSpec("ollama", "Ollama (облако)", "https://ollama.com/v1", false),
        AiProviderSpec("ollama_local", "Ollama (локально)", "http://127.0.0.1:11434/v1", true),
        AiProviderSpec("lmstudio", "LM Studio (локально)", "http://127.0.0.1:1234/v1", true),
        AiProviderSpec("azure", "Azure OpenAI", "", false),
        AiProviderSpec("custom", "Свой провайдер", "", true)
    )

    fun byId(id: String): AiProviderSpec? = all.firstOrNull { it.id == id }
}
