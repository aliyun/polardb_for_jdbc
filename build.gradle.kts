/*
 * Copyright (c) 2019, PostgreSQL Global Development Group
 * See the LICENSE file in the project root for more information.
 */

// POLAR DIFF
import buildlogic.isReleasePlatformInvocation
// POLAR END

plugins {
    id("build-logic.repositories")
    id("build-logic.build-params")
    id("build-logic.root-build")
    id("org.nosphere.gradle.github.actions")
    // IDE configuration
    id("com.github.vlsi.ide")
    // Release
    id("com.github.vlsi.gradle-extensions")
    id("jacoco")
}

buildscript {
    configurations.classpath {
        exclude("xerces")
    }
}

ide {
    // TODO: set copyright to PostgreSQL Global Development Group
    // POLAR DIFF
    ideaInstructionsUri =
        uri("https://github.com/aliyun/polardb_for_jdbc")
    // POLAR END
    doNotDetectFrameworks("android", "jruby")
}

val String.v: String get() = rootProject.extra["$this.version"] as String

// POLAR DIFF
// The internal release platform invokes fixed task names (assembleRelease, publishToSonatype, ...)
// and cannot be reconfigured, so those invocations are treated as a release build (same as -Prelease).
val isReleaseVersion = buildParameters.release || gradle.isReleasePlatformInvocation()
// POLAR END

val buildVersion = "pgjdbc".v + if (isReleaseVersion) "" else "-SNAPSHOT"

println("Building pgjdbc $buildVersion")

dependencies {
    // nmcpAggregation declares the list of projects should be published to Central Portal
    // Currently we publish a single project only, however, if we add more, we need to add them here
    // as well.
    // POLAR DIFF
    nmcpAggregation(projects.polardboForCdc)
    // POLAR END
}

// POLAR DIFF
// Aliases for the internal release platform which invokes the Android-style
// "./gradlew assembleRelease" and the io.github.gradle-nexus.publish-plugin style commands
//   ./gradlew publishToSonatype closeSonatypeStagingRepository
//   ./gradlew findSonatypeStagingRepository releaseSonatypeStagingRepository
// and cannot be reconfigured on the platform side. That plugin itself is not applied here
// (the nmcp plugin covers the GitHub release flow instead), so equivalent tasks are
// registered manually on top of the Central Portal OSSRH-compatible API
// (https://ossrh-staging-api.central.sonatype.com), mirroring POLARDB_14_STABLE:
// - assembleRelease: builds all driver artifacts (jar, osgi jar, sources, javadoc, ...)
// - publishToSonatype: publishes all publications to the Central staging endpoint
//   (same as publishAllPublicationsToCentralRepository)
// - closeSonatypeStagingRepository: no-op; with the Portal compatibility API the
//   validation ("close") happens after the deployment upload performed by release
// - findSonatypeStagingRepository: lists the open staging repositories of the
//   com.aliyun namespace
// - releaseSonatypeStagingRepository: moves the staged artifacts into a Central
//   Portal deployment with publishing_type=automatic, i.e. they are validated and
//   published to Maven Central without further manual confirmation
// Note: these invocations are treated as a release build (see isReleaseVersion above).
tasks.register("assembleRelease") {
    group = LifecycleBasePlugin.BUILD_GROUP
    description = "Alias of :polardbo-for-cdc:assemble for the internal release platform"
    dependsOn(":polardbo-for-cdc:assemble")
    // Build the full published artifact set (osgi jar, source distribution, karaf features,
    // signatures) and stage it under pgjdbc/build/local-maven-repo, like POLARDB_14_STABLE does.
    dependsOn(":polardbo-for-cdc:publishAllPublicationsToTmp-mavenRepository")
}

fun stringProp(propName: String, envName: String): String? =
    (project.findProperty(propName) as? String)?.takeIf { it.isNotBlank() }
        ?: System.getenv(envName)?.takeIf { it.isNotBlank() }

// Central credential lookup following the gradle-nexus/publish-plugin convention
// (https://github.com/gradle-nexus/publish-plugin): for a repository named "sonatype"
// the credentials default to the sonatypeUsername/sonatypePassword project properties,
// which can be provided in ~/.gradle/gradle.properties or injected as the
// ORG_GRADLE_PROJECT_sonatypeUsername / ORG_GRADLE_PROJECT_sonatypePassword
// environment variables. The legacy centralPortal* properties and CENTRAL_PORTAL_*
// environment variables are kept as fallback for existing setups.
fun sonatypeCredential(kind: String): String? =
    (project.findProperty("sonatype$kind") as? String)?.takeIf { it.isNotBlank() }
        ?: stringProp("centralPortal$kind", "CENTRAL_PORTAL_${kind.uppercase()}")

