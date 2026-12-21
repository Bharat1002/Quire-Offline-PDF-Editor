package com.quire.pdf.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import com.quire.pdf.BuildConfig
import com.quire.pdf.QuireAppContainer
import com.quire.pdf.core.model.QuireRoute
import com.quire.pdf.feature.home.HomeRouteEntry
import com.quire.pdf.feature.home.SettingsRouteEntry
import com.quire.pdf.feature.tools.creation.ImagesToPdfRouteEntry
import com.quire.pdf.feature.tools.creation.TextToPdfRouteEntry
import com.quire.pdf.feature.tools.pages.MergePdfsRouteEntry
import com.quire.pdf.feature.tools.pages.PageOrganizerRouteEntry
import com.quire.pdf.feature.tools.pages.SplitPdfRouteEntry
import com.quire.pdf.feature.tools.scanner.DocumentScannerRouteEntry
import com.quire.pdf.feature.tools.utilities.CompressPdfRouteEntry
import com.quire.pdf.feature.tools.utilities.SecurityToolsRouteEntry
import com.quire.pdf.feature.tools.utilities.WatermarkRouteEntry
import com.quire.pdf.feature.viewer.ViewerRouteEntry

@Composable
fun QuireNavHost(
    navController: NavHostController,
    container: QuireAppContainer,
    pendingExternalRoute: QuireRoute?,
    onExternalRouteConsumed: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(pendingExternalRoute) {
        if (pendingExternalRoute != null) {
            navController.navigate(pendingExternalRoute)
            onExternalRouteConsumed()
        }
    }

    NavHost(
        navController = navController,
        startDestination = QuireRoute.Home,
        modifier = modifier,
    ) {
        composable<QuireRoute.Home> {
            HomeRouteEntry(
                recentDocumentRepository = container.database.recentDocumentRepository,
                stagingStore = container.common.stagingAndPendingStore,
                safUriHelper = container.common.safUriHelper,
                dispatchers = container.common.dispatchers,
                onOpenViewer = { uriString, initialPageIndex ->
                    navController.navigate(QuireRoute.Viewer(uriString, initialPageIndex))
                },
                onNavigateToRoute = { route ->
                    navController.navigate(route)
                },
                onOpenSettings = {
                    navController.navigate(QuireRoute.Settings)
                },
            )
        }

        composable<QuireRoute.Settings> {
            SettingsRouteEntry(
                preferencesRepository = container.database.preferencesRepository,
                stagingStore = container.common.stagingAndPendingStore,
                dispatchers = container.common.dispatchers,
                onNavigateBack = { navController.popBackStack() },
                appVersionName = BuildConfig.VERSION_NAME,
            )
        }

        composable<QuireRoute.Viewer> { entry ->
            val route = entry.toRoute<QuireRoute.Viewer>()
            ViewerRouteEntry(
                uriString = route.uriString,
                initialPageIndex = route.initialPageIndex,
                pdfSourceResolver = container.common.pdfSourceResolver,
                pdfReadEngine = container.pdfReadEngine,
                pdfMutationEngine = container.pdfMutationEngine,
                stagingStore = container.common.stagingAndPendingStore,
                recentDocumentRepository = container.database.recentDocumentRepository,
                bookmarkRepository = container.database.bookmarkRepository,
                signatureRepository = container.database.signatureRepository,
                preferencesRepository = container.database.preferencesRepository,
                safUriHelper = container.common.safUriHelper,
                dispatchers = container.common.dispatchers,
                pageBitmapCache = container.pageBitmapCache,
                onNavigateBack = { navController.popBackStack() },
                onNavigateToTool = { toolRoute -> navController.navigate(toolRoute) },
            )
        }

        composable<QuireRoute.ImagesToPdf> { entry ->
            val route = entry.toRoute<QuireRoute.ImagesToPdf>()
            ImagesToPdfRouteEntry(
                mutationEngine = container.pdfMutationEngine,
                stagingStore = container.common.stagingAndPendingStore,
                dispatchers = container.common.dispatchers,
                initialImageUris = route.initialImageUris,
                onNavigateBack = { navController.popBackStack() },
                onOpenDocument = { savedUri ->
                    navController.navigate(QuireRoute.Viewer(savedUri))
                },
            )
        }

        composable<QuireRoute.TextToPdf> {
            TextToPdfRouteEntry(
                mutationEngine = container.pdfMutationEngine,
                stagingStore = container.common.stagingAndPendingStore,
                dispatchers = container.common.dispatchers,
                onNavigateBack = { navController.popBackStack() },
                onOpenDocument = { savedUri ->
                    navController.navigate(QuireRoute.Viewer(savedUri))
                },
            )
        }

        composable<QuireRoute.PageOrganizer> { entry ->
            val route = entry.toRoute<QuireRoute.PageOrganizer>()
            PageOrganizerRouteEntry(
                uriString = route.uriString,
                sourceResolver = container.common.pdfSourceResolver,
                readEngine = container.pdfReadEngine,
                mutationEngine = container.pdfMutationEngine,
                stagingStore = container.common.stagingAndPendingStore,
                safUriHelper = container.common.safUriHelper,
                bookmarkRepository = container.database.bookmarkRepository,
                dispatchers = container.common.dispatchers,
                onNavigateBack = { navController.popBackStack() },
                onOpenPdf = { savedUri ->
                    navController.navigate(QuireRoute.Viewer(savedUri))
                },
            )
        }

        composable<QuireRoute.MergePdfs> {
            MergePdfsRouteEntry(
                sourceResolver = container.common.pdfSourceResolver,
                readEngine = container.pdfReadEngine,
                mutationEngine = container.pdfMutationEngine,
                stagingStore = container.common.stagingAndPendingStore,
                safUriHelper = container.common.safUriHelper,
                dispatchers = container.common.dispatchers,
                onNavigateBack = { navController.popBackStack() },
                onOpenPdf = { savedUri ->
                    navController.navigate(QuireRoute.Viewer(savedUri))
                },
            )
        }

        composable<QuireRoute.SplitPdf> { entry ->
            val route = entry.toRoute<QuireRoute.SplitPdf>()
            SplitPdfRouteEntry(
                initialUriString = route.uriString,
                sourceResolver = container.common.pdfSourceResolver,
                readEngine = container.pdfReadEngine,
                mutationEngine = container.pdfMutationEngine,
                pageRangeParser = container.pageRangeParser,
                stagingStore = container.common.stagingAndPendingStore,
                safUriHelper = container.common.safUriHelper,
                dispatchers = container.common.dispatchers,
                onNavigateBack = { navController.popBackStack() },
            )
        }

        composable<QuireRoute.CompressPdf> { entry ->
            val route = entry.toRoute<QuireRoute.CompressPdf>()
            CompressPdfRouteEntry(
                initialUriString = route.uriString,
                mutationEngine = container.pdfMutationEngine,
                stagingStore = container.common.stagingAndPendingStore,
                safUriHelper = container.common.safUriHelper,
                dispatchers = container.common.dispatchers,
                onNavigateBack = { navController.popBackStack() },
                onOpenDocument = { savedUri ->
                    navController.navigate(QuireRoute.Viewer(savedUri))
                },
            )
        }

        composable<QuireRoute.SecurityTools> { entry ->
            val route = entry.toRoute<QuireRoute.SecurityTools>()
            SecurityToolsRouteEntry(
                initialUriString = route.uriString,
                sourceResolver = container.common.pdfSourceResolver,
                readEngine = container.pdfReadEngine,
                mutationEngine = container.pdfMutationEngine,
                stagingStore = container.common.stagingAndPendingStore,
                safUriHelper = container.common.safUriHelper,
                dispatchers = container.common.dispatchers,
                onNavigateBack = { navController.popBackStack() },
                onOpenDocument = { savedUri ->
                    navController.navigate(QuireRoute.Viewer(savedUri))
                },
            )
        }

        composable<QuireRoute.WatermarkTool> { entry ->
            val route = entry.toRoute<QuireRoute.WatermarkTool>()
            WatermarkRouteEntry(
                initialUriString = route.uriString,
                sourceResolver = container.common.pdfSourceResolver,
                readEngine = container.pdfReadEngine,
                mutationEngine = container.pdfMutationEngine,
                pageRangeParser = container.pageRangeParser,
                stagingStore = container.common.stagingAndPendingStore,
                safUriHelper = container.common.safUriHelper,
                dispatchers = container.common.dispatchers,
                onNavigateBack = { navController.popBackStack() },
                onOpenDocument = { savedUri ->
                    navController.navigate(QuireRoute.Viewer(savedUri))
                },
            )
        }

        composable<QuireRoute.DocumentScanner> {
            DocumentScannerRouteEntry(
                mutationEngine = container.pdfMutationEngine,
                stagingStore = container.common.stagingAndPendingStore,
                dispatchers = container.common.dispatchers,
                onNavigateBack = { navController.popBackStack() },
                onOpenDocument = { savedUri ->
                    navController.navigate(QuireRoute.Viewer(savedUri))
                },
            )
        }
    }
}
