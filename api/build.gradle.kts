import mc.xalitoria.gradle.repo.mavenPaperMC

plugins {
    kotlin("plugin.serialization")
    `maven-publish`
}

repositories {
    mavenPaperMC()
}

// What other plugins compile against: the menu model, the types they can add (actions, conditions, item sources) and the
// variables. The server provides all of it at run time, from the XaliMenu plugin, so nothing here is shaded or published
// with the dependencies.
dependencies {
    compileOnly(libs.kotlinx.serialization.core)
    compileOnly(libs.folia.api)
}

dependencies {
    testImplementation(libs.kotlinx.serialization.core)
    testImplementation(libs.folia.api)
}

tasks.test {
    useJUnitPlatform()
}
