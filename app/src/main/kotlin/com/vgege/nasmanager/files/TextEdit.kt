package com.vgege.nasmanager.files

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

/** The most that the phone can edit without getting stuck. */
const val MOST_TEXT = 256 * 1024

private val TEXT = setOf(
    "txt", "text", "md", "markdown", "rst", "log", "csv", "tsv", "yaml", "yml", "json", "jsonc", "json5", "ndjson", "xml", "toml", "ini", "conf", "config",
    "cfg", "cnf", "cf", "env", "properties", "props", "service", "timer", "socket", "mount", "rules", "list", "sh", "bash", "zsh", "fish", "ps1", "bat",
    "cmd", "py", "rb", "pl", "php", "lua", "js", "mjs", "cjs", "ts", "jsx", "tsx", "java", "kt", "kts", "gradle", "go", "rs", "c", "h", "cpp", "hpp", "cs",
    "swift", "sql", "html", "htm", "xhtml", "css", "scss", "less", "svg", "vue", "tf", "hcl", "nix", "j2", "tpl", "template", "tmpl", "example", "sample",
    "dist", "default", "nfo", "srt", "vtt", "ass", "sub", "cue", "m3u", "m3u8", "pls", "opml", "ics", "vcf", "diff", "patch", "tex", "bib", "plist",
    "desktop", "pem", "crt", "pub", "strm", "lst", "htaccess", "gitignore", "dockerignore", "editorconfig", "caddyfile", "dockerfile",
)

/** By its name. Without an extension it may be, as with many settings, and it is known when it is read. */
fun textual(name: String): Boolean = name.substringAfterLast('.', "").lowercase().let { it.isEmpty() || it in TEXT || name.startsWith(".env") }

class NotTextException : IOException("Not text")

/** A text file of the NAS while it is seen or changed. */
class TextEdit(val serverId: String, val path: String, bytes: ByteArray) {
    private val mark: Boolean
    private val windows: Boolean

    /** What the file has in the NAS, as far as is known. */
    var original = bytes
        private set
    private var saved by mutableStateOf("")
    val state: TextFieldState
    val name get() = path.substringAfterLast('/')
    val changed get() = !saved.contentEquals(state.text)

    init {
        val text = try {
            // In another encoding it would be saved with other letters.
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            throw NotTextException()
        }
        if ('\u0000' in text) throw NotTextException()
        mark = text.startsWith('\uFEFF')
        // The way Windows ends the lines, unless only some are like that: then they are left as they are.
        windows = "\r\n" in text && !Regex("(?<!\r)\n|\r(?!\n)").containsMatchIn(text)
        saved = text.removePrefix("\uFEFF").let { if (windows) it.replace("\r\n", "\n") else it }
        state = TextFieldState(saved, TextRange.Zero)
    }

    /** @return the text there is now, and what the file has to have for it. */
    fun content(): Pair<String, ByteArray> {
        val text = state.text.toString()
        val lines = if (windows) text.replace("\n", "\r\n") else text
        return text to ((if (mark) "\uFEFF" else "") + lines).encodeToByteArray()
    }

    fun saved(text: String, bytes: ByteArray) {
        saved = text
        original = bytes
    }

    /** Selects the next [words], from the top again after the last. @return whether there are any. */
    fun find(words: String): Boolean {
        val text = state.text
        val from = state.selection.max
        val at = text.indexOf(words, from, ignoreCase = true).takeIf { it >= 0 } ?: text.indexOf(words, ignoreCase = true)
        if (words.isEmpty() || at < 0) return false
        state.edit { selection = TextRange(at, at + words.length) }
        return true
    }
}
