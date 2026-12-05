/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 * All rights reserved.
 *
 * This source code is licensed under the license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.meta.wearable.dat.externalsampleapps.cameraaccess.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

object AppColor {
  val Green = Color(0xFF61BC63)
  val Red = Color(0xFFFF3B30)
  val Yellow = Color(0xFFFFCC00)
  val BrandPurple = Color(0xFF732BC3)
  val BrandPink = Color(0xFFAD167F)
  val DarkCanvas = Color(0xFF211233)
  val Overlay = Color(0xEE251235)

  val LightBackdrop = Brush.verticalGradient(listOf(Color(0xFFFAF4FF), Color(0xFFFFF7FC)))
  val DarkBackdrop = Brush.verticalGradient(listOf(DarkCanvas, Color(0xFF130D20)))
  val DestructiveBackground = Color(0xFFFFD8DB)
  val DestructiveForeground = Color(0xFFAA071E)
}

private val OverlapLight = lightColorScheme(
    primary = AppColor.BrandPurple,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFEEDBFF),
    onPrimaryContainer = Color(0xFF310D57),
    secondary = AppColor.BrandPink,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFD9EF),
    onSecondaryContainer = Color(0xFF41002D),
    tertiary = Color(0xFF6245A3),
    background = Color(0xFFFAF4FF),
    onBackground = Color(0xFF24152F),
    surface = Color(0xFFFFF9FF),
    onSurface = Color(0xFF24152F),
    surfaceVariant = Color(0xFFF0E2F6),
    onSurfaceVariant = Color(0xFF584760),
    outline = Color(0xFF807087),
)

private val OverlapDark = darkColorScheme(
    primary = Color(0xFFDBB7FF),
    onPrimary = Color(0xFF41206B),
    primaryContainer = Color(0xFF58268A),
    onPrimaryContainer = Color(0xFFF1DDFF),
    secondary = Color(0xFFFFADE4),
    onSecondary = Color(0xFF580040),
    secondaryContainer = Color(0xFF780F58),
    onSecondaryContainer = Color(0xFFFFD9EF),
    tertiary = Color(0xFFCDBDFF),
    background = AppColor.DarkCanvas,
    onBackground = Color(0xFFF6EAFE),
    surface = Color(0xFF281936),
    onSurface = Color(0xFFF6EAFE),
    surfaceVariant = Color(0xFF42314D),
    onSurfaceVariant = Color(0xFFDFCCE7),
    outline = Color(0xFFAA96B3),
)

@Composable
fun OverlapTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
  MaterialTheme(colorScheme = if (darkTheme) OverlapDark else OverlapLight, content = content)
}
