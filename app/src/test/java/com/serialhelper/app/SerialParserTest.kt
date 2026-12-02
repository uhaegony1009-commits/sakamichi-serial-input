package com.serialhelper.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SerialParserTest {
    private fun L(t: String, cx: Float = 0f, cy: Float = 0f, w: Float = 0f) = SerialParser.Line(t, cx, cy, w)

    @Test
    fun extractsSerialsAndIgnoresNoise() {
        val lines = listOf(
            L("乃木坂46 41stシングル"),
            L("https://ticket.fortunemeets.app/nogizaka46/"),
            L("初回仕様限定盤TYPE-A (SRCL 13660~1)"),
            L("シリアルナンバー"),
            L("8T9PB5T4YKV98AF"),
            L("F45RQM7GBPE4SAF"),
            L("XG64JEU 494 JFSAF"),        // 띄어쓰기 섞여 읽힘
            L("xz9bhmntzz5g5af"),          // 소문자로 읽힘
            L("I76CBT7GQNK8T5AF"),         // 앞에 잡티 1글자
            L("DEG9NXPJ6TDYAF"),           // 한 글자 놓침 → 목록에 넣고 표시
            L("※裏面の注意事項をご確認ください"),
            L("8T9PB5T4YKV98AF"),          // 중복
        )
        val out = SerialParser.extract(lines)
        assertEquals(
            listOf("8T9PB5T4YKV98AF", "F45RQM7GBPE4SAF", "XG64JEU494JFSAF", "XZ9BHMNTZZ5G5AF", "76CBT7GQNK8T5AF", "DEG9NXPJ6TDYAF"),
            out,
        )
    }

    @Test
    fun flagsSuspiciousCodes() {
        assertTrue(SerialParser.issues("8T9PB5T4YKV98AF", "AF").isEmpty())
        assertTrue(SerialParser.issues("8T9PB5T4YKV98AF", null).isEmpty())
        assertTrue(SerialParser.issues("3E7MD5Z98FXK8AF", "AF").isEmpty())
        // 0 / O / 1 / I 는 응모권에 안 쓰임
        assertTrue(SerialParser.issues("8T9PB5T4YKV9OAF", "AF").any { it.contains("의심") })
        assertTrue(SerialParser.issues("8T9PB5T4YKV91AF", "AF").any { it.contains("의심") })
        assertTrue(SerialParser.issues("DEG9NXPJ6TDYAF", "AF").any { it.contains("14자리") })
        assertTrue(SerialParser.issues("8T9PB5T4YKV98AB", "AF").any { it.contains("AF") })
        assertTrue(SerialParser.issues("8T9PB5T4YKV98AF", "AF", duplicate = true).contains("중복"))
    }

    @Test
    fun sortsColumnsLeftToRightTopToBottom() {
        // 사진처럼 2열: 오른쪽 열을 먼저, 위아래 섞어서 넣어도 왼쪽 열 위→아래, 오른쪽 열 위→아래 순서
        val lines = listOf(
            L("XZ9BHMNTZZ5G5AF", cx = 760f, cy = 600f, w = 300f),
            L("F45RQM7GBPE4SAF", cx = 290f, cy = 670f, w = 300f),
            L("DEG9NXPJ6TDYAAF", cx = 750f, cy = 685f, w = 300f),
            L("8T9PB5T4YKV98AF", cx = 280f, cy = 590f, w = 300f),
            L("XG64JEU494JFSAF", cx = 285f, cy = 750f, w = 300f),
        )
        assertEquals(
            listOf("8T9PB5T4YKV98AF", "F45RQM7GBPE4SAF", "XG64JEU494JFSAF", "XZ9BHMNTZZ5G5AF", "DEG9NXPJ6TDYAAF"),
            SerialParser.extract(lines),
        )
    }

    @Test
    fun suffixDetection() {
        assertEquals("AF", SerialParser.dominantSuffix(listOf("8T9PB5T4YKV98AF", "F45RQM7GBPE4SAF", "XG64JEU494JFSAF", "ZZZZZZZZZZZZZZB")))
        assertEquals(null, SerialParser.dominantSuffix(listOf("8T9PB5T4YKV98AF")))
    }
}
