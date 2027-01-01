package com.vgege.nasmanager.core

import com.vgege.nasmanager.core.api.Access
import com.vgege.nasmanager.core.api.Permissions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

class PermissionsTest {
    private fun entries(text: String) = Json.parseToJsonElement(text).jsonArray.map { it.jsonObject }
    private fun permissions(type: Permissions.Type, entries: List<JsonObject> = emptyList(), mode: Int = 0) =
        Permissions("/mnt/tank/media", type, "ana", "familia", entries, mode)

    private val windows = permissions(
        Permissions.Type.NFS4,
        entries(
            """[{"tag": "owner@", "type": "ALLOW", "perms": {"BASIC": "FULL_CONTROL"}, "flags": {"BASIC": "INHERIT"}, "id": -1, "who": null},
                {"tag": "USER", "type": "DENY", "perms": {"BASIC": "MODIFY"}, "flags": {"BASIC": "INHERIT"}, "id": 1002, "who": "luis"},
                {"tag": "GROUP", "type": "ALLOW", "perms": {"READ_DATA": true}, "flags": {"FILE_INHERIT": true}, "id": 545, "who": "builtin_users"}]""",
        ),
    )

    @Test
    fun `those of Windows are told in words and what is not understood is left alone`() {
        val (owner, denied, custom) = windows.access
        assertEquals(Access.Who.OWNER to Access.Level.FULL, owner.who to owner.level)
        assertTrue(denied.denied)
        assertEquals(listOf("luis", "builtin_users"), listOf(denied.name, custom.name))
        assertEquals(Access.Level.CUSTOM, custom.level)

        val sent = windows.entriesWith(listOf(owner.copy(level = Access.Level.READ), custom, Access(Access.Who.USER, "eva", Access.Level.WRITE, id = 1003)))
        assertEquals(
            entries(
                """[{"tag": "owner@", "type": "ALLOW", "perms": {"BASIC": "READ"}, "flags": {"BASIC": "INHERIT"}, "id": -1},
                    {"tag": "GROUP", "type": "ALLOW", "perms": {"READ_DATA": true}, "flags": {"FILE_INHERIT": true}, "id": 545},
                    {"tag": "USER", "type": "ALLOW", "perms": {"BASIC": "MODIFY"}, "flags": {"BASIC": "INHERIT"}, "id": 1003}]""",
            ),
            sent,
        )
    }

    @Test
    fun `what was denied is allowed once given a level`() {
        val denied = windows.access[1]
        val sent = windows.entriesWith(listOf(denied.copy(level = Access.Level.READ, denied = false))).single()
        assertEquals(entries("""[{"tag": "USER", "type": "ALLOW", "perms": {"BASIC": "READ"}, "flags": {"BASIC": "INHERIT"}, "id": 1002}]""").single(), sent)
    }

    private fun linux(vararg more: String) = permissions(
        Permissions.Type.POSIX1E,
        entries(
            (listOf(entry("USER_OBJ", "rwx"), entry("GROUP_OBJ", "r-x"), entry("OTHER", "---")) + more).joinToString(",", "[", "]"),
        ),
    )

    private fun entry(tag: String, bits: String, inherited: Boolean = false, id: Int = -1) =
        """{"tag": "$tag", "default": $inherited, "perms": {"READ": ${'r' in bits}, "WRITE": ${'w' in bits}, "EXECUTE": ${'x' in bits}}, "id": $id}"""

    @Test
    fun `those of Linux get what TrueNAS demands once someone else is in`() {
        val before = linux()
        assertEquals(listOf(Access.Level.WRITE, Access.Level.READ, Access.Level.NONE), before.access.map { it.level })
        val sent = before.entriesWith(before.access + Access(Access.Who.USER, "eva", Access.Level.WRITE, id = 1003))
        val expected = listOf(false, true).flatMap {
            listOf(
                entry("USER_OBJ", "rwx", it), entry("GROUP_OBJ", "r-x", it), entry("OTHER", "---", it),
                entry("USER", "rwx", it, 1003), entry("MASK", "rwx", it),
            )
        }
        assertEquals(entries(expected.joinToString(",", "[", "]")).toSet(), sent.toSet())
        assertEquals(10, sent.size)
    }

    @Test
    fun `what is inherited is kept apart from what is not changed`() {
        val before = linux(
            entry("USER", "r-x", id = 1003), entry("MASK", "r-x"),
            entry("USER_OBJ", "rwx", true), entry("GROUP_OBJ", "rwx", true), entry("OTHER", "---", true),
        )
        // Nobody is left that needs a mask.
        val sent = before.entriesWith(before.access.filter { !it.named })
        assertFalse(sent.any { "MASK" in it.toString() || "1003" in it.toString() })
        assertTrue(entries("[${entry("GROUP_OBJ", "rwx", true)}]").single() in sent)
        assertEquals(6, sent.size)
        // And nothing changes if nothing is changed.
        assertEquals(before.entries.toSet(), before.entriesWith(before.access).toSet())
    }

    @Test
    fun `where there are no lists it is a number`() {
        val simple = permissions(Permissions.Type.DISABLED, mode = 0b110_100_000)
        assertEquals(Access.Level.CUSTOM, simple.access.first().level)
        val (owner, group, rest) = simple.access
        assertEquals("675", simple.modeWith(listOf(owner, group.copy(level = Access.Level.WRITE), rest.copy(level = Access.Level.READ))))
        assertEquals("1755", permissions(Permissions.Type.DISABLED, mode = 0b001_111_101_101).let { it.modeWith(it.access) })
    }
}
