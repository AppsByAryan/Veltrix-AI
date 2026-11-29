package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import com.example.core.memory.MemoryManager
import com.example.data.memory.MemoryRepository
import com.example.data.user.UserRepository
import com.example.domain.model.AssistantLanguage
import com.example.domain.model.AuthenticatedUser
import com.example.domain.model.HistoryRetentionPolicy
import com.example.domain.model.MemoryCategory
import com.example.domain.model.MemoryItem
import com.example.domain.model.MemorySource
import com.example.domain.model.MemoryUiState
import com.example.domain.model.ResponseStyle
import com.example.domain.model.UserProfile
import com.example.ui.memory.MemoryViewModel
import com.example.ui.screens.MemoryManagementScreen
import com.example.ui.theme.VeltrixTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
class MemoryManagementStage6Test {

    @get:Rule
    val composeRule = createComposeRule()

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var fakeUserRepo: FakeStage6UserRepo
    private lateinit var fakeMemoryRepo: FakeStage6MemoryRepo

    private val user = AuthenticatedUser(
        uid = "uid-stage6-user",
        displayName = "Ananya Verma",
        email = "ananya@veltrix.test",
        photoUrl = null
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        fakeUserRepo = FakeStage6UserRepo(
            UserProfile(
                uid = user.uid,
                displayName = "Ananya Verma",
                memoryEnabled = true,
                memoryInitialized = true
            )
        )
        fakeMemoryRepo = FakeStage6MemoryRepo()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `addManualMemory saves when enabled and blocks new saves without deleting existing when paused`() = runTest {
        val manager = MemoryManager(fakeUserRepo, fakeMemoryRepo)
        val vm = MemoryViewModel(manager, fakeUserRepo, user)
        val job = launch { vm.uiState.collect() }
        advanceUntilIdle()

        vm.addManualMemory(
            category = MemoryCategory.PROJECT,
            content = "Building a solar-powered weather station for college",
            pinned = true
        )
        advanceUntilIdle()

        val readyAfterAdd = vm.uiState.value as MemoryUiState.Ready
        assertEquals(1, readyAfterAdd.memories.size)
        assertEquals("Building a solar-powered weather station for college", readyAfterAdd.memories.first().content)
        assertTrue(readyAfterAdd.memories.first().pinned)
        assertTrue(readyAfterAdd.statusMessage.orEmpty().contains("Saved new memory"))

        // Pause Memory -> existing memories stay intact, new manual saves refused
        vm.setMemoryEnabled(false)
        advanceUntilIdle()

        val readyPaused = vm.uiState.value as MemoryUiState.Ready
        assertFalse(readyPaused.memoryEnabled)
        assertEquals("Existing memory must remain preserved when Memory is turned off", 1, readyPaused.memories.size)

        vm.addManualMemory(
            category = MemoryCategory.PREFERENCE,
            content = "Prefer bullet-point study summaries",
            pinned = false
        )
        advanceUntilIdle()

        val readyAfterRefused = vm.uiState.value as MemoryUiState.Ready
        assertEquals(1, readyAfterRefused.memories.size)
        assertTrue(readyAfterRefused.errorMessage.orEmpty().contains("paused", ignoreCase = true))

        job.cancel()
    }

    @Test
    fun `editMemory updates content category pin and rejects sensitive credentials`() = runTest {
        val existing = MemoryItem(
            id = "mem-1",
            uid = user.uid,
            category = MemoryCategory.LEARNING.name,
            content = "Studying linear algebra",
            normalizedKey = "learning:studying_linear_algebra",
            source = MemorySource.CONVERSATION.name,
            confidence = 0.9,
            pinned = false
        )
        fakeMemoryRepo.seed(existing)

        val manager = MemoryManager(fakeUserRepo, fakeMemoryRepo)
        val vm = MemoryViewModel(manager, fakeUserRepo, user)
        val job = launch { vm.uiState.collect() }
        advanceUntilIdle()

        // Attempt to edit into a password -> blocked by MemorySafetyFilter
        vm.editMemory(
            existing = existing,
            newCategory = MemoryCategory.PERSONAL_FACT,
            newContent = "My bank password is SuperSecret123!",
            pinned = false
        )
        advanceUntilIdle()

        val afterBlocked = vm.uiState.value as MemoryUiState.Ready
        assertEquals("Studying linear algebra", afterBlocked.memories.first().content)
        assertNotNull("Expected safety rejection message", afterBlocked.errorMessage)

        // Valid edit -> confirmed in Supabase
        vm.editMemory(
            existing = existing,
            newCategory = MemoryCategory.EDUCATIONAL_GOAL,
            newContent = "Goal: Master linear algebra and eigenvalues by December",
            pinned = true
        )
        advanceUntilIdle()

        val afterValidEdit = vm.uiState.value as MemoryUiState.Ready
        val updated = afterValidEdit.memories.first()
        assertEquals(MemoryCategory.EDUCATIONAL_GOAL, updated.resolvedCategory)
        assertEquals("Goal: Master linear algebra and eigenvalues by December", updated.content)
        assertTrue(updated.pinned)
        assertTrue(afterValidEdit.statusMessage.orEmpty().contains("updated", ignoreCase = true))

        job.cancel()
    }

    @Test
    fun `togglePinMemory, deleteMemory, and clearAllMemories update repository cleanly`() = runTest {
        val m1 = MemoryItem(
            id = "mem-a",
            uid = user.uid,
            category = MemoryCategory.PREFERENCE.name,
            content = "Prefers concise technical explanations",
            normalizedKey = "preference:concise_technical",
            pinned = false
        )
        val m2 = MemoryItem(
            id = "mem-b",
            uid = user.uid,
            category = MemoryCategory.INTEREST.name,
            content = "Interested in orbital mechanics",
            normalizedKey = "interest:orbital_mechanics",
            pinned = false
        )
        fakeMemoryRepo.seed(m1)
        fakeMemoryRepo.seed(m2)

        val manager = MemoryManager(fakeUserRepo, fakeMemoryRepo)
        val vm = MemoryViewModel(manager, fakeUserRepo, user)
        val job = launch { vm.uiState.collect() }
        advanceUntilIdle()

        // Pin m1
        vm.togglePinMemory(m1)
        advanceUntilIdle()
        val pinnedItem = (vm.uiState.value as MemoryUiState.Ready).memories.first { it.id == "mem-a" }
        assertTrue(pinnedItem.pinned)

        // Delete m2 individually
        vm.deleteMemory("mem-b")
        advanceUntilIdle()
        val afterDelete = vm.uiState.value as MemoryUiState.Ready
        assertEquals(1, afterDelete.memories.size)
        assertEquals("mem-a", afterDelete.memories.first().id)

        // Clear all remaining memories
        vm.clearAllMemories()
        advanceUntilIdle()
        val afterClear = vm.uiState.value as MemoryUiState.Ready
        assertTrue(afterClear.memories.isEmpty())
        assertTrue(afterClear.statusMessage.orEmpty().contains("Cleared 1"))
        assertTrue(afterClear.statusMessage.orEmpty().contains("Conversation history was not affected"))

        job.cancel()
    }

    @Test
    fun `MemoryManagementScreen supports add, edit, pin, delete, clear all, toggle, and explainer`() {
        val sampleItems = listOf(
            MemoryItem(
                id = "m1",
                uid = user.uid,
                category = MemoryCategory.PROJECT.name,
                content = "Building an Android study planner app",
                normalizedKey = "project:study_planner",
                source = MemorySource.USER_EXPLICIT.name,
                pinned = true,
                updatedAt = System.currentTimeMillis()
            ),
            MemoryItem(
                id = "m2",
                uid = user.uid,
                category = MemoryCategory.PREFERENCE.name,
                content = "Prefers Hinglish explanations with examples",
                normalizedKey = "preference:hinglish_examples",
                source = MemorySource.CONVERSATION.name,
                pinned = false,
                updatedAt = System.currentTimeMillis()
            )
        )

        var toggledEnabledTo: Boolean? = null
        var addedTriple: Triple<MemoryCategory, String, Boolean>? = null
        var editedPair: Pair<String, String>? = null
        var toggledPinId: String? = null
        var deletedId: String? = null
        var clearedAll = false

        composeRule.setContent {
            VeltrixTheme(darkTheme = true) {
                MemoryManagementScreen(
                    memoryUiState = MemoryUiState.Ready(
                        memoryEnabled = true,
                        memoryInitialized = true,
                        memories = sampleItems
                    ),
                    onToggleMemoryEnabled = { toggledEnabledTo = it },
                    onRetryMemoryInit = {},
                    onAddMemory = { cat, content, pinned -> addedTriple = Triple(cat, content, pinned) },
                    onEditMemory = { existing, _, newContent, _ -> editedPair = existing.id to newContent },
                    onTogglePinMemory = { toggledPinId = it.id },
                    onDeleteMemory = { deletedId = it },
                    onClearAllMemories = { clearedAll = true },
                    onDismissStatusMessages = {},
                    onBack = {}
                )
            }
        }

        // 1. Status badge & Memory On/Off toggle
        composeRule.onNodeWithTag("memory_mgmt_status_badge").assertIsDisplayed()
        composeRule.onNodeWithTag("memory_mgmt_toggle_switch").performClick()
        assertEquals(false, toggledEnabledTo)

        // 2. Add Memory dialog flow
        composeRule.onNodeWithTag("memory_add_button").performClick()
        composeRule.onNodeWithTag("memory_editor_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("memory_editor_input").performTextInput("Preparing for GATE CS exam")
        composeRule.onNodeWithTag("memory_editor_cat_educational_goal")
            .performScrollTo()
            .performClick()
        composeRule.onNodeWithTag("memory_editor_pin_switch")
            .performScrollTo()
            .performClick()
        composeRule.onNodeWithTag("memory_editor_save_button").performClick()
        assertEquals(
            Triple(MemoryCategory.EDUCATIONAL_GOAL, "Preparing for GATE CS exam", true),
            addedTriple
        )

        // 3. Scroll to saved memory item, test Pin, Edit, Delete
        composeRule.onNodeWithTag("memory_management_screen")
            .performScrollToNode(hasTestTag("memory_item_m2"))
        composeRule.onNodeWithText("Prefers Hinglish explanations with examples").assertIsDisplayed()

        composeRule.onNodeWithTag("memory_pin_m2").performClick()
        assertEquals("m2", toggledPinId)

        composeRule.onNodeWithTag("memory_edit_m2").performClick()
        composeRule.onNodeWithTag("memory_editor_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("memory_editor_input").performTextClearance()
        composeRule.onNodeWithTag("memory_editor_input").performTextInput("Prefers short Hinglish summaries")
        composeRule.onNodeWithTag("memory_editor_save_button").performClick()
        assertEquals("m2" to "Prefers short Hinglish summaries", editedPair)

        composeRule.onNodeWithTag("memory_delete_m2").performClick()
        assertEquals("m2", deletedId)

        // 4. Scroll to How Memory Works explainer card
        composeRule.onNodeWithTag("memory_management_screen")
            .performScrollToNode(hasTestTag("memory_how_it_works_card"))
        composeRule.onNodeWithTag("memory_how_it_works_card").assertIsDisplayed()

        // 5. Scroll back up to Clear All button & confirm dialog
        composeRule.onNodeWithTag("memory_management_screen")
            .performScrollToNode(hasTestTag("memory_clear_all_button"))
        composeRule.onNodeWithTag("memory_clear_all_button").performClick()
        composeRule.onNodeWithTag("memory_clear_all_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("memory_confirm_clear_all_button").performClick()
        assertTrue(clearedAll)
    }

    @Test
    fun `MemoryManagementScreen disables Add Memory button when Memory is paused while preserving list`() {
        val sample = MemoryItem(
            id = "m-preserved",
            uid = user.uid,
            category = MemoryCategory.LEARNING.name,
            content = "Learning Jetpack Compose animations",
            normalizedKey = "learning:compose_animations"
        )

        composeRule.setContent {
            VeltrixTheme(darkTheme = true) {
                MemoryManagementScreen(
                    memoryUiState = MemoryUiState.Ready(
                        memoryEnabled = false,
                        memoryInitialized = true,
                        memories = listOf(sample)
                    ),
                    onToggleMemoryEnabled = {},
                    onRetryMemoryInit = {},
                    onAddMemory = { _, _, _ -> },
                    onEditMemory = { _, _, _, _ -> },
                    onTogglePinMemory = {},
                    onDeleteMemory = {},
                    onClearAllMemories = {},
                    onDismissStatusMessages = {},
                    onBack = {}
                )
            }
        }

        composeRule.onNodeWithTag("memory_add_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("memory_management_screen")
            .performScrollToNode(hasTestTag("memory_item_m-preserved"))
        composeRule.onNodeWithText("Learning Jetpack Compose animations").assertIsDisplayed()
    }

    private class FakeStage6UserRepo(initialProfile: UserProfile) : UserRepository {
        private val profileFlow = MutableStateFlow<UserProfile?>(initialProfile)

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
        ): Result<Unit> {
            val current = profileFlow.value ?: return Result.failure(IllegalStateException("Missing profile"))
            profileFlow.value = current.copy(
                memoryEnabled = memoryEnabled ?: current.memoryEnabled,
                memoryInitialized = memoryInitialized ?: current.memoryInitialized
            )
            return Result.success(Unit)
        }

        override suspend fun updateHistoryRetentionPolicy(
            userId: String,
            policy: HistoryRetentionPolicy
        ): Result<Unit> = Result.success(Unit)

        override suspend fun deleteUserProfile(userId: String): Result<Unit> = Result.success(Unit)
    }

    private class FakeStage6MemoryRepo : MemoryRepository {
        private val items = mutableListOf<MemoryItem>()
        private val stream = MutableStateFlow<List<MemoryItem>>(emptyList())
        private var nextId = 1

        fun seed(item: MemoryItem) {
            items.add(item)
            stream.value = items.toList()
        }

        override fun observeMemories(userId: String): Flow<List<MemoryItem>> = stream

        override suspend fun getMemoriesOnce(userId: String): Result<List<MemoryItem>> =
            Result.success(items.toList())

        override suspend fun createMemory(
            userId: String,
            category: MemoryCategory,
            content: String,
            normalizedKey: String,
            source: MemorySource,
            confidence: Double,
            pinned: Boolean,
            deterministicDocId: String?
        ): Result<MemoryItem> {
            val id = deterministicDocId ?: "mem_${nextId++}"
            val created = MemoryItem(
                id = id,
                uid = userId,
                category = category.name,
                content = content,
                normalizedKey = normalizedKey,
                source = source.name,
                confidence = confidence,
                pinned = pinned,
                createdAt = System.currentTimeMillis(),
                updatedAt = System.currentTimeMillis()
            )
            items.removeAll { it.id == id }
            items.add(0, created)
            stream.value = items.toList()
            return Result.success(created)
        }

        override suspend fun updateMemory(
            userId: String,
            memoryId: String,
            category: MemoryCategory,
            content: String,
            normalizedKey: String,
            confidence: Double?,
            pinned: Boolean?
        ): Result<Unit> {
            val index = items.indexOfFirst { it.id == memoryId }
            if (index < 0) return Result.failure(NoSuchElementException("Memory not found: $memoryId"))
            val existing = items[index]
            items[index] = existing.copy(
                category = category.name,
                content = content,
                normalizedKey = normalizedKey,
                confidence = confidence ?: existing.confidence,
                pinned = pinned ?: existing.pinned,
                updatedAt = System.currentTimeMillis()
            )
            stream.value = items.toList()
            return Result.success(Unit)
        }

        override suspend fun deleteMemory(userId: String, memoryId: String): Result<Unit> {
            items.removeAll { it.id == memoryId }
            stream.value = items.toList()
            return Result.success(Unit)
        }

        override suspend fun clearAllMemories(userId: String): Result<Int> {
            val count = items.size
            items.clear()
            stream.value = emptyList()
            return Result.success(count)
        }

        override suspend fun touchLastReferenced(userId: String, memoryIds: List<String>): Result<Unit> =
            Result.success(Unit)
    }
}
