package com.helio.api.routes

import org.apache.pekko.util.ByteString
import spray.json.CompactPrinter

import java.nio.charset.StandardCharsets.UTF_8
import java.util.IdentityHashMap

/** HEL-2215 D4: the body of a response that carries column lists, written as ~64 KiB [[ByteString]] chunks straight from the lists, byte-identical to
 *  spray's `compactPrint` of the same value. The shell (everything but the lists) is printed once and split at the lists' markers; each list is then
 *  written element by element with the real element format. Neither the whole String nor the whole byte array nor a JSON tree of the lists exists.
 *
 *  The writer is deterministic, so [[contentLength]] is a second pass of the same pieces that keeps no bytes. Each marker must occur exactly once in the
 *  printed shell; otherwise the response is refused rather than misplacing a list (a user string that equals a marker, round-6 CR3). */
final class SchemaJsonStream(shell: SchemaShell, chunkSize: Int = 65536) {

  private val OpenList  = "[".getBytes(UTF_8)
  private val CloseList = "]".getBytes(UTF_8)

  /** The shell's bytes between the markers (one more than there are lists), and the lists in the order their markers appear. */
  private val (parts, lists): (Vector[Array[Byte]], Vector[SchemaList]) = {
    val text = CompactPrinter(shell.json)
    val located = shell.arrays.map { case (marker, list) =>
      val quoted = "\"" + marker + "\""
      val at     = text.indexOf(quoted)
      val bare   = text.indexOf(marker)
      if (at < 0 || bare != at + 1 || text.indexOf(marker, bare + marker.length) >= 0)
        throw new IllegalStateException("the schema placeholder does not occur exactly once in the printed response shell")
      (at, quoted.length, list)
    }.sortBy(_._1)
    val pieces = Vector.newBuilder[Array[Byte]]
    var from   = 0
    located.foreach { case (at, length, _) => pieces += text.substring(from, at).getBytes(UTF_8); from = at + length }
    pieces += text.substring(from).getBytes(UTF_8)
    (pieces.result(), located.map(_._3))
  }

  /** The body, lazily, as byte arrays of any size (shell parts, list brackets, one element each). */
  private def pieces: Iterator[Array[Byte]] =
    Iterator.range(0, parts.size).flatMap { i =>
      val part = Iterator.single(parts(i))
      if (i == lists.size) part
      else part ++ Iterator.single(OpenList) ++ elements(lists(i)) ++ Iterator.single(CloseList)
    }

  private def elements(list: SchemaList): Iterator[Array[Byte]] =
    list.elements.zipWithIndex.map { case (json, k) => (if (k == 0) json else "," + json).getBytes(UTF_8) }

  /** The body as chunks of at least `chunkSize` bytes (the last one smaller), each built when it is pulled. */
  def chunks: Iterator[ByteString] = new Iterator[ByteString] {
    private val source = pieces
    def hasNext: Boolean = source.hasNext
    def next(): ByteString = {
      val builder = ByteString.newBuilder
      var size    = 0
      while (source.hasNext && size < chunkSize) { val a = source.next(); builder.putBytes(a); size += a.length }
      builder.result()
    }
  }

  /** `Content-Length`: a counting pass of the same writer, each distinct list measured once (a step that keeps its columns writes its parent's list). */
  def contentLength: Long = {
    val measured = new IdentityHashMap[AnyRef, Map[String, Long]]()
    def lengthOf(list: SchemaList): Long = {
      val known = Option(measured.get(list.source)).getOrElse(Map.empty[String, Long])
      known.getOrElse(list.kind, {
        val bytes = elements(list).map(_.length.toLong).sum
        measured.put(list.source, known.updated(list.kind, bytes))
        bytes
      })
    }
    parts.map(_.length.toLong).sum + lists.map(l => OpenList.length + CloseList.length + lengthOf(l)).sum
  }
}
