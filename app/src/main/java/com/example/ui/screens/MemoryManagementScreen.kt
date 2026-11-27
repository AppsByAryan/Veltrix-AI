package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.MemoryCategory
import com.example.domain.model.MemoryConstraints
import com.example.domain.model.MemoryItem
import com.example.domain.model.MemoryUiState
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.MidnightNavy
import com.example.ui.theme.StatusErrorCoral
import com.example.ui.theme.StatusReadyEmerald
import com.example.ui.theme.StatusWarningAmber
import com.example.ui.theme.VeltrixViolet
import java.util.Locale

private const val FILTER_ALL = "ALL"
private const val FILTER_PINNED = "PINNED"

/**
 * Stage 6 — Dedicated AI Memory Management Screen.
 *
 * Provides complete user control over persistent AI memory:
 * - Memory On/Off toggle (pauses new creation & retrieval without deleting saved memories)
 * - View, search, and filter all saved memories
 * - Add new explicit memory (respects Memory On/Off and sensitive-data guard)
 * - Edit saved memory content, category, and priority pin
 * - Delete individual memories
 * - Clear all memories with explicit confirmation
 * - Transparent explanation of how VELTRIX memory works & what is never stored
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MemoryManagementScreen(
    memoryUiState: MemoryUiState,
    onToggleMemoryEnabled: (Boolean) -> Unit,
    onRetryMemoryInit: () -> Unit,
    onAddMemory: (category: MemoryCategory, content: String, pinned: Boolean) -> Unit,
    onEditMemory: (existing: MemoryItem, newCategory: MemoryCategory, newContent: String, pinned: Boolean) -> Unit,
    onTogglePinMemory: (MemoryItem) -> Unit,
    onDeleteMemory: (String) -> Unit,
    onClearAllMemories: () -> Unit,
    onDismissStatusMessages: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedFilter by rememberSaveable { mutableStateOf(FILTER_ALL) }
    var showClearAllDialog by rememberSaveable { mutableStateOf(false) }
    var showAddDialog by rememberSaveable { mutableStateOf(false) }
    var editingMemory by remember { mutableStateOf<MemoryItem?>(null) }

    val filteredMemories = remember(memoryUiState, searchQuery, selectedFilter) {
        val items = (memoryUiState as? MemoryUiState.Ready)?.memories.orEmpty()
        val needle = searchQuery.trim().lowercase(Locale.ROOT)
        items
            .filter { item ->
                val matchesFilter = when (selectedFilter) {
                    FILTER_ALL -> true
                    FILTER_PINNED -> item.pinned
                    else -> item.resolvedCategory.name == selectedFilter
                }
                val matchesSearch = needle.isEmpty() ||
                    item.content.lowercase(Locale.ROOT).contains(needle) ||
                    item.resolvedCategory.label.lowercase(Locale.ROOT).contains(needle)
                matchesFilter && matchesSearch
            }
            .sortedWith(
                compareByDescending<MemoryItem> { it.pinned }
                    .thenByDescending { it.updatedAt?.seconds ?: 0L }
            )
    }

    if (showClearAllDialog) {
        AlertDialog(
            onDismissRequest = { showClearAllDialog = false },
            title = {
                Text(
                    text = stringResource(R.string.memory_clear_all_title),
                    style = MaterialTheme.typography.titleLarge
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.memory_clear_all_body),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showClearAllDialog = false
                        onClearAllMemories()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = StatusErrorCoral,
                        contentColor = MidnightNavy
                    ),
                    modifier = Modifier.testTag("memory_confirm_clear_all_button")
                ) {
                    Text(stringResource(R.string.memory_clear_all_confirm_action))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showClearAllDialog = false },
                    modifier = Modifier.testTag("memory_cancel_clear_all_button")
                ) {
                    Text(stringResource(R.string.auth_cancel))
                }
            },
            modifier = Modifier.testTag("memory_clear_all_dialog")
        )
    }

    if (showAddDialog) {
        MemoryEditorDialog(
            title = stringResource(R.string.memory_add_dialog_title),
            initialContent = "",
            initialCategory = MemoryCategory.PREFERENCE,
            initialPinned = false,
            confirmLabel = stringResource(R.string.memory_save_action),
            onDismiss = { showAddDialog = false },
            onConfirm = { category, content, pinned ->
                showAddDialog = false
                onAddMemory(category, content, pinned)
            }
        )
    }

    editingMemory?.let { itemToEdit ->
        MemoryEditorDialog(
            title = stringResource(R.string.memory_edit_dialog_title),
            initialContent = itemToEdit.content,
            initialCategory = itemToEdit.resolvedCategory,
            initialPinned = itemToEdit.pinned,
            confirmLabel = stringResource(R.string.memory_update_action),
            onDismiss = { editingMemory = null },
            onConfirm = { category, content, pinned ->
                editingMemory = null
                onEditMemory(itemToEdit, category, content, pinned)
            }
        )
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("memory_management_screen"),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            ScreenTopHeader(
                title = stringResource(R.string.memory_mgmt_title),
                subtitle = stringResource(R.string.memory_mgmt_subtitle),
                onBack = onBack
            )
        }

        when (memoryUiState) {
            MemoryUiState.Loading -> {
                item {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 640.dp)
                            .testTag("memory_mgmt_loading_card"),
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = VeltrixViolet
                            )
                            Text(
                                text = stringResource(R.string.memory_syncing_label),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            is MemoryUiState.Error -> {
                item {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 640.dp)
                            .testTag("memory_mgmt_error_card"),
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CloudOff,
                                    contentDescription = null,
                                    tint = StatusErrorCoral
                                )
                                Text(
                                    text = stringResource(R.string.memory_mgmt_error_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = StatusErrorCoral
                                )
                            }
                            Text(
                                text = memoryUiState.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedButton(
                                onClick = onRetryMemoryInit,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.testTag("memory_mgmt_retry_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(stringResource(R.string.profile_retry_sync))
                            }
                        }
                    }
                }
            }

            is MemoryUiState.Ready -> {
                val feedbackMsg = memoryUiState.errorMessage ?: memoryUiState.statusMessage
                if (feedbackMsg != null) {
                    item {
                        val isError = memoryUiState.errorMessage != null
                        val accent = if (isError) StatusErrorCoral else StatusReadyEmerald
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = accent.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 640.dp)
                                .testTag("memory_mgmt_feedback_banner")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = feedbackMsg,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = onDismissStatusMessages,
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Dismiss memory status message",
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // 1. Memory On/Off Master Control + Add / Clear All Controls
                item {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 640.dp),
                        shape = RoundedCornerShape(22.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            val statusAccent = if (memoryUiState.memoryEnabled) StatusReadyEmerald else StatusWarningAmber
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = statusAccent.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, statusAccent.copy(alpha = 0.42f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("memory_mgmt_status_badge")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.CloudDone,
                                        contentDescription = null,
                                        tint = statusAccent,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = if (memoryUiState.memoryEnabled) {
                                            "Memory Active & Synced • ${memoryUiState.memories.size} saved"
                                        } else {
                                            "Memory Paused • ${memoryUiState.memories.size} saved memories preserved"
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = statusAccent
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = stringResource(R.string.memory_toggle_title),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = stringResource(R.string.memory_toggle_subtitle),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = memoryUiState.memoryEnabled,
                                    onCheckedChange = onToggleMemoryEnabled,
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = ElectricCyan,
                                        checkedTrackColor = ElectricCyan.copy(alpha = 0.28f)
                                    ),
                                    modifier = Modifier.testTag("memory_mgmt_toggle_switch")
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Button(
                                    onClick = { showAddDialog = true },
                                    enabled = memoryUiState.memoryEnabled && !memoryUiState.isWorking,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = ElectricCyan,
                                        contentColor = MidnightNavy
                                    ),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("memory_add_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Add,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(stringResource(R.string.memory_add_action))
                                }

                                OutlinedButton(
                                    onClick = { showClearAllDialog = true },
                                    enabled = memoryUiState.memories.isNotEmpty() && !memoryUiState.isWorking,
                                    shape = RoundedCornerShape(14.dp),
                                    border = BorderStroke(1.dp, StatusErrorCoral.copy(alpha = 0.55f)),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("memory_clear_all_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.DeleteForever,
                                        contentDescription = null,
                                        tint = StatusErrorCoral,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = stringResource(R.string.memory_clear_all_action),
                                        color = StatusErrorCoral
                                    )
                                }
                            }
                        }
                    }
                }

                // 2. Search & Category Filters
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 640.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("memory_search_input"),
                            placeholder = {
                                Text(stringResource(R.string.memory_search_placeholder))
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Search,
                                    contentDescription = null,
                                    tint = VeltrixViolet
                                )
                            },
                            trailingIcon = {
                                if (searchQuery.isNotEmpty()) {
                                    IconButton(onClick = { searchQuery = "" }) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "Clear memory search"
                                        )
                                    }
                                }
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = VeltrixViolet,
                                unfocusedBorderColor = MaterialTheme.colorScheme.outline
                            )
                        )

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FilterChip(
                                selected = selectedFilter == FILTER_ALL,
                                onClick = { selectedFilter = FILTER_ALL },
                                label = { Text("All (${memoryUiState.memories.size})") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = ElectricCyan.copy(alpha = 0.2f),
                                    selectedLabelColor = ElectricCyan
                                ),
                                modifier = Modifier.testTag("memory_filter_all")
                            )
                            val pinnedCount = memoryUiState.memories.count { it.pinned }
                            FilterChip(
                                selected = selectedFilter == FILTER_PINNED,
                                onClick = { selectedFilter = FILTER_PINNED },
                                label = { Text("Pinned ($pinnedCount)") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = VeltrixViolet.copy(alpha = 0.22f),
                                    selectedLabelColor = VeltrixViolet
                                ),
                                modifier = Modifier.testTag("memory_filter_pinned")
                            )
                            MemoryCategory.entries.forEach { category ->
                                FilterChip(
                                    selected = selectedFilter == category.name,
                                    onClick = { selectedFilter = category.name },
                                    label = { Text(category.label) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = VeltrixViolet.copy(alpha = 0.22f),
                                        selectedLabelColor = VeltrixViolet
                                    ),
                                    modifier = Modifier.testTag("memory_filter_${category.name.lowercase()}")
                                )
                            }
                        }
                    }
                }

                // 3. Saved Memories List or Empty State
                if (filteredMemories.isEmpty()) {
                    item {
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 640.dp)
                                .testTag("memory_empty_card"),
                            shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AutoAwesome,
                                    contentDescription = null,
                                    tint = VeltrixViolet,
                                    modifier = Modifier.size(34.dp)
                                )
                                Text(
                                    text = if (memoryUiState.memories.isEmpty()) {
                                        stringResource(R.string.memory_empty_title)
                                    } else {
                                        stringResource(R.string.memory_no_matches_title)
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = if (memoryUiState.memories.isEmpty()) {
                                        stringResource(R.string.memory_empty_subtitle)
                                    } else {
                                        stringResource(R.string.memory_no_matches_subtitle)
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                } else {
                    items(
                        items = filteredMemories,
                        key = { it.id }
                    ) { item ->
                        MemoryRecordCard(
                            item = item,
                            isWorking = memoryUiState.isWorking,
                            onTogglePin = { onTogglePinMemory(item) },
                            onEdit = { editingMemory = item },
                            onDelete = { onDeleteMemory(item.id) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 640.dp)
                        )
                    }
                }
            }
        }

        // 4. How VELTRIX AI Memory Works (Always Visible Transparent Explainer)
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 640.dp)
                    .testTag("memory_how_it_works_card"),
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = null,
                            tint = ElectricCyan,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = stringResource(R.string.memory_how_it_works_title),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    ExplainerRow(
                        title = "What VELTRIX remembers",
                        body = "Preferences, language & response style, interests, learning habits, educational goals, ongoing projects, and non-sensitive facts you share."
                    )
                    ExplainerRow(
                        title = "What VELTRIX never stores",
                        body = "Passwords, PINs, OTPs, API keys, bank/card numbers, government IDs, and routine one-off messages are automatically excluded."
                    )
                    ExplainerRow(
                        title = "Turning Memory Off",
                        body = "Pausing Memory immediately stops new memory saves and prevents saved memories from being sent to Gemini, without deleting your existing memories."
                    )
                    ExplainerRow(
                        title = "Separate from Conversation History",
                        body = "Persistent AI memories live independently from your synced conversation logs. Clearing conversations never erases your memories, and clearing memories never erases your chats."
                    )
                }
            }
        }

        item {
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun ExplainerRow(
    title: String,
    body: String
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Shield,
                contentDescription = null,
                tint = VeltrixViolet,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(16.dp)
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun MemoryRecordCard(
    item: MemoryItem,
    isWorking: Boolean,
    onTogglePin: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.testTag("memory_item_${item.id}"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = if (item.pinned) BorderStroke(1.dp, VeltrixViolet.copy(alpha = 0.55f)) else null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = ElectricCyan.copy(alpha = 0.14f)
                    ) {
                        Text(
                            text = item.resolvedCategory.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = ElectricCyan,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                    if (item.pinned) {
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = VeltrixViolet.copy(alpha = 0.18f)
                        ) {
                            Text(
                                text = "Pinned",
                                style = MaterialTheme.typography.labelSmall,
                                color = VeltrixViolet,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                Text(
                    text = item.resolvedSource.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Text(
                text = item.content,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onTogglePin,
                    enabled = !isWorking,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("memory_pin_${item.id}")
                ) {
                    Icon(
                        imageVector = if (item.pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                        contentDescription = if (item.pinned) "Unpin memory" else "Pin memory",
                        tint = if (item.pinned) VeltrixViolet else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                IconButton(
                    onClick = onEdit,
                    enabled = !isWorking,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("memory_edit_${item.id}")
                ) {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = "Edit memory",
                        tint = ElectricCyan
                    )
                }

                IconButton(
                    onClick = onDelete,
                    enabled = !isWorking,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("memory_delete_${item.id}")
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = "Delete memory",
                        tint = StatusErrorCoral
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MemoryEditorDialog(
    title: String,
    initialContent: String,
    initialCategory: MemoryCategory,
    initialPinned: Boolean,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (MemoryCategory, String, Boolean) -> Unit
) {
    var content by rememberSaveable(initialContent) { mutableStateOf(initialContent) }
    var category by rememberSaveable(initialCategory) { mutableStateOf(initialCategory) }
    var pinned by rememberSaveable(initialPinned) { mutableStateOf(initialPinned) }

    val trimmedLength = content.trim().length
    val isValidLength = trimmedLength in MemoryConstraints.MIN_CONTENT_LENGTH..MemoryConstraints.MAX_CONTENT_LENGTH

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = content,
                    onValueChange = { next ->
                        if (next.length <= MemoryConstraints.MAX_CONTENT_LENGTH) {
                            content = next
                        }
                    },
                    label = { Text(stringResource(R.string.memory_editor_field_label)) },
                    supportingText = {
                        Text("$trimmedLength/${MemoryConstraints.MAX_CONTENT_LENGTH} • Passwords, OTPs & financial details are blocked")
                    },
                    minLines = 2,
                    maxLines = 4,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("memory_editor_input")
                )

                Text(
                    text = "Category",
                    style = MaterialTheme.typography.labelMedium,
                    color = ElectricCyan
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    MemoryCategory.entries.forEach { cat ->
                        FilterChip(
                            selected = category == cat,
                            onClick = { category = cat },
                            label = { Text(cat.label, style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.testTag("memory_editor_cat_${cat.name.lowercase()}")
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Pin for priority retrieval",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Switch(
                        checked = pinned,
                        onCheckedChange = { pinned = it },
                        modifier = Modifier.testTag("memory_editor_pin_switch")
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(category, content, pinned) },
                enabled = isValidLength,
                colors = ButtonDefaults.buttonColors(
                    containerColor = ElectricCyan,
                    contentColor = MidnightNavy
                ),
                modifier = Modifier.testTag("memory_editor_save_button")
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("memory_editor_cancel_button")
            ) {
                Text(stringResource(R.string.auth_cancel))
            }
        },
        modifier = Modifier.testTag("memory_editor_dialog")
    )
}
