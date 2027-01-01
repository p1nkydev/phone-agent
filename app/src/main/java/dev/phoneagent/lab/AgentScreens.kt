package dev.phoneagent.lab

import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import org.koin.android.ext.android.get
import kotlinx.coroutines.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.phoneagent.diagnostics.*
import dev.phoneagent.domain.*
import dev.phoneagent.shellruntime.ShellRuntime
import java.text.DateFormat
import java.util.Date
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlin.math.roundToInt

private enum class Page(val title: String) {
    HOME("Дзвінки"), HOUSE("Дім"), SETTINGS("Налаштування"), CONNECT("Підключення"),
    FLOOR_SETTINGS("Тепла підлога"), VACUUM_SETTINGS("Roborock"), LIGHT_SETTINGS("Smart Life"), PHONE("Доступ до телефону"), ASSISTANT("Асистент"), DIAGNOSTICS("Діагностика"), HISTORY("Історія")
}

@Composable
fun AgentScreens(vm: AgentViewModel, activity: BridgeActivity) {
    val setup by vm.state.collectAsStateWithLifecycle()
    val receiver by BridgeRuntime.state.collectAsStateWithLifecycle()
    val shell by ShellRuntime.state.collectAsStateWithLifecycle()
    val rock = remember { activity.get<RockControl>() }
    val tabs = listOf(Page.HOME,Page.HOUSE,Page.SETTINGS)
    val prefs = remember { activity.getSharedPreferences("navigation",0) }
    val pager=rememberPagerState(initialPage=prefs.getInt("house_tab",if(prefs.getBoolean("lights",false)) 1 else 0).coerceIn(0,3)) { 4 }
    var statsTab by rememberSaveable { mutableIntStateOf(-1) }
    var addingBill by rememberSaveable { mutableStateOf(false) }
    val pagerScope=rememberCoroutineScope()
    val sections=listOf("Прибирання","Світло","Підлога","Рахунки")
    val destinations=listOf(Page.VACUUM_SETTINGS,Page.LIGHT_SETTINGS,Page.FLOOR_SETTINGS)
    LaunchedEffect(pager.settledPage) { prefs.edit().putInt("house_tab",pager.settledPage).apply() }
    var page by rememberSaveable { mutableStateOf(if(activity.intent.getBooleanExtra("home",false) || prefs.getBoolean("house",false)) Page.HOUSE else Page.HOME) }
    val openRobot by activity.openRobot.collectAsStateWithLifecycle()
    LaunchedEffect(openRobot) {
        if(openRobot) {
            page=Page.HOUSE
            pager.scrollToPage(0)
            activity.openRobot.value=false
        }
    }
    LaunchedEffect(page) {
        if(page==Page.HOME || page==Page.HOUSE) prefs.edit().putBoolean("house",page==Page.HOUSE).apply()
    }
    var returnPage by rememberSaveable { mutableStateOf(Page.HOME) }
    fun navigate(next: Page) {
        if (page != next) {
            returnPage = page
            page = next
        }
    }
    val goBack = {
        page = if (page == Page.SETTINGS) Page.HOME else returnPage
        returnPage = if(page in listOf(Page.LIGHT_SETTINGS,Page.VACUUM_SETTINGS,Page.FLOOR_SETTINGS)) Page.SETTINGS else Page.HOME
    }
    val blocked = receiver.running || setup.testing || setup.saving || !setup.loaded
    val ready = setup.paired && setup.hasKey && !setup.assistantUnavailable && shell.running
    val canConnect = setup.paired && setup.hasKey && !setup.assistantUnavailable && (shell.paired || shell.running)
    var confirm by remember { mutableStateOf(false) }
    var launchingPhone by remember { mutableStateOf(false) }
    BackHandler(page != Page.HOME) { if (!setup.saving) goBack() }
    LaunchedEffect(setup.completedChange, page) {
        val completed = setup.completedChange ?: return@LaunchedEffect
        when {
            page == Page.ASSISTANT && completed == SettingsChange.ASSISTANT -> goBack()
            page == Page.CONNECT && completed in setOf(SettingsChange.API_KEY, SettingsChange.PAIRING) -> {
                if (!(setup.paired && setup.hasKey) && !setup.completedChangeWasReplacement)
                    return@LaunchedEffect // The connection screen remains open and consumes this result.
                goBack()
            }
        }
        vm.consumeChange(completed)
    }
    LaunchedEffect(receiver.running) { if (!receiver.running) vm.refresh() }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        val palette=MaterialTheme.colorScheme
        val highlight=when(page) {
            Page.HOME,Page.PHONE,Page.HISTORY -> palette.primaryContainer
            Page.ASSISTANT,Page.CONNECT,Page.SETTINGS -> palette.tertiaryContainer
            else -> palette.secondaryContainer
        }
        val backdrop=Brush.verticalGradient(0f to lerp(palette.background,highlight,.76f),
            .39f to palette.background,1f to lerp(palette.surface,palette.secondaryContainer,.22f))
        Box(Modifier.fillMaxSize().background(backdrop)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal+WindowInsetsSides.Top))
            .then(if(page in tabs) Modifier.imePadding() else Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 560.dp).fillMaxWidth()) {
                if (page in tabs) {
                    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(page.title, Modifier.weight(1f), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.SemiBold)
                        if (page == Page.HOUSE) {
                            val tab = pager.settledPage
                            if(tab!=1) IconButton(
                                onClick={ statsTab=tab },
                                enabled=!pager.isScrollInProgress,
                                modifier=Modifier.semantics { contentDescription="Статистика · " + sections[tab] }
                            ) {
                                val ink=LocalContentColor.current
                                androidx.compose.foundation.Canvas(Modifier.size(24.dp)) {
                                    val w=size.width/24f
                                    listOf(10f,17f,7f).forEachIndexed { index,height ->
                                        drawRoundRect(ink,androidx.compose.ui.geometry.Offset((3f+6.5f*index)*w,(21f-height)*w),
                                            androidx.compose.ui.geometry.Size(4.5f*w,height*w),
                                            androidx.compose.ui.geometry.CornerRadius(w,w))
                                    }
                                }
                            }
                            if(statsTab==0 || statsTab==2) {
                                HomeStatistics(statsTab,rock,remember { activity.get<LightControl>() }) { statsTab=-1 }
                            }
                            if (tab == 3) IconButton({ addingBill = true }) {
                                Icon(Icons.Default.Add, "Додати послугу")
                            } else IconButton({ navigate(destinations[tab]) }) {
                                Icon(Icons.Default.Settings, "Налаштування · " + sections[tab])
                            }
                        }
                        if(page==Page.HOME) IconButton(onClick={ navigate(Page.HISTORY) }) {
                            Icon(Icons.Default.DateRange,"Історія дзвінків")
                        }
                    }
                } else AgentTopBar(page.title, !setup.saving, goBack)
                key(page) {
                    val body = if (page==Page.HOUSE) Modifier.fillMaxSize() else Modifier.verticalScroll(rememberScrollState())
                    Column(Modifier.weight(1f).then(body).padding(horizontal=20.dp).padding(bottom=if(page==Page.HOUSE) 0.dp else 24.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        when (page) {
                            Page.HOME -> {
                                Panel(active = receiver.online || ready) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Box(Modifier.size(10.dp).background(if (receiver.online || ready)
                                            MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape))
                                        Text(when {
                                            receiver.online && receiver.armed -> "На зв’язку"
                                            receiver.running -> "Приймач активний"
                                            !setup.loaded -> "Завантаження…"
                                            launchingPhone -> "Запускаю доступ до телефону"
                                            canConnect -> "Готовий до підключення"
                                            else -> "Потрібне налаштування"
                                        }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                                    }
                                    Text(when {
                                        !setup.loaded -> "Перевіряю збережені підключення."
                                        launchingPhone -> "Автоматично підключаюся до локального Android."
                                        receiver.running || ready -> receiver.message
                                        canConnect -> "Доступ до телефону запуститься автоматично."
                                        else -> "Заверши підключення, щоб асистент міг телефонувати."
                                    },
                                        style = MaterialTheme.typography.bodyMedium)
                                    if (launchingPhone) LinearProgressIndicator(Modifier.fillMaxWidth())
                                    if (receiver.running) Primary("Зупинити", { activity.stopReceiver() }, error = true)
                                    else Primary(when {
                                        launchingPhone -> "Підключення…"
                                        canConnect -> "Підключитися"
                                        else -> "Налаштувати підключення"
                                    }, {
                                        if (canConnect) confirm = true else navigate(when {
                                            !setup.paired || !setup.hasKey -> Page.CONNECT
                                            setup.assistantUnavailable -> Page.ASSISTANT
                                            else -> Page.PHONE
                                        })
                                    }, enabled = !blocked && !launchingPhone && !shell.busy)
                                    if (canConnect && !receiver.running) Hint("Один дзвінок · очікування до 20 хв")
                                }
                                Panel {
                                    StatusLine("ChatGPT", setup.paired, if (setup.paired) "Підключено" else "Не підключено") { navigate(Page.CONNECT) }
                                    HorizontalDivider()
                                    StatusLine("OpenAI API", setup.hasKey, if (setup.hasKey) "Налаштовано" else "Потрібен ключ") { navigate(Page.CONNECT) }
                                    HorizontalDivider()
                                    StatusLine("Телефон", shell.running, when {
                                        shell.running -> "Готовий"
                                        shell.paired -> "Сполучено"
                                        else -> "Потрібен доступ"
                                    }) { navigate(Page.PHONE) }
                                }
                            }
                            Page.HOUSE -> {
                                Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant,RoundedCornerShape(28.dp)).padding(4.dp)) {
                                    sections.forEachIndexed { i,label ->
                                        val chosen=pager.currentPage==i
                                        Surface(onClick={ pagerScope.launch { pager.animateScrollToPage(i) } },
                                            modifier=Modifier.weight(1f),shape=RoundedCornerShape(24.dp),
                                            color=if(chosen) MaterialTheme.colorScheme.surface else androidx.compose.ui.graphics.Color.Transparent) {
                                            Box(Modifier.then(if(chosen) Modifier.tonalWash() else Modifier).heightIn(min=48.dp),contentAlignment=Alignment.Center) {
                                                Text(label,style=MaterialTheme.typography.labelLarge,fontWeight=if(chosen) FontWeight.Bold else FontWeight.Normal)
                                            }
                                        }
                                    }
                                }
                                HorizontalPager(state=pager,modifier=Modifier.weight(1f).fillMaxWidth(),
                                    pageSpacing=16.dp,verticalAlignment=Alignment.Top) { section ->
                                    when(section) {
                                        3 -> UtilityBills(addingBill,statsTab==3,{statsTab=-1}) { addingBill = false }
                                        2 -> FloorScreen(remember { activity.get<LightControl>() }) { navigate(Page.LIGHT_SETTINGS) }
                                        1 -> LightScreen(remember { activity.get<LightControl>() }) { navigate(Page.LIGHT_SETTINGS) }
                                        else -> House(rock,activity) { navigate(Page.VACUUM_SETTINGS) }
                                    }
                                }
                            }
                            Page.FLOOR_SETTINGS -> FloorSettings(remember { activity.get<LightControl>() }) { navigate(Page.LIGHT_SETTINGS) }
                            Page.VACUUM_SETTINGS -> VacuumSettings(rock,activity,setup.paired) { navigate(Page.CONNECT) }
                            Page.LIGHT_SETTINGS -> LightSettings(remember { activity.get<LightControl>() },activity,setup.paired) { navigate(Page.CONNECT) }
                            Page.SETTINGS -> {
                                Panel {
                                    Text("Дім",style=MaterialTheme.typography.titleLarge)
                                    MenuRow("Smart Life", "Мережа, обліковий запис і світло") { navigate(Page.LIGHT_SETTINGS) }
                                    HorizontalDivider()
                                    MenuRow("Тепла підлога", "Термостати, діагностика й сценарії") { navigate(Page.FLOOR_SETTINGS) }
                                    HorizontalDivider()
                                    MenuRow("Roborock", "Підключення й доступ ChatGPT") { navigate(Page.VACUUM_SETTINGS) }
                                }
                                Panel {
                                    Text("Дзвінки",style=MaterialTheme.typography.titleLarge)
                                    MenuRow("Підключення", "ChatGPT та API-ключ") { navigate(Page.CONNECT) }
                                    HorizontalDivider()
                                    MenuRow("Доступ до телефону", if (shell.running) "Активний" else "Налаштувати Android") { navigate(Page.PHONE) }
                                    HorizontalDivider()
                                    MenuRow("Асистент", "${setup.profile.name} · ${VoiceModel.fromApiName(setup.model).label}") { navigate(Page.ASSISTANT) }
                                }
                                Panel {
                                    Text("Обслуговування",style=MaterialTheme.typography.titleLarge)
                                    MenuRow("Діагностика", "Автоматична перевірка та звіт") { navigate(Page.DIAGNOSTICS) }
                                    HorizontalDivider()
                                    MenuRow("Історія дзвінків", "Локальні результати") { vm.refresh(); navigate(Page.HISTORY) }
                                    HorizontalDivider()
                                    MenuRow("Робота у фоні", "Налаштування батареї Android") { activity.batterySettings() }
                                }
                                Hint("Personal Agent ${activity.packageManager.getPackageInfo(activity.packageName, 0).versionName}")
                            }
                            Page.CONNECT -> ConnectionScreen(setup, blocked, vm, activity)
                            Page.PHONE -> PhoneScreen(shell, blocked, activity)
                            Page.ASSISTANT -> AssistantScreen(setup, blocked, vm)
                            Page.DIAGNOSTICS -> DiagnosticsScreen(setup, receiver, shell, vm, activity)
                            Page.HISTORY -> HistoryScreen(setup, blocked, vm)
                        }
                        if (setup.message.isNotBlank() && page != Page.HOUSE) {
                            Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(14.dp)) {
                                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(setup.message, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                    TextButton(onClick = { vm.message("") }) { Text("OK") }
                                }
                            }
                        }
                    }
                }
                if(page in tabs) NavigationBar(
                    modifier=Modifier.background(Brush.verticalGradient(listOf(palette.surface,
                        lerp(palette.surface,palette.primaryContainer,.30f))),RoundedCornerShape(topStart=28.dp,topEnd=28.dp)),
                    windowInsets=WindowInsets.navigationBars.only(WindowInsetsSides.Bottom),
                    tonalElevation=0.dp,containerColor=Color.Transparent
                ) {
                    tabs.forEach { tab ->
                        NavigationBarItem(selected=page==tab,onClick={ navigate(tab) },
                            icon={ Icon(when(tab) {
                                Page.HOME -> Icons.Default.Phone
                                Page.HOUSE -> Icons.Default.Home
                                else -> Icons.Default.Settings
                            },null) },label={ Text(tab.title,maxLines=1) })
                    }
                }
            }
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("Підключити приймач?") },
        text = { Text("ChatGPT зможе здійснити один дзвінок протягом наступних 20 хв. Голосовий API тарифікується окремо. Максимальна тривалість: ${setup.profile.maxSeconds} с.") },
        confirmButton = { TextButton(onClick = {
            confirm = false
            if (ShellRuntime.binder() != null) activity.startReceiver()
            else {
                launchingPhone = true
                ShellRuntime.startAuto(activity) { ok ->
                    activity.runOnUiThread {
                        launchingPhone = false
                        if (!activity.isDestroyed && page == Page.HOME) {
                            if (ok && activity.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED))
                                activity.startReceiver()
                            else if (ok) vm.message("Доступ до телефону запущено. Натисни «Підключитися», щоб увімкнути приймач.")
                            else vm.message("Не вдалося автоматично запустити телефон. Перевір Wi-Fi та Wireless debugging у налаштуваннях доступу до телефону.")
                        }
                    }
                }
            }
        }) { Text("Підключити") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Скасувати") } })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun AgentTopBar(title: String, canGoBack: Boolean, onBack: () -> Unit) {
    TopAppBar(
        title = { Text(title, fontWeight = FontWeight.SemiBold) },
        navigationIcon = {
            IconButton(onClick = onBack, enabled = canGoBack, modifier = Modifier.size(48.dp)) {
                Icon(painterResource(R.drawable.ic_agent_back), contentDescription = "Назад", modifier = Modifier.size(24.dp))
            }
        },
        windowInsets = WindowInsets(0, 0, 0, 0),
        colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent)
    )
}

