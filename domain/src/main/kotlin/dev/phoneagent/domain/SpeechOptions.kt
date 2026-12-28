package dev.phoneagent.domain

object VoiceCatalog {
    val realtime = listOf("marin", "cedar")
    val live = realtime + (
        "aabha alloy ash bailin ballad beacon bossa brise calandria cinder compas coral delta destello " +
        "echo flitz gleam halo harema hornero juni lino luciernaga meridian nader nira noeul nuri orkun " +
        "pearl quartz ripple sage sandeul senda shida shimmer sillage stone tanyang tempo verse vesper willow yaz yomna"
    ).split(" ")

    fun voices(model: String) = if (model == VoiceModel.LIVE.apiName) live else realtime
    fun select(model: String, voice: String) = voice.takeIf { it in voices(model) } ?: "marin"
}

enum class SpeakingMood(val label: String, val energy: Int, val pace: Int, val direction: String) {
    DRY("Байдужий", 0, 1, "Sound matter-of-fact, slightly tired, as on a routine call. No audible smile or forced cheer. Stay polite."),
    CALM("Спокійний", 1, 2, "Sound composed and attentive. Leave a short natural pause before answering."),
    FRIENDLY("Дружній", 3, 2, "Sound warm and approachable, with a gentle smile."),
    BUSINESS("Діловий", 1, 3, "Sound precise, concise and professional. Get straight to the point.");

    companion object {
        fun restore(value: String?) = entries.firstOrNull { it.name == value } ?: DRY
    }
}

object DeliveryControls {
    val emotions = listOf("Майже без емоцій", "Стримано", "Помірно", "Виразно", "Дуже виразно")
    val tempos = listOf("Повільно", "Неквапливо", "Звичайно", "Жваво", "Швидко")
    private val dynamics = listOf("almost flat with minimal pitch variation", "subdued", "moderately expressive",
        "expressive", "very expressive but never theatrical")
    private val rates = listOf("slow with deliberate pauses", "unhurried", "normal conversational",
        "brisk", "fast but clearly articulated")

    fun prompt(profile: AssistantProfile): String {
        val p = profile.normalized()
        return "Delivery: " + p.mood.direction + " For pitch and speed prioritize these controls: intonation " +
            dynamics[p.emotion] + ", pace " + rates[p.tempo] + "."
    }
}
