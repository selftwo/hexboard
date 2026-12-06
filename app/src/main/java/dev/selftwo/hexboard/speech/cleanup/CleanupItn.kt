package dev.selftwo.hexboard.speech.cleanup

import java.math.BigInteger

/** Closed-grammar inverse text normalization & clock-time formatting matching Hex's `itn.rs` and `clock.rs`.
 * Only spans tagged by the model are formatted; unrecognized spans return null and keep the original words. */
internal object CleanupItn {
    enum class Kind { Number, Unit, Email, Url, Code }

    private val ONES = mapOf(
        "zero" to 0L, "oh" to 0L, "one" to 1L, "two" to 2L, "three" to 3L, "four" to 4L,
        "five" to 5L, "six" to 6L, "seven" to 7L, "eight" to 8L, "nine" to 9L, "ten" to 10L,
        "eleven" to 11L, "twelve" to 12L, "thirteen" to 13L, "fourteen" to 14L, "fifteen" to 15L,
        "sixteen" to 16L, "seventeen" to 17L, "eighteen" to 18L, "nineteen" to 19L,
    )
    private val TENS = mapOf(
        "twenty" to 20L, "thirty" to 30L, "forty" to 40L, "fifty" to 50L,
        "sixty" to 60L, "seventy" to 70L, "eighty" to 80L, "ninety" to 90L,
    )
    private val SCALES = mapOf("thousand" to 1_000L, "million" to 1_000_000L, "billion" to 1_000_000_000L)
    private val ORDINALS = mapOf(
        "first" to (1L to "st"), "second" to (2L to "nd"), "third" to (3L to "rd"), "fourth" to (4L to "th"),
        "fifth" to (5L to "th"), "sixth" to (6L to "th"), "seventh" to (7L to "th"), "eighth" to (8L to "th"),
        "ninth" to (9L to "th"), "tenth" to (10L to "th"), "eleventh" to (11L to "th"), "twelfth" to (12L to "th"),
        "thirteenth" to (13L to "th"), "fourteenth" to (14L to "th"), "fifteenth" to (15L to "th"),
        "sixteenth" to (16L to "th"), "seventeenth" to (17L to "th"), "eighteenth" to (18L to "th"),
        "nineteenth" to (19L to "th"), "twentieth" to (20L to "th"), "thirtieth" to (30L to "th"),
        "fortieth" to (40L to "th"), "fiftieth" to (50L to "th"), "sixtieth" to (60L to "th"),
        "seventieth" to (70L to "th"), "eightieth" to (80L to "th"), "ninetieth" to (90L to "th"),
    )
    private val CURRENCIES = mapOf(
        "dollar" to "$", "dollars" to "$", "buck" to "$", "bucks" to "$",
        "euro" to "\u20AC", "euros" to "\u20AC", "pound" to "\u00A3", "pounds" to "\u00A3",
    )
    private val UNITS = mapOf(
        "millisecond" to "millisecond", "milliseconds" to "milliseconds", "ms" to "ms",
        "second" to "second", "seconds" to "seconds", "sec" to "s", "secs" to "s",
        "minute" to "minute", "minutes" to "minutes", "min" to "min", "mins" to "min",
        "hour" to "hour", "hours" to "hours", "hr" to "hr", "hrs" to "hrs",
        "kilogram" to "kg", "kilograms" to "kg", "kilo" to "kg", "kilos" to "kg",
        "gram" to "g", "grams" to "g", "milligram" to "milligram", "milligrams" to "milligrams",
        "pound" to "lb", "pounds" to "lb", "ounce" to "oz", "ounces" to "oz",
        "kilometer" to "km", "kilometers" to "km", "kilometre" to "km", "kilometres" to "km",
        "meter" to "m", "meters" to "m", "metre" to "m", "metres" to "m",
        "centimeter" to "cm", "centimeters" to "cm", "millimeter" to "mm", "millimeters" to "mm",
        "mile" to "mi", "miles" to "mi", "foot" to "ft", "feet" to "ft", "inch" to "in", "inches" to "in",
        "byte" to "B", "bytes" to "B", "kilobyte" to "KB", "kilobytes" to "KB",
        "megabyte" to "MB", "megabytes" to "MB", "meg" to "MB", "megs" to "MB",
        "gigabyte" to "GB", "gigabytes" to "GB", "gig" to "GB", "gigs" to "GB",
        "terabyte" to "TB", "terabytes" to "TB",
        "hertz" to "Hz", "kilohertz" to "kHz", "megahertz" to "MHz", "gigahertz" to "GHz",
        "watt" to "W", "watts" to "W", "kilowatt" to "kW", "kilowatts" to "kW",
        "volt" to "V", "volts" to "V", "amp" to "A", "amps" to "A",
        "pixel" to "px", "pixels" to "px", "mph" to "mph",
    )
    private val SYMBOLS = mapOf(
        "at" to "@", "dot" to ".", "period" to ".", "point" to ".",
        "slash" to "/", "backslash" to "\\", "colon" to ":",
        "dash" to "-", "hyphen" to "-", "minus" to "-", "underscore" to "_",
        "plus" to "+", "hash" to "#", "pound" to "#", "question" to "?",
        "equals" to "=", "ampersand" to "&", "tilde" to "~",
    )
    private val WEB_TLDS = setOf(
        "com", "org", "net", "io", "dev", "ai", "co", "app", "edu", "gov",
        "ly", "gg", "xyz", "me", "uk", "ca", "de", "fr", "jp", "sh", "so", "to",
    )

