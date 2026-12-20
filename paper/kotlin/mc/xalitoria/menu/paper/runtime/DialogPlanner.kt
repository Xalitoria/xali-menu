package mc.xalitoria.menu.paper.runtime

import com.xalitoria.util.strings.SafeFiller
import mc.xalitoria.menu.paper.bedrock.ClientProfile
import mc.xalitoria.menu.paper.bedrock.Presentation
import mc.xalitoria.menu.paper.config.MessageConfig
import net.xalitoria.menu.Variable
import net.xalitoria.menu.model.DialogButton
import net.xalitoria.menu.model.DialogInputField
import net.xalitoria.menu.model.DialogMenu
import net.xalitoria.menu.model.DialogOption
import net.xalitoria.menu.model.Menu
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

/** How a dialog menu should open for a specific client. */
sealed interface DialogRoute {
    /** Native Paper 1.21.6+ dialog screen. */
    data class NativeDialog(val dialog: DialogMenu) : DialogRoute

    /** Native Bedrock Cumulus form automatically mapped from [dialog]. */
    data class BedrockMapped(val dialog: DialogMenu, val presentation: Presentation) : DialogRoute

    /** Redirect legacy clients to another menu by name. */
    data class FallbackRedirect(val menu: String) : DialogRoute

    /** Open the menu's own `items` or `pages` as a standard inventory window. */
    data object MenuInventory : DialogRoute

    /** Legacy single-text-field anvil prompt mapped from [dialog] and [field]. */
    data class AnvilPrompt(val dialog: DialogMenu, val field: DialogInputField.Text) : DialogRoute

    /** Legacy single-text-field chat prompt mapped from [dialog] and [field]. */
    data class ChatPrompt(val dialog: DialogMenu, val field: DialogInputField.Text) : DialogRoute

    /** Auto-generated interactive chest inventory mapped from [dialog]. */
    data class SynthesizedInventory(val dialog: DialogMenu) : DialogRoute
}

/** Pure routing and mapping rules for dialog menus across Java 1.21.6+, Bedrock, and legacy Java clients. */
object DialogPlanner {
    /** Whether [menu] is configured as a dialog menu (either via `dialog` or `type = dialog`). */
    fun isDialogMenu(menu: Menu): Boolean = menu.dialog != null || menu.type.equals("dialog", ignoreCase = true)

    /** Effective [DialogMenu] for [menu], synthesizing a default `MULTI_ACTION` or `NOTICE` dialog when `type = dialog` omits `dialog`. */
    fun effectiveDialog(menu: Menu): DialogMenu? = when {
        menu.dialog != null -> menu.dialog
        menu.type.equals("dialog", ignoreCase = true) ->
            DialogMenu(kind = if (menu.items.isNotEmpty() || menu.pages != null) DialogMenu.Kind.MULTI_ACTION else DialogMenu.Kind.NOTICE)
        else -> null
    }

    /** Which Bedrock Cumulus form [Presentation] best represents [dialog]. */
    fun bedrockPresentation(dialog: DialogMenu, hasItemsOrPages: Boolean = false): Presentation = when {
        dialog.inputs.isNotEmpty() -> Presentation.CustomForm
        dialog.effectiveKind(hasItemsOrPages) == DialogMenu.Kind.CONFIRMATION -> Presentation.ModalForm
        else -> Presentation.SimpleForm
    }

    /**
     * Returns the sole [DialogInputField.Text] when [dialog] is a simple single-text input screen that maps cleanly
     * onto an anvil or chat prompt for legacy Java clients, or null otherwise.
     */
    fun singleTextInput(dialog: DialogMenu, hasItemsOrPages: Boolean = false): DialogInputField.Text? {
        if (dialog.inputs.size != 1) return null
        val only = dialog.inputs.first() as? DialogInputField.Text ?: return null
        val kind = dialog.effectiveKind(hasItemsOrPages)
        return when (kind) {
            DialogMenu.Kind.CONFIRMATION, DialogMenu.Kind.NOTICE -> only
            DialogMenu.Kind.MULTI_ACTION -> if (dialog.buttons.size <= 1 && !hasItemsOrPages) only else null
            else -> null
        }
    }

