package com.streamplayer.core

/** Um programa do guia (EPG) já com horários em epoch ms. */
data class EpgEntry(
    val channelId: String,
    val title: String,
    val description: String,
    val startMs: Long,
    val stopMs: Long,
)

/** Canal declarado no XMLTV. */
data class EpgChannel(
    val id: String,
    val displayName: String,
)

data class XmltvGuide(
    val channels: List<EpgChannel>,
    val programmes: List<EpgEntry>,
) {
    /** Programa atual e o próximo de um canal (pro "agora/seguinte" da grade). */
    fun nowNext(
        channelId: String,
        nowMs: Long,
    ): Pair<EpgEntry?, EpgEntry?> {
        val list = programmes.filter { it.channelId == channelId }.sortedBy { it.startMs }
        val idx = list.indexOfFirst { nowMs >= it.startMs && nowMs < it.stopMs }
        if (idx < 0) {
            val next = list.firstOrNull { it.startMs > nowMs }
            return null to next
        }
        return list[idx] to list.getOrNull(idx + 1)
    }
}

/**
 * Parser XMLTV enxuto e sem dependências (funciona igual na JVM e no Android).
 * Tolera os formatos reais dos painéis: atributos em qualquer ordem, CDATA e entidades XML.
 */
object XmltvParser {
    fun parse(xml: String): XmltvGuide {
        val channels = mutableListOf<EpgChannel>()
        val programmes = mutableListOf<EpgEntry>()

        var i = 0
        val n = xml.length
        while (i < n) {
            val lt = xml.indexOf('<', i)
            if (lt < 0) break
            when {
                xml.startsWith("<channel", lt) && isTagBoundary(xml, lt + 8) -> {
                    val gt = findTagEnd(xml, lt)
                    if (gt < 0) break
                    val attrs = parseAttrs(xml.substring(lt, gt + 1))
                    val close = xml.indexOf("</channel>", gt)
                    val body = if (close > gt) xml.substring(gt + 1, close) else ""
                    val name = extractTagText(body, "display-name")
                    attrs["id"]?.let { channels.add(EpgChannel(it, decode(name))) }
                    i = if (close > gt) close + 10 else gt + 1
                }
                xml.startsWith("<programme", lt) && isTagBoundary(xml, lt + 10) -> {
                    val gt = findTagEnd(xml, lt)
                    if (gt < 0) break
                    val attrs = parseAttrs(xml.substring(lt, gt + 1))
                    val close = xml.indexOf("</programme>", gt)
                    val body = if (close > gt) xml.substring(gt + 1, close) else ""
                    val start = attrs["start"]?.let { parseXmltvTime(it) } ?: 0L
                    val stop = attrs["stop"]?.let { parseXmltvTime(it) } ?: 0L
                    val channel = attrs["channel"] ?: ""
                    if (channel.isNotEmpty() && start > 0) {
                        programmes.add(
                            EpgEntry(
                                channelId = channel,
                                title = decode(extractTagText(body, "title")),
                                description = decode(extractTagText(body, "desc")),
                                startMs = start,
                                stopMs = stop,
                            ),
                        )
                    }
                    i = if (close > gt) close + 12 else gt + 1
                }
                else -> i = lt + 1
            }
        }
        return XmltvGuide(channels, programmes)
    }

    private fun isTagBoundary(
        s: String,
        idx: Int,
    ): Boolean = idx >= s.length || s[idx] == ' ' || s[idx] == '>' || s[idx] == '/' || s[idx] == '\t' || s[idx] == '\n' || s[idx] == '\r'

    private fun findTagEnd(
        s: String,
        from: Int,
    ): Int {
        var inQuotes = false
        var quote = ' '
        var i = from
        while (i < s.length) {
            val c = s[i]
            if (inQuotes) {
                if (c == quote) inQuotes = false
            } else if (c == '"' || c == '\'') {
                inQuotes = true
                quote = c
            } else if (c == '>') {
                return i
            }
            i++
        }
        return -1
    }

    private fun parseAttrs(tag: String): Map<String, String> {
        val out = mutableMapOf<String, String>()
        var i = 0
        while (i < tag.length) {
            val eq = tag.indexOf('=', i)
            if (eq < 0) break
            var nameStart = eq - 1
            while (nameStart >= 0 && (tag[nameStart].isLetterOrDigit() || tag[nameStart] == '-' || tag[nameStart] == '_' || tag[nameStart] == ':')) nameStart--
            val name = tag.substring(nameStart + 1, eq).trim()
            var j = eq + 1
            while (j < tag.length && tag[j].isWhitespace()) j++
            if (j >= tag.length) break
            val q = tag[j]
            if (q != '"' && q != '\'') {
                i = eq + 1
                continue
            }
            val end = tag.indexOf(q, j + 1)
            if (end < 0) break
            if (name.isNotEmpty()) out[name] = decode(tag.substring(j + 1, end))
            i = end + 1
        }
        return out
    }

