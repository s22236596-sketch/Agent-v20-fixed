package com.test.agent

import com.google.ai.edge.litertlm.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.function.Consumer

/** Thin bridge from the Java app to the LiteRT-LM Kotlin API. */
class LiteRt(path: String, gpu: Boolean, maxTokens: Int, cacheDir: String) : AutoCloseable {
    private val engine = Engine(EngineConfig(
        modelPath = path,
        backend = if (gpu) Backend.GPU() else Backend.CPU(threadCount = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)),
        maxNumTokens = maxTokens,
        cacheDir = cacheDir))

    /** Reply chunks per second of the last answer, roughly tokens per second. */
    @Volatile var speed = 0f
        private set

    init {
        try {
            engine.initialize()
        } catch (t: Throwable) {
            runCatching { engine.close() }
            throw t
        }
    }

    /** PromptKit writes Gemma turn markers; split them so the model's own chat template is used. */
    fun generate(prompt: String, temperature: Float, maxReply: Int, cancel: AtomicBoolean, partial: Consumer<String>): String {
        var system: String? = null
        val parts = Regex("<start_of_turn>(system|user|model)\\n(.*?)<end_of_turn>", RegexOption.DOT_MATCHES_ALL)
            .findAll(prompt)
            .toList()
        val turns = parts.mapNotNull {
            val text = it.groupValues[2]
            when (it.groupValues[1]) {
                "system" -> { system = text; null }
                "user" -> Message.user(text)
                else -> Message.model(text)
            }
        }
        val config = ConversationConfig(
            systemInstruction = system?.let { Contents.of(it) },
            // Qwen's template reads this; other templates ignore it.
            extraContext = mapOf("enable_thinking" to false),
            initialMessages = turns.dropLast(1),
            samplerConfig = SamplerConfig(topK = if (temperature < 0.3f) 1 else 40, topP = 0.95, temperature = temperature.toDouble()),
            maxOutputToken = maxReply)
        val out = StringBuffer()
        val done = CountDownLatch(1)
        var failure: Throwable? = null
        var first = 0L
        var chunks = 0
        engine.createConversation(config).use { chat ->
            val last = turns.lastOrNull() ?: Message.user(prompt)
            chat.sendMessageStream(last, object : MessageCallback {
                override fun onMessage(message: Message) {
                    if (chunks++ == 0) first = System.currentTimeMillis()
                    out.append(message.toString())
                    partial.accept(out.toString())
                }
                override fun onDone() = done.countDown()
                override fun onError(throwable: Throwable) {
                    failure = throwable
                    done.countDown()
                }
            })
            var cancelled = 0
            while (!done.await(100, TimeUnit.MILLISECONDS)) {
                if (cancel.get()) {
                    if (cancelled == 0) chat.cancelProcess()
                    if (++cancelled > 50) break
                }
            }
        }
        val ms = System.currentTimeMillis() - first
        if (chunks > 1 && ms > 200) speed = (chunks - 1) * 1000f / ms
        if (!cancel.get()) failure?.let { throw RuntimeException("Model error: " + it.message, it) }
        return out.toString()
    }

    override fun close() = engine.close()
}
