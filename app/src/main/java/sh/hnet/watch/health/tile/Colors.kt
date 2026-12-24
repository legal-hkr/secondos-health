package sh.hnet.watch.health.tile

import androidx.wear.protolayout.material3.ColorScheme
import androidx.wear.protolayout.types.argb

/** What the tiles take of the app's monochrome scheme (ui/Theme.kt). */
internal val MONOCHROME = ColorScheme(
    primaryContainer = 0xFF474747.argb,
    onPrimaryContainer = 0xFFE2E2E2.argb,
    surfaceContainer = 0xFF2A2A2A.argb,
    surfaceContainerHigh = 0xFF393939.argb,
    onSurface = 0xFFE8E8E8.argb,
    onSurfaceVariant = 0xFFC1C1C1.argb,
)

/** The same with Trening's olive for what is pressed (`workout_accent`, `workout_accent_on`). */
internal val OLIVE = ColorScheme(
    primary = 0xFFC8CC6A.argb,
    onPrimary = 0xFF2F3200.argb,
    surfaceContainer = MONOCHROME.surfaceContainer,
    surfaceContainerHigh = MONOCHROME.surfaceContainerHigh,
    onSurface = MONOCHROME.onSurface,
    onSurfaceVariant = MONOCHROME.onSurfaceVariant,
)
