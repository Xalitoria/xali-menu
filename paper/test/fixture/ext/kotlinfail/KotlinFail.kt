package fixture.ext.kotlinfail

import net.xalitoria.menu.ExtensionContext
import net.xalitoria.menu.MenuExtension

/** A Kotlin `object` whose initializer throws an Error that is neither a LinkageError nor fatal. */
object KotlinFailExtension : MenuExtension() {
    private val unfinished: String = TODO("not written yet")

    override val identifier = "ktfail"
    override val author = "tests"
    override val version = "1.0.0"

    override fun register(context: ExtensionContext) {
        unfinished.length.run {}
    }
}
