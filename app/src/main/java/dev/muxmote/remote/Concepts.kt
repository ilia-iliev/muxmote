package dev.muxmote.remote

import java.io.DataInputStream
import java.util.zip.ZipInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private const val ROOT = "\$HOME/.local/share/muxmote/concepts"
private const val MAX_BYTES = 16 * 1024 * 1024
private val ID = Regex("[a-f0-9]{32}")

@Serializable
data class Concept(val id: String, val project: String, val title: String, val created: Long) {
  init {
    require(ID.matches(id)) { "Invalid concept ID" }
  }
}

/** One per open gallery. Only the publisher's opaque IDs ever reach the shell, never WebView URLs. */
class Concepts(private val read: suspend (String) -> ByteArray) {
  private val previews = Semaphore(3)
  private var offset = 0L
  private var items = emptyList<Concept>()

  /** The publisher appends one line per snapshot. Don't advance past a partial write. */
  suspend fun refresh(): List<Concept> {
    val bytes = read("f=\"$ROOT/index.jsonl\"; if test -f \"\$f\"; then tail -c +${offset + 1} \"\$f\"; fi")
    val end = bytes.indexOfLast { it == '\n'.code.toByte() } + 1
    if (end > 0) {
      val added = bytes.decodeToString(0, end).lineSequence().filter { it.isNotBlank() }.map { Json.decodeFromString<Concept>(it) }.toList()
      items = added.asReversed() + items
      offset += end
    }
    return items
  }

  suspend fun thumbnail(item: Concept) = previews.withPermit { read("cat \"$ROOT/${item.id}.jpg\"") }

  suspend fun open(item: Concept): Map<String, ByteArray> = withContext(Dispatchers.IO) {
    val bytes = read("head -c ${MAX_BYTES + 1024 * 1024} \"$ROOT/${item.id}.zip\"")
    val files = mutableMapOf<String, ByteArray>()
    // ZipFile on the publisher writes sizes in the local headers. Never extract to disk.
    ZipInputStream(bytes.inputStream()).use { zip ->
      val input = DataInputStream(zip)
      var remaining = MAX_BYTES
      while (true) {
        val entry = zip.nextEntry ?: break
        require(files.size < 512 && entry.size in 0L..remaining.toLong()) { "Invalid or oversized concept" }
        val data = ByteArray(entry.size.toInt())
        input.readFully(data)
        require(input.read() == -1) { "Incorrect concept file size" }
        files[entry.name] = data
        remaining -= data.size
      }
    }
    require("index.html" in files) { "Missing concept page" }
    files
  }
}
