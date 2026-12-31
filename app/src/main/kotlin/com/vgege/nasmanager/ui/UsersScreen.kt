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
import com.vgege.nasmanager.core.api.NasGroup
import com.vgege.nasmanager.core.api.NasUser
import com.vgege.nasmanager.data.Section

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
                showGroups -> "Crear grupo"
                else -> "Crear usuario"
            },
            { request = if (showGroups) UserRequest.CreateGroup else UserRequest.Create },
        ) { Chips(listOf(false, true), showGroups, { if (it) "Grupos" else "Usuarios" }) { showGroups = it } }

        if (showGroups) {
            ItemList(Section(ownGroups, groups.error), "No has creado ningún grupo.", key = { it.id }) { group ->
                val members = users.value.orEmpty().filter { group.id in it.groups }.map { it.username }
                val working = groupKey(group) in busy
                ItemCard(
                    title = group.name,
                    state = "",
                    color = MaterialTheme.colorScheme.primary,
                    detail = if (members.isEmpty()) "Sin miembros" else members.joinToString(),
                    busy = working,
                    menu = if (readOnly || working) emptyList() else listOf(
                        MenuItem("Eliminar", dangerous = true) { request = UserRequest.DeleteGroup(group) },
                    ),
                )
            }
        } else {
            ItemList(users, "No hay usuarios.", key = { it.id }) { user ->
                val working = userKey(user) in busy
                val isSelf = user.username == self
                ItemCard(
                    title = user.username,
                    state = if (user.locked) "Bloqueado" else "Activo",
                    color = if (user.locked) Status.warning else Status.good,
                    detail = listOfNotNull(
                        user.fullName.takeIf { it.isNotBlank() && !it.equals(user.username, ignoreCase = true) },
                        "la cuenta de esta app".takeIf { isSelf },
                        "administrador".takeIf { user.admin },
                        "carpetas SMB".takeIf { user.smb },
                    ).plus(allGroups.filter { !it.builtin && it.id in user.groups }.map { it.name }).joinToString(" · "),
                    busy = working,
                    menu = if (readOnly || working) emptyList() else buildList {
                        add(MenuItem("Cambiar contraseña") { request = UserRequest.Password(user) })
                        if (!user.builtin && !ownGroups.isNullOrEmpty()) add(MenuItem("Cambiar grupos") { request = UserRequest.Groups(user) })
                        if (user.locked) {
                            add(MenuItem("Desbloquear") { actions.setLocked(user, false) })
                        } else if (!isSelf) {
                            add(MenuItem("Bloquear", dangerous = true) { request = UserRequest.Lock(user) })
                        }
                        if (!isSelf && !user.builtin && !user.immutable) {
                            add(MenuItem("Eliminar", dangerous = true) { request = UserRequest.Delete(user) })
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
            "Bloquear a ${current.user.username}",
            "No podrá entrar en el NAS ni en las carpetas compartidas hasta que lo desbloquees." + adminWarning(current.user),
            "Bloquear", dangerous = true, onDismiss = dismiss, onConfirm = { actions.setLocked(current.user, true) },
        )
        is UserRequest.Delete -> Confirm(
            "Eliminar a ${current.user.username}",
            "La cuenta desaparecerá para siempre. Sus archivos se quedan en el NAS, sin dueño." + adminWarning(current.user),
            "Eliminar", dangerous = true, onDismiss = dismiss, onConfirm = { actions.delete(current.user) },
        )
        is UserRequest.DeleteGroup -> Confirm(
            "Eliminar el grupo ${current.group.name}",
            "Sus miembros perderán el acceso que tenían por estar en él. Las cuentas no se eliminan.",
            "Eliminar", dangerous = true, onDismiss = dismiss, onConfirm = { actions.deleteGroup(current.group) },
        )
        null -> Unit
    }
}

private fun adminWarning(user: NasUser) = if (user.admin) "\n\nEs un administrador: asegúrate de que queda otro." else ""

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
        "Crear usuario", "Crear", valid && password.isNotEmpty(), onDismiss,
        onConfirm = { onCreate(username, fullName.trim().ifEmpty { username }, password, smb) },
    ) {
        Field("Usuario", username, valid, if (taken) "Ya existe" else "Letras sin acentos, números, punto y guiones") { username = it.trim() }
        Field("Nombre completo", fullName) { fullName = it }
        Field("Contraseña", password, secret = !show) { password = it }
        Check("Mostrar la contraseña", show) { show = it }
        Check("Puede entrar en las carpetas SMB", smb) { smb = it }
        Text("No será administrador.", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun CreateGroupDialog(existing: List<NasGroup>, onDismiss: () -> Unit, onCreate: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    val taken = existing.any { it.name.equals(name, ignoreCase = true) }
    val valid = ACCOUNT.matches(name) && !taken
    FormDialog("Crear grupo", "Crear", valid, onDismiss, { onCreate(name) }) {
        Field("Nombre", name, valid, if (taken) "Ya existe" else null) { name = it.trim() }
    }
}

@Composable
private fun PasswordDialog(user: NasUser, onDismiss: () -> Unit, onChange: (String) -> Unit) {
    var password by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    FormDialog("Contraseña de ${user.username}", "Cambiar", password.isNotEmpty(), onDismiss, { onChange(password) }) {
        Field("Contraseña nueva", password, secret = !show) { password = it }
        Check("Mostrar la contraseña", show) { show = it }
        Text("Tendrá que usarla en todos los equipos desde los que entra.", style = MaterialTheme.typography.bodySmall)
    }
}

/** The system's groups the user is in are kept as they are. */
@Composable
private fun GroupsDialog(user: NasUser, groups: List<NasGroup>, onDismiss: () -> Unit, onChange: (Set<Long>) -> Unit) {
    var chosen by remember { mutableStateOf(user.groups.toSet()) }
    FormDialog("Grupos de ${user.username}", "Guardar", chosen != user.groups.toSet(), onDismiss, { onChange(chosen) }) {
        groups.forEach { group ->
            Check(group.name, group.id in chosen) { chosen = if (it) chosen + group.id else chosen - group.id }
        }
    }
}
