# Navigation and section foundations

Issue #32 — roadmap #29. Version 0.21.0 (47).

## Section ownership

The bottom navigation has exactly five destinations, in order: Сьогодні (Today), Я
(Personal), Дім (Home), Авто (Auto), Фінанси (Finance). Existing Calls and global
Settings are accessible from the `Ще` toolbar menu on all five root pages.
Home retains its own pager, per-tab settings/actions, utilities and statistics, except
lights intentionally have no statistics. Opening the robot notification selects Home
and the cleaning tab, without executing a device command.

- App shell and Android intent handling: `AgentScreens.kt`.
- Route contract, saved stack and pure reducer: `AgentNavigation.kt`.
- Root navigation and More menu: `AgentNavigationUi.kt`.
- `TodaySection.kt`, `PersonalSection.kt`, `HouseSection.kt`, `AutoSection.kt`,
  `FinanceSection.kt`: section-owned integration entry points. Extend each section
  independently rather than editing the shared shell.
- `AgentSectionStatus` / `AgentSectionState`: presentation for loading, empty,
  unavailable, offline and error; use real section state (no fake metrics).
- Reuse existing `Panel` and `tonalWash` for cards and theme colors. The shell
  consumes horizontal/top safe drawing and IME insets; the bottom bar consumes only
  the bottom system navigation inset. Nested pages use the same shell and back stack.

## Child or cross-domain routes

A section receives a nullable stable detail key and a navigation callback. Use one
section-owned key per feature/detail, without including passwords or tokens:

```kotlin
navigate(AgentRoute(AgentPage.PERSONAL, detailKey = "workouts/list", detailTitle = "Тренування"))
```

The receiving section dispatches on the key (or null for its root). Cross-domain
navigation can invoke the same route without changing the shell. Unrecognised keys
must have an honest unavailable/error state. More complex domain details can be
split into their own composables and route constants with the feature; agents should
coordinate edits to the receiving section integration file. Root selection resets the
stack, nested routes return to their actual caller, and the root tab is remembered
across launches. Back at any root other than Today opens Today; Back on Today exits
via standard Android handling. The previous Home preference is migrated on first use.

Production skeleton sections do not pretend to have financial, personal or vehicle
records; their message states that the corresponding data sources are not yet
connected. Future work will populate these routes.

## Verification

- Pure JVM `AgentNavigationTest` checks root ordering, preference/intent migration,
  nested back, cross-domain details, stack persistence, and invalid destinations.
- Android Compose `AgentNavigationUiTest` covers compact bottom-bar selection,
  accessible More actions and state card transitions. It uses no real device commands.
  Run `./gradlew :app:assembleDebugAndroidTest` to compile and
  `./gradlew :app:connectedDebugAndroidTest` on an available emulator/test device.
- Android Studio previews `TodayNavigationPreview` and `FinanceNavigationPreview`
  in `AgentNavigationPreview.kt` supply 320/360dp and light/dark visual checks.
  Preview annotations are not a claim that screenshots have been rendered.

Owner UAT (install the signed main APK over the current installation):
1. Tap the five bottom destinations; verify the correct titles, no dead ends/fictional
   metrics, stable bar and no unwanted horizontal scroll or overlap with system UI.
2. Open More from several tabs, then Calls → history or settings → connection;
   back should return to the opening tab through the intervening screens.
3. Go to Home, swipe the four subsections, check old Home and utilities screens and
   saved settings. Home light has no statistics icon. Do not start any real device action.
4. Verify dark/light themes, keyboard entry on a non-sensitive editable field, swipe
   and gesture/three-button navigation, rotation/restart and old data preservation.
5. If a robot notification already exists, open it and confirm cleaning pager is shown;
   no physical cleaning command should be issued merely by navigation.
