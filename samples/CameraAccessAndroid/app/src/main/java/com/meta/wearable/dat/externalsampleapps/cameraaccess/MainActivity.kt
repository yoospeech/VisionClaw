/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 * All rights reserved.
 *
 * This source code is licensed under the license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.meta.wearable.dat.externalsampleapps.cameraaccess

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.Manifest.permission.BLUETOOTH
import android.Manifest.permission.BLUETOOTH_CONNECT
import android.Manifest.permission.CALL_PHONE
import android.Manifest.permission.CAMERA
import android.Manifest.permission.INTERNET
import android.Manifest.permission.READ_CONTACTS
import android.Manifest.permission.RECORD_AUDIO
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.os.Bundle
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.activity.viewModels
import com.meta.wearable.dat.core.Wearables
import com.meta.wearable.dat.core.types.Permission
import com.meta.wearable.dat.core.types.PermissionStatus
import com.meta.wearable.dat.externalsampleapps.cameraaccess.settings.SettingsManager
import com.meta.wearable.dat.externalsampleapps.cameraaccess.ui.CameraAccessScaffold
import com.meta.wearable.dat.externalsampleapps.cameraaccess.ui.OverlapTheme
import com.meta.wearable.dat.externalsampleapps.cameraaccess.wearables.WearablesViewModel
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class MainActivity : ComponentActivity() {
  companion object {
    val PERMISSIONS: Array<String> = arrayOf(
        BLUETOOTH, BLUETOOTH_CONNECT, INTERNET, RECORD_AUDIO, CAMERA,
    )
  }

  val viewModel: WearablesViewModel by viewModels()

  private var permissionContinuation: CancellableContinuation<PermissionStatus>? = null
  private val permissionMutex = Mutex()
  private val permissionsResultLauncher =
      registerForActivityResult(Wearables.RequestPermissionContract()) { result ->
        val permissionStatus = result.getOrDefault(PermissionStatus.Denied)
        permissionContinuation?.resume(permissionStatus)
        permissionContinuation = null
      }

  private data class CallFeaturePermission(
      val name: String,
      val explanation: String,
      val result: CompletableDeferred<Boolean> = CompletableDeferred(),
  )

  private var callFeaturePermission: CallFeaturePermission? = null
  private val callFeaturePermissionLauncher = registerForActivityResult(RequestPermission()) { granted ->
    val request = callFeaturePermission ?: return@registerForActivityResult
    callFeaturePermission = null
    request.result.complete(granted)
    if (!granted && !shouldShowRequestPermissionRationale(request.name)) {
      AlertDialog.Builder(this)
        .setMessage("To use voice calling, allow the requested permission in app settings.")
        .setPositiveButton("Settings") { _, _ ->
          startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        }
        .setNegativeButton(android.R.string.cancel, null)
        .show()
    }
  }

  suspend fun requestContactsPermission(): Boolean = requestCallFeaturePermission(
      READ_CONTACTS, "Contacts access lets the app find the person you ask to call.",
  )

  suspend fun requestDirectCallPermission(): Boolean = requestCallFeaturePermission(
      CALL_PHONE, "Phone permission lets the app place a call after you confirm by voice.",
  )

  private suspend fun requestCallFeaturePermission(name: String, explanation: String): Boolean {
    if (checkSelfPermission(name) == PERMISSION_GRANTED) return true
    val existing = callFeaturePermission
    if (existing != null) return existing.name == name && existing.result.await()
    val request = CallFeaturePermission(name, explanation)
    callFeaturePermission = request
    fun decline() {
      callFeaturePermission = null
      request.result.complete(false)
    }
    if (shouldShowRequestPermissionRationale(name)) {
      AlertDialog.Builder(this)
        .setMessage(request.explanation)
        .setPositiveButton(android.R.string.ok) { _, _ -> callFeaturePermissionLauncher.launch(name) }
        .setNegativeButton(android.R.string.cancel) { _, _ -> decline() }
        .setOnCancelListener { decline() }
        .show()
    } else {
      callFeaturePermissionLauncher.launch(name)
    }
    return request.result.await()
  }

  private var locationPermissionRequest: CompletableDeferred<Boolean>? = null
  private val locationPermissionLauncher = registerForActivityResult(RequestMultiplePermissions()) {
    val request = locationPermissionRequest
    locationPermissionRequest = null
    request?.complete(checkSelfPermission(ACCESS_COARSE_LOCATION) == PERMISSION_GRANTED ||
        checkSelfPermission(ACCESS_FINE_LOCATION) == PERMISSION_GRANTED)
  }

  suspend fun requestLocationPermission(): Boolean {
    if (checkSelfPermission(ACCESS_COARSE_LOCATION) == PERMISSION_GRANTED ||
        checkSelfPermission(ACCESS_FINE_LOCATION) == PERMISSION_GRANTED) return true
    val request = locationPermissionRequest ?: CompletableDeferred<Boolean>().also {
      locationPermissionRequest = it
      locationPermissionLauncher.launch(arrayOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION))
    }
    return request.await()
  }

  suspend fun requestWearablesPermission(permission: Permission): PermissionStatus {
    return permissionMutex.withLock {
      suspendCancellableCoroutine { continuation ->
        permissionContinuation = continuation
        continuation.invokeOnCancellation { permissionContinuation = null }
        permissionsResultLauncher.launch(permission)
      }
    }
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()

    // Initialize settings with app context
    SettingsManager.init(this)

    // Keep screen on while streaming
    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

    // First, ensure the app has necessary Android permissions
    checkPermissions {
      // Initialize the DAT SDK once the permissions are granted
      try {
        Wearables.initialize(this).getOrThrow()
        viewModel.startMonitoring()
      } catch (error: RuntimeException) {
        Log.e("MainActivity", "Unable to initialize the glasses SDK", error)
        viewModel.setRecentError("Couldn't start glasses support. Check Bluetooth permissions or use the phone camera.")
        return@checkPermissions
      }
    }

    setContent {
      OverlapTheme {
        CameraAccessScaffold(
            viewModel = viewModel,
            onRequestWearablesPermission = ::requestWearablesPermission,
        )
      }
    }
  }

  fun checkPermissions(onPermissionsGranted: () -> Unit) {
    registerForActivityResult(RequestMultiplePermissions()) { permissionsResult ->
          val granted = permissionsResult.entries.all { it.value }
          if (granted) {
            onPermissionsGranted()
          } else {
            viewModel.setRecentError(
                "Allow All Permissions (Bluetooth, Bluetooth Connect, Internet, Microphone, Camera)"
            )
          }
        }
        .launch(PERMISSIONS)
  }
}
