import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.jvm") version "2.4.20"
    `java-library`
    `maven-publish`
    signing
}

repositories {
    mavenCentral()
}

dependencies {
    implementation("com.google.code.gson:gson:2.13.2")
    implementation("net.java.dev.jna:jna:5.17.0")

    testImplementation("org.junit.jupiter:junit-jupiter:5.13.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

java {
    withSourcesJar()
    toolchain.languageVersion = JavaLanguageVersion.of(21)
}

tasks.withType<JavaCompile>().configureEach { options.release = 16 }

kotlin.compilerOptions.jvmTarget = JvmTarget.JVM_16

tasks.test { useJUnitPlatform() }

publishing {
    repositories {
        listOf("releases", "snapshots").forEach { type ->
            maven {
                name = type
                url = uri("https://repo.polyfrost.org/$type")
                credentials {
                    username = providers.gradleProperty("polyfrostRepoUsername").orNull
                    password = providers.gradleProperty("polyfrostRepoToken").orNull
                }
                authentication { create<BasicAuthentication>("basic") }
            }
        }
    }

    publications.create<MavenPublication>("maven") {
        from(components["java"])
        pom {
            name = "MediaSession"
            description = "Reads the system's currently playing media and fetches synced lyrics"
            licenses { license { name = "Apache-2.0"; url = "https://www.apache.org/licenses/LICENSE-2.0.txt" } }
        }
    }
}

signing {
    isRequired = providers.gradleProperty("signing.keyId").isPresent
    if (isRequired) sign(publishing.publications["maven"])
}
