package dev.phoneagent.lab

/** Voice model selection is snapped when the receiver is armed. */
internal enum class VoiceModel(val apiName: String, val label: String, val description: String) {
    LIVE("gpt-live-1.1", "GPT-Live-1.1", "Full-duplex · експериментальний режим · \$0.05/хв + модель для завдань"),
    QUALITY("gpt-realtime-2.1", "GPT-Realtime-2.1", "Якість · складні завдання та переговори"),
    ECONOMY("gpt-realtime-2.1-mini", "GPT-Realtime-2.1 mini", "Економія · прості дзвінки"),
    CLASSIC("gpt-realtime-1.5", "GPT-Realtime-1.5", "Альтернативна модель · швидкі відповіді");

    companion object {
        fun fromApiName(value: String?): VoiceModel = entries.firstOrNull { it.apiName == value } ?: QUALITY
    }
}
