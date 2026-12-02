package com.serialhelper.app

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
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
import com.google.android.gms.tasks.Tasks
import org.json.JSONArray
import java.io.File
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt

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

    /** 사진 열기 (회전 정보 반영, 긴 변 최대 4000px) */
    private fun decodeBitmap(uri: Uri): Bitmap {
        val maxLong = 4000
        return if (Build.VERSION.SDK_INT >= 28) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { d, info, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val long = maxOf(info.size.width, info.size.height)
                if (long > maxLong) {
                    val s = maxLong.toFloat() / long
                    d.setTargetSize((info.size.width * s).roundToInt(), (info.size.height * s).roundToInt())
                }
            }
        } else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxLong) sample *= 2
            contentResolver.openInputStream(uri).use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
            } ?: throw IllegalStateException("사진을 열 수 없어요")
        }
    }

    /**
     * 반사광·그림자 펴기: 흑백 → 크게 흐린 배경으로 나눠 밝기 차이 제거 → 위아래 1% 잘라 대비 늘리기.
     * 메모리를 아끼려고 긴 변 3000px 이하로 만든다.
     */
    private fun enhance(src: Bitmap): Bitmap {
        val s = minOf(1f, 3000f / maxOf(src.width, src.height))
        val w = (src.width * s).roundToInt()
        val h = (src.height * s).roundToInt()
        val base = if (s < 1f) Bitmap.createScaledBitmap(src, w, h, true) else src
        val px = IntArray(w * h)
        base.getPixels(px, 0, w, 0, 0, w, h)
        if (base !== src) base.recycle()
        val gray = IntArray(w * h) { i ->
            val c = px[i]
            ((c shr 16 and 0xff) * 299 + (c shr 8 and 0xff) * 587 + (c and 0xff) * 114) / 1000
        }
        // 배경: 아주 작게 줄였다가 부드럽게 키우면 큰 흐림과 비슷하다
        val grayBm = Bitmap.createBitmap(IntArray(w * h) { 0xff shl 24 or (gray[it] * 0x010101) }, w, h, Bitmap.Config.ARGB_8888)
        val tiny = Bitmap.createScaledBitmap(grayBm, maxOf(1, w / 40), maxOf(1, h / 40), true)
        grayBm.recycle()
        val bgBm = Bitmap.createScaledBitmap(tiny, w, h, true)
        tiny.recycle()
        bgBm.getPixels(px, 0, w, 0, 0, w, h)
        bgBm.recycle()
        val hist = IntArray(256)
        for (i in gray.indices) {
            val b = maxOf(px[i] and 0xff, 1)
            val v = minOf(255, gray[i] * 235 / b)
            gray[i] = v
            hist[v]++
        }
        val cut = w * h / 100
        var lo = 0; var acc = 0
        while (lo < 255 && acc + hist[lo] < cut) { acc += hist[lo]; lo++ }
        var hi = 255; acc = 0
        while (hi > 0 && acc + hist[hi] < cut) { acc += hist[hi]; hi-- }
        val range = maxOf(1, hi - lo)
        for (i in gray.indices) {
            val v = ((gray[i] - lo) * 255 / range).coerceIn(0, 255)
            px[i] = 0xff shl 24 or (v * 0x010101)
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    /** 사진에서 그 칸만 잘라 작은 그림 파일로 (목록에서 대조용) */
    private fun saveThumb(src: Bitmap, s: SerialParser.Slot, centerX: Float): String? = try {
        val bw = s.w * 1.25f
        val bh = s.h * 2.6f
        val x = (centerX - bw / 2).coerceAtLeast(0f)
        val y = (s.cy - bh / 2).coerceAtLeast(0f)
        val w = minOf(src.width - x, bw)
        val h = minOf(src.height - y, bh)
        if (w < 4f || h < 4f) null else {
            val crop = Bitmap.createBitmap(src, x.toInt(), y.toInt(), w.toInt(), h.toInt())
            val outW = 480
            val outH = (h / w * outW).roundToInt().coerceAtLeast(20)
            val small = Bitmap.createScaledBitmap(crop, outW, outH, true)
            val dir = File(filesDir, "thumbs").apply { mkdirs() }
            val f = File(dir, UUID.randomUUID().toString() + ".jpg")
            f.outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 80, it) }
            if (small !== crop) small.recycle()
            if (crop !== src) crop.recycle()
            f.absolutePath
        }
    } catch (e: Exception) {
        null
    }

    private fun recognize(uri: Uri) {
        notice = "🔍 사진을 여는 중…"
        updateStatus()
        Thread {
            try {
                val src = decodeBitmap(uri)
                val long = maxOf(src.width, src.height).toFloat()
                val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                // 반사광·그림자를 펴고 대비를 높인 사진 (흐린 글자가 훨씬 잘 읽힌다)
                val enh = enhance(src)
                val enhScale = enh.width.toFloat() / src.width // 보정 사진 → 원본 좌표
                // 보정 사진·원본을 크기를 바꿔 세 번씩 읽고 칸마다 비교 (모두 같으면 확정, 아니면 "확인 필요")
                val targets = listOf(2400f, 3200f, 4000f)
                val total = targets.size * 2
                var step = 0
                fun read(img: Bitmap, toSrc: Float): List<List<SerialParser.Line>> {
                    val lg = maxOf(img.width, img.height).toFloat()
                    return targets.map { target ->
                        step++
                        runOnUiThread {
                            notice = "🔍 사진을 꼼꼼히 읽는 중… ($step / $total)"
                            updateStatus()
                        }
                        val s = minOf(2.5f, target / lg)
                        val bm = if (abs(s - 1f) < 0.01f) img
                        else Bitmap.createScaledBitmap(img, (img.width * s).roundToInt(), (img.height * s).roundToInt(), true)
                        val result = Tasks.await(recognizer.process(InputImage.fromBitmap(bm, 0)))
                        if (bm !== img) bm.recycle()
                        val k = s * toSrc // 읽은 좌표 → 원본 좌표
                        result.textBlocks.flatMap { it.lines }.map { l ->
                            val r = l.boundingBox
                            SerialParser.Line(
                                l.text,
                                (r?.exactCenterX() ?: 0f) / k,
                                (r?.exactCenterY() ?: 0f) / k,
                                (r?.width() ?: 0) / k,
                                (r?.height() ?: 0) / k,
                                // 단어별 위치 (줄에 잡티가 섞여도 시리얼 부분만의 위치를 알 수 있게)
                                l.elements.mapNotNull { e ->
                                    e.boundingBox?.let { b -> SerialParser.Word(e.text, b.left / k, b.top / k, b.right / k, b.bottom / k) }
                                },
                            )
                        }
                    }
                }
                val enhPasses = read(enh, enhScale)
                enh.recycle()
                val orgPasses = read(src, 1f)
                recognizer.close()
                // 보정 사진 3번 + 원본 3번, 여섯 번 읽은 결과를 칸마다 다수결 (좌표는 모두 원본 기준)
                val merged = SerialParser.analyze(enhPasses + orgPasses)
                // 사진 조각은 같은 열의 가운데를 기준으로 (글자 일부만 읽힌 칸도 한쪽으로 밀리지 않게)
                val colX = SerialParser.columnCenters(merged)
                val slots = merged.map { it to (if (it.w > 0f) saveThumb(src, it, colX[it] ?: it.cx) else null) }
                src.recycle()
                runOnUiThread {
                    notice = null
                    onRecognized(slots)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    notice = null
                    toast("사진을 읽지 못했어요: ${e.message}")
                    updateStatus()
                }
            }
        }.start()
    }

    private fun onRecognized(slots: List<Pair<SerialParser.Slot, String?>>) {
        updateStatus()
        if (slots.isEmpty()) {
            dialog()
                .setTitle("🥲 시리얼을 못 찾았어요")
                .setMessage("시리얼 칸이 잘 보이게, 흔들리지 않게 다시 찍어 주세요.\n카톡 등으로 압축된 사진보다 원본 사진이 잘 읽혀요.")
                .setPositiveButton("확인", null)
                .show()
            return
        }
        val (_, dup) = store.addSlots(slots)
        val n = { st: String -> slots.count { it.first.status == st } }
        val miss = n("bad") + n("gap")
        val rounds = (store.count(SerialStore.PENDING) + SerialStore.BATCH - 1) / SerialStore.BATCH
        val msg = buildString {
            append("✅ 확정 ${n("ok")}개")
            if (n("check") > 0) append("\n👀 확인 필요 ${n("check")}개 — 사진과 비교 후 [맞음]")
            if (miss > 0) append("\n✏️ 못 읽은 칸 ${miss}개 — 사진 조각을 보고 직접 입력")
            if (dup > 0) append("\n(이미 목록에 있던 ${dup}개는 건너뜀)")
            append("\n\n사진 속 응모권 수(${slots.size}장)와 맞는지 꼭 확인해 주세요.")
            append("\n한 번에 10개씩, ${rounds}번에 나눠 입력할게요.")
        }
        dialog()
            .setTitle("🎉 응모권 ${slots.size}장을 찾았어요")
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
