package dev.nfctoolkit.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dev.nfctoolkit.AndroidKeyValueStore
import dev.nfctoolkit.AndroidNfcController
import dev.nfctoolkit.ui.App
import dev.nfctoolkit.ui.PlatformServices

class MainActivity : ComponentActivity() {
    private lateinit var nfc: AndroidNfcController

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        nfc = AndroidNfcController(this)
        val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull().orEmpty()
        val services = PlatformServices(nfc, AndroidKeyValueStore(applicationContext), version)
        setContent { App(services) }
    }

    override fun onResume() {
        super.onResume()
        nfc.onResume()
    }

    override fun onPause() {
        nfc.onPause()
        super.onPause()
    }
}
