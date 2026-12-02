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
    fun warnsOnly() {
        assertTrue(SerialParser.issues("PUCMU5HKR6GJTN", 14).isEmpty())
        assertTrue(SerialParser.issues("PUCMU5HKR6GJ", 14).any { it.contains("12자리") })
        assertTrue(SerialParser.issues("PUCMU5HKR6GOTN", 14).any { it.contains("헷갈리는") })
        assertTrue(SerialParser.issues("PUCMU5HKR6GJTN", 14, duplicate = true).contains("중복"))
    }
}
