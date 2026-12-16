package com.pevek.core

/**
 * Bağımlılıksız küçük JSON okuyucu/yazıcı.
 * Hem CloudStream eklentisinde hem Pêvek uygulamasında aynı kod çalışsın diye kütüphane kullanılmaz.
 * Nesneler LinkedHashMap<String, Any?>, diziler List<Any?>, sayılar Long ya da Double olur.
 */
object MiniJson {

    fun parse(text: String): Any? {
        val p = Parser(text)
        p.skipWs()
        val v = p.readValue()
        p.skipWs()
        if (p.i < text.length) p.fail("Fazladan karakter")
        return v
    }

    fun stringify(value: Any?, indent: Int = 2): String {
        val sb = StringBuilder()
        write(sb, value, indent, 0)
        return sb.toString()
    }

    private fun write(sb: StringBuilder, v: Any?, indent: Int, level: Int) {
        when (v) {
            null -> sb.append("null")
            is String -> quote(sb, v)
            is Boolean -> sb.append(v)
            is Double -> if (v % 1.0 == 0.0 && !v.isInfinite()) sb.append(v.toLong()) else sb.append(v)
            is Float -> write(sb, v.toDouble(), indent, level)
            is Number -> sb.append(v)
            is Map<*, *> -> {
                if (v.isEmpty()) { sb.append("{}"); return }
                sb.append('{')
                var first = true
                for ((k, value) in v) {
                    if (!first) sb.append(',')
                    first = false
                    newline(sb, indent, level + 1)
                    quote(sb, k.toString())
                    sb.append(if (indent > 0) ": " else ":")
                    write(sb, value, indent, level + 1)
                }
                newline(sb, indent, level)
                sb.append('}')
            }
            is Iterable<*> -> {
                val list = v.toList()
                if (list.isEmpty()) { sb.append("[]"); return }
                val simple = list.all { it == null || it is String || it is Number || it is Boolean } &&
                    list.sumOf { (it?.toString()?.length ?: 4) + 4 } < 70
                sb.append('[')
                list.forEachIndexed { idx, item ->
                    if (idx > 0) sb.append(if (simple && indent > 0) ", " else ",")
                    if (!simple) newline(sb, indent, level + 1)
                    write(sb, item, indent, level + 1)
                }
                if (!simple) newline(sb, indent, level)
                sb.append(']')
            }
            is Array<*> -> write(sb, v.toList(), indent, level)
            else -> quote(sb, v.toString())
        }
    }

    private fun newline(sb: StringBuilder, indent: Int, level: Int) {
        if (indent <= 0) return
        sb.append('\n')
        repeat(indent * level) { sb.append(' ') }
    }

    private fun quote(sb: StringBuilder, s: String) {
        sb.append('"')
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                else -> if (c < ' ') sb.append(String.format("\\u%04x", c.code)) else sb.append(c)
            }
        }
        sb.append('"')
    }

    private class Parser(val s: String) {
        var i = 0

        fun fail(msg: String): Nothing = throw IllegalArgumentException("JSON hatası ($msg), konum $i")

        fun skipWs() {
            while (i < s.length && s[i].isWhitespace()) i++
        }

        fun readValue(): Any? {
            skipWs()
            if (i >= s.length) fail("Beklenmeyen son")
            return when (val c = s[i]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> readString()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> if (c == '-' || c.isDigit()) readNumber() else fail("Beklenmeyen '$c'")
            }
        }

        private fun literal(word: String, v: Any?): Any? {
            if (!s.startsWith(word, i)) fail("Geçersiz değer")
            i += word.length
            return v
        }

        private fun readObject(): Map<String, Any?> {
            val m = LinkedHashMap<String, Any?>()
            i++
            skipWs()
            if (i < s.length && s[i] == '}') { i++; return m }
            while (true) {
                skipWs()
                if (i >= s.length || s[i] != '"') fail("Anahtar bekleniyordu")
                val k = readString()
                skipWs()
                if (i >= s.length || s[i] != ':') fail("':' bekleniyordu")
                i++
                m[k] = readValue()
                skipWs()
                if (i >= s.length) fail("Nesne kapanmadı")
                when (s[i]) {
                    ',' -> i++
                    '}' -> { i++; return m }
                    else -> fail("',' ya da '}' bekleniyordu")
                }
            }
        }

        private fun readArray(): List<Any?> {
            val l = ArrayList<Any?>()
            i++
            skipWs()
            if (i < s.length && s[i] == ']') { i++; return l }
            while (true) {
                l.add(readValue())
                skipWs()
                if (i >= s.length) fail("Dizi kapanmadı")
                when (s[i]) {
                    ',' -> i++
                    ']' -> { i++; return l }
                    else -> fail("',' ya da ']' bekleniyordu")
                }
            }
        }

        private fun readString(): String {
            val sb = StringBuilder()
            i++
            while (true) {
                if (i >= s.length) fail("Metin kapanmadı")
                val c = s[i++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (i >= s.length) fail("Kaçış hatası")
                        when (val e = s[i++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (i + 4 > s.length) fail("Unicode hatası")
                                sb.append(s.substring(i, i + 4).toInt(16).toChar())
                                i += 4
                            }
                            else -> fail("Bilinmeyen kaçış '\\$e'")
                        }
                    }
                    else -> sb.append(c)
                }
            }
        }

        private fun readNumber(): Any {
            val start = i
            if (s[i] == '-') i++
            while (i < s.length && (s[i].isDigit() || s[i] in ".eE+-")) i++
            val t = s.substring(start, i)
            return if (t.any { it == '.' || it == 'e' || it == 'E' }) t.toDouble() else (t.toLongOrNull() ?: t.toDouble())
        }
    }
}
