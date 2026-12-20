package net.xalitoria.menu.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import net.xalitoria.menu.Action
import kotlin.time.Duration

/**
 * Native Java 1.21.6+ dialog screen for a menu, with automatic Bedrock Cumulus form and legacy Java fallback mappings.
 *
 * A menu with [dialog] opens as a Paper dialog on Java 1.21.6+ clients, automatically converts to a matching Bedrock
 * form (`CustomForm`, `ModalForm` or `SimpleForm`) when `bedrock` is absent and [bedrockMapping] is enabled, and falls
 * back to [fallbackMenu], the menu's own `items`, an anvil/chat prompt, or an auto-generated chest menu on older Java
 * clients.
 */
@Serializable
data class DialogMenu(
    /**
     * Layout kind of the dialog. `AUTO` picks `CONFIRMATION` when [confirm], [cancel] or [inputs] are set,
     * `DIALOG_LIST` when [dialogs] are set, `MULTI_ACTION` when [buttons] are set (or the menu has items or pages),
     * or `NOTICE` otherwise.
     */
    val kind: Kind = Kind.AUTO,
    /** Title shown at the top of the dialog. Falls back to the menu's `title` when absent. */
    val title: String? = null,
    /** Short title shown on parent buttons when this dialog is listed in a `DIALOG_LIST` dialog. */
    val externalTitle: String? = null,
    /** Whether pressing Escape closes the dialog. Setting this to false requires clicking a button. */
    val canCloseWithEscape: Boolean = true,
    /** Whether the dialog pauses singleplayer worlds. Has no effect on multiplayer servers. */
    val pause: Boolean = false,
    /** What the client does immediately after a button click: `CLOSE`, `NONE` (stay open), or `WAIT_FOR_RESPONSE`. */
    val afterAction: AfterAction = AfterAction.CLOSE,
    /** Static paragraphs and item previews shown above inputs and buttons. */
    val body: List<DialogBodyElement> = [],
    /** Interactive input controls whose submitted values are bound to `{id}` in button actions. */
    val inputs: List<DialogInputField> = [],
    /** Single footer button of a `NOTICE` dialog. Defaults to a plain Done button when absent. */
    val action: DialogButton? = null,
    /** Primary (yes or save) footer button of a `CONFIRMATION` dialog. */
    val confirm: DialogButton? = null,
    /** Secondary (no or cancel) footer button of a `CONFIRMATION` dialog. */
    val cancel: DialogButton? = null,
    /**
     * Clickable buttons of a `MULTI_ACTION` dialog, arranged in [columns]. When empty on `MULTI_ACTION`, visible menu
     * items and paged elements are converted into buttons automatically.
     */
    val buttons: List<DialogButton> = [],
    /** Child menu ids listed as buttons in a `DIALOG_LIST` dialog. */
    val dialogs: List<String> = [],
    /** Optional footer exit button for `MULTI_ACTION`, `DIALOG_LIST` and `SERVER_LINKS` dialogs. */
    val exit: DialogButton? = null,
    /** Number of button columns in `MULTI_ACTION`, `DIALOG_LIST` and `SERVER_LINKS` dialogs. */
    @Within(min = 1, max = 8, strict = true)
    val columns: Int = 2,
    /** Default button width in pixels for `DIALOG_LIST` and `SERVER_LINKS` dialogs. */
    @Within(min = 1, max = 1024, strict = true)
    val buttonWidth: Int = 150,
    /** Optional timeout after which an unanswered dialog session is cleared. */
    @Serializable(with = DurationAsString::class)
    val timeout: Duration? = null,
    /** How legacy Java clients (older than 1.21.6) open this menu: `AUTO`, `INVENTORY`, `ANVIL`, `CHAT` or `MENU`. */
    val fallback: FallbackMode = FallbackMode.AUTO,
    /** Menu id to open for legacy Java clients when [fallback] is `MENU` (or `AUTO` with this set). */
    val fallbackMenu: String? = null,
    /** Whether Bedrock clients automatically receive a native Cumulus form mapped from this dialog when `bedrock` is absent. */
    val bedrockMapping: Boolean = true,
    /** Skip decorative items without click actions when auto-converting menu items into `MULTI_ACTION` dialog buttons. */
    val skipFillers: Boolean = true,
    /** Label for the previous-page button on an auto-converted paged `MULTI_ACTION` dialog. */
    val prevButton: String = "&e« Previous ({page_prev}/{pages})",
    /** Label for the next-page button on an auto-converted paged `MULTI_ACTION` dialog. */
    val nextButton: String = "&eNext ({page_next}/{pages}) »",
) {
    /** Native Paper dialog layout type. */
    enum class Kind { AUTO, NOTICE, CONFIRMATION, MULTI_ACTION, DIALOG_LIST, SERVER_LINKS }

    /** Client behavior immediately after clicking a dialog button. */
    enum class AfterAction { CLOSE, NONE, WAIT_FOR_RESPONSE }

    /** How legacy Java clients without dialog support (< 1.21.6) open a dialog menu. */
    enum class FallbackMode { AUTO, INVENTORY, ANVIL, CHAT, MENU }

    init {
        require(columns in 1..8) { "dialog columns must be between 1 and 8" }
        require(buttonWidth in 1..1024) { "dialog button-width must be between 1 and 1024" }
        require(timeout == null || timeout.isPositive()) { "dialog timeout must be positive" }
    }

    /** Resolves `AUTO` to the concrete [Kind] used for rendering and fallback planning. */
    fun effectiveKind(hasItemsOrPages: Boolean = false): Kind = when (kind) {
        Kind.AUTO -> when {
            confirm != null || cancel != null -> Kind.CONFIRMATION
            dialogs.isNotEmpty() -> Kind.DIALOG_LIST
            buttons.isNotEmpty() -> Kind.MULTI_ACTION
            inputs.isNotEmpty() -> Kind.CONFIRMATION
            action != null -> Kind.NOTICE
            hasItemsOrPages -> Kind.MULTI_ACTION
            else -> Kind.NOTICE
        }
        else -> kind
    }
}