fun centralStagingApi(method: String, path: String): String {
    val username = sonatypeCredential("Username")
        ?: throw GradleException(
            "Central credentials missing: set the sonatypeUsername project property " +
                "(e.g. via the ORG_GRADLE_PROJECT_sonatypeUsername environment variable)"
        )
    val password = sonatypeCredential("Password")
        ?: throw GradleException(
            "Central credentials missing: set the sonatypePassword project property " +
                "(e.g. via the ORG_GRADLE_PROJECT_sonatypePassword environment variable)"
        )
    val token = java.util.Base64.getEncoder()
        .encodeToString("$username:$password".toByteArray(Charsets.UTF_8))
    val connection = java.net.URL("https://ossrh-staging-api.central.sonatype.com$path")
        .openConnection() as java.net.HttpURLConnection
    connection.requestMethod = method
    connection.setRequestProperty("Authorization", "Bearer $token")
    val responseCode = connection.responseCode
    val body = (if (responseCode in 200..299) connection.inputStream else connection.errorStream)
        ?.readBytes()?.toString(Charsets.UTF_8).orEmpty()
    if (responseCode !in 200..299) {
        throw GradleException("Central staging API $method $path failed: HTTP $responseCode $body")
    }
    return body
}

tasks.register("publishToSonatype") {
    group = "publishing"
    description = "Alias: publishes all publications to the Central repository"
    dependsOn(
        allprojects.map { p ->
            p.tasks.matching { it.name == "publishAllPublicationsToCentralRepository" }
        }
    )
}
tasks.register("closeSonatypeStagingRepository") {
    group = "publishing"
    description = "Alias: no-op, Central Portal validates the deployment after release uploads it"
    mustRunAfter("publishToSonatype")
    onlyIf { isReleaseVersion }
    doLast {
        println(
            "Nothing to close: with the Central Portal OSSRH-compatible flow the staged " +
                "artifacts are validated after releaseSonatypeStagingRepository uploads the deployment."
        )
    }
}
tasks.register("findSonatypeStagingRepository") {
    group = "publishing"
    description = "Alias: lists all Central staging repositories of the account"
    mustRunAfter("publishToSonatype", "closeSonatypeStagingRepository")
    onlyIf { isReleaseVersion }
    doLast {
        // No profile_id filter and ip=any: the staging repositories are keyed by the
        // account's verified namespace (com.aliyun, not the full groupId) and by the
        // IP of the machine that deployed, so any guessed filter may miss them.
        val body = centralStagingApi("GET", "/manual/search/repositories?ip=any")
        println("Central staging repositories: $body")
    }
}
tasks.register("releaseSonatypeStagingRepository") {
    group = "publishing"
    description = "Alias: publishes the staged Central deployment to Maven Central"
    mustRunAfter("publishToSonatype", "closeSonatypeStagingRepository", "findSonatypeStagingRepository")
    onlyIf { isReleaseVersion }
    doLast {
        // List every staging repository of the account (ip=any, no profile filter:
        // the repository keys are derived from the verified namespace com.aliyun and
        // the deploying machine's IP, so filtered queries may miss them).
        val search = centralStagingApi("GET", "/manual/search/repositories?ip=any")
        val parsed = groovy.json.JsonSlurper().parseText(search) as? Map<*, *>
        val repositories = (parsed?.get("repositories") as? List<*>)
            .orEmpty()
            .filterIsInstance<Map<*, *>>()

        // A repository left in "closed" state (e.g. by an earlier interrupted run)
        // blocks any further release with HTTP 400 "must be dropped before a new
        // release can occur", so stale closed repositories are dropped first.
        repositories.filter { it["state"] == "closed" }.forEach { repo ->
            val key = repo["key"].toString()
            println("Dropping stale closed Central staging repository: $key")
            centralStagingApi(
                "DELETE",
                "/manual/drop/repository/" + java.net.URLEncoder.encode(key, "UTF-8")
            )
        }

        // Publish each open repository explicitly by its key instead of the
        // defaultRepository/{namespace} endpoint, which requires guessing the
        // exact namespace the repository was staged under.
        val openRepositories = repositories.filter { it["state"] == "open" }
        if (openRepositories.isEmpty()) {
            throw GradleException(
                "No open Central staging repository found to release. " +
                    "Run publishToSonatype first. Search result: $search"
            )
        }
        openRepositories.forEach { repo ->
            val key = repo["key"].toString()
            println("Releasing Central staging repository: $key")
            centralStagingApi(
                "POST",
                "/manual/upload/repository/" + java.net.URLEncoder.encode(key, "UTF-8") +
                    "?publishing_type=automatic"
            )
        }
        println(
            "Central staging deployment uploaded with publishing_type=automatic. " +
                "Progress can be tracked at https://central.sonatype.com/publishing"
        )
    }
}
// POLAR END

jacoco {
    toolVersion = "0.8.15"
    providers.gradleProperty("jacoco.version")
        .takeIf { it.isPresent }
        ?.let { toolVersion = it.get() }
}

val jacocoReport by tasks.registering(JacocoReport::class) {
    group = "Coverage reports"
    description = "Generates an aggregate report from all subprojects"
    reports {
        // Codecov consumes the XML report in CI (see .github/workflows/omni.yml);
        // the HTML report is for browsing coverage locally.
        xml.required.set(true)
        html.required.set(true)
    }
}

allprojects {
    group = "org.postgresql"
    version = buildVersion
}

val parameters by tasks.registering {
    group = HelpTasksPlugin.HELP_GROUP
    description = "Displays build parameters (i.e. -P flags) that can be used to customize the build"
    dependsOn(gradle.includedBuild("build-logic").task(":build-parameters:parameters"))
}
