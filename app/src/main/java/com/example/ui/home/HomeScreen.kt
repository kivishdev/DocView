package com.example.ui.home

import android.graphics.Bitmap
import android.text.format.Formatter
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.BookCategory
import com.example.data.DocumentKind
import com.example.data.OpenLibraryCatalog
import com.example.data.PublicDomainBook
import com.example.data.RecentDocument
import com.example.engine.pdf.BookCoverCache
import com.example.ui.components.rememberShimmerBrush
import com.example.ui.theme.Outfit
import com.example.ui.theme.PlayfairDisplay
import com.example.ui.theme.SpaceMono
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class HomeTab(val label: String) {
    HOME("Home"),
    FILES("Files"),
    EDITOR("Editor"),
    SAVED("Saved"),
}

private enum class DocFormatFilter(val label: String) {
    ALL("All"),
    DOCX("DOCX"),
    PDF("PDF"),
    XLSX("XLSX"),
}

private enum class DocSortOrder(val label: String) {
    RECENT("Sort by recent"),
    NAME("Sort by name"),
}

/**
 * Doc View Home — faithful Compose implementation of the Folio Porcelain Editorial design system.
 * Uses Playfair Display (display & book titles), Outfit (UI & body), and Space Mono (format badges).
 */
@Composable
fun HomeScreen(
    recentDocuments: List<RecentDocument>,
    onOpenAnyDocument: () -> Unit,
    onOpenScanner: () -> Unit,
    onCreateSamplePdf: () -> Unit,
    onCreateSampleDocx: () -> Unit,
    onCreateSampleXlsx: () -> Unit,
    onOpenRecent: (RecentDocument) -> Unit,
    onRemoveRecent: (RecentDocument) -> Unit,
    onOpenBook: (PublicDomainBook) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var activeTab by rememberSaveable { mutableStateOf(HomeTab.HOME) }
    var formatFilter by rememberSaveable { mutableStateOf(DocFormatFilter.ALL) }
    var selectedBookCategory by rememberSaveable { mutableStateOf(BookCategory.ALL) }
    var sortOrder by rememberSaveable { mutableStateOf(DocSortOrder.RECENT) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showAllBooks by rememberSaveable { mutableStateOf(false) }
    var spotlightDismissed by rememberSaveable { mutableStateOf(false) }

    val filteredRecents = remember(recentDocuments, formatFilter, searchQuery, sortOrder) {
        val byFormat = when (formatFilter) {
            DocFormatFilter.ALL -> recentDocuments
            DocFormatFilter.DOCX -> recentDocuments.filter { it.kind == DocumentKind.DOCX }
            DocFormatFilter.PDF -> recentDocuments.filter { it.kind == DocumentKind.PDF }
            DocFormatFilter.XLSX -> recentDocuments.filter { it.kind == DocumentKind.XLSX }
        }
        val q = searchQuery.trim()
        val byQuery = if (q.isEmpty()) byFormat else byFormat.filter {
            it.displayName.contains(q, ignoreCase = true)
        }
        when (sortOrder) {
            DocSortOrder.RECENT -> byQuery.sortedByDescending { it.lastOpenedMs }
            DocSortOrder.NAME -> byQuery.sortedBy { it.displayName.lowercase(Locale.getDefault()) }
        }
    }

    val filteredBooks = remember(selectedBookCategory, searchQuery) {
        val byCat = OpenLibraryCatalog.filterByCategory(selectedBookCategory)
        val q = searchQuery.trim()
        if (q.isEmpty()) byCat else byCat.filter {
            it.title.contains(q, ignoreCase = true) ||
                it.author.contains(q, ignoreCase = true) ||
                it.subtitle.contains(q, ignoreCase = true)
        }
    }

    val spotlightBook = remember { OpenLibraryCatalog.books.first() }
    val latestRecent = recentDocuments.maxByOrNull { it.lastOpenedMs }

    val homeBooks = if (showAllBooks || searchQuery.isNotBlank()) filteredBooks else filteredBooks.take(4)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Minimal Icon-Only Header (adapts cleanly below status bar & cutouts)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 600.dp)
                        .align(Alignment.Center),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HeaderCircleIconButton(
                        icon = if (searchOpen) Icons.Filled.Close else Icons.Filled.Search,
                        contentDescription = if (searchOpen) "Close search" else "Search books and documents",
                        testTag = "home_search_button",
                        onClick = {
                            if (searchOpen) {
                                searchQuery = ""
                            }
                            searchOpen = !searchOpen
                        },
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Box {
                        HeaderCircleIconButton(
                            icon = Icons.Filled.MoreVert,
                            contentDescription = "More options",
                            testTag = "home_more_button",
                            onClick = { showOverflowMenu = true },
                        )
                        DropdownMenu(
                            expanded = showOverflowMenu,
                            onDismissRequest = { showOverflowMenu = false },
                            containerColor = MaterialTheme.colorScheme.surface,
                        ) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = if (sortOrder == DocSortOrder.RECENT) "Sort by name" else "Sort by recent",
                                        fontFamily = Outfit,
                                    )
                                },
                                onClick = {
                                    sortOrder = if (sortOrder == DocSortOrder.RECENT) {
                                        DocSortOrder.NAME
                                    } else {
                                        DocSortOrder.RECENT
                                    }
                                    showOverflowMenu = false
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Import file from device", fontFamily = Outfit) },
                                onClick = {
                                    showOverflowMenu = false
                                    onOpenAnyDocument()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Scan to PDF", fontFamily = Outfit) },
                                onClick = {
                                    showOverflowMenu = false
                                    onOpenScanner()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Open sample PDF", fontFamily = Outfit) },
                                onClick = {
                                    showOverflowMenu = false
                                    onCreateSamplePdf()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("New editable DOCX", fontFamily = Outfit) },
                                onClick = {
                                    showOverflowMenu = false
                                    onCreateSampleDocx()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Sample Excel (.xlsx)", fontFamily = Outfit) },
                                onClick = {
                                    showOverflowMenu = false
                                    onCreateSampleXlsx()
                                },
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            DropdownMenuItem(
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Outlined.Lock,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.tertiary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                                text = { Text("Doc View · 100% Offline", fontFamily = Outfit) },
                                onClick = { showOverflowMenu = false },
                            )
                        }
                    }
                }
            }

            // Expandable Search Field
            AnimatedVisibility(visible = searchOpen) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = {
                            Text(
                                text = "Search books, PDF, DOCX, or XLSX…",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Filled.Search,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = "Clear search",
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(999.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surface,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 600.dp)
                            .align(Alignment.Center)
                            .testTag("home_search_input"),
                    )
                }
            }

            // Main Scrollable Content
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 4.dp,
                    bottom = 110.dp, // clearance for floating Import pill FAB
                ),
                verticalArrangement = Arrangement.spacedBy(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                when (activeTab) {
                    HomeTab.HOME -> {
                        // 1. Greeting & All-Format Hero Header
                        item {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .widthIn(max = 600.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = "Read, view & edit anything",
                                    style = MaterialTheme.typography.displayMedium, // Playfair Display 28sp Bold
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = "Your porcelain desk for books and every document format.",
                                    style = MaterialTheme.typography.bodyMedium, // Outfit 14sp Regular
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        // 2. Continue Reading Spotlight Card (dismissible via top-right Cross button)
                        if (!spotlightDismissed) {
                            item {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .widthIn(max = 600.dp),
                                ) {
                                    if (latestRecent != null) {
                                        ContinueRecentSpotlightCard(
                                            doc = latestRecent,
                                            onContinue = { onOpenRecent(latestRecent) },
                                            onDismiss = { spotlightDismissed = true },
                                        )
                                    } else {
                                        ContinueBookSpotlightCard(
                                            book = spotlightBook,
                                            onContinue = { onOpenBook(spotlightBook) },
                                            onDismiss = { spotlightDismissed = true },
                                        )
                                    }
                                }
                            }
                        }

                        // 3. Quick File Import Strip
                        item {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .widthIn(max = 600.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "Quick import",
                                        style = MaterialTheme.typography.titleMedium, // Outfit 16sp SemiBold
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = "ALL FORMATS",
                                        style = MaterialTheme.typography.labelSmall, // Space Mono 12sp Bold
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    QuickImportPill(
                                        icon = Icons.Filled.UploadFile,
                                        iconTint = MaterialTheme.colorScheme.primary,
                                        label = "Upload File",
                                        testTag = "home_open_document_button",
                                        onClick = onOpenAnyDocument,
                                    )
                                    QuickImportPill(
                                        icon = Icons.Filled.DocumentScanner,
                                        iconTint = MaterialTheme.colorScheme.primary,
                                        label = "Scan to PDF",
                                        testTag = "home_scan_pdf_button",
                                        onClick = onOpenScanner,
                                    )
                                    QuickImportPill(
                                        icon = Icons.Filled.PictureAsPdf,
                                        iconTint = MaterialTheme.colorScheme.secondary,
                                        label = "Sample PDF",
                                        testTag = "home_sample_pdf_button",
                                        onClick = onCreateSamplePdf,
                                    )
                                    QuickImportPill(
                                        icon = Icons.Filled.EditNote,
                                        iconTint = MaterialTheme.colorScheme.tertiary,
                                        label = "New Doc",
                                        testTag = "home_sample_docx_button",
                                        onClick = onCreateSampleDocx,
                                    )
                                    QuickImportPill(
                                        icon = Icons.Filled.TableChart,
                                        iconTint = MaterialTheme.colorScheme.tertiary,
                                        label = "Sample XLSX",
                                        testTag = "home_sample_xlsx_button",
                                        onClick = onCreateSampleXlsx,
                                    )
                                }
                            }
                        }

                        // 4. Curated Bookshelf (2-column grid matching Folio HTML)
                        item {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .widthIn(max = 600.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "Books for you",
                                        style = MaterialTheme.typography.headlineMedium, // Outfit 20sp SemiBold
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    TextButton(
                                        onClick = { showAllBooks = !showAllBooks },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                        modifier = Modifier.testTag("books_see_all_button"),
                                    ) {
                                        Text(
                                            text = if (showAllBooks) "Show less" else "See all",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }

                                if (showAllBooks) {
                                    BookCategoryStrip(
                                        selected = selectedBookCategory,
                                        onSelect = { selectedBookCategory = it },
                                    )
                                }

                                if (homeBooks.isEmpty()) {
                                    EmptyPorcelainCard(
                                        title = "No matching books",
                                        subtitle = "Try clearing your search or choosing another category.",
                                    )
                                } else {
                                    Column(
                                        verticalArrangement = Arrangement.spacedBy(12.dp),
                                        modifier = Modifier.testTag("open_library_shelf"),
                                    ) {
                                        homeBooks.chunked(2).forEachIndexed { rowIdx, pair ->
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                            ) {
                                                pair.forEachIndexed { colIdx, book ->
                                                    val useCrimson = (rowIdx * 2 + colIdx) % 2 == 1
                                                    FolioBookGridCard(
                                                        book = book,
                                                        useCrimsonBadge = useCrimson,
                                                        onClick = { onOpenBook(book) },
                                                        modifier = Modifier.weight(1f),
                                                    )
                                                }
                                                if (pair.size == 1) {
                                                    Spacer(modifier = Modifier.weight(1f))
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // 5. Recent Documents with Format Filter Chips
                        item {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .widthIn(max = 600.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "Recent documents",
                                        style = MaterialTheme.typography.headlineMedium, // Outfit 20sp SemiBold
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    val count = filteredRecents.size
                                    Text(
                                        text = if (count == 1) "1 file" else "$count files",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }

                                FormatFilterChipRow(
                                    selected = formatFilter,
                                    onSelect = { formatFilter = it },
                                )

                                if (filteredRecents.isEmpty()) {
                                    EmptyPorcelainCard(
                                        title = if (recentDocuments.isEmpty()) "No recent documents yet" else "No matching files",
                                        subtitle = "Tap Import or open any PDF, DOCX, or XLSX from Files, WhatsApp, Gmail, or your browser.",
                                    )
                                } else {
                                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                        filteredRecents.forEach { doc ->
                                            FolioDocumentRow(
                                                doc = doc,
                                                context = context,
                                                onClick = { onOpenRecent(doc) },
                                                onRemove = { onRemoveRecent(doc) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    HomeTab.FILES -> {
                        item {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .widthIn(max = 600.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                Text(
                                    text = "Your documents",
                                    style = MaterialTheme.typography.displayMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = "Browse recent PDF, DOCX, and XLSX files stored offline on your device.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                FormatFilterChipRow(
                                    selected = formatFilter,
                                    onSelect = { formatFilter = it },
                                )
                                if (filteredRecents.isEmpty()) {
                                    EmptyPorcelainCard(
                                        title = "Desk is clear",
                                        subtitle = "Import a PDF, DOCX, or XLSX from your phone to view, annotate, or edit offline.",
                                    )
                                } else {
                                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                        filteredRecents.forEach { doc ->
                                            FolioDocumentRow(
                                                doc = doc,
                                                context = context,
                                                onClick = { onOpenRecent(doc) },
                                                onRemove = { onRemoveRecent(doc) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    HomeTab.EDITOR -> {
                        item {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .widthIn(max = 600.dp),
                                verticalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                Text(
                                    text = "Document studio",
                                    style = MaterialTheme.typography.displayMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = "Start a fresh editable document or launch a native test PDF to annotate.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                StudioActionCard(
                                    title = "Scan to PDF Maker",
                                    subtitle = "Capture or pick photos, enhance to crisp B&W, compress & save lightweight PDFs.",
                                    badge = "SCAN",
                                    isCrimson = true,
                                    icon = Icons.Filled.DocumentScanner,
                                    ctaLabel = "Open Scanner",
                                    testTag = "studio_scan_pdf_button",
                                    onClick = onOpenScanner,
                                )
                                StudioActionCard(
                                    title = "New Editable Document",
                                    subtitle = "Write, format, undo/redo, and save lossless .docx copies offline.",
                                    badge = "DOCX",
                                    isCrimson = false,
                                    icon = Icons.Filled.EditNote,
                                    ctaLabel = "Open Editor",
                                    testTag = "studio_new_docx_button",
                                    onClick = onCreateSampleDocx,
                                )
                                StudioActionCard(
                                    title = "Annotate Sample PDF",
                                    subtitle = "Test native ink drawing, highlighter strokes, and sidecar saving.",
                                    badge = "PDF",
                                    isCrimson = true,
                                    icon = Icons.Filled.PictureAsPdf,
                                    ctaLabel = "Open PDF",
                                    testTag = "studio_new_pdf_button",
                                    onClick = onCreateSamplePdf,
                                )
                                StudioActionCard(
                                    title = "Sample Excel Spreadsheet",
                                    subtitle = "View & edit sparse .xlsx sheets, formulas, undo/redo, and save offline.",
                                    badge = "XLSX",
                                    isCrimson = false,
                                    icon = Icons.Filled.TableChart,
                                    ctaLabel = "Open Sheet",
                                    testTag = "studio_new_xlsx_button",
                                    onClick = onCreateSampleXlsx,
                                )
                                StudioActionCard(
                                    title = "Open File from Device",
                                    subtitle = "Edit any .docx or .xlsx, or annotate any .pdf directly via Android SAF.",
                                    badge = "SAF",
                                    isCrimson = false,
                                    icon = Icons.Filled.FolderOpen,
                                    ctaLabel = "Browse Files",
                                    testTag = "studio_browse_button",
                                    onClick = onOpenAnyDocument,
                                )
                            }
                        }
                    }

                    HomeTab.SAVED -> {
                        item {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .widthIn(max = 600.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                Text(
                                    text = "Open Library",
                                    style = MaterialTheme.typography.displayMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = "Public-domain classics from around the world, ready to read and highlight offline.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                BookCategoryStrip(
                                    selected = selectedBookCategory,
                                    onSelect = { selectedBookCategory = it },
                                )
                                if (filteredBooks.isEmpty()) {
                                    EmptyPorcelainCard(
                                        title = "No matching classics",
                                        subtitle = "Try another category or clear your search filter.",
                                    )
                                } else {
                                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                        filteredBooks.chunked(2).forEachIndexed { rowIdx, pair ->
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                            ) {
                                                pair.forEachIndexed { colIdx, book ->
                                                    val useCrimson = (rowIdx * 2 + colIdx) % 2 == 1
                                                    FolioBookGridCard(
                                                        book = book,
                                                        useCrimsonBadge = useCrimson,
                                                        onClick = { onOpenBook(book) },
                                                        modifier = Modifier.weight(1f),
                                                    )
                                                }
                                                if (pair.size == 1) {
                                                    Spacer(modifier = Modifier.weight(1f))
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Sticky Bottom Navigation Bar (exact match to Folio HTML)
            FolioBottomNavBar(
                activeTab = activeTab,
                onSelectTab = { activeTab = it },
            )
        }

        // Floating Blue Import Pill FAB (adapts cleanly above bottom tab bar & 3-button nav bar)
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            shadowElevation = 6.dp,
            onClick = onOpenAnyDocument,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                .padding(end = 16.dp, bottom = 84.dp)
                .minimumInteractiveComponentSize()
                .testTag("home_import_fab"),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Add,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = "Import",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                )
            }
        }
    }
}

@Composable
private fun HeaderCircleIconButton(
    icon: ImageVector,
    contentDescription: String,
    testTag: String,
    onClick: () -> Unit,
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        onClick = onClick,
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .testTag(testTag),
    ) {
        Box(
            modifier = Modifier.size(40.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun ContinueBookSpotlightCard(
    book: PublicDomainBook,
    onContinue: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val coverBitmap by produceState<Bitmap?>(
        initialValue = BookCoverCache.getFromMemory(book.id),
        key1 = book.id,
    ) {
        if (value == null) {
            value = BookCoverCache.loadCover(context, book)
        }
    }
    val shimmer = rememberShimmerBrush()

    Surface(
        shape = RoundedCornerShape(24.dp), // rounded-xl
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("spotlight_card"),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.Top,
            ) {
                // Book cover thumbnail (80x112, 8dp corners)
                Box(
                    modifier = Modifier
                        .width(80.dp)
                        .height(112.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp)),
                ) {
                    val bmp = coverBitmap
                    if (bmp != null && !bmp.isRecycled) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "Cover of ${book.title}",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(shimmer),
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                            ) {
                                Text(
                                    text = "PDF",
                                    style = MaterialTheme.typography.labelSmall, // Space Mono Bold 12sp
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                                )
                            }
                            Text(
                                text = "${book.year}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                        }
                        SpotlightDismissButton(onClick = onDismiss)
                    }

                    Text(
                        text = book.title,
                        fontFamily = PlayfairDisplay,
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp,
                        lineHeight = 22.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${book.author} · ${book.readMinutes} min read",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )

                    // Inline Indigo Reading Bar
                    Box(
                        modifier = Modifier
                            .padding(top = 4.dp)
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainer),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.32f)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(999.dp))
                                .background(MaterialTheme.colorScheme.secondary),
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Featured · Offline ready",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = onContinue,
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    modifier = Modifier.testTag("spotlight_continue_button"),
                ) {
                    Text(
                        text = "Continue Reading",
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }
}

@Composable
private fun ContinueRecentSpotlightCard(
    doc: RecentDocument,
    onContinue: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val (icon, containerColor, contentColor) = documentVisuals(doc.kind)
    val sizeLabel = if (doc.fileSizeBytes > 0L) {
        Formatter.formatShortFileSize(context, doc.fileSizeBytes)
    } else {
        "On device"
    }

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("spotlight_card"),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Box(
                    modifier = Modifier
                        .width(80.dp)
                        .height(104.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(containerColor)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = contentColor,
                        modifier = Modifier.size(34.dp),
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = containerColor,
                            ) {
                                Text(
                                    text = doc.kind.name,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = contentColor,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                                )
                            }
                            Text(
                                text = sizeLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                        }
                        SpotlightDismissButton(onClick = onDismiss)
                    }

                    Text(
                        text = doc.displayName,
                        fontFamily = PlayfairDisplay,
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp,
                        lineHeight = 22.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "Opened ${formatTimestamp(doc.lastOpenedMs)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Ready offline",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = onContinue,
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    modifier = Modifier.testTag("spotlight_continue_button"),
                ) {
                    Text(
                        text = "Continue Reading",
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }
}

@Composable
private fun QuickImportPill(
    icon: ImageVector,
    iconTint: Color,
    label: String,
    testTag: String,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        onClick = onClick,
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .testTag(testTag),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun FolioBookGridCard(
    book: PublicDomainBook,
    useCrimsonBadge: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val accent = remember(book.accentHex) {
        runCatching { Color(android.graphics.Color.parseColor(book.accentHex)) }
            .getOrDefault(Color(0xFF3730A3))
    }
    val coverBitmap by produceState<Bitmap?>(
        initialValue = BookCoverCache.getFromMemory(book.id),
        key1 = book.id,
    ) {
        if (value == null) {
            value = BookCoverCache.loadCover(context, book)
        }
    }
    val shimmer = rememberShimmerBrush()

    Surface(
        shape = RoundedCornerShape(24.dp), // rounded-xl matching mockup
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        onClick = onClick,
        modifier = modifier.testTag("book_card_${book.id}"),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 3:4 portrait real rendered PDF cover
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(3f / 4f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp)),
            ) {
                val bmp = coverBitmap
                if (bmp != null && !bmp.isRecycled) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "${book.title} cover page",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(shimmer),
                    ) {
                        Box(
                            modifier = Modifier
                                .width(5.dp)
                                .fillMaxHeight()
                                .background(accent),
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = book.title,
                    fontFamily = PlayfairDisplay,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    minLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = book.author,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "PDF",
                    style = MaterialTheme.typography.labelSmall, // Space Mono Bold 12sp
                    color = if (useCrimsonBadge) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.secondary
                    },
                )
                Text(
                    text = "${book.readMinutes}m read",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun BookCategoryStrip(
    selected: BookCategory,
    onSelect: (BookCategory) -> Unit,
) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(BookCategory.entries) { category ->
            val isSelected = selected == category
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                border = if (isSelected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                onClick = { onSelect(category) },
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("library_filter_${category.name.lowercase()}"),
            ) {
                Text(
                    text = category.label,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun FormatFilterChipRow(
    selected: DocFormatFilter,
    onSelect: (DocFormatFilter) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        DocFormatFilter.entries.forEach { filter ->
            val isSelected = selected == filter
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                border = if (isSelected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                onClick = { onSelect(filter) },
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("format_filter_${filter.name.lowercase()}"),
            ) {
                Text(
                    text = filter.label,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun FolioDocumentRow(
    doc: RecentDocument,
    context: android.content.Context,
    onClick: () -> Unit,
    onRemove: () -> Unit,
) {
    val (icon, containerColor, contentColor) = documentVisuals(doc.kind)
    val sizeLabel = if (doc.fileSizeBytes > 0L) {
        Formatter.formatShortFileSize(context, doc.fileSizeBytes)
    } else {
        "On device"
    }

    Surface(
        shape = RoundedCornerShape(16.dp), // rounded-lg
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(containerColor),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(20.dp),
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = doc.displayName,
                    style = MaterialTheme.typography.titleSmall, // Outfit 14sp SemiBold
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "Opened ${formatTimestamp(doc.lastOpenedMs)} · $sizeLabel",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Surface(
                shape = RoundedCornerShape(999.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
            ) {
                Text(
                    text = doc.kind.name,
                    style = MaterialTheme.typography.labelSmall, // Space Mono Bold 12sp
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }

            IconButton(onClick = onRemove) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = "Remove from recent documents",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun StudioActionCard(
    title: String,
    subtitle: String,
    badge: String,
    isCrimson: Boolean,
    icon: ImageVector,
    ctaLabel: String,
    testTag: String,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            if (isCrimson) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.secondaryContainer
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (isCrimson) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        fontFamily = PlayfairDisplay,
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Text(
                        text = badge,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
                Text(
                    text = ctaLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isCrimson) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                )
            }
        }
    }
}

@Composable
private fun EmptyPorcelainCard(
    title: String,
    subtitle: String,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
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
    }
}

@Composable
private fun FolioBottomNavBar(
    activeTab: HomeTab,
    onSelectTab: (HomeTab) -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 4.dp,
        modifier = Modifier
            .fillMaxWidth()
            .shadow(0.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)),
        ) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HomeTab.entries.forEach { tab ->
                    val selected = activeTab == tab
                    val icon = when (tab) {
                        HomeTab.HOME -> if (selected) Icons.Filled.Home else Icons.Outlined.Home
                        HomeTab.FILES -> if (selected) Icons.Filled.FolderOpen else Icons.Outlined.FolderOpen
                        HomeTab.EDITOR -> if (selected) Icons.Filled.EditNote else Icons.Outlined.EditNote
                        HomeTab.SAVED -> if (selected) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder
                    }
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onSelectTab(tab) }
                            .padding(vertical = 4.dp)
                            .testTag("bottom_tab_${tab.name.lowercase()}"),
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(
                                    if (selected) MaterialTheme.colorScheme.primaryContainer
                                    else Color.Transparent
                                )
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = tab.label,
                                tint = if (selected) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Text(
                            text = tab.label,
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            ),
                            color = if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SpotlightDismissButton(onClick: () -> Unit) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        onClick = onClick,
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .testTag("spotlight_dismiss_button"),
    ) {
        Box(
            modifier = Modifier.size(32.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.Close,
                contentDescription = "Dismiss Continue Reading",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
private fun documentVisuals(kind: DocumentKind): Triple<ImageVector, Color, Color> = when (kind) {
    DocumentKind.PDF -> Triple(
        Icons.Filled.PictureAsPdf,
        MaterialTheme.colorScheme.primaryContainer,
        MaterialTheme.colorScheme.onPrimaryContainer,
    )
    DocumentKind.XLSX -> Triple(
        Icons.Filled.TableChart,
        MaterialTheme.colorScheme.tertiaryContainer,
        MaterialTheme.colorScheme.onTertiaryContainer,
    )
    else -> Triple(
        Icons.Filled.Description,
        MaterialTheme.colorScheme.secondaryContainer,
        MaterialTheme.colorScheme.onSecondaryContainer,
    )
}

private fun formatTimestamp(ms: Long): String {
    if (ms <= 0L) return "recently"
    return SimpleDateFormat("d MMM", Locale.getDefault()).format(Date(ms))
}