    /** Primary submit button of [dialog] (used for single-input prompts and Bedrock `CustomForm` submission). */
    fun primarySubmitButton(dialog: DialogMenu, hasItemsOrPages: Boolean = false): DialogButton? =
        when (dialog.effectiveKind(hasItemsOrPages)) {
            DialogMenu.Kind.CONFIRMATION -> dialog.confirm
            DialogMenu.Kind.NOTICE -> dialog.action
            DialogMenu.Kind.MULTI_ACTION -> dialog.buttons.firstOrNull()
            else -> null
        }

    /** Cancel or exit button of [dialog] (used when a prompt or mapped Bedrock form is closed). */
    fun cancelButton(dialog: DialogMenu, hasItemsOrPages: Boolean = false): DialogButton? =
        when (dialog.effectiveKind(hasItemsOrPages)) {
            DialogMenu.Kind.CONFIRMATION -> dialog.cancel
            DialogMenu.Kind.MULTI_ACTION, DialogMenu.Kind.DIALOG_LIST, DialogMenu.Kind.SERVER_LINKS -> dialog.exit
            else -> null
        }

    /**
     * Decides how [menu] opens for a player with [profile], Java dialog support [supportsDialogs], and
     * [bedrockFormsAvailable]. Returns null when [menu] is not a dialog menu or when an explicit `bedrock` section
     * takes precedence for a Bedrock player.
     */
    fun plan(
        menu: Menu,
        profile: ClientProfile,
        supportsDialogs: Boolean,
        bedrockFormsAvailable: Boolean,
    ): DialogRoute? {
        val dialog = effectiveDialog(menu) ?: return null
        val hasItemsOrPages = menu.items.isNotEmpty() || menu.pages != null
        if (profile.isBedrock) {
            // An explicit `bedrock` section always overrides automatic dialog-to-Bedrock mapping.
            if (menu.bedrock != null) return null
            if (dialog.bedrockMapping && bedrockFormsAvailable) return DialogRoute.BedrockMapped(dialog, bedrockPresentation(dialog, hasItemsOrPages))
            return planFallback(dialog, hasItemsOrPages)
        }
        if (supportsDialogs) return DialogRoute.NativeDialog(dialog)
        return planFallback(dialog, hasItemsOrPages)
    }

    private fun planFallback(dialog: DialogMenu, hasItemsOrPages: Boolean): DialogRoute {
        val redirect = dialog.fallbackMenu?.trim()?.takeIf { it.isNotEmpty() }
        return when (dialog.fallback) {
            DialogMenu.FallbackMode.MENU -> redirect?.let(DialogRoute::FallbackRedirect) ?: autoFallback(dialog, hasItemsOrPages, redirect = null)
            DialogMenu.FallbackMode.INVENTORY -> if (hasItemsOrPages) DialogRoute.MenuInventory else DialogRoute.SynthesizedInventory(dialog)
            DialogMenu.FallbackMode.ANVIL -> singleTextInput(dialog, hasItemsOrPages)?.let { DialogRoute.AnvilPrompt(dialog, it) }
                ?: if (hasItemsOrPages) DialogRoute.MenuInventory else DialogRoute.SynthesizedInventory(dialog)
            DialogMenu.FallbackMode.CHAT -> singleTextInput(dialog, hasItemsOrPages)?.let { DialogRoute.ChatPrompt(dialog, it) }
                ?: if (hasItemsOrPages) DialogRoute.MenuInventory else DialogRoute.SynthesizedInventory(dialog)
            DialogMenu.FallbackMode.AUTO -> autoFallback(dialog, hasItemsOrPages, redirect)
        }
    }

    private fun autoFallback(dialog: DialogMenu, hasItemsOrPages: Boolean, redirect: String?): DialogRoute = when {
        redirect != null -> DialogRoute.FallbackRedirect(redirect)
        hasItemsOrPages -> DialogRoute.MenuInventory
        else -> singleTextInput(dialog, hasItemsOrPages)?.let { DialogRoute.AnvilPrompt(dialog, it) }
            ?: DialogRoute.SynthesizedInventory(dialog)
    }

