package com.cobblemon.paper.plugin.config

/**
 * Tolerant reader for the simple `section.key: value` structure of
 * plugins/Cobblemon/config.yml. It is only used when SnakeYAML rejects the
 * file, but it handles the same keys and ignores bad indentation and an
 * unclosed quote on the line before a value.
 */
internal object ConfigText {
    fun parse(text: String): Map<String, String> {
        val values = linkedMapOf<String, String>()
        val sections = ArrayDeque<Pair<Int, String>>()
        for (rawLine in text.lineSequence()) {
            val line = rawLine.replace("\t", "    ")
            val content = line.trim()
            if (content.isEmpty() || content.startsWith("#") || content == "---") {
                continue
            }
            val indent = line.length - line.trimStart().length
            val colon = findSeparator(content)
            if (colon <= 0) {
                continue
            }
            val key = content.substring(0, colon).trim().trim('"', '\'')
            if (key.isEmpty()) {
                continue
            }
            val valuePart = content.substring(colon + 1).trim()
            while (sections.isNotEmpty() && sections.last().first >= indent) {
                sections.removeLast()
            }
            val path = (sections.map { it.second } + key).joinToString(".")
            if (valuePart.isEmpty() || valuePart.startsWith("#")) {
                sections.addLast(indent to key)
            } else {
                values[path] = scalar(valuePart)
            }
        }
        return values
    }

    fun rootMessage(error: Throwable): String {
        var current = error
        var guard = 0
        while (current.cause != null && current.cause !== current && guard < 32) {
            current = current.cause!!
            guard++
        }
        return current.message ?: current.javaClass.simpleName
    }

    private fun findSeparator(content: String): Int {
        var quote: Char? = null
        var index = 0
        while (index < content.length) {
            val ch = content[index]
            if (quote != null) {
                if (ch == '\\' && quote == '"') {
                    index += 2
                    continue
                }
                if (ch == quote) {
                    quote = null
                }
            } else if (ch == '"' || ch == '\'') {
                quote = ch
            } else if (ch == ':') {
                return index
            }
            index++
        }
        return -1
    }

    private fun scalar(text: String): String {
        if (text.isEmpty()) {
            return text
        }
        val first = text[0]
        if (first == '"' || first == '\'') {
            var end = -1
            var index = 1
            while (index < text.length) {
                val ch = text[index]
                if (ch == '\\' && first == '"') {
                    index += 2
                    continue
                }
                if (ch == first) {
                    end = index
                    break
                }
                index++
            }
            if (end > 0) {
                val raw = text.substring(1, end)
                return if (first == '"') unescapeDoubleQuoted(raw) else raw.replace("''", "'")
            }
            return text.substring(1).trim()
        }
        val comment = Regex("\\s+#").find(text)
        return (if (comment != null) text.substring(0, comment.range.first) else text).trim()
    }

    private fun unescapeDoubleQuoted(text: String): String {
        val builder = StringBuilder(text.length)
        var index = 0
        while (index < text.length) {
            val ch = text[index]
            if (ch == '\\' && index + 1 < text.length) {
                when (val next = text[index + 1]) {
                    'n' -> builder.append('\n')
                    'r' -> builder.append('\r')
                    't' -> builder.append('\t')
                    '"' -> builder.append('"')
                    '\\' -> builder.append('\\')
                    else -> builder.append(next)
                }
                index += 2
            } else {
                builder.append(ch)
                index++
            }
        }
        return builder.toString()
    }
}
