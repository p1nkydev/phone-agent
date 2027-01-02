package dev.phoneagent.lab

/** Fixed top-level information architecture; details belong to their section, not the bottom bar. */
internal enum class AgentPage(val title: String) {
    TODAY("Сьогодні"), PERSONAL("Я"), HOUSE("Дім"), AUTO("Авто"), FINANCE("Фінанси"),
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
        require(detailKey == null || (page in AgentNavigation.topLevelPages && detailKey.isNotBlank()))
        require(detailTitle == null || (detailKey != null && detailTitle.isNotBlank()))
    }

    val title: String get() = detailTitle ?: page.title
    val isTopLevel: Boolean get() = page in AgentNavigation.topLevelPages && detailKey == null
    val stateKey: String get() = page.name + ":" + detailKey.orEmpty()
}

/** Pure, deterministic stack logic shared by the Compose shell and tests. */
internal object AgentNavigation {
    val topLevelPages = listOf(
        AgentPage.TODAY, AgentPage.PERSONAL, AgentPage.HOUSE, AgentPage.AUTO, AgentPage.FINANCE,
    )

    fun initial(savedRoot: String?, legacyHouse: Boolean, openHome: Boolean): List<AgentRoute> {
        val savedPage = topLevelPages.firstOrNull { it.name == savedRoot }
        val root = when {
            openHome -> AgentPage.HOUSE
            savedPage != null -> savedPage
            legacyHouse -> AgentPage.HOUSE
            else -> AgentPage.TODAY
        }
        return listOf(AgentRoute(root))
    }

    fun navigate(stack: List<AgentRoute>, next: AgentRoute): List<AgentRoute> {
        require(stack.isNotEmpty() && stack.first().isTopLevel)
        if (next.isTopLevel) return listOf(next)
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
        saved.chunked(3).map {
            AgentRoute(AgentPage.valueOf(it[0]), it[1].ifEmpty { null }, it[2].ifEmpty { null })
        }.also { routes ->
            require(routes.first().isTopLevel && routes.drop(1).none { it.isTopLevel })
            require(routes.map { it.stateKey }.distinct().size == routes.size)
        }
    }.getOrElse { listOf(AgentRoute(AgentPage.TODAY)) }
}
