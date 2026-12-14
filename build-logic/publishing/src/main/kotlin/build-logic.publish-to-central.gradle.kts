import buildparameters.signing.pgp.Enabled
import buildparameters.signing.pgp.Implementation
// POLAR DIFF
import buildlogic.isReleasePlatformInvocation
import com.github.vlsi.gradle.properties.dsl.props
// POLAR END
import com.github.vlsi.gradle.dsl.configureEach
import org.gradle.api.publish.internal.PublicationInternal
import com.github.vlsi.gradle.publishing.dsl.simplifyXml
import org.gradle.kotlin.dsl.support.serviceOf

plugins {
    id("java-library")
    id("maven-publish")
    id("signing")
    id("build-logic.build-params")
    id("build-logic.publish-to-tmp-maven-repo")
    id("com.github.vlsi.gradle-extensions")
    id("com.gradleup.nmcp")
}

// POLAR DIFF
// The internal release platform invokes fixed task names (assembleRelease, publishToSonatype, ...)
// and cannot be reconfigured, so those invocations are treated as a release build (same as -Prelease).
val isRelease = buildParameters.release || gradle.isReleasePlatformInvocation()
// POLAR END

if (!isRelease) {
    publishing {
        repositories {
            maven {
                name = "centralSnapshots"
                url = uri("https://central.sonatype.com/repository/maven-snapshots")
                credentials(PasswordCredentials::class)
            }
        }
    }
} else {
    if (buildParameters.signing.pgp.enabled == Enabled.AUTO) {
        signing {
            sign(publishing.publications)
            // POLAR DIFF
            // The internal release platform signs with the standard Gradle signing properties
            // (signing.keyId / signing.password / signing.secretKeyRingFile, e.g. provided in
            // ~/.gradle/gradle.properties) or the gpg command line tool (-PuseGpgCmd), matching
            // the POLARDB_14_STABLE setup. When those properties are present the signing plugin
            // configures itself from them, so no explicit key setup is needed here. The
            // SIGNING_PGP_* environment variables used by the GitHub release workflow are kept
            // as the fallback.
            val propertyBasedKey = project.hasProperty("signing.keyId") || project.hasProperty("signing.secretKeyRingFile")
            if (props.bool("useGpgCmd", default = false) || buildParameters.signing.pgp.implementation == Implementation.GPG_CLI) {
                useGpgCmd()
            } else if (!propertyBasedKey) {
                val pgpPrivateKey = System.getenv("SIGNING_PGP_PRIVATE_KEY")
                val pgpPassphrase = System.getenv("SIGNING_PGP_PASSPHRASE")
                val problems = project.serviceOf<Problems>()
                if (pgpPrivateKey.isNullOrBlank() || pgpPassphrase.isNullOrBlank()) {
                    throw problems.reporter.throwing(
                        IllegalArgumentException("PGP private key (SIGNING_PGP_PRIVATE_KEY) and passphrase (SIGNING_PGP_PASSPHRASE) must be set for signing the release artifacts"),
                        ProblemId.create(
                            "gpg_credentials_not_set",
                            "PGP private key (SIGNING_PGP_PRIVATE_KEY) and passphrase (SIGNING_PGP_PASSPHRASE) must be set for signing the release artifacts",
                            ProblemGroup.create("release_params", "Release parameters")
                        )
                    ) {
                        contextualLabel("Using in-memory PGP keys from the environment variables")
                        solution("Ensure SIGNING_PGP_PRIVATE_KEY and SIGNING_PGP_PASSPHRASE environment variables are set or use -Psigning.pgp.implementation=GPG_CLI to sign with gpg command line utility")
                        solution("Provide signing.keyId / signing.password / signing.secretKeyRingFile project properties or use -PuseGpgCmd to sign like the internal release platform")
                        solution("Disable signing with -Psigning.pgp.enabled=OFF")
                    }
                }
                useInMemoryPgpKeys(
                    pgpPrivateKey,
                    pgpPassphrase
                )
            }
            // POLAR END
        }
    }
}

