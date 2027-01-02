package com.vgege.nasmanager

import android.app.Activity
import android.content.Context
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.vgege.nasmanager.core.api.Retention
import com.vgege.nasmanager.core.api.Schedule
import com.vgege.nasmanager.core.form.Field
import com.vgege.nasmanager.core.form.FieldType
import com.vgege.nasmanager.core.form.problems
import com.vgege.nasmanager.data.AppState
import com.vgege.nasmanager.data.Quiet
import com.vgege.nasmanager.data.Server
import com.vgege.nasmanager.data.Theme
import com.vgege.nasmanager.ui.MoreScreen
import com.vgege.nasmanager.ui.NasTheme
import com.vgege.nasmanager.ui.SettingsActions
import com.vgege.nasmanager.ui.SettingsScreen
import com.vgege.nasmanager.ui.bytes
import com.vgege.nasmanager.ui.date
import com.vgege.nasmanager.ui.fahrenheit
import com.vgege.nasmanager.ui.message
import com.vgege.nasmanager.ui.retention
import com.vgege.nasmanager.ui.schedule
import com.vgege.nasmanager.ui.shortDate
import com.vgege.nasmanager.ui.temperature
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.w3c.dom.Element

/** As the real ones do. */
class Screen : Activity() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        Texts.apply(this, base)
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en", application = TestApp::class)
class LanguageTest {
    @get:Rule
    val compose = createComposeRule()
    private val locale = Locale.getDefault()

    @After
    fun restore() {
        Locale.setDefault(locale)
        fahrenheit = false
    }

