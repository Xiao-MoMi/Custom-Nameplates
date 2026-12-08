import org.gradle.kotlin.dsl.assign
import org.gradle.kotlin.dsl.register
import xyz.jpenilla.runpaper.task.RunServer

plugins {
    id("xyz.jpenilla.run-paper") version "3.1.0"
}

repositories {
    maven("https://repo.extendedclip.com/content/repositories/placeholderapi/") // papi
    maven("https://libraries.minecraft.net") // brigadier
    maven("https://jitpack.io/")
    maven("https://repo.papermc.io/repository/maven-public/") // paper
    maven("https://s01.oss.sonatype.org/content/repositories/snapshots/")
    maven("https://hub.spigotmc.org/nexus/content/repositories/snapshots/") // spigot
    maven("https://repo.momirealms.net/releases/")
}

dependencies {
    implementation(project(":api")) {
        exclude("dev.dejvokep", "boosted-yaml")
    }
    implementation(project(":backend"))
    implementation(project(":platforms:bukkit:compatibility"))

    compileOnly("dev.folia:folia-api:${rootProject.properties["paper_version"]}-R0.1-SNAPSHOT")
    compileOnly("me.clip:placeholderapi:${rootProject.properties["placeholder_api_version"]}")
    compileOnly("com.mojang:datafixerupper:10.0.21")
    compileOnly("com.mojang:brigadier:${rootProject.properties["mojang_brigadier_version"]}")

    // YAML
    compileOnly(files(rootProject.file("api/libs/boosted-yaml-${rootProject.properties["boosted_yaml_version"]}.jar")))

    // Adventure
    implementation("net.kyori:adventure-api:${rootProject.properties["adventure_bundle_version"]}")
    implementation("net.kyori:adventure-text-minimessage:${rootProject.properties["adventure_bundle_version"]}")
    implementation("net.kyori:adventure-text-serializer-gson:${rootProject.properties["adventure_bundle_version"]}") {
        exclude("com.google.code.gson", "gson")
    }
    implementation("net.kyori:adventure-text-serializer-json-legacy-impl:${rootProject.properties["adventure_bundle_version"]}")
    implementation("net.kyori:adventure-text-serializer-legacy:${project.properties["adventure_bundle_version"]}")

    implementation("net.momirealms:sparrow-reflection:0.34")
    implementation("net.momirealms:sparrow-nbt:0.26")
    implementation("net.momirealms:sparrow-nbt-codec:0.26")
    implementation("net.momirealms:sparrow-nbt-legacy-codec:0.26")
    implementation("net.momirealms:sparrow-nbt-parser:0.26")

    // BStats
    compileOnly("org.bstats:bstats-bukkit:${rootProject.properties["bstats_version"]}")

    // Cloud
    compileOnly("org.incendo:cloud-core:${rootProject.properties["cloud_core_version"]}")
    compileOnly("org.incendo:cloud-minecraft-extras:${rootProject.properties["cloud_minecraft_extras_version"]}")
    compileOnly("org.incendo:cloud-paper:${rootProject.properties["cloud_paper_version"]}")
    // Netty
    compileOnly("io.netty:netty-all:${rootProject.properties["netty_version"]}")
}

tasks {
    shadowJar {
        archiveFileName = "CustomNameplates-Bukkit-${rootProject.properties["project_version"]}.jar"
        destinationDirectory.set(file("$rootDir/target"))
        relocate("net.kyori", "net.momirealms.customnameplates.libraries")
        relocate("org.incendo", "net.momirealms.customnameplates.libraries")
        relocate("dev.dejvokep", "net.momirealms.customnameplates.libraries")
        relocate("net.bytebuddy", "net.momirealms.customnameplates.libraries.bytebuddy")
        relocate("org.apache.commons.pool2", "net.momirealms.customnameplates.libraries.commonspool2")
        relocate("org.apache.commons.io", "net.momirealms.customnameplates.libraries.commons.io")
        relocate("com.mysql", "net.momirealms.customnameplates.libraries.mysql")
        relocate("org.mariadb", "net.momirealms.customnameplates.libraries.mariadb")
        relocate("com.zaxxer.hikari", "net.momirealms.customnameplates.libraries.hikari")
        relocate("com.mongodb", "net.momirealms.customnameplates.libraries.mongodb")
        relocate("org.bson", "net.momirealms.customnameplates.libraries.bson")
        relocate("org.bstats", "net.momirealms.customnameplates.libraries.bstats")
        relocate("com.github.benmanes.caffeine", "net.momirealms.customnameplates.libraries.caffeine")
        relocate("net.objecthunter.exp4j", "net.momirealms.customnameplates.libraries.exp4j")
        relocate("redis.clients.jedis", "net.momirealms.customnameplates.libraries.jedis")
        relocate("net.momirealms.sparrow.reflection", "net.momirealms.customnameplates.libraries.reflection")
        relocate("net.momirealms.sparrow.nbt", "net.momirealms.customnameplates.libraries.nbt")
    }
}

artifacts {
    archives(tasks.shadowJar)
}

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
    options.release.set(21)
    dependsOn(tasks.clean)
}

tasks.register("run-paper", RunServer::class) {
    group = "run paper"
    workingDir("run")
    pluginJars.from(tasks.shadowJar.flatMap { it.archiveFile })
    minecraftVersion("1.21.11")
    javaLauncher = javaToolchains.launcherFor {
        vendor = JvmVendorSpec.JETBRAINS
        languageVersion = JavaLanguageVersion.of(21)
    }
    jvmArgs("-Dsun.stdout.encoding=UTF-8")
    jvmArgs("-Dsun.stderr.encoding=UTF-8")
    jvmArgs("-Ddisable.watchdog=true")
    jvmArgs("-Xlog:redefine+class*=info")
    jvmArgs("-XX:+AllowEnhancedClassRedefinition")
}
