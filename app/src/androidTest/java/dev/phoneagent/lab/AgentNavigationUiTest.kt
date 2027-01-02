package dev.phoneagent.lab

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Autonomous UI fixture: intentionally no BridgeActivity, Koin, home-device or phone actions. */
@RunWith(AndroidJUnit4::class)
class AgentNavigationUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun compactBottomBarSelectsEachAccessibleDestination() {
        compose.setContent {
            MaterialTheme(colorScheme = AgentLight) {
                var selected by remember { mutableStateOf(AgentPage.TODAY) }
                Column(Modifier.width(320.dp)) {
                    AgentNavigationBar(selected, { selected = it },
                        windowInsets = WindowInsets(0, 0, 0, 24))
                }
            }
        }
        AgentNavigation.topLevelPages.forEach { page ->
            val node = compose.onNodeWithTag("nav-" + page.name.lowercase())
            node.assertIsDisplayed().assertHasClickAction().performClick()
            node.assertIsSelected()
            compose.onNodeWithText(page.title).assertIsDisplayed()
        }
        compose.onNodeWithText("Дзвінки").assertIsDisplayed()
        compose.onNodeWithText("Налаштування").assertDoesNotExist()
    }

    @Test fun bottomInsetAddsNavigationSpaceWithoutHidingDestinations() {
        val bottom = mutableIntStateOf(0)
        compose.setContent {
            MaterialTheme {
                AgentNavigationBar(AgentPage.TODAY, {},
                    modifier = Modifier.testTag("test-bar"),
                    windowInsets = WindowInsets(0, 0, 0, bottom.intValue))
            }
        }
        val before = compose.onNodeWithTag("test-bar").fetchSemanticsNode().boundsInRoot.height
        compose.runOnIdle { bottom.intValue = 24 }
        val after = compose.onNodeWithTag("test-bar").fetchSemanticsNode().boundsInRoot.height
        assertEquals(24f, after - before, 1f)
        AgentNavigation.topLevelPages.forEach {
            compose.onNodeWithTag("nav-" + it.name.lowercase()).assertIsDisplayed()
        }
    }

    @Test fun settingsGearIsAlwaysDirectAndAccessible() {
        val selected = mutableListOf<AgentPage>()
        compose.setContent { MaterialTheme { AgentSettingsAction({ selected.add(it) }) } }
        compose.onNodeWithContentDescription("Налаштування застосунку").assertIsDisplayed().assertHasClickAction().performClick()
        compose.onNodeWithContentDescription("Ще").assertDoesNotExist()
        compose.runOnIdle { assertEquals(listOf(AgentPage.SETTINGS), selected) }
    }

    @Test fun assetsSelectorExposesBothSegmentsAndKeepsSelection() {
        compose.setContent {
            MaterialTheme {
                var active by remember { mutableStateOf(AgentPage.HOUSE) }
                Column(Modifier.width(320.dp)) { AssetsSelector(active, { active = it }) }
            }
        }
        compose.onNodeWithTag("assets-house").assertIsSelected()
        compose.onNodeWithTag("assets-auto").assertIsDisplayed().performClick()
        compose.onNodeWithTag("assets-auto").assertIsSelected()
        compose.onNodeWithTag("assets-house").performClick()
        compose.onNodeWithTag("assets-house").assertIsSelected()
    }

    @Test fun financeRootExposesUtilitiesAndDispatchesTheExistingUtilityContent() {
        val target = mutableStateOf<AgentRoute?>(null)
        compose.setContent {
            MaterialTheme {
                Column {
                    FinanceSection(target.value?.detailKey, { target.value = it }) {
                        androidx.compose.material3.Text("Синтетичний тестовий вміст рахунків")
                    }
                }
            }
        }
        compose.onNodeWithText("Комуналка").assertIsDisplayed()
        compose.onNodeWithTag("finance-utilities").performClick()
        compose.onNodeWithText("Синтетичний тестовий вміст рахунків").assertIsDisplayed()
        compose.runOnIdle { assertEquals(AgentRoute(AgentPage.FINANCE, UTILITY_DETAIL, "Комуналка"), target.value) }
    }

    @Test fun loadingEmptyUnavailableOfflineAndErrorAreDistinctAndRetryIsExplicit() {
        var retries = 0
        val state = mutableStateOf<AgentSectionState>(AgentSectionState.Loading)
        compose.setContent {
            MaterialTheme(colorScheme = AgentDark) {
                AgentSectionStatus(state.value, onRetry = { retries++ })
            }
        }
        compose.onNodeWithText("Завантаження…").assertIsDisplayed()
        val cases = listOf(
            AgentSectionState.Empty("Немає записів.") to "Поки що немає записів",
            AgentSectionState.Unavailable("Джерело ще не підключено.") to "Дані не підключено",
            AgentSectionState.Offline("Офлайн.") to "Немає підключення",
            AgentSectionState.Error("Синтетична помилка.") to "Не вдалося завантажити"
        )
        for ((value, title) in cases) {
            compose.runOnIdle { state.value = value }
            compose.onNodeWithText(title).assertIsDisplayed()
        }
        compose.onNodeWithText("Спробувати ще раз").performClick()
        compose.runOnIdle { assertEquals(1, retries) }
    }
}
