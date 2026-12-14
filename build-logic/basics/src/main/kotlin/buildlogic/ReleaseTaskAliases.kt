// POLAR DIFF
/* See the LICENSE file in the project root for more information. */
package buildlogic

import org.gradle.api.invocation.Gradle

/**
 * The internal release platform invokes the Android-style "assembleRelease" and the
 * io.github.gradle-nexus.publish-plugin style tasks below, and cannot be reconfigured.
 * Such invocations are treated as release builds (same as -Prelease), so the produced
 * artifacts have no -SNAPSHOT suffix and the release publishing flow is used.
 *
 * The detection is based on the requested task names because the build parameters are
 * read via providers.gradleProperty, which does not see extra properties injected from
 * settings.gradle.kts (the approach used on the POLARDB_14_STABLE branch).
 */
val releaseTaskAliases = setOf(
    "assembleRelease",
    "publishToSonatype",
    "closeSonatypeStagingRepository",
    "findSonatypeStagingRepository",
    "releaseSonatypeStagingRepository"
)

/** Detects the release-platform invocations from the requested task names. */
fun Gradle.isReleasePlatformInvocation(): Boolean =
    startParameter.taskNames.any { name -> releaseTaskAliases.any { name == it || name.endsWith(":$it") } }
// POLAR END