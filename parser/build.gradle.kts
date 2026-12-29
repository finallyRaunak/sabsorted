// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    `java-library`
    `java-test-fixtures`
    alias(libs.plugins.ktlint)
    alias(libs.plugins.detekt)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

// Messages kept back to measure the sorting rules. Main and test code cannot see them.
val heldOut: SourceSet by sourceSets.creating

ktlint {
    version.set(libs.versions.ktlint.get())
}

detekt {
    buildUponDefaultConfig = true
    config.setFrom(rootProject.file("config/detekt/detekt.yml"))
    source.setFrom("src")
}

tasks.test {
    useJUnitPlatform()
    // Shows a failure's message, such as the number of a wrong line in a brand file.
    testLogging { exceptionFormat = TestExceptionFormat.FULL }
}

tasks.register<Test>("heldOutTest") {
    group = "verification"
    description = "Runs the tests of the held-out message set."
    testClassesDirs = heldOut.output.classesDirs
    classpath = heldOut.runtimeClasspath
    useJUnitPlatform()
}

dependencies {
    "heldOutImplementation"(testFixtures(project))
    "heldOutImplementation"(platform(libs.junit.jupiter.bom))
    "heldOutImplementation"(libs.junit.jupiter)
    "heldOutRuntimeOnly"(libs.junit.platform.launcher)

    testImplementation(platform(libs.junit.jupiter.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}
