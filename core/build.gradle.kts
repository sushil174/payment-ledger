plugins {
    java
    id("com.diffplug.spotless") version "8.12.0"
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

repositories {
    mavenCentral()
}

dependencies {
    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation("org.assertj:assertj-core:3.27.7")
    testImplementation("net.jqwik:jqwik:1.10.2")
}

tasks.test {
    useJUnitPlatform()
    testLogging {
        events("passed", "failed", "skipped")
    }
}

// Formatting: `./gradlew spotlessApply` fixes it; `./gradlew check` (and so `build`) fails if code is unformatted.
spotless {
    java {
        palantirJavaFormat("2.103.0")
        removeUnusedImports()
    }
}
