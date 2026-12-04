package com.meta.wearable.dat.externalsampleapps.cameraaccess.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import com.meta.wearable.dat.externalsampleapps.cameraaccess.R
import androidx.compose.ui.unit.dp

@Composable
fun ControlsRow(
    onStopStream: () -> Unit,
    onCapturePhoto: () -> Unit,
    isCameraEnabled: Boolean,
    onToggleCamera: () -> Unit,
    onToggleAI: () -> Unit,
    isAIActive: Boolean,
    onToggleLive: () -> Unit,
    isLiveActive: Boolean,
    modifier: Modifier = Modifier,
    showVideoControls: Boolean = true,
) {
    Row(
        modifier = modifier.navigationBarsPadding().fillMaxWidth().height(56.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SwitchButton(
            label = "Stop",
            onClick = onStopStream,
            isDestructive = true,
            modifier = Modifier.weight(1f),
        )

        if (showVideoControls) {
            CaptureButton(
                onClick = onCapturePhoto,
                enabled = isCameraEnabled,
                modifier = Modifier.size(48.dp),
            )

            Button(
                onClick = onToggleCamera,
                modifier = Modifier.size(48.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isCameraEnabled) AppColor.BrandPurple else AppColor.Red,
                ),
                shape = CircleShape,
                contentPadding = PaddingValues(0.dp),
            ) {
                Icon(
                    imageVector = if (isCameraEnabled) Icons.Default.VideocamOff else Icons.Default.Videocam,
                    contentDescription = stringResource(
                        if (isCameraEnabled) R.string.turn_camera_off else R.string.turn_camera_on,
                    ),
                )
            }
        }

        // AI toggle button
        Button(
            onClick = onToggleAI,
            modifier = Modifier.size(48.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (isAIActive) AppColor.BrandPink else AppColor.BrandPurple,
            ),
            shape = CircleShape,
            contentPadding = PaddingValues(0.dp),
        ) {
            Icon(
                imageVector = Icons.Default.AutoAwesome,
                contentDescription = if (isAIActive) "Stop AI" else "Start AI",
                tint = Color.White,
            )
        }

        if (showVideoControls) {
            // Live toggle button
            Button(
                onClick = onToggleLive,
                modifier = Modifier.size(48.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isLiveActive) AppColor.Red else AppColor.BrandPurple,
                ),
                shape = CircleShape,
                contentPadding = PaddingValues(0.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Videocam,
                    contentDescription = if (isLiveActive) "Stop Live" else "Start Live",
                    tint = Color.White,
                )
            }
        }


    }
}
