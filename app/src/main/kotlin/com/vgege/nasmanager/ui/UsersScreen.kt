package com.vgege.nasmanager.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.vgege.nasmanager.R
import com.vgege.nasmanager.core.api.NasGroup
import com.vgege.nasmanager.core.api.NasUser
import com.vgege.nasmanager.data.Section
import com.vgege.nasmanager.tr

interface UserActions {
    fun create(username: String, fullName: String, password: String, smb: Boolean)
    fun setPassword(user: NasUser, password: String)
    fun setLocked(user: NasUser, locked: Boolean)
    fun setGroups(user: NasUser, groups: Set<Long>)
    fun delete(user: NasUser)
    fun createGroup(name: String)
    fun deleteGroup(group: NasGroup)
}

fun userKey(user: NasUser) = "user:${user.id}"
fun groupKey(group: NasGroup) = "group:${group.id}"

private sealed interface UserRequest {
    data object Create : UserRequest
    data object CreateGroup : UserRequest
    data class Password(val user: NasUser) : UserRequest
    data class Groups(val user: NasUser) : UserRequest
    data class Lock(val user: NasUser) : UserRequest
    data class Delete(val user: NasUser) : UserRequest
    data class DeleteGroup(val group: NasGroup) : UserRequest
}

/** @param self the account this app signs in with, which it must not lock itself out of. */
@Composable
fun UsersScreen(
    users: Section<List<NasUser>>,
    groups: Section<List<NasGroup>>,
    self: String,
    busy: Set<String>,
    readOnly: Boolean,
    actions: UserActions,
) {
    var showGroups by rememberSaveable { mutableStateOf(false) }
    var request by remember { mutableStateOf<UserRequest?>(null) }
    val allGroups = groups.value.orEmpty()
    // The system's own cannot be changed, except through what an account is allowed to do.
    val ownGroups = groups.value?.filter { !it.builtin }
    Column(Modifier.fillMaxSize()) {
        ListBar(
            when {
                readOnly || (if (showGroups) groups.value else users.value) == null -> null
                showGroups -> tr(R.string.create_group)
                else -> tr(R.string.create_user)
            },
            { request = if (showGroups) UserRequest.CreateGroup else UserRequest.Create },
        ) { Chips(listOf(false, true), showGroups, { if (it) tr(R.string.groups) else tr(R.string.users) }) { showGroups = it } }

        if (showGroups) {
            ItemList(Section(ownGroups, groups.error), tr(R.string.you_have_not_created_any_groups), key = { it.id }) { group ->
                val members = users.value.orEmpty().filter { group.id in it.groups }.map { it.username }
                val working = groupKey(group) in busy
                ItemCard(
                    title = group.name,
                    state = "",
                    color = MaterialTheme.colorScheme.primary,
                    detail = if (members.isEmpty()) tr(R.string.no_members) else members.joinToString(),
                    busy = working,
                    menu = if (readOnly || working) emptyList() else listOf(
                        MenuItem(tr(R.string.delete_eliminar), dangerous = true) { request = UserRequest.DeleteGroup(group) },
                    ),
                )
            }
        } else {
            ItemList(users, tr(R.string.there_are_no_users), key = { it.id }) { user ->
                val working = userKey(user) in busy
                val isSelf = user.username == self
                ItemCard(
                    title = user.username,
                    state = if (user.locked) tr(R.string.locked_bloqueado) else tr(R.string.active),
                    color = if (user.locked) Status.warning else Status.good,
                    detail = listOfNotNull(
                        user.fullName.takeIf { it.isNotBlank() && !it.equals(user.username, ignoreCase = true) },
                        tr(R.string.this_apps_account).takeIf { isSelf },
                        tr(R.string.administrator).takeIf { user.admin },
                        tr(R.string.smb_folders).takeIf { user.smb },
                    ).plus(allGroups.filter { !it.builtin && it.id in user.groups }.map { it.name }).joinToString(" · "),
                    busy = working,
                    menu = if (readOnly || working) emptyList() else buildList {
                        add(MenuItem(tr(R.string.change_password)) { request = UserRequest.Password(user) })
                        if (!user.builtin && !ownGroups.isNullOrEmpty()) add(MenuItem(tr(R.string.change_groups)) { request = UserRequest.Groups(user) })
                        if (user.locked) {
                            add(MenuItem(tr(R.string.unlock)) { actions.setLocked(user, false) })
                        } else if (!isSelf) {
                            add(MenuItem(tr(R.string.lock), dangerous = true) { request = UserRequest.Lock(user) })
                        }
                        if (!isSelf && !user.builtin && !user.immutable) {
                            add(MenuItem(tr(R.string.delete_eliminar), dangerous = true) { request = UserRequest.Delete(user) })
                        }
                    },
                )
            }
        }
    }

    val dismiss = { request = null }
    when (val current = request) {
        UserRequest.Create -> CreateUserDialog(users.value.orEmpty(), dismiss, actions::create)
        UserRequest.CreateGroup -> CreateGroupDialog(allGroups, dismiss, actions::createGroup)
        is UserRequest.Password -> PasswordDialog(current.user, dismiss) { actions.setPassword(current.user, it) }
        is UserRequest.Groups -> GroupsDialog(current.user, ownGroups.orEmpty(), dismiss) { actions.setGroups(current.user, it) }
        is UserRequest.Lock -> Confirm(
            tr(R.string.lock_x, current.user.username),
            tr(R.string.they_wont_be_able_to_get) + adminWarning(current.user),
            tr(R.string.lock), dangerous = true, onDismiss = dismiss, onConfirm = { actions.setLocked(current.user, true) },
        )
        is UserRequest.Delete -> Confirm(
            tr(R.string.delete_x_eliminar_a, current.user.username),
            tr(R.string.the_account_will_be_gone_forever) + adminWarning(current.user),
            tr(R.string.delete_eliminar), dangerous = true, onDismiss = dismiss, onConfirm = { actions.delete(current.user) },
        )
        is UserRequest.DeleteGroup -> Confirm(
            tr(R.string.delete_the_group_x, current.group.name),
            tr(R.string.its_members_will_lose_the_access),
            tr(R.string.delete_eliminar), dangerous = true, onDismiss = dismiss, onConfirm = { actions.deleteGroup(current.group) },
        )
        null -> Unit
    }
}

