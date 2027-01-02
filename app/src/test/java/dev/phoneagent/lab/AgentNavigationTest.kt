package dev.phoneagent.lab

import org.junit.Assert.*
import org.junit.Test

class AgentNavigationTest {
    private val today = AgentRoute(AgentPage.TODAY)
    private val house = AgentRoute(AgentPage.HOUSE)
    private val settings = AgentRoute(AgentPage.SETTINGS)
    private val calls = AgentRoute(AgentPage.CALLS)

    @Test fun fiveTopLevelTabsExposeCallsAndCombineAssets() {
        assertEquals(listOf(AgentPage.TODAY, AgentPage.PERSONAL, AgentPage.ASSETS,
            AgentPage.FINANCE, AgentPage.CALLS), AgentNavigation.topLevelPages)
        assertTrue(calls.isTopLevel)
        assertFalse(settings.isTopLevel)
        assertEquals(AgentPage.ASSETS, house.rootTab)
        assertEquals(AgentPage.ASSETS, AgentRoute(AgentPage.AUTO).rootTab)
        assertEquals("Майно", house.title)
        assertEquals("Майно", AgentRoute(AgentPage.AUTO).title)
    }

    @Test fun newInstallAndLegacyPreferenceAndHomeIntent() {
        assertEquals(listOf(today), AgentNavigation.initial(null, false, false))
        assertEquals(listOf(house), AgentNavigation.initial(null, true, false))
        val finance = AgentRoute(AgentPage.FINANCE)
        assertEquals(listOf(finance), AgentNavigation.initial("FINANCE", true, false))
        assertEquals(listOf(house), AgentNavigation.initial("FINANCE", false, true))
        assertEquals(listOf(calls), AgentNavigation.initial("CALLS", false, false))
        assertEquals(listOf(house), AgentNavigation.initial("HOUSE", false, false))
        assertEquals(listOf(AgentRoute(AgentPage.AUTO)), AgentNavigation.initial("AUTO", false, false))
        assertEquals(listOf(house), AgentNavigation.initial("ASSETS", false, false))
        assertEquals(AgentPage.AUTO, AgentNavigation.assetRoot("AUTO"))
        assertEquals(AgentPage.HOUSE, AgentNavigation.assetRoot("obsolete"))
        assertEquals(0, AgentNavigation.housePagerInitial(3)) // old Utilities pager index
        assertEquals(2, AgentNavigation.housePagerInitial(2))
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

    @Test fun callsBecomesRootAndHistoryReturnsToCalls() {
        var stack = listOf(AgentRoute(AgentPage.PERSONAL))
        stack = AgentNavigation.navigate(stack, calls)
        assertEquals(listOf(calls), stack)
        stack = AgentNavigation.navigate(stack, AgentRoute(AgentPage.HISTORY))
        assertEquals(calls, AgentNavigation.back(stack).last())
        assertEquals(today, AgentNavigation.back(AgentNavigation.back(stack)).last())
    }

    @Test fun assetSegmentRootsStayAddressableAndDetailsReturnToCorrectSegment() {
        val auto = AgentRoute(AgentPage.AUTO)
        val visualTab = AgentRoute(AgentPage.ASSETS)
        assertEquals(listOf(house), AgentNavigation.navigate(listOf(today), visualTab))
        assertEquals(listOf(auto), AgentNavigation.navigate(listOf(house), auto))
        assertEquals(listOf(auto), AgentNavigation.navigate(listOf(auto), visualTab))
        val detail = AgentRoute(AgentPage.AUTO, "vehicle/service", "Сервіс")
        assertFalse(detail.isTopLevel)
        assertEquals(listOf(auto), AgentNavigation.back(AgentNavigation.navigate(listOf(auto), detail)))
        val homeDetail = AgentRoute(AgentPage.HOUSE, "presence", "Режими")
        assertEquals(listOf(house), AgentNavigation.back(AgentNavigation.navigate(listOf(house), homeDetail)))
    }

    @Test fun utilitiesIsFinanceDetailAndBackReturnsToFinance() {
        val finance = AgentRoute(AgentPage.FINANCE)
        val utilities = AgentRoute(AgentPage.FINANCE, UTILITY_DETAIL, "Комуналка")
        assertTrue(utilities.isUtilityRoute())
        assertFalse(house.isUtilityRoute())
        assertFalse(utilities.isTopLevel)
        assertEquals(listOf(finance), AgentNavigation.back(AgentNavigation.navigate(listOf(finance), utilities)))
        val opened = AgentNavigation.navigate(listOf(finance), utilities)
        assertEquals(opened, AgentNavigation.restore(AgentNavigation.save(opened)))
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
        assertEquals(listOf(calls), AgentNavigation.restore(listOf("CALLS", "", "")))
        assertEquals(listOf(calls, AgentRoute(AgentPage.HISTORY)),
            AgentNavigation.restore(AgentNavigation.save(listOf(today, calls, AgentRoute(AgentPage.HISTORY)))))
        assertEquals(listOf(today), AgentNavigation.restore(listOf("TODAY", "invalid")))
        assertEquals(listOf(today), AgentNavigation.restore(AgentNavigation.save(listOf(today, house))))
    }

    @Test fun detailKeyMustBeNonblankAndBelongToTab() {
        assertThrows(IllegalArgumentException::class.java) { AgentRoute(AgentPage.PERSONAL, "") }
        assertThrows(IllegalArgumentException::class.java) { AgentRoute(AgentPage.PHONE, "detail") }
    }
}
