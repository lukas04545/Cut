package app.cut.data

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
    val useClaude: Boolean,
    val state: ProjectState = ProjectState.WORKING,
    /** Why it failed, or a caveat about how the clips were found. */
    val message: String? = null,
    val clips: List<Clip> = emptyList(),
)

/** [fraction] is null while the amount of work is unknown. */
data class Progress(val label: String, val fraction: Float?)
