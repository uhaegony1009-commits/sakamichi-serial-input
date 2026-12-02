package com.serialhelper.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** 시리얼 목록과 진행 상황 저장 (앱을 껐다 켜도 이어서). */
class SerialStore(private val ctx: Context) {
    /**
     * recheck: 여러 번 읽었는데 값이 달랐던 칸 (사진과 비교 필요)
     * thumb: 사진 속 그 칸만 잘라 둔 그림 파일 경로
     */
    data class Item(
        var code: String,
        var status: Int,
        var verified: Boolean = false,
        var recheck: Boolean = false,
        var thumb: String? = null,
    )

    companion object {
        const val PENDING = 0   // 아직
        const val FILLED = 1    // 등록 화면에 입력함 (등록 결과 확인 전)
        const val DONE = 2      // 등록 완료
        const val SKIPPED = 3   // 제외
        const val BATCH = 10    // 사이트 1회 등록 한도
    }

    private val prefs = ctx.getSharedPreferences("serials", Context.MODE_PRIVATE)
    val items = mutableListOf<Item>()

    init {
        load()
    }

    fun load() {
        items.clear()
        val arr = JSONArray(prefs.getString("items", "[]"))
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            items += Item(
                o.getString("c"), o.getInt("s"), o.optBoolean("v"), o.optBoolean("r"),
                o.optString("t").ifEmpty { null },
            )
        }
    }

    fun save() {
        val arr = JSONArray()
        items.forEach {
            arr.put(JSONObject().put("c", it.code).put("s", it.status).put("v", it.verified).put("r", it.recheck).put("t", it.thumb ?: ""))
        }
        prefs.edit().putString("items", arr.toString()).apply()
    }

    /** 사진에서 찾은 칸들 추가. (추가된 수, 이미 있던 수) */
    fun addSlots(slots: List<Pair<SerialParser.Slot, String?>>): Pair<Int, Int> {
        val existing = items.map { it.code }.filter { it.isNotEmpty() }.toMutableSet()
        var added = 0
        var dup = 0
        for ((s, thumb) in slots) {
            if (s.code.isNotEmpty() && s.code in existing) {
                dup++
                thumb?.let { File(it).delete() }
                continue
            }
            items += Item(s.code, PENDING, recheck = s.status == "check", thumb = thumb)
            if (s.code.isNotEmpty()) existing += s.code
            added++
        }
        save()
        return added to dup
    }

    fun removeWhere(pred: (Item) -> Boolean) {
        val gone = items.filter(pred)
        gone.forEach { it.thumb?.let { p -> File(p).delete() } }
        items.removeAll(gone)
        save()
    }

    fun count(status: Int) = items.count { it.status == status }
    fun filled() = items.filter { it.status == FILLED }
    fun nextBatch() = items.filter { it.status == PENDING }.take(BATCH)
    fun commonLength() = SerialParser.commonLength(items.map { it.code })
    fun commonEnding() = SerialParser.commonEnding(items.map { it.code })

    fun issuesOf(item: Item, common: Int? = commonLength()): List<SerialParser.Issue> {
        if (item.code.isEmpty()) return listOf(SerialParser.Issue(SerialParser.Issue.MISSING))
        val dup = items.count { it.code == item.code } > 1
        val out = SerialParser.issues(item.code, common, dup, commonEnding()).toMutableList()
        if (item.recheck) out += SerialParser.Issue(SerialParser.Issue.RECHECK)
        return out
    }

    /** 확인 안 된 문제가 있는 항목 (빈 칸은 [맞음]으로도 못 넘김) */
    fun blocking(batch: List<Item>) = batch.filter { it.code.isEmpty() || (!it.verified && issuesOf(it).isNotEmpty()) }
}
