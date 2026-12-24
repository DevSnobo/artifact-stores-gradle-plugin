package net.snobo.artifactstores.publish

import groovy.json.JsonSlurper
import net.snobo.artifactstores.support.uriOf
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.Base64

/**
 * Small HTTP helper shared by the access and publish-target checks. It understands the three auth modes and
 * pins HTTP/1.1, which every Maven server speaks.
 */
internal class StoreHttp(
    private val baseUrl: String,
    private val credentials: StoreCredentials,
) {
    private val client =
        HttpClient
            .newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .version(HttpClient.Version.HTTP_1_1)
            .build()

    fun get(url: String): Fetch = request(url, "GET")

    fun head(url: String): Fetch = request(url, "HEAD")

    /** HEAD, falling back to GET when a server rejects HEAD with 405 or 501. */
    fun probe(url: String): Fetch {
        val response = head(url)
        return if (response is Fetch.Ok && (response.status == 405 || response.status == 501)) get(url) else response
    }

    fun api(path: String): Fetch = get("${baseUrl.trimEnd('/')}/api/${path.trimStart('/')}")

    private fun request(
        url: String,
        method: String,
    ): Fetch {
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            return Fetch.Failed("'$url' is not an HTTP URL")
        }
        return try {
            val builder =
                HttpRequest
                    .newBuilder(uriOf(url, "Artifact store URL"))
                    .timeout(Duration.ofSeconds(20))
                    .header("Accept", "application/json, */*")
                    .method(method, HttpRequest.BodyPublishers.noBody())
            when (credentials) {
                StoreCredentials.None -> {}

                is StoreCredentials.Basic -> {
                    val encoded =
                        Base64.getEncoder().encodeToString(
                            "${credentials.username}:${credentials.password}".toByteArray(),
                        )
                    builder.header("Authorization", "Basic $encoded")
                }

                is StoreCredentials.Header -> {
                    builder.header(credentials.name, credentials.value)
                }
            }
            val response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString())
            Fetch.Ok(response.statusCode(), response.body() ?: "")
        } catch (exception: Exception) {
            Fetch.Failed(describe(exception, url))
        }
    }

    private fun describe(
        exception: Exception,
        url: String,
    ): String {
        val detail = exception.message ?: exception.javaClass.simpleName
        return when (exception) {
            is java.net.ConnectException -> "$detail. Is the artifact store running and is $url reachable?"
            is java.io.IOException -> "$detail. The server accepted the connection but sent no valid HTTP response."
            else -> detail
        }
    }

    internal sealed interface Fetch {
        data class Ok(
            val status: Int,
            val body: String,
        ) : Fetch

        data class Failed(
            val reason: String,
        ) : Fetch
    }

    internal companion object {
        fun json(body: String): Map<*, *>? =
            try {
                JsonSlurper().parseText(body) as? Map<*, *>
            } catch (_: Exception) {
                null
            }

        fun message(body: String): String = json(body)?.get("message")?.toString() ?: body.take(120)
    }
}
