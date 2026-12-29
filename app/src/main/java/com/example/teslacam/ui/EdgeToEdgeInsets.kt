package com.example.teslacam.ui

import android.app.Activity
import android.content.res.Configuration
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import kotlin.math.max

/**
 * v1.1.1: Android 15(targetSdk 35)부터 edge-to-edge가 강제돼 화면 내용이 상태 표시줄·내비게이션 바 아래로
 * 그려진다. 모든 화면 루트의 원래 padding을 보존한 채 시스템 바·디스플레이 컷아웃·IME 여백을 더해
 * 제목·새로고침 버튼이 상태 표시줄에 잘리지 않고, 하단 내용이 내비게이션 바 위에 오게 한다.
 *
 * 여백을 계산하는 [resolvePadding]은 Android 의존이 없어 JVM 단위 테스트로 검증한다.
 */
object EdgeToEdgeInsets {

    data class Padding(val left: Int, val top: Int, val right: Int, val bottom: Int)

    /** 원래 padding + 시스템 바/컷아웃 여백. 하단은 내비게이션 바와 IME 중 큰 쪽을 쓴다. */
    fun resolvePadding(
        baseLeft: Int,
        baseTop: Int,
        baseRight: Int,
        baseBottom: Int,
        insetLeft: Int,
        insetTop: Int,
        insetRight: Int,
        insetBottom: Int,
        imeBottom: Int
    ): Padding = Padding(
        left = baseLeft + insetLeft,
        top = baseTop + insetTop,
        right = baseRight + insetRight,
        bottom = baseBottom + max(insetBottom, imeBottom)
    )

    /**
     * [root]에 edge-to-edge 여백을 적용한다. [darkBackground]가 true면 상태 표시줄·내비게이션 바 아이콘을
     * 밝은 색으로 그린다(어두운 배경). 밝은 배경이면 어두운 아이콘.
     */
    fun apply(activity: Activity, root: View, darkBackground: Boolean = activity.isNightMode()) {
        WindowCompat.setDecorFitsSystemWindows(activity.window, false)
        val baseLeft = root.paddingLeft
        val baseTop = root.paddingTop
        val baseRight = root.paddingRight
        val baseBottom = root.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, windowInsets ->
            val bars = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val ime = windowInsets.getInsets(WindowInsetsCompat.Type.ime())
            val padded = resolvePadding(
                baseLeft = baseLeft,
                baseTop = baseTop,
                baseRight = baseRight,
                baseBottom = baseBottom,
                insetLeft = bars.left,
                insetTop = bars.top,
                insetRight = bars.right,
                insetBottom = bars.bottom,
                imeBottom = ime.bottom
            )
            view.setPadding(padded.left, padded.top, padded.right, padded.bottom)
            WindowInsetsCompat.CONSUMED
        }
        WindowCompat.getInsetsController(activity.window, root).apply {
            isAppearanceLightStatusBars = !darkBackground
            isAppearanceLightNavigationBars = !darkBackground
        }
        ViewCompat.requestApplyInsets(root)
    }

    fun Activity.isNightMode(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
}
