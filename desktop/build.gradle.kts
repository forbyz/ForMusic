plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    application
}

val appVersionString = "2.1.0"

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    jvmToolchain(17)
}

application {
    mainClass.set("com.zukatune.desktop.DesktopMainKt")
}

dependencies {
    implementation(project(":core"))
    implementation(libs.sqlite.jdbc)
    implementation(libs.slf4j.nop)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

val generatedIconsDir = layout.buildDirectory.dir("generated-icons")
val jpackageInputDir = layout.buildDirectory.dir("jpackage-input")
val portableOutDir = layout.buildDirectory.dir("portable")

val generateAppIcon by tasks.registering(JavaExec::class) {
    dependsOn(tasks.named("compileKotlin"))
    group = "distribution"
    description = "Generates Windows multi-resolution .ico and .png app icons."
    classpath = files(
        sourceSets.main.get().output.classesDirs,
        configurations.runtimeClasspath.get()
    )
    mainClass.set("com.zukatune.desktop.IconExportMain")
    val icoFile = generatedIconsDir.map { it.file("zukatune.ico") }
    val pngFile = generatedIconsDir.map { it.file("icon.png") }
    outputs.files(icoFile, pngFile)
    doFirst {
        generatedIconsDir.get().asFile.mkdirs()
    }
    args(icoFile.get().asFile.absolutePath, pngFile.get().asFile.absolutePath)
}

val prepareJpackageInput by tasks.registering(Sync::class) {
    dependsOn(tasks.named("jar"))
    from(tasks.named("jar"))
    from(configurations.runtimeClasspath)
    into(jpackageInputDir)
}

val packagePortable by tasks.registering {
    dependsOn(prepareJpackageInput, generateAppIcon)
    group = "distribution"
    description = "Packages a self-contained portable Windows x64 ZukaTune.exe app-image using jpackage."

    val targetAppDir = portableOutDir.map { it.dir("ZukaTune") }
    inputs.dir(jpackageInputDir)
    inputs.file(generatedIconsDir.map { it.file("zukatune.ico") })
    inputs.file(project.file("README-PORTABLE.txt"))
    outputs.dir(targetAppDir)

    doLast {
        val jpackageExe = File(System.getProperty("java.home"), "bin/jpackage.exe")
        if (!jpackageExe.isFile) {
            throw GradleException("jpackage.exe not found at ${jpackageExe.absolutePath}")
        }

        val destRoot = portableOutDir.get().asFile
        val appDir = targetAppDir.get().asFile
        if (appDir.exists()) {
            appDir.deleteRecursively()
        }
        destRoot.mkdirs()

        val mainJarName = tasks.named<Jar>("jar").get().archiveFile.get().asFile.name
        val icoPath = generatedIconsDir.get().file("zukatune.ico").asFile.absolutePath
        val inputPath = jpackageInputDir.get().asFile.absolutePath

        val exitCode = exec {
            commandLine(
                jpackageExe.absolutePath,
                "--type", "app-image",
                "--name", "ZukaTune",
                "--app-version", appVersionString,
                "--vendor", "Forby Zuka",
                "--description", "ZukaTune - Portable YouTube Music Player",
                "--icon", icoPath,
                "--input", inputPath,
                "--main-jar", mainJarName,
                "--main-class", "com.zukatune.desktop.DesktopMainKt",
                "--dest", destRoot.absolutePath,
                "--java-options", "-Dfile.encoding=UTF-8",
                "--java-options", "-Xmx512m",
                "--add-modules",
                "java.base,java.desktop,java.logging,java.management,java.naming,java.net.http,java.scripting,java.sql,java.xml,jdk.charsets,jdk.crypto.cryptoki,jdk.crypto.ec,jdk.httpserver,jdk.unsupported"
            )
        }.exitValue
        if (exitCode != 0) {
            throw GradleException("jpackage failed with exit code $exitCode")
        }

        val readmeSrc = project.file("README-PORTABLE.txt")
        if (readmeSrc.isFile) {
            readmeSrc.copyTo(File(appDir, "README-PORTABLE.txt"), overwrite = true)
        }
    }
}

val zipPortable by tasks.registering(Zip::class) {
    dependsOn(packagePortable)
    group = "distribution"
    description = "Creates the final portable Windows x64 ZIP archive in /release."
    from(portableOutDir.map { it.dir("ZukaTune") }) {
        into("ZukaTune-v$appVersionString-portable")
    }
    destinationDirectory.set(rootProject.layout.projectDirectory.dir("release"))
    archiveFileName.set("ZukaTune-v$appVersionString-win-x64-portable.zip")
}