/** One static body element displayed inside a [DialogMenu] above its inputs and buttons. */
@Serializable
sealed interface DialogBodyElement {
    /** Formatted text paragraph shown in the dialog body. */
    @Serializable @SerialName("text")
    data class Text(
        /** Text shown in the dialog body. Colors, placeholders and `\n` line breaks are allowed. */
        val text: String,
        /** Maximum line width in pixels before wrapping. */
        @Within(min = 1, max = 1024, strict = true)
        val width: Int = 200,
        /** Must hold for this body element to appear. */
        val view: Gate? = null,
    ) : DialogBodyElement {
        init {
            require(width in 1..1024) { "dialog text body width must be between 1 and 1024" }
        }
    }

    /** Item stack rendered inside the dialog body with an optional adjacent description. */
    @Serializable @SerialName("item")
    data class Item(
        /** Item definition rendered in the dialog body. */
        val item: net.xalitoria.menu.model.Item,
        /** Optional text description shown beside the item. */
        val description: String? = null,
        /** Maximum width in pixels of [description]. */
        @Within(min = 1, max = 1024, strict = true)
        val descriptionWidth: Int = 200,
        /** Whether stack count and durability bar decorations are drawn on the item. */
        val showDecorations: Boolean = true,
        /** Whether hovering the item displays its full tooltip. */
        val showTooltip: Boolean = true,
        /** Rendered icon width in pixels. */
        @Within(min = 1, max = 256, strict = true)
        val width: Int = 16,
        /** Rendered icon height in pixels. */
        @Within(min = 1, max = 256, strict = true)
        val height: Int = 16,
        /** Must hold for this body element to appear. */
        val view: Gate? = null,
    ) : DialogBodyElement {
        init {
            require(descriptionWidth in 1..1024) { "dialog item description-width must be between 1 and 1024" }
            require(width in 1..256) { "dialog item width must be between 1 and 256" }
            require(height in 1..256) { "dialog item height must be between 1 and 256" }
        }
    }
}

