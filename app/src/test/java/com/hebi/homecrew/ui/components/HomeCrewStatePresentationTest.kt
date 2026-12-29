package com.hebi.homecrew.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.hebi.homecrew.ui.theme.DarkHomeCrewColors
import com.hebi.homecrew.ui.theme.LightHomeCrewColors
import org.junit.Assert.assertTrue
import com.hebi.homecrew.ui.model.ChoreStatus
import com.hebi.homecrew.ui.model.completionPercent
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeCrewStatePresentationTest {
    @Test
    fun textAndInputEdgesAreReadableOnEverySurface() {
        fun contrast(fg: Color, bg: Color): Float {
            val a = fg.luminance()
            val b = bg.luminance()
            return (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)
        }
        for (palette in listOf(LightHomeCrewColors, DarkHomeCrewColors)) {
            for (bg in listOf(palette.surface, palette.background, palette.subtle)) {
                for (fg in listOf(palette.ink, palette.muted, palette.error)) {
                    assertTrue("Text $fg on $bg", contrast(fg, bg) >= 4.5f)
                }
                assertTrue("Input outline on $bg", contrast(palette.inputBorder, bg) >= 3f)
            }
        }
    }

    @Test
    fun noScheduledChoresDoesNotClaimZeroPercentCompleted() {
        assertEquals("오늘 예정된 집안일 없음", homeProgressLabel(0, 0))
        assertEquals(0, completionPercent(0, 0))
    }

    @Test
    fun progressSummaryDistinguishesEmptyPendingPartialAndComplete() {
        assertEquals("0% 완료", homeProgressLabel(0, 4))
        assertEquals("25% 완료", homeProgressLabel(1, 4))
        assertEquals("모두 완료", homeProgressLabel(4, 4))
        assertEquals("모두 완료", homeProgressLabel(7, 4))
    }

    @Test
    fun taskStatusLabelsRemainExplicitAndReadable() {
        assertEquals("예정", ChoreStatus.PLANNED.label)
        assertEquals("완료", ChoreStatus.COMPLETED.label)
        assertEquals("기한 초과", ChoreStatus.OVERDUE.label)
    }
}
