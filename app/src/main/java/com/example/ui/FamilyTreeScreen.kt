package com.example.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.R
import com.example.auth.signOut
import com.example.data.FamilyMember
import com.example.ui.components.AlbumListView
import com.example.ui.components.BackupBottomSheet
import com.example.ui.components.HistorianBottomSheet
import com.example.ui.components.ImportPreviewDialog
import com.example.ui.components.MemberEditorSheet
import com.example.ui.components.ResetSampleDialog
import com.example.ui.components.TreeCanvasView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun FamilyTreeScreen(
    viewModel: FamilyTreeViewModel,
    userEmail: String?,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val membersState by viewModel.membersState.collectAsStateWithLifecycle()
    val viewMode by viewModel.viewMode.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val editorState by viewModel.editorState.collectAsStateWithLifecycle()
    val showBackupSheet by viewModel.showBackupSheet.collectAsStateWithLifecycle()
    val showResetDialog by viewModel.showResetDialog.collectAsStateWithLifecycle()
    val showHistorianSheet by viewModel.showHistorianSheet.collectAsStateWithLifecycle()
    val chronicleState by viewModel.chronicleState.collectAsStateWithLifecycle()
    val chatMessages by viewModel.chatMessages.collectAsStateWithLifecycle()
    val chatStreamState by viewModel.chatStreamState.collectAsStateWithLifecycle()
    val bioDraftState by viewModel.bioDraftState.collectAsStateWithLifecycle()
    val importPreview by viewModel.importPreview.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    var menuExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(viewModel) {
        viewModel.messages.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    // Zero-permission SAF JSON Export launcher
    val exportJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val members = viewModel.currentMembers()
                val jsonText = viewModel.buildExportJson()
                val writeResult = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { stream ->
                            stream.write(jsonText.toByteArray(Charsets.UTF_8))
                        } ?: error("Could not open file for writing.")
                    }
                }
                viewModel.setBackupSheetVisible(false)
                writeResult.onSuccess {
                    viewModel.notifyExportSuccess(members.size)
                }.onFailure { err ->
                    viewModel.notifyMessage(err.localizedMessage ?: "Export failed.")
                }
            }
        }
    }

    // Zero-permission SAF JSON Import launcher
    val importJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val readResult = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
                            it.readText()
                        } ?: error("Could not open selected file.")
                    }
                }
                readResult.onSuccess { raw ->
                    viewModel.parseImportJson(raw)
                }.onFailure { err ->
                    viewModel.notifyMessage(err.localizedMessage ?: "Could not read JSON file.")
                }
            }
        }
    }

    val members = (membersState as? UiState.Success)?.data.orEmpty()
    val stats = remember(members) { viewModel.computeStats(members) }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 840.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            floatingActionButton = {
                ExtendedFloatingActionButton(
                    onClick = { viewModel.openAddMember() },
                    icon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                    text = { Text(stringResource(R.string.action_add_member)) },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.testTag("add_member_fab")
                )
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useNavRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                        modifier = Modifier.fillMaxHeight()
                    ) {
                        Spacer(modifier = Modifier.height(12.dp))
                        NavigationRailItem(
                            selected = viewMode == ViewMode.TREE,
                            onClick = { viewModel.setViewMode(ViewMode.TREE) },
                            icon = { Icon(Icons.Rounded.AccountTree, contentDescription = null) },
                            label = { Text(stringResource(R.string.tab_tree)) },
                            modifier = Modifier.testTag("rail_tree_tab")
                        )
                        NavigationRailItem(
                            selected = viewMode == ViewMode.ALBUM,
                            onClick = { viewModel.setViewMode(ViewMode.ALBUM) },
                            icon = { Icon(Icons.Rounded.AutoStories, contentDescription = null) },
                            label = { Text(stringResource(R.string.tab_album)) },
                            modifier = Modifier.testTag("rail_album_tab")
                        )
                        Spacer(modifier = Modifier.weight(1f))
                        IconButton(
                            onClick = { viewModel.setHistorianSheetVisible(true) },
                            modifier = Modifier.testTag("rail_historian_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = stringResource(R.string.action_historian),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                        IconButton(
                            onClick = { viewModel.setBackupSheetVisible(true) },
                            modifier = Modifier.testTag("rail_backup_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FolderZip,
                                contentDescription = stringResource(R.string.action_backup_restore),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                    }
                }

                Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    // Sticky heirloom parchment header
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLowest,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        shadowElevation = 2.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.album_title),
                                        style = MaterialTheme.typography.titleLarge,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = stringResource(R.string.album_subtitle),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                IconButton(
                                    onClick = { viewModel.setHistorianSheetVisible(true) },
                                    modifier = Modifier.testTag("header_historian_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.AutoAwesome,
                                        contentDescription = stringResource(R.string.action_historian),
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }

                                IconButton(
                                    onClick = { viewModel.setBackupSheetVisible(true) },
                                    modifier = Modifier.testTag("header_backup_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.FolderZip,
                                        contentDescription = stringResource(R.string.action_backup_restore),
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }

                                Box {
                                    IconButton(
                                        onClick = { menuExpanded = true },
                                        modifier = Modifier.testTag("header_more_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.MoreVert,
                                            contentDescription = stringResource(R.string.cd_more_options)
                                        )
                                    }
                                    DropdownMenu(
                                        expanded = menuExpanded,
                                        onDismissRequest = { menuExpanded = false }
                                    ) {
                                        if (!userEmail.isNullOrBlank()) {
                                            DropdownMenuItem(
                                                text = {
                                                    Text(
                                                        text = userEmail,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                },
                                                onClick = {},
                                                enabled = false
                                            )
                                        }
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.action_backup_restore)) },
                                            leadingIcon = { Icon(Icons.Rounded.FolderZip, contentDescription = null) },
                                            onClick = {
                                                menuExpanded = false
                                                viewModel.setBackupSheetVisible(true)
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.action_reset_sample)) },
                                            leadingIcon = { Icon(Icons.Rounded.RestartAlt, contentDescription = null) },
                                            onClick = {
                                                menuExpanded = false
                                                viewModel.setResetDialogVisible(true)
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.action_sign_out)) },
                                            leadingIcon = { Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = null) },
                                            onClick = {
                                                menuExpanded = false
                                                signOut(credentialManager, scope)
                                            }
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(10.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    StatChip("${stats.memberCount}", if (stats.memberCount == 1) "member" else "members")
                                    if (stats.generationCount > 0) {
                                        StatChip("${stats.generationCount}", if (stats.generationCount == 1) "gen" else "gens")
                                    }
                                    if (stats.storiesCount > 0) {
                                        StatChip("${stats.storiesCount}", if (stats.storiesCount == 1) "story" else "stories")
                                    }
                                }

                                if (!useNavRail) {
                                    ViewModeToggle(
                                        selected = viewMode,
                                        onSelect = viewModel::setViewMode
                                    )
                                }
                            }
                        }
                    }

                    // Main Content Body
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .weight(1f)
                    ) {
                        when (val state = membersState) {
                            is UiState.Loading -> {
                                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                                }
                            }

                            is UiState.Error -> {
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(32.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    Text(
                                        text = "Could not load your family tree",
                                        style = MaterialTheme.typography.titleLarge,
                                        color = MaterialTheme.colorScheme.onBackground,
                                        textAlign = TextAlign.Center
                                    )
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text(
                                        text = state.message,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }

                            is UiState.Success -> {
                                if (state.data.isEmpty()) {
                                    EmptyTreeState(
                                        onAddFirst = { viewModel.openAddMember() },
                                        onLoadSample = { viewModel.resetToSample() },
                                        onImportJson = {
                                            importJsonLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                                        },
                                        isBusy = isBusy
                                    )
                                } else {
                                    when (viewMode) {
                                        ViewMode.TREE -> TreeCanvasView(
                                            members = state.data,
                                            onMemberClick = { member -> viewModel.openEditMember(member) }
                                        )
                                        ViewMode.ALBUM -> AlbumListView(
                                            members = state.data,
                                            searchQuery = searchQuery,
                                            onSearchQueryChange = viewModel::setSearchQuery,
                                            onMemberClick = { member -> viewModel.openEditMember(member) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Member Add/Edit Bottom Sheet
    val currentEditor = editorState
    if (currentEditor != null) {
        MemberEditorSheet(
            existingMember = currentEditor.existingMember,
            initialParentId = currentEditor.initialParentId,
            allMembers = members,
            isBusy = isBusy,
            bioDraftState = bioDraftState,
            onDraftStory = { name, years, spouse, parentId, notes, onTextUpdate ->
                viewModel.draftMemberBio(name, years, spouse, parentId, notes, onTextUpdate)
            },
            onDismiss = { viewModel.closeEditor() },
            onSave = { name, years, spouse, parentId, photoDataUrl, notes ->
                viewModel.saveMember(
                    existing = currentEditor.existingMember,
                    name = name,
                    years = years,
                    spouse = spouse,
                    parentId = parentId,
                    photoDataUrl = photoDataUrl,
                    notes = notes
                )
            },
            onDelete = { member -> viewModel.deleteMember(member) },
            onAddChild = { parentId -> viewModel.openAddMember(initialParentId = parentId) },
            onPhotoError = { msg -> viewModel.notifyMessage(msg) }
        )
    }

    if (showHistorianSheet) {
        HistorianBottomSheet(
            memberCount = stats.memberCount,
            chronicleState = chronicleState,
            chatMessages = chatMessages,
            chatStreamState = chatStreamState,
            onGenerateChronicle = { viewModel.generateFamilyChronicle() },
            onSendQuestion = { question -> viewModel.sendHistorianQuestion(question) },
            onClearChat = { viewModel.clearChatHistory() },
            onDismiss = { viewModel.setHistorianSheetVisible(false) }
        )
    }

    // Backup & Restore Bottom Sheet (Export JSON / Import JSON / Reset Sample)
    if (showBackupSheet) {
        BackupBottomSheet(
            memberCount = stats.memberCount,
            photoCount = stats.portraitsCount,
            onDismiss = { viewModel.setBackupSheetVisible(false) },
            onExportClick = {
                if (members.isEmpty()) {
                    viewModel.notifyMessage("Add at least one member before exporting.")
                } else {
                    exportJsonLauncher.launch("family-tree-album.json")
                }
            },
            onImportClick = {
                importJsonLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
            },
            onResetSampleClick = { viewModel.setResetDialogVisible(true) }
        )
    }

    // Import Preview Dialog (Merge vs Restore/Replace)
    val preview = importPreview
    if (preview != null) {
        ImportPreviewDialog(
            preview = preview,
            isBusy = isBusy,
            onMerge = { viewModel.applyImportMerge() },
            onRestoreReplace = { viewModel.applyImportRestore() },
            onDismiss = { viewModel.clearImportPreview() }
        )
    }

    if (showResetDialog) {
        ResetSampleDialog(
            isBusy = isBusy,
            onConfirm = { viewModel.resetToSample() },
            onDismiss = { viewModel.setResetDialogVisible(false) }
        )
    }
}

@Composable
private fun StatChip(value: String, label: String) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.width(3.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ViewModeToggle(
    selected: ViewMode,
    onSelect: (ViewMode) -> Unit,
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(modifier = Modifier.padding(3.dp)) {
            ToggleSegment(
                label = stringResource(R.string.tab_tree),
                isSelected = selected == ViewMode.TREE,
                testTag = "toggle_tree_tab",
                onClick = { onSelect(ViewMode.TREE) }
            )
            ToggleSegment(
                label = stringResource(R.string.tab_album),
                isSelected = selected == ViewMode.ALBUM,
                testTag = "toggle_album_tab",
                onClick = { onSelect(ViewMode.ALBUM) }
            )
        }
    }
}

@Composable
private fun ToggleSegment(
    label: String,
    isSelected: Boolean,
    testTag: String,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.testTag(testTag)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
        )
    }
}

@Composable
private fun EmptyTreeState(
    onAddFirst: () -> Unit,
    onLoadSample: () -> Unit,
    onImportJson: () -> Unit,
    isBusy: Boolean,
) {
    val previewPainter = if (LocalInspectionMode.current) {
        painterResource(R.drawable.img_empty_tree_1798310686534)
    } else null

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 28.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        AsyncImage(
            model = R.drawable.img_empty_tree_1798310686534,
            contentDescription = stringResource(R.string.cd_empty_tree),
            placeholder = previewPainter,
            error = previewPainter,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 260.dp)
                .aspectRatio(4f / 3f)
        )
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = stringResource(R.string.empty_tree_title),
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.empty_tree_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 360.dp)
        )
        Spacer(modifier = Modifier.height(22.dp))
        Button(
            onClick = onAddFirst,
            enabled = !isBusy,
            contentPadding = PaddingValues(horizontal = 22.dp, vertical = 12.dp),
            modifier = Modifier.testTag("empty_add_member_button")
        ) {
            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text(stringResource(R.string.action_add_member))
        }
        Spacer(modifier = Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(
                onClick = onLoadSample,
                enabled = !isBusy,
                modifier = Modifier.testTag("empty_load_sample_button")
            ) {
                Icon(Icons.Rounded.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(stringResource(R.string.action_load_sample))
            }
            OutlinedButton(
                onClick = onImportJson,
                enabled = !isBusy,
                modifier = Modifier.testTag("empty_import_json_button")
            ) {
                Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(stringResource(R.string.action_import_json))
            }
        }
    }
}
