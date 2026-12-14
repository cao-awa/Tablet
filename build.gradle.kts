plugins {
    kotlin("jvm") version "2.4.0"
    kotlin("plugin.serialization") version "2.4.0"
    application
    id("com.gradleup.shadow") version "9.0.0"
}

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
    // Scala physiology core (pure computation), consumed via the Java bridge.
    implementation(project(":physiology"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.0")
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
// Shadow JAR: single launchable fat JAR (java -jar Tablet-<version>-all.jar)
// ---------------------------------------------------------------------------
tasks.shadowJar {
    archiveBaseName.set("Tablet")
    archiveClassifier.set("all")

    // JVM launcher configuration baked into the JAR manifest.
    manifest {
        attributes(
            // Entry point (as requested): the Java launcher class.
            "Main-Class" to "com.github.kusa233.tablet.Entrypoint",
            "Implementation-Title" to "Tablet",
            "Implementation-Version" to project.version,
            "Implementation-Vendor" to "com.github.kusa233",
            // LWJGL 3 native extraction on first launch (reduces startup time).
            "Multi-Release" to true,
            // JVM options for the launcher: stack size for the UI/GL thread
            // and UTF-8 everywhere (file IO, filenames, console).
            "Launcher-JVM-Args" to "-Xss8m -Dfile.encoding=UTF-8 -Dsun.java2d.uiScale=1.0",
            // Application metadata (readable via getImplementationTitle etc).
            "Specification-Title" to "Tablet — Acute & Critical Care Simulator",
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
            "Main-Class" to "com.github.kusa233.tablet.Entrypoint",
            "Implementation-Title" to "Tablet",
            "Implementation-Version" to project.version,
        )
    }
}

tasks.test {
    useJUnitPlatform()
}
