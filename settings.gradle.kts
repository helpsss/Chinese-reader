pluginManagement { repositories { maven { url = uri("/home/hatch/workspace/readibu-clone/tools/local-maven") }; google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositories { maven { url = uri("/home/hatch/workspace/readibu-clone/tools/local-maven") }; google(); mavenCentral() } }
rootProject.name = "ChineseReader"
include(":app")