    private val INTEGER_RE = Regex("""^(?:\d{1,3}(?:,\d{3})+|\d+)$""")
    private val DIGITS_RE = Regex("""^\d+$""")
    private val DIGIT_RE = Regex("""^\d$""")
    private val DECIMAL_RE = Regex("""^(?:\d{1,3}(?:,\d{3})+|\d+)\.\d+$""")
    private val WRITTEN_RE = Regex("""^(?:[$\u20ac\u00a3]?\d[\d,]*(?:\.\d+)?(?:%|k|st|nd|rd|th)?|\d{1,2}:\d{2}(?:am|pm)?)$""")
    private val HOST_TLD_RE = Regex("""[a-z0-9]\.([a-z]{2,})$""")
    private val CODE_MARK_RE = Regex("""[_/\-.:@#=~+]""")
    private val IDENTIFIER_RE = Regex("""^[a-z][a-z0-9]*$""")
    private val LEAD_RE = Regex("""^[(\[{"\u201c\u2018\u2014\u2013]+""")
    private val TRAIL_RE = Regex("""[,.?!:;)\]}\u201d\u2019"]+$""")

    fun norm(token: String): String = token
        .trim { it in "\"'()[]{}\u201c\u201d\u2018\u2019`" }
        .trimEnd { it in ",.?!;:" }
        .lowercase()

    fun isAmountWord(word: String): Boolean = word in UNITS || word in CURRENCIES

    private fun norms(tokens: List<String>) = tokens.map(::norm).filter { it.isNotEmpty() }

    private fun digitWord(w: String): Long? = ONES[w]?.takeIf { it < 10L }

    private fun isDigitString(words: List<String>) =
        words.size >= 2 && words.all { digitWord(it) != null || DIGIT_RE.matches(it) }

    private fun digitString(words: List<String>) =
        words.joinToString("") { digitWord(it)?.toString() ?: it }

    private fun grouped(value: BigInteger): String {
        val s = value.toString()
        val out = StringBuilder(s.length + s.length / 3)
        for (i in s.indices) {
            if (i > 0 && (s.length - i) % 3 == 0) out.append(',')
            out.append(s[i])
        }
        return out.toString()
    }

    private enum class Last { One, Teen, Ten, Hundred, Scale, Num }

    private fun intWords(words: List<String>): BigInteger? {
        if (words.isEmpty()) return null
        if (words.size == 1 && INTEGER_RE.matches(words[0])) {
            return words[0].replace(",", "").toBigIntegerOrNull()
        }
        if (isDigitString(words)) return null
        var total = BigInteger.ZERO
        var current = BigInteger.ZERO
        var last: Last? = null
        var any = false
        for (w in words) {
            if (w == "and") {
                if (!any || (last != Last.Hundred && last != Last.Scale)) return null
                continue
            }
            when {
                DIGITS_RE.matches(w) -> {
                    if (last != null) return null
                    current = w.toBigIntegerOrNull() ?: return null
                    last = Last.Num
                }
                w in ONES -> {
                    val v = ONES.getValue(w)
                    if (w == "oh" || last == Last.One || last == Last.Teen || last == Last.Num) return null
                    if (last == Last.Ten && v >= 10L) return null
                    current = current.add(BigInteger.valueOf(v))
                    last = if (v >= 10L) Last.Teen else Last.One
                }
                w in TENS -> {
                    if (last == Last.One || last == Last.Teen || last == Last.Ten || last == Last.Num) return null
                    current = current.add(BigInteger.valueOf(TENS.getValue(w)))
                    last = Last.Ten
                }
                w == "hundred" -> {
                    if (last == Last.Hundred) return null
                    current = when {
                        current == BigInteger.ZERO -> BigInteger.valueOf(100)
                        current < BigInteger.valueOf(100) -> current.multiply(BigInteger.valueOf(100))
                        else -> return null
                    }
                    last = Last.Hundred
                }
                w in SCALES -> {
                    if (last == Last.Scale) return null
                    val scale = BigInteger.valueOf(SCALES.getValue(w))
                    val mult = if (current > BigInteger.ONE) current else BigInteger.ONE
                    total = total.add(mult.multiply(scale))
                    current = BigInteger.ZERO
                    last = Last.Scale
                }
                else -> return null
            }
            any = true
        }
        return if (any) total.add(current) else null
    }

