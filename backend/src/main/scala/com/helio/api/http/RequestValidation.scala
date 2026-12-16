package com.helio.api.http

import com.helio.api.protocols.auth.{CreateApiTokenRequest, LoginRequest, RedeemInviteCodeRequest, RegisterRequest}
import com.helio.domain.panels.ChartTypes
import com.helio.domain.util.EmailNormalizer
import com.helio.services.auth.ApiTokenService

import java.nio.charset.StandardCharsets

object RequestValidation {

  private val EmailRegex = """^[^@]+@[^@]+\.[^@]+$""".r
  private val MinPasswordLength = 8

  /** HEL-1852: returns the request with its email normalised (trimmed, lower-cased) BEFORE format
   *  validation, and rejects an address that still holds whitespace or a control character. */
  def validateRegisterRequest(raw: RegisterRequest): Either[String, RegisterRequest] = {
    val req = raw.copy(email = EmailNormalizer.normalize(raw.email))
    if (req.email.isBlank || req.password.isBlank)
      Left("email and password are required")
    else if (EmailRegex.findFirstIn(req.email).isEmpty || EmailNormalizer.hasWhitespaceOrControl(req.email))
      Left("invalid email format")
    else
      passwordProblem(req.password).fold[Either[String, RegisterRequest]](Right(req))(Left(_))
  }

  /** HEL-1716: the sign-up address rule (normalised, well-formed, no whitespace or control character) for a caller that has no
   *  password to validate. `None` when the address would not be accepted at sign-up. */
  def validEmail(raw: String): Option[String] = {
    val email = EmailNormalizer.normalize(raw)
    if (email.isBlank || EmailRegex.findFirstIn(email).isEmpty || EmailNormalizer.hasWhitespaceOrControl(email)) None else Some(email)
  }

  /** HEL-1716 D11: the one password rule for a NEW password (sign-up and password reset). bcrypt ignores bytes past 72 and the
   *  library throws past 71 characters with the password in the exception text, so a new password is at most 71 UTF-8 bytes. */
  def passwordProblem(password: String): Option[String] =
    if (password.isBlank) Some("email and password are required")
    else if (password.length < MinPasswordLength) Some(s"password must be at least $MinPasswordLength characters")
    else if (password.getBytes(StandardCharsets.UTF_8).length > MaxPasswordBytes) Some(s"password must be at most $MaxPasswordBytes bytes (UTF-8)")
    else None

  val MaxPasswordBytes = 71

  def validateLoginRequest(raw: LoginRequest): Either[String, LoginRequest] = {
    val req = raw.copy(email = EmailNormalizer.normalize(raw.email))
    if (req.email.isBlank || req.password.isBlank)
      Left("email and password are required")
    else
      Right(req)
  }

  val MaxExpressionLength  = 500
  val DefaultDashboardName = "Untitled Dashboard"
  val DefaultPanelTitle = "Untitled Panel"
  val DefaultDashboardBackground = "transparent"
  val DefaultDashboardGridBackground = "transparent"
  val DefaultPanelBackground = "transparent"
  val DefaultPanelColor = "inherit"
  val MinTransparency = 0.0
  val MaxTransparency = 1.0

  def normalizeDashboardName(name: Option[String]): String =
    normalizeText(name, DefaultDashboardName)

  def normalizePanelTitle(title: Option[String]): String =
    normalizeText(title, DefaultPanelTitle)

  def normalizeDashboardBackground(background: Option[String]): String =
    normalizeText(background, DefaultDashboardBackground)

  def normalizeDashboardGridBackground(background: Option[String]): String =
    normalizeText(background, DefaultDashboardGridBackground)

  def normalizePanelBackground(background: Option[String]): String =
    normalizeText(background, DefaultPanelBackground)

  def normalizePanelColor(color: Option[String]): String =
    normalizeText(color, DefaultPanelColor)

  def normalizeTransparency(transparency: Option[Double]): Double =
    transparency
      .map(value => math.max(MinTransparency, math.min(MaxTransparency, value)))
      .getOrElse(MinTransparency)

  def normalizeLayoutCoordinate(value: Int): Int =
    math.max(0, value)

  def normalizeLayoutSpan(value: Int): Int =
    math.max(1, value)

  private val ValidImageFitValues = Set("contain", "cover", "fill")

  def validateImageFit(imageFit: Option[String]): Either[String, Option[String]] =
    imageFit match {
      case None      => Right(None)
      case Some(fit) if ValidImageFitValues.contains(fit) => Right(Some(fit))
      case Some(fit) => Left("Invalid imageFit value. Valid values: contain, cover, fill")
    }

  private val ValidDividerOrientationValues = Set("horizontal", "vertical")

  def validateDividerOrientation(orientation: Option[String]): Either[String, Option[String]] =
    orientation match {
      case None                                                            => Right(None)
      case Some(o) if ValidDividerOrientationValues.contains(o)           => Right(Some(o))
      case Some(o) => Left("Invalid dividerOrientation value. Valid values: horizontal, vertical")
    }

