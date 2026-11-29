package com.yoyo.reminder.core.ui.component

import androidx.compose.ui.unit.Dp
import com.yoyo.reminder.core.ui.theme.CapsuleToken

/** The three capsule sizes (W9-01c; docs/DESIGN-TOKENS.md §9): label 28, button 36, navigation indicator 44 dp. */
enum class CapsuleSize { SMALL, MEDIUM, LARGE }

fun CapsuleToken.height(size: CapsuleSize): Dp =
    when (size) {
        CapsuleSize.SMALL -> small
        CapsuleSize.MEDIUM -> medium
        CapsuleSize.LARGE -> large
    }
