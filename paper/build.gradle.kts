import mc.xalitoria.gradle.sibling
import mc.xalitoria.gradle.repo.mavenNexo

plugins {
    kotlin("plugin.serialization")
    id("mc.xalitoria.minecraft")
    alias(libs.plugins.shadow)
}

repositories {
    mavenNexo()
    maven("https://maven.enginehub.org/repo/") {
        content {
            includeGroupAndSubgroups("com.sk89q")
            includeGroupAndSubgroups("org.enginehub")
        }
    }
    maven("https://repo.codemc.io/repository/maven-releases/") {
        content {
            includeGroupAndSubgroups("com.github.retrooper")
        }
    }
    maven("https://repo.viaversion.com/") {
        content {
            includeGroupAndSubgroups("com.viaversion")
        }
    }
    maven("https://repo.opencollab.dev/main/") {
        content {
            includeGroupByRegex("org\\.(geysermc|cloudburstmc)\\..*")
        }
    }
}

dependencies {
    implementation(sibling("api"))
    // Libraries the server downloads when the plugin loads (see loader.json); nothing declared here is shaded.
    // util brings kotlinx.serialization, the legacy color codes and MiniMessage, and adventure-nbt.
    api(libs.xalicraft.util.paper)
    api(libs.kotlinx.serialization.hocon)
    api(libs.bundles.database)
    api(libs.bundles.exposed)

    // Folia's API is Paper's plus the regionised scheduler, so it covers both platforms.
    compileOnly(libs.folia.api)
    compileOnly(libs.placeholderapi)
    compileOnly(libs.vaultunlocked)
    compileOnly(libs.itemsadder)
    compileOnly(libs.nexo)
    compileOnly(libs.skinsrestorer)
    compileOnly(libs.headdatabase)
    compileOnly("com.sk89q.worldguard:worldguard-bukkit:7.0.19")
    // Either one lets a menu draw in the player's inventory; neither is loaded unless it is installed.
    compileOnly("com.github.retrooper:packetevents-spigot:2.14.0")
    compileOnly("com.comphenix.protocol:ProtocolLib:5.3.0")
    // Tells which version a player's client is, so a text input knows whether the client has dialogs.
    compileOnly("com.viaversion:viaversion-api:5.12.2")
    // Bedrock detection (device, input mode, UI profile) and native Cumulus forms; loaded only when installed.
    compileOnly("org.geysermc.floodgate:api:2.2.5-SNAPSHOT")
    compileOnly("org.geysermc.geyser:api:2.12.1-SNAPSHOT")

    testImplementation(libs.xalicraft.util.paper)
    testImplementation(libs.kotlinx.serialization.hocon)
    testImplementation(libs.bundles.database)
    testImplementation(libs.bundles.exposed)
    testImplementation(libs.folia.api)
}

tasks.test {
    useJUnitPlatform()
}

tasks {
    jar { enabled = false }
    shadowJar {
        duplicatesStrategy = DuplicatesStrategy.INCLUDE
        // Other plugins use the API's classes from this jar, whether or not the plugin itself does.
        minimize {
            exclude(project(sibling("api").path))
        }
    }
    build {
        dependsOn(shadowJar)
    }
}