    private class Parsed(val whole: BigInteger?, val written: String)

    private fun numberValue(words: List<String>): Parsed? {
        if (words.isEmpty()) return null
        if (words.size == 1 && DECIMAL_RE.matches(words[0])) {
            return Parsed(null, words[0].replace(",", ""))
        }
        val pt = words.indexOf("point")
        if (pt >= 0) {
            val left = words.subList(0, pt)
            val right = words.subList(pt + 1, words.size)
            if (right.isEmpty()) return null
            val leftVal = if (left.isEmpty()) BigInteger.ZERO else (intWords(left) ?: return null)
            val frac = StringBuilder()
            for (w in right) {
                val d = digitWord(w)
                when {
                    d != null -> frac.append(d)
                    DIGITS_RE.matches(w) -> frac.append(w)
                    else -> return null
                }
            }
            return Parsed(null, "$leftVal.$frac")
        }
        val v = intWords(words) ?: return null
        return Parsed(v, v.toString())
    }

    private fun amount(symbol: String, parsed: Parsed): String = when {
        parsed.whole != null && parsed.whole >= BigInteger.valueOf(1000) -> "$symbol${grouped(parsed.whole)}"
        parsed.whole != null -> "$symbol${parsed.whole}"
        else -> "$symbol${parsed.written}"
    }

    private fun hour(word: String): BigInteger? =
        intWords(listOf(word))?.takeIf { it in BigInteger.ONE..BigInteger.valueOf(12) }

    private fun time(words: List<String>): String? {
        if (words.size < 2) return null
        val core = words.toMutableList()
        var ampm = ""
        val last = core.lastOrNull()
        if (last in setOf("am", "pm", "a.m", "p.m")) {
            ampm = core.removeAt(core.lastIndex).replace(".", "")
        } else if (core.size >= 3) {
            val a = core[core.size - 2]
            val b = core[core.size - 1]
            if ((a == "a" || a == "p") && b == "m") {
                ampm = a + b
                core.removeAt(core.lastIndex)
                core.removeAt(core.lastIndex)
            }
        }
        if (core.isEmpty()) return null
        val clockAnchor = core.lastOrNull() in setOf("hours", "local", "utc", "gmt")
        if (clockAnchor) core.removeAt(core.lastIndex)
        fun suffixed(t: String) = if (ampm.isEmpty()) t else "$t $ampm"
        if (core.size == 2 && core[1] == "o'clock") {
            return hour(core[0])?.let { suffixed("$it:00") }
        }
        if (ampm.isNotEmpty() && core.size == 1) {
            return hour(core[0])?.let { "$it $ampm" }
        }
        if (core.size >= 2) {
            val split = if (core.size >= 3 && core[0] == "twenty" && core[1] in setOf("one", "two", "three")) 2 else 1
            val hh = if (ampm.isEmpty()) intWords(core.subList(0, split))?.takeIf { it <= BigInteger.valueOf(23) } ?: return null
            else hour(core[0]) ?: return null
            if (ampm.isEmpty() && !clockAnchor && (hh == BigInteger.valueOf(19) || hh == BigInteger.valueOf(20))) return null
            val rest = core.subList(split, core.size)
            if (rest[0] == "oh" && rest.size == 2) {
                if (ampm.isEmpty()) return null
                val mm = intWords(rest.subList(1, 2))?.toInt()?.takeIf { it in 1..9 } ?: return null
                return "$hh:${mm.toString().padStart(2, '0')} $ampm"
            }
            val explicitMinutes = rest.size == 1 && rest[0].length == 2 && rest[0].all { it in '0'..'9' }
            val mm = intWords(rest)?.toInt()?.takeIf { it <= 59 && (explicitMinutes || it >= 10) } ?: return null
            return suffixed("$hh:${mm.toString().padStart(2, '0')}")
        }
        return null
    }

