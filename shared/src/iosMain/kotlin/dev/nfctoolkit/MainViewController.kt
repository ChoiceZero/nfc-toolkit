package dev.nfctoolkit

import androidx.compose.ui.window.ComposeUIViewController
import dev.nfctoolkit.ui.App
import dev.nfctoolkit.ui.PlatformServices
import platform.Foundation.NSBundle
import platform.UIKit.UIViewController

/** Entry point used by the Swift app (`MainViewControllerKt.MainViewController()`). */
fun MainViewController(): UIViewController {
    val version = NSBundle.mainBundle.objectForInfoDictionaryKey("CFBundleShortVersionString") as? String
    val services = PlatformServices(IosNfcController(), IosKeyValueStore(), version.orEmpty())
    return ComposeUIViewController { App(services) }
}
