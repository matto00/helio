package com.helio.services.sources.formats

import org.apache.parquet.ParquetReadOptions
import org.apache.parquet.example.data.simple.convert.GroupRecordConverter
import org.apache.parquet.hadoop.ParquetFileReader
import org.apache.parquet.io.{ColumnIOFactory, DelegatingSeekableInputStream, InputFile, SeekableInputStream}

import java.io.{BufferedOutputStream, ByteArrayInputStream, FileDescriptor, FileOutputStream, OutputStream}
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicInteger
import scala.annotation.tailrec

/** HEL-578 D6: the Parquet child. Started by `ParquetChildProcess` in its own JVM with its own heap, stack and off-heap
 *  limits; reads the object's bytes from stdin and writes one JSON array of row objects to stdout. Whatever a hostile file
 *  makes it do is contained: the parent sees only an exit code.
 *
 *  Arguments: `maxRows maxCells maxValues`. Exit codes: 0 rows written; 10 a cap passed; 3 out of memory (the JVM's own
 *  `ExitOnOutOfMemoryError` and any `OutOfMemoryError` caught here, as a cause too: the JDK throws the direct-memory one
 *  itself and the flag does not see it); 12 unsupported codec or encryption; 11 any other `Throwable`, a stack overflow
 *  included; 13 the child's own 15 s watchdog fired (nobody closed its stdin, or it hung). */
object ParquetChildMain {

  val Name: String = "com.helio.services.sources.formats.ParquetChildMain"

  val ExitOk: Int = 0
  val ExitOutOfMemory: Int = 3
  val ExitCap: Int = 10
  val ExitInvalid: Int = 11
  val ExitUnsupported: Int = 12
  val ExitHalted: Int = 13

  private val DecodeStackBytes = 1L * 1024 * 1024

  private final class CapExceeded extends RuntimeException("cap", null, false, false)

  def main(args: Array[String]): Unit = {
    armWatchdog()
    val stdout = new BufferedOutputStream(new FileOutputStream(FileDescriptor.out), 65536)
    System.setOut(System.err) // nothing a library prints may reach the JSON on stdout
    val code = new AtomicInteger(ExitInvalid)
    val input = System.in.readAllBytes()
    val limits = args.map(_.toLong)
    val decoder = new Thread(null, () => code.set(decodeOrClassify(input, limits(0), limits(1), limits(2), stdout)), "parquet-decode", DecodeStackBytes)
    decoder.start()
    decoder.join()
    try stdout.flush() catch { case _: java.io.IOException => () }
    System.exit(code.get)
  }

  /** The child halts itself, so it cannot outlive a dead parent. */
  private def armWatchdog(): Unit = {
    val millis = java.lang.Long.getLong("helio.parquetChild.haltMillis", 15000L)
    val t = new Thread(() => { Thread.sleep(millis); Runtime.getRuntime.halt(ExitHalted) }, "parquet-watchdog")
    t.setDaemon(true)
    t.start()
  }

  private def decodeOrClassify(input: Array[Byte], maxRows: Long, maxCells: Long, maxValues: Long, out: OutputStream): Int =
    try { decode(input, maxRows, maxCells, maxValues, out); ExitOk }
    catch { case t: Throwable => classify(t) }

  private[formats] def classify(t: Throwable): Int = {
    @tailrec def chain(c: Throwable, depth: Int, acc: List[Throwable]): List[Throwable] =
      if (c == null || depth > 20) acc else chain(c.getCause, depth + 1, c :: acc)
    val causes = chain(t, 0, Nil)
    if (causes.exists(_.isInstanceOf[CapExceeded])) ExitCap
    else if (causes.exists(_.isInstanceOf[OutOfMemoryError])) ExitOutOfMemory
    else if (causes.exists(unsupported)) ExitUnsupported
    else ExitInvalid
  }

  private def unsupported(t: Throwable): Boolean = {
    val n = t.getClass.getName
    n.endsWith("BadConfigurationException") || n.endsWith("CompressionCodecNotSupportedException") ||
    n.contains("Crypto") || t.isInstanceOf[UnsupportedOperationException]
  }

  private def decode(input: Array[Byte], maxRows: Long, maxCells: Long, maxValues: Long, out: OutputStream): Unit = {
    val reader = ParquetFileReader.open(new BytesInputFile(input), ParquetReadOptions.builder().build())
    try {
      val meta   = reader.getFooter
      val schema = meta.getFileMetaData.getSchema
      val rows   = reader.getRecordCount
      val values = meta.getBlocks.stream().mapToLong(b => b.getColumns.stream().mapToLong(_.getValueCount).sum()).sum()
      // (a) rows, (b) rows x columns, (c) leaf values, from the footer: an honest over-size file gets a quick exact answer
      if (rows > maxRows) throw new CapExceeded
      if (rows * schema.getFieldCount > maxCells) throw new CapExceeded
      if (values > maxValues) throw new CapExceeded
      val io = new ColumnIOFactory().getColumnIO(schema)
      out.write('[')
      var first = true
      var pages = reader.readNextRowGroup()
      val sb    = new StringBuilder
      while (pages != null) {
        val rr = io.getRecordReader(pages, new GroupRecordConverter(schema))
        var i  = 0L
        while (i < pages.getRowCount) {
          sb.setLength(0)
          if (!first) sb.append(',')
          first = false
          ParquetRowJson.writeRecord(rr.read(), sb)
          out.write(sb.toString.getBytes(StandardCharsets.UTF_8))
          i += 1
        }
        pages = reader.readNextRowGroup()
      }
      out.write(']')
    } finally reader.close()
  }

  private final class Bytes(buf: Array[Byte]) extends ByteArrayInputStream(buf) {
    def position: Int = pos
    def seekTo(p: Int): Unit = { pos = p }
  }

  private final class BytesInputFile(bytes: Array[Byte]) extends InputFile {
    override def getLength: Long = bytes.length.toLong
    override def newStream(): SeekableInputStream = {
      val in = new Bytes(bytes)
      new DelegatingSeekableInputStream(in) {
        override def getPos: Long = in.position.toLong
        override def seek(n: Long): Unit = in.seekTo(n.toInt)
      }
    }
  }
}