  def validateChartType(chartType: Option[String]): Either[String, Option[String]] =
    chartType match {
      case None                                          => Right(None)
      case Some(t) if ChartTypes.AllSet.contains(t)  => Right(Some(t))
      case Some(t) => Left(s"Invalid chartType value. Valid values: ${ChartTypes.AllList}")
    }

  val ValidTableDensityValues = Set("condensed", "normal", "spacious")

  def validateTableDensity(density: Option[String]): Either[String, Option[String]] =
    density match {
      case None                                            => Right(None)
      case Some(d) if ValidTableDensityValues.contains(d)  => Right(Some(d))
      case Some(d) => Left("Invalid density value. Valid values: condensed, normal, spacious")
    }

  // HEL-904 task 3.6/3.10a: `validateTimelineSort` removed — `TimelinePanel`/
  // `TimelineOptions` no longer exist and no caller remains (the
  // `ProposalPanelSupport.validatePanel` gate that called this was deleted
  // alongside the other retired kind-valued predicates).

  /** HEL-366: max length of the free-form `tag` field on data sources,
   *  pipelines, and DataTypes — mirrors the DB `CHECK (length(tag) <= 200)`
   *  (V73) so an over-length tag surfaces as a curated 400 before it ever
   *  reaches the DB constraint. */
  val MaxTagLength = 200

  def validateTag(tag: Option[String]): Either[String, Option[String]] =
    tag match {
      case Some(t) if t.length > MaxTagLength => Left(s"tag must be at most $MaxTagLength characters")
      case other                              => Right(other)
    }

  val MaxApiTokenNameLength = 100

  def validateCreateApiTokenRequest(req: CreateApiTokenRequest): Either[String, CreateApiTokenRequest] =
    if (req.name.isBlank)
      Left("name is required")
    else if (req.name.trim.length > MaxApiTokenNameLength)
      Left(s"name must be at most $MaxApiTokenNameLength characters")
    else if (req.expiresInDays.exists(_ < 1))
      Left("expiresInDays must be a positive number of days")
    else if (req.expiresInDays.exists(_ > ApiTokenService.MaxExpiryDays))
      Left(s"expiresInDays must be at most ${ApiTokenService.MaxExpiryDays}")
    // HEL-369: `scopedPipelineIds` present-but-empty is rejected outright
    // (a scope with no pipelines can never trigger anything, so it is a
    // caller mistake, not a legitimate "scope to nothing"); blank ids inside
    // a non-empty array are rejected the same way. Ownership/editor-role
    // validation happens in ApiTokenService.create (needs repository access
    // this pure function doesn't have).
    else if (req.scopedPipelineIds.exists(_.isEmpty))
      Left("scopedPipelineIds must not be empty when present")
    else if (req.scopedPipelineIds.exists(_.exists(_.isBlank)))
      Left("scopedPipelineIds must not contain blank ids")
    else
      Right(req)

  private def normalizeText(value: Option[String], defaultValue: String): String =
    value.map(_.trim).filter(_.nonEmpty).getOrElse(defaultValue)

  /** HEL-698 design.md D5: `ConverseRequest.idempotencyKey` normalization — trimmed, a blank value
   *  treated as absent (a client sending `""` should behave exactly like sending no key at all,
   *  never a literal empty-string idempotency key), longer than `MaxIdempotencyKeyLength` rejected
   *  outright (bound junk, mirrors this file's own normalize-first posture). */
  val MaxIdempotencyKeyLength = 128

  def validateIdempotencyKey(key: Option[String]): Either[String, Option[String]] = {
    val trimmed = key.map(_.trim).filter(_.nonEmpty)
    trimmed match {
      case Some(k) if k.length > MaxIdempotencyKeyLength =>
        Left(s"idempotencyKey must be at most $MaxIdempotencyKeyLength characters")
      case other => Right(other)
    }
  }

  /** HEL-704 tasks.md 4.2 -- `POST /api/beta-access/redeem`'s `code` field: trimmed, required
   *  (unlike `validateIdempotencyKey` above, a blank code is a hard 400, not "treat as absent" --
   *  there is no meaningful redeem-with-no-code request), length-bounded (design.md D7) so bound
   *  junk never reaches `TokenHashing.sha256Hex`. */
  val MaxInviteCodeLength = 128

  def validateRedeemInviteCodeRequest(req: RedeemInviteCodeRequest): Either[String, RedeemInviteCodeRequest] = {
    val trimmed = req.code.trim
    if (trimmed.isEmpty)
      Left("code is required")
    else if (trimmed.length > MaxInviteCodeLength)
      Left(s"code must be at most $MaxInviteCodeLength characters")
    else
      Right(req.copy(code = trimmed))
  }
}
