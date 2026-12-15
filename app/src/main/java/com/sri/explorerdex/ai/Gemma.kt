package com.sri.explorerdex.ai

import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.LogSeverity
import com.google.ai.edge.litertlm.ToolProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** Gemma 4 on LiteRT-LM. One engine stays loaded; every request gets a fresh conversation. */
class Gemma(private val cacheDir: String) {
    private var engine: Engine? = null
    private val lock = Mutex()
    var mode = "" // GPU, CPU or TEXT (text-only fallback: no camera/voice input)
        private set

    val multimodal get() = mode == "GPU" || mode == "CPU"

    suspend fun load(model: File) = withContext(Dispatchers.IO) {
        Engine.setNativeMinLogSeverity(LogSeverity.ERROR)
        engine?.close(); engine = null
        val path = model.absolutePath
        val attempts = listOf(
            "GPU" to EngineConfig(modelPath = path, backend = Backend.GPU(), visionBackend = Backend.GPU(),
                audioBackend = Backend.CPU(), maxNumImages = 1, cacheDir = cacheDir),
            "CPU" to EngineConfig(modelPath = path, backend = Backend.CPU(), visionBackend = Backend.CPU(),
                audioBackend = Backend.CPU(), maxNumImages = 1, cacheDir = cacheDir),
            "TEXT" to EngineConfig(modelPath = path, backend = Backend.CPU(), cacheDir = cacheDir),
        )
        var last: Throwable? = null
        for ((name, cfg) in attempts) {
            try {
                val e = Engine(cfg)
                e.initialize()
                engine = e; mode = name
                return@withContext
            } catch (t: Throwable) {
                last = t
            }
        }
        throw IllegalStateException("Could not start Gemma: ${last?.message}", last)
    }

    /** Streams text chunks. Media goes before the prompt text, as LiteRT-LM expects. */
    fun ask(
        prompt: String,
        system: String,
        image: File? = null,
        audio: File? = null,
        tools: List<ToolProvider> = emptyList(),
        maxTokens: Int = 320,
    ): Flow<String> = flow {
        lock.withLock {
            val e = engine ?: error("Gemma is not loaded yet")
            val parts = mutableListOf<Content>()
            if (multimodal) {
                image?.let { parts += Content.ImageFile(it.absolutePath) }
                audio?.let { parts += Content.AudioFile(it.absolutePath) }
            }
            parts += Content.Text(prompt)
            val conv = e.createConversation(ConversationConfig(
                systemInstruction = Contents.of(system), tools = tools, maxOutputToken = maxTokens))
            try {
                conv.sendMessageStream(Contents.of(parts)).collect { emit(it.toString()) }
            } finally {
                conv.close()
            }
        }
    }.flowOn(Dispatchers.IO)

    fun close() { engine?.close(); engine = null }
}
