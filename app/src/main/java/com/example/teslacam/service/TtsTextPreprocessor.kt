package com.example.teslacam.service

/**
 * v1.2.2: TTS에 넘기기 직전 브리핑 문장을 자연스럽게 다듬는 순수 Kotlin 전처리기
 * (JVM 단위 테스트 대상). 화면에 보여 주는 원본 텍스트는 건드리지 않는다.
 *
 * - 단위: `km/h` → `킬로미터 매 시`, `km` → `킬로미터`, `%` → `퍼센트`, `°C`/`℃` → `도`, `psi` → `피에스아이`
 * - 문장부호 뒤에 공백이 없으면 한 칸 넣어 쉼 호흡이 살아나게 한다.
 *   (숫자 사이의 소수점·천 단위 쉼표는 건드리지 않는다.)
 * - 가운데점(`·`)은 쉼표로 바꿔 짧은 쉼을 준다.
 */
object TtsTextPreprocessor {

    private val KMH_REGEX = Regex("(\\d+(?:\\.\\d+)?)\\s*km\\s*/\\s*(?:h|hr|hour)(?![A-Za-z])", RegexOption.IGNORE_CASE)
    private val KM_REGEX = Regex("(\\d+(?:\\.\\d+)?)\\s*km(?![A-Za-z])", RegexOption.IGNORE_CASE)
    private val PERCENT_REGEX = Regex("(\\d+(?:\\.\\d+)?)\\s*%")
    private val CELSIUS_REGEX = Regex("(-?\\d+(?:\\.\\d+)?)\\s*(?:°\\s*C|℃)", RegexOption.IGNORE_CASE)
    private val PSI_REGEX = Regex("(\\d+(?:\\.\\d+)?)\\s*psi(?![A-Za-z])", RegexOption.IGNORE_CASE)
    private val SENTENCE_GAP_REGEX = Regex("([.!?])(?=[^\\s\\d])")
    private val COMMA_GAP_REGEX = Regex("([,:;])(?=(?!\\d{3}(?:\\D|$))[^\\s])")
    private val MIDDLE_DOT_REGEX = Regex("\\s*·\\s*")
    private val NEWLINE_REGEX = Regex("\\s*\\n+\\s*")
    private val SPACE_BEFORE_PUNCT_REGEX = Regex("\\s+([,.!?])")
    private val MULTI_SPACE_REGEX = Regex("[ \\t]+")

    fun prepare(text: String): String {
        if (text.isBlank()) return ""
        var out = text.trim()
        out = KMH_REGEX.replace(out) { "${it.groupValues[1]}킬로미터 매 시" }
        out = KM_REGEX.replace(out) { "${it.groupValues[1]}킬로미터" }
        out = PERCENT_REGEX.replace(out) { "${it.groupValues[1]}퍼센트" }
        out = CELSIUS_REGEX.replace(out) { "${it.groupValues[1]}도" }
        out = PSI_REGEX.replace(out) { "${it.groupValues[1]} 피에스아이" }
        out = MIDDLE_DOT_REGEX.replace(out, ", ")
        out = NEWLINE_REGEX.replace(out, " ")
        out = SENTENCE_GAP_REGEX.replace(out) { it.groupValues[1] + " " }
        out = COMMA_GAP_REGEX.replace(out) { it.groupValues[1] + " " }
        out = SPACE_BEFORE_PUNCT_REGEX.replace(out) { it.groupValues[1] }
        out = MULTI_SPACE_REGEX.replace(out, " ")
        return out.trim()
    }
}