/** Regular expression matching valid dialog input identifiers (`[A-Za-z0-9_]+`). */
private val DIALOG_INPUT_ID = Regex("^[A-Za-z0-9_]+$")

/**
 * One interactive input control inside a [DialogMenu], listed in `dialog.inputs`.
 *
 * On submission, every visible input's value is bound to `{id}` in the clicked button's actions.
 */
@Serializable
sealed interface DialogInputField {
    /** Variable name bound as `{id}` in button actions on submit. Must use ASCII letters, digits or underscores. */
    val id: String

    /** Label shown beside or above the control. */
    val label: String

    /** Must hold for this input control to appear. */
    val view: Gate?

    /** Single-line or multiline text input box. */
    @Serializable @SerialName("text")
    data class Text(
        override val id: String,
        override val label: String,
        /** Whether [label] is visible in the Java dialog. */
        val labelVisible: Boolean = true,
        /** Initial text placed in the box. Placeholders are allowed. */
        val initial: String = "",
        /** Hint text shown when empty on Bedrock `CustomForm`. Java dialogs do not display placeholders. */
        val placeholder: String = "",
        /** Maximum number of characters allowed. */
        @Within(min = 1, max = 1024, strict = true)
        val maxLength: Int = 256,
        /** Input width in pixels. */
        @Within(min = 1, max = 1024, strict = true)
        val width: Int = 200,
        /** Enables multiline editing when true or when [maxLines] or [height] is set. */
        val multiline: Boolean = false,
        /** Maximum number of lines in multiline mode. */
        @Within(min = 1, max = 64, strict = true)
        val maxLines: Int? = null,
        /** Box height in pixels in multiline mode. */
        @Within(min = 1, max = 512, strict = true)
        val height: Int? = null,
        /** Optional regular expression the trimmed reply must match on submission. */
        val match: String? = null,
        /** Error message shown when [match] fails. */
        val invalid: String? = null,
        override val view: Gate? = null,
    ) : DialogInputField {
        init {
            require(DIALOG_INPUT_ID.matches(id)) { "dialog input id '$id' must use only letters, digits and underscores" }
            require(maxLength in 1..1024) { "dialog text max-length must be between 1 and 1024" }
            require(width in 1..1024) { "dialog text width must be between 1 and 1024" }
            if (maxLines != null) require(maxLines in 1..64) { "dialog text max-lines must be between 1 and 64" }
            if (height != null) require(height in 1..512) { "dialog text height must be between 1 and 512" }
            match?.let { Regex(it).run {} }
        }
    }

    /** Boolean checkbox or toggle switch. */
    @Serializable @SerialName("boolean")
    data class Toggle(
        override val id: String,
        override val label: String,
        /** Initial checked state. */
        val initial: Boolean = false,
        /** Value bound to `{id}` when checked. */
        val onTrue: String = "true",
        /** Value bound to `{id}` when unchecked. */
        val onFalse: String = "false",
        override val view: Gate? = null,
    ) : DialogInputField {
        init {
            require(DIALOG_INPUT_ID.matches(id)) { "dialog input id '$id' must use only letters, digits and underscores" }
        }
    }

    /** Numeric slider control over a range from [start] to [end]. */
    @Serializable @SerialName("number-range")
    data class NumberRange(
        override val id: String,
        override val label: String,
        /** Lowest selectable value. */
        val start: Float = 0f,
        /** Highest selectable value. */
        val end: Float = 100f,
        /** Increment between selectable values, or omitted for continuous movement. */
        @WithinRange(min = 0.0001, strict = false)
        val step: Float? = 1f,
        /** Starting value; defaults to the midpoint in Java dialogs or [start] on Bedrock. */
        val initial: Float? = null,
        /** Translation key or format pattern combining label and value (`options.generic_value` by default). */
        val labelFormat: String = "options.generic_value",
        /** Slider width in pixels. */
        @Within(min = 1, max = 1024, strict = true)
        val width: Int = 200,
        override val view: Gate? = null,
    ) : DialogInputField {
        init {
            require(DIALOG_INPUT_ID.matches(id)) { "dialog input id '$id' must use only letters, digits and underscores" }
            require(end > start) { "dialog number-range end ($end) must be greater than start ($start)" }
            if (step != null) require(step > 0f && step.isFinite()) { "dialog number-range step ($step) must be positive" }
            if (initial != null) require(initial in start..end) { "dialog number-range initial ($initial) must be between $start and $end" }
            require(width in 1..1024) { "dialog number-range width must be between 1 and 1024" }
        }
    }

