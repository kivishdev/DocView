package com.example

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.DocumentKind
import com.example.data.RecentDocument
import com.example.data.RecentDocumentsStore
import com.example.ui.home.HomeScreen
import com.example.ui.ooxml.OoxmlInspectorScreen
import com.example.ui.ooxml.OoxmlInspectorViewModel
import com.example.ui.pdf.PdfViewerScreen
import com.example.ui.pdf.PdfViewerViewModel
import com.example.ui.scanner.ScanPdfScreen
import com.example.ui.theme.DocViewTheme
import com.example.ui.xlsx.XlsxLoadState
import com.example.ui.xlsx.XlsxViewerScreen
import com.example.ui.xlsx.XlsxViewerViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

enum class ActiveScreen {
    HOME,
    PDF,
    DOCX,
    XLSX,
    SCANNER,
}

class MainActivity : ComponentActivity() {

    private val incomingUriFlow = MutableStateFlow<Pair<Uri, String?>?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        captureIncomingIntent(intent)

        setContent {
            DocViewTheme {
                InkFolioApp(
                    incomingUriFlow = incomingUriFlow,
                    onConsumeIncomingUri = { incomingUriFlow.value = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        captureIncomingIntent(intent)
    }

    private fun captureIncomingIntent(intent: Intent?) {
        val uri = RecentDocumentsStore.extractIncomingUri(intent) ?: return
        incomingUriFlow.value = uri to intent?.type
    }
}

@Composable
private fun InkFolioApp(
    incomingUriFlow: MutableStateFlow<Pair<Uri, String?>?>,
    onConsumeIncomingUri: () -> Unit,
    pdfViewModel: PdfViewerViewModel = viewModel(),
    ooxmlViewModel: OoxmlInspectorViewModel = viewModel(),
    xlsxViewModel: XlsxViewerViewModel = viewModel(),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val recentsStore = remember { RecentDocumentsStore(context) }

    var activeScreen by rememberSaveable { mutableStateOf(ActiveScreen.HOME) }
    var recents by remember { mutableStateOf<List<RecentDocument>>(emptyList()) }

    val pdfState by pdfViewModel.uiState.collectAsStateWithLifecycle()
    val ooxmlState by ooxmlViewModel.uiState.collectAsStateWithLifecycle()
    val xlsxState by xlsxViewModel.uiState.collectAsStateWithLifecycle()
    val incomingPayload by incomingUriFlow.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        recents = recentsStore.load()
    }

    suspend fun openUriAutomatically(uri: Uri, intentMime: String? = null) {
        val (kind, displayName) = RecentDocumentsStore.detectKind(context, uri, intentMime)
        if (displayName == "blocked") {
            snackbarHostState.showSnackbar("Blocked unsafe file location.")
            return
        }
        when (kind) {
            DocumentKind.PDF -> {
                activeScreen = ActiveScreen.PDF
                pdfViewModel.openPdfUri(uri)
                recents = recentsStore.record(uri, displayName, DocumentKind.PDF, 0L)
            }
            DocumentKind.DOCX -> {
                activeScreen = ActiveScreen.DOCX
                ooxmlViewModel.openDocxUri(uri)
                recents = recentsStore.record(uri, displayName, DocumentKind.DOCX, 0L)
            }
            DocumentKind.XLSX -> {
                activeScreen = ActiveScreen.XLSX
                xlsxViewModel.openXlsxUri(uri)
                recents = recentsStore.record(uri, displayName, DocumentKind.XLSX, 0L)
            }
            DocumentKind.UNKNOWN -> {
                snackbarHostState.showSnackbar("Unsupported file format. Open a .pdf, .docx, or .xlsx file.")
            }
        }
    }

    // Open any file launched from Files, WhatsApp, Gmail, or Browser Downloads
    LaunchedEffect(incomingPayload) {
        val payload = incomingPayload ?: return@LaunchedEffect
        onConsumeIncomingUri()
        openUriAutomatically(payload.first, payload.second)
    }

    // Record accurate file sizes when ready
    LaunchedEffect(pdfState.loadState) {
        val ready = pdfState.loadState as? com.example.ui.pdf.PdfLoadState.Ready ?: return@LaunchedEffect
        val uri = ready.meta.sourceUri ?: return@LaunchedEffect
        recents = recentsStore.record(uri, ready.meta.displayName, DocumentKind.PDF, ready.meta.fileSizeBytes)
    }

    LaunchedEffect(ooxmlState.loadState) {
        val ready = ooxmlState.loadState as? com.example.ui.ooxml.DocxLoadState.Ready ?: return@LaunchedEffect
        val existing = recents.firstOrNull { it.displayName == ready.document.displayName }
        if (existing != null && existing.fileSizeBytes == 0L) {
            recents = recentsStore.record(
                Uri.parse(existing.uriString),
                ready.document.displayName,
                DocumentKind.DOCX,
                ready.document.fileSizeBytes,
            )
        }
    }

    LaunchedEffect(xlsxState.loadState) {
        val ready = xlsxState.loadState as? XlsxLoadState.Ready ?: return@LaunchedEffect
        val existing = recents.firstOrNull { it.displayName == ready.workbook.displayName }
        if (existing != null && existing.fileSizeBytes == 0L) {
            recents = recentsStore.record(
                Uri.parse(existing.uriString),
                ready.workbook.displayName,
                DocumentKind.XLSX,
                ready.workbook.fileSizeBytes,
            )
        }
    }

    val openAnyLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch { openUriAutomatically(uri) }
        }
    }

