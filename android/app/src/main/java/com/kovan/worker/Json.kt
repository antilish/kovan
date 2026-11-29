package com.kovan.worker

class JsonException(message: String) : Exception(message)

/**
 * Küçük, bağımlılıksız JSON okuyucu/yazıcı.
 * Okuma: Map<String, Any?>, List<Any?>, String, Long, Double, Boolean, null.
 */
object Json {
    fun parse(text: String): Any? {
        val parser = Parser(text)
        val value = parser.readValue(0)
        parser.skipWhitespace()
        if (!parser.atEnd()) {
            throw JsonException("Beklenmeyen karakter, konum ${parser.position}")
        }
        return value
    }

    fun stringify(value: Any?): String {
        val out = StringBuilder()
        write(out, value)
        return out.toString()
    }

    private fun write(out: StringBuilder, value: Any?) {
        when (value) {
            null -> out.append("null")
            is Boolean -> out.append(if (value) "true" else "false")
            is Int, is Long, is Short, is Byte -> out.append(value.toString())
            is Double ->
                if (value.isNaN() || value.isInfinite()) out.append("null")
                else out.append(value.toString())
            is Float ->
                if (value.isNaN() || value.isInfinite()) out.append("null")
                else out.append(value.toString())
            is String -> writeString(out, value)
            is Map<*, *> -> {
                out.append('{')
                var first = true
                for ((key, item) in value) {
                    if (!first) out.append(',')
                    first = false
                    writeString(out, key.toString())
                    out.append(':')
                    write(out, item)
                }
                out.append('}')
            }
            is Iterable<*> -> {
                out.append('[')
                var first = true
                for (item in value) {
                    if (!first) out.append(',')
                    first = false
                    write(out, item)
                }
                out.append(']')
            }
            is Array<*> -> write(out, value.asList())
            else -> writeString(out, value.toString())
        }
    }

    private fun writeString(out: StringBuilder, text: String) {
        out.append('"')
        for (ch in text) {
            when {
                ch == '"' -> out.append("\\\"")
                ch == '\\' -> out.append("\\\\")
                ch == '\n' -> out.append("\\n")
                ch == '\r' -> out.append("\\r")
                ch == '\t' -> out.append("\\t")
                ch.code < 0x20 -> out.append("\\u%04x".format(ch.code))
                else -> out.append(ch)
            }
        }
        out.append('"')
    }

    private class Parser(private val text: String) {
        var position = 0

        fun atEnd(): Boolean = position >= text.length

        fun skipWhitespace() {
            while (position < text.length) {
                val ch = text[position]
                if (ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r') position++ else break
            }
        }

        fun readValue(depth: Int): Any? {
            if (depth > 64) throw JsonException("JSON çok derin")
            skipWhitespace()
            if (atEnd()) throw JsonException("Beklenmedik son")
            val ch = text[position]
            return when {
                ch == '{' -> readObject(depth)
                ch == '[' -> readArray(depth)
                ch == '"' -> readString()
                ch == 't' -> literal("true", true)
                ch == 'f' -> literal("false", false)
                ch == 'n' -> literal("null", null)
                ch == '-' || ch in '0'..'9' -> readNumber()
                else -> throw JsonException("Beklenmeyen karakter '$ch', konum $position")
            }
        }

        private fun literal(word: String, value: Any?): Any? {
            if (!text.startsWith(word, position)) {
                throw JsonException("Geçersiz değer, konum $position")
            }
            position += word.length
            return value
        }

        private fun readObject(depth: Int): Map<String, Any?> {
            val result = LinkedHashMap<String, Any?>()
            position++ // {
            skipWhitespace()
            if (!atEnd() && text[position] == '}') {
                position++
                return result
            }
            while (true) {
                skipWhitespace()
                if (atEnd() || text[position] != '"') {
                    throw JsonException("Anahtar bekleniyordu, konum $position")
                }
                val key = readString()
                skipWhitespace()
                if (atEnd() || text[position] != ':') {
                    throw JsonException("':' bekleniyordu, konum $position")
                }
                position++
                result[key] = readValue(depth + 1)
                skipWhitespace()
                if (atEnd()) throw JsonException("Beklenmedik son")
                val next = text[position++]
                if (next == '}') return result
                if (next != ',') throw JsonException("',' veya '}' bekleniyordu")
            }
        }

        private fun readArray(depth: Int): List<Any?> {
            val result = ArrayList<Any?>()
            position++ // [
            skipWhitespace()
            if (!atEnd() && text[position] == ']') {
                position++
                return result
            }
            while (true) {
                result.add(readValue(depth + 1))
                skipWhitespace()
                if (atEnd()) throw JsonException("Beklenmedik son")
                val next = text[position++]
                if (next == ']') return result
                if (next != ',') throw JsonException("',' veya ']' bekleniyordu")
            }
        }

        private fun readString(): String {
            val out = StringBuilder()
            position++ // açılış "
            while (true) {
                if (atEnd()) throw JsonException("Kapanmamış metin")
                val ch = text[position++]
                when {
                    ch == '"' -> return out.toString()
                    ch == '\\' -> {
                        if (atEnd()) throw JsonException("Geçersiz kaçış")
                        when (val esc = text[position++]) {
                            '"' -> out.append('"')
                            '\\' -> out.append('\\')
                            '/' -> out.append('/')
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000C')
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            't' -> out.append('\t')
                            'u' -> {
                                if (position + 4 > text.length) {
                                    throw JsonException("Geçersiz \\u kaçışı")
                                }
                                val code = text.substring(position, position + 4).toIntOrNull(16)
                                    ?: throw JsonException("Geçersiz \\u kaçışı")
                                out.append(code.toChar())
                                position += 4
                            }
                            else -> throw JsonException("Bilinmeyen kaçış '\\$esc'")
                        }
                    }
                    else -> out.append(ch)
                }
            }
        }

        private fun readNumber(): Any {
            val start = position
            while (position < text.length && text[position] in "+-0123456789.eE") position++
            val raw = text.substring(start, position)
            val isFloat = raw.any { it == '.' || it == 'e' || it == 'E' }
            if (!isFloat) {
                raw.toLongOrNull()?.let { return it }
            }
            return raw.toDoubleOrNull() ?: throw JsonException("Geçersiz sayı '$raw'")
        }
    }
}
