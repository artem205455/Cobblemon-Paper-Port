import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import java.time.Duration

plugins {
    kotlin("jvm") version "2.2.20" apply false
    id("com.gradleup.shadow") version "9.2.2" apply false
}

allprojects {
    group = "com.cobblemon.paper"
    version = "0.1.0-SNAPSHOT"

    repositories {
        mavenCentral()
    }
}

subprojects {
    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
        // Fail a stuck test instead of leaving CI running for an hour. The
        // Showdown battle tests boot GraalJS and can take minutes on a cold
        // runner; 15 minutes leaves room for that while still exposing a hang.
        systemProperty("junit.jupiter.execution.timeout.default", "180 s")
        timeout.set(Duration.ofMinutes(15))
        testLogging {
            events("started", "passed", "failed", "skipped")
            exceptionFormat = TestExceptionFormat.FULL
        }
    }
    tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
        compilerOptions.jvmTarget.set(JvmTarget.JVM_21)
    }
    tasks.withType<JavaCompile>().configureEach {
        options.release.set(21)
    }
}
