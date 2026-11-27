package fixture.ext.kotlinobj

import fixture.shared.Seen
import net.xalitoria.menu.Action
import net.xalitoria.menu.Catalog
import net.xalitoria.menu.Condition
import net.xalitoria.menu.ExtensionContext
import net.xalitoria.menu.MenuExtension

/** A Kotlin singleton `object` extension using SAM lambdas for actions, conditions and catalogs. */
object KotlinObjExtension : MenuExtension() {
    override val identifier = "ktobj"
    override val author = "tests"
    override val version = "1.0.0"

    override fun register(context: ExtensionContext) {
        context.registerAction("wave") { Action { Seen.log += "ktobj wave" } }
        context.registerCondition("ok") { Condition { true } }
        context.registerCatalog("items", mapOf("name" to "a")) { Catalog { listOf(mapOf("name" to "a")) } }
        Seen.log += "ktobj registered"
    }

    override fun unregister() {
        Seen.log += "ktobj unregistered"
    }
}
