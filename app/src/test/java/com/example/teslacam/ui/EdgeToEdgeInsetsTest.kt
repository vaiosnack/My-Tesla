package com.example.teslacam.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class EdgeToEdgeInsetsTest {

    @Test
    fun `adds status bar and navigation bar insets to base padding`() {
        val padded = EdgeToEdgeInsets.resolvePadding(
            baseLeft = 0,
            baseTop = 0,
            baseRight = 0,
            baseBottom = 0,
            insetLeft = 0,
            insetTop = 96,
            insetRight = 0,
            insetBottom = 60,
            imeBottom = 0
        )
        assertEquals(EdgeToEdgeInsets.Padding(0, 96, 0, 60), padded)
    }

    @Test
    fun `preserves existing root padding such as 16dp`() {
        val padded = EdgeToEdgeInsets.resolvePadding(
            baseLeft = 16,
            baseTop = 16,
            baseRight = 16,
            baseBottom = 16,
            insetLeft = 4,
            insetTop = 88,
            insetRight = 4,
            insetBottom = 48,
            imeBottom = 0
        )
        assertEquals(EdgeToEdgeInsets.Padding(20, 104, 20, 64), padded)
    }

    @Test
    fun `uses larger of navigation bar and keyboard height at bottom`() {
        val withIme = EdgeToEdgeInsets.resolvePadding(
            baseLeft = 0,
            baseTop = 0,
            baseRight = 0,
            baseBottom = 16,
            insetLeft = 0,
            insetTop = 80,
            insetRight = 0,
            insetBottom = 48,
            imeBottom = 720
        )
        assertEquals(736, withIme.bottom)

        val withoutIme = EdgeToEdgeInsets.resolvePadding(
            baseLeft = 0,
            baseTop = 0,
            baseRight = 0,
            baseBottom = 16,
            insetLeft = 0,
            insetTop = 80,
            insetRight = 0,
            insetBottom = 48,
            imeBottom = 0
        )
        assertEquals(64, withoutIme.bottom)
    }

    @Test
    fun `cutout side insets are included`() {
        val padded = EdgeToEdgeInsets.resolvePadding(
            baseLeft = 16,
            baseTop = 16,
            baseRight = 16,
            baseBottom = 16,
            insetLeft = 32,
            insetTop = 100,
            insetRight = 32,
            insetBottom = 0,
            imeBottom = 0
        )
        assertEquals(EdgeToEdgeInsets.Padding(48, 116, 48, 16), padded)
    }
}
