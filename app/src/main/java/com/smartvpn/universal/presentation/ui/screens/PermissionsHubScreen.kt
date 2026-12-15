package com.smartvpn.universal.presentation.ui.screens

import android.Manifest
import android.app.Activity
import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.smartvpn.universal.presentation.viewmodel.MainViewModel
import rikka.shizuku.Shizuku

private data class PermissionEntry(
    val title: String,
    val detail: String,
    val isGranted: Boolean,
    val onFix: () -> Unit
)

@Composable
fun PermissionsHubScreen(
    viewModel: MainViewModel,
    onNavigateBack: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var refreshTick by remember { mutableIntStateOf(0) }

    val vpnLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        refreshTick++
        if (it.resultCode == Activity.RESULT_OK) {
            viewModel.refreshTelemetry()
        }
    }

    val runtimePermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refreshTick++
        viewModel.refreshTelemetry()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshTick++
                viewModel.refreshTelemetry()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val permissions = remember(refreshTick) {
        buildPermissionEntries(
            context = context,
            onRequestVpn = {
                val prepareIntent = VpnService.prepare(context)
                if (prepareIntent != null) {
                    vpnLauncher.launch(prepareIntent)
                } else {
                    refreshTick++
                }
            },
            onRequestRuntime = { perms ->
                runtimePermLauncher.launch(perms)
            },
            onRequestShizuku = {
                try {
                    if (!Shizuku.isPreV11() && Shizuku.pingBinder()) {
                        Shizuku.requestPermission(1042)
                    } else {
                        val launchShizuku = context.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                        if (launchShizuku != null) context.startActivity(launchShizuku)
                    }
                } catch (_: Exception) {
                }
                refreshTick++
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0A0E17))
            .systemBarsPadding()
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onNavigateBack,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Column(modifier = Modifier.padding(start = 8.dp)) {
                    Text(
                        text = "Permissions Hub",
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                    val grantedCount = permissions.count { it.isGranted }
                    Text(
                        text = "$grantedCount / ${permissions.size} Granted",
                        color = Color(0xFF00FFAA),
                        fontSize = 11.sp
                    )
                }
            }

            IconButton(
                onClick = {
                    refreshTick++
                    viewModel.refreshTelemetry()
                },
                modifier = Modifier
                    .size(30.dp)
                    .background(Color.White.copy(alpha = 0.06f), RoundedCornerShape(9.dp))
                    .border(1.dp, Color(0xFF26D0CE).copy(alpha = 0.4f), RoundedCornerShape(9.dp))
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = "Refresh Permissions",
                    tint = Color(0xFF26D0CE),
                    modifier = Modifier.size(16.dp)
                )
            }
        }

        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(permissions, key = { it.title }) { entry ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color.White.copy(alpha = 0.06f), RoundedCornerShape(14.dp))
                        .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)), RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = entry.title,
                                color = Color.White.copy(alpha = 0.94f),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = if (entry.isGranted) "Granted" else "Missing",
                                color = if (entry.isGranted) Color(0xFF00FFAA) else Color(0xFFFF3366),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Text(
                            text = entry.detail,
                            color = Color.White.copy(alpha = 0.56f),
                            fontSize = 11.sp
                        )
                    }

                    IconButton(
                        onClick = entry.onFix,
                        modifier = Modifier
                            .size(30.dp)
                            .background(
                                (if (entry.isGranted) Color(0xFF00FFAA) else Color(0xFFFFB703)).copy(alpha = 0.15f),
                                RoundedCornerShape(9.dp)
                            )
                            .border(
                                1.dp,
                                (if (entry.isGranted) Color(0xFF00FFAA) else Color(0xFFFFB703)).copy(alpha = 0.45f),
                                RoundedCornerShape(9.dp)
                            )
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = "Configure ${entry.title}",
                            tint = if (entry.isGranted) Color(0xFF00FFAA) else Color(0xFFFFB703),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

private fun buildPermissionEntries(
    context: Context,
    onRequestVpn: () -> Unit,
    onRequestRuntime: (Array<String>) -> Unit,
    onRequestShizuku: () -> Unit
): List<PermissionEntry> {
    val vpnGranted = runCatching { VpnService.prepare(context) == null }.getOrDefault(false)
    val shizukuGranted = runCatching {
        !Shizuku.isPreV11() && Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)
    val overlayGranted = Settings.canDrawOverlays(context)
    val usageGranted = runCatching {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        }
        mode == AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)
    val notificationsGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED &&
            NotificationManagerCompat.from(context).areNotificationsEnabled()
    } else {
        NotificationManagerCompat.from(context).areNotificationsEnabled()
    }
    val dozeGranted = runCatching {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        pm.isIgnoringBatteryOptimizations(context.packageName)
    }.getOrDefault(false)
    val storageGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Environment.isExternalStorageManager()
    } else {
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    }
    val phoneAndLocationGranted =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    return listOf(
        PermissionEntry(
            title = "1. VPN Consent",
            detail = "Required to establish WireGuard / Xray / OpenVPN / SSH TUN",
            isGranted = vpnGranted,
            onFix = onRequestVpn
        ),
        PermissionEntry(
            title = "2. Shizuku Permission",
            detail = "ADB-level app-folder storage & clipboard bridge",
            isGranted = shizukuGranted,
            onFix = onRequestShizuku
        ),
        PermissionEntry(
            title = "3. Display Over Apps (Overlay)",
            detail = "Floating extraction & connection status indicator",
            isGranted = overlayGranted,
            onFix = {
                openSystemSettings(
                    context,
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                )
            }
        ),
        PermissionEntry(
            title = "4. Usage Access",
            detail = "Detect foreground VPN app switches during extraction",
            isGranted = usageGranted,
            onFix = {
                openSystemSettings(context, Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            }
        ),
        PermissionEntry(
            title = "5. Notifications",
            detail = "Persistent VPN foreground notification & alerts",
            isGranted = notificationsGranted,
            onFix = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    onRequestRuntime(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                } else {
                    openSystemSettings(
                        context,
                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    )
                }
            }
        ),
        PermissionEntry(
            title = "6. Ignore Battery Optimization",
            detail = "Prevent Doze from killing cellular VPN tunnels",
            isGranted = dozeGranted,
            onFix = {
                openSystemSettings(
                    context,
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
                )
            }
        ),
        PermissionEntry(
            title = "7. Storage Access",
            detail = "Read .conf / .ovpn / .xu / .xut / .json from Download",
            isGranted = storageGranted,
            onFix = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    openSystemSettings(
                        context,
                        Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}"))
                    )
                } else {
                    onRequestRuntime(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE))
                }
            }
        ),
        PermissionEntry(
            title = "8. Phone & Location",
            detail = "Real carrier name (IAM/Orange/inwi), dBm & tower CID",
            isGranted = phoneAndLocationGranted,
            onFix = {
                onRequestRuntime(arrayOf(Manifest.permission.READ_PHONE_STATE, Manifest.permission.ACCESS_FINE_LOCATION))
            }
        )
    )
}

private fun openSystemSettings(context: Context, intent: Intent) {
    try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}