private fun adminWarning(user: NasUser) = if (user.admin) tr(R.string.this_is_an_administrator_make_sure) else ""

private val ACCOUNT = Regex("[A-Za-z_][A-Za-z0-9_.-]{0,31}")

@Composable
private fun CreateUserDialog(existing: List<NasUser>, onDismiss: () -> Unit, onCreate: (String, String, String, Boolean) -> Unit) {
    var username by remember { mutableStateOf("") }
    var fullName by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    var smb by remember { mutableStateOf(true) }
    val taken = existing.any { it.username.equals(username, ignoreCase = true) }
    val valid = ACCOUNT.matches(username) && !taken
    FormDialog(
        tr(R.string.create_user), tr(R.string.create), valid && password.isNotEmpty(), onDismiss,
        onConfirm = { onCreate(username, fullName.trim().ifEmpty { username }, password, smb) },
    ) {
        Field(tr(R.string.user), username, valid, if (taken) tr(R.string.it_already_exists) else tr(R.string.unaccented_letters_numbers_periods_and)) { username = it.trim() }
        Field(tr(R.string.full_name), fullName) { fullName = it }
        Field(tr(R.string.password), password, secret = !show) { password = it }
        Check(tr(R.string.show_the_password), show) { show = it }
        Check(tr(R.string.can_get_into_the_smb_folders), smb) { smb = it }
        Text(tr(R.string.they_wont_be_an_administrator), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun CreateGroupDialog(existing: List<NasGroup>, onDismiss: () -> Unit, onCreate: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    val taken = existing.any { it.name.equals(name, ignoreCase = true) }
    val valid = ACCOUNT.matches(name) && !taken
    FormDialog(tr(R.string.create_group), tr(R.string.create), valid, onDismiss, { onCreate(name) }) {
        Field(tr(R.string.name), name, valid, if (taken) tr(R.string.it_already_exists) else null) { name = it.trim() }
    }
}

@Composable
private fun PasswordDialog(user: NasUser, onDismiss: () -> Unit, onChange: (String) -> Unit) {
    var password by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    FormDialog(tr(R.string.password_of_x, user.username), tr(R.string.rename_cambiar), password.isNotEmpty(), onDismiss, { onChange(password) }) {
        Field(tr(R.string.new_password), password, secret = !show) { password = it }
        Check(tr(R.string.show_the_password), show) { show = it }
        Text(tr(R.string.it_will_have_to_be_used), style = MaterialTheme.typography.bodySmall)
    }
}

/** The system's groups the user is in are kept as they are. */
@Composable
private fun GroupsDialog(user: NasUser, groups: List<NasGroup>, onDismiss: () -> Unit, onChange: (Set<Long>) -> Unit) {
    var chosen by remember { mutableStateOf(user.groups.toSet()) }
    FormDialog(tr(R.string.groups_of_x, user.username), tr(R.string.save), chosen != user.groups.toSet(), onDismiss, { onChange(chosen) }) {
        groups.forEach { group ->
            Check(group.name, group.id in chosen) { chosen = if (it) chosen + group.id else chosen - group.id }
        }
    }
}
