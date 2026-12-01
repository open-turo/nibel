import com.turo.nibel.buildtools.NibelConventionPlugin
import com.turo.nibel.buildtools.libs
import com.turo.nibel.buildtools.mavenPublishing
import org.gradle.api.Project

class NibelMavenPublishPlugin : NibelConventionPlugin({
    with(pluginManager) {
        apply(libs.plugins.vanniktech.maven.publish.get().pluginId)
    }

    mavenPublishing {
        val version: String by properties
        coordinates(
            groupId = NibelMetadata.ARTIFACT_GROUP,
            artifactId = project.name,
            version = publishedVersion(version)
        )

        pom {
            name.set("Nibel")
            description.set("Type-safe navigation library for seamless adoption of Jetpack Compose in fragment-based Android apps.")
            inceptionYear.set("2023")
            url.set("https://github.com/open-turo/nibel")
            licenses {
                license {
                    name.set("The MIT License")
                    url.set("https://opensource.org/license/mit/")
                    distribution.set("https://opensource.org/license/mit/")
                }
            }
            developers {
                developer {
                    id.set("openturo")
                    name.set("Turo Open Source")
                    url.set("https://github.com/open-turo")
                }
            }
            scm {
                url.set("https://github.com/open-turo/nibel")
                connection.set("scm:git:git://github.com/open-turo/nibel.git")
                developerConnection.set("scm:git:ssh://git@github.com/open-turo/nibel.git")
            }
        }

        // Maven Central is only set up when asked for, by the release workflow's "Publish to
        // Maven Central" job and the prerelease workflow. Otherwise `publish`, which
        // semantic-release runs for releases, would upload to Central too.
        if (project.booleanProperty("nibelPublishToMavenCentral")) {
            // SonatypeHost was removed in vanniktech 0.34.0; Central Portal is now the only
            // supported host. A -SNAPSHOT version goes to the Central Portal snapshot repository
            // instead of being released. mavenCentralAutomaticPublishing in gradle.properties
            // (true) releases any other version once it's uploaded.
            publishToMavenCentral(automaticRelease = project.booleanProperty("mavenCentralAutomaticPublishing"))
        }
        val signingKey = project.findProperty("signingInMemoryKey") as String?
        if (!signingKey.isNullOrBlank()) {
            signAllPublications()
        }
    }
})

private fun Project.booleanProperty(name: String): Boolean =
    (findProperty(name) as String?)?.toBoolean() ?: false

/**
 * Prerelease versions, such as `3.2.0-pr-77.240.1.1`, are published as snapshots
 * (`3.2.0-pr-77.240.1.1-SNAPSHOT`). Snapshots stay out of Maven Central's releases: they go to the
 * Central Portal snapshot repository, which removes them after a while. Only the coordinates
 * change. The project version stays as semantic-release wrote it, because semantic-release checks
 * it.
 */
private fun publishedVersion(version: String): String =
    if (version.contains('-') && !version.endsWith("-SNAPSHOT")) "$version-SNAPSHOT" else version