    private fun extractTagText(
        body: String,
        tag: String,
    ): String {
        val open = body.indexOf("<$tag")
        if (open < 0) return ""
        val gt = body.indexOf('>', open)
        if (gt < 0) return ""
        if (body.getOrNull(gt - 1) == '/') return ""
        val close = body.indexOf("</$tag>", gt)
        if (close < 0) return ""
        return body.substring(gt + 1, close).trim()
    }

    /** Decodifica CDATA e as entidades XML básicas + numéricas. */
    fun decode(raw: String): String {
        var s = raw
        if (s.contains("<![CDATA[")) {
            val sb = StringBuilder()
            var i = 0
            while (i < s.length) {
                val start = s.indexOf("<![CDATA[", i)
                if (start < 0) {
                    sb.append(s.substring(i))
                    break
                }
                sb.append(s.substring(i, start))
                val end = s.indexOf("]]>", start)
                if (end < 0) {
                    sb.append(s.substring(start + 9))
                    break
                }
                sb.append(s.substring(start + 9, end))
                i = end + 3
            }
            s = sb.toString()
        }
        if (!s.contains('&')) return s
        val sb = StringBuilder()
        var i = 0
        while (i < s.length) {
            val amp = s.indexOf('&', i)
            if (amp < 0) {
                sb.append(s.substring(i))
                break
            }
            sb.append(s.substring(i, amp))
            val semi = s.indexOf(';', amp)
            if (semi < 0 || semi - amp > 10) {
                sb.append('&')
                i = amp + 1
                continue
            }
            val ent = s.substring(amp + 1, semi)
            when {
                ent == "amp" -> sb.append('&')
                ent == "lt" -> sb.append('<')
                ent == "gt" -> sb.append('>')
                ent == "quot" -> sb.append('"')
                ent == "apos" -> sb.append('\'')
                ent.startsWith("#x") || ent.startsWith("#X") ->
                    ent.substring(2).toIntOrNull(16)?.let { sb.append(it.toChar()) } ?: sb.append('&').append(ent).append(';')
                ent.startsWith("#") ->
                    ent.substring(1).toIntOrNull()?.let { sb.append(it.toChar()) } ?: sb.append('&').append(ent).append(';')
                else -> sb.append('&').append(ent).append(';')
            }
            i = semi + 1
        }
        return sb.toString()
    }

    /**
     * Converte o horário XMLTV ("yyyyMMddHHmmss +0000", "-0300", "UTC" ou sem zona = UTC)
     * pra epoch ms. Matemática de calendário própria — sem depender de fuso do aparelho.
     */
    fun parseXmltvTime(raw: String): Long {
        val s = raw.trim()
        if (s.length < 14) return 0L
        val digits = s.substring(0, 14)
        if (!digits.all { it.isDigit() }) return 0L
        val year = digits.substring(0, 4).toInt()
        val month = digits.substring(4, 6).toInt()
        val day = digits.substring(6, 8).toInt()
        val hour = digits.substring(8, 10).toInt()
        val min = digits.substring(10, 12).toInt()
        val sec = digits.substring(12, 14).toInt()

        var offsetMinutes = 0
        val rest = s.substring(14).trim()
        if (rest.isNotEmpty() && !rest.equals("UTC", ignoreCase = true) && !rest.equals("GMT", ignoreCase = true)) {
            val sign =
                when (rest[0]) {
                    '-' -> -1
                    '+' -> 1
                    else -> 0
                }
            val num = rest.filter { it.isDigit() }
            if (sign != 0 && num.length >= 3) {
                val padded = num.padStart(4, '0')
                val oh = padded.substring(0, 2).toInt()
                val om = padded.substring(2, 4).toInt()
                offsetMinutes = sign * (oh * 60 + om)
            }
        }
        val days = daysFromCivil(year, month, day)
        val epochSec = days * 86400L + hour * 3600L + min * 60L + sec - offsetMinutes * 60L
        return epochSec * 1000L
    }

    /** Dias desde 1970-01-01 (algoritmo civil de Howard Hinnant). */
    private fun daysFromCivil(
        y0: Int,
        m: Int,
        d: Int,
    ): Long {
        val y = if (m <= 2) y0 - 1 else y0
        val era = Math.floorDiv(y, 400)
        val yoe = y - era * 400
        val mp = (m + 9) % 12
        val doy = (153 * mp + 2) / 5 + d - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146097L + doe - 719468L
    }
}
