package dev.phoneagent.lab

import org.junit.Assert.*
import org.junit.Test

class AgentNavigationTest {
    private val today = AgentRoute(AgentPage.TODAY)
    private val house = AgentRoute(AgentPage.HOUSE)
    private val settings = AgentRoute(AgentPage.SETTINGS)
    private val calls = AgentRoute(AgentPage.CALLS)

    @Test fun fiveTopLevelTabsExcludeCallsAndSettings() {
        assertEquals(listOf(AgentPage.TODAY, AgentPage.PERSONAL, AgentPage.HOUSE,
            AgentPage.AUTO, AgentPage.FINANCE), AgentNavigation.topLevelPages)
        assertFalse(calls.isTopLevel)
        assertFalse(settings.isTopLevel)
    }

    @Test fun newInstallAndLegacyPreferenceAndHomeIntent() {
        assertEquals(listOf(today), AgentNavigation.initial(null, false, false))
        assertEquals(listOf(house), AgentNavigation.initial(null, true, false))
        val finance = AgentRoute(AgentPage.FINANCE)
        assertEquals(listOf(finance), AgentNavigation.initial("FINANCE", true, false))
        assertEquals(listOf(house), AgentNavigation.initial("FINANCE", false, true))
        assertEquals(listOf(today), AgentNavigation.initial("CALLS", false, false))
        assertEquals(listOf(today), AgentNavigation.initial("removed-page", false, false))
    }

    @Test fun nestedSettingsBackReturnsToActualCaller() {
        var stack = listOf(house)
        val floor = AgentRoute(AgentPage.FLOOR_SETTINGS)
        val lights = AgentRoute(AgentPage.LIGHT_SETTINGS)
        val connect = AgentRoute(AgentPage.CONNECT)
        for (target in listOf(settings, floor, lights, connect)) stack = AgentNavigation.navigate(stack, target)
        for (previous in listOf(lights, floor, settings, house, today)) {
            stack = AgentNavigation.back(stack)
            assertEquals(previous, stack.last())
        }
        assertFalse(AgentNavigation.canGoBack(stack))
    }

    @Test fun storageDiagnosticIsExplicitNestedRouteAndBackReturnsToDiagnostics() {
        val diagnostics = AgentRoute(AgentPage.DIAGNOSTICS)
        val storage = AgentRoute(AgentPage.STORAGE_DIAGNOSTIC)
        val opened = listOf(settings, diagnostics, storage).fold(listOf(today), AgentNavigation::navigate)
        assertFalse(opened.last().isTopLevel)
        assertEquals(storage, opened.last())
        assertEquals(diagnostics, AgentNavigation.back(opened).last())
        assertEquals(settings, AgentNavigation.back(AgentNavigation.back(opened)).last())
    }

    @Test fun schedulerDiagnosticIsNestedAndBackReturnsToDiagnostics() {
        val diagnostics = AgentRoute(AgentPage.DIAGNOSTICS)
        val scheduler = AgentRoute(AgentPage.SCHEDULE_DIAGNOSTIC)
        val opened = listOf(settings, diagnostics, scheduler).fold(listOf(today), AgentNavigation::navigate)
        assertFalse(scheduler.isTopLevel)
        assertEquals(scheduler, opened.last())
        assertEquals(diagnostics, AgentNavigation.back(opened).last())
    }

    @Test fun callsAndHistoryReturnToOrigin() {
        var stack = listOf(AgentRoute(AgentPage.PERSONAL))
        stack = AgentNavigation.navigate(stack, calls)
        stack = AgentNavigation.navigate(stack, AgentRoute(AgentPage.HISTORY))
        assertEquals(calls, AgentNavigation.back(stack).last())
        assertEquals(AgentPage.PERSONAL, AgentNavigation.back(AgentNavigation.back(stack)).last().page)
    }

    @Test fun crossDomainDetailAndTopLevelSwitch() {
        val detail = AgentRoute(AgentPage.FINANCE, "account/synthetic-id", "Рахунок")
        val stack = AgentNavigation.navigate(listOf(today), detail)
        assertFalse(stack.last().isTopLevel)
        assertEquals("Рахунок", stack.last().title)
        assertEquals(listOf(today), AgentNavigation.back(stack))
        val auto = AgentRoute(AgentPage.AUTO)
        assertEquals(listOf(auto), AgentNavigation.navigate(stack, auto))
    }

    @Test fun asynchronousCallSetupDoesNotRemainCurrentAfterBackOrTabChange() {
        val whileConnecting = AgentNavigation.navigate(listOf(today), calls)
        assertTrue(AgentNavigation.isCurrent(whileConnecting, AgentPage.CALLS))
        assertFalse(AgentNavigation.isCurrent(AgentNavigation.back(whileConnecting), AgentPage.CALLS))
        assertFalse(AgentNavigation.isCurrent(AgentNavigation.navigate(whileConnecting, house), AgentPage.CALLS))
        assertFalse(AgentNavigation.isCurrent(
            AgentNavigation.navigate(whileConnecting, AgentRoute(AgentPage.HISTORY)), AgentPage.CALLS))
    }

    @Test fun duplicateNestedDestinationDoesNotCreateBackLoop() {
        val first = AgentNavigation.navigate(listOf(today), settings)
        val next = AgentNavigation.navigate(first, AgentRoute(AgentPage.CONNECT))
        assertEquals(first, AgentNavigation.navigate(next, settings))
    }

    @Test fun saveRestorePreservesRootAndDetailsAndRejectsInvalidStacks() {
        val route = AgentRoute(AgentPage.PERSONAL, "test/source:id", "Тест")
        val stack = AgentNavigation.navigate(listOf(house), route)
        assertEquals(stack, AgentNavigation.restore(AgentNavigation.save(stack)))
        assertEquals(listOf(today), AgentNavigation.restore(listOf("obsolete", "", "")))
        assertEquals(listOf(today), AgentNavigation.restore(listOf("CALLS", "", "")))
        assertEquals(listOf(today), AgentNavigation.restore(listOf("TODAY", "invalid")))
        assertEquals(listOf(today), AgentNavigation.restore(AgentNavigation.save(listOf(today, house))))
    }

    @Test fun detailKeyMustBeNonblankAndBelongToTab() {
        assertThrows(IllegalArgumentException::class.java) { AgentRoute(AgentPage.PERSONAL, "") }
        assertThrows(IllegalArgumentException::class.java) { AgentRoute(AgentPage.PHONE, "detail") }
    }
}
