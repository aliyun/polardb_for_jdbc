// POLAR DIFF
/* See the LICENSE file in the project root for more information. */
package buildlogic

import org.gradle.api.file.CopySpec

/** Render the upstream Java templates with the namespace and URL scheme of the published driver. */
fun CopySpec.relocatePolarJdbcSources() {
    filteringCharset = "UTF-8"
    filesMatching("**/org/postgresql/**/*.java") {
        path = path.replace("org/postgresql/", "com/aliyun/polardb2/")
        filter { line: String ->
            line.replace("org.postgresql", "com.aliyun.polardb2")
                .replace("org/postgresql/", "com/aliyun/polardb2/")
                .replace("jdbc:postgresql:", "jdbc:polardb:")
        }
    }
}
// POLAR END
