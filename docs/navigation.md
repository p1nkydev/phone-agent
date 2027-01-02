# Navigation and section foundations

Issue #32 — roadmap #29. Version 0.21.0 (47). Includes the explicit #31 diagnostic entry after its independent merge.

## Section ownership

After owner feedback on 0.21.0, the five visible destinations are Сьогодні (Today),
Я (Personal), Майно (Assets), Фінанси (Finance), Дзвінки (Calls). Global Settings is
a directly accessible toolbar gear on every root. Assets has visible Дім and Авто
segments; Home retains the three existing device pages and their contextual
settings/statistics (no light stats). Utility bills moved to the Finance route
`utilities`; original local utility storage, add and stats actions remain unchanged.
Opening a robot notification selects the Assets → Home → Cleaning tab without a
device command. Existing HOUSE/AUTO roots are persisted as segment aliases of
ASSETS, and their child route keys remain valid. The old fourth Home pager index
is normalized to Cleaning; no utility data is migrated or deleted.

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
coordinate edits to the receiving section integration file. Selecting a distinct root resets the
stack, nested routes return to their actual caller, and the root tab/asset segment are remembered
across launches. Back at any root other than Today opens Today; Back on Today exits
via standard Android handling. The previous Home preference is migrated on first use; old nested Calls restores as its visible root.

Production skeleton sections do not pretend to have financial, personal or vehicle
records; their message states that the corresponding data sources are not yet
connected. Future work will populate these routes.

## Verification

- Pure JVM `AgentNavigationTest` checks root ordering, preference/intent migration,
  nested back, cross-domain details, stack persistence, and invalid destinations.
- Android Compose `AgentNavigationUiTest` covers compact bottom-bar selection,
  direct Settings action, asset segment selection, Finance utilities entry, synthetic bottom inset and state card transitions. It uses no real device commands.
  Run `./gradlew :app:assembleDebugAndroidTest` to compile and
  `./gradlew :app:connectedDebugAndroidTest` on an available emulator/test device.
- Android Studio previews `TodayNavigationPreview` and `FinanceNavigationPreview`
  in `AgentNavigationPreview.kt` supply 320/360dp and light/dark visual checks.
  Preview annotations are not a claim that screenshots have been rendered.

Owner UAT (install the signed main APK over the current installation):
1. Tap the five bottom destinations; verify the correct titles, no dead ends/fictional
   metrics, stable bar and no unwanted horizontal scroll or overlap with system UI.
2. Use the visible Calls tab → history and gear → settings → connection;
   back should return to the opening tab through the intervening screens.
3. Go to Assets, switch Дім/Авто, swipe the three Home subsections. Home light has no
   statistics icon. Finance → Комуналка opens the existing utility list with add/stats.
   Existing utility history and settings must persist. Do not start any real device action.
4. Verify dark/light themes, keyboard entry on a non-sensitive editable field, swipe
   and gesture/three-button navigation, rotation/restart and old data preservation.
5. If a robot notification already exists, open it and confirm cleaning pager is shown;
   no physical cleaning command should be issued merely by navigation.

## Separate #31 owner acceptance: encrypted persistence fixture

From any root, open Settings gear → Diagnostics → **Перевірка локальних даних**.
The diagnostic route reads only the isolated synthetic fixture store; no test record
is created until you explicitly press Create. It uses the app shell's scrolling
and Back (no nested scroll container). Use the following checklist, separate from
#32 navigation acceptance:

1. Before using the fixture, install over the existing signed app without clearing
   data and confirm old settings, local call/cleaning histories and utility records
   still exist. Do not place calls or control household devices for this test.
2. Open the diagnostic route. If no fixture exists, create the synthetic test
   record, observe number 1 and its revision. If a prior fixture exists, reset
   *only the isolated test* through its confirmation before testing.
3. Increase the number, press Read, and verify number/revision reflect the update.
4. Close/restart the app (do not clear data), return through Settings/Diagnostics
   and verify the same number and revision persist.
5. Delete the synthetic test record, verify it disappears; optionally explicitly
   reset only the test storage. Back returns to Diagnostics. Production data must be
   unaffected throughout. This manual test covers real Android Keystore/restart and
   upgrade behavior; automated JVM crypto tests do not prove those device behaviors.

## Owner feedback follow-up UAT (#32 remains open)
- Bottom tabs show exactly Сьогодні / Я / Майно / Фінанси / Дзвінки; settings gear is visible
  without opening an overflow. Open settings from Calls, Back returns Calls.
- In Майно switch both Дім/Авто segments; selection remains stable, old Home has
  three pages with original device settings, no fourth utility pager.
- Фінанси → Комуналка: verify original bills, month selector, history, + and
  statistics, paid flags and input keyboard; Back returns to Finance. Do not mark
  real bills paid or modify them solely for navigation testing.
- Original calls/history/diagnostics (storage and scheduler) remain reachable.
  Verify edge-to-edge, dark/light, scrolling, Back, rotation, and restart.
