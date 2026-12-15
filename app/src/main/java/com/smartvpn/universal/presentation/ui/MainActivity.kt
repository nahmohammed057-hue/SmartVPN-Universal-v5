package com.smartvpn.universal.presentation.ui

import android.Manifest
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartvpn.universal.SmartVpnApplication
import com.smartvpn.universal.presentation.navigation.AppNavigation
import com.smartvpn.universal.presentation.ui.theme.DarkSpaceBlack
import com.smartvpn.universal.presentation.ui.theme.SmartVpnTheme
import com.smartvpn.universal.presentation.viewmodel.MainViewModel

class MainActivity : ComponentActivity() {

    private val viewModel by lazy {
        MainViewModel(SmartVpnApplication.instance.decisionManager)
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.refreshTelemetry()
    }

    private val vpnConsentLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            viewModel.onVpnConsentGranted()
        } else {
            viewModel.onVpnConsentDenied()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        requestInitialPermissions()

        setContent {
            val state by viewModel.uiState.collectAsStateWithLifecycle()

            LaunchedEffect(state.requiresVpnConsent) {
                if (state.requiresVpnConsent) {
                    val prepareIntent = VpnService.prepare(this@MainActivity)
                    if (prepareIntent != null) {
                        vpnConsentLauncher.launch(prepareIntent)
                    } else {
                        viewModel.onVpnConsentGranted()
                    }
                }
            }

            SmartVpnTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = DarkSpaceBlack
                ) {
                    AppNavigation(viewModel = viewModel)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshTelemetry()
    }

    private fun requestInitialPermissions() {
        val permissions = mutableListOf(
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.ACCESS_FINE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        permissionLauncher.launch(permissions.toTypedArray())
    }
}
