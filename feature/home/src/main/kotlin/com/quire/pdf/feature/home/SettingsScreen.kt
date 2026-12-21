package com.quire.pdf.feature.home

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.quire.pdf.core.common.QuireDispatchers
import com.quire.pdf.core.common.StagingAndPendingStore
import com.quire.pdf.core.database.PreferencesRepository
import com.quire.pdf.core.model.ReadingMode
import com.quire.pdf.core.model.ThemeMode
import com.quire.pdf.core.ui.components.QuireScaffold
import com.quire.pdf.core.ui.theme.QuireMonoTextStyle
import com.quire.pdf.core.ui.util.formatFileSize
import kotlinx.coroutines.launch

/**
 * Stateful route entry point for the Settings & Live Privacy Proof screen,
 * wired into `:app`'s `QuireNavHost`.
 */
@Composable
fun SettingsRouteEntry(
    preferencesRepository: PreferencesRepository,
    stagingStore: StagingAndPendingStore,
    dispatchers: QuireDispatchers,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
    appVersionName: String = "1.0.0",
    viewModel: SettingsViewModel = viewModel(
        factory = SettingsViewModel.factory(
            context = LocalContext.current.applicationContext,
            preferencesRepository = preferencesRepository,
            stagingStore = stagingStore,
            dispatchers = dispatchers,
        ),
    ),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    LifecycleResumeEffect(viewModel) {
        viewModel.refreshDiagnostics()
        onPauseOrDispose { }
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is SettingsEvent.ShowSnackbar -> {
                    snackbarHostState.showSnackbar(event.message)
                }
            }
        }
    }

    SettingsScreen(
        uiState = uiState,
        appVersionName = appVersionName,
        snackbarHostState = snackbarHostState,
        onNavigateBack = onNavigateBack,
        onThemeModeSelected = viewModel::onThemeModeSelected,
        onDynamicColorChanged = viewModel::onDynamicColorChanged,
        onDefaultReadingModeSelected = viewModel::onDefaultReadingModeSelected,
        onKeepScreenOnChanged = viewModel::onKeepScreenOnChanged,
        onHideFromRecentsChanged = viewModel::onHideFromRecentsChanged,
        onAppLockChanged = viewModel::onAppLockChanged,
        onClearDisposableCache = viewModel::onClearDisposableCache,
        onOpenAppInfo = {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null),
            )
            try {
                context.startActivity(intent)
            } catch (_: ActivityNotFoundException) {
                scope.launch {
                    snackbarHostState.showSnackbar("Unable to open Android App Info on this device.")
                }
            }
        },
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    uiState: SettingsUiState,
    appVersionName: String,
    snackbarHostState: SnackbarHostState,
    onNavigateBack: () -> Unit,
    onThemeModeSelected: (ThemeMode) -> Unit,
    onDynamicColorChanged: (Boolean) -> Unit,
    onDefaultReadingModeSelected: (ReadingMode) -> Unit,
    onKeepScreenOnChanged: (Boolean) -> Unit,
    onHideFromRecentsChanged: (Boolean) -> Unit,
    onAppLockChanged: (Boolean) -> Unit,
    onClearDisposableCache: () -> Unit,
    onOpenAppInfo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var showLicensesDialog by rememberSaveable { mutableStateOf(false) }
    val prefs = uiState.preferences

    QuireScaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(text = "Settings") },
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "Navigate back",
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item(key = "privacy_proof_card") {
                LivePrivacyProofCard(
                    privacyProof = uiState.privacyProof,
                    onOpenAppInfo = onOpenAppInfo,
                )
            }

            item(key = "appearance_section") {
                SettingsSectionCard(title = "Appearance") {
                    Text(
                        text = "Theme",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ThemeMode.entries.forEach { mode ->
                            FilterChip(
                                selected = prefs.themeMode == mode,
                                onClick = { onThemeModeSelected(mode) },
                                label = {
                                    Text(
                                        text = when (mode) {
                                            ThemeMode.SYSTEM -> "System"
                                            ThemeMode.LIGHT -> "Light"
                                            ThemeMode.DARK -> "Dark"
                                        },
                                    )
                                },
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                    SettingsSwitchRow(
                        title = "Dynamic Color (Material You)",
                        subtitle = "Match Quire's surfaces and accents to your Android wallpaper palette.",
                        checked = prefs.useDynamicColor,
                        onCheckedChange = onDynamicColorChanged,
                    )
                }
            }

            item(key = "reading_defaults_section") {
                SettingsSectionCard(title = "Reading Defaults") {
                    Text(
                        text = "Default reading mode",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ReadingMode.entries.forEach { mode ->
                            FilterChip(
                                selected = prefs.defaultReadingMode == mode,
                                onClick = { onDefaultReadingModeSelected(mode) },
                                label = {
                                    Text(
                                        text = when (mode) {
                                            ReadingMode.STANDARD -> "Standard"
                                            ReadingMode.DARK_SMART_INVERT -> "Smart Dark"
                                            ReadingMode.SEPIA -> "Sepia"
                                        },
                                    )
                                },
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                    SettingsSwitchRow(
                        title = "Keep screen on while reading",
                        subtitle = "Prevents the display from sleeping while a PDF is open.",
                        checked = prefs.keepScreenOnWhileReading,
                        onCheckedChange = onKeepScreenOnChanged,
                    )
                }
            }

            item(key = "privacy_security_section") {
                SettingsSectionCard(title = "Privacy & Security") {
                    SettingsSwitchRow(
                        title = "Hide from Recents & block screenshots",
                        subtitle = "Applies Android's FLAG_SECURE window protection to hide Quire previews in the Recents switcher and block screenshots or screen recordings.",
                        checked = prefs.hideFromRecentsScreenshot,
                        onCheckedChange = onHideFromRecentsChanged,
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                    val appLockSubtitle = when (uiState.biometricAvailability) {
                        BiometricAvailability.AVAILABLE ->
                            "Require fingerprint, face, or device PIN when opening Quire."
                        BiometricAvailability.NONE_ENROLLED ->
                            "Set up a biometric or screen lock in Android Settings to use App Lock."
                        BiometricAvailability.UNAVAILABLE ->
                            "Biometric and device credential authentication are unavailable on this device."
                    }

                    SettingsSwitchRow(
                        title = "App Lock",
                        subtitle = appLockSubtitle,
                        checked = prefs.appLockEnabled,
                        onCheckedChange = onAppLockChanged,
                    )
                }
            }

            item(key = "storage_hygiene_section") {
                SettingsSectionCard(title = "Storage Hygiene") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = "Disposable cache",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "Temporary PDF scratch, import spools, and cached thumbnails. Clearing never deletes unsaved exports or saved signatures.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = formatFileSize(uiState.disposableCacheBytes),
                            style = QuireMonoTextStyle,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }

                    OutlinedButton(
                        onClick = onClearDisposableCache,
                        enabled = !uiState.isClearingCache,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.CleaningServices,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (uiState.isClearingCache) {
                                "Clearing cache..."
                            } else {
                                "Clear Disposable Cache"
                            },
                        )
                    }
                }
            }

            item(key = "about_section") {
                SettingsSectionCard(title = "About Quire") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Info,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = "Version",
                                style = MaterialTheme.typography.titleSmall,
                            )
                        }
                        Text(
                            text = appVersionName,
                            style = QuireMonoTextStyle,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable(role = Role.Button) { showLicensesDialog = true }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Description,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Open-Source Licenses & Notices",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "Offline third-party component attributions",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            item(key = "bottom_spacer") {
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }

    if (showLicensesDialog) {
        OfflineLicensesDialog(
            appVersionName = appVersionName,
            onDismiss = { showLicensesDialog = false },
        )
    }
}

@Composable
private fun LivePrivacyProofCard(
    privacyProof: PrivacyProofStatus,
    onOpenAppInfo: () -> Unit,
) {
    val verified = privacyProof.isZeroNetworkVerified
    val containerColor = if (verified) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.errorContainer
    }
    val contentColor = if (verified) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onErrorContainer
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = containerColor,
        contentColor = contentColor,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = if (verified) {
                        Icons.Outlined.VerifiedUser
                    } else {
                        Icons.Outlined.WarningAmber
                    },
                    contentDescription = null,
                    modifier = Modifier.size(26.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Live Privacy Proof",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = if (verified) {
                            "0 network permissions requested"
                        } else {
                            "${privacyProof.requestedNetworkPermissions.size} unexpected permission(s) detected"
                        },
                        style = QuireMonoTextStyle,
                    )
                }
            }

            Text(
                text = if (verified) {
                    "Verified live from Android's package manifest (${privacyProof.totalRequestedPermissions} total manifest permissions inspected). Quire cannot open network sockets, upload PDFs, or send telemetry."
                } else {
                    "Unexpected manifest entries found: ${privacyProof.requestedNetworkPermissions.joinToString()}"
                },
                style = MaterialTheme.typography.bodyMedium,
            )

            Text(
                text = "Transparency note: Android's system file picker (SAF) may display third-party cloud storage providers installed on your device. Those external apps operate outside Quire's offline boundary.",
                style = MaterialTheme.typography.bodySmall,
                color = contentColor.copy(alpha = 0.85f),
            )

            OutlinedButton(
                onClick = onOpenAppInfo,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(text = "Verify in Android App Info")
            }
        }
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 1.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            content()
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(
                value = checked,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
        )
    }
}

@Composable
private fun OfflineLicensesDialog(
    appVersionName: String,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = "Open-Source Licenses") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Quire: Offline PDF Editor (v$appVersionName) runs strictly on-device using open-source components licensed under the Apache License, Version 2.0:",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                LicenseNoticeEntry(
                    name = "Apache PDFBox-Android (TomRoush)",
                    license = "Apache License 2.0",
                    detail = "Pure-Java PDF document manipulation (merge, split, organize, encrypt, watermark, metadata cleanup, annotations).",
                )

                LicenseNoticeEntry(
                    name = "AndroidX Jetpack Libraries",
                    license = "Apache License 2.0",
                    detail = "Jetpack Compose, Material 3, Navigation, Room, DataStore, Lifecycle, Activity, Core KTX, Biometric, DocumentFile.",
                )

                LicenseNoticeEntry(
                    name = "Kotlin Standard Library, Coroutines & Serialization",
                    license = "Apache License 2.0",
                    detail = "JetBrains Kotlin runtime, structured concurrency, and type-safe route serialization.",
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(text = "Close")
            }
        },
    )
}

@Composable
private fun LicenseNoticeEntry(
    name: String,
    license: String,
    detail: String,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = name,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = license,
            style = QuireMonoTextStyle,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = detail,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
