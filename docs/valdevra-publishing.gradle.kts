// Reference Maven Central / GitHub Packages publishing blueprint for Valdevra Android Studio SDK.
// Apply this in standalone SDK library modules when publishing outside AIBuilder Pro.
// NOTE: This file is documentation/reference only and is not applied to the host app build.

/*
plugins {
    id("com.android.library")
    id("maven-publish")
    id("signing")
}

group = "com.valdevra.sdk"
version = "1.0.0"

android {
    publishing {
        singleVariant("release") {
            withSourcesJar()
            withJavadocJar()
        }
    }
}

afterEvaluate {
    publishing {
        publications {
            register<MavenPublication>("release") {
                from(components["release"])
                groupId = "com.valdevra.sdk"
                artifactId = project.name
                version = "1.0.0"

                pom {
                    name.set("Valdevra Android Studio SDK - ${project.name}")
                    description.set("Native Kotlin AI agents, orchestration, workflows, memory, security, and observability for Android.")
                    url.set("https://github.com/valdevra/android-studio-sdk")
                    licenses {
                        license {
                            name.set("Apache-2.0")
                            url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                        }
                    }
                    scm {
                        url.set("https://github.com/valdevra/android-studio-sdk")
                    }
                }
            }
        }
        repositories {
            maven {
                name = "GitHubPackages"
                url = uri("https://maven.pkg.github.com/valdevra/android-studio-sdk")
                credentials {
                    username = System.getenv("GITHUB_ACTOR")
                    password = System.getenv("GITHUB_TOKEN")
                }
            }
        }
    }

    signing {
        val signingKey = System.getenv("GPG_SIGNING_KEY")
        val signingPassword = System.getenv("GPG_SIGNING_PASSWORD")
        if (!signingKey.isNullOrBlank() && !signingPassword.isNullOrBlank()) {
            useInMemoryPgpKeys(signingKey, signingPassword)
            sign(publishing.publications["release"])
        }
    }
}
*/
