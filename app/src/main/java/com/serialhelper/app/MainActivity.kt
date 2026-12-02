package com.serialhelper.app

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import org.json.JSONArray
import java.io.File

class MainActivity : AppCompatActivity() {

    private val groups = listOf(
        "노기자카46" to "nogizaka46",
        "사쿠라자카46" to "sakurazaka46",
        "히나타자카46" to "hinatazaka46",
    )

    private lateinit var web: WebView
    private lateinit var status: TextView
    private lateinit var group: Spinner
    private lateinit var single: EditText
    private lateinit var nextBtn: Button
    private lateinit var store: SerialStore

    /** 페이지를 새로 연 뒤 입력할 시리얼 */
    private var pendingFill: List<String>? = null
    private var retried = false
    private var captureUri: Uri? = null

    private val pickImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) recognize(uri)
    }
    private val takePicture = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val u = captureUri
        if (ok && u != null) recognize(u)
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        store = SerialStore(this)

        web = findViewById(R.id.web)
        status = findViewById(R.id.status)
        group = findViewById(R.id.group)
        single = findViewById(R.id.single)
        nextBtn = findViewById(R.id.next)

        val prefs = getSharedPreferences("settings", MODE_PRIVATE)
        group.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, groups.map { it.first })
        group.setSelection(prefs.getInt("group", 0))
        single.setText(prefs.getString("single", "43rd"))

        findViewById<Button>(R.id.go).setOnClickListener { openRegistration() }
        single.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_GO) { openRegistration(); true } else false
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

        findViewById<Button>(R.id.pick).setOnClickListener { pickImage.launch("image/*") }
        findViewById<Button>(R.id.camera).setOnClickListener { capture() }
        findViewById<Button>(R.id.list).setOnClickListener { startActivity(Intent(this, ListActivity::class.java)) }
        nextBtn.setOnClickListener { onNext() }

        if (savedInstanceState == null) web.loadUrl(registrationUrl())
        else web.restoreState(savedInstanceState)
    }

    override fun onResume() {
        super.onResume()
        store.load() // 목록 화면에서 고친 내용 반영
        updateStatus()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
    }

    // ---------- 이벤트 주소 ----------

    private fun registrationUrl(): String {
        val s = single.text.toString().trim()
        if (s.startsWith("http")) return if (s.contains("#")) s else "$s#/registration"
        val slug = groups[group.selectedItemPosition].second
        return "https://ticket.fortunemeets.app/$slug/$s#/registration"
    }

    private fun openRegistration() {
        getSharedPreferences("settings", MODE_PRIVATE).edit()
            .putInt("group", group.selectedItemPosition)
            .putString("single", single.text.toString().trim())
            .apply()
        web.loadUrl(registrationUrl())
    }

    // ---------- 사진 → 시리얼 ----------

    private fun capture() {
        val dir = File(cacheDir, "photos").apply { mkdirs() }
        val file = File(dir, "shot.jpg")
        val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
        captureUri = uri
        takePicture.launch(uri)
    }

    private fun recognize(uri: Uri) {
        status.text = "글자 인식 중…"
        val image = try {
            InputImage.fromFilePath(this, uri)
        } catch (e: Exception) {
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
                onRecognized(SerialParser.extract(lines))
            }
            .addOnFailureListener { e ->
                toast("인식 실패: ${e.message}")
                updateStatus()
            }
    }

    private fun onRecognized(found: List<String>) {
        updateStatus()
        if (found.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("시리얼을 못 찾았어요")
                .setMessage("시리얼 칸이 잘 보이게, 흔들리지 않게 다시 찍어 주세요.\n카톡 등으로 압축된 사진보다 원본 사진이 잘 읽힙니다.")
                .setPositiveButton("확인", null)
                .show()
            return
        }
        val (added, dup) = store.addAll(found)
        val suspicious = store.items.count { it.status == SerialStore.PENDING && !it.verified && store.issuesOf(it).isNotEmpty() }
        val rounds = (store.count(SerialStore.PENDING) + SerialStore.BATCH - 1) / SerialStore.BATCH
        val msg = buildString {
            append("시리얼 ${found.size}개를 찾았어요.\n")
            append("새로 추가 ${added}개")
            if (dup > 0) append(" · 이미 목록에 있음 ${dup}개")
            append("\n\n사진 속 응모권 수와 맞는지 꼭 확인해 주세요.\n")
            append("사이트는 한 번에 10개까지라서 ${rounds}번에 나눠 입력합니다.")
            if (suspicious > 0) append("\n\n⚠ 확인이 필요한 시리얼 ${suspicious}개 — 목록에서 빨간 줄을 고쳐 주세요.")
        }
        AlertDialog.Builder(this)
            .setTitle("인식 완료")
            .setMessage(msg)
            .setPositiveButton("목록 확인") { _, _ -> startActivity(Intent(this, ListActivity::class.java)) }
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
        AlertDialog.Builder(this)
            .setTitle("직전 ${filled.size}개 등록 결과")
            .setMessage(
                "직전에 입력한 ${filled.size}개를 「シリアルナンバー登録」으로 등록 완료했나요?\n\n" +
                    "• 완료 → 다음 10개를 입력합니다\n" +
                    "• 다시 입력 → 같은 시리얼을 다시 넣습니다 (오류가 났거나 아직 안 눌렀을 때)"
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
            toast(if (store.items.isEmpty()) "먼저 사진을 불러와 주세요" else "남은 시리얼이 없어요")
            return
        }
        startFill(batch)
    }

    private fun startFill(batch: List<SerialStore.Item>) {
        val blocking = store.blocking(batch)
        if (blocking.isNotEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("확인이 필요한 시리얼")
                .setMessage(
                    blocking.joinToString("\n") { "${it.code.ifEmpty { "(빈칸)" }} — ${store.issuesOf(it).joinToString(", ")}" } +
                        "\n\n등록에 여러 번 실패하면 계정이 일시 정지될 수 있어요. 목록에서 고치거나 \"맞음\"을 눌러 주세요."
                )
                .setPositiveButton("목록 열기") { _, _ -> startActivity(Intent(this, ListActivity::class.java)) }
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
            AlertDialog.Builder(this)
                .setTitle("등록 화면을 못 찾았어요")
                .setMessage("로그인이 풀렸거나 주소가 틀렸을 수 있어요.\n위쪽에서 그룹·싱글을 확인하고, 로그인한 뒤 다시 눌러 주세요.")
                .setPositiveButton("확인", null)
                .show()
            return
        }
        updateStatus()
        if (ok == total) {
            status.text = "✅ ${ok}개 입력됨 — 내용 확인 후 「シリアルナンバー登録」을 직접 눌러 주세요"
        } else {
            status.text = "⚠ ${total}개 중 ${ok}개만 입력됨 — 화면을 확인해 주세요"
        }
    }

    // ---------- 표시 ----------

    private fun updateStatus() {
        val total = store.items.size
        val done = store.count(SerialStore.DONE)
        val filled = store.count(SerialStore.FILLED)
        val pending = store.count(SerialStore.PENDING)
        val skipped = store.count(SerialStore.SKIPPED)
        status.text = if (total == 0) {
            "① 사이트에 로그인 ② 시리얼 사진 불러오기 ③ 10개씩 입력"
        } else buildString {
            append("전체 $total · 완료 $done")
            if (filled > 0) append(" · 입력중 $filled")
            append(" · 남음 $pending")
            if (skipped > 0) append(" · 제외 $skipped")
        }
        val n = minOf(SerialStore.BATCH, pending)
        nextBtn.text = when {
            filled > 0 -> "등록 완료 → 다음 ${if (n > 0) "${n}개" else ""} 입력"
            n > 0 -> "다음 ${n}개 입력"
            else -> "입력할 시리얼 없음"
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}
