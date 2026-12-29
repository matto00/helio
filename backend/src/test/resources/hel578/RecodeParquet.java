import org.apache.hadoop.conf.Configuration;
import org.apache.hadoop.fs.Path;
import org.apache.parquet.example.data.Group;
import org.apache.parquet.hadoop.ParquetFileReader;
import org.apache.parquet.hadoop.ParquetReader;
import org.apache.parquet.hadoop.ParquetWriter;
import org.apache.parquet.hadoop.example.ExampleParquetWriter;
import org.apache.parquet.hadoop.example.GroupReadSupport;
import org.apache.parquet.hadoop.metadata.CompressionCodecName;
import org.apache.parquet.hadoop.util.HadoopInputFile;
import org.apache.parquet.schema.MessageType;

/**
 * HEL-2309: rewrites a Parquet fixture, same schema and rows, in another codec, with parquet-hadoop.
 * pyarrow cannot write the legacy {@code LZ4} codec (asked for lz4 it may write LZ4_RAW). See README.md.
 *
 * usage: java -cp <backend jar> RecodeParquet.java <in.parquet> <out.parquet> <LZ4|LZ4_RAW>
 */
public class RecodeParquet {
  public static void main(String[] args) throws Exception {
    Configuration conf = new Configuration();
    Path in = new Path(new java.io.File(args[0]).toURI().toString());
    Path out = new Path(new java.io.File(args[1]).toURI().toString());
    CompressionCodecName codec = CompressionCodecName.valueOf(args[2]);

    MessageType schema;
    try (ParquetFileReader footer = ParquetFileReader.open(HadoopInputFile.fromPath(in, conf))) {
      schema = footer.getFooter().getFileMetaData().getSchema();
    }
    long rows = 0;
    try (ParquetReader<Group> reader = ParquetReader.builder(new GroupReadSupport(), in).withConf(conf).build();
        ParquetWriter<Group> writer =
            ExampleParquetWriter.builder(out).withType(schema).withConf(conf).withCompressionCodec(codec).build()) {
      for (Group row = reader.read(); row != null; row = reader.read()) {
        writer.write(row);
        rows++;
      }
    }
    try (ParquetFileReader footer = ParquetFileReader.open(HadoopInputFile.fromPath(out, conf))) {
      System.out.println(args[1] + " rows=" + rows + " footerCodec="
          + footer.getFooter().getBlocks().get(0).getColumns().stream().map(c -> c.getCodec().name()).distinct().toList());
    }
  }
}