    /** What every language has to have: each text with what goes in it. */
    private fun texts(folder: String): Map<String, List<String>> {
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File("src/main/res/$folder/strings.xml")).documentElement
        val all = (0 until root.childNodes.length).map(root.childNodes::item).filterIsInstance<Element>()
        assertEquals("repeated", all.size, all.map { it.tagName to it.getAttribute("name") }.toSet().size)
        return all.filter { it.getAttribute("translatable") != "false" }.associate { text ->
            val forms = text.getElementsByTagName("item").let { items -> (0 until items.length).map { items.item(it).textContent } }
            val used = forms.ifEmpty { listOf(text.textContent) }.map { Regex("%\\d\\$.").findAll(it).map { found -> found.value }.sorted().joinToString() }
            "${text.tagName} ${text.getAttribute("name")}" to used.distinct()
        }
    }

    @Test
    fun everyLanguageHasEveryText() {
        val folders = File("src/main/res").list()!!.filter { it.startsWith("values-") && File("src/main/res/$it/strings.xml").exists() }
        assertEquals(LANGUAGES.toSet(), setOf("en") + folders.map { it.removePrefix("values-") })
        val offered = Regex("name=\"(\\w+)\"").findAll(File("src/main/res/xml/languages.xml").readText()).map { it.groupValues[1] }.toList()
        assertEquals(LANGUAGES, offered)
        folders.forEach { assertEquals(it, texts("values"), texts(it)) }
    }

    /** They belong in the resources. */
    @Test
    fun noTextIsWrittenInTheCode() {
        val literal = Regex("\"[^\"\\n]*[áéíóúñÁÉÍÓÚÑ¿¡«»][^\"\\n]*\"")
        val found = listOf(File("src/main/kotlin"), File("../core/src/main/kotlin")).flatMap { it.walk().filter(File::isFile) }
            .flatMap { file -> literal.findAll(file.readText()).map { "${file.name}: ${it.value}" } }
        assertEquals(emptyList<String>(), found)
    }

    @Test
    fun speaksEnglish() {
        compose.setContent { NasTheme { MoreScreen(0) {} } }
        compose.onNodeWithText("Search an option").performTextInput("SHARED")
        compose.onNodeWithText("Shared folders").assertExists()
        assertEquals("every 15 minutes", schedule(Schedule("*/15", "*", "*", "*", "*")))
        assertEquals("every day at 3:05", schedule(Schedule("5", "3", "*", "*", "*")))
        assertEquals("Mondays, Fridays at 0:00", schedule(Schedule("0", "0", "*", "*", "mon,fri")))
        assertEquals("1 week", retention(Retention(1, "WEEK")))
        val port = Field("port", "Port", FieldType.Number(whole = true, max = 65535.0), required = true)
        assertEquals("“Port” is missing", port.problems(null).single().message)
        assertEquals("“Port”: the maximum is 65535", port.problems(JsonPrimitive(70000)).single().message)
    }

    @Test
    @Config(qualifiers = "es")
    fun speaksSpanish() {
        assertEquals("cada 15 minutos", schedule(Schedule("*/15", "*", "*", "*", "*")))
        assertEquals("los lunes, viernes a las 0:00", schedule(Schedule("0", "0", "*", "*", "mon,fri")))
        assertEquals("2 semanas", retention(Retention(2, "WEEK")))
        assertEquals("Falta «Puerto»", Field("port", "Puerto", FieldType.Number(whole = true), required = true).problems(null).single().message)
    }

    @Test
    @Config(qualifiers = "fr")
    fun speaksEnglishWhenItDoesNotKnowTheLanguage() = assertEquals("Settings", tr(R.string.settings))

    @Test
    fun namesEachLanguageInItself() = assertEquals(listOf("English", "Español"), LANGUAGES.map(::languageName))

    /** Before Android 13 it is up to the app. */
    @Test
    @Config(sdk = [30], qualifiers = "en")
    fun changesLanguageByItself() {
        val app = RuntimeEnvironment.getApplication() as TestApp
        val screen = Robolectric.buildActivity(Screen::class.java).create().get()
        assertNull(Texts.chosen(app))
        assertEquals("Settings", tr(R.string.settings))

        Texts.choose(screen, "es")
        assertEquals("es", Texts.chosen(app))
        assertEquals("Ajustes", tr(R.string.settings))
        assertEquals("es", Locale.getDefault().language)
        assertEquals("Ajustes", Robolectric.buildActivity(Screen::class.java).create().get().getString(R.string.settings))
        // As Android does once the app has started.
        Locale.setDefault(Locale.ENGLISH)
        assertEquals("1,5 KiB", bytes(1536))
        assertTrue(date(1767200000000).contains("dic"))
        assertTrue(shortDate(app, 1767200000000, day = true, time = false).contains("dic"))
        // As when the phone turns, or changes its own language.
        Texts.start(app)
        assertEquals("Ajustes", tr(R.string.settings))

        Texts.choose(screen, null)
        assertNull(Texts.chosen(app))
        assertEquals("Settings", tr(R.string.settings))
        assertEquals("en", Locale.getDefault().language)
    }

    @Test
    fun changesTheSettings() {
        var state = AppState(listOf(Server(id = "1", name = "Casa", host = "h", username = "u", apiKey = "k")))
        val done = mutableListOf<String>()
        val actions = object : SettingsActions {
            override fun language(language: String?) { done += "language $language" }
            override fun change(change: (AppState) -> AppState) { state = change(state) }
            override fun toggleLock() { done += "lock" }
            override fun notify(server: Server, enable: Boolean) { done += "notify ${server.id} $enable" }
            override fun addTile() { done += "tile" }
            override fun export() { done += "export" }
            override fun import() { done += "import" }
            override fun open(url: String) { done += url }
        }
        compose.setContent { NasTheme { SettingsScreen(state, "es", "1.2.3", actions) {} } }
        fun tap(text: String) = compose.onNode(hasText(text)).performScrollTo().performClick()
        tap("English")
        tap("Dark")
        tap("°F")
        tap("Large")
        compose.onNodeWithText("Keep the screen on").performScrollTo().performClick()
        tap("Lock the app")
        tap("Hide its contents")
        tap("Casa")
        tap("Quiet hours")
        assertEquals(Quiet(), state.quiet)
        tap("Export")
        tap("Import")
        compose.onNodeWithText("1.2.3").assertExists()
        assertEquals(listOf("language en", "lock", "notify 1 true", "export", "import"), done)
        assertEquals(Theme.DARK, state.theme)
        assertEquals(14, state.consoleSize)
        assertTrue(state.fahrenheit && state.keepAwake && state.hidden)
    }

    @Test
    fun showsTemperaturesAsPreferred() {
        assertEquals("40 °C", temperature(40.0))
        fahrenheit = true
        assertEquals("104 °F", temperature(40.0))
    }
}
