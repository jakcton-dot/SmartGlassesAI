package com.jacobo.smartglasses

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.LocalDate

// ---------------------------------------------------------------------------
// APARTADO: Tareas (deberes y pendientes)
//   - Agrégalas aquí o díselas a Even: «Even, agrega tarea: estudiar química para el viernes».
//   - Tácha las terminadas con el cuadrito o diciéndole a Even «ya terminé la de química».
//   - Cada tarea tiene una descripción para notas y recomendaciones.
// ---------------------------------------------------------------------------

@Composable
fun TasksScreen(modifier: Modifier, even: EvenEngine) {
    val c = MaterialTheme.colorScheme
    val store = even.tasks
    var newTitle by rememberSaveable { mutableStateOf("") }
    var expandedId by rememberSaveable { mutableStateOf<Long?>(null) }
    var showCompleted by rememberSaveable { mutableStateOf(false) }

    // Se recalculan cuando cambia la lista o una tarea.
    val pending = store.pending()
    val completed = store.completed()

    fun addTask() {
        if (newTitle.isBlank()) return
        val task = store.add(newTitle)
        newTitle = ""
        expandedId = task.id
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Tareas", color = c.onBackground, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(
                    when (pending.size) {
                        0 -> "No tienes pendientes. 🎉"
                        1 -> "Tienes 1 pendiente."
                        else -> "Tienes ${pending.size} pendientes."
                    },
                    color = c.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }

        // Agregar
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = newTitle,
                    onValueChange = { newTitle = it },
                    placeholder = { Text("Nueva tarea…") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { addTask() }),
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                Button(onClick = { addTask() }, enabled = newTitle.isNotBlank()) { Text("+") }
            }
        }
        item {
            Text(
                "También puedes decirle a Even: «agrega tarea: estudiar para el examen de química el viernes», " +
                    "«ya terminé la de química» o «dame recomendaciones para el ensayo».",
                color = c.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
        }

        // Pendientes
        items(pending, key = { it.id }) { task ->
            TaskCard(
                task = task,
                expanded = expandedId == task.id,
                suggesting = even.suggestingFor == task.id,
                onToggleExpand = { expandedId = if (expandedId == task.id) null else task.id },
                onDone = { store.setDone(task, it) },
                onDescription = { store.updateDescription(task, it) },
                onTitle = { store.updateTitle(task, it) },
                onDue = { store.setDue(task, it) },
                onSuggest = { even.suggestForTask(task) },
                onDelete = {
                    store.remove(task)
                    if (expandedId == task.id) expandedId = null
                }
            )
        }

        // Terminadas
        if (completed.isNotEmpty()) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { showCompleted = !showCompleted }) {
                        Text((if (showCompleted) "▾ " else "▸ ") + "Terminadas (${completed.size})")
                    }
                    Spacer(Modifier.weight(1f))
                    if (showCompleted) {
                        TextButton(onClick = { store.clearCompleted() }) { Text("Borrar terminadas") }
                    }
                }
            }
            if (showCompleted) {
                items(completed, key = { it.id }) { task ->
                    TaskCard(
                        task = task,
                        expanded = expandedId == task.id,
                        suggesting = false,
                        onToggleExpand = { expandedId = if (expandedId == task.id) null else task.id },
                        onDone = { store.setDone(task, it) },
                        onDescription = { store.updateDescription(task, it) },
                        onTitle = { store.updateTitle(task, it) },
                        onDue = { store.setDue(task, it) },
                        onSuggest = {},
                        onDelete = {
                            store.remove(task)
                            if (expandedId == task.id) expandedId = null
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun TaskCard(
    task: TaskItem,
    expanded: Boolean,
    suggesting: Boolean,
    onToggleExpand: () -> Unit,
    onDone: (Boolean) -> Unit,
    onDescription: (String) -> Unit,
    onTitle: (String) -> Unit,
    onDue: (String?) -> Unit,
    onSuggest: () -> Unit,
    onDelete: () -> Unit
) {
    val c = MaterialTheme.colorScheme
    Card(
        colors = CardDefaults.cardColors(containerColor = c.surface),
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, if (expanded) c.primary.copy(alpha = 0.6f) else c.outlineVariant)
    ) {
        Column(Modifier.fillMaxWidth()) {
            // Fila principal: casilla + título
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpand)
                    .padding(end = 12.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(checked = task.done, onCheckedChange = onDone)
                Column(Modifier.weight(1f)) {
                    Text(
                        task.title,
                        color = if (task.done) c.onSurfaceVariant else c.onSurface,
                        style = MaterialTheme.typography.titleMedium,
                        textDecoration = if (task.done) TextDecoration.LineThrough else TextDecoration.None
                    )
                    val due = task.dueLabel()
                    if (due != null || (!expanded && task.description.isNotBlank())) {
                        Text(
                            listOfNotNull(
                                due?.let { (if (task.isOverdue()) "⚠ venció " else "📅 ") + it },
                                task.description.takeIf { !expanded && it.isNotBlank() }?.lines()?.firstOrNull()
                            ).joinToString("  ·  "),
                            color = if (task.isOverdue()) c.error else c.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Text(if (expanded) "▴" else "▾", color = c.onSurfaceVariant)
            }

            // Detalle
            AnimatedVisibility(visible = expanded) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    var title by remember(task.id) { mutableStateOf(task.title) }
                    OutlinedTextField(
                        value = title,
                        onValueChange = {
                            title = it
                            if (it.isNotBlank()) onTitle(it)
                        },
                        label = { Text("Título") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = task.description,
                        onValueChange = onDescription,
                        label = { Text("Descripción, notas y recomendaciones") },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Text("Para cuándo", color = c.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val today = LocalDate.now()
                        AssistChip(onClick = { onDue(today.toString()) }, label = { Text("Hoy") })
                        AssistChip(onClick = { onDue(today.plusDays(1).toString()) }, label = { Text("Mañana") })
                        AssistChip(onClick = { onDue(today.plusDays(7).toString()) }, label = { Text("En 1 semana") })
                        if (task.due != null) AssistChip(onClick = { onDue(null) }, label = { Text("Sin fecha") })
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (!task.done) {
                            FilledTonalButton(onClick = onSuggest, enabled = !suggesting, modifier = Modifier.weight(1f)) {
                                if (suggesting) {
                                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.width(8.dp))
                                    Text("Pensando…")
                                } else {
                                    Text("✨ Recomendaciones")
                                }
                            }
                        }
                        OutlinedButton(onClick = onDelete) { Text("Eliminar") }
                    }
                }
            }
        }
    }
}
