package com.pulsebridge.core

import java.util.Locale

/**
 * Dependency-free JSON codec for syncing ECG sessions, BP readings, and calibration models
 * between the Galaxy Watch 8 (:wear) and OnePlus 13S (:mobile) and persisting to filesDir.
 */
object SignalJsonCodec {

    fun encodeEcgSession(s: EcgSession): String = buildString {
        append('{')
        appendField("id", s.id); append(',')
        append("\"ts\":").append(s.timestampEpochMs).append(',')
        append("\"dur\":").append(s.durationSec).append(',')
        append("\"fs\":").append(s.sampleRateHz).append(',')
        append("\"pfs\":").append(s.ppgSampleRateHz).append(',')
        appendField("origin", s.origin.name); append(',')
        appendField("wrist", s.wrist); append(',')
        append("\"samples\":").appendFloatArray(s.samplesMv); append(',')
        append("\"ppg\":").appendFloatArray(s.ppgSamples); append(',')
        append("\"rpeaks\":").appendIntArray(s.rPeakIndices); append(',')
        append("\"hr\":").append(s.heartRateBpm).append(',')
        append("\"sdnn\":").append(formatDouble(s.sdnnMs)).append(',')
        append("\"rmssd\":").append(formatDouble(s.rmssdMs)).append(',')
        append("\"pnn50\":").append(formatDouble(s.pnn50Percent)).append(',')
        append("\"qual\":").append(formatDouble(s.signalQualityScore)).append(',')
        appendField("rhythm", s.rhythmStatus.name); append(',')
        append("\"pat\":").append(s.patMedianMs?.let { formatDouble(it) } ?: "null").append(',')
        append("\"sys\":").append(s.estimatedSystolic?.toString() ?: "null").append(',')
        append("\"dia\":").append(s.estimatedDiastolic?.toString() ?: "null").append(',')
        append("\"symptoms\":").appendStringArray(s.symptoms); append(',')
        appendField("note", s.note)
        append('}')
    }

    fun decodeEcgSession(json: String): EcgSession {
        val map = parseObject(json)
        return EcgSession(
            id = map.str("id"),
            timestampEpochMs = map.long("ts"),
            durationSec = map.int("dur", 30),
            sampleRateHz = map.int("fs", 500),
            ppgSampleRateHz = map.int("pfs", 100),
            origin = runCatching { DataOrigin.valueOf(map.str("origin")) }
                .getOrDefault(DataOrigin.SAMSUNG_SENSOR_SDK),
            wrist = map.str("wrist", "Left"),
            samplesMv = map.floatList("samples"),
            ppgSamples = map.floatList("ppg"),
            rPeakIndices = map.intList("rpeaks"),
            heartRateBpm = map.int("hr"),
            sdnnMs = map.double("sdnn"),
            rmssdMs = map.double("rmssd"),
            pnn50Percent = map.double("pnn50"),
            signalQualityScore = map.double("qual"),
            rhythmStatus = runCatching { RhythmStatus.valueOf(map.str("rhythm")) }
                .getOrDefault(RhythmStatus.INCONCLUSIVE),
            patMedianMs = map.optDouble("pat"),
            estimatedSystolic = map.optInt("sys"),
            estimatedDiastolic = map.optInt("dia"),
            symptoms = map.stringList("symptoms"),
            note = map.str("note", "")
        )
    }

    fun encodeBpReading(r: BpReading): String = buildString {
        append('{')
        appendField("id", r.id); append(',')
        append("\"ts\":").append(r.timestampEpochMs).append(',')
        append("\"sys\":").append(r.systolicMmHg).append(',')
        append("\"dia\":").append(r.diastolicMmHg).append(',')
        append("\"pulse\":").append(r.pulseBpm).append(',')
        appendField("origin", r.origin.name); append(',')
        append("\"pat\":").append(r.patMs?.let { formatDouble(it) } ?: "null").append(',')
        appendField("arm", r.arm); append(',')
        appendField("posture", r.posture); append(',')
        appendField("note", r.note); append(',')
        append("\"ecgId\":").append(r.linkedEcgSessionId?.let { quote(it) } ?: "null")
        append('}')
    }

