package com.xalitoria.menu.editor

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.PolymorphicSerializer
import kotlinx.serialization.descriptors.PolymorphicKind
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.descriptors.elementDescriptors
import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.descriptors.getPolymorphicDescriptors
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.serializer
import net.xalitoria.menu.Action
import net.xalitoria.menu.Catalog
import net.xalitoria.menu.Condition
import net.xalitoria.menu.model.Activator
import net.xalitoria.menu.model.Menu
import net.xalitoria.menu.model.Within
import net.xalitoria.menu.model.WithinRange

/**
 * Describes the menu format as JSON for the editor: every class that a menu file can contain, with the keys it takes, the
 * type and default of each key, and the comment from the source.
 *
 * The structure comes from the serializer descriptors, which are what reads the files, so it cannot differ from the
 * format. The comments come from [SourceDocs]. The result has this shape:
 *
 * ```json
 * { "root": "Menu",
 *   "types": { "Menu": { "doc": "...", "fields": [ { "key": "title", "type": { "kind": "string" }, "required": true, "doc": "..." } ] } },
 *   "poly": { "Action": { "close": "Action:close" } },
 *   "catalogs": { "players": { "name": "Steve" } } }
 * ```
 *
 * A field may also have `min` and `max`, the limits of a number (of each entry of a list), from `Within` on the model.
 *
 * A type is a `kind` (`string`, `int`, `number`, `boolean`, `duration`, `dynamic` with `of` `int` or `boolean`, `enum` with `values`, `list` and `map` with `of`,
 * `object` with the name of a type, `poly` with the name of a base) and nothing else. An object of a polymorphic base is
 * written with a `type` key whose value is a name of `poly`.
 */
