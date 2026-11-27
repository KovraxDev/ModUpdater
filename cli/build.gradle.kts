plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(project(":core"))
    runtimeOnly(libs.slf4j.nop) // Ktor logs through SLF4J; silence its "no provider" warning
}

application {
    mainClass = "dev.kovrax.modupdater.cli.MainKt"
    applicationName = "modupdater"
}

// `./gradlew :cli:run --args="check 1"` — keep the console usable for the output.
tasks.named<JavaExec>("run") {
    standardInput = System.`in`
}
