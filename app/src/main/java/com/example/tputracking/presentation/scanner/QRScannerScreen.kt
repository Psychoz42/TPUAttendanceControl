package com.example.tputracking.presentation.scanner

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FlashOff
import androidx.compose.material.icons.outlined.FlashOn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.example.tputracking.R
import com.example.tputracking.presentation.scanner.components.CameraPreview
import com.example.tputracking.presentation.scanner.components.ScanResultDialog
import com.example.tputracking.presentation.scanner.components.ScannerOverlay
import com.example.tputracking.ui.theme.GreenBright

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QRScannerScreen(
    viewModel: QRScannerViewModel,
    onClose: () -> Unit = {}
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsState()

    var showResultDialog by remember { mutableStateOf(false) }
    var hasFlash by remember { mutableStateOf(false) }
    var isTorchEnabled by remember { mutableStateOf(false) }

    val snackbarHostState = remember { SnackbarHostState() }

    var hasPermission by remember { mutableStateOf(context.hasCameraPermission()) }
    var permanentlyDenied by remember { mutableStateOf(false) }
    var cameraError by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasPermission = granted
        permanentlyDenied = !granted &&
            context.findActivity()?.let {
                !ActivityCompat.shouldShowRequestPermissionRationale(it, Manifest.permission.CAMERA)
            } == true
    }

    LaunchedEffect(Unit) {
        if (!hasPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        hasPermission = context.hasCameraPermission()
    }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        isTorchEnabled = false
        viewModel.cancelActiveScan()
    }

    LaunchedEffect(uiState.hint) {
        uiState.hint?.let { snackbarHostState.showSnackbar(it.message) }
    }

    LaunchedEffect(uiState.errorMessage) {
        if (uiState.errorMessage != null) {
            showResultDialog = true
        }
    }

    LaunchedEffect(uiState.scanResult) {
        if (uiState.scanResult != null) {
            showResultDialog = true
        }
    }

    BackHandler {
        viewModel.cancelActiveScan()
        onClose()
    }

    if (showResultDialog) {
        val result = uiState.scanResult
        val isSuccess = result != null
        val dialogTitle = when {
            isSuccess -> stringResource(R.string.scanner_success_title)
            uiState.isUnconfirmed -> stringResource(R.string.scanner_unconfirmed_title)
            else -> stringResource(R.string.scanner_error_title)
        }
        val dialogMessage = when {
            result != null && result.savedLocally ->
                stringResource(R.string.scanner_success_message, result.subject, result.time)
            result != null && !result.savedLocally ->
                stringResource(R.string.scanner_success_journal_warning, result.subject, result.time)
            else ->
                uiState.errorMessage ?: stringResource(R.string.scanner_error_unknown)
        }

        ScanResultDialog(
            isSuccess = isSuccess,
            title = dialogTitle,
            message = dialogMessage,
            onDismiss = {
                showResultDialog = false
                if (isSuccess || uiState.isAccessForbidden) {
                    onClose()
                } else {
                    viewModel.resetScanner()
                }
            }
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        if (hasPermission && !cameraError) {
            CameraPreview(
                modifier = Modifier.fillMaxSize(),
                isTorchEnabled = isTorchEnabled,
                onFlashAvailabilityChanged = { hasFlash = it },
                onQrDetected = { code ->
                    if (uiState.isScanning && uiState.rateLimitSecondsRemaining == 0) {
                        viewModel.onQrCodeScanned(code)
                    }
                },
                onCameraError = { cameraError = true }
            )

            ScannerOverlay(
                isScanning = uiState.isScanning && !uiState.isLoading && uiState.rateLimitSecondsRemaining == 0
            )
        } else if (cameraError) {
            CameraMessage(
                text = stringResource(R.string.scanner_camera_error),
                buttonText = stringResource(R.string.scanner_camera_error_retry),
                onButtonClick = onClose
            )
        } else if (permanentlyDenied) {
            CameraMessage(
                text = stringResource(R.string.scanner_permission_permanently_denied),
                buttonText = stringResource(R.string.scanner_open_settings),
                onButtonClick = {
                    context.startActivity(
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null)
                        )
                    )
                }
            )
        } else {
            CameraMessage(
                text = stringResource(R.string.scanner_permission_rationale),
                buttonText = stringResource(R.string.scanner_grant_permission),
                onButtonClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            CenterAlignedTopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.scanner_title),
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                navigationIcon = {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color.Black.copy(alpha = 0.42f)
                    ) {
                        IconButton(onClick = {
                            viewModel.cancelActiveScan()
                            onClose()
                        }) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = stringResource(R.string.scanner_close_cd),
                                tint = Color.White
                            )
                        }
                    }
                },
                actions = {
                    if (hasPermission && !cameraError && hasFlash) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (isTorchEnabled) {
                                GreenBright.copy(alpha = 0.9f)
                            } else {
                                Color.Black.copy(alpha = 0.42f)
                            }
                        ) {
                            IconButton(onClick = { isTorchEnabled = !isTorchEnabled }) {
                                Icon(
                                    imageVector = if (isTorchEnabled) {
                                        Icons.Outlined.FlashOn
                                    } else {
                                        Icons.Outlined.FlashOff
                                    },
                                    contentDescription = stringResource(
                                        if (isTorchEnabled) {
                                            R.string.scanner_torch_off_cd
                                        } else {
                                            R.string.scanner_torch_on_cd
                                        }
                                    ),
                                    tint = if (isTorchEnabled) Color.Black else Color.White
                                )
                            }
                        }
                    }
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                    containerColor = Color.Transparent
                )
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (uiState.rateLimitSecondsRemaining > 0) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.error.copy(alpha = 0.9f)
                    ) {
                        Text(
                            text = stringResource(
                                R.string.scanner_rate_limit_banner,
                                uiState.rateLimitSecondsRemaining
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                } else if (hasPermission && !cameraError) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = Color.Black.copy(alpha = 0.55f)
                    ) {
                        Text(
                            text = stringResource(R.string.scanner_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                }

                Button(
                    onClick = {
                        viewModel.cancelActiveScan()
                        onClose()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = Color.Black
                    )
                ) {
                    Text(
                        text = stringResource(R.string.scanner_cancel),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        if (uiState.isLoading) {
            CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center),
                color = GreenBright
            )
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 112.dp)
        )
    }
}

@Composable
private fun BoxScope.CameraMessage(
    text: String,
    buttonText: String? = null,
    onButtonClick: () -> Unit = {}
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = Color(0xFF1A221D),
        modifier = Modifier
            .align(Alignment.Center)
            .padding(horizontal = 28.dp)
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = text,
                color = Color.White,
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center
            )

            if (buttonText != null) {
                Spacer(modifier = Modifier.height(18.dp))

                Button(
                    onClick = onButtonClick,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = GreenBright,
                        contentColor = Color.Black
                    )
                ) {
                    Text(text = buttonText, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

private fun Context.hasCameraPermission(): Boolean =
    ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
