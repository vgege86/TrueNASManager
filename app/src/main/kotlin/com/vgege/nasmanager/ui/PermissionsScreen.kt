package com.vgege.nasmanager.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.vgege.nasmanager.R
import com.vgege.nasmanager.core.api.Access
import com.vgege.nasmanager.core.api.NasGroup
import com.vgege.nasmanager.core.api.NasUser
import com.vgege.nasmanager.core.api.NewOwners
import com.vgege.nasmanager.core.api.Permissions
import com.vgege.nasmanager.data.Section
import com.vgege.nasmanager.files.inSnapshot
import com.vgege.nasmanager.tr

fun permissionsKey(path: String) = "permissions:$path"

/** TrueNAS does not let those of a pool itself be changed. */
fun hasPermissions(path: String) = path.startsWith("/mnt/") && path.count { it == '/' } >= 3 && !inSnapshot(path)

private fun Access.Level.label() = when (this) {
    Access.Level.FULL -> tr(R.string.full_control)
    Access.Level.WRITE -> tr(R.string.read_and_write)
    Access.Level.READ -> tr(R.string.only_read)
    Access.Level.TRAVERSE -> tr(R.string.only_pass_through)
    Access.Level.NONE -> tr(R.string.nothing_at_all)
    Access.Level.CUSTOM -> tr(R.string.custom_access)
}

