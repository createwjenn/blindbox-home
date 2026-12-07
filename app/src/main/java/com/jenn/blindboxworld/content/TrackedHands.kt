package com.jenn.blindboxworld.content

import android.app.Activity
import android.content.ContextWrapper
import android.content.pm.PackageManager
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.pico.spatial.tracking.DataProvider
import com.pico.spatial.tracking.hand.HandTrackingProvider
import kotlinx.coroutines.delay

internal fun DataProvider<*>.ensureTrackingStarted() {
    if (state != DataProvider.State.STARTED && state != DataProvider.State.PENDING) runCatching { start() }
}

internal val LocalHands = staticCompositionLocalOf<HandTrackingProvider?> { null }
internal const val EYE_PERMISSION = "com.picovr.permission.EYE_TRACKING"
private const val HAND_PERMISSION = "com.picovr.permission.HAND_TRACKING"
private val trackingConsentRequested = java.util.WeakHashMap<Activity, Boolean>()

@Composable
internal fun HandSession(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val provider = remember { HandTrackingProvider() }
    LaunchedEffect(provider) {
        val activity = generateSequence(context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<Activity>().firstOrNull() ?: return@LaunchedEffect
        // Android can show only one runtime permission request at a time.
        if (trackingConsentRequested.put(activity, true) == null) {
            val missing = listOf(HAND_PERMISSION, EYE_PERMISSION).filter { permission ->
                activity.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED &&
                    runCatching { activity.packageManager.getPermissionInfo(permission, 0) }.isSuccess
            }
            if (missing.isNotEmpty()) activity.requestPermissions(missing.toTypedArray(), 411)
        }
        while (provider.supportState == DataProvider.SupportState.DEVICE_NOT_SUPPORTED) delay(1000)
        while (activity.checkSelfPermission(HAND_PERMISSION) != PackageManager.PERMISSION_GRANTED &&
            provider.supportState != DataProvider.SupportState.SUPPORTED) delay(1000)
        try {
            while (true) {
                provider.ensureTrackingStarted()
                delay(750)
            }
        } finally { provider.stop() }
    }
    CompositionLocalProvider(LocalHands provides provider, content = content)
}
