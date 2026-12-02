package com.serialhelper.app

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import org.json.JSONArray
import java.io.File

class MainActivity : AppCompatActivity() {

    private lateinit var web: WebView
    private lateinit var status: TextView
    private lateinit var count: TextView
    private lateinit var sub: TextView
    private lateinit var progress: LinearProgressIndicator
    private lateinit var eventLabel: TextView
    private lateinit var nextBtn: MaterialButton
    private lateinit var store: SerialStore

    /** 페이지를 새로 연 뒤 입력할 시리얼 */
    private var pendingFill: List<String>? = null
    private var retried = false
    private var captureUri: Uri? = null

    /** 입력 직후 잠깐 보여 줄 안내 (다음 updateStatus 까지) */
    private var notice: String? = null

    private val pickImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) recognize(uri)
    }
    private val takePicture = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val u = captureUri
        if (ok && u != null) recognize(u)
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        Ui.applyTheme(this)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        store = SerialStore(this)

        web = findViewById(R.id.web)
        status = findViewById(R.id.status)
        count = findViewById(R.id.count)
        sub = findViewById(R.id.sub)
        progress = findViewById(R.id.progress)
        eventLabel = findViewById(R.id.event)
        nextBtn = findViewById(R.id.next)
        Ui.pill(
            eventLabel,
            MaterialColors.getColor(eventLabel, com.google.android.material.R.attr.colorPrimaryContainer),
            MaterialColors.getColor(eventLabel, com.google.android.material.R.attr.colorOnPrimaryContainer),
        )

        setupGroupChips()

        findViewById<MaterialButton>(R.id.go).setOnClickListener {
            eventBase = null
            openLatest()
        }

        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.addJavascriptInterface(Bridge(), "SerialBridge")
        web.webChromeClient = WebChromeClient()
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                CookieManager.getInstance().flush() // 로그인 유지
                val p = pendingFill
                if (p != null) {
                    pendingFill = null
                    injectFill(p)
                }
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (web.canGoBack()) web.goBack() else finish()
            }
        })

        findViewById<MaterialButton>(R.id.pick).setOnClickListener { pickImage.launch("image/*") }
        findViewById<MaterialButton>(R.id.camera).setOnClickListener { capture() }
        findViewById<MaterialButton>(R.id.list).setOnClickListener { openList() }
        nextBtn.setOnClickListener { onNext() }

        openLatest()
    }

    override fun onResume() {
        super.onResume()
        store.load() // 목록 화면에서 고친 내용 반영
        updateStatus()
    }

    private fun openList() = startActivity(Intent(this, ListActivity::class.java))

    // ---------- 그룹 ----------

    private fun setupGroupChips() {
        val chips = findViewById<ChipGroup>(R.id.groups)
        val current = Ui.groupIndex(this)
        Ui.GROUPS.forEachIndexed { i, g ->
            val chip = Chip(this, null, com.google.android.material.R.attr.chipStyle).apply {
                id = 1000 + i
                text = "${g.emoji} ${g.name.removeSuffix("46")}"
                isCheckable = true
                isCheckedIconVisible = false
                textSize = 14f
                chipCornerRadius = Ui.dp(context, 20).toFloat()
                chipStrokeWidth = 0f
                isChecked = i == current
            }
            if (i == current) {
                chip.chipBackgroundColor = android.content.res.ColorStateList.valueOf(
                    MaterialColors.getColor(chip, com.google.android.material.R.attr.colorPrimary)
                )
                chip.setTextColor(0xFFFFFFFF.toInt())
                chip.setTypeface(chip.typeface, android.graphics.Typeface.BOLD)
            } else {
                chip.chipBackgroundColor = android.content.res.ColorStateList.valueOf(0xFFFFFFFF.toInt())
                chip.setTextColor(getColor(R.color.ink_soft))
            }
            chips.addView(chip)
        }
        chips.setOnCheckedStateChangeListener { _, ids ->
            val i = (ids.firstOrNull() ?: return@setOnCheckedStateChangeListener) - 1000
            if (i != Ui.groupIndex(this)) {
                Ui.setGroupIndex(this, i)
                recreate() // 그룹 색으로 다시 그리기 (로그인은 유지됨)
            }
        }
    }

    // ---------- 이벤트 주소 ----------

    private fun group() = Ui.GROUPS[Ui.groupIndex(this)]

    /** 최신 싱글 이벤트 주소 (# 앞부분). 아직 못 찾았으면 null. */
    private var eventBase: String? = null

    private fun registrationUrl() = "$eventBase#/registration"

    /** 그룹 목록에서 최신 싱글을 찾아 둔 뒤 then 실행. 못 찾으면 그룹 목록 페이지를 띄운다. */
    private fun resolveLatest(then: () -> Unit) {
        val slug = group().slug
        eventLabel.text = "최신 싱글 찾는 중…"
        Thread {
            val single = try { LatestEvent.fetch(slug) } catch (e: Exception) { null }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (single == null) {
                    eventLabel.text = "최신 싱글을 못 찾았어요"
                    toast("최신 싱글 페이지를 못 찾았어요. 목록에서 직접 골라 주세요.")
                    web.loadUrl("${LatestEvent.HOST}/$slug")
                } else {
                    eventBase = "${LatestEvent.HOST}/$slug/$single"
                    eventLabel.text = "✨ $single 응모 페이지"
                    then()
                }
            }
        }.start()
    }

    private fun openLatest() = resolveLatest { web.loadUrl(registrationUrl()) }

    // ---------- 사진 → 시리얼 ----------

    private fun capture() {
        val dir = File(cacheDir, "photos").apply { mkdirs() }
        val file = File(dir, "shot.jpg")
        val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
        captureUri = uri
        takePicture.launch(uri)
    }

    private fun recognize(uri: Uri) {
        notice = "🔍 글자를 읽는 중이에요…"
        updateStatus()
        val image = try {
            InputImage.fromFilePath(this, uri)
        } catch (e: Exception) {
            notice = null
            toast("사진을 열 수 없어요: ${e.message}")
            updateStatus()
            return
        }
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).process(image)
            .addOnSuccessListener { result ->
                val lines = result.textBlocks.flatMap { it.lines }.map { l ->
                    val r = l.boundingBox
                    SerialParser.Line(
                        l.text,
                        r?.exactCenterX() ?: 0f,
                        r?.exactCenterY() ?: 0f,
                        r?.width()?.toFloat() ?: 0f,
                    )
                }
                notice = null
                onRecognized(SerialParser.extract(lines))
            }
            .addOnFailureListener { e ->
                notice = null
                toast("인식 실패: ${e.message}")
                updateStatus()
            }
    }

    private fun onRecognized(found: List<String>) {
        updateStatus()
        if (found.isEmpty()) {
            dialog()
                .setTitle("🥲 시리얼을 못 찾았어요")
                .setMessage("시리얼 칸이 잘 보이게, 흔들리지 않게 다시 찍어 주세요.\n카톡 등으로 압축된 사진보다 원본 사진이 잘 읽혀요.")
                .setPositiveButton("확인", null)
                .show()
            return
        }
        val (added, dup) = store.addAll(found)
        val suspicious = store.items.count { it.status == SerialStore.PENDING && !it.verified && store.issuesOf(it).isNotEmpty() }
        val rounds = (store.count(SerialStore.PENDING) + SerialStore.BATCH - 1) / SerialStore.BATCH
        val msg = buildString {
            append("새로 추가 ${added}개")
            if (dup > 0) append(" · 이미 있던 ${dup}개")
            append("\n\n사진 속 응모권 수와 맞는지 꼭 확인해 주세요.\n")
            append("한 번에 10개씩, ${rounds}번에 나눠 입력할게요.")
            if (suspicious > 0) append("\n\n⚠️ 확인이 필요한 시리얼 ${suspicious}개 — 목록에서 빨간 칸을 봐 주세요.")
        }
        dialog()
            .setTitle("🎉 시리얼 ${found.size}개를 찾았어요")
            .setMessage(msg)
            .setPositiveButton("목록 확인") { _, _ -> openList() }
            .setNegativeButton("닫기", null)
            .show()
    }

    // ---------- 10개씩 입력 ----------

    private fun onNext() {
        val filled = store.filled()
        if (filled.isEmpty()) {
            fillNext()
            return
        }
        dialog()
            .setTitle("직전 ${filled.size}개, 등록했나요?")
            .setMessage(
                "「シリアルナンバー登録」으로 등록을 마쳤다면 [완료]를 눌러 주세요.\n\n" +
                    "• 완료 → 다음 10개를 입력해요\n" +
                    "• 다시 입력 → 같은 시리얼을 다시 넣어요 (오류가 났거나 아직 안 눌렀을 때)"
            )
            .setPositiveButton("완료, 다음 10개") { _, _ ->
                filled.forEach { it.status = SerialStore.DONE }
                store.save()
                fillNext()
            }
            .setNeutralButton("다시 입력") { _, _ -> startFill(filled) }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun fillNext() {
        val batch = store.nextBatch()
        if (batch.isEmpty()) {
            updateStatus()
            toast(if (store.items.isEmpty()) "먼저 사진을 불러와 주세요" else "🎉 모든 시리얼을 다 입력했어요")
            return
        }
        startFill(batch)
    }

    private fun startFill(batch: List<SerialStore.Item>) {
        if (eventBase == null) {
            resolveLatest { startFill(batch) }
            return
        }
        val blocking = store.blocking(batch)
        if (blocking.isNotEmpty()) {
            dialog()
                .setTitle("⚠️ 확인이 필요한 시리얼")
                .setMessage(
                    blocking.joinToString("\n") { "${it.code.ifEmpty { "(빈칸)" }} — ${store.issuesOf(it).joinToString(", ")}" } +
                        "\n\n등록에 여러 번 실패하면 계정이 일시 정지될 수 있어요. 목록에서 고치거나 [맞음]을 눌러 주세요."
                )
                .setPositiveButton("목록 열기") { _, _ -> openList() }
                .setNegativeButton("취소", null)
                .show()
            return
        }
        // 지금 입력하는 묶음만 FILLED 로 (이전 FILLED 는 "다시 입력"일 때 그대로)
        batch.forEach { it.status = SerialStore.FILLED }
        store.save()
        updateStatus()
        retried = false
        val codes = batch.map { it.code }
        val target = registrationUrl().substringBefore("#")
        val current = web.url?.substringBefore("#")
        if (current != target) {
            pendingFill = codes
            web.loadUrl(registrationUrl())
        } else {
            injectFill(codes)
        }
    }

    private fun injectFill(codes: List<String>) {
        val js = """
            (async function(codes){
              const sleep = ms => new Promise(r => setTimeout(r, ms));
              if (location.hash !== '#/registration') location.hash = '#/registration';
              for (let t = 0; t < 100 && !document.querySelector('#inputSerial1'); t++) await sleep(100);
              if (!document.querySelector('#inputSerial1')) { SerialBridge.onFill('NOFORM', 0, codes.length); return; }
              const all = () => [...document.querySelectorAll('input[id^="inputSerial"]')];
              for (let g = 0; g < 15 && all().length < codes.length; g++) {
                const add = [...document.querySelectorAll('button')].find(b => b.innerText.includes('入力枠を追加'));
                if (!add) break;
                add.click();
                await sleep(120);
              }
              const setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set;
              const ins = all();
              ins.forEach((el, i) => {
                setter.call(el, codes[i] || '');
                el.dispatchEvent(new Event('input', { bubbles: true }));
              });
              await sleep(200);
              const ok = ins.filter((el, i) => codes[i] && el.value === codes[i]).length;
              const reg = [...document.querySelectorAll('button')].find(b => b.innerText.includes('シリアルナンバー登録'));
              if (reg) reg.scrollIntoView({ block: 'center' });
              SerialBridge.onFill('OK', ok, codes.length);
            })(${JSONArray(codes)});
        """.trimIndent()
        web.evaluateJavascript(js, null)
    }

    inner class Bridge {
        @JavascriptInterface
        fun onFill(result: String, ok: Int, total: Int) {
            runOnUiThread { onFillResult(result, ok, total) }
        }
    }

    private fun onFillResult(result: String, ok: Int, total: Int) {
        if (result == "NOFORM") {
            if (!retried) {
                retried = true
                pendingFill = store.filled().map { it.code }
                web.loadUrl(registrationUrl())
                return
            }
            store.filled().forEach { it.status = SerialStore.PENDING }
            store.save()
            updateStatus()
            dialog()
                .setTitle("등록 화면을 못 찾았어요")
                .setMessage("로그인이 풀렸거나 페이지가 바뀌었을 수 있어요.\n로그인한 뒤 다시 눌러 주세요.")
                .setPositiveButton("확인", null)
                .show()
            return
        }
        notice = if (ok == total) "✅ ${ok}개 입력 완료! 확인 후 「シリアルナンバー登録」을 눌러 주세요"
        else "⚠️ ${total}개 중 ${ok}개만 들어갔어요 — 화면을 확인해 주세요"
        updateStatus()
    }

    // ---------- 표시 ----------

    private fun updateStatus() {
        val total = store.items.size
        val done = store.count(SerialStore.DONE)
        val filled = store.count(SerialStore.FILLED)
        val pending = store.count(SerialStore.PENDING)
        val skipped = store.count(SerialStore.SKIPPED)
        val target = total - skipped

        if (total == 0) {
            status.text = "시작해 볼까요? 🙌"
            count.text = ""
            progress.progress = 0
            sub.text = "① 위 화면에서 로그인  ② 시리얼 사진 불러오기  ③ 10개씩 입력"
        } else {
            status.text = when {
                pending == 0 && filled == 0 -> "🎉 전부 끝났어요!"
                filled > 0 -> "입력한 ${filled}개를 등록해 주세요"
                else -> "남은 시리얼 ${pending}개"
            }
            count.text = "$done / $target"
            progress.setProgressCompat(if (target > 0) done * 100 / target else 0, true)
            sub.text = buildString {
                append("완료 $done · 남음 $pending")
                if (filled > 0) append(" · 입력중 $filled")
                if (skipped > 0) append(" · 제외 $skipped")
            }
        }
        notice?.let { sub.text = it }

        val n = minOf(SerialStore.BATCH, pending)
        nextBtn.text = when {
            filled > 0 -> if (n > 0) "등록했어요 → 다음 ${n}개 ✨" else "등록했어요 ✔"
            n > 0 -> "다음 ${n}개 입력하기 ✨"
            else -> "입력할 시리얼이 없어요"
        }
        nextBtn.isEnabled = filled > 0 || n > 0
        notice = null
    }

    private fun dialog() = MaterialAlertDialogBuilder(this)

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}
