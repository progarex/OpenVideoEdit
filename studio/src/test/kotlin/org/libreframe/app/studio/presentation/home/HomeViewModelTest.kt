package org.libreframe.app.studio.presentation.home

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.libreframe.app.studio.domain.model.AspectRatio
import org.libreframe.app.studio.domain.port.DuplicateResult
import org.libreframe.app.studio.domain.port.LibraryResult
import org.libreframe.app.studio.domain.port.ProjectEntryState
import org.libreframe.app.studio.domain.port.ProjectLibrary
import org.libreframe.app.studio.domain.port.ProjectStore
import org.libreframe.app.studio.domain.port.ProjectSummary
import org.libreframe.app.studio.presentation.MainDispatcherRule

private const val NOW = 1_750_000_000_000L

/** In-memory library: summaries keyed by id, with switchable failures. */
private class FakeLibrary : ProjectLibrary {
    val entries = linkedMapOf<String, ProjectSummary>()
    var renameFailure: String? = null
    var deleteFailure: String? = null
    var listFails = false
    var listCalls = 0
    private var next = 0

    fun add(id: String, name: String, updatedAtMs: Long = NOW, state: ProjectEntryState = ProjectEntryState.READY) {
        entries[id] = ProjectSummary(id, state, name, updatedAtMs, updatedAtMs, 5_000_000L, 1, AspectRatio.R16_9, null)
    }

    override fun newProjectId(): String = "new-${++next}"

    override fun store(id: String): ProjectStore = error("the home never opens a store")

    override suspend fun list(): List<ProjectSummary> {
        listCalls++
        if (listFails) throw IllegalStateException("disk gone")
        return entries.values.sortedByDescending { it.updatedAtMs }
    }

    override suspend fun rename(id: String, name: String): LibraryResult {
        renameFailure?.let { return LibraryResult.Failed(it) }
        val entry = entries[id] ?: return LibraryResult.NotFound
        entries[id] = entry.copy(name = name.trim())
        return LibraryResult.Ok
    }

    override suspend fun duplicate(id: String): DuplicateResult {
        val entry = entries[id] ?: return DuplicateResult.NotFound
        val copyId = "copy-${++next}"
        entries[copyId] = entry.copy(id = copyId, name = "${entry.name} (copy)", updatedAtMs = entry.updatedAtMs + 1)
        return DuplicateResult.Ok(copyId)
    }

    override suspend fun delete(id: String): LibraryResult {
        deleteFailure?.let { return LibraryResult.Failed(it) }
        return if (entries.remove(id) != null) LibraryResult.Ok else LibraryResult.NotFound
    }

