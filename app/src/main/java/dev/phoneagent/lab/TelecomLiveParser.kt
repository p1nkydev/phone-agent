package dev.phoneagent.lab

/**
 * Pure parser for the live Telecom mCalls section. Never parse event history or return raw
 * lines, phone handles or account metadata. A missing/truncated or unfamiliar section is
 * not equivalent to zero calls.
 */
internal object TelecomLiveParser {
    data class SelectedSim(val component: String, val id: String, val user: String)
    enum class Account { MATCH, PENDING, OTHER, UNKNOWN }
    data class LiveCall(
        val id: String,
        val state: String,
        val account: Account,
        val isolated: Boolean,
        val incoming: Boolean,
        val voip: Boolean
    )
    sealed interface Result {
        data class Calls(val calls: List<LiveCall>) : Result
        data class Unavailable(val shape: String) : Result
    }

    val outgoingStates = setOf("CONNECTING", "DIALING", "SELECT_PHONE_ACCOUNT")
    private val supportedStates = outgoingStates + setOf(
        "NEW", "ACTIVE", "RINGING", "ON_HOLD", "HOLDING", "DISCONNECTED",
        "DISCONNECTING", "ABORTED", "ANSWERED", "PULLING", "PULLING_CALL",
        "AUDIO_PROCESSING", "SIMULATED_RINGING"
    )
    private val recordStart = Regex("^\\[?\\s*Call\\s+id\\s*=", RegexOption.IGNORE_CASE)
    private val callId = Regex("^\\[?\\s*Call\\s+id\\s*=\\s*([A-Za-z0-9@_.:\\-]{1,80})(?=\\s*[,\\]])", RegexOption.IGNORE_CASE)
    private val state = Regex("(?:^|[,\\s\\[])state\\s*=\\s*([A-Za-z_ -]{1,40})(?=\\s*[,\\]])", RegexOption.IGNORE_CASE)
    private val account = Regex(
        "(?:^|[,\\s])(?:tpac|targetPhoneAccountHandle|targetPhoneAccount)\\s*=\\s*(.*?)" +
            "(?=\\s*,\\s*(?:cmgr|connectionManagerPhoneAccountHandle|handle|vidst|childs|children|has_parent|hasParent|cap|prop|voip|direction)\\s*(?:=|\\()|\\s*\\]\\s*(?:,|$))",
        RegexOption.IGNORE_CASE
    )
    private val component = Regex("(?:ComponentInfo\\s*\\{\\s*)?([A-Za-z0-9_.$]+/[A-Za-z0-9_.$]+)(?:\\s*\\})?")
    private val user = Regex("UserHandle\\s*\\{\\s*([0-9]+)\\s*\\}")
    private val children = Regex("(?:^|[,\\s])(?:childs|children|childCount)\\s*(?:\\(\\s*|=\\s*)([0-9]+)\\s*\\)?(?=\\s*[,\\]])", RegexOption.IGNORE_CASE)
    private val parent = Regex("(?:^|[,\\s])(?:has_parent|hasParent)\\s*(?:\\(\\s*|=\\s*)(true|false)\\s*\\)?(?=\\s*[,\\]])", RegexOption.IGNORE_CASE)
    private val voip = Regex("(?:^|[,\\s])(?:voip|isVoip)\\s*=\\s*(true|false)(?=\\s*[,\\]]|\\s*$)", RegexOption.IGNORE_CASE)
    private val direction = Regex("(?:^|[,\\s])(?:direction|callDirection)\\s*=\\s*([A-Z_]+)(?=\\s*[,\\]]|\\s*$)", RegexOption.IGNORE_CASE)
    private val continuation = Regex("^(?:[,\\]]|(?:state|tpac|targetPhoneAccountHandle|targetPhoneAccount|cmgr|connectionManagerPhoneAccountHandle|handle|vidst|childs|children|childCount|has_parent|hasParent|cap|prop|voip|direction|callDirection)\\s*(?:=|\\())", RegexOption.IGNORE_CASE)

    private fun normalizedComponent(value: String): String {
        val packageName = value.substringBefore('/')
        val cls = value.substringAfter('/', "")
        return if (cls.startsWith(".")) "$packageName/$packageName$cls" else "$packageName/$cls"
    }

