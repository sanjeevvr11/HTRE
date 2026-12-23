plugins {
    application
}

group = "htre"
version = "0.1.0"

repositories {
    mavenCentral()
}

dependencies {
    implementation("it.unimi.dsi:fastutil:8.5.19")
    implementation("io.javalin:javalin:7.3.0")
    implementation("org.slf4j:slf4j-nop:2.0.20")
    implementation("com.fasterxml.jackson.dataformat:jackson-dataformat-yaml:2.23.1")

    testImplementation(platform("org.junit:junit-bom:5.14.5"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation("org.assertj:assertj-core:3.27.7")
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

application {
    mainClass = "htre.cli.Main"
}

// Paths such as data/raw are relative to the repo root, also under "./gradlew run".
tasks.named<JavaExec>("run") {
    workingDir = rootDir.parentFile
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.compilerArgs.add("-Xlint:all")
}

// The version lives only here; Main reads it from this resource.
tasks.processResources {
    val props = mapOf("version" to project.version.toString())
    inputs.properties(props)
    filesMatching("htre/version.properties") { expand(props) }
}

tasks.test {
    useJUnitPlatform()
    // A key on this machine must not make the tests call the real Gemini.
    environment.remove("GEMINI_API_KEY")
    // Tests read these from the repo root, so a change there must run them again.
    inputs.dir("../testdata/mini_tables")
    inputs.dir("../config")
    inputs.dir("../ui")
    testLogging { events("passed", "skipped", "failed") }
}