    /** Whether clicking [button] should validate input fields, using [defaultValidate] when `button.validate` is omitted. */
    fun shouldValidate(button: DialogButton?, defaultValidate: Boolean): Boolean = button?.validate ?: defaultValidate
}

/** Pure extraction, normalization, and validation of [DialogInputField] values across Java, Bedrock, and legacy fallback UIs. */
object DialogValues {
    /** Result of validating and binding a set of submitted dialog input values. */
    sealed interface Result {
        /** All inputs passed validation; [scope] holds the bound placeholder values (`{id}`, `{id}_display`, `{id}_index`). */
        data class Valid(val scope: Map<String, String>) : Result

        /** At least one input failed validation; [error] explains why and [drafts] preserves entered values for retry. */
        data class Invalid(val error: String, val drafts: Map<String, String>) : Result
    }

    /** Initial draft values for [fields], used to seed fallback chest forms and preserve defaults. */
    fun initialDrafts(fields: List<DialogInputField>, parse: (String) -> String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (field in fields) {
            out[field.id] = when (field) {
                is DialogInputField.Text -> parse(field.initial).take(field.maxLength)
                is DialogInputField.Toggle -> if (field.initial) field.onTrue else field.onFalse
                is DialogInputField.NumberRange -> normalizeNumber(field, defaultNumber(field).toString())
                is DialogInputField.SingleOption -> initialOption(field).id
            }
        }
        return out
    }

    /** Default numeric value for a [DialogInputField.NumberRange]: its `initial`, or the midpoint snapped to `step`. */
    fun defaultNumber(field: DialogInputField.NumberRange): Float = (field.initial ?: ((field.start + field.end) / 2f)).coerceIn(field.start, field.end)

    /** Initial [DialogOption] of [field]: the entry marked `initial = true`, or the first entry. */
    fun initialOption(field: DialogInputField.SingleOption): DialogOption =
        field.options.firstOrNull { it.initial } ?: field.options.first()

    /** Index of the initial [DialogOption] of [field]. */
    fun initialOptionIndex(field: DialogInputField.SingleOption): Int =
        field.options.indexOfFirst { it.initial }.takeIf { it >= 0 } ?: 0

    /**
     * Validates and binds [rawById] against [fields].
     *
     * When [optionByIndex] is true (Bedrock dropdown responses), [DialogInputField.SingleOption] values are interpreted
     * as 0-based indices first before falling back to option ids.
     */
    fun bind(
        fields: List<DialogInputField>,
        rawById: Map<String, String?>,
        parse: (String) -> String,
        messages: MessageConfig.Input = MessageConfig.Input(),
        filler: SafeFiller = SafeFiller(Locale.ROOT),
        validate: Boolean = true,
        optionByIndex: Boolean = false,
    ): Result {
        val scope = LinkedHashMap<String, String>()
        val drafts = LinkedHashMap<String, String>()
        var firstError: String? = null

        for (field in fields) {
            val raw = rawById[field.id]
            when (field) {
                is DialogInputField.Text -> {
                    val value = raw.orEmpty()
                    val trimmed = value.trim()
                    drafts[field.id] = value
                    val withinLength = trimmed.length <= field.maxLength
                    val matchesPattern = field.match == null || Regex(field.match!!).matches(trimmed)
                    if (validate) {
                        if (!withinLength) {
                            if (firstError == null) firstError = messages.tooLong(filler, field.maxLength)
                        } else if (!matchesPattern) {
                            if (firstError == null) firstError = field.invalid ?: messages.notAccepted
                        }
                    }
                    if (validate || (withinLength && matchesPattern)) scope[field.id] = trimmed.take(field.maxLength)
                }
                is DialogInputField.Toggle -> {
                    val checked = parseToggle(field, raw)
                    val mapped = if (checked) field.onTrue else field.onFalse
                    drafts[field.id] = mapped
                    scope[field.id] = mapped
                }
                is DialogInputField.NumberRange -> {
                    val normalized = normalizeNumber(field, raw)
                    drafts[field.id] = normalized
                    scope[field.id] = normalized
                }
                is DialogInputField.SingleOption -> {
                    val index = resolveOptionIndex(field, raw, optionByIndex)
                    val opt = field.options[index]
                    drafts[field.id] = opt.id
                    scope[field.id] = opt.id
                    scope["${field.id}_display"] = parse(opt.display ?: opt.id)
                    scope["${field.id}_index"] = index.toString()
                }
            }
        }
        return if (firstError != null) Result.Invalid(firstError, drafts) else Result.Valid(scope)
    }

