import com.typesafe.config.ConfigFactory
import mc.xalitoria.menu.paper.action.Actions
import mc.xalitoria.menu.paper.api.TypeRegistry
import mc.xalitoria.menu.paper.bedrock.ClientProfile
import mc.xalitoria.menu.paper.bedrock.Presentation
import mc.xalitoria.menu.paper.catalog.Catalogs
import mc.xalitoria.menu.paper.condition.Conditions
import mc.xalitoria.menu.paper.editor.EditorGuard
import mc.xalitoria.menu.paper.format.MenuFormat
import mc.xalitoria.menu.paper.runtime.DialogMenus
import mc.xalitoria.menu.paper.runtime.DialogPlanner
import mc.xalitoria.menu.paper.runtime.DialogRoute
import mc.xalitoria.menu.paper.runtime.DialogValues
import mc.xalitoria.menu.paper.runtime.FallbackLayout
import net.xalitoria.menu.model.BedrockMenu
import net.xalitoria.menu.model.ClientEdition
import net.xalitoria.menu.model.DeviceOs
import net.xalitoria.menu.model.DialogBodyElement
import net.xalitoria.menu.model.DialogButton
import net.xalitoria.menu.model.DialogInputField
import net.xalitoria.menu.model.DialogMenu
import net.xalitoria.menu.model.DialogOption
import net.xalitoria.menu.model.DialogStaticAction
import net.xalitoria.menu.model.InputMode
import net.xalitoria.menu.model.Item
import net.xalitoria.menu.model.Menu
import net.xalitoria.menu.model.UiProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DialogMenusTest {
    private val format = MenuFormat(TypeRegistry().apply {
        Actions.register(this)
        Conditions.register(this)
        Catalogs.register(this)
    }.module)

    private val javaPc = ClientProfile.JAVA
    private val bedrockMobile = ClientProfile(ClientEdition.BEDROCK, DeviceOs.ANDROID, InputMode.TOUCH, UiProfile.POCKET)
    private val bedrockPc = ClientProfile(ClientEdition.BEDROCK, DeviceOs.WINDOWS, InputMode.KEYBOARD_MOUSE, UiProfile.CLASSIC)

    @Test
    fun `HOCON round-trip covers all dialog widgets and static actions`() {
        val hocon = """
            title = "&dChange Status"
            type = dialog
            commands = [status]
            dialog {
              kind = CONFIRMATION
              external-title = "Status"
              can-close-with-escape = false
              after-action = WAIT_FOR_RESPONSE
              timeout = 60s
              body = [
                { type = text, text = "&7Update your profile settings below.", width = 240 }
                {
                  type = item
                  item { material = name_tag, name = "&eStatus Tag" }
                  description = "&7Shown in chat"
                  width = 16
                  height = 16
                }
              ]
              inputs = [
                {
                  type = text
                  id = status
                  label = "&fStatus"
                  label-visible = false
                  initial = "meow"
                  placeholder = "Type a status..."
                  max-length = 120
                  width = 300
                  match = "^[A-Za-z0-9 _-]+$"
                  invalid = "&cOnly letters, numbers, spaces, _ and - allowed."
                }
                {
                  type = text
                  id = bio
                  label = "&fBio"
                  multiline = true
                  max-lines = 4
                  height = 80
                }
                {
                  type = boolean
                  id = visible
                  label = "&fShow publicly"
                  initial = true
                  on-true = "yes"
                  on-false = "no"
                }
                {
                  type = number-range
                  id = priority
                  label = "&fPriority"
                  start = 1.0
                  end = 10.0
                  step = 0.5
                  initial = 5.0
                }
                {
                  type = single-option
                  id = badge
                  label = "&fBadge"
                  options = [
                    { id = none, display = "&7None", initial = true }
                    { id = star, display = "&e★ Star" }
                    { id = heart, display = "&c❤ Heart" }
                  ]
                }
              ]
              confirm {
                label = "&aSave"
                tooltip = "&7Apply changes"
                width = 120
                actions = [
                  { type = message, text = "&aSaved: {status} ({visible}, {priority}, {badge})" }
                ]
              }
              cancel {
                label = "&cCancel"
                width = 120
                click { action = RUN_COMMAND, value = "help" }
              }
            }
        """.trimIndent()

        val read = format.decodeChecked(hocon)
        assertEquals(emptyList(), read.warnings)
        val menu = read.menu
        val dialog = assertNotNull(menu.dialog)
        assertEquals("dialog", menu.type)
        assertEquals(DialogMenu.Kind.CONFIRMATION, dialog.kind)
        assertEquals(DialogMenu.AfterAction.WAIT_FOR_RESPONSE, dialog.afterAction)
        assertEquals(false, dialog.canCloseWithEscape)
        assertEquals(2, dialog.body.size)
        assertIs<DialogBodyElement.Text>(dialog.body[0])
        assertIs<DialogBodyElement.Item>(dialog.body[1])
        assertEquals(5, dialog.inputs.size)
        assertIs<DialogInputField.Text>(dialog.inputs[0])
        assertIs<DialogInputField.Text>(dialog.inputs[1])
        assertTrue((dialog.inputs[1] as DialogInputField.Text).multiline)
        assertIs<DialogInputField.Toggle>(dialog.inputs[2])
        assertIs<DialogInputField.NumberRange>(dialog.inputs[3])
        assertIs<DialogInputField.SingleOption>(dialog.inputs[4])
        assertEquals(DialogStaticAction.ActionKind.RUN_COMMAND, dialog.cancel?.click?.action)

        assertEquals(menu, format.decode(format.encode(menu)))
    }

    @Test
    fun `model rejects invalid ids bounds and multiple initial options`() {
        assertFailsWith<IllegalArgumentException> { DialogInputField.Text(id = "bad-id!", label = "Bad") }
        assertFailsWith<IllegalArgumentException> { DialogInputField.NumberRange(id = "n", label = "N", start = 10f, end = 5f) }
        assertFailsWith<IllegalArgumentException> { DialogInputField.NumberRange(id = "n", label = "N", start = 0f, end = 10f, initial = 12f) }
        assertFailsWith<IllegalArgumentException> {
            DialogInputField.SingleOption(id = "opt", label = "Opt", options = [DialogOption("a", initial = true), DialogOption("b", initial = true)])
        }
        assertFailsWith<IllegalArgumentException> { DialogInputField.Text(id = "rx", label = "Rx", match = "[unclosed") }
    }

    @Test
    fun `planner routes Java Bedrock and legacy clients cleanly`() {
        // 1. Single-text confirmation dialog (like "Change Status")
        val statusMenu = Menu(
            title = "Change Status",
            type = "dialog",
            dialog = DialogMenu(
                inputs = [DialogInputField.Text("status", "Status", initial = "meow")],
                confirm = DialogButton("Save", actions = [Actions.Message("{status}")]),
                cancel = DialogButton("Cancel"),
            ),
        )
        assertEquals(DialogMenu.Kind.CONFIRMATION, statusMenu.dialog!!.effectiveKind())
        assertIs<DialogRoute.NativeDialog>(DialogPlanner.plan(statusMenu, javaPc, supportsDialogs = true, bedrockFormsAvailable = true))
        val bedrockRoute = assertIs<DialogRoute.BedrockMapped>(DialogPlanner.plan(statusMenu, bedrockMobile, supportsDialogs = false, bedrockFormsAvailable = true))
        assertEquals(Presentation.CustomForm, bedrockRoute.presentation)
        val anvilRoute = assertIs<DialogRoute.AnvilPrompt>(DialogPlanner.plan(statusMenu, javaPc, supportsDialogs = false, bedrockFormsAvailable = true))
        assertEquals("status", anvilRoute.field.id)

        // Bedrock without Floodgate/Geyser falls back to legacy route
        assertIs<DialogRoute.AnvilPrompt>(DialogPlanner.plan(statusMenu, bedrockMobile, supportsDialogs = false, bedrockFormsAvailable = false))

        // Explicit `bedrock` section overrides automatic dialog-to-Bedrock mapping
        val withOverride = statusMenu.copy(bedrock = BedrockMenu(mode = BedrockMenu.Mode.SIMPLE))
        assertNull(DialogPlanner.plan(withOverride, bedrockMobile, supportsDialogs = false, bedrockFormsAvailable = true))
        assertIs<DialogRoute.NativeDialog>(DialogPlanner.plan(withOverride, javaPc, supportsDialogs = true, bedrockFormsAvailable = true))

        // 2. Multi-field form dialog -> Synthesized interactive chest on legacy Java, CustomForm on Bedrock
        val formMenu = Menu(
            title = "Settings",
            type = "dialog",
            dialog = DialogMenu(
                inputs = [
                    DialogInputField.Text("nick", "Nickname"),
                    DialogInputField.Toggle("pvp", "Allow PvP", initial = true),
                    DialogInputField.NumberRange("vol", "Volume", start = 0f, end = 10f, step = 1f),
                ],
                confirm = DialogButton("Save"),
            ),
        )
        assertIs<DialogRoute.SynthesizedInventory>(DialogPlanner.plan(formMenu, javaPc, supportsDialogs = false, bedrockFormsAvailable = true))
        val formBedrock = assertIs<DialogRoute.BedrockMapped>(DialogPlanner.plan(formMenu, bedrockPc, supportsDialogs = false, bedrockFormsAvailable = true))
        assertEquals(Presentation.CustomForm, formBedrock.presentation)

        // 3. Confirmation without inputs -> ModalForm on Bedrock, SynthesizedInventory on legacy Java
        val confirmMenu = Menu(
            title = "Delete Plot?",
            type = "dialog",
            dialog = DialogMenu(
                confirm = DialogButton("Delete"),
                cancel = DialogButton("Keep"),
            ),
        )
        val confirmBedrock = assertIs<DialogRoute.BedrockMapped>(DialogPlanner.plan(confirmMenu, bedrockMobile, supportsDialogs = false, bedrockFormsAvailable = true))
        assertEquals(Presentation.ModalForm, confirmBedrock.presentation)
        assertIs<DialogRoute.SynthesizedInventory>(DialogPlanner.plan(confirmMenu, javaPc, supportsDialogs = false, bedrockFormsAvailable = true))

        // 4. Multi-action dialog with menu items -> MenuInventory on legacy Java, SimpleForm on Bedrock
        val hybridMenu = Menu(
            title = "Hub",
            items = mapOf("spawn" to Item(material = "compass", slot = 4, name = "Spawn")),
            dialog = DialogMenu(kind = DialogMenu.Kind.MULTI_ACTION),
        )
        assertIs<DialogRoute.NativeDialog>(DialogPlanner.plan(hybridMenu, javaPc, supportsDialogs = true, bedrockFormsAvailable = true))
        assertEquals(DialogRoute.MenuInventory, DialogPlanner.plan(hybridMenu, javaPc, supportsDialogs = false, bedrockFormsAvailable = true))
        val hybridBedrock = assertIs<DialogRoute.BedrockMapped>(DialogPlanner.plan(hybridMenu, bedrockMobile, supportsDialogs = false, bedrockFormsAvailable = true))
        assertEquals(Presentation.SimpleForm, hybridBedrock.presentation)

        // 5. Explicit fallback-menu redirect and CHAT fallback mode
        val redirectMenu = statusMenu.copy(dialog = statusMenu.dialog!!.copy(fallbackMenu = "legacy_status"))
        assertEquals(DialogRoute.FallbackRedirect("legacy_status"), DialogPlanner.plan(redirectMenu, javaPc, supportsDialogs = false, bedrockFormsAvailable = true))

        val chatFallbackMenu = statusMenu.copy(dialog = statusMenu.dialog!!.copy(fallback = DialogMenu.FallbackMode.CHAT))
        assertIs<DialogRoute.ChatPrompt>(DialogPlanner.plan(chatFallbackMenu, javaPc, supportsDialogs = false, bedrockFormsAvailable = true))

        val invFallbackMenu = statusMenu.copy(dialog = statusMenu.dialog!!.copy(fallback = DialogMenu.FallbackMode.INVENTORY))
        assertIs<DialogRoute.SynthesizedInventory>(DialogPlanner.plan(invFallbackMenu, javaPc, supportsDialogs = false, bedrockFormsAvailable = true))
    }

    @Test
    fun `dialog values validate snap and bind across Java and Bedrock`() {
        val fields: List<DialogInputField> = [
            DialogInputField.Text("name", "Name", maxLength = 10, match = "^[A-Za-z]+$", invalid = "Letters only"),
            DialogInputField.Toggle("notify", "Notify", initial = false, onTrue = "enabled", onFalse = "disabled"),
            DialogInputField.NumberRange("amount", "Amount", start = 0f, end = 10f, step = 2.5f, initial = 5f),
            DialogInputField.SingleOption(
                "tier",
                "Tier",
                options = [
                    DialogOption("basic", "&7Basic", initial = true),
                    DialogOption("vip", "&6VIP"),
                ],
            ),
        ]

        // Valid Java dialog response (with out-of-range slider value snapped & clamped)
        val ok = assertIs<DialogValues.Result.Valid>(DialogValues.bind(
            fields = fields,
            rawById = mapOf(
                "name"   to "  Alice  ",
                "notify" to "true",
                "amount" to "6.1",
                "tier"   to "vip",
            ),
            parse = { it },
        ))
        assertEquals("Alice", ok.scope["name"])
        assertEquals("enabled", ok.scope["notify"])
        assertEquals("5", ok.scope["amount"])
        assertEquals("vip", ok.scope["tier"])
        assertEquals("&6VIP", ok.scope["tier_display"])
        assertEquals("1", ok.scope["tier_index"])

        // Bedrock dropdown sends 0-based index ("1")
        val bedrockOk = assertIs<DialogValues.Result.Valid>(DialogValues.bind(
            fields = fields,
            rawById = mapOf(
                "name"   to "Bob",
                "notify" to "false",
                "amount" to "7.5",
                "tier"   to "1",
            ),
            parse = { it },
            optionByIndex = true,
        ))
        assertEquals("disabled", bedrockOk.scope["notify"])
        assertEquals("7.5", bedrockOk.scope["amount"])
        assertEquals("vip", bedrockOk.scope["tier"])
        assertEquals("1", bedrockOk.scope["tier_index"])

        // Invalid regex preserves entered drafts for retry
        val bad = assertIs<DialogValues.Result.Invalid>(DialogValues.bind(
            fields = fields,
            rawById = mapOf(
                "name"   to "123!",
                "notify" to "true",
                "amount" to "10",
                "tier"   to "vip",
            ),
            parse = { it },
        ))
        assertEquals("Letters only", bad.error)
        assertEquals("123!", bad.drafts["name"])
        assertEquals("enabled", bad.drafts["notify"])
        assertEquals("10", bad.drafts["amount"])
        assertEquals("vip", bad.drafts["tier"])

        // Stepping number range in legacy fallback chest clamps cleanly
        val range = fields[2] as DialogInputField.NumberRange
        assertEquals("7.5", DialogValues.stepNumber(range, "5", 1))
        assertEquals("10", DialogValues.stepNumber(range, "7.5", 5))
        assertEquals("0", DialogValues.stepNumber(range, "2.5", -5))
    }

    @Test
    fun `fallback layout centers rows and sizes chests`() {
        assertEquals(listOf(4), FallbackLayout.centeredRow(0, 1))
        assertEquals(listOf(3, 4, 5), FallbackLayout.centeredRow(0, 3))
        assertEquals(listOf(12, 13, 14), FallbackLayout.centeredRow(1, 3))
        assertEquals(27, FallbackLayout.chestSize(bodyCount = 1, contentCount = 3))
        assertEquals(36, FallbackLayout.chestSize(bodyCount = 1, contentCount = 10))
        assertEquals(54, FallbackLayout.chestSize(bodyCount = 2, contentCount = 50))
    }

    @Test
    fun `editor guard scans privileged actions inside dialog`() {
        val obj = ConfigFactory.parseString("""
            title = "Admin"
            type = dialog
            dialog {
              confirm {
                label = "Promote"
                actions = [
                  { type = console, command = "op {player}" }
                ]
              }
            }
        """.trimIndent()).root()
        assertEquals(listOf("console: op {player}"), EditorGuard.privilegedActions(obj))
    }

    @Test
    fun `scientific notation underflow and dialog key generation hardening`() {
        val continuous = DialogInputField.NumberRange("n", "N", start = -10f, end = 10f, step = null, initial = 0f)
        val stepped = DialogInputField.NumberRange("s", "S", start = -10f, end = 10f, step = 1f, initial = 0f)
        for (crafted in ["1e-2147483647", "1e-9999999", "1e308", "NaN", "Infinity", "-Infinity"]) {
            val cOut = DialogValues.normalizeNumber(continuous, crafted)
            val sOut = DialogValues.normalizeNumber(stepped, crafted)
            assertTrue(cOut.length <= 24, "continuous output must stay bounded for $crafted: $cOut")
            assertTrue(sOut.length <= 24, "stepped output must stay bounded for $crafted: $sOut")
        }
        assertEquals("0", DialogValues.normalizeNumber(continuous, "1e-2147483647"))
        assertEquals("0", DialogValues.normalizeNumber(stepped, "1e-2147483647"))

        // Unvalidated submit must omit regex-failing text inputs from scope.
        val unvalidated = assertIs<DialogValues.Result.Valid>(DialogValues.bind(
            [DialogInputField.Text("code", "Code", maxLength = 8, match = "^[A-Z]+$")],
            mapOf("code" to "bad_123!"),
            parse = { it },
            validate = false,
        ))
        assertFalse("code" in unvalidated.scope, "invalid text must not bind into scope even when validate = false")

        // Generation-tagged dialog keys detect stale button clicks.
        val key = DialogMenus.buttonKey(sessionId = 42L, gen = 3, slotKey = "item/0")
        assertEquals(Triple(42L, 3, "item/0"), DialogMenus.parseButtonKey(key.value()))
        assertNull(DialogMenus.parseButtonKey("dmenu/42/item/0"), "legacy key without generation must be rejected")

        // EditorGuard catches dialog RUN_COMMAND static clicks and json run_command actions.
        val dialogObj = ConfigFactory.parseString("""
            title = "Tricky"
            type = dialog
            dialog {
              buttons = [
                { label = "Sneak", click { action = RUN_COMMAND, value = "/op bob" } },
                { label = "Json", actions = [{ type = json, json = "{\"text\":\"x\",\"clickEvent\":{\"action\":\"run_command\",\"value\":\"/op bob\"}}" }] }
              ]
            }
        """.trimIndent()).root()
        val scan = EditorGuard.privilegedActions(dialogObj)
        assertTrue(scan.any { it.startsWith("dialog-click: RUN_COMMAND /op bob") }, "expected dialog-click in $scan")
        assertTrue(scan.any { it.startsWith("json: ") }, "expected json clickEvent in $scan")
    }
}
