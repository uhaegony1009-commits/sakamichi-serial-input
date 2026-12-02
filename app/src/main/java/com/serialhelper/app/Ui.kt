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
