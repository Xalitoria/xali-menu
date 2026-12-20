package mc.xalitoria.menu.paper.hook

import com.viaversion.viaversion.api.Via
import java.util.UUID

/** Optional ViaVersion bridge isolated in `hook/` so runtime classes never load `com.viaversion.*` when absent. */
internal object ViaHook {
    /** Returns the client's protocol version reported by ViaVersion, or null when unavailable. */
    fun playerVersion(uuid: UUID): Int? = Via.getAPI().getPlayerVersion(uuid).takeIf { it > 0 }
}
