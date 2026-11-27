package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.ActionSafetyLevel
import com.example.domain.model.ConversationHistoryUiState
import com.example.domain.model.ConversationRecord
import com.example.domain.model.ConversationSourceChannel
import com.example.domain.model.HistoryRetentionPolicy
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.MidnightNavy
import com.example.ui.theme.StatusErrorCoral
import com.example.ui.theme.StatusReadyEmerald
import com.example.ui.theme.StatusWarningAmber
import com.example.ui.theme.VeltrixViolet
import java.util.Locale

private enum class HistoryChannelFilter(val label: String) {
    ALL("All"),
    VOICE("Voice"),
    TEXT("Text")
}

/**
 * Stage 5 — Dedicated Conversation History & Retention Screen.
 *
 * Strictly separated from Persistent AI Memory (`/users/{uid}/memories`).
 * Allows users to view previous synced conversations, filter by text or channel,
 * inspect full transcripts, delete individual items, clear all history, and manage
 * cross-device retention windows.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ConversationHistoryScreen(
    historyUiState: ConversationHistoryUiState,
    onUpdateRetentionPolicy: (HistoryRetentionPolicy) -> Unit,
    onDeleteConversation: (String) -> Unit,
    onClearAllConversations: () -> Unit,
    onDismissStatusMessages: () -> Unit,
    onBack: () -> Unit,
    onRetrySync: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var channelFilter by rememberSaveable { mutableStateOf(HistoryChannelFilter.ALL) }
    var expandedId by rememberSaveable { mutableStateOf<String?>(null) }
    var showClearAllDialog by rememberSaveable { mutableStateOf(false) }

    if (showClearAllDialog) {
        AlertDialog(
            onDismissRequest = { showClearAllDialog = false },
            title = {
                Text(
                    text = stringResource(R.string.history_clear_confirm_title),
                    style = MaterialTheme.typography.titleLarge
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.history_clear_confirm_body),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showClearAllDialog = false
                        onClearAllConversations()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = StatusErrorCoral,
                        contentColor = MidnightNavy
                    ),
                    modifier = Modifier.testTag("confirm_clear_all_history_button")
                ) {
                    Text(stringResource(R.string.history_clear_confirm_action))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showClearAllDialog = false },
                    modifier = Modifier.testTag("cancel_clear_all_history_button")
                ) {
                    Text(stringResource(R.string.auth_cancel))
                }
            },
            modifier = Modifier.testTag("clear_all_history_confirm_dialog")
        )
    }

    val filteredConversations = remember(historyUiState, searchQuery, channelFilter) {
        val records = (historyUiState as? ConversationHistoryUiState.Ready)?.conversations.orEmpty()
        val needle = searchQuery.trim().lowercase(Locale.ROOT)
        records.filter { record ->
            val matchesChannel = when (channelFilter) {
                HistoryChannelFilter.ALL -> true
                HistoryChannelFilter.VOICE -> record.resolvedChannel == ConversationSourceChannel.VOICE
                HistoryChannelFilter.TEXT -> record.resolvedChannel == ConversationSourceChannel.TEXT
            }
            val matchesQuery = needle.isEmpty() ||
                record.title.lowercase(Locale.ROOT).contains(needle) ||
                record.userPrompt.lowercase(Locale.ROOT).contains(needle) ||
                record.assistantResponse.lowercase(Locale.ROOT).contains(needle)
            matchesChannel && matchesQuery
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("conversation_history_screen"),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            ScreenTopHeader(
                title = stringResource(R.string.history_screen_title),
                subtitle = stringResource(R.string.history_screen_subtitle),
                onBack = onBack
            )
        }

        // Separation Banner: Conversation History vs Persistent AI Memory
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = VeltrixViolet.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, VeltrixViolet.copy(alpha = 0.4f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 640.dp)
                    .testTag("history_memory_separation_banner")
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Shield,
                        contentDescription = null,
                        tint = VeltrixViolet,
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .size(18.dp)
                    )
                    Text(
                        text = stringResource(R.string.history_separation_notice),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        when (historyUiState) {
            ConversationHistoryUiState.Loading -> {
                item {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 640.dp)
                            .testTag("history_loading_card"),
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
                                color = ElectricCyan
                            )
                            Text(
                                text = stringResource(R.string.history_loading_label),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            is ConversationHistoryUiState.Error -> {
                item {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 640.dp)
                            .testTag("history_error_card"),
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
                                    text = stringResource(R.string.history_error_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = StatusErrorCoral
                                )
                            }
                            Text(
                                text = historyUiState.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedButton(
                                onClick = onRetrySync,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.testTag("history_retry_button")
                            ) {
                                Text("Retry Sync")
                            }
                        }
                    }
                }
            }

            is ConversationHistoryUiState.Ready -> {
                val feedbackMsg = historyUiState.errorMessage ?: historyUiState.statusMessage
                if (feedbackMsg != null) {
                    item {
                        val isError = historyUiState.errorMessage != null
                        val accent = if (isError) StatusErrorCoral else StatusReadyEmerald
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = accent.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 640.dp)
                                .testTag("history_feedback_banner")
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
                                        contentDescription = "Dismiss history notice",
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // Retention Policy Card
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
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = if (historyUiState.retentionPolicy.cloudSyncEnabled) {
                                            Icons.Default.CloudDone
                                        } else {
                                            Icons.Default.CloudOff
                                        },
                                        contentDescription = null,
                                        tint = if (historyUiState.retentionPolicy.cloudSyncEnabled) {
                                            StatusReadyEmerald
                                        } else {
                                            StatusWarningAmber
                                        },
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = stringResource(R.string.history_retention_header),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = ElectricCyan
                                    )
                                }
                                Text(
                                    text = "${historyUiState.conversations.size} saved",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                HistoryRetentionPolicy.entries.forEach { policy ->
                                    FilterChip(
                                        selected = historyUiState.retentionPolicy == policy,
                                        onClick = { onUpdateRetentionPolicy(policy) },
                                        label = { Text(policy.label) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = ElectricCyan.copy(alpha = 0.2f),
                                            selectedLabelColor = ElectricCyan
                                        ),
                                        modifier = Modifier.testTag("history_retention_chip_${policy.name.lowercase()}")
                                    )
                                }
                            }

                            Text(
                                text = historyUiState.retentionPolicy.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            if (historyUiState.conversations.isNotEmpty()) {
                                OutlinedButton(
                                    onClick = { showClearAllDialog = true },
                                    enabled = !historyUiState.isMutating,
                                    shape = RoundedCornerShape(14.dp),
                                    border = BorderStroke(1.dp, StatusErrorCoral.copy(alpha = 0.55f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("history_clear_all_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.DeleteForever,
                                        contentDescription = null,
                                        tint = StatusErrorCoral,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = stringResource(R.string.history_clear_all_action),
                                        color = StatusErrorCoral
                                    )
                                }
                            }
                        }
                    }
                }

                // Search & Channel Filter Row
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
                                .testTag("history_search_input"),
                            placeholder = {
                                Text(stringResource(R.string.history_search_placeholder))
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Search,
                                    contentDescription = null,
                                    tint = ElectricCyan
                                )
                            },
                            trailingIcon = {
                                if (searchQuery.isNotEmpty()) {
                                    IconButton(onClick = { searchQuery = "" }) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "Clear search"
                                        )
                                    }
                                }
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = ElectricCyan,
                                unfocusedBorderColor = MaterialTheme.colorScheme.outline
                            )
                        )

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            HistoryChannelFilter.entries.forEach { filter ->
                                FilterChip(
                                    selected = channelFilter == filter,
                                    onClick = { channelFilter = filter },
                                    label = { Text(filter.label) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = VeltrixViolet.copy(alpha = 0.22f),
                                        selectedLabelColor = VeltrixViolet
                                    ),
                                    modifier = Modifier.testTag("history_channel_filter_${filter.name.lowercase()}")
                                )
                            }
                        }
                    }
                }

                val filtered = filteredConversations

                if (filtered.isEmpty()) {
                    item {
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 640.dp)
                                .testTag("history_empty_card"),
                            shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(26.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.History,
                                    contentDescription = null,
                                    tint = ElectricCyan,
                                    modifier = Modifier.size(36.dp)
                                )
                                Text(
                                    text = if (historyUiState.conversations.isEmpty()) {
                                        stringResource(R.string.history_empty_title)
                                    } else {
                                        stringResource(R.string.history_no_matches_title)
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = if (historyUiState.conversations.isEmpty()) {
                                        stringResource(R.string.history_empty_subtitle)
                                    } else {
                                        stringResource(R.string.history_no_matches_subtitle)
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
                        items = filtered,
                        key = { it.id }
                    ) { record ->
                        val isExpanded = expandedId == record.id
                        SyncedConversationCard(
                            record = record,
                            expanded = isExpanded,
                            onToggleExpand = {
                                expandedId = if (isExpanded) null else record.id
                            },
                            onDelete = { onDeleteConversation(record.id) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 640.dp)
                        )
                    }
                }
            }
        }

        item {
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SyncedConversationCard(
    record: ConversationRecord,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val safetyColor = when (record.resolvedSafetyLevel) {
        ActionSafetyLevel.LOW_RISK -> StatusReadyEmerald
        ActionSafetyLevel.REQUIRES_CONFIRMATION -> StatusWarningAmber
        ActionSafetyLevel.NEVER_AUTONOMOUS -> StatusErrorCoral
    }
    val channelIcon = if (record.resolvedChannel == ConversationSourceChannel.VOICE) {
        Icons.Default.GraphicEq
    } else {
        Icons.Default.Keyboard
    }

    Card(
        modifier = modifier
            .clickable(onClick = onToggleExpand)
            .testTag("history_item_${record.id}"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .background(ElectricCyan.copy(alpha = 0.14f), RoundedCornerShape(9.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = channelIcon,
                            contentDescription = record.resolvedChannel.label,
                            tint = ElectricCyan,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = record.title,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${record.formattedTimestampLabel()} • ${record.resolvedLanguage.label} • ${record.modeTag}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                IconButton(
                    onClick = onDelete,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("delete_conversation_${record.id}")
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = "Delete conversation ${record.title}",
                        tint = StatusErrorCoral
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(50),
                color = safetyColor.copy(alpha = 0.14f)
            ) {
                Text(
                    text = "${record.resolvedChannel.label} • ${record.resolvedSafetyLevel.title}",
                    style = MaterialTheme.typography.labelSmall,
                    color = safetyColor,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                )
            }

            Text(
                text = "You: ${record.userPrompt}",
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = if (expanded) Int.MAX_VALUE else 2,
                overflow = TextOverflow.Ellipsis
            )

            Text(
                text = "VELTRIX: ${record.assistantResponse}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (expanded) Int.MAX_VALUE else 3,
                overflow = TextOverflow.Ellipsis
            )

            Text(
                text = if (expanded) "Tap to collapse" else "Tap to view full conversation",
                style = MaterialTheme.typography.labelSmall,
                color = ElectricCyan
            )
        }
    }
}
