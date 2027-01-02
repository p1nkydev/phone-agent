package dev.phoneagent.lab

/** Fixed top-level information architecture; details belong to their section, not the bottom bar. */
internal enum class AgentPage(val title: String) {
    TODAY("Сьогодні"), PERSONAL("Я"), ASSETS("Майно"), HOUSE("Дім"), AUTO("Авто"), FINANCE("Фінанси"),
    CALLS("Дзвінки"), SETTINGS("Налаштування"), CONNECT("Підключення"),
    FLOOR_SETTINGS("Тепла підлога"), VACUUM_SETTINGS("Roborock"), LIGHT_SETTINGS("Smart Life"),
    PHONE("Доступ до телефону"), ASSISTANT("Асистент"), DIAGNOSTICS("Діагностика"),
    STORAGE_DIAGNOSTIC("Перевірка локальних даних"), SCHEDULE_DIAGNOSTIC("Перевірка планувальника"), HISTORY("Історія")
}

/**
 * A feature can add its own detailKey without editing the shell. Keys are local stable IDs, not
 * display text or secrets. [title] is optional toolbar text; a detail receives a system back action.
 */
internal data class AgentRoute(
    val page: AgentPage,
    val detailKey: String? = null,
    val detailTitle: String? = null,
) {
    init {
        require(detailKey == null || (page in AgentNavigation.sectionPages && detailKey.isNotBlank()))
        require(detailTitle == null || (detailKey != null && detailTitle.isNotBlank()))
    }

    val rootTab: AgentPage get() = if (page in AgentNavigation.assetPages) AgentPage.ASSETS else page
    val title: String get() = detailTitle ?: if (isTopLevel) rootTab.title else page.title
    val isTopLevel: Boolean get() = rootTab in AgentNavigation.topLevelPages && detailKey == null
    val stateKey: String get() = page.name + ":" + detailKey.orEmpty()
}

/** Pure, deterministic stack logic shared by the Compose shell and tests. */
internal object AgentNavigation {
    val topLevelPages = listOf(
        AgentPage.TODAY, AgentPage.PERSONAL, AgentPage.ASSETS, AgentPage.FINANCE, AgentPage.CALLS,
    )
    val assetPages = listOf(AgentPage.HOUSE, AgentPage.AUTO)
    val sectionPages = topLevelPages.filterNot { it == AgentPage.ASSETS } + assetPages

    /** Existing HOUSE/AUTO remain saved and addressable sections inside one Assets tab. */
    fun assetRoot(savedSegment: String?): AgentPage =
        assetPages.firstOrNull { it.name == savedSegment } ?: AgentPage.HOUSE

    fun housePagerInitial(previous: Int): Int = previous.takeIf { it in 0..2 } ?: 0


    fun initial(savedRoot: String?, legacyHouse: Boolean, openHome: Boolean): List<AgentRoute> {
        val savedPage = sectionPages.firstOrNull { it.name == savedRoot }
        val root = when {
            openHome -> AgentPage.HOUSE
            savedPage != null -> savedPage
            savedRoot == AgentPage.ASSETS.name -> AgentPage.HOUSE
            legacyHouse -> AgentPage.HOUSE
            else -> AgentPage.TODAY
        }
        return listOf(AgentRoute(root))
    }

    fun navigate(stack: List<AgentRoute>, next: AgentRoute): List<AgentRoute> {
        require(stack.isNotEmpty() && stack.first().isTopLevel)
        if (next.isTopLevel) {
            if (next.page == AgentPage.ASSETS) {
                val previousSegment = stack.first().page.takeIf { it in assetPages } ?: AgentPage.HOUSE
                return listOf(AgentRoute(previousSegment))
            }
            return listOf(next)
        }
        val existing = stack.indexOfLast { it.stateKey == next.stateKey }
        return if (existing >= 0) stack.take(existing) + next else stack + next
    }

    fun isCurrent(stack: List<AgentRoute>, page: AgentPage): Boolean =
        stack.lastOrNull() == AgentRoute(page)

    fun canGoBack(stack: List<AgentRoute>): Boolean =
        stack.isNotEmpty() && (stack.size > 1 || stack.last().page != AgentPage.TODAY)

    fun back(stack: List<AgentRoute>): List<AgentRoute> =
        if (stack.size > 1) stack.dropLast(1) else listOf(AgentRoute(AgentPage.TODAY))

    // Flatten to Bundle-supported strings. Invalid or obsolete saved stacks fall back safely.
    fun save(stack: List<AgentRoute>): List<String> = stack.flatMap {
        listOf(it.page.name, it.detailKey.orEmpty(), it.detailTitle.orEmpty())
    }

    fun restore(saved: List<String>): List<AgentRoute> = runCatching {
        require(saved.isNotEmpty() && saved.size % 3 == 0)
        val parsed = saved.chunked(3).map {
            val page = AgentPage.valueOf(it[0]).let { p -> if (p == AgentPage.ASSETS) AgentPage.HOUSE else p }
            AgentRoute(page, it[1].ifEmpty { null }, it[2].ifEmpty { null })
        }
        // Old versions could keep Calls nested under another root. It is now a real bottom tab.
        val oldCalls = parsed.indexOfFirst { it.isTopLevel && it.page == AgentPage.CALLS }
        val routes = if (oldCalls > 0) parsed.drop(oldCalls) else parsed
        require(routes.first().isTopLevel && routes.drop(1).none { it.isTopLevel })
        require(routes.map { it.stateKey }.distinct().size == routes.size)
        routes
    }.getOrElse { listOf(AgentRoute(AgentPage.TODAY)) }
}
