package dev.nfctoolkit.ui

import androidx.compose.runtime.Composable

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) {
    // iOS has no system back button; detail screens provide a back arrow in their top bar.
}
