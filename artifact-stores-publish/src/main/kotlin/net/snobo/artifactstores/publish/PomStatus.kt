package net.snobo.artifactstores.publish

import net.snobo.artifactstores.support.uriOf
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/** Result of asking whether a POM already exists at a publication coordinate. */
internal sealed interface PomStatus {
    data object Exists : PomStatus

    data object Missing : PomStatus

    data class Denied(
        val status: Int,
    ) : PomStatus

    data class Unknown(
        val reason: String,
    ) : PomStatus

    data class Unreachable(
        val reason: String,
    ) : PomStatus
}

/**
 * Generic Maven guard: tests the POM URL of a coordinate at the store's target URL. HTTP stores use HEAD,
 * falling back to GET; a `file` store is checked on disk. A network or permission failure is reported as
 * [PomStatus.Unknown] or [PomStatus.Denied], never as "missing".
 */
internal fun probePom(
    targetUrl: String,
    group: String,
    artifact: String,
    version: String,
    credentials: StoreCredentials,
): PomStatus {
    val relative = "${group.replace('.', '/')}/$artifact/$version/$artifact-$version.pom"
    val pomUrl = "${targetUrl.trimEnd('/')}/$relative"
    return try {
        val uri = uriOf(pomUrl, "Artifact store POM URL")
        when {
            uri.scheme.equals("file", ignoreCase = true) -> {
                probeFile(Paths.get(uri))
            }

            uri.scheme.equals("http", ignoreCase = true) || uri.scheme.equals("https", ignoreCase = true) -> {
                probeHttp(targetUrl, pomUrl, credentials)
            }

            else -> {
                PomStatus.Unknown("URL scheme '${uri.scheme}' is not supported by the Maven guard")
            }
        }
    } catch (exception: Exception) {
        PomStatus.Unknown(exception.message ?: exception.javaClass.simpleName)
    }
}

private fun probeFile(path: Path): PomStatus = if (Files.isRegularFile(path)) PomStatus.Exists else PomStatus.Missing

private fun probeHttp(
    targetUrl: String,
    pomUrl: String,
    credentials: StoreCredentials,
): PomStatus =
    when (val response = StoreHttp(targetUrl, credentials).probe(pomUrl)) {
        is StoreHttp.Fetch.Failed -> {
            PomStatus.Unknown(response.reason)
        }

        is StoreHttp.Fetch.Ok -> {
            when (response.status) {
                200, 201, 204, 206 -> PomStatus.Exists
                404, 410 -> PomStatus.Missing
                401, 403 -> PomStatus.Denied(response.status)
                else -> PomStatus.Unknown("unexpected status ${response.status}: ${StoreHttp.message(response.body)}")
            }
        }
    }

/** Anonymous file URLs are reported as reachable when the path can be created on first publish. */
internal fun probeRepositoryUrl(
    url: String,
    credentials: StoreCredentials,
): PomStatus {
    val uri = uriOf(url, "Artifact store URL")
    return when {
        uri.scheme.equals("file", ignoreCase = true) -> {
            val path = Paths.get(uri)
            when {
                Files.isDirectory(path) -> PomStatus.Exists
                !Files.exists(path) -> PomStatus.Missing
                else -> PomStatus.Unknown("$path exists but is not a directory")
            }
        }

        else -> {
            when (val response = StoreHttp(url, credentials).probe(url)) {
                is StoreHttp.Fetch.Failed -> {
                    PomStatus.Unreachable(response.reason)
                }

                is StoreHttp.Fetch.Ok -> {
                    when (response.status) {
                        in 200..399 -> {
                            PomStatus.Exists
                        }

                        401, 403 -> {
                            PomStatus.Denied(response.status)
                        }

                        404, 410 -> {
                            PomStatus.Missing
                        }

                        else -> {
                            PomStatus.Unknown(
                                "unexpected status ${response.status}: ${StoreHttp.message(response.body)}",
                            )
                        }
                    }
                }
            }
        }
    }
}
