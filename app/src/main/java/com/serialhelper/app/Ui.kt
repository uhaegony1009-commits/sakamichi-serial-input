package com.serialhelper.app

import android.app.Activity
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.widget.TextView

/** 그룹별 테마·작은 모양 도우미 */
object Ui {
    data class Group(val name: String, val emoji: String, val slug: String, val theme: Int)

    val GROUPS = listOf(
        Group("노기자카46", "💜", "nogizaka46", R.style.AppTheme_Nogi),
        Group("사쿠라자카46", "🌸", "sakurazaka46", R.style.AppTheme_Sakura),
        Group("히나타자카46", "☀️", "hinatazaka46", R.style.AppTheme_Hinata),
    )

    fun groupIndex(ctx: Context) =
        ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).getInt("group", 0).coerceIn(0, GROUPS.size - 1)

    fun setGroupIndex(ctx: Context, i: Int) =
        ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putInt("group", i).apply()

    /** setContentView 전에 호출 */
    fun applyTheme(a: Activity) = a.setTheme(GROUPS[groupIndex(a)].theme)

    /** 판정 결과 → 지금 언어의 문구 */
    fun issueText(ctx: Context, i: SerialParser.Issue): String = when (i.kind) {
        SerialParser.Issue.LEN -> ctx.getString(R.string.is_len, i.a as Int, i.b as Int)
        SerialParser.Issue.ENDING -> ctx.getString(R.string.is_ending, i.a.toString())
        SerialParser.Issue.CONFUSING -> ctx.getString(R.string.is_confusing, i.a.toString())
        SerialParser.Issue.DUP -> ctx.getString(R.string.is_dup)
        SerialParser.Issue.MISSING -> ctx.getString(R.string.is_missing)
        else -> ctx.getString(R.string.is_recheck)
    }

    fun issuesText(ctx: Context, list: List<SerialParser.Issue>, sep: String = ", ") =
        list.joinToString(sep) { issueText(ctx, it) }

    /** 그룹 이름 (지금 언어) */
    fun groupName(ctx: Context, i: Int): String = ctx.resources.getStringArray(R.array.groups)[i]

    /** 한국어 ↔ 일본어 전환 (앱 전체, 다음 실행에도 유지) */
    fun toggleLanguage(ctx: Context) {
        val to = ctx.getString(R.string.lang_switch_to)
        androidx.appcompat.app.AppCompatDelegate.setApplicationLocales(
            androidx.core.os.LocaleListCompat.forLanguageTags(to)
        )
    }

    fun dp(ctx: Context, v: Int) = (v * ctx.resources.displayMetrics.density).toInt()

    /** 둥근 알약 배경 */
    fun pill(view: TextView, bg: Int, fg: Int) {
        view.background = GradientDrawable().apply {
            cornerRadius = dp(view.context, 999).toFloat()
            setColor(bg)
        }
        view.setTextColor(fg)
    }
}
