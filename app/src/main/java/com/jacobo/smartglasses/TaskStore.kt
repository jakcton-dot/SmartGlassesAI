package com.jacobo.smartglasses

import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Una tarea / deber / pendiente. */
class TaskItem(
    val id: Long,
    title: String,
    description: String,
    done: Boolean,
    val createdAt: Long,
    due: String?,
    completedAt: Long?
) {
    var title by mutableStateOf(title)
    var description by mutableStateOf(description)
    var done by mutableStateOf(done)

    /** Fecha límite en formato AAAA-MM-DD, o null. */
    var due by mutableStateOf(due)
    var completedAt by mutableStateOf(completedAt)

    /** "hoy", "mañana", "vie 18 dic"… */
    fun dueLabel(): String? {
        val date = due?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return null
        val today = LocalDate.now()
        return when (date) {
            today -> "hoy"
            today.plusDays(1) -> "mañana"
            today.minusDays(1) -> "ayer"
            else -> date.format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.forLanguageTag("es-CO")))
        }
    }

    fun isOverdue(): Boolean {
        val date = due?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return false
        return !done && date.isBefore(LocalDate.now())
    }
}

/**
 * Guarda las tareas en el celular (archivo tareas.json). Una sola copia
 * para toda la app: la pantalla de Tareas y Even ven lo mismo.
 */
class TaskStore private constructor(context: Context) {

    companion object {
        @Volatile
        private var instance: TaskStore? = null

        fun get(context: Context): TaskStore =
            instance ?: synchronized(this) {
                instance ?: TaskStore(context.applicationContext).also { instance = it }
            }
    }

    private val file = File(context.filesDir, "tareas.json")
    val tasks = mutableStateListOf<TaskItem>()
    private var nextId = 1L

    init {
        load()
    }

    /** Pendientes: primero las que tienen fecha (la más próxima arriba), luego las demás. */
    fun pending(): List<TaskItem> =
        tasks.filter { !it.done }.sortedWith(compareBy<TaskItem>({ it.due ?: "9999" }, { it.createdAt }))

    fun completed(): List<TaskItem> =
        tasks.filter { it.done }.sortedByDescending { it.completedAt ?: 0L }

    fun add(title: String, description: String = "", due: String? = null): TaskItem {
        val task = TaskItem(nextId++, title.trim().replaceFirstChar { it.uppercase() }, description.trim(), false,
            System.currentTimeMillis(), due?.takeIf { isValidDate(it) }, null)
        tasks.add(task)
        save()
        return task
    }

    fun setDone(task: TaskItem, done: Boolean) {
        task.done = done
        task.completedAt = if (done) System.currentTimeMillis() else null
        save()
    }

    fun updateTitle(task: TaskItem, title: String) {
        task.title = title
        save()
    }

    fun updateDescription(task: TaskItem, description: String) {
        task.description = description
        save()
    }

    fun appendToDescription(task: TaskItem, text: String) {
        task.description = if (task.description.isBlank()) text.trim() else task.description.trimEnd() + "\n\n" + text.trim()
        save()
    }

    fun setDue(task: TaskItem, due: String?) {
        task.due = due?.takeIf { isValidDate(it) }
        save()
    }

    fun remove(task: TaskItem) {
        tasks.remove(task)
        save()
    }

    fun clearCompleted() {
        tasks.removeAll { it.done }
        save()
    }

    /**
     * Busca la tarea que más se parece a lo que dijo el usuario
     * ("la de química" → "Estudiar para el examen de química").
     */
    fun find(query: String, preferPending: Boolean = true): TaskItem? {
        val q = PhoneActions.normalize(query)
        if (q.isBlank()) return null
        val qWords = q.split(' ').filter { it.length > 2 }
        val candidates = if (preferPending) tasks.sortedBy { it.done } else tasks.toList()
        return candidates
            .map { task ->
                val t = PhoneActions.normalize(task.title)
                val score = when {
                    t == q -> 100
                    t.contains(q) || q.contains(t) -> 80
                    else -> qWords.count { t.contains(it) } * 20
                }
                task to score
            }
            .filter { it.second > 0 }
            .maxWithOrNull(compareBy<Pair<TaskItem, Int>>({ it.second }, { if (it.first.done) 0 else 1 }))
            ?.first
    }

    /** Resumen de las tareas para que Gemini las conozca. */
    fun summaryForAi(): String {
        val pending = pending()
        val done = completed().take(5)
        if (pending.isEmpty() && done.isEmpty()) return "No hay tareas guardadas."
        return buildString {
            append("Pendientes (${pending.size}):\n")
            pending.forEach { t ->
                append("- ${t.title}")
                t.due?.let { append(" (para $it)") }
                if (t.description.isNotBlank()) append(": ${t.description.take(200)}")
                append("\n")
            }
            if (done.isNotEmpty()) {
                append("Terminadas recientemente:\n")
                done.forEach { append("- ${it.title}\n") }
            }
        }
    }

    private fun isValidDate(text: String): Boolean = runCatching { LocalDate.parse(text) }.isSuccess

    // ----- Archivo -----

    private fun load() {
        if (!file.exists()) return
        try {
            val array = JSONArray(file.readText())
            for (i in 0 until array.length()) {
                val o = array.getJSONObject(i)
                val id = o.getLong("id")
                tasks.add(
                    TaskItem(
                        id = id,
                        title = o.optString("title"),
                        description = o.optString("description"),
                        done = o.optBoolean("done"),
                        createdAt = o.optLong("createdAt"),
                        due = o.optString("due").ifBlank { null },
                        completedAt = if (o.has("completedAt")) o.optLong("completedAt") else null
                    )
                )
                if (id >= nextId) nextId = id + 1
            }
        } catch (e: Exception) {
            Log.e("SmartGlassesAI", "No se pudieron leer las tareas", e)
        }
    }

    private fun save() {
        try {
            val array = JSONArray()
            tasks.forEach { t ->
                array.put(JSONObject().apply {
                    put("id", t.id)
                    put("title", t.title)
                    put("description", t.description)
                    put("done", t.done)
                    put("createdAt", t.createdAt)
                    t.due?.let { put("due", it) }
                    t.completedAt?.let { put("completedAt", it) }
                })
            }
            file.writeText(array.toString())
        } catch (e: Exception) {
            Log.e("SmartGlassesAI", "No se pudieron guardar las tareas", e)
        }
    }
}
