package com.quire.pdf.feature.home

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.BrandingWatermark
import androidx.compose.material.icons.outlined.AutoAwesomeMotion
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Compress
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.NoteAlt
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.quire.pdf.core.common.QuireDispatchers
import com.quire.pdf.core.common.SafUriHelper
import com.quire.pdf.core.common.StagingAndPendingStore
import com.quire.pdf.core.database.RecentDocumentRepository
import com.quire.pdf.core.model.DocumentAccessState
import com.quire.pdf.core.model.PendingPdfOutput
import com.quire.pdf.core.model.QuireRoute
import com.quire.pdf.core.model.RecentDocument
import com.quire.pdf.core.ui.components.OperationProgressDialog
import com.quire.pdf.core.ui.components.QuireEmptyState
import com.quire.pdf.core.ui.components.QuireFileRow
import com.quire.pdf.core.ui.components.QuireScaffold
import com.quire.pdf.core.ui.theme.QuireMonoTextStyle
import com.quire.pdf.core.ui.util.formatFileSize
import java.io.File

/**
 * Stateful route entry point for the Home screen, wired into `:app`'s `QuireNavHost`.
 */
@Composable
fun HomeRouteEntry(
    recentDocumentRepository: RecentDocumentRepository,
    stagingStore: StagingAndPendingStore,
    safUriHelper: SafUriHelper,
    dispatchers: QuireDispatchers,
    onOpenViewer: (uriString: String, initialPageIndex: Int) -> Unit,
    onNavigateToRoute: (QuireRoute) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: HomeViewModel = viewModel(
        factory = HomeViewModel.factory(
            recentDocumentRepository = recentDocumentRepository,
            stagingStore = stagingStore,
            safUriHelper = safUriHelper,
            dispatchers = dispatchers,
        ),
    ),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val thumbnailsDir = remember(stagingStore) { stagingStore.thumbnailsDir() }

    var pendingExportTargetId by rememberSaveable { mutableStateOf<String?>(null) }
    var replacingUnavailableUri by rememberSaveable { mutableStateOf<String?>(null) }

    val openDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        val replacing = replacingUnavailableUri
        replacingUnavailableUri = null
        if (replacing != null) {
            viewModel.handleReplacementDocument(
                unavailableUriString = replacing,
                replacementUri = uri,
            )
        } else {
            viewModel.handleSelectedDocument(uri = uri)
        }
    }

    val createDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(HomeViewModel.PDF_MIME_TYPE),
    ) { destinationUri: Uri? ->
        val pendingId = pendingExportTargetId
        pendingExportTargetId = null
        if (pendingId != null) {
            viewModel.exportPendingOutput(pendingId = pendingId, destinationUri = destinationUri)
        }
    }

    LifecycleResumeEffect(viewModel) {
        viewModel.refreshPendingOutputs()
        onPauseOrDispose { }
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is HomeEvent.OpenViewer -> {
                    onOpenViewer(event.uriString, event.initialPageIndex)
                }

                is HomeEvent.ShowSnackbar -> {
                    val result = snackbarHostState.showSnackbar(
                        message = event.message,
                        actionLabel = event.actionLabel,
                        withDismissAction = true,
                        duration = if (event.undoRemoveUri != null) {
                            SnackbarDuration.Long
                        } else {
                            SnackbarDuration.Short
                        },
                    )
                    if (result == SnackbarResult.ActionPerformed && event.undoRemoveUri != null) {
                        viewModel.undoLastRemove()
                    }
                }
            }
        }
    }

    HomeScreen(
        uiState = uiState,
        snackbarHostState = snackbarHostState,
        thumbnailsDir = thumbnailsDir,
        dispatchers = dispatchers,
        onOpenPdfClick = {
            replacingUnavailableUri = null
            openDocumentLauncher.launch(arrayOf(HomeViewModel.PDF_MIME_TYPE))
        },
        onOpenSettings = onOpenSettings,
        onNavigateToRoute = onNavigateToRoute,
        onSearchQueryChange = viewModel::onSearchQueryChange,
        onToggleSearchExpanded = viewModel::onToggleSearchExpanded,
        onFilterSelected = viewModel::onFilterSelected,
        onDocumentClick = viewModel::onRecentDocumentClicked,
        onToggleFavorite = viewModel::onToggleFavorite,
        onRemoveFromRecents = viewModel::onRemoveFromRecents,
        onSavePendingOutput = { pending ->
            pendingExportTargetId = pending.id
            createDocumentLauncher.launch(pending.suggestedFileName)
        },
        onDiscardPendingOutput = { pending ->
            viewModel.discardPendingOutput(pending.id)
        },
        onChooseReplacementFile = { unavailableDoc ->
            replacingUnavailableUri = unavailableDoc.uriString
            viewModel.dismissUnavailableDialog()
            openDocumentLauncher.launch(arrayOf(HomeViewModel.PDF_MIME_TYPE))
        },
        onDismissUnavailableDialog = viewModel::dismissUnavailableDialog,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    uiState: HomeUiState,
    snackbarHostState: SnackbarHostState,
    thumbnailsDir: File,
    dispatchers: QuireDispatchers,
    onOpenPdfClick: () -> Unit,
    onOpenSettings: () -> Unit,
    onNavigateToRoute: (QuireRoute) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onToggleSearchExpanded: (Boolean) -> Unit,
    onFilterSelected: (Boolean) -> Unit,
    onDocumentClick: (RecentDocument) -> Unit,
    onToggleFavorite: (RecentDocument) -> Unit,
    onRemoveFromRecents: (RecentDocument) -> Unit,
    onSavePendingOutput: (PendingPdfOutput) -> Unit,
    onDiscardPendingOutput: (PendingPdfOutput) -> Unit,
    onChooseReplacementFile: (RecentDocument) -> Unit,
    onDismissUnavailableDialog: () -> Unit,
    modifier: Modifier = Modifier,
) {
    QuireScaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "Quire",
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.VerifiedUser,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(13.dp),
                            )
                            Text(
                                text = "Offline · On-device",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
                actions = {
                    IconButton(
                        onClick = { onToggleSearchExpanded(!uiState.isSearchExpanded) },
                        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Icon(
                            imageVector = if (uiState.isSearchExpanded) {
                                Icons.Outlined.Close
                            } else {
                                Icons.Outlined.Search
                            },
                            contentDescription = if (uiState.isSearchExpanded) {
                                "Close search"
                            } else {
                                "Search recent PDFs"
                            },
                        )
                    }
                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Settings,
                            contentDescription = "Settings and Privacy Proof",
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onOpenPdfClick,
                icon = {
                    Icon(
                        imageVector = Icons.Outlined.FileOpen,
                        contentDescription = null,
                    )
                },
                text = { Text(text = "Open PDF") },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(bottom = 96.dp),
        ) {
            if (uiState.isSearchExpanded) {
                item(key = "search_bar") {
                    OutlinedTextField(
                        value = uiState.searchQuery,
                        onValueChange = onSearchQueryChange,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        placeholder = { Text(text = "Filter recent PDFs by name") },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.Search,
                                contentDescription = null,
                            )
                        },
                        trailingIcon = {
                            if (uiState.searchQuery.isNotEmpty()) {
                                IconButton(
                                    onClick = { onSearchQueryChange("") },
                                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Close,
                                        contentDescription = "Clear search query",
                                    )
                                }
                            }
                        },
                        singleLine = true,
                        shape = MaterialTheme.shapes.medium,
                    )
                }
            }

            if (uiState.pendingOutputs.isNotEmpty()) {
                item(key = "pending_exports_banner") {
                    PendingExportsRecoverySection(
                        pendingOutputs = uiState.pendingOutputs,
                        exportingPendingId = uiState.exportingPendingId,
                        onSaveCopy = onSavePendingOutput,
                        onDiscard = onDiscardPendingOutput,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }

            item(key = "quick_tools_section") {
                QuickToolsStrip(
                    tools = DefaultHomeQuickTools,
                    onToolClick = { tool -> onNavigateToRoute(tool.route) },
                    modifier = Modifier.padding(top = 8.dp, bottom = 12.dp),
                )
            }

            item(key = "recents_header_and_filters") {
                RecentsFilterHeader(
                    favoritesOnly = uiState.favoritesOnly,
                    resultCount = uiState.recents.size,
                    onFilterSelected = onFilterSelected,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }

            if (!uiState.isLoadingRecents && uiState.recents.isEmpty()) {
                item(key = "recents_empty_state") {
                    HomeEmptyStateSection(
                        searchQuery = uiState.searchQuery,
                        favoritesOnly = uiState.favoritesOnly,
                        onClearSearch = { onSearchQueryChange("") },
                        onShowAll = { onFilterSelected(false) },
                        onOpenPdf = onOpenPdfClick,
                    )
                }
            } else {
                items(
                    items = uiState.recents,
                    key = { it.uriString },
                ) { document ->
                    RecentDocumentRowItem(
                        document = document,
                        thumbnailsDir = thumbnailsDir,
                        dispatchers = dispatchers,
                        onClick = { onDocumentClick(document) },
                        onToggleFavorite = { onToggleFavorite(document) },
                        onOrganizePages = {
                            onNavigateToRoute(QuireRoute.PageOrganizer(document.uriString))
                        },
                        onRemoveFromRecents = { onRemoveFromRecents(document) },
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                    )
                }
            }
        }
    }

    val exportProgress = uiState.exportProgress
    if (exportProgress != null) {
        OperationProgressDialog(
            progress = exportProgress,
            title = "Saving PDF Copy",
        )
    }

    val unavailableDoc = uiState.unavailableDocumentDialog
    if (unavailableDoc != null) {
        UnavailableDocumentDialog(
            document = unavailableDoc,
            onChooseAgain = { onChooseReplacementFile(unavailableDoc) },
            onRemoveFromRecents = { onRemoveFromRecents(unavailableDoc) },
            onDismiss = onDismissUnavailableDialog,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PendingExportsRecoverySection(
    pendingOutputs: List<PendingPdfOutput>,
    exportingPendingId: String?,
    onSaveCopy: (PendingPdfOutput) -> Unit,
    onDiscard: (PendingPdfOutput) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        pendingOutputs.forEach { pending ->
            val isExporting = exportingPendingId == pending.id
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.SaveAlt,
                            contentDescription = null,
                            modifier = Modifier.size(22.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Unsaved PDF ready",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text = "${pending.suggestedFileName} · ${pending.operationLabel}",
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    Text(
                        text = buildString {
                            append(formatFileSize(pending.byteSize))
                            if (pending.pageCount > 0) {
                                append(" · ")
                                append(if (pending.pageCount == 1) "1 page" else "${pending.pageCount} pages")
                            }
                        },
                        style = QuireMonoTextStyle,
                        color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f),
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = { onSaveCopy(pending) },
                            enabled = !isExporting,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(text = "Save a Copy")
                        }
                        OutlinedButton(
                            onClick = { onDiscard(pending) },
                            enabled = !isExporting,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(text = "Discard")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickToolsStrip(
    tools: List<HomeQuickTool>,
    onToolClick: (HomeQuickTool) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "Quick tools",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp),
        )

        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(items = tools, key = { it.id }) { tool ->
                QuickToolCard(
                    label = tool.label,
                    icon = iconForQuickTool(tool.id),
                    onClick = { onToolClick(tool) },
                )
            }
        }
    }
}

@Composable
private fun QuickToolCard(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .widthIn(min = 104.dp, max = 148.dp)
            .heightIn(min = 84.dp)
            .clickable(onClick = onClick),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 1.dp,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.Start,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun iconForQuickTool(toolId: String): ImageVector = when (toolId) {
    "scan" -> Icons.Outlined.DocumentScanner
    "images_to_pdf" -> Icons.Outlined.Image
    "notes_to_pdf" -> Icons.Outlined.NoteAlt
    "merge" -> Icons.Outlined.AutoAwesomeMotion
    "split" -> Icons.Outlined.ContentCut
    "compress" -> Icons.Outlined.Compress
    "security" -> Icons.Outlined.Lock
    "watermark" -> Icons.AutoMirrored.Outlined.BrandingWatermark
    else -> Icons.Outlined.Description
}

@Composable
private fun RecentsFilterHeader(
    favoritesOnly: Boolean,
    resultCount: Int,
    onFilterSelected: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(
                selected = !favoritesOnly,
                onClick = { onFilterSelected(false) },
                label = { Text(text = "All") },
            )
            FilterChip(
                selected = favoritesOnly,
                onClick = { onFilterSelected(true) },
                label = { Text(text = "Favorites") },
            )
        }

        if (resultCount > 0) {
            Text(
                text = if (resultCount == 1) "1 file" else "$resultCount files",
                style = QuireMonoTextStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun RecentDocumentRowItem(
    document: RecentDocument,
    thumbnailsDir: File,
    dispatchers: QuireDispatchers,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOrganizePages: () -> Unit,
    onRemoveFromRecents: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }

    val thumbnailSlot: (@Composable () -> Unit)? = document.thumbnailKey?.let { key ->
        {
            LocalCoverThumbnail(
                thumbnailKey = key,
                thumbnailsDir = thumbnailsDir,
                dispatchers = dispatchers,
                contentDescription = null,
                fallback = {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.PictureAsPdf,
                            contentDescription = null,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                },
            )
        }
    }

    QuireFileRow(
        document = document,
        onClick = onClick,
        onToggleFavorite = onToggleFavorite,
        thumbnailContent = thumbnailSlot,
        overflowMenuContent = {
            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.MoreVert,
                        contentDescription = "More actions for ${document.displayName}",
                    )
                }

                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                ) {
                    DropdownMenuItem(
                        text = { Text(text = "Open") },
                        leadingIcon = {
                            Icon(imageVector = Icons.Outlined.FileOpen, contentDescription = null)
                        },
                        onClick = {
                            menuExpanded = false
                            onClick()
                        },
                    )
                    if (document.accessState != DocumentAccessState.UNAVAILABLE) {
                        DropdownMenuItem(
                            text = { Text(text = "Organize pages") },
                            leadingIcon = {
                                Icon(imageVector = Icons.Outlined.GridView, contentDescription = null)
                            },
                            onClick = {
                                menuExpanded = false
                                onOrganizePages()
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(text = "Remove from Recents") },
                        leadingIcon = {
                            Icon(imageVector = Icons.Outlined.DeleteOutline, contentDescription = null)
                        },
                        onClick = {
                            menuExpanded = false
                            onRemoveFromRecents()
                        },
                    )
                }
            }
        },
    )
}

@Composable
private fun HomeEmptyStateSection(
    searchQuery: String,
    favoritesOnly: Boolean,
    onClearSearch: () -> Unit,
    onShowAll: () -> Unit,
    onOpenPdf: () -> Unit,
) {
    when {
        searchQuery.isNotBlank() -> {
            QuireEmptyState(
                icon = Icons.Outlined.Search,
                title = "No matching PDFs",
                description = "No recent files match \"${searchQuery.trim()}\".",
                primaryActionLabel = "Clear search",
                onPrimaryAction = onClearSearch,
            )
        }

        favoritesOnly -> {
            QuireEmptyState(
                icon = Icons.Outlined.StarOutline,
                title = "No favorites yet",
                description = "Tap the star on any recent PDF to pin it here for quick offline access.",
                primaryActionLabel = "Show all recents",
                onPrimaryAction = onShowAll,
            )
        }

        else -> {
            QuireEmptyState(
                icon = Icons.Outlined.FolderOpen,
                title = "Your offline PDF workspace",
                description = "Open any PDF from your device to read, annotate, sign, or organize—100% on-device with zero network access.",
                primaryActionLabel = "Open PDF",
                onPrimaryAction = onOpenPdf,
            )
        }
    }
}

@Composable
private fun UnavailableDocumentDialog(
    document: RecentDocument,
    onChooseAgain: () -> Unit,
    onRemoveFromRecents: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = "File unavailable") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Quire can no longer access \"${document.displayName}\". It may have been moved, renamed, or Android revoked its file permission.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = "Removing it from Recents never deletes the file on your device.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onChooseAgain,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(text = "Choose File Again")
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    onClick = onRemoveFromRecents,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(text = "Remove from Recents")
                }
                Spacer(modifier = Modifier.width(2.dp))
            }
        },
    )
}
