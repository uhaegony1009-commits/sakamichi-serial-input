package com.serialhelper.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SerialParserTest {
    private fun L(t: String, cx: Float = 0f, cy: Float = 0f, w: Float = 0f, h: Float = 0f) = SerialParser.Line(t, cx, cy, w, h)

    @Test
    fun recognizesAnyLengthAndEnding() {
        // 노기 15자리 AF, 히나타 14자리 TN·DG, 사쿠라 13자리 EW, 노기 36th 끝 CF — 고정 규칙 없이 전부 인식
        val lines = listOf(
            L("8T9PB5T4YKV98AF"), L("PUCMU5HKR6GJTN"), L("56U68EPP886PDG"),
            L("3UJWG9DPYR2EW"), L("TYKL9RW4T7QR2CF"), L("QXHCKQAFCGPVWE8"),
        )
        assertEquals(
            listOf("8T9PB5T4YKV98AF", "PUCMU5HKR6GJTN", "56U68EPP886PDG", "3UJWG9DPYR2EW", "TYKL9RW4T7QR2CF", "QXHCKQAFCGPVWE8"),
            SerialParser.extract(lines),
        )
    }

    @Test
    fun ignoresNoise() {
        assertNull(SerialParser.serialRun("初回仕様限定盤TYPE-A (SRCL 13660~1)"))
        assertNull(SerialParser.serialRun("https://ticket.fortunemeets.app/nogizaka46/"))
        assertNull(SerialParser.serialRun("※裏面の注意事項をご確認ください"))
        assertNull(SerialParser.serialRun("2026年9月30日 10:00"))
        assertNull(SerialParser.serialRun("ABC12"))
    }

    @Test
    fun cleansMisreads() {
        assertEquals("XG64JEU494JFSAF", SerialParser.serialRun("XG64JEU 494 JFSAF"))      // 띄어쓰기
        assertEquals("4WBAWU5T9WUX5AF", SerialParser.serialRun("4WBAWU5T9WU)(5AF"))      // X 를 )( 로
        assertEquals("M6LG4HLTPTNBAAF", SerialParser.serialRun("M6LG4HLTPTNBAAF '`仆"))   // 끝 잡티
    }

    @Test
    fun voteAndGap() {
        // 한 열에 4칸, 3번째 칸은 아무 배율에서도 못 읽음 → gap. 2번째는 배율마다 달라서 check.
        fun pass(second: String) = listOf(
            L("PUCMU5HKR6GJTN", 300f, 100f, 280f, 20f),
            L(second, 300f, 180f, 280f, 20f),
            L("6RNZDZYHJUBSTN", 300f, 340f, 280f, 20f),
            L("JEXLPBRXHD55TN", 300f, 420f, 280f, 20f),
        )
        val slots = SerialParser.analyze(listOf(pass("9J4VLBBM66R2TN"), pass("9J4VLBBM66R2TN"), pass("9J4VLBBN66R2TN")))
        assertEquals(listOf("ok", "check", "gap", "ok", "ok"), slots.map { it.status })
        assertEquals("", slots[2].code)
    }

    @Test
    fun endingFromSamePhotoAndSuggestion() {
        val codes = listOf("WXZR5TAQWG4AMAF", "EPTFCYWZD4UN8AF", "CDM8TKYNAGQCSAF", "8M8TRN39KWAHAAF", "54ELBGDPEAU8AAF", "FQT7FKDVXQNAJAF")
        assertEquals("AF", SerialParser.commonEnding(codes))
        assertEquals("7499C3FN5FXD5AF", SerialParser.suggest("7499C3FN5FXD5", 15, "AF"))   // AF 통째로 빠짐
        assertEquals("BDAKQ5R67D798AF", SerialParser.suggest("BDAKQ5R67D798A", 15, "AF"))  // F 하나 빠짐
        assertNull(SerialParser.suggest("BT863L7EVKWAF", 15, "AF"))                        // 앞이 빠진 건 제안 안 함
        assertTrue(SerialParser.issues("7VV4QPJQ5EQLDAY", 15, false, "AF").any { it.kind == SerialParser.Issue.ENDING })
        // 끝 글자가 섞여 있으면(70% 미만) 비교 안 함
        assertNull(SerialParser.commonEnding(listOf("PUCMU5HKR6GJTN", "56U68EPP886PDG", "3UJWG9DPYR2EW", "TYKL9RW4T7QR2CF", "QXHCKQAFCGPVWE8")))
    }

    @Test
    fun positionUsesSerialWordsOnly() {
        // 왼쪽 책상 무늬가 "|ii" 같은 글자로 읽혀 한 줄에 섞인 경우: 위치는 시리얼 부분만
        val l = L("|ii! YX37LEVYKEAXAAF", 150f, 100f, 300f, 20f).copy(
            words = listOf(SerialParser.Word("|ii!", 0f, 90f, 40f, 110f), SerialParser.Word("YX37LEVYKEAXAAF", 60f, 90f, 300f, 110f)),
        )
        val (line, code) = SerialParser.extractPairs(listOf(l)).single()
        assertEquals("YX37LEVYKEAXAAF", code)
        assertEquals(180f, line.cx, 0.01f)
        assertEquals(240f, line.w, 0.01f)
    }

    @Test
    fun warnsOnly() {
        assertTrue(SerialParser.issues("PUCMU5HKR6GJTN", 14).isEmpty())
        assertTrue(SerialParser.issues("PUCMU5HKR6GJ", 14).any { it.kind == SerialParser.Issue.LEN && it.a == 12 })
        assertTrue(SerialParser.issues("PUCMU5HKR6GOTN", 14).any { it.kind == SerialParser.Issue.CONFUSING })
        assertTrue(SerialParser.issues("PUCMU5HKR6GJTN", 14, duplicate = true).any { it.kind == SerialParser.Issue.DUP })
    }
}
