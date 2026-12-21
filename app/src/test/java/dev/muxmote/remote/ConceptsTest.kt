package dev.muxmote.remote

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ConceptsTest {
  private val first = Concept("a".repeat(32), "design", "Crème 🍨", 1)
  private val second = Concept("b".repeat(32), "art", "Two", 2)

  @Test
  fun readsOnlyNewCompleteLinesInPublicationOrder() = runBlocking {
    var index = ""
    val gallery = Concepts { command ->
      val offset = command.substringAfter("tail -c +").substringBefore(' ').toInt() - 1
      index.encodeToByteArray().drop(offset).toByteArray()
    }
    assertTrue(gallery.refresh().isEmpty())
    index = Json.encodeToString(first) + "\n" + Json.encodeToString(second)
    assertEquals(listOf(first), gallery.refresh())
    index += "\n"
    repeat(2) { assertEquals(listOf(second, first), gallery.refresh()) }
  }

  @Test
  fun rejectsPathsAndShellSyntaxFromTheIndex() {
    for (id in listOf("../file", "$(id)", "a".repeat(31) + "\"")) {
      val gallery = Concepts { (Json.encodeToString(first).replace(first.id, id) + "\n").encodeToByteArray() }
      assertThrows(IllegalArgumentException::class.java) { runBlocking { gallery.refresh() } }
    }
  }

  @Test
  fun readsBinaryAssetsWithoutRequestingAnyPathsFromThePage() = runBlocking {
    val jpg = byteArrayOf(-1, -40, 0, -128)
    val name = "assets/it's a picture.jpg"
    val zip = archive(mapOf("index.html" to "<img>".encodeToByteArray(), name to jpg))
    val gallery = Concepts { command ->
      assertTrue(first.id in command)
      assertTrue(name !in command && first.title !in command)
      if (".jpg" in command) jpg else zip
    }
    assertArrayEquals(jpg, gallery.thumbnail(first))
    assertArrayEquals(jpg, gallery.open(first)[name])
  }

  @Test
  fun refusesMissingEntryPageAndOversizedInflatedFiles() {
    val archives = listOf(archive(emptyMap()), archive(mapOf("index.html" to ByteArray(16 * 1024 * 1024 + 1))))
    for (zip in archives) {
      assertThrows(IllegalArgumentException::class.java) { runBlocking { Concepts { zip }.open(first) } }
    }
  }

  // Like the publisher, provide sizes in the local headers, not a trailing descriptor.
  private fun archive(files: Map<String, ByteArray>): ByteArray {
    val bytes = ByteArrayOutputStream()
    ZipOutputStream(bytes).use { zip ->
      for ((name, data) in files) {
        zip.putNextEntry(ZipEntry(name).apply {
          method = ZipEntry.STORED
          size = data.size.toLong()
          crc = CRC32().also { it.update(data) }.value
        })
        zip.write(data)
      }
    }
    return bytes.toByteArray()
  }
}
