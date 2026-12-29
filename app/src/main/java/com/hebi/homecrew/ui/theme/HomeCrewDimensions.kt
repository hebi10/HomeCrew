package com.hebi.homecrew.ui.theme

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

object HomeCrewDimensions {
    val space4 = 4.dp
    val space8 = 8.dp
    val space12 = 12.dp
    val space16 = 16.dp
    val screenPadding = 20.dp
    val space24 = 24.dp
    val space32 = 32.dp
    val buttonHeight = 52.dp
    val touchTarget = 48.dp
    val taskRowMinHeight = 64.dp
    val formWidth = 680.dp
}

// Keep the background edge-to-edge while centering fields and actions together.
internal fun Modifier.homeCrewFormWidth(): Modifier =
    wrapContentWidth().widthIn(max = HomeCrewDimensions.formWidth).fillMaxWidth()