@Composable internal fun Panel(active: Boolean = false, toggle:(()->Unit)?=null, content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp),
        color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().tonalWash(active)
            .then(if(toggle!=null) Modifier.clickable(onClick=toggle) else Modifier).padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}
@Composable private fun Primary(label: String, action: () -> Unit, enabled: Boolean = true, error: Boolean = false) {
    val c=MaterialTheme.colorScheme
    val shape=RoundedCornerShape(18.dp)
    val fill=if(error) Brush.horizontalGradient(listOf(c.error,lerp(c.error,c.primary,.12f)))
        else Brush.horizontalGradient(listOf(c.primary,lerp(c.primary,c.tertiary,.78f)))
    Button(onClick=action,enabled=enabled,shape=shape,
        modifier=Modifier.fillMaxWidth().heightIn(min=54.dp).then(if(enabled) Modifier.background(fill,shape) else Modifier),
        colors=ButtonDefaults.buttonColors(containerColor=Color.Transparent,contentColor=if(error) c.onError else c.onPrimary)) {
        Text(label,fontWeight=FontWeight.SemiBold)
    }
}
@Composable private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
@Composable private fun MenuRow(title: String, subtitle: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        val icon=when(title) {
            "Smart Life" -> Icons.Default.Star
            "Тепла підлога" -> Icons.Default.Home
            "Roborock" -> Icons.Default.Refresh
            "Підключення" -> Icons.Default.Lock
            "Доступ до телефону" -> Icons.Default.Phone
            "Асистент" -> Icons.Default.Person
            "Історія дзвінків" -> Icons.Default.DateRange
            else -> Icons.Default.Settings
        }
        Box(Modifier.size(42.dp).background(Brush.linearGradient(listOf(MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.tertiaryContainer)),RoundedCornerShape(15.dp)),contentAlignment=Alignment.Center) {
            Icon(icon,null,tint=MaterialTheme.colorScheme.onPrimaryContainer,modifier=Modifier.size(21.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.titleMedium); Hint(subtitle) }
        Icon(Icons.Default.KeyboardArrowRight,null,tint=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
@Composable private fun StatusLine(title: String, ready: Boolean, status: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Surface(shape = RoundedCornerShape(50), color = if (ready) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant) {
            Text(status, Modifier.padding(horizontal = 10.dp, vertical = 6.dp), style = MaterialTheme.typography.labelMedium)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun ConnectionScreen(setup: SetupState, blocked: Boolean, vm: AgentViewModel, activity: BridgeActivity) {
    var code by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    var pairEntry by rememberSaveable { mutableStateOf(false) }
    var editKey by rememberSaveable { mutableStateOf(false) }
    var confirmation by remember { mutableStateOf("") }
    val enabled = !blocked && setup.loaded && !setup.saving
    val beginPairing = {
        vm.beginPairing { url ->
            activity.openPairing(url)
            code = ""
            pairEntry = true
        }
        Unit
    }

    // Do not clear the user's input or collapse the editor on failed saves.
    LaunchedEffect(setup.completedChange) {
        when (setup.completedChange) {
            SettingsChange.PAIRING -> { code = ""; pairEntry = false }
            SettingsChange.API_KEY -> { key = ""; editKey = false }
            SettingsChange.FORGET_BRIDGE -> { code = ""; pairEntry = false }
            SettingsChange.FORGET_KEY -> { key = ""; editKey = false }
            else -> Unit
        }
        // Initial setup stays open until both services are configured. The
        // top-level navigator consumes completed full-setup/replacement events.
        if ((!setup.paired || !setup.hasKey) && !setup.completedChangeWasReplacement) {
            when (setup.completedChange) {
                SettingsChange.PAIRING -> vm.consumeChange(SettingsChange.PAIRING)
                SettingsChange.API_KEY -> vm.consumeChange(SettingsChange.API_KEY)
                else -> Unit
            }
        }
    }
    if (!setup.loaded) {
        Panel {
            Text("Завантажую підключення…")
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        return
    }
    if (setup.saving) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
    }
    Panel {
        ConnectionStatus("ChatGPT", setup.paired, when {
            setup.pairingUnavailable -> "Потрібне відновлення"
            setup.paired -> "Сполучення збережено"
            else -> "Не підключено"
        })
        when {
            pairEntry -> {
                Hint("Встав зашифрований код зі сторінки сполучення.")
                OutlinedTextField(code, { code = it }, label = { Text("Код сполучення") },
                    modifier = Modifier.fillMaxWidth(), enabled = enabled,
                    visualTransformation = PasswordVisualTransformation(), maxLines = 3)
                Primary("Підтвердити код", { vm.acceptPairing(code) },
                    enabled && code.isNotBlank() && code.length <= 16000)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { confirmation = if (setup.paired || setup.pairingUnavailable) "repair" else "restart" },
                        enabled = enabled) { Text("Новий код") }
                    TextButton(onClick = { pairEntry = false; code = "" }, enabled = enabled) { Text("Скасувати") }
                }
            }
            setup.paired -> FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { confirmation = "repair" }, enabled = enabled) { Text("Сполучити повторно") }
                TextButton(onClick = { confirmation = "bridge" }, enabled = enabled,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Від’єднати") }
            }
            else -> {
                Hint(if (setup.pairingUnavailable) "Не вдалося прочитати сполучення. Налаштуй його повторно."
                    else "Відкрий сторінку сполучення та отримай код.")
                Primary(if (setup.pairingUnavailable) "Сполучити повторно" else "Сполучити з ChatGPT", {
                    if (setup.pairingUnavailable) confirmation = "repair" else beginPairing()
                }, enabled)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { pairEntry = true }, enabled = enabled) { Text("Уже маю код") }
                    if (setup.pairingUnavailable) TextButton(onClick = { confirmation = "bridge" }, enabled = enabled,
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Від’єднати") }
                }
            }
        }
    }
    Panel {
        ConnectionStatus("OpenAI API", setup.hasKey, when {
            setup.apiKeyUnavailable -> "Потрібне відновлення"
            setup.hasKey -> "Ключ збережено"
            else -> "Потрібен API-ключ"
        })
        if (!setup.hasKey || editKey) {
            if (setup.apiKeyUnavailable) Hint("Не вдалося прочитати збережений ключ. Введи новий.")
            else if (editKey && setup.hasKey) Hint("Поточний ключ залишиться збереженим, доки не збережеш новий.")
            else Hint("Введи власний API-ключ. Голосовий API оплачується окремо від підписки ChatGPT.")
            val validKey = key.trim().let { it.startsWith("sk-") && it.length in 20..512 && it.none(Char::isWhitespace) }
            OutlinedTextField(key, { key = it }, label = { Text(if ((editKey && setup.hasKey) || setup.apiKeyUnavailable) "Новий API-ключ" else "API-ключ") },
                modifier = Modifier.fillMaxWidth(), enabled = enabled, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                visualTransformation = PasswordVisualTransformation(),
                isError = key.isNotBlank() && !validKey,
                supportingText = { if (key.isNotBlank() && !validKey) Text("Введи повний ключ, що починається з sk-.") })
            Primary("Зберегти ключ", { vm.saveKey(key) }, enabled && validKey)
            if (setup.hasKey) TextButton(onClick = { editKey = false; key = "" }, enabled = enabled) { Text("Скасувати") }
            else if (setup.apiKeyUnavailable) TextButton(onClick = { confirmation = "key" }, enabled = enabled,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Видалити ключ") }
        } else FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { editKey = true }, enabled = enabled) { Text("Змінити ключ") }
            TextButton(onClick = { confirmation = "key" }, enabled = enabled,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Видалити ключ") }
        }
    }
    if (confirmation.isNotEmpty()) {
        val action = confirmation
        AlertDialog(onDismissRequest = { confirmation = "" },
            title = { Text(when (action) {
                "repair" -> "Сполучити повторно?"
                "restart" -> "Створити новий код?"
                "key" -> "Видалити API-ключ?"
                else -> "Від’єднати ChatGPT?"
            }) },
            text = { Text(when (action) {
                "repair" -> "Нове сполучення може зробити попереднє недійсним."
                "restart" -> "Попередній код більше не працюватиме."
                "key" -> "Для дзвінків потрібно буде зберегти API-ключ повторно."
                else -> "Для роботи через ChatGPT знадобиться нове сполучення."
            }) },
            confirmButton = {
                TextButton(onClick = {
                    confirmation = ""
                    when (action) {
                        "repair", "restart" -> beginPairing()
                        "key" -> vm.forgetKey()
                        else -> vm.forgetBridge()
                    }
                }, enabled = enabled) { Text(when (action) {
                    "repair" -> "Сполучити"
                    "restart" -> "Створити"
                    "key" -> "Видалити"
                    else -> "Від’єднати"
                }) }
            },
            dismissButton = { TextButton(onClick = { confirmation = "" }) { Text("Скасувати") } })
    }
}

@Composable private fun ConnectionStatus(title: String, ready: Boolean, status: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (ready) {
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(44.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    Text("✓", style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer, fontWeight = FontWeight.Bold)
                }
            }
        } else {
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.size(44.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    Text("–", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            Text(status, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
                color = if (ready) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable private fun PhoneScreen(shell: ShellRuntime.State, blocked: Boolean, activity: BridgeActivity) {
    var manual by rememberSaveable { mutableStateOf(false) }
    var port by rememberSaveable { mutableStateOf("") }
    val enabled = !blocked && !shell.busy
    Panel(active = shell.running) {
        Text(if (shell.running) "Телефон готовий" else if (shell.paired) "Доступ налаштовано" else "Налаштуй доступ Android",
            style = MaterialTheme.typography.titleLarge)
        Text(shell.message)
        if (shell.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (!shell.running) {
            if (!shell.paired) {
                Hint("Увімкни Wireless debugging у параметрах розробника. Відкрий сполучення за кодом.")
                Primary("Сполучити пристрій", { activity.pairNotification() }, enabled)
                Hint("Не закривай діалог Android. У сповіщенні Personal Agent введи лише 6 цифр коду. Порт знайдемо та запустимо доступ автоматично.")
            } else {
                Primary("Запустити доступ", { ShellRuntime.startAuto(activity) }, enabled)
                Hint("Зазвичай достатньо увімкненого Wireless debugging та Wi-Fi. Код і порт повторно не потрібні.")
            }
            TextButton(onClick = activity::developerSettings, enabled = enabled) { Text("Параметри розробника") }
            TextButton(onClick = { manual = !manual }, enabled = enabled) { Text(if (manual) "Приховати ручне налаштування" else "Ручне налаштування") }
        } else {
            Hint("Після перезавантаження Android запусти доступ повторно.")
            if (blocked) Hint("Зупини приймач перед завершенням доступу.")
            else OutlinedButton(onClick = { ShellRuntime.stop { IAgentCall.Stub.asInterface(it).destroy() } },
                enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text("Зупинити доступ") }
        }
    }
    if (manual && !shell.running) Panel {
        Text("Ручне налаштування", style = MaterialTheme.typography.titleMedium)
        if (shell.paired) {
            Hint("Якщо автоматичний запуск не знайшов порт, візьми його з основного екрана Wireless debugging.")
            OutlinedTextField(port, { port = it.filter(Char::isDigit).take(5) }, label = { Text("Порт підключення ADB") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(), enabled = enabled)
            Primary("Запустити вручну", { ShellRuntime.start(activity, port.toIntOrNull() ?: 0) },
                enabled && port.toIntOrNull()?.let { it in 1024..65535 } == true)
            HorizontalDivider()
        }
        Hint("Якщо Android відкликав авторизацію або не знайдено порт сполучення — відкрий новий код та введи у сповіщенні порт, пробіл і код (наприклад 34567 012345).")
        OutlinedButton(onClick = { activity.pairNotification() }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
            Text(if (shell.paired) "Сполучити повторно" else "Сполучити вручну")
        }
    }
}

private val AssistantProfileSaver = listSaver<AssistantProfile, Any>(
    save = { listOf(it.name, it.voice, it.style, it.opening, it.consentPrompt, it.askConsent, it.maxSeconds, it.mood.name, it.emotion, it.tempo) },
    restore = { AssistantProfile(name = it[0] as String, voice = it[1] as String, style = it[2] as String,
        opening = it[3] as String, consentPrompt = it[4] as String, askConsent = it[5] as Boolean, maxSeconds = it[6] as Int,
        mood = SpeakingMood.restore(it.getOrNull(7) as? String), emotion = it.getOrNull(8) as? Int ?: 0,
        tempo = it.getOrNull(9) as? Int ?: 1) }
)

@Composable private fun AssistantScreen(setup: SetupState, blocked: Boolean, vm: AgentViewModel) {
    if (!setup.loaded) {
        Panel { Hint("Завантажую налаштування…"); LinearProgressIndicator(Modifier.fillMaxWidth()) }
        return
    }
    var draft by rememberSaveable(setup.profile, stateSaver = AssistantProfileSaver) { mutableStateOf(setup.profile) }
    var model by rememberSaveable(setup.model) { mutableStateOf(setup.model) }
    var duration by rememberSaveable(setup.profile) { mutableStateOf(setup.profile.maxSeconds.toString()) }
    val seconds = duration.toIntOrNull()
    val valid = seconds != null && seconds >= CallPolicy.MIN_SECONDS
    Panel {
        Text("Модель", style = MaterialTheme.typography.titleMedium)
        VoiceModel.entries.forEach { option ->
            Row(Modifier.fillMaxWidth().clickable(enabled = !blocked) { model = option.apiName }, verticalAlignment = Alignment.CenterVertically) {
                RadioButton(model == option.apiName, onClick = { model = option.apiName }, enabled = !blocked)
                Column { Text(option.label); Hint(option.description) }
            }
        }
        OutlinedTextField(duration, { duration = it.filter(Char::isDigit) }, label = { Text("Максимальна тривалість, с") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(), enabled = !blocked,
            singleLine = true, isError = !valid, supportingText = { Text(if (valid) "Будь-яка додатна кількість секунд" else "Введи додатне ціле число") })
    }
    VoicePanel(draft, model, blocked, setup.hasKey, vm) { draft = it }
    Panel {
        Text("Особистість", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(draft.name, { draft = draft.copy(name = it) }, label = { Text("Ім’я") }, modifier = Modifier.fillMaxWidth(), enabled = !blocked, singleLine = true)
        OutlinedTextField(draft.opening, { draft = draft.copy(opening = it) }, label = { Text("Вступне слово") },
            supportingText = { Text("Твій текст. {name} підставляє ім’я. Агент коротко представляється як ШІ.") }, modifier = Modifier.fillMaxWidth(), enabled = !blocked, minLines = 3)
        OutlinedTextField(draft.style, { draft = draft.copy(style = it) }, label = { Text("Стиль розмови") },
            supportingText = { Text("За замовчуванням — легкий прикарпатський говір.") },
            modifier = Modifier.fillMaxWidth(), enabled = !blocked, minLines = 3)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Запитувати дозвіл на розмову", Modifier.weight(1f))
            Switch(draft.askConsent, { draft = draft.copy(askConsent = it) }, enabled = !blocked)
        }
        if (draft.askConsent) OutlinedTextField(draft.consentPrompt, { draft = draft.copy(consentPrompt = it) },
            label = { Text("Запитання") }, modifier = Modifier.fillMaxWidth(), enabled = !blocked)
        Primary(if (setup.changeInProgress == SettingsChange.ASSISTANT) "Зберігаю…" else "Зберегти",
            { vm.saveProfile(draft.copy(maxSeconds = seconds!!, voice = VoiceCatalog.select(model, draft.voice)), model) }, !blocked && valid)
        if (setup.changeInProgress == SettingsChange.ASSISTANT) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (blocked && !setup.saving) Hint("Зупини приймач, щоб змінити налаштування.")
    }
}

@Composable private fun DiagnosticsScreen(setup: SetupState, receiver: ReceiverState, shell: ShellRuntime.State,
                                          vm: AgentViewModel, activity: BridgeActivity) {
    var number by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    val blocked = receiver.running || setup.testing
    Panel {
        Text("Самоперевірка", style = MaterialTheme.typography.titleLarge)
        Hint("Перевірка Android, телефонного процесу, аудіомаршрутів, PCM, DTMF, Bridge та доступу до OpenAI. Без дзвінків і платної генерації.")
        Primary(if (setup.testing) "Перевіряю…" else "Запустити всі тести", vm::runDiagnostics, !blocked && !shell.busy)
        if (setup.testing) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (receiver.running) Hint("Спочатку зупини приймач.")
        val checks = if (setup.testing) setup.checks else setup.report?.checks.orEmpty()
        if (checks.isNotEmpty()) {
            if (!setup.testing) Text("${setup.report?.passed ?: 0} успішно · ${setup.report?.failed ?: 0} помилок",
                style = MaterialTheme.typography.titleMedium)
            checks.forEach { check ->
                HorizontalDivider()
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(when (check.status) { CheckStatus.PASS -> "✓"; CheckStatus.FAIL -> "×"; CheckStatus.SKIP -> "–" },
                        color = if (check.status == CheckStatus.FAIL) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.titleLarge)
                    Column { Text(check.name, fontWeight = FontWeight.Medium); SelectionContainer { Hint(check.detail) } }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(onClick = { vm.export(activity::shareReport) }, enabled = !setup.testing, modifier = Modifier.weight(1f)) { Text("Поділитися") }
            OutlinedButton(onClick = { vm.export(activity::copyReport) }, enabled = !setup.testing, modifier = Modifier.weight(1f)) { Text("Копіювати") }
        }
    }
    Panel {
        Text("Тестовий дзвінок", style = MaterialTheme.typography.titleLarge)
        Hint("Перевірка реального аудіо. Використовує SIM і платний голосовий API; лише номер людини, яка погодилася на тест.")
        OutlinedTextField(number, { number = it.filter { ch -> ch.isDigit() || ch == '+' } }, label = { Text("Номер +380…") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !blocked)
        Primary("Тестовий дзвінок", { confirm = true }, !blocked && shell.running && setup.hasKey && CallPolicy.allowed(number))
        if (receiver.running) OutlinedButton(onClick = activity::stopReceiver, modifier = Modifier.fillMaxWidth()) { Text("Зупинити") }
        receiver.lastResult?.let { Text(it.summary, style = MaterialTheme.typography.bodyMedium) }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("Підтвердити тестовий дзвінок?") },
        text = { Text("Зателефонувати на $number? Підтверди, що співрозмовник погодився на тест.") },
        confirmButton = { TextButton(onClick = { confirm = false; activity.startReceiver(number) }) { Text("Подзвонити") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Скасувати") } })
}

@Composable private fun HistoryScreen(setup: SetupState, blocked: Boolean, vm: AgentViewModel) {
    var confirm by remember { mutableStateOf(false) }
    if (setup.history.isEmpty()) Panel { Text("Дзвінків ще немає"); Hint("Тут з’являтимуться результати завершених дзвінків.") }
    setup.history.forEach { entry ->
        Panel {
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Phone,null,tint=MaterialTheme.colorScheme.primary,modifier=Modifier.size(18.dp))
                Text(DateFormat.getDateTimeInstance().format(Date(entry.timeMillis)), style = MaterialTheme.typography.labelLarge)
            }
            Text("${entry.status} · ${entry.durationSeconds} с${if (entry.localTest) " · тест" else ""}", style = MaterialTheme.typography.titleMedium)
            Text(entry.summary)
            Hint(VoiceModel.fromApiName(entry.model).label)
        }
    }
    if (setup.history.isNotEmpty()) TextButton(onClick = { confirm = true }, enabled = !blocked) { Text("Очистити історію") }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("Очистити історію?") },
        text = { Text("Локальні результати буде видалено.") },
        confirmButton = { TextButton(onClick = { confirm = false; vm.clearHistory() }) { Text("Очистити") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Скасувати") } })
}

@Composable private fun VoicePanel(
    draft: AssistantProfile, model: String, blocked: Boolean, hasKey: Boolean,
    vm: AgentViewModel, change: (AssistantProfile) -> Unit
) {
    val voices = VoiceCatalog.voices(model)
    val selected = VoiceCatalog.select(model, draft.voice)
    var picking by remember(model, blocked) { mutableStateOf(false) }
    var playing by remember(model, draft, blocked) { mutableStateOf(false) }
    var failed by remember(model, draft) { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { playing = false }
    LaunchedEffect(playing, model, draft, blocked) {
        if (playing && !blocked) {
            try {
                vm.previewVoice(draft, model)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                failed = true
            } finally { playing = false }
        }
    }
    Panel {
        Text("Голос і манера розмови", style = MaterialTheme.typography.titleMedium)
        OutlinedButton(onClick = { picking = true }, enabled = !blocked, modifier = Modifier.fillMaxWidth()) {
            Text(selected.replaceFirstChar { it.uppercase() })
            Spacer(Modifier.weight(1f))
            Text("Обрати з " + voices.size + "  ▾")
        }
        if (selected != draft.voice) Hint("Цей голос доступний у GPT-Live. Для обраної моделі буде збережено Marin.")
        SpeakingMood.entries.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { mood ->
                    FilterChip(selected = draft.mood == mood, onClick = {
                        change(draft.copy(mood = mood, emotion = mood.energy, tempo = mood.pace))
                    }, label = { Text(mood.label) }, enabled = !blocked, modifier = Modifier.weight(1f))
                }
            }
        }
        VoiceLevel("Емоційність", draft.emotion, DeliveryControls.emotions, !blocked) {
            change(draft.copy(emotion = it))
        }
        VoiceLevel("Темп", draft.tempo, DeliveryControls.tempos, !blocked) {
            change(draft.copy(tempo = it))
        }
        FilledTonalButton(onClick = { failed = false; playing = !playing },
            enabled = !blocked && hasKey, modifier = Modifier.fillMaxWidth()) {
            Text(if (playing) "Зупинити" else "Прослухати голос")
        }
        Hint(if (hasKey) "Зразок без дзвінка та мікрофона. Використовує голосовий API за твоїм тарифом."
            else "Для прослуховування додай API-ключ.")
        if (failed) Text("Не вдалося відтворити зразок. Перевір мережу й доступ до моделі.",
            color = MaterialTheme.colorScheme.error)
    }
    if (picking) {
        var query by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { picking = false }, title = { Text("Обери голос") },
            confirmButton = { TextButton(onClick = { picking = false }) { Text("Закрити") } },
            text = {
                Column {
                    OutlinedTextField(query, { query = it }, singleLine = true, label = { Text("Пошук") })
                    val matches = voices.filter { it.contains(query.trim(), ignoreCase = true) }
                    if (matches.isEmpty()) Hint("Голосів не знайдено")
                    Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
                        matches.forEach { voice ->
                            Row(Modifier.fillMaxWidth().clickable {
                                change(draft.copy(voice = voice))
                                picking = false
                            }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected == voice, onClick = null)
                                Spacer(Modifier.width(12.dp))
                                Text(voice.replaceFirstChar { it.uppercase() })
                            }
                        }
                    }
                }
            })
    }
}

@Composable private fun VoiceLevel(
    title: String, level: Int, labels: List<String>, enabled: Boolean, change: (Int) -> Unit
) {
    Column {
        Text(title + " · " + labels[level], style = MaterialTheme.typography.bodyMedium)
        Slider(value = level.toFloat(), onValueChange = { change(it.roundToInt()) },
            valueRange = 0f..4f, steps = 3, enabled = enabled)
    }
}

@Composable private fun VacuumSettings(rock: RockControl,activity: BridgeActivity,paired: Boolean,connect: ()->Unit) {
    val ui by rock.ui.collectAsStateWithLifecycle()
    val receiver by HomeReceiver.rockEnabled.collectAsStateWithLifecycle()
    val connection by HomeReceiver.label.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    fun work(block: ()->Unit) { scope.launch(Dispatchers.IO) { block() } }
    val colors=MaterialTheme.colorScheme
    val type=MaterialTheme.typography
    var email by rememberSaveable { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var forget by remember { mutableStateOf(false) }
    if(ui.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if(ui.hint.isNotBlank()) Text(ui.hint,color=if(ui.problem) colors.error else colors.primary,style=type.bodyMedium)
    if(!ui.paired) {
        Panel(true) {
            RobotArt()
            Text("Roborock S5 Max",style=type.headlineSmall,fontWeight=FontWeight.SemiBold)
            Text("Вибирай кімнати тут або проси ChatGPT запустити прибирання. Доступ до дзвінків не потрібен.")
        }
        Panel {
            Text(if(ui.sent) "Перевір пошту" else "Підключити пилосос",style=type.titleLarge)
            if(ui.sent) {
                Text("Код надіслано на $email")
                OutlinedTextField(code,{ code=it.filter(Char::isDigit).take(10) },Modifier.fillMaxWidth(),
                    label={Text("Код із листа")},singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.NumberPassword),
                    visualTransformation=PasswordVisualTransformation())
                Button({ work { rock.verify(code) } },Modifier.fillMaxWidth().heightIn(min=52.dp),enabled=!ui.busy && code.length>=4) { Text("Увійти") }
                TextButton({ code=""; work { rock.forget() } },enabled=!ui.busy) { Text("Змінити пошту або отримати новий код") }
            } else {
                OutlinedTextField(email,{ email=it },Modifier.fillMaxWidth(),singleLine=true,
                    label={Text("Електронна пошта Roborock")},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Email))
                Button({ work { rock.send(email) } },Modifier.fillMaxWidth().heightIn(min=52.dp),enabled=!ui.busy && email.contains("@")) { Text("Отримати код") }
            }
            Text("Дані входу передаються Roborock. Сесія зберігається зашифрованою на телефоні.",style=type.bodySmall)
        }
        return
    }
    MopPreferences(rock,activity)
    Panel {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("ChatGPT",style=type.titleMedium)
                Text(connection,style=type.bodySmall)
            }
            if(paired || receiver) Switch(receiver,{ activity.toggleHome(it) })
            else TextButton(connect) { Text("Підключити") }
        }
        Text("Дозволяє ChatGPT бачити стан і назви кімнат та керувати роботом. Фоновий приймач використовує заряд батареї. Android може призупинити його.",style=type.bodySmall)
    }
    TextButton({ forget=true },enabled=!ui.busy) { Text("Від’єднати Roborock",color=colors.error) }
    if(forget) AlertDialog(onDismissRequest={ forget=false },title={Text("Від’єднати Roborock?")},
        text={Text("Видалити сесію з телефона й вимкнути команди ChatGPT? Поточне прибирання продовжиться.")},
        confirmButton={ TextButton({ forget=false; activity.toggleHome(false); work { rock.forget() } }) { Text("Від’єднати") } },
        dismissButton={ TextButton({ forget=false }) { Text("Скасувати") } })
}

@Composable internal fun RobotArt() {
    val ink=MaterialTheme.colorScheme.onPrimaryContainer
    val accent=MaterialTheme.colorScheme.primary
    val surface=MaterialTheme.colorScheme.surface
    androidx.compose.foundation.Canvas(Modifier.size(80.dp)) {
        val r=size.minDimension*.43f
        drawCircle(ink.copy(alpha=.12f),r,center.copy(y=center.y+r*.12f))
        drawCircle(surface,r)
        drawCircle(ink.copy(alpha=.25f),r,style=androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
        val turret=center.copy(y=center.y-r*.24f)
        drawCircle(accent,r*.33f,turret)
        drawCircle(surface,r*.25f,turret)
        drawLine(accent,center.copy(x=center.x-r*.18f,y=center.y+r*.45f),center.copy(x=center.x+r*.18f,y=center.y+r*.45f),3.dp.toPx(),androidx.compose.ui.graphics.StrokeCap.Round)
    }
}

@Composable private fun HomeStatistics(tab:Int,rock:RockControl,control:LightControl,close:()->Unit) {
    if(tab==0) {
        val robot by rock.ui.collectAsStateWithLifecycle()
        val monitor by rock.cloth.state.collectAsStateWithLifecycle()
        val starting by rock.cloth.starting.collectAsStateWithLifecycle()
        if(robot.paired) {
            RobotStatsDialog(rock,!robot.busy && monitor==null && !starting,close)
            return
        }
    } else {
        val lights by control.ui.collectAsStateWithLifecycle()
        if(lights.paired) {
            run {
                val floors by control.floors.collectAsStateWithLifecycle()
                ComfortStats(control.heat,floors,close)
            }
            return
        }
    }
    AlertDialog(onDismissRequest=close,title={Text("Статистика")},
        text={ Text("Підключи "+(if(tab==0) "Roborock" else "Smart Life")+" в налаштуваннях цієї вкладки.") },
        confirmButton={ TextButton(close) { Text("Закрити") } })
}
