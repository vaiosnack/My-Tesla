package com.example.teslacam.briefing

import com.example.teslacam.service.TtsFeedback

/**
 * v1.2.1: 수동 브리핑 버튼의 상태 줄·미리보기 문구(순수 Kotlin — JVM 단위 테스트 대상).
 */
object BriefingStatusText {
    const val PREPARING = "브리핑 준비 중…"
    const val NO_CONTENT = "읽을 브리핑 내용이 없어요 — 인터넷 연결·브리핑 항목을 확인해 주세요"

    fun ready(result: BriefingResult): String = "브리핑 준비됨 · ${result.sourceSummary}"

    fun playing(result: BriefingResult): String = "브리핑 재생 중 · ${result.sourceSummary}"

    /** 화면에 보여 줄 브리핑 문장 미리보기(한 줄로 정리, 길면 말줄임). */
    fun preview(result: BriefingResult): String = TtsFeedback.preview(result.speech)
}
