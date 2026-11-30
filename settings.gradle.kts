rootProject.name = "auto-complete-log"

pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

plugins {
    // 自动下载/发现 JDK 工具链（本机无 JDK 25 时使用）
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