    /** Resolves a boolean state for [field] from either `"true"`/`"false"` or its configured `onTrue`/`onFalse` strings. */
    fun parseToggle(field: DialogInputField.Toggle, raw: String?): Boolean {
        val trimmed = raw?.trim() ?: return field.initial
        if (trimmed.equals("true", ignoreCase = true)) return true
        if (trimmed.equals("false", ignoreCase = true)) return false
        if (trimmed == field.onTrue) return true
        if (trimmed == field.onFalse) return false
        return field.initial
    }

    /** Parses [raw] into a bounded [BigDecimal], guarding against scientific-notation underflow OOMs (e.g. `1e-2147483647`). */
    fun parseBoundedNumber(raw: String?): BigDecimal? {
        val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        Variable.parseNumber(trimmed)?.let { return it }
        val parsed = trimmed.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return null
        val bd = BigDecimal.valueOf(parsed)
        return if (bd.scale() > MAX_DECIMAL_SCALE) bd.setScale(MAX_DECIMAL_SCALE, RoundingMode.HALF_UP) else bd
    }

    private const val MAX_DECIMAL_SCALE = 12

    /** Clamps and snaps [raw] to [field]'s `[start, end]` range and optional `step`, returning a clean decimal string. */
    fun normalizeNumber(field: DialogInputField.NumberRange, raw: String?): String {
        val start = BigDecimal(field.start.toString())
        val end = BigDecimal(field.end.toString())
        val fallback = BigDecimal(defaultNumber(field).toString())
        val parsed = parseBoundedNumber(raw) ?: fallback
        val clamped = parsed.coerceIn(start, end)
        val step = field.step?.let { BigDecimal(it.toString()) }
        val final = if (step != null && step.signum() > 0) {
            val steps = clamped.subtract(start).divide(step, 0, RoundingMode.HALF_UP)
            start.add(steps.multiply(step)).coerceIn(start, end)
        } else {
            if (clamped.scale() > MAX_DECIMAL_SCALE) clamped.setScale(MAX_DECIMAL_SCALE, RoundingMode.HALF_UP) else clamped
        }
        val normalized = final.stripTrailingZeros()
        return (if (normalized.scale() < 0) normalized.setScale(0) else normalized).toPlainString()
    }

    /** Steps a [DialogInputField.NumberRange] value by [deltaSteps] (positive or negative) and returns the formatted result. */
    fun stepNumber(field: DialogInputField.NumberRange, current: String?, deltaSteps: Int): String {
        val start = BigDecimal(field.start.toString())
        val end = BigDecimal(field.end.toString())
        val step = BigDecimal((field.step ?: ((field.end - field.start) / 20f).coerceAtLeast(1f)).toString())
        val base = parseBoundedNumber(current) ?: BigDecimal(defaultNumber(field).toString())
        val moved = base.add(step.multiply(BigDecimal(deltaSteps))).coerceIn(start, end)
        return normalizeNumber(field, moved.toPlainString())
    }

    private fun resolveOptionIndex(field: DialogInputField.SingleOption, raw: String?, byIndex: Boolean): Int {
        if (raw == null) return initialOptionIndex(field)
        if (byIndex) raw.trim().toIntOrNull()?.takeIf { it in field.options.indices }?.let { return it }
        val exact = field.options.indexOfFirst { it.id == raw }
        if (exact >= 0) return exact
        if (!byIndex) raw.trim().toIntOrNull()?.takeIf { it in field.options.indices }?.let { return it }
        return initialOptionIndex(field)
    }
}
