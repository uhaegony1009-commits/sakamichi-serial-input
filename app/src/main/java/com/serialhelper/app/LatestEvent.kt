package com.serialhelper.app

import java.net.HttpURLConnection
import java.net.URL

/** 그룹 응모 목록 페이지에서 최신 싱글(번호가 가장 큰 "43rd", "16th" …)을 찾는다. */
object LatestEvent {
    const val HOST = "https://ticket.fortunemeets.app"

    /** 목록 HTML 에서 최신 싱글 경로 이름. 예: "43rd". 없으면 null. */
    fun parse(html: String, slug: String): String? =
        Regex("""href="(?:$HOST)?/$slug/(\d+)(st|nd|rd|th)"""")
            .findAll(html)
            .maxByOrNull { it.groupValues[1].toInt() }
            ?.let { it.groupValues[1] + it.groupValues[2] }

    /** 네트워크로 목록을 받아 찾는다 (백그라운드 스레드에서 호출). */
    fun fetch(slug: String): String? {
        val url = "$HOST/$slug"
        val conn = URL(url).openConnection() as HttpURLConnection
        return try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 10_000
            // 사쿠라자카는 Referer 가 없으면 목록 대신 "페이지 선택" 안내 화면을 준다
            conn.setRequestProperty("Referer", url)
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) SerialApp")
            if (conn.responseCode != 200) return null
            parse(conn.inputStream.bufferedReader(Charsets.UTF_8).readText(), slug)
        } finally {
            conn.disconnect()
        }
    }
}
