package com.vgege.nasmanager.core.api

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * Who can do what with a folder.
 *
 * @param entries as TrueNAS gives them, which differ for each [type].
 * @param mode the Unix one, with its special bits.
 */
data class Permissions(val path: String, val type: Type, val user: String, val group: String, val entries: List<JsonObject>, val mode: Int) {
    /** NFS4 is that of Windows; POSIX1E, that of Linux, and DISABLED only knows of the owner, the group and the rest. */
    enum class Type { NFS4, POSIX1E, DISABLED }

    /** Those that can be given here. */
    val levels: List<Access.Level> get() = when (type) {
        Type.NFS4 -> listOf(Access.Level.FULL, Access.Level.WRITE, Access.Level.READ, Access.Level.TRAVERSE)
        else -> listOf(Access.Level.WRITE, Access.Level.READ, Access.Level.NONE)
    }

    /** Who can get in, and to do what. */
    val access: List<Access> get() = when (type) {
        Type.NFS4 -> entries.map { entry ->
            val basic = entry.child("perms")?.text("BASIC")
            val denied = entry.text("type") == "DENY"
            val level = BASIC.entries.find { it.value == basic }?.key?.takeIf { !denied } ?: Access.Level.CUSTOM
            Access(NFS4_WHO[entry.text("tag")] ?: Access.Who.USER, entry.name(), level, denied, entry)
        }
        Type.POSIX1E -> entries.filter { !it.inherited && it.text("tag") in POSIX_WHO }.map { entry ->
            Access(POSIX_WHO.getValue(entry.text("tag").orEmpty()), entry.name(), levelOf(entry.child("perms").orEmpty().bits()), entry = entry)
        }
        Type.DISABLED -> listOf(Access.Who.OWNER, Access.Who.OWNER_GROUP, Access.Who.EVERYONE).mapIndexed { index, who ->
            Access(who, "", levelOf(mode shr (6 - 3 * index) and 7))
        }
    }

    /** The entries with those changes. What is not changed is left just as it was, even what the app does not understand. */
    fun entriesWith(new: List<Access>): List<JsonObject> {
        val before = access.associateBy { it.entry }
        if (type == Type.NFS4) {
            return new.map { one ->
                when {
                    one.entry == null -> buildJsonObject {
                        put("tag", NFS4_WHO.entries.first { it.value == one.who }.key)
                        put("type", "ALLOW")
                        putJsonObject("perms") { put("BASIC", BASIC.getValue(one.level)) }
                        putJsonObject("flags") { put("BASIC", "INHERIT") }
                        put("id", one.id)
                    }
                    one.level == before.getValue(one.entry).level -> one.entry.withoutName()
                    else -> JsonObject(
                        one.entry.withoutName() + mapOf("type" to JsonPrimitive("ALLOW"), "perms" to buildJsonObject { put("BASIC", BASIC.getValue(one.level)) }),
                    )
                }
            }
        }
        val kept = entries.filter { it.text("tag") in POSIX_WHO }.map { it.withoutName() }
        // What is inherited from here on starts as what there is now.
        val all = if (kept.any { it.inherited }) kept else kept + kept.map { it.inheriting(true) }
        val changed = new.filter { it.entry == null || it.level != before.getValue(it.entry).level }.associateBy { it.posix(false).identity }
        val present = new.map { it.posix(false).identity }.toSet()
        val result = listOf(false, true).flatMap { inherited ->
            val old = all.filter { it.inherited == inherited && it.identity in present }
            val edited = old.map { entry -> changed[entry.identity]?.let { JsonObject(entry + ("perms" to it.posix(inherited).getValue("perms"))) } ?: entry }
            val own = edited + changed.filterKeys { key -> old.none { it.identity == key } }.values.map { it.posix(inherited) }
            val mask = entries.find { it.text("tag") == "MASK" && it.inherited == inherited }?.withoutName()
            own + listOfNotNull(
                when {
                    own.none { it.text("tag") == "USER" || it.text("tag") == "GROUP" } -> null
                    mask != null && changed.isEmpty() -> mask
                    // It limits what they can do, so that it has to allow as much as any of them has.
                    else -> posix("MASK", own.filter { it.text("tag") in MASKED }.map { it.child("perms").orEmpty().bits() }.reduce(Int::or), inherited)
                },
            )
        }
        return result
    }

    /** What to send where there are no lists, such as `755`. */
    fun modeWith(new: List<Access>): String {
        val old = access
        val bits = old.mapIndexed { index, was ->
            val level = new.first { it.who == was.who }.level
            if (level == was.level) mode shr (6 - 3 * index) and 7 else level.bits
        }
        val special = mode shr 9 and 7
        return (if (special == 0) "" else "$special") + bits.joinToString("")
    }
}

/** @param id of the user or group, only for a new one. @param entry it comes from, or null for a new one. */
data class Access(val who: Who, val name: String, val level: Level, val denied: Boolean = false, val entry: JsonObject? = null, val id: Long? = null) {
    enum class Who { OWNER, OWNER_GROUP, EVERYONE, USER, GROUP }

    /** CUSTOM is anything else, which can only be kept or replaced. */
    enum class Level { FULL, WRITE, READ, TRAVERSE, NONE, CUSTOM }

