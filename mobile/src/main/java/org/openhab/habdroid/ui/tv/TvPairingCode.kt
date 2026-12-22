/*
 * Copyright (c) 2010-2026 Contributors to the openHAB project
 *
 * See the NOTICE file(s) distributed with this work for additional
 * information.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 */

package org.openhab.habdroid.ui.tv

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import org.openhab.habdroid.R
import org.openhab.habdroid.model.ServerPath

/**
 * QR code that can be scanned with the openHAB app on a phone to transfer server URL and credentials to the TV.
 */
@Composable
fun TvPairingCode(
    onReceived: (ServerPath) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: TvPairingViewModel = viewModel()
) {
    val invitation by viewModel.invitation.collectAsStateWithLifecycle()

    val currentOnReceived by rememberUpdatedState(onReceived)

    LaunchedEffect(viewModel) {
        viewModel.received.collect { path -> currentOnReceived(path) }
    }

    Column(
        modifier = modifier.width(QR_CODE_SIZE),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        val content = invitation?.toQrCodeContent()
        if (content != null) {
            val qrCode = remember(content) { createQrCode(content) }
            Image(
                bitmap = qrCode,
                contentDescription = null,
                filterQuality = FilterQuality.None,
                modifier = Modifier
                    .size(QR_CODE_SIZE)
                    .background(Color.White, RoundedCornerShape(8.dp))
                    .padding(12.dp)
            )
            Text(
                text = stringResource(R.string.tv_pairing_hint),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center
            )
        } else {
            Text(
                text = stringResource(R.string.tv_pairing_no_network),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center
            )
        }
    }
}

private val QR_CODE_SIZE = 240.dp

private fun createQrCode(content: String): ImageBitmap {
    val matrix = QRCodeWriter().encode(
        content,
        BarcodeFormat.QR_CODE,
        0,
        0,
        // The quiet zone is added by padding
        mapOf(EncodeHintType.MARGIN to 0)
    )
    val black = Color.Black.toArgb()
    val white = Color.White.toArgb()
    val pixels = IntArray(matrix.width * matrix.height) { index ->
        if (matrix[index % matrix.width, index / matrix.width]) black else white
    }
    return Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888).asImageBitmap()
}
