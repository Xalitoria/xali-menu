package mc.xalitoria.menu.paper.config

import com.xalitoria.util.strings.SafeFiller
import com.charleskorn.kaml.YamlComment
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import com.xalitoria.util.strings.CommandMessages
import com.xalitoria.util.strings.Heading

/** What every heading starts with: the same colors in every Xali plugin. */
private const val HEAD = "${Heading.PREFIX}MENU${Heading.SUFFIX}"

/**
 * Every message the plugin sends. Text is colored like in XaliChat: `&` codes, `&#RRGGBB`, CMI gradients such as
 * `{#a0a>}text{#fff<}` and MiniMessage tags all work. A `{name}` is filled in by the plugin, and each message says which it takes.
 * Text that players typed is made safe on its way in (see `SafeFiller` in util).
 */
@Serializable
data class MessageConfig(
    val commands: Commands = Commands(),
    val input: Input = Input(),
) {
    /** What an `input` action tells a player whose reply was turned down and that the action gave no text for. */
    @Serializable
    data class Input(
        @YamlComment("Placeholders: {limit}")
        @SerialName("too-long")
        private val tooLong: String = "&cThat is longer than {limit|number} characters.",
        @SerialName("not-accepted")
        val notAccepted: String = "That isn't accepted. Try again.",
    ) {
        fun tooLong(filler: SafeFiller, limit: Int): String = filler.fill(tooLong, "limit" to limit)
    }

    /** Command, help, variable, editor, extension, and import message templates. */
    @Serializable
    data class Commands(
        @SerialName("no-permission")
        val noPermission: String = CommandMessages.NO_PERMISSION,
        @YamlComment("Placeholders: {label}")
        private val help: String = """
            $HEAD &dHELP
            &d/{label} &rreload [menu]
            &d/{label} &rlist
            &d/{label} &rinfo <menu>
            &d/{label} &rvalidate [menu]
            &d/{label} &rinspect [player]
            &d/{label} &rclient [player]
            &d/{label} &ropen <menu> [player] [args...]
            &d/{label} &redit [menu] [--auto-reload] | stop
            &d/{label} &rshare [readonly|stop] [menu]
            &d/{label} &redits [inspect|apply|drop <id>]
            &d/{label} &rpush <menu> <link-or-code>
            &d/{label} &rimport deluxemenus [overwrite] [folder]
            &d/{label} &rextensions [list|info <extension>|reload]
        """.trimIndent(),
        val reload: Reload = Reload(),
        val menu: Menu = Menu(),
        val tools: Tools = Tools(),
        val variable: Variable = Variable(),
        val edit: Edit = Edit(),
        val extensions: ExtensionMessages = ExtensionMessages(),
        @SerialName("import")
        val importer: Import = Import(),
    ) {
        fun help(filler: SafeFiller, label: String): String = filler.fill(help, "label" to label)

        /** `/xvar` and `/xvarp` variable command templates. */
        @Serializable
        data class Variable(
            private val help: String = """
                $HEAD &dVARIABLES
                &d/xvar &rget <name>
                &d/xvar &rset <name> <value> &7[time] [replace]
                &d/xvar &rrem <name>
                &d/xvar &rinc|dec|mul|div <name> <number>
                &d/xvarp &r<player> get|set|rem|inc|dec|mul|div ... &7(same, for one player)
            """.trimIndent(),
            @YamlComment("Placeholders: {variable}")
            private val unavailable: String = "The variable {variable} is not ready yet: its database is still being connected to.",
            @YamlComment("Placeholders: {variable}, {value}")
            private val got: String = "{variable} = &f{value}",
            @YamlComment("Placeholders: {variable}")
            private val unset: String = "{variable} is not set.",
            @YamlComment("Placeholders: {variable}, {value}")
            private val set: String = "Set {variable} to {value}.",
            @YamlComment("Placeholders: {variable}")
            private val kept: String = "{variable} already exists; it was kept.",
            @YamlComment("Placeholders: {variable}")
            private val removed: String = "Removed {variable}.",
            @YamlComment("Placeholders: {variable}")
            private val missing: String = "{variable} doesn't exist.",
            @YamlComment("Placeholders: {variable}, {value}")
            private val changed: String = "{variable} is now {value}.",
            @YamlComment("Placeholders: {input}")
            @SerialName("not-a-number")
            private val notANumber: String = CommandMessages.NOT_A_NUMBER,
            @YamlComment("Placeholders: {input}")
            @SerialName("invalid-time")
            private val invalidTime: String = "'{input}' is not a time like 30m, 1h or 2d.",
            @YamlComment("Placeholders: {player}")
            @SerialName("unknown-player")
            private val unknownPlayer: String = CommandMessages.PLAYER_NOT_FOUND,
        ) {
            fun help(): String = help
            fun unavailable(filler: SafeFiller, name: String): String = filler.fill(unavailable, "variable" to name)
            fun got(filler: SafeFiller, name: String, value: String): String = filler.fill(got, "variable" to name, "value" to value)
            fun unset(filler: SafeFiller, name: String): String = filler.fill(unset, "variable" to name)
            fun set(filler: SafeFiller, name: String, value: String): String = filler.fill(set, "variable" to name, "value" to value)
            fun kept(filler: SafeFiller, name: String): String = filler.fill(kept, "variable" to name)
            fun removed(filler: SafeFiller, name: String): String = filler.fill(removed, "variable" to name)
            fun missing(filler: SafeFiller, name: String): String = filler.fill(missing, "variable" to name)
            fun changed(filler: SafeFiller, name: String, value: String): String = filler.fill(changed, "variable" to name, "value" to value)
            fun notANumber(filler: SafeFiller, text: String): String = filler.fill(notANumber, "input" to text)
            fun invalidTime(filler: SafeFiller, text: String): String = filler.fill(invalidTime, "input" to text)
            fun unknownPlayer(filler: SafeFiller, name: String): String = filler.fill(unknownPlayer, "player" to name)
        }

        /** Core `/xmenu open`, `list`, and load feedback templates. */
        @Serializable
        data class Menu(
            @YamlComment("Placeholders: {menu}")
            private val unknown: String = "No menu named '{menu}'.",
            @SerialName("player-only")
            val playerOnly: String = CommandMessages.PLAYER_ONLY,
            @YamlComment("Placeholders: {label}, {args}")
            private val usage: String = "Usage: &d/{label} &r{args}",
            @YamlComment("Placeholders: {menu}, {player}")
            private val opened: String = "Opened '{menu}' for {player}.",
            @YamlComment("Placeholders: {player}")
            @SerialName("target-invalid")
            private val targetInvalid: String = CommandMessages.PLAYER_NOT_FOUND,
            @YamlComment("Placeholders: {count}")
            private val loaded: String = "Loaded {count|number} {count|plural:menu,menus}.",
            @YamlComment("Placeholders: {count}, {menus}")
            private val list: String = "Menus ({count|number}): {menus}",
            @SerialName("list-empty")
            val listEmpty: String = "No menus are loaded.",
            @YamlComment("Placeholders: {commands}")
            @SerialName("commands-changed")
            private val commandsChanged: String = "The commands {commands} changed; they apply after a restart.",
        ) {
            fun unknown(filler: SafeFiller, name: String): String = filler.fill(unknown, "menu" to name)
            fun usage(filler: SafeFiller, label: String, args: String): String = filler.fillExcept(usage, setOf("args"), "label" to label, "args" to args)
            fun opened(filler: SafeFiller, menu: String, player: String): String = filler.fill(opened, "menu" to menu, "player" to player)
            fun targetInvalid(filler: SafeFiller, name: String): String = filler.fill(targetInvalid, "player" to name)
            fun loaded(filler: SafeFiller, count: Int): String = filler.fill(loaded, "count" to count)
            fun list(filler: SafeFiller, count: Int, names: String): String = filler.fill(list, "count" to count, "menus" to names)
            fun commandsChanged(filler: SafeFiller, labels: String): String = filler.fill(commandsChanged, "commands" to labels)
        }

        /** `/xmenu extensions`: the jars in the extensions folder and what they added. */
        @Serializable
        data class ExtensionMessages(
            val none: String = "No extensions are loaded. A jar in plugins/XaliMenu/extensions is read at the start, or by &d/xmenu extensions reload&r.",
            @YamlComment("Placeholders: {count}")
            private val header: String = "Extensions ({count|number}):",
            @YamlComment("Placeholders: {extension}, {version}, {author}, {state}")
            private val line: String = "&d{extension} &7{version} by {author}: &r{state}",
            @YamlComment("Placeholders: {file}, {reason}")
            private val problem: String = "{file}: {reason}",
            @YamlComment("Placeholders: {extension}")
            private val unknown: String = "No extension with the identifier '{extension}'.",
            @YamlComment("Placeholders: {extension}, {version}, {author}")
            @SerialName("info-header")
            private val infoHeader: String = "Extension '{extension}' {version} by {author}",
            @YamlComment("Placeholders: {label}, {value}")
            @SerialName("info-line")
            private val infoLine: String = "&7{label}: &r{value}",
            @YamlComment("Placeholders: {registered}, {found}, {broken}")
            private val reloaded: String = "Registered {registered|number} of {found|number} extensions; {broken|number} {broken|plural:jar,jars} could not be used. Menus were read again.",
            @SerialName("state-registered")
            val stateRegistered: String = "registered",
            @YamlComment("Placeholders: {plugins}")
            @SerialName("state-waiting")
            private val stateWaiting: String = "waiting for {plugins}",
            @SerialName("state-skipped")
            val stateSkipped: String = "skipped (it said it cannot register now)",
            @YamlComment("Placeholders: {reason}")
            @SerialName("state-failed")
            private val stateFailed: String = "failed: {reason}",
            @SerialName("added-none")
            val addedNone: String = "nothing",
        ) {
            fun header(filler: SafeFiller, count: Int): String = filler.fill(header, "count" to count)
            fun line(filler: SafeFiller, id: String, version: String, author: String, state: String): String = filler.fillExcept(
                line,
                setOf("state"),
                "extension" to id,
                "version"   to version,
                "author"    to author,
                "state"     to state,
            )
            fun problem(filler: SafeFiller, file: String, reason: String): String = filler.fill(problem, "file" to file, "reason" to reason)
            fun unknown(filler: SafeFiller, id: String): String = filler.fill(unknown, "extension" to id)
            fun infoHeader(filler: SafeFiller, id: String, version: String, author: String): String = filler.fill(
                infoHeader,
                "extension" to id,
                "version"   to version,
                "author"    to author,
            )
            fun infoLine(filler: SafeFiller, label: String, value: String): String =
                filler.fillExcept(infoLine, setOf("value"), "label" to label, "value" to value)
            fun reloaded(filler: SafeFiller, registered: Int, found: Int, broken: Int): String = filler.fill(
                reloaded,
                "registered" to registered,
                "found"      to found,
                "broken"     to broken,
            )
            fun stateWaiting(filler: SafeFiller, plugins: String): String = filler.fill(stateWaiting, "plugins" to plugins)
            fun stateFailed(filler: SafeFiller, reason: String): String = filler.fill(stateFailed, "reason" to reason)
        }

        /** `/xmenu reload <menu>`, `info`, `validate` and `inspect`. */
        @Serializable
        data class Tools(
            @YamlComment("Placeholders: {menu}")
            @SerialName("reloaded-one")
            private val reloadedOne: String = "Reloaded the menu '{menu}'.",
            @YamlComment("Placeholders: {menu}")
            @SerialName("no-file")
            private val noFile: String = "There is no file for a menu named '{menu}'.",
            @YamlComment("Placeholders: {menu}, {reason}")
            private val unreadable: String = "The menu '{menu}' could not be read, so the old one stays: {reason}",
            @YamlComment("Placeholders: {menu}, {reason}")
            private val failed: String = "The menu '{menu}' failed to load: {reason}",
            @YamlComment("Placeholders: {menu}")
            @SerialName("no-problems")
            private val noProblems: String = "'{menu}' has no problems.",
            @YamlComment("Placeholders: {menu}, {count}")
            private val problems: String = "'{menu}' has {count|number} {count|plural:problem,problems}:",
            @YamlComment("Placeholders: {menus}, {problems}")
            @SerialName("validated")
            private val validated: String = "{menus|number} {menus|plural:menu,menus} checked; {problems|number} with problems.",
            @YamlComment("Placeholders: {menu}, {kind}")
            @SerialName("info-header")
            private val infoHeader: String = "Menu '{menu}' ({kind})",
            @YamlComment("Placeholders: {label}, {value}")
            @SerialName("info-line")
            private val infoLine: String = "&7{label}: &r{value}",
            @YamlComment("Placeholders: {player}")
            @SerialName("inspect-closed")
            private val inspectClosed: String = "{player} has no menu open.",
            @YamlComment("Placeholders: {player}, {menu}")
            @SerialName("inspect-header")
            private val inspectHeader: String = "{player} has '{menu}' open:",
            @YamlComment("Placeholders: {count}")
            @SerialName("inspect-more")
            private val inspectMore: String = "...and {count|number} more {count|plural:line,lines}; the console has all of them.",
            @YamlComment("Placeholders: {player}, {edition}, {os}, {input}, {ui}, {dialogs}")
            @SerialName("client-info")
            private val clientInfo: String = "{player}: {edition} ({os}, input {input}, UI {ui}, dialogs {dialogs})",
            @YamlComment("How many lines of `/xmenu inspect` are shown in chat; the console gets all of them.")
            @SerialName("inspect-shown")
            val inspectShown: Int = 30,
        ) {
            fun reloadedOne(filler: SafeFiller, name: String): String = filler.fill(reloadedOne, "menu" to name)
            fun noFile(filler: SafeFiller, name: String): String = filler.fill(noFile, "menu" to name)
            fun unreadable(filler: SafeFiller, name: String, reason: String): String = filler.fill(unreadable, "menu" to name, "reason" to reason)
            fun failed(filler: SafeFiller, name: String, reason: String): String = filler.fill(failed, "menu" to name, "reason" to reason)
            fun noProblems(filler: SafeFiller, name: String): String = filler.fill(noProblems, "menu" to name)
            fun problems(filler: SafeFiller, name: String, count: Int): String = filler.fill(problems, "menu" to name, "count" to count)
            fun validated(filler: SafeFiller, menus: Int, bad: Int): String = filler.fill(validated, "menus" to menus, "problems" to bad)
            fun infoHeader(filler: SafeFiller, name: String, kind: String): String = filler.fill(infoHeader, "menu" to name, "kind" to kind)
            fun infoLine(filler: SafeFiller, label: String, value: String): String = filler.fill(infoLine, "label" to label, "value" to value)
            fun inspectClosed(filler: SafeFiller, player: String): String = filler.fill(inspectClosed, "player" to player)
            fun inspectHeader(filler: SafeFiller, player: String, menu: String): String =
                filler.fill(inspectHeader, "player" to player, "menu" to menu)
            fun inspectMore(filler: SafeFiller, count: Int): String = filler.fill(inspectMore, "count" to count)
            fun clientInfo(filler: SafeFiller, player: String, edition: String, os: String, input: String, ui: String, dialogs: String): String = filler.fill(
                clientInfo,
                "player"  to player,
                "edition" to edition,
                "os"      to os,
                "input"   to input,
                "ui"      to ui,
                "dialogs" to dialogs,
            )
        }

        /** `/xmenu edit`, `share`, `edits`, and `push` web-editor templates. */
        @Serializable
        data class Edit(
            @SerialName("link-server")
            val linkServer: String = "&aOpen the editor: {link} &7(works for {minutes} minutes; saved changes apply after /xmenu reload)",
            @SerialName("link-server-auto-reload")
            val linkServerAutoReload: String = "&aOpen the editor (auto-reload): {link} &7(works for {minutes} minutes; saved menus reload automatically)",
            @SerialName("link-data")
            val linkData: String = "&aOpen the menu '{menu}' in the editor: {link}",
            @SerialName("data-hint")
            val dataHint: String = "&7The editor is not connected to this server. Download the file there and put it in the menus folder, then run /xmenu reload <menu>.",
            @SerialName("needs-menu")
            val needsMenu: String = "&cName a menu: /xmenu edit <menu>. Both the relay and direct editor endpoint are off, so the link carries one menu.",
            @YamlComment("Placeholders: {menu}")
            @SerialName("too-big")
            private val tooBig: String = "&cThe menu '{menu}' is too big for a link. Set `editor.relay.url` or turn on `editor.enabled` in config.yml, or open the file in the editor yourself.",
            @SerialName("click-to-open")
            val clickToOpen: String = "Click to open the editor",
            @YamlComment("Placeholders: {address}, {reason}")
            @SerialName("not-listening")
            private val notListening: String = "&cThe editor could not listen on {address}: {reason}",
            @YamlComment("Placeholders: {count}")
            @SerialName("edit-stopped")
            private val editStopped: String = "&7Ended {count|number} edit {count|plural:link,links}.",
            @YamlComment("Placeholders: {menu}")
            @SerialName("saved-notice")
            private val savedNotice: String = "Saved menu '{menu}' from the web editor. Run /xmenu reload {menu} (or /xmenu reload) to apply it.",
            @YamlComment("Placeholders: {menu}")
            @SerialName("saved-reloaded-notice")
            private val savedReloadedNotice: String = "Saved and reloaded menu '{menu}' from the web editor.",
            @SerialName("share-link")
            val shareLink: String = "&aShared editor: {link} &7(works for {minutes} minutes). Anyone with it can read the menus and send edits; nothing is written until you apply an edit with /xmenu edits.",
            @SerialName("share-link-readonly")
            val shareLinkReadOnly: String = "&aRead-only editor: {link} &7(works for {minutes} minutes). Anyone with it can read the menus; nothing can be sent back.",
            @SerialName("share-off")
            val shareOff: String = "&cSharing is off: set `editor.relay.url` or enable `editor.enabled` in config.yml.",
            @YamlComment("Placeholders: {reason}")
            @SerialName("share-failed")
            private val shareFailed: String = "&cThe relay could not be reached: {reason}",
            @YamlComment("Placeholders: {count}")
            @SerialName("share-stopped")
            private val shareStopped: String = "&7Ended {count|number} shared {count|plural:link,links}.",
            @SerialName("edits-none")
            val editsNone: String = "&7No edits are waiting.",
            @YamlComment("Placeholders: {count}")
            @SerialName("edits-header")
            private val editsHeader: String = "&eEdits waiting: {count|number}. &7/xmenu edits inspect|apply|drop <id>",
            @YamlComment("Placeholders: {id}, {player}, {menu}, {problems}, {minutes}")
            @SerialName("edits-line")
            private val editsLine: String = "&7#{id} &f{player} &7sent &f{menu} &7({problems|number} {problems|plural:problem,problems}, {minutes|number} min ago)",
            @YamlComment("Placeholders: {id}, {player}, {menu}, {problems}, {minutes}, {reason}")
            @SerialName("edits-line-reason")
            private val editsLineReason: String = "&7#{id} &f{player} &7sent &f{menu} &7[{reason}] ({problems|number} {problems|plural:problem,problems}, {minutes|number} min ago)",
            @YamlComment("Placeholders: {count}, {actions}")
            @SerialName("edits-privileged")
            private val editsPrivileged: String = "&c  ⚠ Privileged actions ({count}): {actions}",
            @YamlComment("Placeholders: {id}, {menu}, {player}, {reason}, {minutes}")
            @SerialName("edits-inspect-header")
            private val editsInspectHeader: String = "&dEdit #{id}: &f{menu} &7by &f{player} &7[{reason}] ({minutes} min ago)",
            @YamlComment("Placeholders: {ip}")
            @SerialName("edits-inspect-ip")
            private val editsInspectIp: String = "&7Client IP: &f{ip}",
            @SerialName("edits-inspect-clean")
            val editsInspectClean: String = "&aNo privileged actions (console/permission/group/meta/gamemode) found.",
            @YamlComment("Placeholders: {id}, {menu}, {problems}")
            @SerialName("edits-applied")
            private val editsApplied: String = "&aApplied #{id}: '{menu}' is saved and loaded.{problems}",
            @YamlComment("Placeholders: {id}")
            @SerialName("edits-dropped")
            private val editsDropped: String = "&7Dropped #{id}.",
            @YamlComment("Placeholders: {id}")
            @SerialName("edits-unknown")
            private val editsUnknown: String = "&cThere is no edit #{id}.",
            @YamlComment("Placeholders: {id}, {reason}")
            @SerialName("edits-refused")
            private val editsRefused: String = "&c#{id} could not be applied: {reason}",
            @YamlComment("Placeholders: {player}, {menu}, {id}")
            @SerialName("held-notice")
            private val heldNotice: String = "&e{player} sent an edit of '{menu}' (#{id}) through a shared link. /xmenu edits lists it.",
            @YamlComment("Placeholders: {player}, {menu}, {id}, {reason}")
            @SerialName("held-ip-notice")
            private val heldIpNotice: String = "&cHeld save of '{menu}' from {player} (#{id}, {reason}). Inspect with /xmenu edits inspect {id} before applying.",
            @SerialName("push-invalid")
            val pushInvalid: String = "&cThat does not look like a 12-character editor code or /xmenu edit / /xmenu share link.",
            @YamlComment("Placeholders: {menu}")
            @SerialName("push-saved")
            private val pushSaved: String = "Pushed menu '{menu}' to the target server (run /xmenu reload there to apply).",
            @YamlComment("Placeholders: {menu}")
            @SerialName("push-saved-reloaded")
            private val pushSavedReloaded: String = "Pushed and reloaded menu '{menu}' on the target server.",
            @YamlComment("Placeholders: {menu}, {id}, {reason}")
            @SerialName("push-held")
            private val pushHeld: String = "Pushed menu '{menu}' to the target server as pending edit #{id} ({reason}). Approve it there with /xmenu edits apply {id}.",
            @YamlComment("Placeholders: {menu}, {reason}")
            @SerialName("push-failed")
            private val pushFailed: String = "Could not push menu '{menu}': {reason}",
        ) {
            fun editStopped(filler: SafeFiller, count: Int): String = filler.fill(editStopped, "count" to count)
            fun savedNotice(filler: SafeFiller, menu: String): String = filler.fill(savedNotice, "menu" to menu)
            fun savedReloadedNotice(filler: SafeFiller, menu: String): String = filler.fill(savedReloadedNotice, "menu" to menu)
            fun shareFailed(filler: SafeFiller, reason: String): String = filler.fill(shareFailed, "reason" to reason)
            fun shareStopped(filler: SafeFiller, count: Int): String = filler.fill(shareStopped, "count" to count)
            fun editsHeader(filler: SafeFiller, count: Int): String = filler.fill(editsHeader, "count" to count)
            fun editsLine(filler: SafeFiller, id: Int, from: String, menu: String, problems: Int, minutes: Long): String = filler.fill(
                editsLine,
                "id"       to id,
                "player"   to from,
                "menu"     to menu,
                "problems" to problems,
                "minutes"  to minutes,
            )
            fun editsLineReason(filler: SafeFiller, id: Int, from: String, menu: String, problems: Int, minutes: Long, reason: String): String = filler.fill(
                editsLineReason,
                "id"       to id,
                "player"   to from,
                "menu"     to menu,
                "problems" to problems,
                "minutes"  to minutes,
                "reason"   to reason,
            )
            fun editsPrivileged(filler: SafeFiller, count: Int, actions: String): String =
                filler.fill(editsPrivileged, "count" to count, "actions" to actions)
            fun editsInspectHeader(filler: SafeFiller, id: Int, menu: String, from: String, reason: String, minutes: Long): String = filler.fill(
                editsInspectHeader,
                "id"      to id,
                "menu"    to menu,
                "player"  to from,
                "reason"  to reason,
                "minutes" to minutes,
            )
            fun editsInspectIp(filler: SafeFiller, ip: String): String = filler.fill(editsInspectIp, "ip" to ip)
            fun editsApplied(filler: SafeFiller, id: Int, menu: String, problems: String): String = filler.fill(
                editsApplied,
                "id"       to id,
                "menu"     to menu,
                "problems" to problems,
            )
            fun editsDropped(filler: SafeFiller, id: Int): String = filler.fill(editsDropped, "id" to id)
            fun editsUnknown(filler: SafeFiller, id: Int): String = filler.fill(editsUnknown, "id" to id)
            fun editsRefused(filler: SafeFiller, id: Int, reason: String): String = filler.fill(editsRefused, "id" to id, "reason" to reason)
            fun heldNotice(filler: SafeFiller, from: String, menu: String, id: Int): String = filler.fill(
                heldNotice,
                "player" to from,
                "menu"   to menu,
                "id"     to id,
            )
            fun heldIpNotice(filler: SafeFiller, from: String, menu: String, id: Int, reason: String): String = filler.fill(
                heldIpNotice,
                "player" to from,
                "menu"   to menu,
                "id"     to id,
                "reason" to reason,
            )
            fun pushSaved(filler: SafeFiller, menu: String): String = filler.fill(pushSaved, "menu" to menu)
            fun pushSavedReloaded(filler: SafeFiller, menu: String): String = filler.fill(pushSavedReloaded, "menu" to menu)
            fun pushHeld(filler: SafeFiller, menu: String, id: Int, reason: String): String = filler.fill(
                pushHeld,
                "menu"   to menu,
                "id"     to id,
                "reason" to reason,
            )
            fun pushFailed(filler: SafeFiller, menu: String, reason: String): String = filler.fill(pushFailed, "menu" to menu, "reason" to reason)
            fun tooBig(filler: SafeFiller, menu: String): String = filler.fill(tooBig, "menu" to menu)
            fun notListening(filler: SafeFiller, address: String, reason: String): String =
                filler.fill(notListening, "address" to address, "reason" to reason)
        }

        /** `/xmenu reload` feedback templates. */
        @Serializable
        data class Reload(
            val pass: String = CommandMessages.RELOAD_PASS,
            @YamlComment("Placeholders: {reason}")
            private val fail: String = "Reload failed (keeping previous configuration): {reason}",
        ) {
            fun fail(filler: SafeFiller, reason: String): String = filler.fill(fail, "reason" to reason)
        }

        /** `/xmenu import deluxemenus` conversion report templates. */
        @Serializable
        data class Import(
            @YamlComment("Placeholders: {folder}")
            @SerialName("not-a-folder")
            private val notAFolder: String = "{folder} is not a folder.",
            @YamlComment("Placeholders: {reason}")
            private val failed: String = "The import failed: {reason}. The console has the details.",
            @YamlComment("Placeholders: {folder}")
            private val nothing: String = "Nothing to import from {folder}.",
            @YamlComment("Placeholders: {written}, {total}, {folder}")
            private val imported: String = "Imported {written|number} of {total|number} menus into {folder}.",
            @YamlComment("Placeholders: {count}, {files}")
            private val kept: String = "Kept {count|number} {count|plural:menu,menus} that already have a file; add overwrite to replace them: {files}",
            @YamlComment("Placeholders: {count}")
            private val notes: String = "{count|number} {count|plural:thing,things} didn't come across as they were; each file lists its own at the top.",
            @YamlComment("Placeholders: {count}")
            private val more: String = "...and {count|number} more.",
            @YamlComment("How many of the notes are shown in chat; the console gets all of them.")
            @SerialName("notes-shown")
            val notesShown: Int = 8,
        ) {
            fun notAFolder(filler: SafeFiller, path: String): String = filler.fill(notAFolder, "folder" to path)
            fun failed(filler: SafeFiller, reason: String): String = filler.fill(failed, "reason" to reason)
            fun nothing(filler: SafeFiller, path: String): String = filler.fill(nothing, "folder" to path)
            fun imported(filler: SafeFiller, written: Int, total: Int, path: String): String = filler.fill(
                imported,
                "written" to written,
                "total"   to total,
                "folder"  to path,
            )
            fun kept(filler: SafeFiller, count: Int, files: String): String = filler.fill(kept, "count" to count, "files" to files)
            fun notes(filler: SafeFiller, count: Int): String = filler.fill(notes, "count" to count)
            fun more(filler: SafeFiller, count: Int): String = filler.fill(more, "count" to count)
        }
    }
}
