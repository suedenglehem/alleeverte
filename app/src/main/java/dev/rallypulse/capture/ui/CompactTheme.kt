package dev.rallypulse.capture.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Shared compact styling for the P30 (1080px portrait): default Material3 type
 * scale and button padding overflow the width and waste vertical space, so
 * screens opt into a smaller scale. (2026-12-08 user: "make things on
 * Parametres smaller, they don't fit my phone's screen width, it's ugly")
 */

/** Tighter button padding for the small-screen layout. */
@Composable
fun smallButtonPadding(): PaddingValues =
    PaddingValues(horizontal = 10.dp, vertical = 4.dp)

/** Whole-screen smaller type scale (P30 portrait barely fits the options). */
@Composable
fun compactTypography(): Typography {
    val base = MaterialTheme.typography
    return base.copy(
        titleLarge = base.titleLarge.copy(fontSize = 17.sp),
        titleMedium = base.titleMedium.copy(fontSize = 15.sp),
        titleSmall = base.titleSmall.copy(fontSize = 13.sp),
        bodyLarge = base.bodyLarge.copy(fontSize = 14.sp),
        bodyMedium = base.bodyMedium.copy(fontSize = 12.sp),
        bodySmall = base.bodySmall.copy(fontSize = 11.sp),
        labelLarge = base.labelLarge.copy(fontSize = 12.sp),
    )
}
