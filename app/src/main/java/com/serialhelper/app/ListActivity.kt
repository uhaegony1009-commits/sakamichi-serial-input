package com.serialhelper.app

import android.content.res.ColorStateList
import android.graphics.Typeface
import android.os.Bundle
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.graphics.BitmapFactory
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.R as M

/** 인식된 시리얼 확인·수정 화면 */
class ListActivity : AppCompatActivity() {

    private lateinit var store: SerialStore
    private lateinit var container: LinearLayout
    private lateinit var summary: TextView
    private lateinit var progress: LinearProgressIndicator
    private val rows = mutableListOf<Row>()

    /** 모든 칸에 사진 조각 보이기 (끄면 문제 있는 칸만) */
    private var showAll = true

    private class Row(
        val item: SerialStore.Item,
        val card: MaterialCardView,
        val edit: EditText,
        val thumb: ImageView,
        val state: TextView,
        val info: TextView,
        val ok: MaterialButton,
        val skip: MaterialButton,
        val sug: MaterialButton,
    )

    private fun dp(v: Int) = Ui.dp(this, v)

    /** 글자가 길면(일본어 등) 줄바꿈 대신 글자 크기를 min~max sp 사이로 줄임 */
    private fun oneLine(v: TextView, min: Int, max: Int) {
        v.maxLines = 1
        androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
            v, min, max, 1, android.util.TypedValue.COMPLEX_UNIT_SP
        )
    }
    private fun attr(a: Int) = MaterialColors.getColor(this, a, 0)

    override fun onCreate(savedInstanceState: Bundle?) {
        Ui.applyTheme(this)
        super.onCreate(savedInstanceState)
        store = SerialStore(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), 0)
        }

        // 머리
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(MaterialButton(this, null, M.attr.borderlessButtonStyle).apply {
            text = "‹"
            textSize = 24f
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(4), 0, dp(10), 0)
            setOnClickListener { finish() }
        })
        head.addView(TextView(this).apply {
            text = getString(R.string.list_title)
            textSize = 21f
            setTypeface(null, Typeface.BOLD)
            setTextColor(getColor(R.color.ink))
            oneLine(this, 14, 21)
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        summary = TextView(this).apply {
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(attr(M.attr.colorPrimary))
        }
        head.addView(summary)
        root.addView(head)

        progress = LinearProgressIndicator(this).apply {
            max = 100
            trackThickness = dp(8)
            trackCornerRadius = dp(8)
            setIndicatorColor(attr(M.attr.colorPrimary))
            trackColor = attr(M.attr.colorSecondaryContainer)
        }
        root.addView(progress, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) })

        // 안내 말풍선
        root.addView(TextView(this).apply {
            text = getString(R.string.list_hint)
            textSize = 12.5f
            setLineSpacing(0f, 1.15f)
            setTextColor(attr(M.attr.colorOnPrimaryContainer))
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(attr(M.attr.colorPrimaryContainer))
            }
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })

        // 작업 버튼
        val btns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; isBaselineAligned = false }
        fun topBtn(label: String, onClick: () -> Unit) = MaterialButton(this, null, M.attr.materialButtonOutlinedStyle).apply {
            text = label
            textSize = 12.5f
            cornerRadius = dp(14)
            insetTop = 0
            insetBottom = 0
            setPadding(dp(4), 0, dp(4), 0)
            oneLine(this, 9, 12)
            setOnClickListener { onClick() }
            btns.addView(this, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(6) })
        }
        val settings = getSharedPreferences("settings", MODE_PRIVATE)
        showAll = settings.getBoolean("showAll", true)
        lateinit var photoBtn: MaterialButton
        photoBtn = topBtn(getString(if (showAll) R.string.photos_bad else R.string.photos_all)) {
            showAll = !showAll
            settings.edit().putBoolean("showAll", showAll).apply()
            photoBtn.text = getString(if (showAll) R.string.photos_bad else R.string.photos_all)
            refreshAll()
        }
        topBtn(getString(R.string.add)) { addManual() }
        topBtn(getString(R.string.clear_done)) { confirm(getString(R.string.clear_done_q)) { removeWhere { it.status == SerialStore.DONE } } }
        topBtn(getString(R.string.clear_all)) { confirm(getString(R.string.clear_all_q)) { removeWhere { true } } }
        root.addView(btns, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10); bottomMargin = dp(4) })

        container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(4), 0, dp(40)) }
        root.addView(ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(container) }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        setContentView(root)
        rebuild()
    }

    override fun onPause() {
        super.onPause()
        store.save()
    }

    private fun rebuild() {
        container.removeAllViews()
        rows.clear()
        if (store.items.isEmpty()) {
            container.addView(TextView(this).apply {
                text = getString(R.string.list_empty)
                gravity = Gravity.CENTER
                textSize = 15f
                setTextColor(getColor(R.color.ink_soft))
                setPadding(0, dp(60), 0, 0)
            })
        }
        store.items.forEachIndexed { i, item -> rows += makeRow(i, item) }
        refreshAll()
    }

    private fun makeRow(index: Int, item: SerialStore.Item): Row {
        val card = MaterialCardView(this).apply {
            radius = dp(18).toFloat()
            cardElevation = 0f
            strokeWidth = dp(1)
        }
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(8), dp(8))
        }
        // 사진 속 이 칸 (대조용)
        val thumb = ImageView(this).apply {
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            visibility = View.GONE
            item.thumb?.let { p -> BitmapFactory.decodeFile(p)?.let { setImageBitmap(it) } }
            clipToOutline = true
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(android.graphics.Color.WHITE)
            }
        }
        inner.addView(thumb, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(6) })

        val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }

        // 번호 동그라미
        line.addView(TextView(this).apply {
            text = "${index + 1}"
            textSize = 12f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            Ui.pill(this, attr(M.attr.colorSecondaryContainer), attr(M.attr.colorOnSecondaryContainer))
        }, LinearLayout.LayoutParams(dp(28), dp(28)))

        val edit = EditText(this).apply {
            setText(item.code)
            typeface = Typeface.MONOSPACE
            textSize = 17f
            letterSpacing = 0.06f
            background = null
            setTextColor(getColor(R.color.ink))
            setPadding(dp(10), dp(6), dp(4), dp(6))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            filters = arrayOf(InputFilter.AllCaps(), InputFilter.LengthFilter(SerialParser.MAX))
            hint = getString(R.string.code_hint)
            setHintTextColor(getColor(R.color.st_bad_fg))
            isSingleLine = true
            isEnabled = item.status != SerialStore.DONE
        }
        line.addView(edit, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))

        val state = TextView(this).apply {
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(9), dp(3), dp(9), dp(3))
        }
        line.addView(state)
        inner.addView(line)

        val infoLine = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val info = TextView(this).apply {
            textSize = 12f
            setPadding(dp(38), 0, dp(4), 0)
        }
        infoLine.addView(info, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        val ok = MaterialButton(this).apply {
            text = getString(R.string.ok_btn)
            textSize = 12f
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            insetTop = 0
            insetBottom = 0
            cornerRadius = dp(14)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            backgroundTintList = ColorStateList.valueOf(getColor(R.color.st_bad_fg))
        }
        infoLine.addView(ok, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(4) })
        val skip = MaterialButton(this, null, M.attr.borderlessButtonStyle).apply {
            textSize = 12f
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setTextColor(getColor(R.color.ink_soft))
            visibility = if (item.status == SerialStore.DONE) View.GONE else View.VISIBLE
        }
        infoLine.addView(skip)
        inner.addView(infoLine)

        // 다른 칸과 비교해 빠진 끝 글자를 채운 제안 (사진 보고 맞으면 한 번에 적용)
        val sug = MaterialButton(this).apply {
            textSize = 12.5f
            typeface = Typeface.MONOSPACE
            isAllCaps = false
            minHeight = 0
            minimumHeight = 0
            insetTop = 0
            insetBottom = 0
            cornerRadius = dp(12)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            visibility = View.GONE
        }
        inner.addView(sug, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(34); topMargin = dp(4) })

        card.addView(inner)
        container.addView(card, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })

        val row = Row(item, card, edit, thumb, state, info, ok, skip, sug)
        sug.setOnClickListener {
            val v = sug.tag as? String ?: return@setOnClickListener
            edit.setText(v) // 글자 바꾸기 → 감시자가 code 반영
            item.verified = true
            refreshAll()
        }

        edit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val v = SerialParser.normalize(s.toString())
                if (v == item.code) return
                item.code = v
                item.verified = false
                item.recheck = false // 직접 고친 칸
                refreshAll()
            }
        })
        ok.setOnClickListener {
            item.verified = true
            refreshAll()
        }
        skip.setOnClickListener {
            item.status = if (item.status == SerialStore.SKIPPED) SerialStore.PENDING else SerialStore.SKIPPED
            refreshAll()
        }
        return row
    }

    /** 중복·자릿수 비교가 다른 줄에 영향을 주므로 전체를 다시 칠한다. */
    private fun refreshAll() {
        val common = store.commonLength()
        val ending = store.commonEnding()
        for (r in rows) {
            val it = r.item
            val issues = store.issuesOf(it, common)
            val problem = issues.isNotEmpty() && it.status != SerialStore.DONE && it.status != SerialStore.SKIPPED
            val bad = problem && (!it.verified || it.code.isEmpty())

            r.thumb.visibility =
                if (it.thumb != null && (bad || (showAll && it.status != SerialStore.DONE))) View.VISIBLE else View.GONE

            val (label, bg, fg) = when {
                it.status == SerialStore.DONE -> Triple(getString(R.string.st_done), R.color.st_done_bg, R.color.st_done_fg)
                it.status == SerialStore.SKIPPED -> Triple(getString(R.string.st_skipped), R.color.st_wait_bg, R.color.st_wait_fg)
                bad -> Triple(getString(if (it.code.isEmpty()) R.string.st_missing else R.string.st_check), R.color.st_bad_bg, R.color.st_bad_fg)
                it.status == SerialStore.FILLED -> Triple(getString(R.string.st_filled), R.color.st_fill_bg, R.color.st_fill_fg)
                else -> Triple(getString(R.string.st_wait), R.color.st_wait_bg, R.color.st_wait_fg)
            }
            r.state.text = label
            Ui.pill(r.state, getColor(bg), getColor(fg))

            r.info.visibility = if (problem) View.VISIBLE else View.GONE
            r.info.text = if (it.verified) getString(R.string.verified, Ui.issuesText(this, issues)) else "⚠️ ${Ui.issuesText(this, issues)}"
            r.info.setTextColor(getColor(if (bad) R.color.st_bad_fg else R.color.ink_soft))
            r.ok.visibility = if (bad && it.code.isNotEmpty()) View.VISIBLE else View.GONE
            val s = if (bad) SerialParser.suggest(it.code, common, ending) else null
            r.sug.tag = s
            r.sug.text = if (s != null) "💡 → $s" else ""
            r.sug.visibility = if (s != null) View.VISIBLE else View.GONE
            r.skip.text = getString(if (it.status == SerialStore.SKIPPED) R.string.restore else R.string.skip)

            val faded = it.status == SerialStore.DONE || it.status == SerialStore.SKIPPED
            r.card.alpha = if (faded) 0.55f else 1f
            r.card.setCardBackgroundColor(getColor(if (bad) R.color.st_bad_bg else android.R.color.white))
            r.card.strokeColor = if (bad) getColor(R.color.st_bad_fg) else attr(M.attr.colorOutline)
        }
        val target = store.items.size - store.count(SerialStore.SKIPPED)
        val done = store.count(SerialStore.DONE)
        summary.text = if (store.items.isEmpty()) "" else "$done / $target"
        progress.setProgressCompat(if (target > 0) done * 100 / target else 0, false)
    }

    private fun addManual() {
        val input = EditText(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 18f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            filters = arrayOf(InputFilter.AllCaps(), InputFilter.LengthFilter(SerialParser.MAX))
            hint = getString(R.string.add_hint)
        }
        val box = LinearLayout(this).apply { setPadding(dp(22), dp(8), dp(22), 0); addView(input, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)) }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.add_title)
            .setView(box)
            .setPositiveButton(R.string.add_btn) { _, _ ->
                val v = SerialParser.normalize(input.text.toString())
                if (v.isNotEmpty()) {
                    store.items += SerialStore.Item(v, SerialStore.PENDING)
                    store.save()
                    rebuild()
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun removeWhere(pred: (SerialStore.Item) -> Boolean) {
        store.removeWhere(pred)
        rebuild()
    }

    private fun confirm(msg: String, action: () -> Unit) {
        MaterialAlertDialogBuilder(this)
            .setMessage(msg)
            .setPositiveButton(R.string.ok) { _, _ -> action() }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }
}
