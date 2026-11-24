package dev.nfctoolkit

import androidx.compose.ui.window.ComposeUIViewController
import dev.nfctoolkit.ui.App
import dev.nfctoolkit.ui.PlatformServices
import platform.UIKit.UIViewController

/** Entry point used by the Swift app (`MainViewControllerKt.MainViewController()`). */
fun MainViewController(): UIViewController {
    val services = PlatformServices(IosNfcController(), IosKeyValueStore())
    return ComposeUIViewController { App(services) }
}
