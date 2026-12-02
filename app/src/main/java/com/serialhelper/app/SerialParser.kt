package com.serialhelper.app

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 글자 인식 결과(줄 목록)에서 시리얼을 골라내고 의심스러운 점을 찾는다.
 * 크롬 확장의 serial.js 와 같은 규칙. 안드로이드에 의존하지 않아서 PC 단위 테스트로 검증한다.
 *
 * 시리얼의 자릿수·끝 글자는 그룹·싱글마다 달라서 고정 규칙으로 거르지 않는다.
 * "영문 대문자·숫자로만 된 덩어리"를 시리얼 후보로 보고, 사진을 여러 배율로 읽어
 * 모두 같은 값일 때만 확정한다. 같은 사진 안에서 다른 칸과 자릿수가 다르면 경고만 한다.
 */
object SerialParser {
    const val MIN = 10
    const val MAX = 20

    /** 실물 응모권에서 안 보이는 헷갈리는 글자 (경고만) */
    private const val CONFUSING = "01OI"

    /** 단어 하나와 그 위치 (원본 사진 좌표) */
    data class Word(val text: String, val x0: Float, val y0: Float, val x1: Float, val y1: Float)

    data class Line(
        val text: String,
        val cx: Float = 0f,
        val cy: Float = 0f,
        val w: Float = 0f,
        val h: Float = 0f,
        val words: List<Word> = emptyList(),
    )

    /**
     * 사진 속 응모권 한 칸.
     * status: ok(모든 배율에서 같음) / check(읽을 때마다 달랐음) / bad(덜 읽힌 조각) / gap(줄 간격상 있어야 하는데 못 읽음)
     */
    data class Slot(var code: String, var status: String, val cx: Float, val cy: Float, val w: Float, val h: Float)

    // 글자 인식은 X 를 ")(" 나 "}{" 로 읽는 일이 있다 → 기호를 지우기 전에 X 로 되돌린다
    private val X_FIX = Regex("""\)\s?\(|\}\s?\{|\]\s?\[|>\s?<""")
    private val RUN = Regex("""[A-Za-z0-9](?:[A-Za-z0-9 ]*[A-Za-z0-9])?""")
    private val JUNK = Regex("SRCL|HTTP|TICKET|FORTUNE")

    private fun fixX(s: String) = s.replace(X_FIX, "X")
    private fun isAlnum(c: Char) = c in 'A'..'Z' || c in '0'..'9'

    fun normalize(s: String): String = fixX(s).uppercase().filter(::isAlnum)

    /**
     * 한 줄에서 시리얼처럼 보이는 부분. 없으면 null.
     * 줄 끝에 붙은 잡티(QR 무늬가 이상한 글자로 읽힌 것)는 떼고, 영문·숫자 덩어리 중 가장 긴 것을 고른다.
     */
    fun serialRun(raw: String): String? {
        val t = fixX(raw)
        val run = RUN.findAll(t).map { it.value }.maxByOrNull { r -> r.count { it != ' ' } } ?: return null
        val letters = run.count { it in 'A'..'Z' || it in 'a'..'z' }
        val lower = run.count { it in 'a'..'z' }
        if (letters > 0 && lower > letters * 0.25) return null // 주소·영문 문장
        val code = run.uppercase().filter(::isAlnum)
        if (code.length !in MIN..MAX) return null
        // 줄의 대부분이 이 덩어리여야 한다 (일본어 안내문 속 "TYPE-A (SRCL 13660~1)" 같은 것 거르기)
        val visible = t.count { !it.isWhitespace() }
        if (code.length < visible * 0.6) return null
        if (code.all { it.isDigit() } || JUNK.containsMatchIn(code)) return null
        return code
    }

