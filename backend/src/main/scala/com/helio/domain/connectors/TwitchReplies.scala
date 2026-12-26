package com.helio.domain.connectors

import com.helio.domain.model.TwitchDataset
import com.helio.services.sources.WebhookPayloadReader
import spray.json._

import java.time.Instant
import scala.util.Try

/** HEL-2257 D2: the one request each dataset makes and the rows of its reply. A 2xx reply without the expected fields is a failure, never a
 *  guessed row. Follower ids and logins are dropped here. */
private[connectors] object TwitchReplies {

  val RecentFollowersMax: Int = 100

  /** The path and query of `dataset`'s request for `broadcasterId`. */
  def request(dataset: TwitchDataset, broadcasterId: String): (String, Seq[(String, String)]) = dataset match {
    case TwitchDataset.CurrentStream   => "/helix/streams" -> Seq("user_id" -> broadcasterId)
    case TwitchDataset.ChannelTotals   => "/helix/channels/followers" -> Seq("broadcaster_id" -> broadcasterId, "first" -> "1")
    case TwitchDataset.RecentFollowers => "/helix/channels/followers" -> Seq("broadcaster_id" -> broadcasterId, "first" -> RecentFollowersMax.toString)
  }

  /** What a character that cannot be stored and read back is replaced with. */
  private val Replacement = 0xfffd.toChar

  /** `None` when the reply does not hold what the dataset needs. Follower names and titles are other people's free text: a character storage
   *  cannot hold (see [[WebhookPayloadReader.storableText]]) is replaced, so one viewer's name can never break the source. */
  def rows(dataset: TwitchDataset, channel: String, body: String): Option[Vector[JsValue]] =
    // spray reads a raw U+FFFF as the end of its input, so it goes before the parse.
    Try(body.replace(0xffff.toChar, Replacement).parseJson.asJsObject.fields).toOption.flatMap { f =>
      dataset match {
        case TwitchDataset.CurrentStream =>
          data(f).flatMap {
            // An offline channel is an empty array, and only that.
            case Vector() => Some(Vector(stream(channel, live = false, JsNumber(0), JsNull, JsNull, JsNull)))
            case entries =>
              val first = entries.head
              for {
                viewers <- count(first, "viewer_count")
                title   <- text(first, "title")
                game    <- text(first, "game_name")
                started <- time(first, "started_at")
              } yield Vector(stream(channel, live = true, viewers, title, if (game.value.isEmpty) JsNull else game, started))
          }
        case TwitchDataset.ChannelTotals =>
          count(f, "total").map(n => Vector(JsObject("channel" -> JsString(channel), "follower_count" -> n)))
        case TwitchDataset.RecentFollowers =>
          data(f).flatMap { entries =>
            val parsed = entries.take(RecentFollowersMax).map { e =>
              for { name <- text(e, "user_name"); at <- time(e, "followed_at") } yield JsObject("follower_name" -> name, "followed_at" -> at): JsValue
            }
            if (parsed.forall(_.isDefined)) Some(parsed.flatten) else None
          }
      }
    }

  private def data(f: Map[String, JsValue]): Option[Vector[Map[String, JsValue]]] =
    f.get("data").collect { case JsArray(elements) if elements.forall(_.isInstanceOf[JsObject]) => elements.map(_.asJsObject.fields) }

  private def text(f: Map[String, JsValue], name: String): Option[JsString] =
    f.get(name).collect { case JsString(s) => JsString(if (WebhookPayloadReader.storableText(s)) s else clean(s)) }

  /** A surrogate pair is one code point and stays; U+0000, U+FFFF and a lone surrogate are replaced. */
  private def clean(s: String): String = {
    val out = new java.lang.StringBuilder(s.length)
    s.codePoints().forEach { c =>
      val unstorable = c == 0 || c == 0xffff || (c >= Character.MIN_SURROGATE && c <= Character.MAX_SURROGATE)
      out.appendCodePoint(if (unstorable) Replacement.toInt else c)
      ()
    }
    out.toString
  }

  /** A whole, non-negative count that fits the `integer` column; anything else is a reply Helio cannot read. */
  private def count(f: Map[String, JsValue], name: String): Option[JsNumber] =
    f.get(name).collect { case JsNumber(n) if n.signum >= 0 && n.isValidLong => JsNumber(n.toLongExact) }

  private def time(f: Map[String, JsValue], name: String): Option[JsString] =
    f.get(name).collect { case s @ JsString(v) if Try(Instant.parse(v)).isSuccess => s }

  private def stream(channel: String, live: Boolean, viewers: JsValue, title: JsValue, category: JsValue, startedAt: JsValue): JsValue =
    JsObject(
      "channel" -> JsString(channel), "live" -> JsBoolean(live), "viewer_count" -> viewers, "title" -> title, "category" -> category,
      "started_at" -> startedAt
    )
}
