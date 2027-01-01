// The shkriuss.app Gradle build. See docs/development/build.md.
//
// Repositories: Google's Maven repository and Maven Central only.
// Modules may not declare their own repositories.

pluginManagement {
    includeBuild("build-logic")
    repositories {
        google {
            content {
                includeGroupByRegex("androidx(\\..*)?")
                includeGroupByRegex("com\\.android(\\..*)?")
                includeGroupByRegex("com\\.google(\\..*)?")
            }
        }
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        google {
            content {
                includeGroupByRegex("androidx(\\..*)?")
                includeGroupByRegex("com\\.android(\\..*)?")
                includeGroupByRegex("com\\.google(\\..*)?")
            }
        }
        mavenCentral()
    }
}

rootProject.name = "shkriuss"

include(":core:design")
include(":core:data")
include(":core:crypto")
include(":core:backup")
include(":core:notify")
include(":core:security")
include(":core:testing")
include(":core:sync-client")
include(":core:money")
include(":core:photos")
include(":feature:water")
include(":feature:reminders")
include(":feature:tasks")
include(":feature:notes")
include(":feature:sync")
include(":feature:budget")
include(":feature:meals")
include(":feature:calendar")
include(":feature:trades")
include(":feature:shelf")
include(":feature:repairs")
include(":feature:drive")
include(":feature:photos")
include(":app:catalog")
include(":app:water")
include(":app:reminders")
include(":app:tasks")
include(":app:notes")
include(":app:sync")
include(":app:budget")
include(":app:meals")
include(":app:calendar")
include(":app:trades")
include(":app:shelf")
include(":app:repairs")
include(":app:drive")
include(":app:photos")
