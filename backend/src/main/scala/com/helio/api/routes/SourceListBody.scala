package com.helio.api.routes

import com.helio.api.JsonProtocols
import com.helio.api.protocols.sources.{DataSourceResponse, InferredFieldResponse}
import com.helio.domain.engine.SchemaField
import com.helio.domain.model.{DataSource, PagedResult}
import com.helio.services.sources.{ListedSource, SourceColumns, SourceListing}
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, HttpResponse}
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString
import spray.json._

import scala.concurrent.{ExecutionContext, Future}

/** HEL-2239 D5: the sources list and the rename answer. A listing whose lists are all held is the ordinary strict response. Any other is written chunked,
 *  byte for byte the same JSON: the response without its lists is printed once, split where each list goes, and each list written element by element. A
 *  batch or segment is read only when the stream reaches it, so one is held at a time and a client that goes away stops the reads. */
object SourceListBody extends JsonProtocols {

  private val ChunkSize = 65536

  /** The strict responses of `listing`'s sources, when every list is held. */
  def held(listing: SourceListing): Option[Vector[DataSourceResponse]] =
    Option.when(listing.items.forall(_.columns.isInstanceOf[SourceColumns.Held]))(listing.items.collect {
      case ListedSource(source, SourceColumns.Held(fields)) => DataSourceResponse.fromDomain(source, fields)
    })

  /** The page as `PagedResult`'s JSON, streamed. */
  def chunkedPage(listing: SourceListing, offset: Int, limit: Int)(implicit ec: ExecutionContext): HttpResponse = {
    val markers = listing.items.map(_ => SchemaShells.token())
    val empty   = PagedResult(listing.items.map(item => DataSourceResponse.fromDomain(item.source, Vector.empty)), listing.total, offset, limit).toJson.asJsObject
    val JsArray(items) = empty.fields("items"): @unchecked
    val marked  = items.zip(markers).map { case (json, marker) => SchemaShells.mark(json, "inferredSchema", marker) }
    chunked(listing, JsObject(empty.fields.updated("items", JsArray(marked))), markers)
  }

  /** The one source of `listing`, streamed. */
  def chunkedOne(listing: SourceListing)(implicit ec: ExecutionContext): HttpResponse = {
    val marker = SchemaShells.token()
    val empty  = dataSourceResponseFormat.write(DataSourceResponse.fromDomain(listing.items.head.source, Vector.empty))
    chunked(listing, SchemaShells.mark(empty, "inferredSchema", marker), Vector(marker))
  }

  /** A stretch of the body: text of the response around the lists, a held list, or a list of the current batch. */
  private sealed trait Piece
  private final case class Text(value: String)                                    extends Piece
  private final case class Entries(source: DataSource, fields: Vector[SchemaField]) extends Piece
  private final case class InBatch(source: DataSource, position: Int)             extends Piece

  /** What is written from one read: the pieces around (and in) one batch of whole lists, or before the first; or the segments of one wide list. */
  private sealed trait Group
  private final case class Stretch(batch: Option[Int], pieces: Vector[Piece])               extends Group
  private final case class Wide(source: DataSource, length: Int, version: String)           extends Group

  /** `markers` are in the order the lists appear in `shell`, one per item of the listing. */
  private def chunked(listing: SourceListing, shell: JsValue, markers: Vector[String])(implicit ec: ExecutionContext): HttpResponse = {
    val groups = grouped(listing, CompactPrinter(shell), markers)

    // State: the group, and the ordinal the next segment of a wide list starts at.
    val body: Source[ByteString, _] = Source
      .unfoldAsync((0, 0)) { case (index, from) =>
        if (index >= groups.size) Future.successful(None)
        else {
          val next = (index + 1, 0)
          groups(index) match {
            case Stretch(batch, pieces) =>
              batch.fold(Future.successful(Vector.empty[Vector[SchemaField]]))(listing.readBatch)
                .map(lists => Some(next -> (() => pieces.iterator.flatMap(written(_, lists)))))
            case Wide(source, length, version) =>
              listing.readRange(source.id, version, length, from).map { fields =>
                if (fields.isEmpty) throw new IllegalStateException("a segment of a column list came back empty")
                val after = if (from + fields.size < length) (index, from + fields.size) else next
                Some(after -> (() => elements(source, fields, first = from == 0)))
              }
          }
        }
      }
      .flatMapConcat(pieces => Source.fromIterator(() => chunks(pieces())))

    HttpResponse(entity = HttpEntity.Chunked.fromData(ContentTypes.`application/json`, body))
  }

  /** The shell's text split at the markers, with each list's place, cut into groups where another read is needed. */
  private def grouped(listing: SourceListing, text: String, markers: Vector[String]): Vector[Group] = {
    var groups = Vector.empty[Group]
    var open   = Stretch(None, Vector.empty)
    var from   = 0
    def add(piece: Piece): Unit = open = open.copy(pieces = open.pieces :+ piece)
    listing.items.zip(markers).foreach { case (item, marker) =>
      val quoted = "\"" + marker + "\""
      val at     = text.indexOf(quoted, from)
      if (at < 0 || text.indexOf(quoted, at + 1) >= 0)
        throw new IllegalStateException("the schema placeholder does not occur exactly once in the printed response shell")
      add(Text(text.substring(from, at) + "["))
      from = at + quoted.length
      item.columns match {
        case SourceColumns.Held(fields) => add(Entries(item.source, fields))
        case SourceColumns.Packed(batch, position) =>
          if (!open.batch.contains(batch)) { groups :+= open; open = Stretch(Some(batch), Vector.empty) }
          add(InBatch(item.source, position))
        case SourceColumns.Ranged(length, version) =>
          groups ++= Vector(open, Wide(item.source, length, version))
          open = Stretch(None, Vector.empty)
      }
      add(Text("]"))
    }
    add(Text(text.substring(from)))
    groups :+ open
  }

  private def written(piece: Piece, lists: Vector[Vector[SchemaField]]): Iterator[String] = piece match {
    case Text(value)               => Iterator.single(value)
    case Entries(source, fields)   => elements(source, fields, first = true)
    case InBatch(source, position) => elements(source, lists(position), first = true)
  }

  private def elements(source: DataSource, fields: Vector[SchemaField], first: Boolean): Iterator[String] = {
    // How this source's kind reports a column that records no nullability, asked of the response itself.
    val legacy = DataSourceResponse.fromDomain(source, Vector(SchemaField("x", "string", None))).inferredSchema.head.nullable
    fields.iterator.zipWithIndex.map { case (field, i) =>
      val json = SchemaShells.elementJson(InferredFieldResponse.of(field, legacy))
      if (first && i == 0) json else "," + json
    }
  }

  private def chunks(pieces: Iterator[String]): Iterator[ByteString] = new Iterator[ByteString] {
    def hasNext: Boolean = pieces.hasNext
    def next(): ByteString = {
      val builder = ByteString.newBuilder
      var size    = 0
      while (pieces.hasNext && size < ChunkSize) { val bytes = pieces.next().getBytes("UTF-8"); builder.putBytes(bytes); size += bytes.length }
      builder.result()
    }
  }
}
