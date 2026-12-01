package fixture.ext.menusext

import net.xalitoria.menu.ExtensionContext
import net.xalitoria.menu.MenuExtension

/** An extension that keeps menus in its own folder. */
object MenusExtension : MenuExtension() {
    override val identifier = "menusext"
    override val author = "tests"
    override val version = "1.0.0"

    override fun register(context: ExtensionContext) {
        context.registerMenuFolder(context.dataFolder.resolve("menus"))
        context.registerMenuFile(context.dataFolder.resolve("one.conf"))
    }
}