    fun decodeBpReading(json: String): BpReading {
        val map = parseObject(json)
        return BpReading(
            id = map.str("id"),
            timestampEpochMs = map.long("ts"),
            systolicMmHg = map.int("sys"),
            diastolicMmHg = map.int("dia"),
            pulseBpm = map.int("pulse"),
            origin = runCatching { DataOrigin.valueOf(map.str("origin")) }
                .getOrDefault(DataOrigin.CUFF_MANUAL),
            patMs = map.optDouble("pat"),
            arm = map.str("arm", "Left"),
            posture = map.str("posture", "Seated"),
            note = map.str("note", ""),
            linkedEcgSessionId = map.optStr("ecgId")
        )
    }

    fun encodeCalibrationModel(m: BpCalibrationModel): String = buildString {
        append('{')
        append("\"calAt\":").append(m.calibratedAtEpochMs).append(',')
        append("\"expAt\":").append(m.expiresAtEpochMs).append(',')
        append("\"iSys\":").append(formatDouble(m.interceptSys)).append(',')
        append("\"sSys\":").append(formatDouble(m.slopeSys)).append(',')
        append("\"iDia\":").append(formatDouble(m.interceptDia)).append(',')
        append("\"sDia\":").append(formatDouble(m.slopeDia)).append(',')
        append("\"refPat\":").append(formatDouble(m.referencePatMs)).append(',')
        append("\"refSys\":").append(formatDouble(m.referenceSys)).append(',')
        append("\"refDia\":").append(formatDouble(m.referenceDia)).append(',')
        appendField("mode", m.mode); append(',')
        append("\"pts\":[")
        m.calibrationPoints.forEachIndexed { idx, p ->
            if (idx > 0) append(',')
            append("{\"ts\":").append(p.timestampEpochMs)
                .append(",\"sys\":").append(p.cuffSystolicMmHg)
                .append(",\"dia\":").append(p.cuffDiastolicMmHg)
                .append(",\"pat\":").append(formatDouble(p.patMs))
                .append('}')
        }
        append("]}")
    }

    fun decodeCalibrationModel(json: String): BpCalibrationModel {
        val map = parseObject(json)
        val ptsRaw = map["pts"] as? List<*> ?: emptyList<Any>()
        val pts = ptsRaw.mapNotNull { item ->
            @Suppress("UNCHECKED_CAST")
            val p = item as? Map<String, Any?> ?: return@mapNotNull null
            BpCalibrationPoint(
                timestampEpochMs = p.long("ts"),
                cuffSystolicMmHg = p.int("sys"),
                cuffDiastolicMmHg = p.int("dia"),
                patMs = p.double("pat")
            )
        }
        return BpCalibrationModel(
            calibratedAtEpochMs = map.long("calAt"),
            expiresAtEpochMs = map.long("expAt"),
            interceptSys = map.double("iSys"),
            slopeSys = map.double("sSys"),
            interceptDia = map.double("iDia"),
            slopeDia = map.double("sDia"),
            referencePatMs = map.double("refPat"),
            referenceSys = map.double("refSys"),
            referenceDia = map.double("refDia"),
            calibrationPoints = pts,
            mode = map.str("mode", "single_offset_fallback")
        )
    }

    fun encodeEcgList(items: List<EcgSession>): String =
        items.joinToString(",", prefix = "[", postfix = "]") { encodeEcgSession(it) }

    fun decodeEcgList(json: String): List<EcgSession> = decodeEcgSessionList(json)

    fun encodeBpList(items: List<BpReading>): String =
        items.joinToString(",", prefix = "[", postfix = "]") { encodeBpReading(it) }

