package com.helio.domain.features

import com.helio.domain.model.UserTier
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import scala.collection.mutable.ArrayBuffer

/** HEL-2216 D1/D2: the pure resolver. No server, no database. */
class FeatureFlagResolverSpec extends AnyWordSpec with Matchers {

  private val Tiers = Vector[UserTier](UserTier.Free, UserTier.Beta, UserTier.Owner)

  private final class Captured {
    val warns = ArrayBuffer.empty[String]
    val infos = ArrayBuffer.empty[String]
    val log   = FeatureFlagLog(w => warns += w, i => infos += i)
  }

  private val Alpha = FeatureFlag("alpha", "A test flag.", Set(UserTier.Beta))
  private val Beta  = FeatureFlag("beta", "Another test flag.", Set.empty)
  private val Flags = Vector(Alpha, Beta)

  "the shipped config object" should {
    "have unique, non-empty, camelCase names" in {
      val names = FeatureFlags.all.map(_.name)
      names.distinct shouldBe names
      names.foreach { n =>
        n should not be empty
        n should fullyMatch regex "[a-z][A-Za-z0-9]*"
      }
      FeatureFlags.all.foreach(_.description should not be empty)
    }

    "list every declared flag in `all`" in {
      val declared = FeatureFlags.getClass.getDeclaredMethods.filter(m => m.getParameterCount == 0 && classOf[FeatureFlag].isAssignableFrom(m.getReturnType))
      declared should not be empty
      val listed = FeatureFlags.all.map(_.name).toSet
      declared.map(m => m.invoke(FeatureFlags).asInstanceOf[FeatureFlag].name).foreach(n => listed should contain(n))
    }

    "answer every declared flag, always present, in forTier" in {
      Tiers.foreach(t => FeatureFlagResolver.default.forTier(t).keySet shouldBe FeatureFlags.all.map(_.name).toSet)
    }
  }

  "isOn / forTier" should {
    "be on only for the tiers the flag names" in {
      val r = FeatureFlagResolver.build(Flags, log = FeatureFlagLog.Silent)
      r.isOn(Alpha, UserTier.Beta) shouldBe true
      r.isOn(Alpha, UserTier.Free) shouldBe false
      r.isOn(Alpha, UserTier.Owner) shouldBe false
      Tiers.foreach(t => r.isOn(Beta, t) shouldBe false)
      r.forTier(UserTier.Beta) shouldBe Map("alpha" -> true, "beta" -> false)
      r.forTier(UserTier.Free) shouldBe Map("alpha" -> false, "beta" -> false)
    }

    "be on for all tiers when the flag names all three" in {
      val all = FeatureFlag("everyone", "On for all.", Set(UserTier.Free, UserTier.Beta, UserTier.Owner))
      val r   = FeatureFlagResolver.build(Vector(all), log = FeatureFlagLog.Silent)
      Tiers.foreach(t => r.isOn(all, t) shouldBe true)
    }
  }

  "the HELIO_FEATURE_FLAGS override" should {
    "turn a flag on for the named tiers" in {
      val c = new Captured
      val r = FeatureFlagResolver.build(Flags, Some("beta=free,owner"), log = c.log)
      r.isOn(Beta, UserTier.Free) shouldBe true
      r.isOn(Beta, UserTier.Owner) shouldBe true
      r.isOn(Beta, UserTier.Beta) shouldBe false
      c.warns shouldBe empty
      c.infos.count(_.contains("beta")) shouldBe 1
    }

    "turn a flag off for everyone with `none`, leaving flags it does not name alone" in {
      val r = FeatureFlagResolver.build(Flags, Some("alpha=none"), log = FeatureFlagLog.Silent)
      Tiers.foreach(t => r.isOn(Alpha, t) shouldBe false)
      val untouched = FeatureFlagResolver.build(Flags, Some("beta=owner"), log = FeatureFlagLog.Silent)
      untouched.isOn(Alpha, UserTier.Beta) shouldBe true
    }

    "apply several flags separated by semicolons" in {
      val r = FeatureFlagResolver.build(Flags, Some("alpha=owner;beta=free"), log = FeatureFlagLog.Silent)
      r.isOn(Alpha, UserTier.Owner) shouldBe true
      r.isOn(Alpha, UserTier.Beta) shouldBe false
      r.isOn(Beta, UserTier.Free) shouldBe true
    }

    "ignore an unknown flag or tier with one warning each and keep booting" in {
      val c = new Captured
      val r = FeatureFlagResolver.build(Flags, Some("nope=owner;alpha=wizard,owner;;garbage"), log = c.log)
      r.isOn(Alpha, UserTier.Owner) shouldBe true
      c.warns.count(_.contains("nope")) shouldBe 1
      c.warns.count(_.contains("wizard")) shouldBe 1
      c.warns.count(_.contains("garbage")) shouldBe 1
    }

    "treat a blank override as no override" in {
      val c = new Captured
      val r = FeatureFlagResolver.build(Flags, Some("  "), log = c.log)
      r.isOn(Alpha, UserTier.Beta) shouldBe true
      c.warns shouldBe empty
    }
  }

  "readiness" should {
    "resolve a flag that is on for any tier but not ready to off for every tier, with exactly one warning naming the setting but no value" in {
      val c = new Captured
      val r = FeatureFlagResolver.build(Flags, readiness = Map("alpha" -> Readiness.Missing(Vector("SOME_SETTING"))), log = c.log)
      Tiers.foreach(t => r.isOn(Alpha, t) shouldBe false)
      r.forTier(UserTier.Beta)("alpha") shouldBe false
      c.warns.size shouldBe 1
      c.warns.head should include("alpha")
      c.warns.head should include("SOME_SETTING")
    }

    "not warn for a flag that is off for everyone, even if its setup is missing" in {
      val c = new Captured
      FeatureFlagResolver.build(Flags, readiness = Map("beta" -> Readiness.Missing(Vector("X"))), log = c.log)
      c.warns shouldBe empty
    }

    "leave a ready flag alone" in {
      val r = FeatureFlagResolver.build(Flags, readiness = Map("alpha" -> Readiness.Ready), log = FeatureFlagLog.Silent)
      r.isOn(Alpha, UserTier.Beta) shouldBe true
    }

    "apply readiness AFTER the override" in {
      val c = new Captured
      val r = FeatureFlagResolver.build(Flags, Some("beta=owner"), Map("beta" -> Readiness.Missing(Vector("X"))), c.log)
      r.isOn(Beta, UserTier.Owner) shouldBe false
      c.warns.size shouldBe 1
    }
  }

  "onForAnyTier" should {
    "say whether any tier has the flag on" in {
      val r = FeatureFlagResolver.build(Flags, log = FeatureFlagLog.Silent)
      r.onForAnyTier(Alpha) shouldBe true
      r.onForAnyTier(Beta) shouldBe false
    }
  }
}
