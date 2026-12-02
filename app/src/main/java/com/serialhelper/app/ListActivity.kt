package com.serialhelper.app

import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

/** 인식된 시리얼 확인·수정 화면 */
class ListActivity : AppCompatActivity() {

    private lateinit var store: SerialStore
    private lateinit var container: LinearLayout
    private lateinit var summary: TextView
    private val rows = mutableListOf<Row>()

    private class Row(val item: SerialStore.Item, val view: LinearLayout, val edit: EditText, val info: TextView, val ok: Button)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = SerialStore(this)
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.WHITE) }

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#E8F3F0"))
            setPadding(dp(10), dp(8), dp(10), dp(4))
        }
        summary = TextView(this).apply { textSize = 15f; setTextColor(Color.parseColor("#1F5A4C")); setTypeface(null, Typeface.BOLD) }
        top.addView(summary)
        top.addView(TextView(this).apply {
            textSize = 12f
            setTextColor(Color.parseColor("#555555"))
            text = "사진과 한 줄씩 대조해 주세요. 빨간 줄은 꼭 고치거나 \"맞음\"을 눌러야 입력됩니다.\n등록에 여러 번 실패하면 계정이 일시 정지될 수 있어요."
        })
        val btns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun topBtn(label: String, onClick: () -> Unit) = Button(this).apply {
            text = label
            textSize = 13f
            setOnClickListener { onClick() }
            btns.addView(this, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        topBtn("직접 추가") { addManual() }
        topBtn("완료 지우기") { confirm("등록 완료된 시리얼을 목록에서 지울까요?") { removeWhere { it.status == SerialStore.DONE } } }
        topBtn("전체 지우기") { confirm("목록을 전부 지울까요? (진행 상황도 사라집니다)") { removeWhere { true } } }
        top.addView(btns)
        root.addView(top)

        container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(6), dp(4), dp(6), dp(40)) }
        root.addView(ScrollView(this).apply { addView(container) }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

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
        store.items.forEachIndexed { i, item -> rows += makeRow(i, item) }
        refreshAll()
    }

    private fun makeRow(index: Int, item: SerialStore.Item): Row {
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(2), dp(4), dp(2))
        }
        val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        line.addView(TextView(this).apply {
            text = "${index + 1}"
            textSize = 13f
            setTextColor(Color.GRAY)
            gravity = Gravity.END
        }, LinearLayout.LayoutParams(dp(28), WRAP_CONTENT))

        val edit = EditText(this).apply {
            setText(item.code)
            typeface = Typeface.MONOSPACE
            textSize = 17f
            letterSpacing = 0.05f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            filters = arrayOf(InputFilter.AllCaps(), InputFilter.LengthFilter(SerialParser.LEN))
            isSingleLine = true
            isEnabled = item.status != SerialStore.DONE
        }
        line.addView(edit, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(6) })

        val skip = Button(this).apply {
            textSize = 12f
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(8), 0, dp(8), 0)
            visibility = if (item.status == SerialStore.DONE) android.view.View.GONE else android.view.View.VISIBLE
        }
        line.addView(skip, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        wrap.addView(line)

        val infoLine = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val info = TextView(this).apply { textSize = 12f; setPadding(dp(34), 0, 0, dp(2)) }
        infoLine.addView(info, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        val ok = Button(this).apply {
            text = "맞음"
            textSize = 12f
            minWidth = 0
            minimumWidth = 0
        }
        infoLine.addView(ok, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        wrap.addView(infoLine)
        container.addView(wrap, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(3) })

        val row = Row(item, wrap, edit, info, ok)

        edit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val v = SerialParser.normalize(s.toString())
                if (v == item.code) return
                item.code = v
                item.verified = false
                refreshAll()
            }
        })
        ok.setOnClickListener {
            item.verified = true
            refreshAll()
        }
        skip.text = if (item.status == SerialStore.SKIPPED) "복구" else "제외"
        skip.setOnClickListener {
            item.status = if (item.status == SerialStore.SKIPPED) SerialStore.PENDING else SerialStore.SKIPPED
            skip.text = if (item.status == SerialStore.SKIPPED) "복구" else "제외"
            refreshAll()
        }
        return row
    }

    /** 중복·끝자리 판정이 다른 줄에 영향을 주므로 전체를 다시 칠한다. */
    private fun refreshAll() {
        for (r in rows) {
            val it = r.item
            val issues = store.issuesOf(it)
            val stateText = when (it.status) {
                SerialStore.DONE -> "등록 완료"
                SerialStore.FILLED -> "입력함 (등록 확인 전)"
                SerialStore.SKIPPED -> "제외"
                else -> "대기"
            }
            val problem = issues.isNotEmpty() && it.status != SerialStore.DONE && it.status != SerialStore.SKIPPED
            r.info.text = when {
                problem && it.verified -> "$stateText · 확인함 (${issues.joinToString(", ")})"
                problem -> "⚠ ${issues.joinToString(", ")}"
                else -> stateText
            }
            r.info.setTextColor(if (problem && !it.verified) Color.parseColor("#C62828") else Color.parseColor("#666666"))
            r.ok.visibility = if (problem && !it.verified) android.view.View.VISIBLE else android.view.View.GONE
            r.view.setBackgroundColor(
                Color.parseColor(
                    when {
                        it.status == SerialStore.DONE -> "#EEEEEE"
                        it.status == SerialStore.SKIPPED -> "#F5F5F5"
                        problem && !it.verified -> "#FDECEA"
                        it.status == SerialStore.FILLED -> "#FFF8E1"
                        else -> "#FFFFFF"
                    }
                )
            )
        }
        val total = store.items.size
        summary.text = "전체 $total · 완료 ${store.count(SerialStore.DONE)} · 남음 ${store.count(SerialStore.PENDING)}" +
            "  (10개씩 ${(store.count(SerialStore.PENDING) + 9) / 10}회)"
    }

    private fun addManual() {
        val input = EditText(this).apply {
            typeface = Typeface.MONOSPACE
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            filters = arrayOf(InputFilter.AllCaps(), InputFilter.LengthFilter(SerialParser.LEN))
            hint = "시리얼 15자리"
        }
        AlertDialog.Builder(this)
            .setTitle("시리얼 직접 추가")
            .setView(input)
            .setPositiveButton("추가") { _, _ ->
                val v = SerialParser.normalize(input.text.toString())
                if (v.isNotEmpty()) {
                    store.items += SerialStore.Item(v, SerialStore.PENDING)
                    store.save()
                    rebuild()
                }
            }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun removeWhere(pred: (SerialStore.Item) -> Boolean) {
        store.items.removeAll(pred)
        store.save()
        rebuild()
    }

    private fun confirm(msg: String, action: () -> Unit) {
        AlertDialog.Builder(this)
            .setMessage(msg)
            .setPositiveButton("확인") { _, _ -> action() }
            .setNegativeButton("취소", null)
            .show()
    }
}