@OptIn(ExperimentalSerializationApi::class)
class SchemaBuilder(
    private val module: SerializersModule,
    private val docs: SourceDocs,
    private val version: String,
    /** What the elements of each built-in catalog hold: name of each value to an example. */
    private val catalogs: Map<String, Map<String, String>> = emptyMap(),
) {
    private val types = sortedMapOf<String, TypeDef>()
    private val bases = linkedMapOf<String, Map<String, String>>()

    fun build(): SchemaFile {
        val root = describe(Menu.serializer().descriptor)
        val baseDescriptors = mapOf(
            "Action" to PolymorphicSerializer(Action::class).descriptor,
            "Condition" to PolymorphicSerializer(Condition::class).descriptor,
            "Catalog" to PolymorphicSerializer(Catalog::class).descriptor,
            "Activator" to serializer<Activator>().descriptor,
        )
        // Walking a variant can reach more bases and more variants, so go on until nothing is new.
        for ((key, value) in baseDescriptors) base(key, value)
        return SchemaFile(
            version = version,
            root = root,
            types = types,
            catalogs = catalogs.toSortedMap().mapValues { it.value },
            poly = bases.toSortedMap().mapValues { it.value.toSortedMap() },
        )
    }

    /** Registers the base called [name] with its variants, and the variants as types called `Name:variant`. */
    private fun base(name: String, descriptor: SerialDescriptor) {
        if (name in bases) return
        bases[name] = emptyMap()
        val variants = when (descriptor.kind) {
            PolymorphicKind.SEALED -> descriptor.getElementDescriptor(1).elementDescriptors.toList()
            else -> module.getPolymorphicDescriptors(descriptor)
        }
        bases[name] = variants.associate { variant -> variant.serialName to define("$name:${variant.serialName}", variant, base = name) }
    }

    private fun describe(descriptor: SerialDescriptor): String = define(typeId(descriptor), descriptor)

    private fun typeId(descriptor: SerialDescriptor): String = descriptor.serialName.removeSuffix("?").substringAfterLast('.')

    private fun define(id: String, descriptor: SerialDescriptor, base: String? = null): String {
        if (id in types) return id
        types[id] = TypeDef(fields = []) // Breaks a cycle of classes that refer to each other.
        val source = docs.find(descriptor.serialName.removeSuffix("?"), base)
        val renames = (0 until descriptor.elementsCount).map { descriptor.getElementName(it) }
            .associateWith(::kebab)
            .filter { [prop, key] -> prop != key }
        val fields = (0 until descriptor.elementsCount).mapNotNull { index ->
            val property = descriptor.getElementName(index)
            // Packed custom item properties are written under their own namespaced keys (`"plugin:name"`), not under `properties`.
            if (id == "Item" && property == "properties") return@mapNotNull null
            val documented = source?.fields?.get(property)
            // The limits of a number (of each entry, for a list), from `@Within` or `@WithinRange` on the model.
            val annotations = descriptor.getElementAnnotations(index)
            val within = annotations.filterIsInstance<Within>().firstOrNull()
            val withinRange = annotations.filterIsInstance<WithinRange>().firstOrNull()
            val min = within?.min?.takeIf { it != Long.MIN_VALUE }?.let(::JsonPrimitive)
                ?: withinRange?.min?.takeIf { it.isFinite() }?.let(::JsonPrimitive)
            val max = within?.max?.takeIf { it != Long.MAX_VALUE }?.let(::JsonPrimitive)
                ?: withinRange?.max?.takeIf { it.isFinite() }?.let(::JsonPrimitive)
            val fieldDesc = descriptor.getElementDescriptor(index)
            val isEnum = fieldDesc.kind == SerialKind.ENUM
            val elementIsEnum = fieldDesc.kind == StructureKind.LIST && fieldDesc.getElementDescriptor(0).kind == SerialKind.ENUM
            FieldDef(
                key = kebab(property),
                type = typeOf(fieldDesc),
                required = !descriptor.isElementOptional(index),
                default = documented?.default?.let { literal(it, isEnum = isEnum, elementIsEnum = elementIsEnum) },
                min = min,
                max = max,
                doc = documented?.doc?.takeIf { it.isNotEmpty() }?.let { kebabDocRefs(it, renames) },
            )
        }
        types[id] = TypeDef(doc = source?.doc?.takeIf { it.isNotEmpty() }?.let { kebabDocRefs(it, renames) }, fields = fields)
        return id
    }

    private fun typeOf(descriptor: SerialDescriptor): FieldType {
        val serial = descriptor.serialName.removeSuffix("?")
        return when {
            serial in DURATION_SERIAL_NAMES -> FieldType.Time
            // A number or a switch that may be written as text with placeholders: the editor offers a box that takes either.
            serial == DYNAMIC_INT_SERIAL -> DynamicType("int")
            serial == DYNAMIC_BOOLEAN_SERIAL -> DynamicType("boolean")
            descriptor.kind is PrimitiveKind -> when (descriptor.kind) {
                PrimitiveKind.BOOLEAN -> FieldType.Switch
                PrimitiveKind.BYTE, PrimitiveKind.SHORT, PrimitiveKind.INT, PrimitiveKind.LONG -> FieldType.Whole
                PrimitiveKind.FLOAT, PrimitiveKind.DOUBLE -> FieldType.Decimal
                else -> FieldType.Text
            }
            descriptor.kind == SerialKind.ENUM -> EnumType(descriptor.elementNames.toList())
            descriptor.kind == StructureKind.LIST -> ListType(typeOf(descriptor.getElementDescriptor(0)))
            descriptor.kind == StructureKind.MAP -> MapType(typeOf(descriptor.getElementDescriptor(1)))
            descriptor.kind == PolymorphicKind.OPEN -> {
                val name = descriptor.serialName.substringAfter('<').substringBefore('>')
                val baseClass = when (name) {
                    "Action" -> Action::class
                    "Condition" -> Condition::class
                    "Catalog" -> Catalog::class
                    else -> error("The editor does not know the base '$name'")
                }
                base(name, PolymorphicSerializer(baseClass).descriptor)
                PolyType(name)
            }
            descriptor.kind == PolymorphicKind.SEALED -> {
                val name = typeId(descriptor)
                base(name, descriptor)
                PolyType(name)
            }
            descriptor.kind == StructureKind.CLASS || descriptor.kind == StructureKind.OBJECT -> ObjectType(describe(descriptor))
            else -> FieldType.Anything
        }
    }

    companion object {
        private val DURATION_SERIAL_NAMES = setOf("net.xalitoria.menu.model.Duration", "kotlin.time.Duration")
        private const val DYNAMIC_INT_SERIAL = "net.xalitoria.menu.model.DynamicInt"
        private const val DYNAMIC_BOOLEAN_SERIAL = "net.xalitoria.menu.model.DynamicBoolean"

        private val DYNAMIC_WRAPPER = Regex("""Dynamic\w+\((.*)\)""")
        private val INT_LITERAL = Regex("""-?\d[\d_]*[Ll]?""")
        private val FLOAT_LITERAL = Regex("""-?\d[\d_]*(?:\.\d+[Ff]?|[Ff])""")
        private val DURATION_LITERAL = Regex("""(\d+)\.(seconds|minutes|milliseconds)""")
        private val QUALIFIED_ENUM = Regex("""[\w.]+\.([A-Z][A-Z0-9_]*)""")
        private val ENUM_IDENT = Regex("""[A-Z][A-Z0-9_]*""")
        private val INLINE_CODE = Regex("""`([a-z][A-Za-z0-9]*)`""")

        /** `dynamicAmount` is written `dynamic-amount` in menu files. */
        fun kebab(property: String): String = buildString {
            for ([i, c] in property.withIndex()) {
                if (c.isUpperCase()) { if (i > 0) append('-'); append(c.lowercaseChar()) } else append(c)
            }
        }

        /** Rewrites backtick-quoted Kotlin camelCase property references to their HOCON kebab-case key names outside code fences. */
        internal fun kebabDocRefs(doc: String, renames: Map<String, String>): String {
            if (renames.isEmpty()) return doc
            var inFence = false
            return doc.lines().joinToString("\n") { line ->
                if (line.trimStart().startsWith("```")) {
                    inFence = !inFence
                    line
                } else if (inFence) {
                    line
                } else {
                    INLINE_CODE.replace(line) { m -> renames[m.groupValues[1]]?.let { "`$it`" } ?: m.value }
                }
            }
        }

        /** The default of a property as JSON, for literals that can be represented; null for expressions. */
        fun literal(expression: String, isEnum: Boolean = false, elementIsEnum: Boolean = false): JsonElement? {
            val text = expression.trim()
            DYNAMIC_WRAPPER.matchEntire(text)?.let { return literal(it.groupValues[1], isEnum, elementIsEnum) }
            return when {
                text == "null" -> null
                text == "[]" || text == "emptyList()" -> JsonArray([])
                text == "emptyMap()" -> JsonObject(emptyMap())
                text == "true" -> JsonPrimitive(true)
                text == "false" -> JsonPrimitive(false)
                text.startsWith("\"") -> parseStringLiteral(text)?.let(::JsonPrimitive)
                INT_LITERAL.matches(text) -> text.removeSuffix("L").removeSuffix("l").replace("_", "").toLongOrNull()?.let(::JsonPrimitive)
                FLOAT_LITERAL.matches(text) -> text.removeSuffix("f").removeSuffix("F").replace("_", "").toDoubleOrNull()?.let(::JsonPrimitive)
                DURATION_LITERAL.matches(text) -> {
                    val [n, unit] = text.split('.')
                    JsonPrimitive(n + when (unit) { "seconds" -> "s"; "minutes" -> "m"; else -> "ms" })
                }
                QUALIFIED_ENUM.matches(text) -> JsonPrimitive(text.substringAfterLast('.'))
                isEnum && ENUM_IDENT.matches(text) -> JsonPrimitive(text)
                text.startsWith("[") && text.endsWith("]") -> {
                    val inner = text.substring(1, text.length - 1).trim()
                    if (inner.isEmpty()) JsonArray([])
                    else {
                        val parts = splitTopLevel(inner) ?: return null
                        val items = parts.mapNotNull { literal(it, isEnum = elementIsEnum) }
                        if (items.size == parts.size) JsonArray(items) else null
                    }
                }
                else -> null
            }
        }

        private fun parseStringLiteral(text: String): String? {
            if (text.length < 2 || !text.startsWith("\"") || !text.endsWith("\"")) return null
            val out = StringBuilder(text.length - 2)
            var i = 1
            while (i < text.length - 1) {
                val c = text[i]
                if (c == '"') return null // Reject unescaped inner quotes such as `"a" + "b"`.
                if (c == '\\') {
                    i++
                    if (i >= text.length - 1) return null
                    when (val esc = text[i]) {
                        '"', '\\', '\'', '$' -> out.append(esc)
                        'n' -> out.append('\n')
                        'r' -> out.append('\r')
                        't' -> out.append('\t')
                        'b' -> out.append('\b')
                        else -> return null
                    }
                } else {
                    out.append(c)
                }
                i++
            }
            return out.toString()
        }

        private fun splitTopLevel(inner: String): List<String>? {
            val parts = mutableListOf<String>()
            val current = StringBuilder()
            var depth = 0
            var inString = false
            var i = 0
            while (i < inner.length) {
                val c = inner[i]
                when {
                    inString -> {
                        current.append(c)
                        if (c == '\\') {
                            i++
                            if (i >= inner.length) return null
                            current.append(inner[i])
                        } else if (c == '"') {
                            inString = false
                        }
                    }
                    c == '"' -> { inString = true; current.append(c) }
                    c in "([{" -> { depth++; current.append(c) }
                    c in ")]}" -> { depth--; if (depth < 0) return null; current.append(c) }
                    c == ',' && depth == 0 -> {
                        val item = current.toString().trim()
                        if (item.isEmpty()) return null
                        parts += item
                        current.clear()
                    }
                    else -> current.append(c)
                }
                i++
            }
            if (inString || depth != 0) return null
            val tail = current.toString().trim()
            if (tail.isNotEmpty()) parts += tail
            return parts
        }
    }
}
