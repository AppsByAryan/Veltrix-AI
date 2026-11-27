package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import com.example.data.conversations.ConversationRepository
import com.example.data.user.UserRepository
import com.example.domain.model.ActionSafetyLevel
import com.example.domain.model.AssistantLanguage
import com.example.domain.model.AuthenticatedUser
import com.example.domain.model.ConversationEntry
import com.example.domain.model.ConversationHistoryUiState
import com.example.domain.model.ConversationRecord
import com.example.domain.model.ConversationSourceChannel
import com.example.domain.model.HistoryRetentionPolicy
import com.example.domain.model.ResponseStyle
import com.example.domain.model.UserProfile
import com.example.ui.conversations.ConversationHistoryViewModel
import com.example.ui.screens.ConversationHistoryScreen
import com.example.ui.theme.VeltrixTheme
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FirebaseFirestoreException
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ConversationHistoryTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var fakeUserRepo: FakeHistoryUserRepo
    private lateinit var fakeConvRepo: FakeConversationRepo

    private val user = AuthenticatedUser(
        uid = "uid-stage5-user",
        displayName = "Rohan Mehta",
        email = "rohan@veltrix.test",
        photoUrl = null
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        fakeUserRepo = FakeHistoryUserRepo(
            UserProfile(
                uid = user.uid,
                displayName = "Rohan Mehta",
                historyRetentionPolicy = HistoryRetentionPolicy.DAYS_30.name
            )
        )
        fakeConvRepo = FakeConversationRepo()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `syncs completed conversations to cloud, deletes individually, and clears all cleanly`() = runTest {
        val vm = ConversationHistoryViewModel(fakeConvRepo, fakeUserRepo, user)
        val job = launch { vm.uiState.collect() }
        advanceUntilIdle()

        val turn1 = ConversationEntry(
            id = "local-1",
            title = "Gravity Explained",
            userPrompt = "Explain gravity simply",
            assistantResponse = "Gravity is the curvature of spacetime caused by mass.",
            timestampLabel = "10:00",
            language = AssistantLanguage.ENGLISH,
            safetyClassification = ActionSafetyLevel.LOW_RISK,
            modeTag = "Gemini 3.8"
        )
        val turn2 = ConversationEntry(
            id = "local-2",
            title = "Voice Physics Quiz",
            userPrompt = "Quiz me on optics",
            assistantResponse = "Question 1: What happens when light enters glass?",
            timestampLabel = "10:05",
            language = AssistantLanguage.HINGLISH,
            safetyClassification = ActionSafetyLevel.LOW_RISK,
            modeTag = "Gemini Voice"
        )

        vm.recordCompletedConversation(turn1, ConversationSourceChannel.TEXT)
        vm.recordCompletedConversation(turn2, ConversationSourceChannel.VOICE)
        advanceUntilIdle()

        val ready = vm.uiState.value as ConversationHistoryUiState.Ready
        assertEquals(2, ready.conversations.size)
        assertEquals(2, fakeConvRepo.stored.size)
        assertEquals(HistoryRetentionPolicy.DAYS_30, ready.retentionPolicy)

        // Delete individual conversation
        val firstId = ready.conversations.first().id
        vm.deleteConversation(firstId)
        advanceUntilIdle()
        assertEquals(1, (vm.uiState.value as ConversationHistoryUiState.Ready).conversations.size)

        // Clear all conversations
        vm.clearAllConversations()
        advanceUntilIdle()
        assertTrue((vm.uiState.value as ConversationHistoryUiState.Ready).conversations.isEmpty())
        assertTrue(fakeConvRepo.stored.isEmpty())

        job.cancel()
    }

    @Test
    fun `SESSION_ONLY retention keeps new conversations strictly in memory with zero cloud writes`() = runTest {
        fakeUserRepo.seed(
            UserProfile(
                uid = user.uid,
                displayName = "Rohan Mehta",
                historyRetentionPolicy = HistoryRetentionPolicy.SESSION_ONLY.name
            )
        )

        val vm = ConversationHistoryViewModel(fakeConvRepo, fakeUserRepo, user)
        val job = launch { vm.uiState.collect() }
        advanceUntilIdle()

        vm.recordCompletedConversation(
            entry = ConversationEntry(
                id = "ephemeral-1",
                title = "Quick calculation",
                userPrompt = "What is 17 times 23?",
                assistantResponse = "17 times 23 is 391.",
                timestampLabel = "11:15",
                language = AssistantLanguage.ENGLISH,
                safetyClassification = ActionSafetyLevel.LOW_RISK,
                modeTag = "Gemini 3.8"
            ),
            sourceChannel = ConversationSourceChannel.TEXT
        )
        advanceUntilIdle()

        val ready = vm.uiState.value as ConversationHistoryUiState.Ready
        assertEquals(HistoryRetentionPolicy.SESSION_ONLY, ready.retentionPolicy)
        assertEquals(1, ready.conversations.size)
        assertEquals("Zero cloud writes expected in SESSION_ONLY mode", 0, fakeConvRepo.saveCallCount)

        // Deleting a session-only conversation removes it without calling cloud delete
        vm.deleteConversation(ready.conversations.first().id)
        advanceUntilIdle()
        assertTrue((vm.uiState.value as ConversationHistoryUiState.Ready).conversations.isEmpty())

        job.cancel()
    }

    @Test
    fun `updating retention policy to DAYS_7 syncs profile and immediately prunes expired records`() = runTest {
        val nowMs = System.currentTimeMillis()
        val tenDaysAgo = Timestamp(Date(nowMs - 10L * 24L * 60L * 60L * 1000L))
        val oneDayAgo = Timestamp(Date(nowMs - 1L * 24L * 60L * 60L * 1000L))

        fakeConvRepo.seed(
            ConversationRecord(
                id = "old-10d",
                uid = user.uid,
                title = "Old 10-day chat",
                userPrompt = "Old question",
                assistantResponse = "Old reply",
                createdAt = tenDaysAgo,
                updatedAt = tenDaysAgo
            )
        )
        fakeConvRepo.seed(
            ConversationRecord(
                id = "fresh-1d",
                uid = user.uid,
                title = "Fresh 1-day chat",
                userPrompt = "Fresh question",
                assistantResponse = "Fresh reply",
                createdAt = oneDayAgo,
                updatedAt = oneDayAgo
            )
        )

        val vm = ConversationHistoryViewModel(fakeConvRepo, fakeUserRepo, user)
        val job = launch { vm.uiState.collect() }
        advanceUntilIdle()

        // Initially DAYS_30 keeps both 10d and 1d chats
        assertEquals(2, (vm.uiState.value as ConversationHistoryUiState.Ready).conversations.size)

        // Switch retention to DAYS_7 -> prunes old-10d immediately!
        vm.updateRetentionPolicy(HistoryRetentionPolicy.DAYS_7)
        advanceUntilIdle()

        val updated = vm.uiState.value as ConversationHistoryUiState.Ready
        assertEquals(HistoryRetentionPolicy.DAYS_7, updated.retentionPolicy)
        assertEquals(1, updated.conversations.size)
        assertEquals("fresh-1d", updated.conversations.first().id)
        assertTrue(updated.statusMessage.orEmpty().contains("Pruned 1"))

        // Account deletion cleanup clears remaining conversations
        val cleared = vm.deleteAllConversationsForAccountDeletion().getOrThrow()
        assertEquals(1, cleared)
        assertTrue(fakeConvRepo.stored.isEmpty())

        job.cancel()
    }

    @Test
    fun `two-tier Flow error unwrapping converts Firestore permission errors into Error UI state`() = runTest {
        fakeConvRepo.streamError = CancellationException("Denied by rules").apply {
            initCause(
                FirebaseFirestoreException(
                    "Missing or insufficient permissions.",
                    FirebaseFirestoreException.Code.PERMISSION_DENIED
                )
            )
        }

        val vm = ConversationHistoryViewModel(fakeConvRepo, fakeUserRepo, user)
        val job = launch { vm.uiState.collect() }
        advanceUntilIdle()

        val state = vm.uiState.value
        assertTrue("Expected Error state, got $state", state is ConversationHistoryUiState.Error)
        assertTrue((state as ConversationHistoryUiState.Error).message.contains("security rules", ignoreCase = true))

        job.cancel()
    }

    @Test
    fun `ConversationHistoryScreen renders separation banner, filters by channel, deletes item, and confirms clear all`() {
        val sampleRecords = listOf(
            ConversationRecord(
                id = "c1",
                uid = user.uid,
                title = "Solar Rover Plan",
                userPrompt = "Help plan my solar rover",
                assistantResponse = "Start with power budget and motor torque.",
                sourceChannel = ConversationSourceChannel.VOICE.name,
                modeTag = "Gemini Voice"
            ),
            ConversationRecord(
                id = "c2",
                uid = user.uid,
                title = "Kotlin Coroutines",
                userPrompt = "Explain StateFlow vs SharedFlow",
                assistantResponse = "StateFlow holds latest state; SharedFlow broadcasts events.",
                sourceChannel = ConversationSourceChannel.TEXT.name,
                modeTag = "Gemini 3.8"
            )
        )

        var deletedId: String? = null
        var clearedAll = false
        var selectedPolicy: HistoryRetentionPolicy? = null

        composeRule.setContent {
            VeltrixTheme(darkTheme = true) {
                ConversationHistoryScreen(
                    historyUiState = ConversationHistoryUiState.Ready(
                        conversations = sampleRecords,
                        retentionPolicy = HistoryRetentionPolicy.DAYS_30
                    ),
                    onUpdateRetentionPolicy = { selectedPolicy = it },
                    onDeleteConversation = { deletedId = it },
                    onClearAllConversations = { clearedAll = true },
                    onDismissStatusMessages = {},
                    onBack = {}
                )
            }
        }

        composeRule.onNodeWithTag("history_memory_separation_banner").assertIsDisplayed()

        // Switch retention policy chip
        composeRule.onNodeWithTag("conversation_history_screen")
            .performScrollToNode(hasTestTag("history_retention_chip_days_7"))
        composeRule.onNodeWithTag("history_retention_chip_days_7").performClick()
        assertEquals(HistoryRetentionPolicy.DAYS_7, selectedPolicy)

        // Verify both items appear in the LazyColumn
        composeRule.onNodeWithTag("conversation_history_screen")
            .performScrollToNode(hasTestTag("history_item_c1"))
        composeRule.onNodeWithText("Solar Rover Plan").assertIsDisplayed()
        composeRule.onNodeWithTag("conversation_history_screen")
            .performScrollToNode(hasTestTag("history_item_c2"))
        composeRule.onNodeWithText("Kotlin Coroutines").assertIsDisplayed()

        // Filter to Voice only
        composeRule.onNodeWithTag("conversation_history_screen")
            .performScrollToNode(hasTestTag("history_channel_filter_voice"))
        composeRule.onNodeWithTag("history_channel_filter_voice").performClick()
        composeRule.onNodeWithTag("conversation_history_screen")
            .performScrollToNode(hasTestTag("history_item_c1"))
        composeRule.onNodeWithText("Solar Rover Plan").assertIsDisplayed()

        // Delete individual conversation
        composeRule.onNodeWithTag("delete_conversation_c1").performClick()
        assertEquals("c1", deletedId)

        // Open & confirm Clear All dialog
        composeRule.onNodeWithTag("conversation_history_screen")
            .performScrollToNode(hasTestTag("history_clear_all_button"))
        composeRule.onNodeWithTag("history_clear_all_button").performClick()
        composeRule.onNodeWithTag("clear_all_history_confirm_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("confirm_clear_all_history_button").performClick()
        assertTrue(clearedAll)
    }

    private class FakeHistoryUserRepo(initialProfile: UserProfile) : UserRepository {
        private val profileFlow = MutableStateFlow<UserProfile?>(initialProfile)

        fun seed(profile: UserProfile) {
            profileFlow.value = profile
        }

        override fun observeUserProfile(userId: String): Flow<UserProfile?> = profileFlow

        override suspend fun ensureUserProfile(
            user: AuthenticatedUser,
            defaultLanguage: AssistantLanguage,
            defaultEducationMode: Boolean,
            defaultSchoolMode: Boolean
        ): Result<UserProfile> = Result.success(profileFlow.value!!)

        override suspend fun updateDisplayName(userId: String, displayName: String): Result<Unit> =
            Result.success(Unit)

        override suspend fun updateAssistantPreferences(
            userId: String,
            preferredLanguage: AssistantLanguage?,
            responseStyle: ResponseStyle?,
            educationModeEnabled: Boolean?,
            schoolModeRestricted: Boolean?
        ): Result<Unit> = Result.success(Unit)

        override suspend fun updateMemorySettings(
            userId: String,
            memoryEnabled: Boolean?,
            memoryInitialized: Boolean?
        ): Result<Unit> = Result.success(Unit)

        override suspend fun updateHistoryRetentionPolicy(
            userId: String,
            policy: HistoryRetentionPolicy
        ): Result<Unit> {
            val current = profileFlow.value ?: return Result.failure(IllegalStateException("Missing profile"))
            profileFlow.value = current.copy(historyRetentionPolicy = policy.name)
            return Result.success(Unit)
        }

        override suspend fun deleteUserProfile(userId: String): Result<Unit> = Result.success(Unit)
    }

    private class FakeConversationRepo : ConversationRepository {
        val stored = mutableListOf<ConversationRecord>()
        private val stream = MutableStateFlow<List<ConversationRecord>>(emptyList())
        private var nextId = 1
        var saveCallCount = 0
        var streamError: Throwable? = null

        fun seed(record: ConversationRecord) {
            stored.add(record)
            stream.value = stored.toList()
        }

        override fun observeConversations(userId: String, limit: Long): Flow<List<ConversationRecord>> {
            val err = streamError
            if (err != null) return flow { throw err }
            return stream
        }

        override suspend fun saveConversation(
            userId: String,
            title: String,
            userPrompt: String,
            assistantResponse: String,
            language: AssistantLanguage,
            safetyClassification: ActionSafetyLevel,
            modeTag: String,
            sourceChannel: ConversationSourceChannel
        ): Result<ConversationRecord> {
            saveCallCount++
            val now = Timestamp.now()
            val record = ConversationRecord(
                id = "cloud_conv_${nextId++}",
                uid = userId,
                title = title,
                userPrompt = userPrompt,
                assistantResponse = assistantResponse,
                language = language.name,
                safetyClassification = safetyClassification.name,
                modeTag = modeTag,
                sourceChannel = sourceChannel.name,
                createdAt = now,
                updatedAt = now
            )
            stored.add(0, record)
            stream.value = stored.toList()
            return Result.success(record)
        }

        override suspend fun deleteConversation(userId: String, conversationId: String): Result<Unit> {
            stored.removeAll { it.id == conversationId }
            stream.value = stored.toList()
            return Result.success(Unit)
        }

        override suspend fun clearAllConversations(userId: String): Result<Int> {
            val count = stored.size
            stored.clear()
            stream.value = emptyList()
            return Result.success(count)
        }

        override suspend fun pruneOlderThanDays(
            userId: String,
            retentionDays: Int,
            nowEpochMillis: Long
        ): Result<Int> {
            val cutoffMillis = nowEpochMillis - retentionDays.toLong() * 24L * 60L * 60L * 1000L
            val before = stored.size
            stored.removeAll { record ->
                val createdMs = record.createdAt?.toDate()?.time ?: nowEpochMillis
                createdMs < cutoffMillis
            }
            val removed = before - stored.size
            stream.value = stored.toList()
            return Result.success(removed)
        }
    }
}