    /** Single-choice cycling selector in Java dialogs, mapped to a dropdown on Bedrock. */
    @Serializable @SerialName("single-option")
    data class SingleOption(
        override val id: String,
        override val label: String,
        /** Selectable entries in order. */
        val options: List<DialogOption>,
        /** Whether [label] is shown before the chosen option in Java dialogs. */
        val labelVisible: Boolean = true,
        /** Selector width in pixels. */
        @Within(min = 1, max = 1024, strict = true)
        val width: Int = 200,
        override val view: Gate? = null,
    ) : DialogInputField {
        init {
            require(DIALOG_INPUT_ID.matches(id)) { "dialog input id '$id' must use only letters, digits and underscores" }
            require(options.isNotEmpty()) { "dialog single-option '$id' needs at least one option" }
            require(options.count { it.initial } <= 1) { "dialog single-option '$id' can have at most one initial option" }
            require(width in 1..1024) { "dialog single-option width must be between 1 and 1024" }
        }
    }
}

/** One selectable entry of a [DialogInputField.SingleOption] control. */
@Serializable
data class DialogOption(
    /** Value bound to `{id}` when this entry is selected. */
    val id: String,
    /** Formatted label displayed on the selector. Defaults to [id] when absent. */
    val display: String? = null,
    /** Whether this entry starts selected. At most one entry in a control may set this to true. */
    val initial: Boolean = false,
) {
    init {
        require(id.isNotBlank()) { "dialog option id cannot be empty" }
    }
}

/** One clickable button in a [DialogMenu]. */
@Serializable
data class DialogButton(
    /** Label shown on the button. Colors and placeholders are allowed. */
    val label: String,
    /** Optional hover tooltip shown on the button in Java dialogs and as lore in inventory fallbacks. */
    val tooltip: String? = null,
    /** Button width in pixels in Java dialogs. */
    @Within(min = 1, max = 1024, strict = true)
    val width: Int = 150,
    /** Whether clicking this button validates input fields before running [actions]. Defaults to true on `confirm` and `buttons`, false on `cancel` and `exit`. */
    val validate: Boolean? = null,
    /** Optional client-side static click action (`OPEN_URL`, `COPY_TO_CLIPBOARD`, `SUGGEST_COMMAND`, `RUN_COMMAND`, `SHOW_DIALOG`). */
    val click: DialogStaticAction? = null,
    /** Optional Bedrock button icon (`https://` URL, Bedrock texture path, or vanilla item key) when mapped to a Bedrock `SimpleForm`. */
    val image: String? = null,
    /** Optional item material used for this button in auto-generated legacy inventory fallbacks. */
    val material: String? = null,
    /** Must hold for this button to appear. */
    val view: Gate? = null,
    /** Must hold for [actions] to run when clicked. */
    val require: Gate? = null,
    /** Server-side actions run in order when clicked. Input values are in scope as `{id}`. */
    val actions: List<Action> = [],
) {
    init {
        require(width in 1..1024) { "dialog button width must be between 1 and 1024" }
    }
}

/** Client-side static click action attached to a [DialogButton]. */
@Serializable
data class DialogStaticAction(
    /** Kind of static click action. */
    val action: ActionKind,
    /** Target URL, clipboard text, command, or menu id (for `SHOW_DIALOG`). Placeholders are allowed. */
    val value: String,
) {
    /** Supported vanilla dialog static click actions. */
    enum class ActionKind { OPEN_URL, COPY_TO_CLIPBOARD, SUGGEST_COMMAND, RUN_COMMAND, SHOW_DIALOG }

    init {
        require(value.isNotBlank()) { "dialog static click value cannot be empty" }
    }
}
