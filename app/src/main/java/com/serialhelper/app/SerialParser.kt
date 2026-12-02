package com.serialhelper.app

/**
 * 글자 인식 결과(줄 목록)에서 시리얼을 골라내고 의심스러운 점을 찾는다.
 * 안드로이드에 의존하지 않아서 PC 단위 테스트로 검증할 수 있다.
 */
object SerialParser {
    const val LEN = 15

    /** 실물 응모권에서 쓰이는 글자 — 헷갈리는 0·1·O·I 는 안 쓰는 것으로 보인다. */
    const val ALLOWED = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ"

    data class Line(val text: String, val cx: Float = 0f, val cy: Float = 0f, val w: Float = 0f)

    /** 대문자로 바꾸고 영문·숫자만 남긴다 (공백·기호·일본어 제거). */
    fun normalize(s: String): String =
        s.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }

    /** 시리얼 대부분이 같은 두 글자(예: AF)로 끝나면 그 두 글자. */
    fun dominantSuffix(codes: List<String>): String? {
        val full = codes.filter { it.length == LEN }
        if (full.size < 3) return null
        val best = full.groupingBy { it.takeLast(2) }.eachCount().maxByOrNull { it.value } ?: return null
        return if (best.value >= full.size * 0.6) best.key else null
    }

    /** 줄 대부분이 영문·숫자인가 — 일본어·괄호가 섞인 안내문 줄(예: "TYPE-A (SRCL 13660~1)")을 거른다. */
    private fun looksLikeSerialLine(raw: String): Boolean {
        val s = raw.filter { !it.isWhitespace() }
        if (s.isEmpty()) return false
        val alnum = s.count { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' }
        return alnum >= s.length * 0.9
    }

    fun extract(lines: List<Line>): List<String> {
        val norm = lines.filter { looksLikeSerialLine(it.text) }.map { it to normalize(it.text) }
        val suffix = dominantSuffix(norm.map { it.second })
        val found = mutableListOf<Pair<Line, String>>()
        for ((line, c) in norm) {
            when {
                c.length == LEN -> found += line to c
                // 옆의 잡티가 붙어 읽힌 경우: 끝자리 기준으로 15자리를 잘라낸다
                suffix != null && c.length in 16..19 && c.contains(suffix) -> {
                    val end = c.lastIndexOf(suffix) + suffix.length
                    if (end >= LEN) found += line to c.substring(end - LEN, end)
                }
                // 한두 글자를 놓친 경우: 목록에 넣고 빨간색으로 표시해 고치게 한다
                suffix != null && c.length in 12..14 && c.endsWith(suffix) -> found += line to c
            }
        }
        return sortByPosition(found).map { it.second }.distinct()
    }

    /** 사진 속 배치대로(왼쪽 열부터, 위에서 아래로) 정렬. */
    private fun sortByPosition(items: List<Pair<Line, String>>): List<Pair<Line, String>> {
        if (items.isEmpty() || items.any { it.first.w <= 0f }) return items
        val widths = items.map { it.first.w }.sorted()
        val colGap = widths[widths.size / 2] * 0.6f
        val byX = items.sortedBy { it.first.cx }
        val columns = mutableListOf<MutableList<Pair<Line, String>>>()
        var colStart = Float.NEGATIVE_INFINITY
        for (it in byX) {
            if (it.first.cx - colStart > colGap) {
                columns += mutableListOf<Pair<Line, String>>()
                colStart = it.first.cx
            }
            columns.last() += it
        }
        return columns.flatMap { col -> col.sortedBy { it.first.cy } }
    }

    /** 등록 전에 사용자가 꼭 봐야 할 문제들. 비어 있으면 정상. */
    fun issues(code: String, suffix: String?, duplicate: Boolean = false): List<String> {
        val out = mutableListOf<String>()
        if (code.length != LEN) out += "${code.length}자리 (15자리여야 함)"
        val bad = code.filter { it !in ALLOWED }.toSet()
        if (bad.isNotEmpty()) out += "의심 글자 ${bad.joinToString(" ")} (응모권엔 0·1·O·I 가 안 쓰임)"
        if (suffix != null && code.length == LEN && !code.endsWith(suffix)) out += "끝이 $suffix 가 아님"
        if (duplicate) out += "중복"
        return out
    }
}
