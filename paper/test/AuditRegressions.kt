import com.typesafe.config.ConfigFactory
import mc.xalitoria.menu.paper.action.Actions
import mc.xalitoria.menu.paper.action.Effects
import mc.xalitoria.menu.paper.api.TypeRegistry
import mc.xalitoria.menu.paper.catalog.Catalogs
import mc.xalitoria.menu.paper.condition.Conditions
import mc.xalitoria.menu.paper.condition.PlayerConditions
import mc.xalitoria.menu.paper.deluxemenus.DeluxeMenusImporter
import mc.xalitoria.menu.paper.deluxemenus.ImportedMenu
import mc.xalitoria.menu.paper.editor.EditorGuard
import mc.xalitoria.menu.paper.editor.PendingEdits
import mc.xalitoria.menu.paper.format.MenuFormat
import mc.xalitoria.menu.paper.format.MenuFormatException
import mc.xalitoria.menu.paper.runtime.PageState
import mc.xalitoria.menu.paper.runtime.layoutPage
import mc.xalitoria.menu.paper.runtime.sortElements
import net.xalitoria.menu.Action
import net.xalitoria.menu.ActionType
import net.xalitoria.menu.ActivatorFilter
import net.xalitoria.menu.ActivatorType
import net.xalitoria.menu.Condition
import net.xalitoria.menu.ConditionType
import net.xalitoria.menu.MenuContext
import net.xalitoria.menu.Settings
import net.xalitoria.menu.model.Activator
import net.xalitoria.menu.model.DynamicInt
import net.xalitoria.menu.model.Menu
import java.nio.file.Files
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Regression tests for runtime, editor security, DeluxeMenus importer, format, and API bugs found during audit. */
class AuditRegressions {
    @Test
    fun dynamicIntAndSettingsRejectNonFiniteAndTruncatedNumbers() {
        assertNull(DynamicInt("%v%").resolve { "NaN" })
        assertNull(DynamicInt("%v%").resolve { "Infinity" })
        assertNull(DynamicInt("%v%").resolve { "-Infinity" })
        assertNull(DynamicInt("%v%").resolve { "1e20" })
        assertEquals(42, DynamicInt("%v%").resolve { "42.7" })

        val settings = Settings(mapOf("flt" to 3.9, "wholeDouble" to 4.0, "huge" to 1e30, "nanStr" to "NaN", "infStr" to "Infinity", "ok" to 7))
        assertNull(settings.long("flt"), "non-integral float must not silently truncate")
        assertEquals(4L, settings.long("wholeDouble"))
        assertNull(settings.long("huge"), "out-of-range double must not clamp to Long.MAX_VALUE")
        assertEquals(7L, settings.long("ok"))
        assertNull(settings.double("nanStr"))
        assertNull(settings.double("infStr"))
        assertEquals(3.9, settings.double("flt"))
    }

    @Test
    fun editorGuardRejectsInvalidIpLiteralsAndSpoofedLeftmostXff() {
        assertNull(EditorGuard.parseIp("999.999.999.999"))
        assertNull(EditorGuard.parseIp("dead:beef"))
        assertNull(EditorGuard.parseIp("not.an.ip"))
        assertEquals("198.51.100.77", EditorGuard.resolveClientIp("127.0.0.1", null, "1.2.3.4, 198.51.100.77", trustProxy = true))
        assertEquals("203.0.113.9", EditorGuard.resolveClientIp("::1", null, "1.2.3.4, 203.0.113.9, 10.0.0.1", trustProxy = true))
        assertEquals("192.168.1.5", EditorGuard.resolveClientIp("127.0.0.1", null, "192.168.1.5", trustProxy = true))
    }

    @Test
    fun pendingEditsEnforcesPerSourceLimitWhenClientIpIsNull() {
        val pending = PendingEdits(limit = 50, perSourceLimit = 2)
        val menuObj = ConfigFactory.parseString("title = x").root()
        pending.add("alice", "m1", menuObj, emptyList(), clientIp = null, sourceKey = "relay:shareA")
        pending.add("bob", "m2", menuObj, emptyList(), clientIp = null, sourceKey = "relay:shareA")
        pending.add("charlie", "m3", menuObj, emptyList(), clientIp = null, sourceKey = "relay:shareA")
        pending.add("admin", "other", menuObj, emptyList(), clientIp = null, sourceKey = "relay:shareB")

        val list = pending.list()
        assertEquals(3, list.size)
        assertEquals(listOf("m2", "m3", "other"), list.map { it.name })
    }

    @Test
    fun pagingHandlesMixedNumericStringSortAndEmptySlots() {
        // >= 40 mixed items exercises TimSort merge invariants (would throw IllegalArgumentException if non-transitive).
        val mixed = (1..20).flatMap { i ->
            listOf(
                mapOf("v" to (i * 5).toString()),
                mapOf("v" to "${i}a"),
                mapOf("v" to i.toString()),
            )
        }
        val asc = sortElements(mixed, "v", descending = false)
        assertEquals(mixed.size, asc.size)
        val desc = sortElements(mixed, "v", descending = true)
        assertEquals(mixed.size, desc.size)

        assertEquals(1, PageState(10, 0, 0).pages)
        val layout = layoutPage(listOf(mapOf("v" to "1")), emptyList(), null, false, 0, null)
        assertTrue(layout.placed.isEmpty())
        assertFalse(layout.empty)
    }

