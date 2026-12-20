import com.typesafe.config.ConfigFactory
import com.xalitoria.menu.editor.DynamicType
import com.xalitoria.menu.editor.FieldType
import com.xalitoria.menu.editor.ListType
import com.xalitoria.menu.editor.MapType
import com.xalitoria.menu.editor.ObjectType
import com.xalitoria.menu.editor.PolyType
import com.xalitoria.menu.editor.SchemaBuilder
import com.xalitoria.menu.editor.SchemaFile
import com.xalitoria.menu.editor.SourceDocs
import com.xalitoria.menu.editor.builtIn
import com.xalitoria.menu.editor.schema
import com.xalitoria.menu.editor.schemaJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import mc.xalitoria.menu.paper.format.MenuFormat
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SchemaTest {
    private val menuDirectory: Path = Path.of(System.getProperty("user.dir")).parent
    private val file: Path = menuDirectory.resolve("editor/web/schema.json")

    @Test
    fun `the file in web is up to date`() {
        val fresh = schema(menuDirectory, "test")
        // The version is the only thing the build puts in that the sources do not.
        val current = Files.readString(file).replace(Regex("\"version\": \"[^\"]*\""), "\"version\": \"test\"")
        assertEquals(fresh, current, "web/schema.json is out of date: run ./gradlew :menu:editor:schema")
    }

    private val schema: SchemaFile = schemaJson.decodeFromString(SchemaFile.serializer(), Files.readString(file))

    private fun fields(type: String) = schema.types.getValue(type).fields.associateBy { it.key }

    @Test
    fun `every key of a written menu is in the schema`() {
        val format = MenuFormat(builtIn().module)
        val menu = format.decode(
            """
            title = "T"
            commands = [x]
            args = [who]
            refresh = 5s
            open-with = [{ type = chat, text = hi }]
            items.a {
              material = stone
              slot = 0
              amount = "%x%"
              hide = [enchantments]
              view.require = [{ condition { type = permission, node = a.b } }]
              click.left.actions = [{ type = message, text = hi }, { type = sound, sound = a.b }]
              food { nutrition = 3, always-edible = true }
              tool { rules = [ { blocks = [stone], speed = 2 } ] }
            }
            animation.frames = [ { delay = 2s, items.f { material = stone, slot = 1 } } ]
            """.trimIndent(),
        )
        val written = ConfigFactory.parseString(format.encode(menu)).root().unwrapped()
        val problems = mutableListOf<String>()
        check(written, schema.root, problems)
        assertEquals(emptyList(), problems)
    }

    /** Walks [value] through the type [typeName], noting each key that the schema does not know. */
    private fun check(value: Any?, typeName: String, problems: MutableList<String>) {
        val map = value as? Map<*, *> ?: return
        val fields = fields(typeName)
        val discriminated = map["type"] as? String
        for ([rawKey, entryValue] in map) {
            val key = rawKey as String
            if (key == "type" && discriminated != null && typeName.contains(':')) continue
            val field = fields[key]
            if (field == null) { problems += "$typeName has no key '$key'"; continue }
            walk(entryValue, field.type, problems)
        }
    }

    private fun walk(value: Any?, type: FieldType, problems: MutableList<String>) {
        when (type) {
            is ObjectType -> check(value, type.type, problems)
            is ListType -> (value as? List<*>)?.forEach { walk(it, type.of, problems) }
            is MapType -> (value as? Map<*, *>)?.values?.forEach { walk(it, type.of, problems) }
            is PolyType -> {
                val name = (value as? Map<*, *>)?.get("type") as? String ?: return
                val variant = schema.poly.getValue(type.base)[name]
                if (variant == null) problems += "no ${type.base} called '$name'" else check(value, variant, problems)
            }
            else -> {}
        }
    }

    @Test
    fun `a number that may be placeholder text is dynamic`() {
        val fields = fields("Item")
        assertEquals(DynamicType("int"), fields.getValue("amount").type)
        assertEquals("1", (fields.getValue("amount").default as JsonPrimitive).content)
        assertEquals(DynamicType("boolean"), fields.getValue("glow").type)
        assertEquals(null, fields["dynamic-amount"], "the amount is one key")
    }

    @Test
    fun `the limits of a number come from the model`() {
        val fields = fields("Item")
        assertEquals(JsonPrimitive(1L) to JsonPrimitive(99L), fields.getValue("amount").min to fields.getValue("amount").max)
        assertEquals(JsonPrimitive(35L), fields.getValue("inventory-slots").max)
        assertEquals(null, fields.getValue("slot").max, "a limit that is not there is left out")
        assertEquals(JsonPrimitive(9L), fields("Menu").getValue("size").min)
        // The numbers of actions and conditions have theirs too, including decimal ranges.
        assertEquals(JsonPrimitive(0L) to JsonPrimitive(100L), fields("Action:chance").getValue("percent").let { it.min to it.max })
        assertEquals(JsonPrimitive(0L) to JsonPrimitive(255L), fields("Action:potion").getValue("amplifier").let { it.min to it.max })
        assertEquals(JsonPrimitive(0.5) to JsonPrimitive(2.0), fields("Action:sound").getValue("pitch").let { it.min to it.max })
        assertEquals(JsonPrimitive(0.0) to JsonPrimitive(1.0), fields("Action:boss-bar").getValue("progress").let { it.min to it.max })
        assertEquals(JsonPrimitive(0.5) to JsonPrimitive(128.0), fields("Catalog:entities").getValue("radius").let { it.min to it.max })
    }

    @Test
    fun `the file is written as the model and read back as it`() {
        // What the editor reads is what the model says: the same text from the same classes, with a `kind` on every type and nothing written for what is null.
        val text = Files.readString(file)
        assertEquals(text.trimEnd(), schemaJson.encodeToString(SchemaFile.serializer(), schema))
        assertTrue("\"kind\": \"string\"" in text && "\"fields\": []" in text && "null" !in text)
    }

    @Test
    fun `keys are kebab-case`() {
        assertEquals("max-stack-size", SchemaBuilder.kebab("maxStackSize"))
        assertEquals("on-open", SchemaBuilder.kebab("onOpen"))
        assertEquals("nbt", SchemaBuilder.kebab("nbt"))
    }

    @Test
    fun `comments and defaults are read`() {
        val docs = SourceDocs.scanFile(
            """
            package a.b

            /** A thing. See [Other]. */
            @Serializable @SerialName("thing")
            data class Thing(
                /** How many. */
                val count: Int = 3,
                val names: List<String> = [],
                val label: String = "x, y",
            ) : Base, Other<String> {
                val ignored: Int = 1
            }

            sealed interface Outer {
                /** Inner doc. */
                @Serializable
                data class Inner(val v: Boolean = true) : Outer
            }
            """.trimIndent(),
        ).toMap()
        val thing = docs.getValue("thing")
        assertEquals("A thing. See `Other`.", thing.doc)
        assertEquals("How many.", thing.fields.getValue("count").doc)
        assertEquals("3", thing.fields.getValue("count").default)
        assertEquals("\"x, y\"", thing.fields.getValue("label").default)
        assertEquals(listOf("Base", "Other"), thing.supertypes)
        assertEquals("Inner doc.", docs.getValue("a.b.Outer.Inner").doc)
    }

    @Test
    fun `the schema has the bases and their variants`() {
        assertEquals(setOf("Action", "Activator", "BedrockField", "Catalog", "Condition", "DialogBodyElement", "DialogInputField"), schema.poly.keys)
        assertTrue("close" in schema.poly.getValue("Action") && "permission" in schema.poly.getValue("Condition") && "client" in schema.poly.getValue("Condition"))
        assertEquals(setOf("dropdown", "input", "label", "slider", "step-slider", "toggle"), schema.poly.getValue("BedrockField").keys)
        assertEquals(setOf("item", "text"), schema.poly.getValue("DialogBodyElement").keys)
        assertEquals(setOf("boolean", "number-range", "single-option", "text"), schema.poly.getValue("DialogInputField").keys)
        // Every variant a base names is a type of the schema.
        for ([base, variants] in schema.poly) for (type in variants.values) assertTrue(type in schema.types, "$base: $type")
    }

    @Test
    fun `the schema says what the elements of each catalog hold`() {
        assertEquals(schema.poly.getValue("Catalog").keys, schema.catalogs.keys, "every catalog of the schema has its values listed")
        assertEquals(setOf("name", "uuid"), schema.catalogs.getValue("players").keys)
    }

    @Test
    fun `literal parser handles escapes, quoted commas, enum lists, durations, and rejects concatenation`() {
        assertNull(SchemaBuilder.literal("null"))
        assertEquals(JsonPrimitive("hi \"there\"\n\$1\\t\t"), SchemaBuilder.literal(""""hi \"there\"\n\$1\\t\t""""))
        assertNull(SchemaBuilder.literal(""""a" + "b""""))
        assertEquals(JsonArray([JsonPrimitive("a, b"), JsonPrimitive("c")]), SchemaBuilder.literal("""["a, b", "c"]"""))
        assertEquals(JsonPrimitive(1.0), SchemaBuilder.literal("1f"))
        assertEquals(JsonPrimitive("5s"), SchemaBuilder.literal("5.seconds"))
        assertEquals(JsonPrimitive("STATIC"), SchemaBuilder.literal("ObtainMethod.STATIC"))
        assertEquals(JsonPrimitive("STATIC"), SchemaBuilder.literal("STATIC", isEnum = true))
        assertNull(SchemaBuilder.literal("STATIC", isEnum = false))
        assertEquals(JsonArray([JsonPrimitive("LEFT"), JsonPrimitive("RIGHT")]), SchemaBuilder.literal("[LEFT, RIGHT]", elementIsEnum = true))
        assertNull(SchemaBuilder.literal("[LEFT, RIGHT]", elementIsEnum = false))
    }

    @Test
    fun `SourceDocs skips line comments inside primary constructors`() {
        val docs = SourceDocs.scanFile(
            """
            package a.b
            data class Sample(
                // Contains a stray ) and , in a line comment
                val count: Int = 3, // trailing comment )
                val name: String = "ok",
            )
            """.trimIndent(),
        ).toMap().getValue("a.b.Sample")
        assertEquals("3", docs.fields.getValue("count").default)
        assertEquals("\"ok\"", docs.fields.getValue("name").default)
    }

    @Test
    fun `SourceDocs preserves fenced code blocks and bullet lists`() {
        val cleaned = SourceDocs.clean(
            """
            /**
             * Intro with [link].
             *
             * - first [item]
             *   continued;
             * - second item.
             *
             * ```hocon
             * matrix {
             *     cells = ["#"]
             * }
             * ```
             */
            """.trimIndent(),
        )
        assertEquals(
            "Intro with `link`.\n\n- first `item` continued;\n- second item.\n\n```hocon\nmatrix {\n    cells = [\"#\"]\n}\n```",
            cleaned,
        )
    }

    @Test
    fun `SchemaBuilder rewrites camelCase field references to kebab-case outside fences`() {
        val doc = "Set `maxLines` or `fallbackMenu`.\n\n```hocon\n# keep `maxLines` raw in code\n```"
        assertEquals(
            "Set `max-lines` or `fallback-menu`.\n\n```hocon\n# keep `maxLines` raw in code\n```",
            SchemaBuilder.kebabDocRefs(doc, mapOf("maxLines" to "max-lines", "fallbackMenu" to "fallback-menu")),
        )
    }
}
