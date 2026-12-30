package com.tobiasschuerg.shelfbox.tv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.tobiasschuerg.shelfbox.AccountActions
import com.tobiasschuerg.shelfbox.LocalNetwork
import com.tobiasschuerg.shelfbox.api.catching
import com.tobiasschuerg.shelfbox.common.R as CommonR
import com.tobiasschuerg.shelfbox.data.dataGraph
import com.tobiasschuerg.shelfbox.receiveTvLogin
import java.io.IOException

/** Shows a QR code for the phone app, which logs in and sends the result here. The login closes this screen. */
@Composable
fun PhoneLoginScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val graph = context.dataGraph
    var code by remember { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember { mutableStateOf(false) }

    BackHandler(onBack = onClose)
    LaunchedEffect(Unit) {
        val addresses = LocalNetwork.ownAddresses()
        if (addresses.isEmpty()) {
            failed = true
            return@LaunchedEffect
        }
        try {
            receiveTvLogin(addresses, deviceName(context), onCode = { code = qrCode(it.encode()) }) { login ->
                catching { AccountActions(graph).acceptLogin(login) }.isSuccess
            }
        } catch (_: IOException) {
            code = null
            failed = true
        }
    }

    val back = remember { FocusRequester() }
    LaunchedEffect(back) { back.requestFocus() }

    Row(
        Modifier.fillMaxSize().padding(horizontal = SAFE_HORIZONTAL),
        horizontalArrangement = Arrangement.spacedBy(48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.login_with_phone), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
            if (failed) {
                Text(stringResource(R.string.login_phone_no_network), color = MaterialTheme.colorScheme.error)
            } else {
                listOf(R.string.login_phone_step_app, R.string.login_phone_step_settings, R.string.login_phone_step_scan).forEachIndexed { index, step ->
                    Text("${index + 1}. ${stringResource(step)}", style = MaterialTheme.typography.bodyLarge)
                }
                Text(
                    stringResource(R.string.login_phone_same_network),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedButton(onClick = onClose, modifier = Modifier.focusRequester(back)) { Text(stringResource(CommonR.string.back)) }
        }
        Box(Modifier.size(320.dp)) {
            code?.let {
                Image(it, stringResource(R.string.login_phone_code), Modifier.fillMaxSize(), filterQuality = FilterQuality.None)
            }
        }
    }
}

/** One pixel per module, dark on light with the margin that scanners need. */
private fun qrCode(text: String): ImageBitmap {
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0)
    val pixels = IntArray(matrix.width * matrix.height) { index ->
        if (matrix[index % matrix.width, index / matrix.width]) AndroidColor.BLACK else AndroidColor.WHITE
    }
    return createBitmap(matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
        .apply { setPixels(pixels, 0, matrix.width, 0, 0, matrix.width, matrix.height) }
        .asImageBitmap()
}

private fun deviceName(context: Context): String =
    Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)?.ifBlank { null } ?: Build.MODEL
