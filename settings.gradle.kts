pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositories {
    // 分流，避免每个依赖都先到 Google 源空查一次
    google { content { includeGroupByRegex("androidx.*"); includeGroupByRegex("com\\.android.*"); includeGroupByRegex("com\\.google.*") } }
    mavenCentral()
} }
rootProject.name = "mySIM"
include(":app")