/** @param onSave with the access there will be and the owners, as far as they change. */
@Composable
fun PermissionsScreen(
    path: String,
    section: Section<Permissions>,
    users: List<NasUser>,
    groups: List<NasGroup>,
    busy: Boolean,
    readOnly: Boolean,
    onSave: (Permissions, List<Access>, NewOwners) -> Unit,
    onClose: () -> Unit,
) {
    val current = section.value
    if (current == null) {
        BackHandler(onBack = onClose)
        Column {
            Header(tr(R.string.permissions), onClose)
            Centered { SectionContent(section) {} }
        }
        return
    }
    var access by remember(current) { mutableStateOf(current.access) }
    var user by remember(current) { mutableStateOf(current.user) }
    var group by remember(current) { mutableStateOf(current.group) }
    var recursive by remember(current) { mutableStateOf(false) }
    var traverse by remember(current) { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    val changed = access != current.access || user != current.user || group != current.group
    val leave = { if (changed) leaving = true else onClose() }
    BackHandler(onBack = leave)

    Column(Modifier.fillMaxSize()) {
        Header(tr(R.string.permissions), leave)
        LazyColumn(Modifier.weight(1f).readable(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { Text(path, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            item {
                Panel(title = tr(R.string.owners)) {
                    if (readOnly) {
                        Labelled(tr(R.string.user), user)
                        Labelled(tr(R.string.group), group)
                    } else {
                        Picker(tr(R.string.user), user, (listOf(user) + users.sortedBy { it.builtin }.map { it.username }).distinct()) { user = it }
                        Picker(tr(R.string.group), group, (listOf(group) + groups.sortedBy { it.builtin }.map { it.name }).distinct()) { group = it }
                    }
                }
            }
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr(R.string.who_has_access), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    if (!readOnly && current.type != Permissions.Type.DISABLED) TextButton({ adding = true }) { Text(tr(R.string.add)) }
                }
            }
            itemsIndexed(access) { index, one ->
                AccessCard(
                    one, current, user, group, readOnly,
                    onLevel = { level -> access = access.toMutableList().also { it[index] = one.copy(level = level, denied = false) } },
                    onRemove = { access = access.filterIndexed { at, _ -> at != index } },
                )
            }
            if (!readOnly) {
                item {
                    Panel {
                        Check(tr(R.string.also_what_is_inside), recursive) { recursive = it }
                        Text(tr(R.string.also_what_is_inside_help), style = MaterialTheme.typography.bodySmall)
                        if (recursive) Check(tr(R.string.also_inner_datasets), traverse) { traverse = it }
                    }
                }
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (!readOnly) {
            HorizontalDivider()
            Row(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(8.dp, Alignment.End)) {
                TextButton(leave) { Text(tr(R.string.cancel)) }
                Button({ confirming = true }, enabled = !busy && (changed || recursive)) { Text(tr(R.string.save)) }
            }
        }
    }

    if (adding) {
        AddAccessDialog(current, access, users, groups, { adding = false }) { access = access + it }
    }
    if (confirming) {
        Confirm(
            tr(R.string.change_permissions), tr(if (recursive) R.string.change_permissions_inside else R.string.change_permissions_of_x, path),
            tr(R.string.save), dangerous = recursive, onDismiss = { confirming = false },
            onConfirm = { onSave(current, access, NewOwners(user.takeIf { it != current.user }, group.takeIf { it != current.group }, recursive, traverse)) },
        )
    }
    if (leaving) Confirm(tr(R.string.discard_what_you_have_typed), tr(R.string.what_you_have_filled_in_will), tr(R.string.discard), dangerous = true, { leaving = false }, onClose)
}

@Composable
private fun AccessCard(one: Access, permissions: Permissions, user: String, group: String, readOnly: Boolean, onLevel: (Access.Level) -> Unit, onRemove: () -> Unit) {
    val title = when (one.who) {
        Access.Who.OWNER -> tr(R.string.the_owner_x, user)
        Access.Who.OWNER_GROUP -> tr(R.string.the_group_x, group)
        Access.Who.EVERYONE -> tr(R.string.everyone_else)
        Access.Who.USER -> one.name
        Access.Who.GROUP -> tr(R.string.the_group_x, one.name)
    }
    val level = if (one.denied) tr(R.string.denied) else one.level.label()
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            if (!readOnly && one.removable(permissions.type)) {
                OptionsMenu(tr(R.string.options_for_x, title), listOf(MenuItem(tr(R.string.remove_access), dangerous = true, onClick = onRemove)))
            }
        }
        if (readOnly) {
            Text(level, style = MaterialTheme.typography.bodyMedium)
        } else {
            val now = one.level.takeIf { it == Access.Level.CUSTOM }
            Choice(tr(R.string.can), one.level, listOfNotNull(now) + permissions.levels, { if (it == Access.Level.CUSTOM) level else it.label() }) { if (it != one.level) onLevel(it) }
        }
    }
}

@Composable
private fun AddAccessDialog(
    permissions: Permissions, access: List<Access>, users: List<NasUser>, groups: List<NasGroup>, onDismiss: () -> Unit, onAdd: (Access) -> Unit,
) {
    // In Linux those three are always there.
    val kinds = Access.Who.entries.filter { who -> who == Access.Who.USER || who == Access.Who.GROUP || access.none { it.who == who } }.sortedByDescending { it.ordinal }.sortedBy { it != Access.Who.USER }
    var who by remember { mutableStateOf(Access.Who.USER) }
    var chosen by remember(who) { mutableStateOf<Pair<Long, String>?>(null) }
    var level by remember { mutableStateOf(Access.Level.READ) }
    val present = access.filter { it.who == who }.map { it.name }
    val names = when (who) {
        Access.Who.USER -> users.sortedBy { it.builtin }.map { it.uid to it.username }
        Access.Who.GROUP -> groups.sortedBy { it.builtin }.map { it.gid to it.name }
        else -> emptyList()
    }.filter { it.second !in present }
    val named = who == Access.Who.USER || who == Access.Who.GROUP
    FormDialog(
        tr(R.string.give_access), tr(R.string.add), !named || chosen != null, onDismiss,
        onConfirm = { onAdd(Access(who, chosen?.second.orEmpty(), level, id = chosen?.first)) },
    ) {
        Choice(tr(R.string.to_whom), who, kinds, {
            when (it) {
                Access.Who.USER -> tr(R.string.user)
                Access.Who.GROUP -> tr(R.string.group)
                Access.Who.OWNER -> tr(R.string.owner)
                Access.Who.OWNER_GROUP -> tr(R.string.owner_group)
                Access.Who.EVERYONE -> tr(R.string.everyone_else)
            }
        }) { who = it }
        if (named) Picker(tr(if (who == Access.Who.USER) R.string.user else R.string.group), chosen?.second, names.map { it.second }) { name -> chosen = names.first { it.second == name } }
        Choice(tr(R.string.can), level, permissions.levels, { it.label() }) { level = it }
    }
}

/** To choose among many, with a search. */
@Composable
private fun Picker(label: String, chosen: String?, options: List<String>, onChoose: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        TextButton({ open = true }) { Text(chosen ?: tr(R.string.choose), textAlign = TextAlign.End) }
    }
    if (open) PickDialog(label, options, { it }, { open = false }) { onChoose(it) }
}
