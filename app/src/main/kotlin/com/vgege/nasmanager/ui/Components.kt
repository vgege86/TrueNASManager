package com.vgege.nasmanager.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.vgege.nasmanager.R
import com.vgege.nasmanager.data.Section

@Composable
fun Panel(modifier: Modifier = Modifier, title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (title != null) Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
fun Labelled(label: String, value: String, color: Color = Color.Unspecified) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            value,
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = color,
            textAlign = TextAlign.End,
        )
    }
}

@Composable
fun Dot(color: Color) = Box(Modifier.size(10.dp).background(color, CircleShape))

@Composable
fun Progress(fraction: Float, color: Color = MaterialTheme.colorScheme.primary) = LinearProgressIndicator(
    progress = { fraction.coerceIn(0f, 1f) },
    modifier = Modifier.fillMaxWidth(),
    color = color,
    drawStopIndicator = {},
)

/** Occupied space, coloured from the 80 % where ZFS starts to suffer. */
@Composable
fun Usage(fraction: Float) = Progress(
    fraction,
    when {
        fraction >= 0.9f -> Status.bad
        fraction >= 0.8f -> Status.warning
        else -> MaterialTheme.colorScheme.primary
    },
)

/** @param max top of the scale, or null to fit the highest value. */
@Composable
fun Sparkline(values: List<Float>, slots: Int, max: Float?, color: Color = MaterialTheme.colorScheme.primary) {
    Canvas(Modifier.fillMaxWidth().height(48.dp)) {
        if (values.size < 2) return@Canvas
        val top = (max ?: values.max()).coerceAtLeast(1f)
        val step = size.width / (slots - 1)
        val start = size.width - step * (values.size - 1)
        fun y(value: Float) = size.height * (1 - (value / top).coerceIn(0f, 1f))
        val line = Path().apply {
            moveTo(start, y(values[0]))
            values.forEachIndexed { index, value -> if (index > 0) lineTo(start + step * index, y(value)) }
        }
        val area = Path().apply {
            addPath(line)
            lineTo(size.width, size.height)
            lineTo(start, size.height)
            close()
        }
        drawPath(area, color.copy(alpha = 0.15f))
        drawPath(line, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
    }
}

/** Shows the loaded value, the error instead of it, or that it is on its way. */
@Composable
fun <T : Any> SectionContent(section: Section<T>, content: @Composable (T) -> Unit) {
    when {
        section.value != null -> content(section.value)
        section.error != null -> Text(section.error, color = Status.bad, style = MaterialTheme.typography.bodyMedium)
        else -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
    }
}

@Composable
fun Centered(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content,
    )
}

@Composable
fun IconAction(@DrawableRes icon: Int, description: String, onClick: () -> Unit) {
    IconButton(onClick) { Icon(painterResource(icon), description) }
}

@Composable
fun Confirm(
    title: String,
    text: String,
    action: String,
    dangerous: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = { onDismiss(); onConfirm() }) {
                Text(action, color = if (dangerous) Status.bad else Color.Unspecified)
            }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancelar") } },
    )
}

class MenuItem(val label: String, val dangerous: Boolean = false, val onClick: () -> Unit)

/** A list of things of the NAS, or why there is none. */
@Composable
fun <T : Any> ItemList(section: Section<List<T>>, empty: String, key: (T) -> Any, item: @Composable (T) -> Unit) {
    val list = section.value
    if (list.isNullOrEmpty()) {
        Centered { SectionContent(section) { Text(empty, textAlign = TextAlign.Center) } }
        return
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) { items(list, key = { key(it) }) { item(it) } }
}

/** Something with a name, a state and things that can be done to it. */
@Composable
fun ItemCard(
    title: String,
    state: String,
    color: Color,
    detail: String?,
    busy: Boolean = false,
    buttons: @Composable RowScope.() -> Unit = {},
    menu: List<MenuItem> = emptyList(),
    content: @Composable ColumnScope.() -> Unit = {},
) {
    var open by remember { mutableStateOf(false) }
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Dot(color)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (!detail.isNullOrBlank()) {
                    Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text(state, color = color, style = MaterialTheme.typography.labelLarge)
            if (menu.isNotEmpty()) {
                Box {
                    IconAction(R.drawable.ic_more, "Opciones de $title") { open = true }
                    DropdownMenu(open, { open = false }) {
                        menu.forEach {
                            DropdownMenuItem(
                                { Text(it.label, color = if (it.dangerous) Status.bad else Color.Unspecified) },
                                { open = false; it.onClick() },
                            )
                        }
                    }
                }
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        content()
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { buttons() }
    }
}

@Composable
fun Header(title: String, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconAction(R.drawable.ic_back, "Volver", onBack)
        Text(title, style = MaterialTheme.typography.titleMedium)
    }
}
