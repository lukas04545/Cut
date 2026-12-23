package app.cut.data

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import app.cut.core.Transcript
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import java.io.File

/** Projects live as JSON files under filesDir/projects/<id>; the lists here mirror them for the UI. */
object Store {
    val json = Json { ignoreUnknownKeys = true }
    private lateinit var root: File
    private val _projects = MutableStateFlow<List<Project>>(emptyList())
    val projects: StateFlow<List<Project>> = _projects

    /** Progress of running work, keyed by project id or clip id. */
    val progress = MutableStateFlow<Map<String, Progress>>(emptyMap())

    fun init(context: Context) {
        root = File(context.filesDir, "projects").apply { mkdirs() }
        _projects.value = root.listFiles().orEmpty().mapNotNull { dir ->
            try {
                json.decodeFromString<Project>(AtomicFile(File(dir, "project.json")).readFully().decodeToString())
            } catch (e: Exception) {
                Log.w("Store", "Skipping unreadable project ${dir.name}", e)
                null
            }
        }.sortedByDescending { it.createdAt }
    }

    fun dir(projectId: String) = File(root, projectId)
    fun thumbnail(projectId: String, name: String) = File(dir(projectId), "$name.jpg")
    fun project(id: String) = _projects.value.find { it.id == id }

    @Synchronized
    fun add(project: Project) {
        dir(project.id).mkdirs()
        write(project)
        _projects.update { listOf(project) + it }
    }

    /** Applies [change] to the current version. Does nothing if the project was deleted meanwhile. */
    @Synchronized
    fun update(id: String, change: (Project) -> Project) {
        val changed = change(project(id) ?: return)
        write(changed)
        _projects.update { list -> list.map { if (it.id == id) changed else it } }
    }

    fun updateClip(projectId: String, clipId: String, change: (Clip) -> Clip) = update(projectId) { p ->
        p.copy(clips = p.clips.map { if (it.id == clipId) change(it) else it })
    }

    @Synchronized
    fun delete(id: String) {
        _projects.update { list -> list.filter { it.id != id } }
        dir(id).deleteRecursively()
    }

    fun transcript(projectId: String): Transcript? = File(dir(projectId), "transcript.json")
        .takeIf { it.exists() }?.let { json.decodeFromString(it.readText()) }

    fun saveTranscript(projectId: String, transcript: Transcript) =
        writeAtomically(File(dir(projectId), "transcript.json"), json.encodeToString(transcript))

    fun setProgress(id: String, value: Progress?) = progress.update { if (value == null) it - id else it + (id to value) }

    fun writeAtomically(file: File, text: String) {
        val atomic = AtomicFile(file)
        val out = atomic.startWrite()
        try {
            out.write(text.toByteArray())
            atomic.finishWrite(out)
        } catch (e: Exception) {
            atomic.failWrite(out)
            throw e
        }
    }

    private fun write(project: Project) = writeAtomically(File(dir(project.id), "project.json"), json.encodeToString(project))
}
