package com.xjb.medicalquestionai.data

/**
 * 增量 `<think>...</think>` 拆分状态机：
 * - 某些 OpenAI 兼容网关（如 SiliconFlow、OpenRouter、vLLM 托管的 DeepSeek-R1/QwQ/Qwen3）
 *   会把思维链混在 `delta.content` 中，且 `<think>` / `</think>` 标签可能被 SSE 分片截断。
 * - 本状态机按字符缓冲潜在标签前缀，输出拆分后的 (reasoning, content)。
 */
class ThinkTagSplitter {
    data class Chunk(
        val reasoning: String = "",
        val content: String = ""
    )

    private var insideThink = false
    private val pendingTag = StringBuilder()

    fun feed(delta: String): Chunk {
        if (delta.isEmpty()) return Chunk()
        val reasoningOut = StringBuilder()
        val contentOut = StringBuilder()

        fun appendChar(ch: Char) {
            if (insideThink) reasoningOut.append(ch) else contentOut.append(ch)
        }

        fun appendText(text: CharSequence) {
            if (text.isEmpty()) return
            if (insideThink) reasoningOut.append(text) else contentOut.append(text)
        }

        for (ch in delta) {
            if (pendingTag.isNotEmpty()) {
                pendingTag.append(ch)
                val target = if (insideThink) CLOSE_TAG else OPEN_TAG
                val buffered = pendingTag.toString()
                if (buffered.equals(target, ignoreCase = true)) {
                    insideThink = !insideThink
                    pendingTag.setLength(0)
                } else if (!target.startsWith(buffered, ignoreCase = true)) {
                    // 不是完整标签：若是另一个 '<' 开头，先输出前面字符并保留新的 '<'。
                    val lastLt = buffered.lastIndexOf('<')
                    if (lastLt > 0) {
                        val prefix = buffered.substring(0, lastLt)
                        val tail = buffered.substring(lastLt)
                        if (target.startsWith(tail, ignoreCase = true)) {
                            appendText(prefix)
                            pendingTag.setLength(0)
                            pendingTag.append(tail)
                            continue
                        }
                    }
                    appendText(buffered)
                    pendingTag.setLength(0)
                }
            } else if (ch == '<') {
                pendingTag.append(ch)
            } else {
                appendChar(ch)
            }
        }
        return Chunk(reasoningOut.toString(), contentOut.toString())
    }

    fun flush(): Chunk {
        if (pendingTag.isEmpty()) return Chunk()
        val leftover = pendingTag.toString()
        pendingTag.setLength(0)
        return if (insideThink) Chunk(reasoning = leftover) else Chunk(content = leftover)
    }

    companion object {
        private const val OPEN_TAG = "<think>"
        private const val CLOSE_TAG = "</think>"
        private val THINK_BLOCK_REGEX = Regex("<think>[\\s\\S]*?</think>", RegexOption.IGNORE_CASE)
        private val UNCLOSED_THINK_REGEX = Regex("^\\s*<think>[\\s\\S]*$", RegexOption.IGNORE_CASE)

        /** 剥离完整的 `<think>...</think>` 思考块；若开头有未闭合 `<think>` 且后续没有 `</think>`，也安全移除前导思考块。 */
        fun stripThinkBlocks(raw: String): String {
            if (!raw.contains("<think", ignoreCase = true)) return raw
            val stripped = THINK_BLOCK_REGEX.replace(raw, "").trimStart()
            return if (UNCLOSED_THINK_REGEX.matches(stripped)) "" else stripped
        }
    }
}
