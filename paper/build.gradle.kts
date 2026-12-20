import mc.xalitoria.gradle.repo.mavenCodeMC
import mc.xalitoria.gradle.repo.mavenCodeMCPublic
import mc.xalitoria.gradle.repo.mavenDmulloy2
import mc.xalitoria.gradle.repo.mavenEngineHub
import mc.xalitoria.gradle.repo.mavenHelpChat
import mc.xalitoria.gradle.repo.mavenJitpack
import mc.xalitoria.gradle.repo.mavenNexo
import mc.xalitoria.gradle.repo.mavenOpenCollab
import mc.xalitoria.gradle.repo.mavenPaperMC
import mc.xalitoria.gradle.repo.mavenViaVersion
import mc.xalitoria.gradle.sibling

plugins {
    kotlin("plugin.serialization")
    id("mc.xalitoria.minecraft")
    alias(libs.plugins.shadow)
}

repositories {
    mavenPaperMC()
    mavenCodeMC()
    mavenCodeMCPublic()
    mavenDmulloy2()
    mavenEngineHub()
    mavenHelpChat()
    mavenJitpack()
    mavenNexo()
    mavenOpenCollab()
    mavenViaVersion()
}

dependencies {
    implementation(sibling("api"))
    // Libraries the server downloads when the plugin loads (see loader.json); nothing declared here is shaded.
    // util brings kotlinx.serialization, the legacy color codes and MiniMessage, and adventure-nbt.
    api(libs.xali.util.paper)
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
    compileOnly(libs.worldguard.bukkit)
    // Either one lets a menu draw in the player's inventory; neither is loaded unless it is installed.
    compileOnly(libs.packetevents)
    compileOnly(libs.protocollib)
    // Tells which version a player's client is, so a text input knows whether the client has dialogs.
    compileOnly(libs.viaversion.api)
    // Bedrock detection (device, input mode, UI profile) and native Cumulus forms; loaded only when installed.
    compileOnly(libs.floodgate.api)
    compileOnly(libs.geyser.api)

    testImplementation(libs.xali.util.paper)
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
