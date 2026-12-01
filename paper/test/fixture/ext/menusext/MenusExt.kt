package fixture.ext.menusext

import fixture.shared.Seen
import net.xalitoria.menu.ExtensionContext
import net.xalitoria.menu.MenuExtension

/** An extension that keeps menus in its own folder. */
object MenusExtension : MenuExtension() {
    override val identifier = "menusext"
    override val author = "tests"
    override val version = "1.0.0"

    override fun register(context: ExtensionContext) {
        Seen.log += "folder -> " + context.registerMenuFolder(context.dataFolder.resolve("menus"))
        Seen.log += "file -> " + context.registerMenuFile(context.dataFolder.resolve("one.conf"))
    }
}
