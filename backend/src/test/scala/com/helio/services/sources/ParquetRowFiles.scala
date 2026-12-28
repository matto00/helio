package com.helio.services.sources

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.{Path => HadoopPath}
import org.apache.parquet.example.data.Group
import org.apache.parquet.example.data.simple.SimpleGroupFactory
import org.apache.parquet.hadoop.example.ExampleParquetWriter
import org.apache.parquet.hadoop.util.HadoopOutputFile
import org.apache.parquet.schema.MessageTypeParser

import java.nio.file.Files

/** Parquet bytes of a small table built in the test, for shapes no committed fixture holds. */
object ParquetRowFiles {

  /** `fill` receives the 1-based row number. */
  def write(schema: String, rows: Int)(fill: (Int, Group) => Unit): Array[Byte] = {
    val dir  = Files.createTempDirectory("hel2284-parquet") // temp-dir-hygiene: reviewed — removed in the finally below
    val file = dir.resolve("rows.parquet")
    try {
      val messageType = MessageTypeParser.parseMessageType(schema)
      val output      = HadoopOutputFile.fromPath(new HadoopPath(file.toUri), new Configuration())
      val writer      = ExampleParquetWriter.builder(output).withType(messageType).build()
      val groups      = new SimpleGroupFactory(messageType)
      try (1 to rows).foreach { i =>
        val row = groups.newGroup()
        fill(i, row)
        writer.write(row)
      }
      finally writer.close()
      Files.readAllBytes(file)
    } finally {
      // Hadoop's local file system leaves a checksum file beside the data file.
      Files.deleteIfExists(dir.resolve(".rows.parquet.crc"))
      Files.deleteIfExists(file)
      Files.delete(dir)
    }
  }
}
