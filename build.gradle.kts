plugins {
    id("java")
    id("org.jetbrains.intellij.platform") version "2.20.1"
}

group = "io.github.pdkst"
version = "1.5.3"

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

// 目标平台：IntelliJ IDEA 2026.3（最新稳定版，build 263）
// Java 工具链与平台要求保持一致：2026.2+ 需要 Java 25
java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

dependencies {
    intellijPlatform {
        // 2025.3+ 起 IDEA Community 已统一为 intellijIdea 产物
        intellijIdea("2026.3")
        bundledPlugin("com.intellij.java")
    }

    implementation("org.apache.commons:commons-lang3:3.18.0")
    compileOnly("org.projectlombok:lombok:1.18.48")
    annotationProcessor("org.projectlombok:lombok:1.18.48")
}

intellijPlatform {
    pluginConfiguration {
        version = project.version.toString()
        ideaVersion {
            // 兼容范围：从 2022.1（221）到 2026.3（263.*）
            sinceBuild = "221"
            untilBuild = "263.*"
        }
    }
}
tasks {
    withType<JavaCompile> {
        options.encoding = "UTF-8"
        // 目标 Java 21 以兼容 2024.2+ 的旧 IDE（平台本身用 Java 25 运行）
        options.release.set(21)
        options.compilerArgs.add("-Xlint:deprecation")
    }

    runIde {
        // 禁用插件验证器下载
        jvmArgs("-Dide.plugins.snapshot.on.unload.fail=false")
    }

    publishPlugin {
        // 发布 token 从本机 ~/.gradle/gradle.properties 的 intellijPlatformPublishingToken
        // 或环境变量 PUBLISH_TOKEN 读取，不写入仓库。
        token.set(
            providers.gradleProperty("intellijPlatformPublishingToken")
                .orElse(providers.environmentVariable("PUBLISH_TOKEN"))
        )
    }
}
