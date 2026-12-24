package app.cut.data

import app.cut.core.ChatFormat
import app.cut.core.ClipLength
import kotlinx.serialization.Serializable

enum class Language(val label: String, val model: String) {
    ENGLISH("English", "vosk-model-small-en-us-0.15"),
    GERMAN("German", "vosk-model-small-de-0.15"),
    SPANISH("Spanish", "vosk-model-small-es-0.42"),
    FRENCH("French", "vosk-model-small-fr-0.22"),
    ITALIAN("Italian", "vosk-model-small-it-0.22"),
    PORTUGUESE("Portuguese", "vosk-model-small-pt-0.3"),
    DUTCH("Dutch", "vosk-model-small-nl-0.22"),
    POLISH("Polish", "vosk-model-small-pl-0.22"),
    TURKISH("Turkish", "vosk-model-small-tr-0.3"),
    RUSSIAN("Russian", "vosk-model-small-ru-0.22"),
    HINDI("Hindi", "vosk-model-small-hi-0.22"),
}

/** Language models that run on the phone. Files are pinned to a revision, so [bytes] and [sha256] always match. */
enum class LocalLlm(
    val label: String,
    val url: String,
    val bytes: Long,
    val sha256: String,
    /** Less memory than this and Android is likely to kill the app halfway. */
    val minRamBytes: Long,
    val format: ChatFormat,
    /** The small model sometimes turns a statement into its opposite, which must not end up on someone's clip. */
    val writesHeadlines: Boolean,
) {
    SMALL(
        "Qwen3.5 0.8B",
        "https://huggingface.co/litert-community/Qwen3.5-0.8B/resolve/29e0c6c28418dfc282f9672fbb772c77dfac2db0/Qwen3.5-0.8B_dynamic_wi8_afp32.litertlm",
        790_659_072, "63f10ec01fcc6b8fbe36612658593ae99c2b369cada6558f6e18b28ca01824c4",
        3_500_000_000, ChatFormat.QWEN, writesHeadlines = false,
    ),
    LARGE(
        "Gemma 4 E2B",
        "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/c6a1202a829ddd234650c1adaebfa7215c935c8b/gemma-4-E2B-it.litertlm",
        2_481_831_936, "3bbd6af6e175fec302cf1a0ebbbf13a0dd15a446215e20abec980042d9f27415",
        5_500_000_000, ChatFormat.GEMMA, writesHeadlines = true,
    ),
}

/** Who decides which passages become clips. */
@Serializable
enum class Picker(val label: String, val llm: LocalLlm? = null) {
    QUICK("Quick"),
    SMALL_AI("Small AI", LocalLlm.SMALL),
    LARGE_AI("Large AI", LocalLlm.LARGE),
    CLAUDE("Claude"),
}

@Serializable
enum class Framing(val label: String) { FOLLOW("Follow speaker"), MANUAL("Fixed"), FIT("Whole frame") }

@Serializable
enum class CaptionStyle(val label: String) { POP("Pop"), BOX("Box"), CLEAN("Clean"), NONE("Off") }

@Serializable
data class Clip(
    val id: String,
    val startMs: Long,
    val endMs: Long,
    val title: String,
    val score: Int,
    val reasons: List<String>,
    val framing: Framing = Framing.FOLLOW,
    /** Crop centre for [Framing.MANUAL], as a fraction of the frame width. */
    val manualX: Float = 0.5f,
    val captions: CaptionStyle = CaptionStyle.POP,
    val showTitle: Boolean = true,
    /** Where the last export of exactly this version was saved. Cleared by every edit. */
    val exportedUri: String? = null,
    val exportError: String? = null,
)

@Serializable
enum class ProjectState { WORKING, READY, FAILED }

@Serializable
data class Project(
    val id: String,
    val name: String,
    val uri: String,
    val durationMs: Long,
    /** Upright dimensions, after applying the file's rotation. */
    val width: Int,
    val height: Int,
    val createdAt: Long,
    val language: Language,
    val length: ClipLength,
    val picker: Picker = Picker.QUICK,
    val state: ProjectState = ProjectState.WORKING,
    /** Why it failed, or a caveat about how the clips were found. */
    val message: String? = null,
    val clips: List<Clip> = emptyList(),
)

/** [fraction] is null while the amount of work is unknown. */
data class Progress(val label: String, val fraction: Float?)
