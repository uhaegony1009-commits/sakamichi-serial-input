package com.serialhelper.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LatestEventTest {
    @Test
    fun picksHighestSingleNumber() {
        // 실제 노기 목록 순서 (생일·스페셜·앨범 링크 섞임)
        val html = listOf("43rd", "42nd", "13thbirthday", "41st", "41st-special", "5thAL", "40th", "9th")
            .joinToString("\n") { """<a href="/nogizaka46/$it">x</a>""" }
        assertEquals("43rd", LatestEvent.parse(html, "nogizaka46"))
    }

    @Test
    fun ignoresLivesAndOtherGroups() {
        val html = """
            <a href="/hinatazaka46/MemorialLive7kaimenohinatansai">x</a>
            <a href="/hinatazaka46/17th">x</a>
            <a href="/hinatazaka46/18th">x</a>
            <a href="/nogizaka46/43rd">x</a>
        """
        assertEquals("18th", LatestEvent.parse(html, "hinatazaka46"))
    }

    @Test
    fun noListGivesNull() {
        // 사쿠라자카의 "페이지 선택" 안내 화면
        val html = """<a href="https://ticket.fortunemeets.app/sakurazaka46">応募ページはこちら</a>"""
        assertNull(LatestEvent.parse(html, "sakurazaka46"))
    }
}
