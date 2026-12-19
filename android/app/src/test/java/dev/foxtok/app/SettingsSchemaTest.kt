package dev.foxtok.app

import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class SettingsSchemaTest {
    @Test
    fun proxyRejectsCredentialsMalformedAddressesAndRuleInjection() {
        for (value in listOf("example.org:80", "10.0.2.2:1080", "test-server:65535"))
            assertTrue(value, validProxyAddress(value))
        for (value in listOf("user@host:80", "host:80;https=a:80", "http://example.org:80",
                "10.256.1.2:123", "1.2.3:40", "a..b:1", "host:0", "host:65536", "a:-1", "host:12/path"))
            assertFalse(value, validProxyAddress(value))
    }

    @Test
    fun searchIncludesChoiceLabelsAndUnitsFromSignedSchema() {
        val row = RuntimeSetting("export-name", "Имена файлов", "", "Загрузки", "choice", "date",
            true, "", listOf("date" to "Дата и время", "original" to "Как у оригинала"), null, null, "")
        assertTrue(row.matches("оригинала загрузки"))
        assertTrue(row.matches("файлов дата"))
        assertFalse(row.matches("публикации"))
        val slider = row.copy(type = "slider", choices = emptyList(), range = SettingsSchema.Range(50, 100, 5, "%"))
        assertTrue(slider.matches("загрузки %"))
        assertEquals(Glyph.Download, row.glyph())
        assertEquals(Glyph.Home, row.copy(group = "Навигация").glyph())
    }

    @Test
    fun keywordBoundsAndDependencyTypesAreChecked() {
        val parsed = schema("""[{"id":"mode","keywords":["browser","ссылки"]}]""")
        assertEquals("browser ссылки", SettingsSchema.keywords(parsed.getValue("mode")))
        assertThrows(Exception::class.java) { schema("""[{"id":"mode","keywords":[true]}]""") }
        assertThrows(Exception::class.java) {
            SettingsSchema.apply(
                catalog,
                schema("""[{"id":"mode","requires":{"id":"enabled","value":"true"}}]"""),
            )
        }
    }

    private val catalog =
        """[
        {"id":"enabled","type":"toggle","default":false},
        {"id":"mode","type":"text","default":"video"},
        {"id":"rate","type":"number","default":120}
    ]"""

    private fun schema(rows: String) = SettingsSchema.parse("""{"version":1,"settings":$rows}""")

    @Test
    fun oldRuntimeCatalogWorksWithoutSchema() {
        val result = JSONArray(SettingsSchema.apply(catalog, emptyMap()))
        assertEquals(3, result.length())
        assertEquals("text", result.getJSONObject(1).getString("type"))
    }

    @Test
    fun choiceSliderAndNewSectionAreAddedWithoutChangingIdsOrDefaults() {
        val metadata =
            schema(
                """[
            {"id":"mode","group":"Links","type":"choice","choices":[
                {"value":"video","label":"Posts"},{"value":"public","label":"Profiles"}],
             "requires":{"id":"enabled","value":true}},
            {"id":"rate","type":"slider","min":60,"max":120,"step":30,"unit":"Hz"}
        ]""",
            )
        val result = JSONArray(SettingsSchema.apply(catalog, metadata))
        assertEquals("choice", result.getJSONObject(1).getString("type"))
        assertEquals("video", result.getJSONObject(1).getString("default"))
        assertEquals("Links", result.getJSONObject(1).getString("group"))
        assertEquals("enabled", result.getJSONObject(1).getJSONObject("requires").getString("id"))
        assertEquals("slider", result.getJSONObject(2).getString("type"))
        assertEquals(120, result.getJSONObject(2).getInt("default"))
    }

    @Test
    fun schemaCannotExposeFunctionsMissingFromRuntime() {
        val result =
            JSONArray(
                SettingsSchema.apply(catalog, schema("""[{"id":"missing","type":"toggle"}]""")),
            )
        assertEquals(3, result.length())
    }

    @Test
    fun unknownPropertiesAndExecutableFieldsAreRejected() {
        assertThrows(Exception::class.java) { schema("""[{"id":"mode","script":"code"}]""") }
        assertThrows(Exception::class.java) { schema("""[{"id":"mode","type":"webview"}]""") }
        assertThrows(Exception::class.java) {
            SettingsSchema.parse("""{"version":2,"settings":[]}""")
        }
    }

    @Test
    fun duplicateIdsMissingDependenciesAndCyclesAreRejected() {
        assertThrows(Exception::class.java) { schema("""[{"id":"mode"},{"id":"mode"}]""") }
        assertThrows(Exception::class.java) {
            SettingsSchema.apply(
                catalog,
                schema("""[{"id":"mode","requires":{"id":"absent","value":true}}]"""),
            )
        }
        assertThrows(Exception::class.java) {
            SettingsSchema.apply(
                catalog,
                schema(
                    """[
                {"id":"mode","requires":{"id":"enabled","value":true}},
                {"id":"enabled","requires":{"id":"mode","value":"video"}}
            ]""",
                ),
            )
        }
    }

    @Test
    fun invalidRangesAndUnavailableDefaultAreRejected() {
        assertThrows(Exception::class.java) {
            schema("""[{"id":"rate","type":"slider","min":60,"max":120,"step":0}]""")
        }
        assertThrows(Exception::class.java) {
            schema("""[{"id":"rate","type":"slider","min":60,"max":120,"step":7}]""")
        }
        assertThrows(Exception::class.java) {
            SettingsSchema.apply(
                catalog,
                schema("""[{"id":"rate","type":"slider","min":60,"max":90,"step":30}]"""),
            )
        }
    }

    @Test
    fun schemaCannotChangeStoredValueType() {
        assertThrows(Exception::class.java) {
            SettingsSchema.apply(catalog, schema("""[{"id":"mode","type":"toggle"}]"""))
        }
    }

    @Test
    fun streamAndTextSizeAreBounded() {
        assertThrows(Exception::class.java) {
            SettingsSchema.read(ByteArray(SettingsSchema.MAX_BYTES + 1).inputStream())
        }
        assertThrows(Exception::class.java) {
            SettingsSchema.parse(" ".repeat(SettingsSchema.MAX_BYTES + 1))
        }
    }
}
