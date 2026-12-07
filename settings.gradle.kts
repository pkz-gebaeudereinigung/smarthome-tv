pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositories { google(); mavenCentral() } }
rootProject.name = "SmartHomeTV"
include(":app")
if (providers.gradleProperty("fixtureBrowser").isPresent) include(":qa-browser")