// POLAR DIFF
// Sonatype Central Portal (https://central.sonatype.com) repository for the internal release
// platform, which invokes the io.github.gradle-nexus.publish-plugin style aliases registered
// in the root build (publishToSonatype / releaseSonatypeStagingRepository, ...).
// Legacy OSSRH (oss.sonatype.org) was sunset in June 2025; releases are deployed via the
// Central Portal OSSRH-compatible staging endpoint and moved into a Portal deployment by
// releaseSonatypeStagingRepository.
// Credentials follow the gradle-nexus/publish-plugin convention:
//   sonatypeUsername / sonatypePassword project properties
//   (~/.gradle/gradle.properties, -P options, or the
//   ORG_GRADLE_PROJECT_sonatypeUsername / ORG_GRADLE_PROJECT_sonatypePassword
//   environment variables); centralPortal* / CENTRAL_PORTAL_* kept as fallback.
// Publish with: ./gradlew publishToSonatype (treated as a release build)
fun sonatypeCredential(kind: String): String? =
    (project.findProperty("sonatype$kind") as? String)?.takeIf { it.isNotBlank() }
        ?: (project.findProperty("centralPortal$kind") as? String)?.takeIf { it.isNotBlank() }
        ?: System.getenv("CENTRAL_PORTAL_${kind.uppercase()}")?.takeIf { it.isNotBlank() }

publishing {
    repositories {
        maven {
            name = "central"
            url = uri(
                if (isRelease) {
                    "https://ossrh-staging-api.central.sonatype.com/service/local/staging/deploy/maven2/"
                } else {
                    "https://central.sonatype.com/repository/maven-snapshots/"
                }
            )
            credentials {
                username = sonatypeCredential("Username")
                password = sonatypeCredential("Password")
            }
        }
    }
}
// POLAR END

publishing {
    publications {
        // <editor-fold defaultstate="collapsed" desc="Override published artifacts (e.g. shaded instead of regular)">
        val extraMavenPublications by configurations.creating {
            isVisible = false
            isCanBeResolved = false
            isCanBeConsumed = false
        }
        afterEvaluate {
            named<MavenPublication>(project.name) {
                extraMavenPublications.outgoing.artifacts.apply {
                    val keys = mapTo(mutableSetOf()) {
                        it.classifier.orEmpty() to it.extension
                    }
                    artifacts.removeIf {
                        keys.contains(it.classifier.orEmpty() to it.extension)
                    }
                    forEach { artifact(it) }
                }
            }
        }
        // </editor-fold>
    }
    publications.configureEach<MavenPublication> {
        // Use the resolved versions in pom.xml
        // Gradle might have different resolution rules, so we set the versions
        // that were used in Gradle build/test.
        versionMapping {
            usage(Usage.JAVA_RUNTIME) {
                fromResolutionResult()
            }
            usage(Usage.JAVA_API) {
                fromResolutionOf("runtimeClasspath")
            }
        }
        pom {
            simplifyXml()
            // POLAR DIFF
            val repositoryUrl = "https://github.com/aliyun/polardb_for_jdbc"
            val organizationName = project.property("artifact.vendor") as String
            val vendorUrl = "https://www.alibabacloud.com"
            name.set(project.property("artifact.name") as String)
            description.set(project.property("artifact.description") as String)
            inceptionYear.set("1997")
            url.set(project.property("artifact.url") as String)
            // POLAR END
            licenses {
                license {
                    name.set("BSD-2-Clause")
                    url.set("https://jdbc.postgresql.org/about/license.html")
                    comments.set("BSD-2-Clause, copyright PostgreSQL Global Development Group")
                    distribution.set("repo")
                }
            }
            // POLAR DIFF
            organization {
                name.set(organizationName)
                url.set(vendorUrl)
            }
            developers {
                developer {
                    id.set("polardb")
                    name.set("PolarDB Development Team")
                    organization.set(organizationName)
                    organizationUrl.set(vendorUrl)
                }
            }
            issueManagement {
                system.set("GitHub issues")
                url.set("$repositoryUrl/issues")
            }
            scm {
                connection.set("scm:git:$repositoryUrl.git")
                developerConnection.set("scm:git:$repositoryUrl.git")
                url.set(repositoryUrl)
                tag.set("HEAD")
            }
            // POLAR END
        }
    }
}

val createReleaseBundle by tasks.registering(Sync::class) {
    description = "This task should be used by github actions to create release artifacts along with a slsa attestation"
    val releaseDir = layout.buildDirectory.dir("release")
    outputs.dir(releaseDir)

    into(releaseDir)
    rename("pom-default.xml", "${project.name}-${project.version}.pom")
    rename("module.json", "${project.name}-${project.version}.module")
}

publishing {
    publications.configureEach {
        (this as PublicationInternal<*>).allPublishableArtifacts {
            val publicationArtifact = this
            createReleaseBundle.configure {
                dependsOn(publicationArtifact)
                from(publicationArtifact.file)
            }
        }
    }
}

