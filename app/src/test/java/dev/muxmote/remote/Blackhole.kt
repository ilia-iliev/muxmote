package dev.muxmote.remote

import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * Forwards local TCP connections to [target]. [cut] silently drops the traffic of the connections open so far
 * without closing them, like a link that died while the phone slept. Later connections go through.
 */
class Blackhole(private val target: Int) : AutoCloseable {
  private val server = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
  private val links = CopyOnWriteArrayList<Link>()
  val port = server.localPort

  private class Link(val sockets: List<Socket>) {
    @Volatile var cut = false
  }

  init {
    thread(isDaemon = true) {
      while (!server.isClosed) runCatching { server.accept() }.onSuccess(::forward)
    }
  }

  fun cut() = links.forEach { it.cut = true }

  override fun close() {
    server.close()
    links.forEach { link -> link.sockets.forEach { it.close() } }
  }

  private fun forward(client: Socket) {
    val upstream = Socket(InetAddress.getLoopbackAddress(), target)
    val link = Link(listOf(client, upstream)).also(links::add)
    pump(link, client.getInputStream(), upstream.getOutputStream())
    pump(link, upstream.getInputStream(), client.getOutputStream())
  }

  private fun pump(link: Link, from: InputStream, to: OutputStream) =
    thread(isDaemon = true) {
      runCatching {
        val buffer = ByteArray(16 * 1024)
        while (true) {
          val n = from.read(buffer)
          if (n < 0) break
          if (!link.cut) to.write(buffer, 0, n)
        }
      }
    }
}