    val named get() = who == Who.USER || who == Who.GROUP

    /** Whether it can be left out: in Linux the other three are always there. */
    fun removable(type: Permissions.Type) = named || type == Permissions.Type.NFS4

    internal fun posix(inherited: Boolean) =
        posix(POSIX_WHO.entries.first { it.value == who }.key, level.bits, inherited, entry?.get("id") ?: JsonPrimitive(id ?: -1L))
}

private val BASIC = mapOf(
    Access.Level.FULL to "FULL_CONTROL", Access.Level.WRITE to "MODIFY", Access.Level.READ to "READ", Access.Level.TRAVERSE to "TRAVERSE",
)
private val NFS4_WHO = mapOf(
    "owner@" to Access.Who.OWNER, "group@" to Access.Who.OWNER_GROUP, "everyone@" to Access.Who.EVERYONE,
    "USER" to Access.Who.USER, "GROUP" to Access.Who.GROUP,
)
private val POSIX_WHO = mapOf(
    "USER_OBJ" to Access.Who.OWNER, "GROUP_OBJ" to Access.Who.OWNER_GROUP, "OTHER" to Access.Who.EVERYONE,
    "USER" to Access.Who.USER, "GROUP" to Access.Who.GROUP,
)
private val MASKED = setOf("GROUP_OBJ", "USER", "GROUP")
private val BITS = listOf("READ" to 4, "WRITE" to 2, "EXECUTE" to 1)

private fun levelOf(bits: Int) = when (bits) {
    7 -> Access.Level.WRITE
    5 -> Access.Level.READ
    0 -> Access.Level.NONE
    else -> Access.Level.CUSTOM
}

private val Access.Level.bits get() = when (this) {
    Access.Level.WRITE, Access.Level.FULL -> 7
    Access.Level.READ -> 5
    else -> 0
}

private fun Map<String, JsonElement>.bits() = BITS.sumOf { (name, bit) -> if ((this[name] as? JsonPrimitive)?.booleanOrNull == true) bit else 0 }

private fun posix(tag: String, bits: Int, inherited: Boolean, id: JsonElement = JsonPrimitive(-1L)) = buildJsonObject {
    put("tag", tag)
    put("default", inherited)
    putJsonObject("perms") { BITS.forEach { (name, bit) -> put(name, bits and bit != 0) } }
    put("id", if (tag == "USER" || tag == "GROUP") id else JsonPrimitive(-1L))
}

/** Who it is about, whether inherited or not. */
private val JsonObject.identity get() = text("tag") to text("id").takeIf { text("tag") == "USER" || text("tag") == "GROUP" }
private val JsonObject.inherited get() = (this["default"] as? JsonPrimitive)?.booleanOrNull == true
private fun JsonObject.inheriting(inherited: Boolean) = JsonObject(this + ("default" to JsonPrimitive(inherited)))

/** With both the number and the name TrueNAS does not know which one counts. */
private fun JsonObject.withoutName() = if ((text("id")?.toLongOrNull() ?: -1) >= 0 || text("who").isNullOrEmpty() || text("tag") !in listOf("USER", "GROUP")) JsonObject(this - "who") else this

private fun JsonObject.name() = text("who") ?: text("id")?.takeIf { it != "-1" }?.let { "#$it" }.orEmpty()

/** @param user,group the new owners, or null to leave them as they are. @param traverse into the datasets inside too. */
class NewOwners(val user: String?, val group: String?, val recursive: Boolean, val traverse: Boolean)

suspend fun TrueNasApi.permissions(path: String): Permissions {
    val acl = rpc.call("filesystem.getacl", JsonPrimitive(path), JsonPrimitive(true), JsonPrimitive(true)) as JsonObject
    val stat = rpc.call("filesystem.stat", JsonPrimitive(path)) as JsonObject
    return Permissions(
        path = path,
        type = Permissions.Type.valueOf(acl.text("acltype").orEmpty()),
        // Those without a name are told apart by their number.
        user = acl.text("user") ?: "#${acl.text("uid")}",
        group = acl.text("group") ?: "#${acl.text("gid")}",
        entries = (acl["acl"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>(),
        mode = (stat["mode"] as? JsonPrimitive)?.intOrNull?.and(0xFFF) ?: 0,
    )
}

suspend fun TrueNasApi.setAcl(path: String, entries: List<JsonObject>, owners: NewOwners) {
    job(
        "filesystem.setacl",
        buildJsonObject {
            put("path", path)
            put("dacl", JsonArray(entries))
            put(owners)
        },
    )
}

/** For where there are no lists. @param mode such as `755`. */
suspend fun TrueNasApi.setMode(path: String, mode: String, owners: NewOwners) {
    job(
        "filesystem.setperm",
        buildJsonObject {
            put("path", path)
            put("mode", mode)
            put(owners)
        },
    )
}

private fun JsonObjectBuilder.put(owners: NewOwners) {
    owners.user?.let { put("user", it) }
    owners.group?.let { put("group", it) }
    putJsonObject("options") {
        put("recursive", owners.recursive)
        put("traverse", owners.recursive && owners.traverse)
    }
}