    /**
     * Match selected account's exact component + ID + user. Telecom's SIM account
     * representation contains the subscription-ID token, not the phone number. No match
     * if Android redacts/omits it. A same-component different SIM is a hard mismatch.
     */
    private fun classifyAccount(raw: String?, selected: SelectedSim): Account {
        val value = raw?.trim() ?: return Account.UNKNOWN
        if (value.equals("null", true) || value.equals("none", true)) return Account.PENDING
        val part = component.find(value) ?: return Account.UNKNOWN
        if (normalizedComponent(part.groupValues[1]) != normalizedComponent(selected.component)) return Account.OTHER
        val userMatch = user.find(value) ?: return Account.UNKNOWN
        val actualUser = userMatch.groupValues[1]
        val expectedUser = user.find(selected.user)?.groupValues?.get(1) ?: selected.user
        if (actualUser != expectedUser) return Account.OTHER
        if (userMatch.range.first <= part.range.last) return Account.UNKNOWN
        val id = value.substring(part.range.last + 1, userMatch.range.first)
            .trim().trim(',').trim()
            .removePrefix("id=").removeSuffix("user=").trim().trim(',').trim()
        if (id.isEmpty() || id.contains('*') || id.contains('<') || id.contains('>') ||
            id.contains("redact", true) || id.contains("null", true)) return Account.UNKNOWN
        return if (id == selected.id) Account.MATCH else Account.OTHER
    }

    private fun parseRecord(record: String, index: Int, selected: SelectedSim?): Result {
        val id = callId.find(record)?.groupValues?.get(1)
        val stateName = state.find(record)?.groupValues?.get(1)?.trim()?.uppercase()
            ?.replace(' ', '_')?.replace('-', '_')?.removePrefix("STATE_")?.removePrefix("CALL_STATE_")
        if (id == null || stateName == null || stateName !in supportedStates) {
            // Only fixed shape tokens; do not return IDs, state text, handles, or dumps.
            return Result.Unavailable("row${index}_id${if (id != null) 1 else 0}_state${if (stateName != null) 1 else 0}_known${if (stateName != null && stateName in supportedStates) 1 else 0}")
        }
        val actualAccount = if (selected != null) classifyAccount(account.find(record)?.groupValues?.get(1), selected)
            else Account.UNKNOWN
        val childrenCount = children.find(record)?.groupValues?.get(1)
        val hasParent = parent.find(record)?.groupValues?.get(1)
        val isVoip = voip.find(record)?.groupValues?.get(1).equals("true", true)
        val isIncoming = direction.find(record)?.groupValues?.get(1)?.uppercase()?.endsWith("INCOMING") == true
        // Exact SIM identity plus sole isolated call and MODE_IN_CALL are checked by
        // caller. AOSP older versions omit the optional voip suffix; explicit true fails.
        val isolated = childrenCount == "0" && hasParent.equals("false", true)
        return Result.Calls(listOf(LiveCall(id, stateName, actualAccount, isolated, isIncoming, isVoip)))
    }

    fun parse(lines: Sequence<String>, selected: SelectedSim? = null): Result {
        var baseIndent = -1
        var rowIndent = -1
        var pending: String? = null
        val calls = mutableListOf<LiveCall>()
        var readLines = 0
        fun flush(): Result.Unavailable? {
            val row = pending ?: return null
            pending = null
            return when (val parsed = parseRecord(row, calls.size + 1, selected)) {
                is Result.Unavailable -> parsed
                is Result.Calls -> {
                    calls.addAll(parsed.calls)
                    if (calls.size > 16) Result.Unavailable("too_many_live_calls") else null
                }
            }
        }

        for (line in lines) {
            if (++readLines > 2500) return Result.Unavailable("line_budget_exceeded")
            if (line.length > 16384) return Result.Unavailable("line_too_long")
            val trimmed = line.trim()
            if (trimmed.startsWith("***") && trimmed.contains("timeout", true))
                return Result.Unavailable("dump_timeout")
            val indent = line.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) line.length else it }
            if (baseIndent < 0) {
                if (trimmed == "mCalls:") baseIndent = indent
                else if (trimmed == "mCalls: []") {
                    // Explicit empty-list notation (some vendor wrappers).
                    return Result.Calls(emptyList())
                }
                continue
            }
            if (trimmed.isEmpty()) continue
            if (indent <= baseIndent) {
                // A complete live section must be followed by another sibling section.
                // Don't treat an ended/timeout dump or unindented wrapped row as empty.
                if (recordStart.containsMatchIn(trimmed) || continuation.containsMatchIn(trimmed))
                    return Result.Unavailable("unexpected_row_indent")
                flush()?.let { return it }
                return Result.Calls(calls)
            }
            if (recordStart.containsMatchIn(trimmed)) {
                flush()?.let { return it }
                rowIndent = indent
                pending = trimmed
                continue
            }
            if (pending != null && (indent > rowIndent || continuation.containsMatchIn(trimmed))) {
                val combined = "${pending.orEmpty()} $trimmed"
                if (combined.length > 16384) return Result.Unavailable("row_too_long")
                pending = combined
                continue
            }
            // Unknown row shape may be another live call, so never ignore it.
            return Result.Unavailable("unrecognized_live_row_${calls.size + 1}_record${if (pending != null) 1 else 0}_state${if (trimmed.contains("state", true)) 1 else 0}_id${if (trimmed.contains("id=", true)) 1 else 0}")
        }
        return Result.Unavailable(if (baseIndent < 0) "no_live_section" else "incomplete_live_section")
    }
}
