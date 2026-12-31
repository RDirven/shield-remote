package nl.shieldremote.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        setContent {
            AppTheme { App() }
        }
    }
}

@Composable
private fun App(model: MainViewModel = viewModel()) {
    val context = LocalContext.current
    fun hasNetworkPermission() = Build.VERSION.SDK_INT < 37 ||
        context.checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED

    var allowed by remember { mutableStateOf(hasNetworkPermission()) }
    var denied by remember { mutableStateOf(false) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        allowed = it
        denied = !it
    }
    LifecycleStartEffect(allowed) {
        // Ook opnieuw kijken: de permissie kan in de instellingen zijn gewijzigd.
        allowed = hasNetworkPermission()
        if (allowed) model.onVisible()
        onStopOrDispose { model.onHidden() }
    }

    val ui by model.ui.collectAsStateWithLifecycle()
    when {
        !allowed -> PermissionScreen(
            denied = denied,
            onRequest = { request.launch(Manifest.permission.ACCESS_LOCAL_NETWORK) },
            onSettings = {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
                )
            },
        )
        ui.loading -> LoadingScreen()
        ui.pairing != null -> PairingScreen(ui, model)
        else -> HomeScreen(ui, model)
    }
}