    LaunchedEffect(pdfState.snackbarMessage) {
        val msg = pdfState.snackbarMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            pdfViewModel.clearMessage()
        }
    }

    LaunchedEffect(ooxmlState.snackbarMessage) {
        val msg = ooxmlState.snackbarMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            ooxmlViewModel.clearMessage()
        }
    }

    LaunchedEffect(xlsxState.snackbarMessage) {
        val msg = xlsxState.snackbarMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            xlsxViewModel.clearMessage()
        }
    }

    // Zero outer insets so each screen's bars extend seamlessly behind status & 3-button nav bars
    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .navigationBarsPadding()
                    .padding(bottom = if (activeScreen == ActiveScreen.HOME) 72.dp else 8.dp),
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (activeScreen) {
                ActiveScreen.HOME -> HomeScreen(
                    recentDocuments = recents,
                    onOpenAnyDocument = {
                        openAnyLauncher.launch(
                            arrayOf(
                                RecentDocumentsStore.MIME_PDF,
                                RecentDocumentsStore.MIME_DOCX,
                                RecentDocumentsStore.MIME_XLSX,
                            )
                        )
                    },
                    onOpenScanner = {
                        activeScreen = ActiveScreen.SCANNER
                    },
                    onCreateSamplePdf = {
                        activeScreen = ActiveScreen.PDF
                        pdfViewModel.generateAndOpenSample()
                    },
                    onCreateSampleDocx = {
                        activeScreen = ActiveScreen.DOCX
                        ooxmlViewModel.generateSampleDocx()
                    },
                    onCreateSampleXlsx = {
                        activeScreen = ActiveScreen.XLSX
                        xlsxViewModel.generateSampleXlsx()
                    },
                    onOpenRecent = { doc ->
                        scope.launch {
                            openUriAutomatically(Uri.parse(doc.uriString))
                        }
                    },
                    onRemoveRecent = { doc ->
                        scope.launch {
                            recents = recentsStore.remove(doc.uriString)
                        }
                    },
                    onOpenBook = { book ->
                        activeScreen = ActiveScreen.PDF
                        pdfViewModel.openPublicDomainBook(book)
                    },
                )
                ActiveScreen.PDF -> PdfViewerScreen(
                    uiState = pdfState,
                    viewModel = pdfViewModel,
                    onExitToHome = { activeScreen = ActiveScreen.HOME },
                )
                ActiveScreen.DOCX -> OoxmlInspectorScreen(
                    uiState = ooxmlState,
                    viewModel = ooxmlViewModel,
                    onExitToHome = { activeScreen = ActiveScreen.HOME },
                )
                ActiveScreen.XLSX -> XlsxViewerScreen(
                    uiState = xlsxState,
                    viewModel = xlsxViewModel,
                    onExitToHome = { activeScreen = ActiveScreen.HOME },
                )
                ActiveScreen.SCANNER -> ScanPdfScreen(
                    onBack = { activeScreen = ActiveScreen.HOME },
                    onPdfSavedRecord = { generated ->
                        scope.launch {
                            val contentUri = FileProvider.getUriForFile(
                                context,
                                "${context.packageName}.fileprovider",
                                generated.file,
                            )
                            recents = recentsStore.record(
                                uri = contentUri,
                                displayName = generated.displayName,
                                kind = DocumentKind.PDF,
                                fileSizeBytes = generated.sizeBytes,
                            )
                        }
                    },
                    onPdfSavedAndOpen = { generated ->
                        val contentUri = FileProvider.getUriForFile(
                            context,
                            "${context.packageName}.fileprovider",
                            generated.file,
                        )
                        activeScreen = ActiveScreen.PDF
                        pdfViewModel.openPdfUri(contentUri)
                    },
                    onShowMessage = { msg ->
                        scope.launch { snackbarHostState.showSnackbar(msg) }
                    },
                )
            }
        }
    }
}
