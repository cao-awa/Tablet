plugins {
    `java-library`
    scala
}

group = "com.github.kusa233"
version = "1.0-SNAPSHOT"

repositories {
    mavenCentral()
}

// The physiology core is a pure computation library: Scala + JDK only,
// no game or UI dependencies. It is consumed by the main game project
// through the Java bridge layer. scala-library must be an `api` dependency
// so the Java bridge (separate compilation unit) can access Scala case
// classes (they extend scala.Product).
dependencies {
    api("org.scala-lang:scala-library:2.13.14")
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(25))
    }
}

tasks.withType<ScalaCompile>().configureEach {
    scalaCompileOptions.additionalParameters = listOf("-encoding", "UTF-8", "-release", "21")
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(21)
}
