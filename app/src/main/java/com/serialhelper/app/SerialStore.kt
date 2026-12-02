package com.serialhelper.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** 시리얼 목록과 진행 상황 저장 (앱을 껐다 켜도 이어서). */
class SerialStore(ctx: Context) {
    data class Item(var code: String, var status: Int, var verified: Boolean = false)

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
            items += Item(o.getString("c"), o.getInt("s"), o.optBoolean("v"))
        }
    }

    fun save() {
        val arr = JSONArray()
        items.forEach { arr.put(JSONObject().put("c", it.code).put("s", it.status).put("v", it.verified)) }
        prefs.edit().putString("items", arr.toString()).apply()
    }

    /** 새 시리얼 추가. (추가된 수, 이미 있던 수) */
    fun addAll(codes: List<String>): Pair<Int, Int> {
        val existing = items.map { it.code }.toMutableSet()
        var added = 0
        var dup = 0
        for (c in codes) {
            if (c in existing) dup++ else {
                items += Item(c, PENDING)
                existing += c
                added++
            }
        }
        save()
        return added to dup
    }

    fun count(status: Int) = items.count { it.status == status }
    fun filled() = items.filter { it.status == FILLED }
    fun nextBatch() = items.filter { it.status == PENDING }.take(BATCH)
    fun suffix() = SerialParser.dominantSuffix(items.map { it.code })

    fun issuesOf(item: Item): List<String> {
        val dup = items.count { it.code == item.code } > 1
        return SerialParser.issues(item.code, suffix(), dup)
    }

    /** 확인 안 된 문제가 있는 항목 */
    fun blocking(batch: List<Item>) = batch.filter { !it.verified && issuesOf(it).isNotEmpty() }
}
