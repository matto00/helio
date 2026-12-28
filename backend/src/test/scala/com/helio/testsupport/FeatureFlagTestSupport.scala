package com.helio.testsupport

import com.helio.domain.features.{FeatureFlagLog, FeatureFlagResolver}
import com.helio.domain.model.{UserId, UserTier}
import com.helio.services.features.FeatureGate

import scala.concurrent.Future

/** HEL-2216 D2b: the explicit resolvers specs hand `ApiRoutes` and the services. A spec that exercises Sheets passes `sheetsOn` as set-up and an "off" spec
 *  passes `sheetsOff`; neither follows the shipped `onFor`, so turning the flag on in `FeatureFlags.scala` leaves the suite green. */
object FeatureFlagTestSupport {

  private def sheets(tiers: String): FeatureFlagResolver =
    FeatureFlagResolver.build(
      overrideSpec = Some(s"googleSheets=$tiers;gcsSource=$tiers;bigquerySource=$tiers;s3Source=$tiers;webhookSource=$tiers;twitchSource=$tiers;snowflakeSource=$tiers"),
      log = FeatureFlagLog.Silent
    )

  /** HEL-2252: only `bigquerySource` set for `tiers`; every other flag follows its shipped default. */
  private def bigQuery(tiers: String): FeatureFlagResolver =
    FeatureFlagResolver.build(overrideSpec = Some(s"bigquerySource=$tiers"), log = FeatureFlagLog.Silent)

  /** BigQuery on for free, beta and owner. */
  val bigQueryOn: FeatureFlagResolver = bigQuery("free,beta,owner")

  /** BigQuery off for every tier, stated explicitly. */
  val bigQueryOff: FeatureFlagResolver = bigQuery("none")

  val bigQueryOnGate: FeatureGate  = gate(bigQueryOn)
  val bigQueryOffGate: FeatureGate = gate(bigQueryOff)

  /** HEL-564: only `gcsSource` on for `tiers`; every other flag follows its shipped default. */
  private def gcs(tiers: String): FeatureFlagResolver =
    FeatureFlagResolver.build(overrideSpec = Some(s"gcsSource=$tiers"), log = FeatureFlagLog.Silent)

  /** Cloud Storage on for free, beta and owner (Sheets unchanged). */
  val gcsOn: FeatureFlagResolver = gcs("free,beta,owner")

  /** Cloud Storage off for every tier, stated explicitly. */
  val gcsOff: FeatureFlagResolver = gcs("none")

  val gcsOnGate: FeatureGate  = gate(gcsOn)
  val gcsOffGate: FeatureGate = gate(gcsOff)

  /** Google Sheets on for free, beta and owner. */
  val sheetsOn: FeatureFlagResolver = sheets("free,beta,owner")

  /** Google Sheets on for the owner tier only. */
  val sheetsOwnerOnly: FeatureFlagResolver = sheets("owner")

  /** Google Sheets off for every tier, stated explicitly: it must not follow the shipped `onFor`, so editing that one line never changes it. */
  val sheetsOff: FeatureFlagResolver = sheets("none")

  /** A gate whose every user has `tier`. */
  def gate(resolver: FeatureFlagResolver, tier: UserTier = UserTier.Free): FeatureGate =
    new FeatureGate(resolver, (_: UserId) => Future.successful(Some(tier)))

  val sheetsOnGate: FeatureGate = gate(sheetsOn)
}
