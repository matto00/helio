package com.helio.domain.model

import com.helio.domain.model.DataFieldType.{BooleanType, IntegerType, StringType, TimestampType}

/** HEL-2257 D2: the datasets of a `twitch` source. Each has ONE schema that never depends on a reply, and every row holds every column. */
sealed abstract class TwitchDataset(val id: String, val columns: Vector[(String, DataFieldType, Boolean)]) {

  def schema: InferredSchema = InferredSchema(columns.map { case (name, dataType, nullable) => InferredField(name, name, dataType, nullable) })
}

object TwitchDataset {

  case object CurrentStream extends TwitchDataset("current_stream", Vector(
    ("channel", StringType, false), ("live", BooleanType, false), ("viewer_count", IntegerType, false),
    ("title", StringType, true), ("category", StringType, true), ("started_at", TimestampType, true)
  ))

  case object ChannelTotals extends TwitchDataset("channel_totals", Vector(
    ("channel", StringType, false), ("follower_count", IntegerType, false)
  ))

  case object RecentFollowers extends TwitchDataset("recent_followers", Vector(
    ("follower_name", StringType, false), ("followed_at", TimestampType, false)
  ))

  val all: Vector[TwitchDataset] = Vector(CurrentStream, ChannelTotals, RecentFollowers)

  def parse(id: String): Option[TwitchDataset] = all.find(_.id == id)
}
