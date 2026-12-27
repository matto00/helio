package com.helio.domain.features

import com.helio.domain.model.UserTier
import org.slf4j.LoggerFactory

/** Whether the setup a flag needs is in place (given at wiring time; the resolver never reads the environment itself). */
sealed trait Readiness

object Readiness {
  case object Ready                                     extends Readiness
  /** `settings` are setting NAMES only, never values. */
  final case class Missing(settings: Vector[String]) extends Readiness
}

/** Where the resolver reports startup warnings and applied overrides. */
final case class FeatureFlagLog(warn: String => Unit, info: String => Unit)

object FeatureFlagLog {
  private val logger = LoggerFactory.getLogger("com.helio.domain.features.FeatureFlags")

  val Slf4j: FeatureFlagLog   = FeatureFlagLog(m => logger.warn(m), m => logger.info(m))
  val Silent: FeatureFlagLog  = FeatureFlagLog(_ => (), _ => ())
}

/** HEL-2216 D2: the only thing any route, service or response asks about a flag. Pure (no IO, no environment): built once at startup by
 *  `FeatureFlagWiring` from [[FeatureFlags.all]], the `HELIO_FEATURE_FLAGS` override and a readiness map.
 *
 *  - Override format `name=tier,tier;name=none` (`none`: off for all); flags not named keep the config object's value. An unknown flag name,
 *    an unknown tier or a malformed entry is ignored with one WARN each: a typo must not take production down.
 *  - A flag that is on for any tier (after the override) while its setup is [[Readiness.Missing]] resolves off for every tier, with one WARN
 *    naming the flag and the missing setting names. */
final class FeatureFlagResolver private (flags: Vector[FeatureFlag], effective: Map[String, Set[UserTier]]) {

  def isOn(flag: FeatureFlag, tier: UserTier): Boolean = effective.get(flag.name).exists(_.contains(tier))

  /** Every declared flag, always present, as the plain on/off answers the app receives. */
  def forTier(tier: UserTier): Map[String, Boolean] = flags.map(f => f.name -> isOn(f, tier)).toMap

  def onForAnyTier(flag: FeatureFlag): Boolean = effective.get(flag.name).exists(_.nonEmpty)

  /** The tiers `flag` is on for (HEL-2257: the background Twitch validation claims only their grants). */
  def tiersOn(flag: FeatureFlag): Set[UserTier] = effective.getOrElse(flag.name, Set.empty)
}

object FeatureFlagResolver {

  private val Tiers: Map[String, UserTier] = Map("free" -> UserTier.Free, "beta" -> UserTier.Beta, "owner" -> UserTier.Owner)

  def build(
      flags: Vector[FeatureFlag] = FeatureFlags.all,
      overrideSpec: Option[String] = None,
      readiness: Map[String, Readiness] = Map.empty,
      log: FeatureFlagLog = FeatureFlagLog.Slf4j
  ): FeatureFlagResolver = {
    val overridden = applyOverride(flags, overrideSpec, log)
    val checked = overridden.map { case (name, tiers) =>
      readiness.get(name) match {
        case Some(Readiness.Missing(settings)) if tiers.nonEmpty =>
          log.warn(s"Feature flag '$name' is on but its setup is missing (${settings.mkString(", ")}); it is OFF for every tier until it is set")
          name -> Set.empty[UserTier]
        case _ => name -> tiers
      }
    }
    new FeatureFlagResolver(flags, checked)
  }

  /** The shipped default: the config object as written, every flag ready, nothing logged. */
  val default: FeatureFlagResolver = build(log = FeatureFlagLog.Silent)

  private def applyOverride(flags: Vector[FeatureFlag], spec: Option[String], log: FeatureFlagLog): Map[String, Set[UserTier]] = {
    val base = flags.map(f => f.name -> f.onFor).toMap
    spec.map(_.trim).filter(_.nonEmpty).fold(base) { text =>
      text.split(';').map(_.trim).filter(_.nonEmpty).foldLeft(base) { (acc, entry) =>
        entry.split("=", 2).map(_.trim) match {
          case Array(name, tierList) if name.nonEmpty && tierList.nonEmpty =>
            if (!acc.contains(name)) {
              log.warn(s"HELIO_FEATURE_FLAGS: ignoring unknown flag '$name'")
              acc
            } else {
              val tiers = parseTiers(name, tierList, log)
              log.info(s"HELIO_FEATURE_FLAGS: flag '$name' is on for ${if (tiers.isEmpty) "nobody" else tiers.map(label).toVector.sorted.mkString(", ")}")
              acc.updated(name, tiers)
            }
          case _ =>
            log.warn(s"HELIO_FEATURE_FLAGS: ignoring malformed entry '$entry' (expected name=tier,tier or name=none)")
            acc
        }
      }
    }
  }

  private def parseTiers(flag: String, list: String, log: FeatureFlagLog): Set[UserTier] =
    if (list.equalsIgnoreCase("none")) Set.empty
    else
      list.split(',').map(_.trim).filter(_.nonEmpty).toSet[String].flatMap { raw =>
        Tiers.get(raw.toLowerCase) match {
          case some @ Some(_) => some
          case None =>
            log.warn(s"HELIO_FEATURE_FLAGS: ignoring unknown tier '$raw' for flag '$flag'")
            None
        }
      }

  private def label(tier: UserTier): String = UserTier.asString(tier)
}
