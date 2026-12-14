plugins {
    kotlin("jvm") version "2.4.0"
    kotlin("plugin.serialization") version "2.4.0"
    application
    id("com.gradleup.shadow") version "9.0.0"
}

// The main (root) project is the SIMULATION SERVER + shared domain: the
// physiology bridge, patient management, persistence and the Netty network
// layer. No libGDX here — the game client lives in the :client module, which
// depends on this project.
application {
    mainClass.set("com.github.kusa233.tablet.server.ServerEntrypoint")
}

group = "com.github.kusa233"
version = "1.0-SNAPSHOT"

repositories {
    mavenCentral()
}

dependencies {
    testImplementation(kotlin("test"))
    // Scala physiology core (pure computation), consumed via the Java bridge.
    implementation(project(":physiology"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.0")
    // Network transport: the simulation runs in a standalone Netty server
    // process; the game client talks to it over TCP.
    implementation("io.netty:netty-handler:4.2.7.Final")
    implementation("io.netty:netty-transport:4.2.7.Final")
    implementation("io.netty:netty-codec:4.2.7.Final")
}

kotlin {
    jvmToolchain(25)
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
}

// ---------------------------------------------------------------------------
// Shadow JAR: single launchable server fat JAR (java -jar Tablet-server-all.jar)
// ---------------------------------------------------------------------------
tasks.shadowJar {
    archiveBaseName.set("TabletServer")
    archiveClassifier.set("all")

    // JVM launcher configuration baked into the JAR manifest.
    manifest {
        attributes(
            // Entry point: the standalone simulation server launcher.
            "Main-Class" to "com.github.kusa233.tablet.server.ServerEntrypoint",
            "Implementation-Title" to "Tablet Server",
            "Implementation-Version" to project.version,
            "Implementation-Vendor" to "com.github.kusa233",
            "Multi-Release" to true,
            // UTF-8 everywhere (file IO, filenames, console).
            "Launcher-JVM-Args" to "-Dfile.encoding=UTF-8",
            "Specification-Title" to "Tablet — Simulation Server",
        )
    }

    // Merge service descriptor files (duplicate strategy per file pattern).
    mergeServiceFiles()

    // BouncyCastle/Scala/Kotlin module-info and signatures must not be
    // merged blindly; exclude the ones that break the fat JAR.
    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA")
    exclude("META-INF/versions/9/module-info.class")
    exclude("module-info.class")

    // Scala signatures (*.sig) collide across module versions; keep first.
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}

// Application run/task manifest stays consistent with the shadow JAR.
tasks.jar {
    manifest {
        attributes(
            "Main-Class" to "com.github.kusa233.tablet.server.ServerEntrypoint",
            "Implementation-Title" to "Tablet Server",
            "Implementation-Version" to project.version,
        )
    }
}
