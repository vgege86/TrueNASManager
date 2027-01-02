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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridScope
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vgege.nasmanager.R
import com.vgege.nasmanager.data.Section
import com.vgege.nasmanager.tr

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
        // Scrolled, it can also be pulled down to refresh.
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp),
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
        dismissButton = { TextButton(onDismiss) { Text(tr(R.string.cancel)) } },
    )
}

/** A dialog to fill in. */
@Composable
fun FormDialog(
    title: String,
    action: String,
    valid: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp), content = content) },
        confirmButton = { TextButton({ onDismiss(); onConfirm() }, enabled = valid) { Text(action) } },
        dismissButton = { TextButton(onDismiss) { Text(tr(R.string.cancel)) } },
    )
}

/** A text field that points out what is wrong, but not that it is still empty. */
@Composable
fun Field(label: String, value: String, valid: Boolean = true, hint: String? = null, secret: Boolean = false, onChange: (String) -> Unit) {
    OutlinedTextField(
        value, onChange, Modifier.fillMaxWidth(),
        label = { Text(label) },
        supportingText = hint?.let { { Text(it) } },
        singleLine = true,
        isError = !valid && value.isNotEmpty(),
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            keyboardType = if (secret) KeyboardType.Password else KeyboardType.Text,
        ),
    )
}

@Composable
fun Check(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox, onValueChange = onChange).padding(vertical = 6.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Checkbox(checked, null)
        Text(label)
    }
}

/** A drop-down list to choose one from. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> Choice(label: String, chosen: T?, options: List<T>, name: (T) -> String, onChoose: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(open, { open = it }) {
        OutlinedTextField(
            chosen?.let(name).orEmpty(), {},
            Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
            readOnly = true, singleLine = true, label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) },
        )
        ExposedDropdownMenu(open, { open = false }) {
            options.forEach { DropdownMenuItem({ Text(name(it)) }, { open = false; onChoose(it) }) }
        }
    }
}

@Composable
fun <T> Chips(options: List<T>, chosen: T, name: (T) -> String, onChoose: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { FilterChip(it == chosen, { onChoose(it) }, { Text(name(it)) }) }
    }
}

/** What the list below it is of, and how to add one more. */
@Composable
fun ListBar(action: String?, onAction: () -> Unit, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { content() }
        if (action != null) TextButton(onAction) { Text(action) }
    }
}

class MenuItem(val label: String, val dangerous: Boolean = false, val onClick: () -> Unit)

/** A list of things of the NAS, or why there is none. */
@Composable
fun <T : Any> ItemList(section: Section<List<T>>, empty: String, key: (T) -> Any, header: (@Composable () -> Unit)? = null, item: @Composable (T) -> Unit) {
    val list = section.value
    if (list.isNullOrEmpty()) {
        Centered { SectionContent(section) { Text(empty, textAlign = TextAlign.Center) } }
        return
    }
    CardGrid {
        if (header != null) item("header", span = StaggeredGridItemSpan.FullLine) { header() }
        items(list, key = { key(it) }) { item(it) }
    }
}

/** One under another, or side by side where there is room, as in a tablet. */
@Composable
fun CardGrid(least: Dp = 340.dp, state: LazyStaggeredGridState = rememberLazyStaggeredGridState(), content: LazyStaggeredGridScope.() -> Unit) = LazyVerticalStaggeredGrid(
    StaggeredGridCells.Adaptive(least), Modifier.fillMaxSize(), state, contentPadding = PaddingValues(16.dp),
    verticalItemSpacing = 12.dp, horizontalArrangement = Arrangement.spacedBy(12.dp), content = content,
)

/** Centred and no wider than what is comfortable to read and fill in. */
fun Modifier.readable() = fillMaxWidth().wrapContentWidth().widthIn(max = 640.dp).fillMaxWidth()

/** Pulled down, it looks at everything again. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Refreshable(refreshing: Boolean, onRefresh: () -> Unit, content: @Composable () -> Unit) =
    PullToRefreshBox(refreshing, onRefresh, Modifier.fillMaxSize()) { content() }

@Composable
fun OptionsMenu(description: String, items: List<MenuItem>) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconAction(R.drawable.ic_more, description) { open = true }
        DropdownMenu(open, { open = false }) {
            items.forEach {
                DropdownMenuItem(
                    { Text(it.label, color = if (it.dangerous) Status.bad else Color.Unspecified) },
                    { open = false; it.onClick() },
                )
            }
        }
    }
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
    picture: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit = {},
) {
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (picture == null) Dot(color) else Box {
                picture()
                // Apart from whatever is behind.
                Box(Modifier.align(Alignment.BottomEnd).offset(3.dp, 3.dp).background(MaterialTheme.colorScheme.surfaceContainerLow, CircleShape).padding(2.dp)) { Dot(color) }
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (!detail.isNullOrBlank()) {
                    Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text(state, color = color, style = MaterialTheme.typography.labelLarge)
            if (menu.isNotEmpty()) {
                OptionsMenu(tr(R.string.options_for_x, title), menu)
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
        IconAction(R.drawable.ic_back, tr(R.string.back), onBack)
        Text(title, style = MaterialTheme.typography.titleMedium)
    }
}