    override suspend fun referencedSources(): Set<String> = emptySet()
}

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {
    @get:Rule
    val mainRule = MainDispatcherRule()

    private val library = FakeLibrary()
    private var prunes = 0

    private class Home(val vm: HomeViewModel, val effects: MutableList<HomeEffect>, private val scope: TestScope) {
        val state: HomeUiState get() = vm.state.value
        val titles: List<String> get() = state.projects.map { it.title }
        fun send(intent: HomeIntent) {
            vm.onIntent(intent)
            scope.runCurrent()
        }
        fun messages() = effects.filterIsInstance<HomeEffect.Message>().map { it.text }
    }

    private fun homeTest(body: suspend Home.() -> Unit) = runTest(mainRule.dispatcher) {
        val vm = HomeViewModel(library, clock = { NOW }, pruneRecordings = { prunes++ })
        val effects = mutableListOf<HomeEffect>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.effects.collect { effects += it } }
        val home = Home(vm, effects, this)
        home.send(HomeIntent.Refresh)
        home.body()
    }

    @Test
    fun `the list is read on refresh, newest first`() {
        library.add("old", "Old trip", updatedAtMs = NOW - 86_400_000L)
        library.add("new", "Birthday", updatedAtMs = NOW - 60_000L)
        homeTest {
            assertFalse(state.loading)
            assertEquals(listOf("Birthday", "Old trip"), titles)
            assertEquals("Edited 1 min ago", state.projects.first().subtitle)
            assertEquals("0:05 \u00B7 1 clip", state.projects.first().lengthLabel)
        }
    }

    @Test
    fun `an unreadable library stops loading and says so`() {
        library.listFails = true
        homeTest {
            assertFalse(state.loading)
            assertTrue(state.projects.isEmpty())
            assertEquals(listOf("Your projects couldn't be read right now. Try again in a moment."), messages())
        }
    }

    @Test
    fun `a new project opens the editor on a fresh id and asks for media`() = homeTest {
        send(HomeIntent.NewProject)
        assertEquals(listOf(HomeEffect.OpenEditor("new-1", isNew = true)), effects)
    }

    @Test
    fun `only ready projects open, damaged and newer ones explain why`() {
        library.add("ok", "Ready")
        library.add("bad", "", state = ProjectEntryState.DAMAGED)
        library.add("future", "Later", state = ProjectEntryState.NEWER_VERSION)
        homeTest {
            send(HomeIntent.Open("ok"))
            send(HomeIntent.Open("bad"))
            send(HomeIntent.Open("future"))
            assertEquals(HomeEffect.OpenEditor("ok", isNew = false), effects.first())
            assertEquals(
                listOf(
                    HomeText.openBlockedMessage(ProjectEntryState.DAMAGED),
                    HomeText.openBlockedMessage(ProjectEntryState.NEWER_VERSION),
                ),
                messages(),
            )
        }
    }

    @Test
    fun `a project that disappeared is reported and the list is re-read`() = homeTest {
        val before = library.listCalls
        send(HomeIntent.Open("ghost"))
        assertEquals(listOf("That project is no longer on this device."), messages())
        assertEquals(before + 1, library.listCalls)
    }

    @Test
    fun `rename asks for the name and then shows the new one`() {
        library.add("p", "Draft")
        homeTest {
            send(HomeIntent.RequestRename("p"))
            assertEquals(HomeDialog.Rename("p", "Draft"), state.dialog)
            send(HomeIntent.Rename("p", "  Beach day "))
            assertNull(state.dialog)
            assertFalse(state.busy)
            assertEquals(listOf("Beach day"), titles)
        }
    }

    @Test
    fun `a blank name is refused and a failed rename keeps the dialog open`() {
        library.add("p", "Draft")
        homeTest {
            send(HomeIntent.RequestRename("p"))
            send(HomeIntent.Rename("p", "   "))
            assertEquals("The project needs a name.", messages().last())
            library.renameFailure = "The disk is full."
            send(HomeIntent.Rename("p", "Beach"))
            assertEquals("The disk is full.", messages().last())
            assertEquals(HomeDialog.Rename("p", "Draft"), state.dialog)
            assertEquals(listOf("Draft"), titles)
        }
    }

    @Test
    fun `damaged projects cannot be renamed or duplicated`() {
        library.add("bad", "Broken", state = ProjectEntryState.DAMAGED)
        homeTest {
            send(HomeIntent.RequestRename("bad"))
            send(HomeIntent.Duplicate("bad"))
            assertNull(state.dialog)
            assertEquals(1, library.entries.size)
        }
    }

    @Test
    fun `duplicate adds the copy to the list`() {
        library.add("p", "Trip")
        homeTest {
            send(HomeIntent.Duplicate("p"))
            assertEquals(listOf("Trip (copy)", "Trip"), titles)
            assertEquals("Project duplicated.", messages().last())
        }
    }

    @Test
    fun `delete is confirmed first, then removes the project and prunes recordings`() {
        library.add("p", "Trip")
        homeTest {
            send(HomeIntent.RequestDelete("p"))
            assertEquals(HomeDialog.ConfirmDelete("p", "Trip"), state.dialog)
            assertEquals(1, state.projects.size)

            send(HomeIntent.ConfirmDelete("p"))
            assertNull(state.dialog)
            assertTrue(state.projects.isEmpty())
            assertEquals("Project deleted.", messages().last())
            assertEquals(1, prunes)
        }
    }

    @Test
    fun `a failed delete keeps the project and prunes nothing`() {
        library.add("p", "Trip")
        library.deleteFailure = "Corto couldn't delete this project."
        homeTest {
            send(HomeIntent.RequestDelete("p"))
            send(HomeIntent.ConfirmDelete("p"))
            assertEquals("Corto couldn't delete this project.", messages().last())
            assertEquals(listOf("Trip"), titles)
            assertEquals(0, prunes)
        }
    }

    @Test
    fun `dismissing closes the dialog without changing projects or navigating`() {
        library.add("p", "Trip")
        homeTest {
            send(HomeIntent.RequestDelete("p"))
            val before = effects.toList()
            send(HomeIntent.DismissDialog)
            assertNull(state.dialog)
            assertEquals(before, effects)
            assertEquals(1, library.entries.size)
        }
    }

    @Test
    fun `help opens and closes without editing or losing the project list`() {
        library.add("p", "Trip")
        homeTest {
            val before = state.projects
            send(HomeIntent.OpenHelp)
            assertEquals(HomeDialog.Help, state.dialog)
            send(HomeIntent.Refresh)
            assertEquals(HomeDialog.Help, state.dialog)
            assertEquals(before, state.projects)
            send(HomeIntent.DismissDialog)
            assertNull(state.dialog)
            assertEquals(before, state.projects)
            assertTrue(effects.isEmpty())
            assertEquals(0, prunes)
        }
    }

    @Test
    fun `rating is an explicit one shot effect not an automatic prompt or project change`() {
        library.add("p", "Trip")
        homeTest {
            val before = state
            assertTrue(effects.isEmpty())
            send(HomeIntent.RateApp)
            assertEquals(listOf(HomeEffect.RateApp), effects)
            assertEquals(before, state)
            send(HomeIntent.Refresh)
            assertEquals(listOf(HomeEffect.RateApp), effects)
            assertEquals(1, library.entries.size)
            assertEquals(0, prunes)
        }
    }
}