    fun number(tokens: List<String>): String? {
        val norms = norms(tokens)
        val count = norms.size
        if (count == 0) return null
        if (count == 1 && WRITTEN_RE.matches(norms[0])) return tokens[0]
        if (count >= 4 && norms[count - 1] in setOf("cent", "cents")) {
            val at = norms.indexOfFirst { it in CURRENCIES }
            if (at > 0) {
                val symbol = CURRENCIES[norms[at]].orEmpty()
                var cents = norms.subList(at + 1, count - 1)
                if (cents.firstOrNull() == "and") cents = cents.subList(1, cents.size)
                val whole = intWords(norms.subList(0, at))
                val c = intWords(cents)?.toInt()
                if (whole != null && c != null && c in 0..99) {
                    val w = if (whole >= BigInteger.valueOf(1000)) grouped(whole) else whole.toString()
                    return "$symbol$w.${c.toString().padStart(2, '0')}"
                }
            }
        }
        if (count >= 2) {
            CURRENCIES[norms[count - 1]]?.let { sym ->
                numberValue(norms.subList(0, count - 1))?.let { return amount(sym, it) }
            }
        }
        if (count >= 2 && norms[count - 1] in setOf("percent", "percentage")) {
            numberValue(norms.subList(0, count - 1))?.let { return "${it.written}%" }
        }
        time(norms)?.let { return it }
        ORDINALS[norms[count - 1]]?.let { (v, suffix) ->
            if (count == 1) return "$v$suffix"
            intWords(norms.subList(0, count - 1))?.let { prefix -> return "${prefix.add(BigInteger.valueOf(v))}$suffix" }
        }
        if (count >= 2 && norms[count - 1] in setOf("k", "grand")) {
            intWords(norms.subList(0, count - 1))?.let { return "${it}k" }
        }
        if (isDigitString(norms)) return digitString(norms)
        if (count >= 3 && norms[count - 2] == "oh") {
            val last = norms[count - 1]
            val digit = digitWord(last) ?: if (DIGIT_RE.matches(last)) last.toLongOrNull() else null
            val prefix = intWords(norms.subList(0, count - 2))?.toInt()
            if (prefix != null && digit != null && prefix in 10..99) return "${prefix}0$digit"
        }
        return numberValue(norms)?.written
    }

    fun unit(tokens: List<String>): String? {
        val norms = norms(tokens)
        val count = norms.size
        if (count < 2) return null
        if (count >= 3 && norms[count - 2] in setOf("degree", "degrees") && norms[count - 1] in setOf("fahrenheit", "celsius")) {
            val parsed = numberValue(norms.subList(0, count - 2)) ?: return null
            val scale = if (norms[count - 1] == "fahrenheit") "\u00B0F" else "\u00B0C"
            return "${parsed.written} $scale"
        }
        val written = UNITS[norms[count - 1]] ?: return null
        val parsed = numberValue(norms.subList(0, count - 1)) ?: return null
        if (norms[count - 1] in setOf("second", "minute", "hour", "milligram") &&
            parsed.whole != null && parsed.whole != BigInteger.ONE
        ) return null
        return "${parsed.written} $written"
    }

    private fun symbolJoin(norms: List<String>): String {
        val out = StringBuilder()
        var i = 0
        while (i < norms.size) {
            val w = norms[i]
            val next = norms.getOrNull(i + 1)
            if (w == "forward" && next == "slash") { out.append('/'); i += 2; continue }
            if (w == "colon" && next == "colon") { out.append("::"); i += 2; continue }
            out.append(SYMBOLS[w] ?: w)
            i++
        }
        return out.toString()
    }

    fun email(tokens: List<String>): String? {
        val norms = norms(tokens)
        if (norms.isEmpty()) return null
        val at = norms.indexOf("at")
        if (at < 0 && !norms.joinToString("").contains('@')) return null
        if (at >= 0) {
            val local = norms.subList(0, at)
            if (local.isEmpty() || (0 until local.size - 1).any { local[it] !in SYMBOLS && local[it + 1] !in SYMBOLS }) {
                return null
            }
        }
        val joined = symbolJoin(norms)
        if (joined.count { it == '@' } != 1) return null
        val parts = joined.split('@')
        if (parts[0].isEmpty() || '.' !in parts[1]) return null
        val tld = parts[1].substringAfterLast('.')
        if (tld.length < 2 || !tld.all(Char::isLetter)) return null
        return joined
    }

