package com.kokororeader.app.tts

data class KokoroVoice(
    val id: Int,
    val code: String,
    val displayName: String,
    val accentGroup: String,
    val styleHint: String
)

object KokoroVoices {
    const val DEFAULT_VOICE_ID = 3 // af_heart

    val all: List<KokoroVoice> = listOf(
        // American Female
        KokoroVoice(3, "af_heart", "Heart", "American Female", "Warm & natural (recommended)"),
        KokoroVoice(2, "af_bella", "Bella", "American Female", "Clear & expressive"),
        KokoroVoice(6, "af_nicole", "Nicole", "American Female", "Soft & intimate"),
        KokoroVoice(1, "af_aoede", "Aoede", "American Female", "Crisp narrator"),
        KokoroVoice(5, "af_kore", "Kore", "American Female", "Bright & poised"),
        KokoroVoice(9, "af_sarah", "Sarah", "American Female", "Calm & steady"),
        KokoroVoice(7, "af_nova", "Nova", "American Female", "Lively & engaging"),
        KokoroVoice(10, "af_sky", "Sky", "American Female", "Light & airy"),
        KokoroVoice(4, "af_jessica", "Jessica", "American Female", "Conversational"),
        KokoroVoice(0, "af_alloy", "Alloy", "American Female", "Balanced & neutral"),
        KokoroVoice(8, "af_river", "River", "American Female", "Smooth & modern"),

        // American Male
        KokoroVoice(16, "am_michael", "Michael", "American Male", "Classic audiobook narrator"),
        KokoroVoice(14, "am_fenrir", "Fenrir", "American Male", "Deep & dramatic"),
        KokoroVoice(11, "am_adam", "Adam", "American Male", "Resonant & clear"),
        KokoroVoice(18, "am_puck", "Puck", "American Male", "Expressive storyteller"),
        KokoroVoice(13, "am_eric", "Eric", "American Male", "Warm & steady"),
        KokoroVoice(15, "am_liam", "Liam", "American Male", "Crisp & friendly"),
        KokoroVoice(12, "am_echo", "Echo", "American Male", "Calm & measured"),
        KokoroVoice(17, "am_onyx", "Onyx", "American Male", "Bold & authoritative"),

        // British Female
        KokoroVoice(21, "bf_emma", "Emma", "British Female", "Refined literary voice"),
        KokoroVoice(22, "bf_isabella", "Isabella", "British Female", "Warm British narration"),
        KokoroVoice(20, "bf_alice", "Alice", "British Female", "Clear & poised"),
        KokoroVoice(23, "bf_lily", "Lily", "British Female", "Gentle British tone"),

        // British Male
        KokoroVoice(26, "bm_george", "George", "British Male", "Classic British narrator"),
        KokoroVoice(24, "bm_daniel", "Daniel", "British Male", "Articulate & smooth"),
        KokoroVoice(25, "bm_fable", "Fable", "British Male", "Storybook warmth"),
        KokoroVoice(27, "bm_lewis", "Lewis", "British Male", "Deep British voice")
    )

    val groups: List<Pair<String, List<KokoroVoice>>> =
        all.groupBy { it.accentGroup }.toList()

    fun findById(id: Int): KokoroVoice {
        return all.firstOrNull { it.id == id } ?: all.first { it.id == DEFAULT_VOICE_ID }
    }
}