    /**
     * 줄에 잡티(책상 무늬 등이 글자로 읽힌 것)가 섞여 있어도 시리얼 글자 부분만의 위치를 구한다.
     * 영문·숫자 위주 단어가 이어진 덩어리 중 가장 긴 것의 범위.
     */
    private fun serialGeom(l: Line): Line {
        if (l.words.isEmpty()) return l
        fun good(t: String): Int {
            val s = fixX(t)
            val an = s.count { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' }
            return if (an > 0 && an >= s.length * 0.6) an else 0
        }
        var best: FloatArray? = null
        var bestN = 0
        var cur: FloatArray? = null
        var curN = 0
        for (w in l.words) {
            val n = good(w.text)
            if (n == 0) { cur = null; continue }
            if (cur == null) { cur = floatArrayOf(w.x0, w.y0, w.x1, w.y1); curN = 0 }
            cur[0] = minOf(cur[0], w.x0); cur[1] = minOf(cur[1], w.y0)
            cur[2] = maxOf(cur[2], w.x1); cur[3] = maxOf(cur[3], w.y1)
            curN += n
            if (curN > bestN) { bestN = curN; best = cur.copyOf() }
        }
        val b = best ?: return l
        return l.copy(cx = (b[0] + b[2]) / 2, cy = (b[1] + b[3]) / 2, w = b[2] - b[0], h = b[3] - b[1])
    }

    /** lines → (줄, 시리얼). 줄의 위치는 시리얼 글자 부분 기준 */
    fun extractPairs(lines: List<Line>): List<Pair<Line, String>> =
        lines.mapNotNull { l -> serialRun(l.text)?.let { serialGeom(l) to it } }

    /** 같은 열 칸들의 가운데 x (사진 조각을 열 기준으로 자르기 위해). slot → x */
    fun columnCenters(slots: List<Slot>): Map<Slot, Float> {
        val withW = slots.filter { it.w > 0f }
        if (withW.isEmpty()) return emptyMap()
        val W = median(withW.map { it.w })
        val cols = mutableListOf<MutableList<Slot>>()
        for (s in withW.sortedBy { it.cx }) {
            val col = cols.lastOrNull()
            if (col != null && abs(s.cx - median(col.map { it.cx })) < W * 0.6f) col += s else cols += mutableListOf(s)
        }
        val out = java.util.IdentityHashMap<Slot, Float>()
        for (col in cols) { val m = median(col.map { it.cx }); col.forEach { out[it] = m } }
        return out
    }

    /** 같은 사진·목록에서 가장 많이 나온 자릿수 (비교 기준일 뿐, 규칙 아님) */
    fun commonLength(codes: List<String>): Int? {
        val best = codes.filter { it.isNotEmpty() }.groupingBy { it.length }.eachCount().maxByOrNull { it.value } ?: return null
        return if (best.value >= 3) best.key else null
    }

    /** 같은 사진에서 대부분(70% 이상)이 같은 두 글자로 끝나면 그 두 글자 (경고·제안용, 규칙 아님) */
    fun commonEnding(codes: List<String>): String? {
        val cs = codes.filter { it.length >= MIN }
        if (cs.size < 5) return null
        val best = cs.groupingBy { it.takeLast(2) }.eachCount().maxByOrNull { it.value } ?: return null
        return if (best.value >= cs.size * 0.7) best.key else null
    }

    /** 다른 칸과 비교해 빠진 끝 글자를 채운 제안 (…D5 → …D5AF, …8A → …8AF). 자동 적용하지 않는다. */
    fun suggest(code: String, commonLen: Int?, ending: String?): String? {
        if (code.isEmpty() || commonLen == null || ending == null || code.length >= commonLen || code.endsWith(ending)) return null
        for (piece in listOf(ending, ending.drop(1))) {
            val cand = code + piece
            if (cand.length == commonLen && cand.endsWith(ending)) return cand
        }
        return null
    }

    /**
     * 보정 사진(primary)으로 읽은 칸 목록에 원본 사진(secondary) 결과를 보탠다.
     * primary 에서 못 읽은 칸을 secondary 가 읽었으면 그 값으로, primary 에 없는 자리는 추가 (둘 다 확인 필요).
     */
    fun combine(primary: List<Slot>, secondary: List<Slot>): List<Slot> {
        val ref = primary.firstOrNull { it.w > 0f } ?: secondary.firstOrNull { it.w > 0f } ?: return primary
        val near = { a: Slot, b: Slot -> abs(a.cx - b.cx) < ref.w * 0.5f && abs(a.cy - b.cy) < ref.h * 1.5f }
        val common = commonLength((primary + secondary).map { it.code })
        val full = { s: Slot -> s.code.isNotEmpty() && (common == null || s.code.length == common) && (s.status == "ok" || s.status == "check") }
        val out = primary.map { it.copy() }.toMutableList()
        for (b in secondary) {
            val a = out.find { near(it, b) }
            if (a == null) out += b.copy(status = if (full(b)) "check" else b.status)
            else if ((a.status == "bad" || a.status == "gap") && full(b)) { a.code = b.code; a.status = "check" }
            else if (a.status == "ok" && b.status == "ok" && a.code != b.code) a.status = "check"
        }
        return sortByPosition(out, { it.cx }, { it.cy }, { it.w })
    }

    private fun median(xs: List<Float>): Float = if (xs.isEmpty()) 0f else xs.sorted()[xs.size / 2]

    /** 사진 배치대로(왼쪽 열부터, 위에서 아래로) 정렬 */
    private fun <T> sortByPosition(items: List<T>, cx: (T) -> Float, cy: (T) -> Float, w: (T) -> Float): List<T> {
        if (items.isEmpty() || items.any { w(it) <= 0f }) return items
        val gap = median(items.map(w)) * 0.6f
        val cols = mutableListOf<MutableList<T>>()
        var start = Float.NEGATIVE_INFINITY
        for (it in items.sortedBy(cx)) {
            if (cx(it) - start > gap) {
                cols += mutableListOf<T>()
                start = cx(it)
            }
            cols.last() += it
        }
        return cols.flatMap { col -> col.sortedBy(cy) }
    }

    /** lines → 시리얼 목록 (사진 배치 순서, 중복 제거) */
    fun extract(lines: List<Line>): List<String> =
        sortByPosition(extractPairs(lines), { it.first.cx }, { it.first.cy }, { it.first.w }).map { it.second }.distinct()

    private class Obs(val cx: Float, val cy: Float, val w: Float, val h: Float, val c: String)
    private class Cluster(var cx: Float, var cy: Float, val o: MutableList<Obs>)
    private class Partial(val code: String, val cx: Float, val cy: Float, var used: Boolean = false)

    /** 여러 배율로 읽은 결과를 칸 위치별로 다수결 + 줄 간격으로 빈 자리 찾기 */
    fun analyze(passes: List<List<Line>>): List<Slot> {
        val obs = passes.flatMap { ls -> extractPairs(ls).map { (l, c) -> Obs(l.cx, l.cy, l.w, l.h, c) } }
        val common = commonLength(obs.map { it.c })
        val full = { c: String -> common == null || c.length == common }
        val good = obs.filter { full(it.c) }
        if (good.isEmpty() || good[0].w <= 0f) {
            return obs.map { it.c }.distinct().map { Slot(it, if (full(it)) "ok" else "bad", 0f, 0f, 0f, 0f) }
        }
        val W = median(good.map { it.w })
        val H = maxOf(6f, median(good.map { it.h }))

        // 위치로 묶기
        val clusters = mutableListOf<Cluster>()
        for (o in obs) {
            val k = clusters.find { abs(o.cx - it.cx) < W * 0.5f && abs(o.cy - it.cy) < H * 1.2f }
            if (k != null) {
                k.o += o
                k.cx = median(k.o.map { it.cx }); k.cy = median(k.o.map { it.cy })
            } else clusters += Cluster(o.cx, o.cy, mutableListOf(o))
        }
        // 같은 시리얼이 읽힌 가까운 묶음끼리 합치기 (배율마다 위치가 조금씩 달라 갈라지는 경우)
        var i = 0
        while (i < clusters.size) {
            var j = i + 1
            while (j < clusters.size) {
                val a = clusters[i]; val b = clusters[j]
                val va = a.o.filter { full(it.c) }.map { it.c }.toSet()
                if (abs(a.cx - b.cx) <= W * 0.8f && abs(a.cy - b.cy) <= H * 3f && b.o.any { it.c in va }) {
                    a.o += b.o
                    a.cx = median(a.o.map { it.cx }); a.cy = median(a.o.map { it.cy })
                    clusters.removeAt(j)
                } else j++
            }
            i++
        }
        val slots = mutableListOf<Slot>()
        val partial = mutableListOf<Partial>()
        for (k in clusters) {
            val vs = k.o.filter { full(it.c) }.groupingBy { it.c }.eachCount().entries.sortedByDescending { it.value }
            if (vs.isNotEmpty()) {
                // 다수결: 같은 값이 3번 이상이고 다른 값보다 2배 이상 많으면 확정 (덜 읽힌 조각은 반대표로 치지 않는다)
                val sure = vs[0].value >= minOf(3, passes.size) && (vs.size == 1 || vs[0].value >= 2 * vs[1].value)
                slots += Slot(vs[0].key, if (sure) "ok" else "check", k.cx, k.cy, W, H)
            } else {
                partial += Partial(k.o.maxByOrNull { it.c.length }!!.c, k.cx, k.cy)
            }
        }

        // 열을 나누고 줄 간격으로 빈 자리 찾기 (조각만 읽힌 칸은 그 자리에 붙인다)
        val cols = mutableListOf<MutableList<Slot>>()
        for (s in slots.sortedBy { it.cx }) {
            val col = cols.lastOrNull()
            if (col != null && abs(s.cx - median(col.map { it.cx })) < W * 0.6f) col += s else cols += mutableListOf(s)
        }
        fun takePartial(cx: Float, cy: Float, tol: Float): Partial? {
            val p = partial.filter { !it.used && abs(it.cx - cx) < W * 0.6f && abs(it.cy - cy) < tol }
                .minByOrNull { abs(it.cy - cy) } ?: return null
            p.used = true
            return p
        }
        val extra = mutableListOf<Slot>()
        for (col in cols) {
            col.sortBy { it.cy }
            val diffs = (1 until col.size).map { col[it].cy - col[it - 1].cy }
            if (diffs.size < 2) continue
            val d = median(diffs)
            for (n in 1 until col.size) {
                val a = col[n - 1]; val b = col[n]
                val k = ((b.cy - a.cy) / d).roundToInt() - 1
                for (m in 1..k) {
                    val t = m.toFloat() / (k + 1)
                    val cx = a.cx + (b.cx - a.cx) * t
                    val cy = a.cy + (b.cy - a.cy) * t
                    val p = takePartial(cx, cy, d * 0.45f)
                    extra += if (p != null) Slot(p.code, "bad", p.cx, p.cy, W, H) else Slot("", "gap", cx, cy, W, H)
                }
            }
            // 맨 위·맨 아래 바로 옆에 조각만 읽힌 칸이 있으면 그것도 넣는다
            for ((e, sgn) in listOf(col.first() to -1, col.last() to 1)) {
                takePartial(e.cx, e.cy + sgn * d, d * 0.35f)?.let { extra += Slot(it.code, "bad", it.cx, it.cy, W, H) }
            }
        }
        val out = sortByPosition(slots + extra, { it.cx }, { it.cy }, { it.w })
        // 같은 시리얼이 두 자리에 나오면 뒤쪽은 확인 필요로
        val seen = HashSet<String>()
        for (s in out) {
            if (s.code.isNotEmpty() && !seen.add(s.code) && s.status == "ok") s.status = "check"
        }
        // 같은 사진 다른 칸들과 끝 글자가 다르면 (매번 같은 실수를 했을 수 있음) 확인 필요로
        commonEnding(out.map { it.code })?.let { end ->
            for (s in out) if (s.status == "ok" && !s.code.endsWith(end)) s.status = "check"
        }
        return out
    }

    /** 등록 전에 봐야 할 점. 비어 있으면 정상. commonLen: 같은 목록에서 가장 많은 자릿수 (다르면 경고만) */
    fun issues(code: String, commonLen: Int?, duplicate: Boolean = false, ending: String? = null): List<Issue> {
        val out = mutableListOf<Issue>()
        if (commonLen != null && code.length != commonLen) out += Issue(Issue.LEN, code.length, commonLen)
        else if (ending != null && !code.endsWith(ending)) out += Issue(Issue.ENDING, ending)
        val bad = code.filter { it in CONFUSING }.toSet()
        if (bad.isNotEmpty()) out += Issue(Issue.CONFUSING, bad.joinToString(" "))
        if (duplicate) out += Issue(Issue.DUP)
        return out
    }

    /** 판정 결과 (언어와 무관 — 화면에서 Ui.issueText 로 한국어/일본어 문구로 바꾼다) */
    data class Issue(val kind: String, val a: Any? = null, val b: Any? = null) {
        companion object {
            const val LEN = "len"
            const val ENDING = "ending"
            const val CONFUSING = "confusing"
            const val DUP = "dup"
            const val MISSING = "missing"
            const val RECHECK = "recheck"
        }
    }
}