    fun url(tokens: List<String>): String? {
        val norms = norms(tokens)
        if (norms.isEmpty()) return null
        val joined = symbolJoin(norms)
        val scheme = joined.startsWith("http://") || joined.startsWith("https://") || joined.startsWith("www.")
        val host = joined.substringBefore('/')
        val m = HOST_TLD_RE.find(host)
        val bare = m != null && m.groupValues[1] in WEB_TLDS && ('/' in joined || "dot" in norms)
        return if (scheme || bare) joined else null
    }

    fun code(tokens: List<String>): String? {
        val norms = norms(tokens)
        if (norms.isEmpty()) return null
        if (norms.any { it in SYMBOLS || it == "forward" }) {
            val joined = symbolJoin(norms)
            return if (CODE_MARK_RE.containsMatchIn(joined)) joined else null
        }
        if (norms.size in 2..6 && norms.all { IDENTIFIER_RE.matches(it) }) {
            return buildString {
                append(norms[0])
                for (w in norms.drop(1)) {
                    append(w[0].uppercaseChar()).append(w.substring(1))
                }
            }
        }
        return null
    }

    fun format(kind: Kind, tokens: List<String>): String? = when (kind) {
        Kind.Number -> number(tokens)
        Kind.Unit -> unit(tokens)
        Kind.Email -> email(tokens)
        Kind.Url -> url(tokens)
        Kind.Code -> code(tokens)
    }

    fun formatWithPunctuation(kind: Kind, tokens: List<String>): String? {
        if (tokens.isEmpty()) return format(kind, tokens)
        val cores = tokens.toMutableList()
        var lead = ""
        LEAD_RE.find(cores[0])?.let { m ->
            if (m.value.length < cores[0].length) {
                lead = m.value
                cores[0] = cores[0].substring(m.value.length)
            }
        }
        val lastIdx = cores.lastIndex
        var trail = ""
        TRAIL_RE.find(cores[lastIdx])?.let { m ->
            if (m.value.length < cores[lastIdx].length) {
                trail = m.value
                cores[lastIdx] = cores[lastIdx].substring(0, cores[lastIdx].length - m.value.length)
            }
        }
        return format(kind, cores)?.let { "$lead$it$trail" }
    }

    // ── Clock times (clock.rs) ────────────────────────────────────────────────────────────────

    private val CLOCK_DOT_RE = Regex("""(?i)^([("'\[]*)(\d{1,2})\.([0-5]\d)(am|pm)?([,.?!;:)"'\]]*)$""")
    private val CLOCK_LEADS = setOf("at", "by", "around", "until", "till", "til", "before", "after", "from", "between")
    private val MERIDIEMS = setOf("am", "pm", "a.m", "p.m", "a.m.", "p.m.")
    private val AMOUNT_LEADS = setOf(
        "priced", "trading", "trades", "traded", "valued", "sold", "selling", "costs", "cost",
        "rated", "capped", "pegged", "peaked", "pinned", "locked", "measured", "clocked", "benchmarked", "stayed",
    )
    private val AMOUNT_FOLLOWERS = setOf(
        "percent", "percentage", "per", "times", "x", "a", "an", "each", "apiece", "points", "point",
        "gb", "mb", "kb", "tb", "ms", "ns", "us", "ghz", "mhz", "khz", "hz", "fps", "db", "px", "rem", "em",
        "people", "words", "lines", "items", "requests", "records", "users", "files", "rows", "columns", "ports", "years", "dollars",
    )
    private val NON_TIME_LEADS = setOf("in", "since", "year", "port", "rfc", "iso", "over", "under")

    private fun endsSentence(word: String): Boolean {
        val trimmed = word.trimEnd { it in "\"'()[]}\u201d\u2019" }
        return trimmed.endsWith('.') || trimmed.endsWith('?') || trimmed.endsWith('!')
    }

    private fun isAmount(word: String): Boolean {
        val n = norm(word)
        return isAmountWord(n) || n in AMOUNT_FOLLOWERS
    }

