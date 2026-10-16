package hoshi.card

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

internal class TestRequest(val path: String, private val headers: Map<String, String>) {
    fun header(name: String): String? = headers[name.lowercase()]
}

internal class TestResponse(val status: Int, val body: ByteArray, val headers: Map<String, String> = emptyMap())

/**
 * A minimal HTTP/1.1 server for tests, on [ServerSocket] only, so the tests compile against
 * android.jar in every host (the JDK's `com.sun.net.httpserver` is not on that classpath).
 */
internal class TestHttpServer(private val handler: (TestRequest) -> TestResponse) : AutoCloseable {
    private val socket = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    val port: Int get() = socket.localPort
    val baseUrl: String get() = "http://127.0.0.1:$port"

    init {
        thread(isDaemon = true, name = "test-http") {
            while (!socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { client.use(::serve) }
            }
        }
    }

    private fun serve(client: Socket) {
        val input = BufferedInputStream(client.getInputStream())
        val requestLine = input.readLine() ?: return
        val headers = generateSequence { input.readLine()?.takeIf { it.isNotEmpty() } }
            .mapNotNull { line -> line.split(':', limit = 2).takeIf { it.size == 2 } }
            .associate { (name, value) -> name.trim().lowercase() to value.trim() }
        val path = requestLine.split(' ').getOrElse(1) { "/" }.substringBefore('?')
        val response = handler(TestRequest(path, headers))
        val head = buildString {
            append("HTTP/1.1 ${response.status} X\r\n")
            append("Content-Length: ${response.body.size}\r\n")
            append("Connection: close\r\n")
            response.headers.forEach { (name, value) -> append("$name: $value\r\n") }
            append("\r\n")
        }
        client.getOutputStream().apply {
            write(head.toByteArray())
            write(response.body)
            flush()
        }
    }

    override fun close() {
        socket.close()
    }
}

private fun InputStream.readLine(): String? {
    val out = ByteArrayOutputStream()
    while (true) {
        val byte = read()
        if (byte < 0) return if (out.size() == 0) null else out.toString(Charsets.UTF_8.name())
        if (byte == '\n'.code) return out.toString(Charsets.UTF_8.name()).trimEnd('\r')
        out.write(byte)
    }
}