    fun decodeBpList(json: String): List<BpReading> {
        val trimmed = json.trim()
        if (trimmed.isEmpty() || trimmed == "[]") return emptyList()
        val arr = parseTopLevelRawObjects(trimmed)
        return arr.mapNotNull { raw -> runCatching { decodeBpReading(raw) }.getOrNull() }
    }

    fun decodeEcgSessionList(json: String): List<EcgSession> {
        val trimmed = json.trim()
        if (trimmed.isEmpty() || trimmed == "[]") return emptyList()
        val arr = parseTopLevelRawObjects(trimmed)
        return arr.mapNotNull { raw -> runCatching { decodeEcgSession(raw) }.getOrNull() }
    }

    fun ecgSessionToCsv(session: EcgSession): String = buildString {
        val effectiveFs = if (session.durationSec > 0 && session.samplesMv.isNotEmpty()) {
            session.samplesMv.size.toDouble() / session.durationSec.toDouble()
        } else {
            session.sampleRateHz.toDouble().coerceAtLeast(1.0)
        }
        appendLine("# PulseBridge ECG Recording")
        appendLine("# id=${session.id},timestamp=${session.timestampEpochMs},fs_hz=${String.format(Locale.US, "%.2f", effectiveFs)},source_fs_hz=${session.sampleRateHz},duration_sec=${session.durationSec},origin=${session.origin.name}")
        appendLine("# rhythm=${session.rhythmStatus.displayName},hr_bpm=${session.heartRateBpm},sdnn_ms=${formatDouble(session.sdnnMs)},rmssd_ms=${formatDouble(session.rmssdMs)},pnn50=${formatDouble(session.pnn50Percent)}")
        appendLine("sample_index,time_sec,ecg_mv")
        session.samplesMv.forEachIndexed { idx, mv ->
            append(idx).append(',')
                .append(String.format(Locale.US, "%.4f", idx / effectiveFs)).append(',')
                .append(String.format(Locale.US, "%.4f", mv))
                .append('\n')
        }
    }

    private fun StringBuilder.appendField(key: String, value: String) {
        append(quote(key)).append(':').append(quote(value))
    }

    private fun StringBuilder.appendFloatArray(list: List<Float>) {
        append('[')
        list.forEachIndexed { i, v ->
            if (i > 0) append(',')
            append(String.format(Locale.US, "%.4f", v))
        }
        append(']')
    }

    private fun StringBuilder.appendIntArray(list: List<Int>) {
        append('[')
        list.forEachIndexed { i, v ->
            if (i > 0) append(',')
            append(v)
        }
        append(']')
    }

    private fun StringBuilder.appendStringArray(list: List<String>) {
        append('[')
        list.forEachIndexed { i, v ->
            if (i > 0) append(',')
            append(quote(v))
        }
        append(']')
    }