    private fun timeAnchor(next: String, following: String): Boolean {
        val n = norm(next)
        return n in setOf("hours", "local", "utc", "gmt", "est", "pst", "cet") ||
            (n in setOf("your", "my", "our") && norm(following) == "time")
    }

    private fun timeContext(before: String, lead: String, next: String, following: String): Boolean {
        val l = norm(lead)
        return l !in NON_TIME_LEADS && norm(before) !in NON_TIME_LEADS && norm(before) !in AMOUNT_LEADS &&
            !isAmount(next) && (l in CLOCK_LEADS || timeAnchor(next, following))
    }

    private fun clockTime(beforeLead: String, lead: String, word: String, next: String): String? {
        val m = CLOCK_DOT_RE.find(word) ?: return null
        val hour = m.groupValues[2].toIntOrNull() ?: return null
        if (hour !in 1..23) return null
        val minute = m.groupValues[3]
        val meridiem = m.groupValues[4]
        val trail = m.groupValues[5]
        val follows = if (trail.isEmpty()) norm(next) else ""
        if (isAmountWord(follows) || follows in AMOUNT_FOLLOWERS) return null
        val timed = meridiem.isNotEmpty() || follows in MERIDIEMS || follows == "o'clock"
        if (!timed && (norm(lead) !in CLOCK_LEADS || norm(beforeLead) in AMOUNT_LEADS)) return null
        return "${m.groupValues[1]}${m.groupValues[2]}:$minute$meridiem$trail"
    }

    private fun militaryTime(word: String, anchored: Boolean): String? {
        val core = word.trimEnd { it in ",.?!;:" }
        if (core.length != 4 || !core.all { it in '0'..'9' }) return null
        val hh = core.substring(0, 2).toIntOrNull() ?: return null
        val mm = core.substring(2, 4).toIntOrNull() ?: return null
        if (hh > 23 || mm > 59 || (!anchored && (hh == 19 || hh == 20))) return null
        return "${core.substring(0, 2)}:${core.substring(2, 4)}${word.substring(core.length)}"
    }

    fun formatClockText(text: String): String {
        val matches = Regex("""\S+""").findAll(text).toList()
        if (matches.isEmpty()) return text
        val raw = matches.map { it.value }
        val words = raw.toMutableList()

        for (at in raw.indices) {
            var lead = if (at > 0) raw[at - 1] else ""
            var beforeLead = if (at > 1) raw[at - 2] else ""
            if (lead.isNotEmpty() && endsSentence(lead)) {
                lead = ""
                beforeLead = ""
            }
            val next = raw.getOrElse(at + 1) { "" }
            val following = raw.getOrElse(at + 2) { "" }
            val mil = if (timeContext(beforeLead, lead, next, following)) militaryTime(raw[at], timeAnchor(next, following)) else null
            val rep = mil ?: clockTime(beforeLead, lead, raw[at], next)
            if (rep != null) words[at] = rep
        }

        var i = 0
        while (i + 3 < raw.size) {
            val h1 = raw[i].toIntOrNull()
            val h2 = raw[i + 2].removeSuffix(",").takeIf { raw[i + 2].endsWith(',') }?.toIntOrNull()
            val min = raw[i + 3].trimEnd { it in ",.?!;:" }
            val mm = min.toIntOrNull()
            val lead = if (i > 0) raw[i - 1] else ""
            val before = if (i > 1) raw[i - 2] else ""
            val next = raw.getOrElse(i + 4) { "" }
            val following = raw.getOrElse(i + 5) { "" }
            if (raw[i + 1] in setOf("to", "until", "through") &&
                raw[i].all { it in '0'..'9' } && h1 != null && h1 <= 23 &&
                h2 != null && h2 <= 23 && min.length == 2 && min.all { it in '0'..'9' } &&
                mm != null && mm <= 55 && mm % 5 == 0 && !endsSentence(lead) &&
                timeContext(before, lead, next, following)
            ) {
                words[i] = "${raw[i]}:00"
                words[i + 2] = "${raw[i + 2].removeSuffix(",")}:$min${raw[i + 3].substring(min.length)}"
                words[i + 3] = ""
                i += 4
                continue
            }
            i++
        }

        val out = StringBuilder(text.length)
        var end = 0
        for (idx in matches.indices) {
            val m = matches[idx]
            if (words[idx].isNotEmpty()) {
                out.append(text, end, m.range.first)
                out.append(words[idx])
            }
            end = m.range.last + 1
        }
        out.append(text, end, text.length)
        return out.toString()
    }
}
