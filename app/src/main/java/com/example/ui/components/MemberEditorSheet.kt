package com.example.ui.components

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddAPhoto
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ai.AiStreamState
import com.example.data.FamilyMember
import com.example.data.MemberLimits
import com.example.data.PhotoEncoder
import com.example.data.collectDescendantIds
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MemberEditorSheet(
    existingMember: FamilyMember?,
    initialParentId: String,
    allMembers: List<FamilyMember>,
    isBusy: Boolean,
    bioDraftState: AiStreamState,
    onDraftStory: (name: String, years: String, spouse: String, parentId: String, notes: String, onTextUpdate: (String) -> Unit) -> Unit,
    onDismiss: () -> Unit,
    onSave: (name: String, years: String, spouse: String, parentId: String, photoDataUrl: String, notes: String) -> Unit,
    onDelete: (FamilyMember) -> Unit,
    onAddChild: (parentMemberId: String) -> Unit,
    onPhotoError: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var name by remember(existingMember?.id) { mutableStateOf(existingMember?.name.orEmpty()) }
    var years by remember(existingMember?.id) { mutableStateOf(existingMember?.years.orEmpty()) }
    var spouse by remember(existingMember?.id) { mutableStateOf(existingMember?.spouse.orEmpty()) }
    var parentId by remember(existingMember?.id, initialParentId) {
        mutableStateOf(existingMember?.parentId ?: initialParentId)
    }
    var photoDataUrl by remember(existingMember?.id) { mutableStateOf(existingMember?.photoDataUrl.orEmpty()) }
    var notes by remember(existingMember?.id) { mutableStateOf(existingMember?.notes.orEmpty()) }

    var nameError by remember { mutableStateOf<String?>(null) }
    var parentExpanded by remember { mutableStateOf(false) }
    var isEncodingPhoto by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    val invalidParentIds = remember(existingMember?.id, allMembers) {
        if (existingMember == null) emptySet()
        else collectDescendantIds(existingMember.id, allMembers) + existingMember.id
    }
    val parentCandidates = remember(allMembers, invalidParentIds) {
        allMembers.filter { it.id !in invalidParentIds }
    }
    val selectedParentLabel = parentCandidates.firstOrNull { it.id == parentId }?.name
        ?: stringResource(R.string.parent_none_root)

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            isEncodingPhoto = true
            scope.launch {
                PhotoEncoder.encodeUriToDataUrl(context, uri)
                    .onSuccess { encoded -> photoDataUrl = encoded }
                    .onFailure { err -> onPhotoError(err.localizedMessage ?: "Failed to process selected photo.") }
                isEncodingPhoto = false
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp)
                .navigationBarsPadding(),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (existingMember == null) {
                        stringResource(R.string.action_add_member)
                    } else {
                        stringResource(R.string.action_edit_member)
                    },
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (existingMember != null) {
                    TextButton(
                        onClick = { onAddChild(existingMember.id) },
                        modifier = Modifier.testTag("editor_add_child_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PersonAdd,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.action_add_child))
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Portrait + Photo Picker Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                MemberAvatar(
                    name = name.ifBlank { "?" },
                    photoDataUrl = photoDataUrl,
                    size = 84.dp,
                    borderWidth = 3.dp
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(
                        onClick = {
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        enabled = !isEncodingPhoto && !isBusy,
                        modifier = Modifier.testTag("editor_upload_photo_button")
                    ) {
                        if (isEncodingPhoto) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.AddAPhoto,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.action_choose_photo))
                    }
                    if (photoDataUrl.isNotBlank()) {
                        TextButton(
                            onClick = { photoDataUrl = "" },
                            colors = ButtonDefaults.textButtonColors(
                                contentColor = MaterialTheme.colorScheme.error
                            ),
                            modifier = Modifier.testTag("editor_remove_photo_button")
                        ) {
                            Text(stringResource(R.string.action_remove_photo))
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            val nameRequiredMsg = stringResource(R.string.error_name_required)
            OutlinedTextField(
                value = name,
                onValueChange = {
                    if (it.length <= MemberLimits.MAX_NAME_LENGTH) {
                        name = it
                        nameError = null
                    }
                },
                label = { Text(stringResource(R.string.field_full_name)) },
                isError = nameError != null,
                supportingText = nameError?.let { msg -> { Text(msg) } },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("editor_name_input")
            )

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = years,
                    onValueChange = { if (it.length <= MemberLimits.MAX_YEARS_LENGTH) years = it },
                    label = { Text(stringResource(R.string.field_years)) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("editor_years_input")
                )
                OutlinedTextField(
                    value = spouse,
                    onValueChange = { if (it.length <= MemberLimits.MAX_SPOUSE_LENGTH) spouse = it },
                    label = { Text(stringResource(R.string.field_spouse)) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("editor_spouse_input")
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            ExposedDropdownMenuBox(
                expanded = parentExpanded,
                onExpandedChange = { parentExpanded = it },
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedTextField(
                    value = selectedParentLabel,
                    onValueChange = {},
                    readOnly = true,
                    label = { Text(stringResource(R.string.field_parent)) },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = parentExpanded) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                        .fillMaxWidth()
                        .testTag("editor_parent_dropdown")
                )
                ExposedDropdownMenu(
                    expanded = parentExpanded,
                    onDismissRequest = { parentExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.parent_none_root)) },
                        onClick = {
                            parentId = ""
                            parentExpanded = false
                        }
                    )
                    parentCandidates.forEach { candidate ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    if (candidate.years.isNotBlank()) "${candidate.name} (${candidate.years})"
                                    else candidate.name
                                )
                            },
                            onClick = {
                                parentId = candidate.id
                                parentExpanded = false
                            }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            val isDraftingStory = bioDraftState is AiStreamState.Loading || bioDraftState is AiStreamState.Streaming
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.field_notes),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TextButton(
                    onClick = {
                        onDraftStory(name, years, spouse, parentId, notes) { generated ->
                            notes = generated
                        }
                    },
                    enabled = !isDraftingStory && !isBusy,
                    modifier = Modifier.testTag("editor_draft_story_button")
                ) {
                    if (isDraftingStory) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.action_draft_story))
                }
            }

            if (bioDraftState is AiStreamState.Error) {
                Text(
                    text = bioDraftState.message,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
            }

            OutlinedTextField(
                value = notes,
                onValueChange = { if (it.length <= MemberLimits.MAX_NOTES_LENGTH) notes = it },
                placeholder = { Text("Memories, traditions, favorite moments…") },
                minLines = 3,
                maxLines = 5,
                supportingText = { Text("${notes.length} / ${MemberLimits.MAX_NOTES_LENGTH}") },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("editor_notes_input")
            )

            Spacer(modifier = Modifier.height(20.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (existingMember != null) {
                    TextButton(
                        onClick = { showDeleteConfirm = true },
                        enabled = !isBusy,
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        ),
                        modifier = Modifier.testTag("editor_delete_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(stringResource(R.string.action_delete))
                    }
                }
                Spacer(modifier = Modifier.weight(1f))
                TextButton(
                    onClick = onDismiss,
                    enabled = !isBusy,
                    modifier = Modifier.testTag("editor_cancel_button")
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
                Button(
                    onClick = {
                        if (name.trim().isEmpty()) {
                            nameError = nameRequiredMsg
                        } else {
                            onSave(name, years, spouse, parentId, photoDataUrl, notes)
                        }
                    },
                    enabled = !isBusy && !isEncodingPhoto,
                    modifier = Modifier.testTag("editor_save_button")
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text(stringResource(R.string.action_save))
                }
            }
        }
    }

    if (showDeleteConfirm && existingMember != null) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text(stringResource(R.string.confirm_delete_title)) },
            text = { Text(stringResource(R.string.confirm_delete_body, existingMember.name)) },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        onDelete(existingMember)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.testTag("confirm_delete_button")
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}
