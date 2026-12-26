package com.helio.infrastructure.persistence.pipelines

/** HEL-604 (design D7a): the time bounds of a delivery-armed auto-run.
 *
 *  @param debounceSeconds the earliest a delivery's run is due after it (the dataset writes' window)
 *  @param pipelineSeconds the least time from a pipeline's last auto-run start to its next delivery-armed due time
 *  @param ownerSeconds    the least time between two delivery-armed due times, or a due time and an auto-run start, of
 *                         one owner's pipelines (15 s: at most 4 of the owner's 10 runs per 60 s) */
final case class DeliverySpacing(
    debounceSeconds: Long = DeliverySpacing.DefaultDebounceSeconds,
    pipelineSeconds: Long = DeliverySpacing.DefaultPipelineSeconds,
    ownerSeconds: Long = DeliverySpacing.DefaultOwnerSeconds
)

object DeliverySpacing {
  val DefaultDebounceSeconds: Long = 5L
  val DefaultPipelineSeconds: Long = 60L
  val DefaultOwnerSeconds: Long    = 15L

  /** `DATASET_WRITE_DEBOUNCE_SECONDS` and `WEBHOOK_AUTO_RUN_MIN_SPACING_SECONDS`: each a whole number >= 1, else its default. */
  def fromEnv(env: Map[String, String] = sys.env): DeliverySpacing = {
    def positive(name: String, default: Long): Long = env.get(name).flatMap(_.trim.toLongOption).filter(_ >= 1).getOrElse(default)
    DeliverySpacing(
      debounceSeconds = positive("DATASET_WRITE_DEBOUNCE_SECONDS", DefaultDebounceSeconds),
      pipelineSeconds = positive("WEBHOOK_AUTO_RUN_MIN_SPACING_SECONDS", DefaultPipelineSeconds)
    )
  }
}
