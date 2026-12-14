plugins {
    kotlin("jvm") version "2.4.0"
    kotlin("plugin.serialization") version "2.4.0"
    application
    id("com.gradleup.shadow") version "9.0.0"
}

// The game client: libGDX desktop application. It talks to the simulation
// server (the root project) over TCP using the shared wire protocol.
application {
    mainClass.set("com.github.kusa233.tablet.Entrypoint")
}

group = "com.github.kusa233"
version = "1.0-SNAPSHOT"

repositories {
    mavenCentral()
}

val gdxVersion = "1.12.1"

dependencies {
    testImplementation(kotlin("test"))
    // Shared domain + protocol + Netty client, from the server project.
    implementation(project(":"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.0")
    implementation("io.netty:netty-handler:4.2.7.Final")
    implementation("io.netty:netty-transport:4.2.7.Final")
    implementation("io.netty:netty-codec:4.2.7.Final")
    implementation("com.badlogicgames.gdx:gdx:$gdxVersion")
    implementation("com.badlogicgames.gdx:gdx-backend-lwjgl3:$gdxVersion")
    implementation("com.badlogicgames.gdx:gdx-platform:$gdxVersion:natives-desktop")
}

kotlin {
    jvmToolchain(25)
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
}

// ---------------------------------------------------------------------------
// Shadow JAR: single launchable client fat JAR (java -jar TabletClient-all.jar)
// ---------------------------------------------------------------------------
tasks.shadowJar {
    archiveBaseName.set("TabletClient")
    archiveClassifier.set("all")

    manifest {
        attributes(
            "Main-Class" to "com.github.kusa233.tablet.Entrypoint",
            "Implementation-Title" to "Tablet Client",
            "Implementation-Version" to project.version,
            "Implementation-Vendor" to "com.github.kusa233",
            "Multi-Release" to true,
            // JVM options for the launcher: stack size for the UI/GL thread
            // and UTF-8 everywhere (file IO, filenames, console).
            "Launcher-JVM-Args" to "-Xss8m -Dfile.encoding=UTF-8 -Dsun.java2d.uiScale=1.0",
            "Specification-Title" to "Tablet — Acute & Critical Care Simulator",
        )
    }

    mergeServiceFiles()
    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA")
    exclude("META-INF/versions/9/module-info.class")
    exclude("module-info.class")
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}

tasks.jar {
    manifest {
        attributes(
            "Main-Class" to "com.github.kusa233.tablet.Entrypoint",
            "Implementation-Title" to "Tablet Client",
            "Implementation-Version" to project.version,
        )
    }
}