    private fun quote(s: String): String = buildString {
        append('"')
        for (c in s) {
            when (c) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(c)
            }
        }
        append('"')
    }

    private fun formatDouble(d: Double): String =
        if (d.isFinite()) String.format(Locale.US, "%.4f", d) else "0.0"

    private fun parseObject(json: String): Map<String, Any?> {
        return JsonParser(json.trim()).parseObject()
    }

    private fun parseTopLevelRawObjects(json: String): List<String> {
        val result = ArrayList<String>()
        var depth = 0
        var inString = false
        var escape = false
        var objStart = -1
        for (i in json.indices) {
            val c = json[i]
            if (escape) { escape = false; continue }
            if (c == '\\' && inString) { escape = true; continue }
            if (c == '"') { inString = !inString; continue }
            if (inString) continue
            if (c == '{') {
                if (depth == 0) objStart = i
                depth++
            } else if (c == '}') {
                depth--
                if (depth == 0 && objStart >= 0) {
                    result.add(json.substring(objStart, i + 1))
                    objStart = -1
                }
            }
        }
        return result
    }

    private fun Map<String, Any?>.str(key: String, default: String = ""): String =
        this[key] as? String ?: default

    private fun Map<String, Any?>.optStr(key: String): String? =
        this[key] as? String

    private fun Map<String, Any?>.int(key: String, default: Int = 0): Int =
        (this[key] as? Number)?.toInt() ?: default

    private fun Map<String, Any?>.optInt(key: String): Int? =
        (this[key] as? Number)?.toInt()

    private fun Map<String, Any?>.long(key: String, default: Long = 0L): Long =
        (this[key] as? Number)?.toLong() ?: default

    private fun Map<String, Any?>.double(key: String, default: Double = 0.0): Double =
        (this[key] as? Number)?.toDouble() ?: default

    private fun Map<String, Any?>.optDouble(key: String): Double? =
        (this[key] as? Number)?.toDouble()

    private fun Map<String, Any?>.floatList(key: String): List<Float> =
        (this[key] as? List<*>)?.mapNotNull { (it as? Number)?.toFloat() } ?: emptyList()

    private fun Map<String, Any?>.intList(key: String): List<Int> =
        (this[key] as? List<*>)?.mapNotNull { (it as? Number)?.toInt() } ?: emptyList()

    private fun Map<String, Any?>.stringList(key: String): List<String> =
        (this[key] as? List<*>)?.mapNotNull { it as? String } ?: emptyList()

    private class JsonParser(private val s: String) {
        private var pos = 0

        fun parseValue(): Any? {
            skipWs()
            if (pos >= s.length) return null
            return when (s[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> { pos += 4; true }
                'f' -> { pos += 5; false }
                'n' -> { pos += 4; null }
                else -> parseNumber()
            }
        }

        fun parseObject(): Map<String, Any?> {
            val map = LinkedHashMap<String, Any?>()
            expect('{')
            skipWs()
            if (peek() == '}') { pos++; return map }
            while (pos < s.length) {
                skipWs()
                val key = parseString()
                skipWs()
                expect(':')
                val value = parseValue()
                map[key] = value
                skipWs()
                if (peek() == ',') { pos++; continue }
                if (peek() == '}') { pos++; break }
                break
            }
            return map
        }

        fun parseArray(): List<Any?> {
            val list = ArrayList<Any?>()
            expect('[')
            skipWs()
            if (peek() == ']') { pos++; return list }
            while (pos < s.length) {
                list.add(parseValue())
                skipWs()
                if (peek() == ',') { pos++; continue }
                if (peek() == ']') { pos++; break }
                break
            }
            return list
        }

        private fun parseString(): String {
            expect('"')
            val sb = StringBuilder()
            while (pos < s.length) {
                val c = s[pos++]
                if (c == '"') break
                if (c == '\\' && pos < s.length) {
                    val esc = s[pos++]
                    when (esc) {
                        '\\' -> sb.append('\\')
                        '"' -> sb.append('"')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> if (pos + 4 <= s.length) {
                            sb.append(s.substring(pos, pos + 4).toInt(16).toChar())
                            pos += 4
                        }
                        else -> sb.append(esc)
                    }
                } else {
                    sb.append(c)
                }
            }
            return sb.toString()
        }

        private fun parseNumber(): Number {
            val start = pos
            while (pos < s.length && (s[pos].isDigit() || s[pos] in "-+.eE")) pos++
            val token = s.substring(start, pos)
            return if (token.contains('.') || token.contains('e') || token.contains('E')) {
                token.toDoubleOrNull() ?: 0.0
            } else {
                token.toLongOrNull() ?: 0L
            }
        }

        private fun skipWs() {
            while (pos < s.length && s[pos].isWhitespace()) pos++
        }

        private fun peek(): Char = if (pos < s.length) s[pos] else '\u0000'

        private fun expect(ch: Char) {
            skipWs()
            if (pos < s.length && s[pos] == ch) pos++
        }
    }
}