    @Test
    fun deluxeMenusImporterFixesUpdateIntervalExpLevelsNamespacedKeysOptionalAndPathTraversal() {
        val tmp = Files.createTempDirectory("xm-dm-audit")
        try {
            tmp.resolve("secret.yml").writeText("menu_title: Secret\n")
            val gui = tmp.resolve("gui_menus").createDirectories()
            gui.resolve("shop.yml").writeText(
                """
                menu_title: '&aShop'
                size: 27
                update_interval: 0
                items:
                  sword:
                    material: diamond_sword
                    slot: 0
                    enchantments:
                      - 'minecraft:sharpness;5'
                    banner_meta:
                      - 'red;minecraft:stripe_top'
                    potion_effects:
                      - 'minecraft:speed;200;1'
                    view_requirement:
                      requirements:
                        lvl:
                          type: has exp
                          amount: 5
                          level: True
                        unknown_opt:
                          type: custom_unsupported
                          optional: true
                    left_click_commands:
                      - '[takeexp] 5L'
                      - '[giveexp] 2l'
                      - '[message] <delay=9999999999999999999999> hi'
                  bad_range:
                    material: stone
                    slots:
                      - '8-0'
                      - '0-9999999'
                """.trimIndent(),
            )
            tmp.resolve("config.yml").writeText(
                """
                gui_menus:
                  shop:
                    file: shop.yml
                  escape:
                    file: ../secret.yml
                """.trimIndent(),
            )

            val report = DeluxeMenusImporter(Registry.format).read(tmp)
            assertEquals(1, report.menus.size)
            assertTrue(report.failures.any { "escapes" in it }, "path traversal rejected: ${report.failures}")

            val imported = report.menus.single()
            assertNull(imported.menu.refresh, "update_interval: 0 must not become 0s (1-tick refresh)")
            val sword = imported.menu.items.getValue("sword")
            assertEquals(mapOf("sharpness" to 5), sword.enchants)
            assertEquals("stripe_top", sword.banner.single().pattern)
            assertEquals("speed", sword.potion.single().type)
            val checks = sword.view!!.require
            assertTrue(checks[0].condition is PlayerConditions.Level, "level: True should map to PlayerConditions.Level")
            assertTrue(checks[1].optional, "unsupported requirement must preserve optional: true")
            val actions = sword.click.left!!.actions
            assertEquals(Effects.Levels("5", take = true), actions[0])
            assertEquals(Effects.Levels("2", take = false), actions[1])
            assertEquals(Actions.Message("hi"), actions[2])

            assertEquals("hidden", ImportedMenu("...hidden", "config.yml", Menu("t"), emptyList()).fileName)
        } finally {
            tmp.toFile().deleteRecursively()
        }
    }

    @Test
    fun menuFormatPacksExternalsInContextWithSubstitutionsAndAddonActivatorGates() {
        val reg = TypeRegistry().also {
            Actions.register(it)
            Conditions.register(it)
            Catalogs.register(it)
        }
        val owner = Any()
        reg.addAction(owner, "demo:same", ActionType { settings ->
            val msg = settings.string("msg", "")
            Action { _ -> msg.length }
        })
        reg.addCondition(owner, "demo:cond", ConditionType { _ -> Condition { true } })
        reg.addActivator(owner, "demo:same", ActivatorType { _ -> ActivatorFilter { true } })

        val format = MenuFormat(reg.module, reg.externalNames, reg.activatorNames, reg.propertyNames)
        val decoded = format.decode(
            """
            ns = "demo"
            title = "Test"
            open-with = [{
              type = ${'$'}{ns}":same"
              args = "one"
              require {
                deny = { type = close }
              }
              custom-key = 123
            }]
            items.a {
              material = stone
              slot = 0
              click.any.actions = [{ type = ${'$'}{ns}":same", msg = "hello" }]
            }
            """.trimIndent(),
        )
        val act = decoded.openWith.single() as Activator.Addon
        assertEquals("demo:same", act.name)
        assertEquals(["one"], act.args, "single-element args shorthand normalized on addon activator")
        assertEquals([Actions.Close], act.require?.deny, "single-element require.deny normalized on addon activator")
        assertTrue("123" in act.values)
        assertNotNull(decoded.items.getValue("a").click.any?.actions?.single())

        // External condition used in an action list must be rejected by ConfigChecker.
        assertFailsWith<MenuFormatException> {
            format.decode("title = t\nitems.a { material = stone, slot = 0, click.any.actions = [{ type = \"demo:cond\" }] }")
        }
    }
}
