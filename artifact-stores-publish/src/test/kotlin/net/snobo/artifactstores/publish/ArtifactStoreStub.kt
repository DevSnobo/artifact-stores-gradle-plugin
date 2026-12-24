package net.snobo.artifactstores.publish

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Minimal Maven store stand-in. It records requests, accepts uploads, answers the Reposilite endpoints the
 * checks use, and reports a configurable set of existing POMs for the generic guard.
 */
internal class ArtifactStoreStub(
    private val tokenName: String = "net-snobo-publisher",
    private val tokenSecret: String = "stub-secret",
    private val manager: Boolean = false,
    private val routes: List<Pair<String, String>> =
        listOf(
            "/releases/" to "route:read",
            "/releases/" to "route:write",
        ),
    private val redeployment: Boolean = false,
    /** Server-relative POM paths, for example `/releases/net/snobo/probe/probe/1.0.0/probe-1.0.0.pom`. */
    private val publishedPoms: Set<String> = emptySet(),
    private val repositories: Set<String> = setOf("releases", "snapshots", "private"),
    /** Optional header auth that the stub also accepts. */
    private val headerName: String? = null,
    private val headerValue: String? = null,
) {
    data class Recorded(
        val method: String,
        val path: String,
        val authorization: String?,
        val customAuth: String?,
    )

    private val server: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    val requests: MutableList<Recorded> = CopyOnWriteArrayList()

    val baseUrl: String get() = "http://127.0.0.1:${server.address.port}"

    fun start(): ArtifactStoreStub {
        server.createContext("/") { exchange -> handle(exchange) }
        server.executor = null
        server.start()
        return this
    }

    fun stop() = server.stop(0)

    fun recordedPaths(method: String): List<String> = requests.filter { it.method == method }.map { it.path }

    private fun handle(exchange: HttpExchange) {
        val path = exchange.requestURI.path
        val authorization = exchange.requestHeaders.getFirst("Authorization")
        val customAuth = headerName?.let { exchange.requestHeaders.getFirst(it) }
        requests.add(Recorded(exchange.requestMethod, path, authorization, customAuth))

        when {
            path == "/api/auth/me" -> {
                if (!authorized(authorization, customAuth)) {
                    respond(exchange, 401, """{"status":401,"message":"Invalid authorization credentials"}""")
                } else {
                    val permissions =
                        if (manager) """[{"identifier":"access-token:manager","shortcut":"m"}]""" else "[]"
                    val routeEntries =
                        routes.joinToString(",") { (routePath, permission) ->
                            val shortcut = permission.removePrefix("route:").first()
                            """{"path":"$routePath","permission":{"identifier":"$permission","shortcut":"$shortcut"}}"""
                        }
                    respond(
                        exchange,
                        200,
                        """{"accessToken":{"identifier":{"type":"PERSISTENT","value":1},"name":"$tokenName","createdAt":[2026,9,17],"description":"","isExpired":false},"permissions":$permissions,"routes":[$routeEntries]}""",
                    )
                }
            }

            path.startsWith("/api/maven/details/") -> {
                val route = path.removePrefix("/api/maven/details/").trim('/').substringBefore('/')
                if (route in repositories) {
                    respond(
                        exchange,
                        200,
                        """{"name":"$route","files":[],"type":"DIRECTORY"}""",
                    )
                } else {
                    notFound(exchange)
                }
            }

            path == "/api/settings/domain/maven" -> {
                if (!authorized(authorization, customAuth)) {
                    respond(exchange, 401, """{"status":401,"message":"Missing authorization credentials"}""")
                } else if (!manager) {
                    respond(exchange, 403, """{"status":403,"message":"Only manager can access this endpoint"}""")
                } else {
                    val entries =
                        repositories.joinToString(",") { id ->
                            """{"id":"$id","visibility":"PUBLIC","redeployment":$redeployment}"""
                        }
                    respond(exchange, 200, """{"repositories":[$entries]}""")
                }
            }

            exchange.requestMethod == "PUT" || exchange.requestMethod == "POST" -> {
                if (!authorized(authorization, customAuth)) {
                    respond(exchange, 401, """{"status":401,"message":"Missing authorization credentials"}""")
                } else {
                    exchange.requestBody.readBytes()
                    respond(exchange, 200, "")
                }
            }

            exchange.requestMethod == "HEAD" || exchange.requestMethod == "GET" -> {
                val lastSegment = path.trimEnd('/').substringAfterLast('/')
                val looksLikeFile = lastSegment.contains('.')
                if (path in publishedPoms) {
                    respond(exchange, 200, "")
                } else if (looksLikeFile) {
                    // Gradle probes maven-metadata.xml and checksum files; only a real file is 200.
                    notFound(exchange)
                } else {
                    respond(exchange, 200, """{"name":"${path.trim('/')}","files":[],"type":"DIRECTORY"}""")
                }
            }

            else -> {
                notFound(exchange)
            }
        }
    }

    private fun notFound(exchange: HttpExchange) =
        respond(exchange, 404, """{"status":404,"message":"File not found"}""")

    private fun authorized(
        authorization: String?,
        customAuth: String?,
    ): Boolean {
        if (headerName != null && headerValue != null && customAuth == headerValue) return true
        if (authorization == null) return false
        val expected = "Basic " + Base64.getEncoder().encodeToString("$tokenName:$tokenSecret".toByteArray())
        return authorization == expected
    }

    private fun respond(
        exchange: HttpExchange,
        status: Int,
        body: String,
        contentType: String = "application/json",
    ) {
        val bytes = body.toByteArray()
        exchange.responseHeaders.add("Content-Type", contentType)
        if (exchange.requestMethod.equals("HEAD", ignoreCase = true)) {
            exchange.sendResponseHeaders(status, -1)
            exchange.responseBody.use { }
        } else {
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
    }
}
