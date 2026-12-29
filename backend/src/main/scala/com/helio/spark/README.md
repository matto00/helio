# Pipeline run cache

`PipelineRunCache`, the in-memory store of pipeline run state that every run writes and the run-status route reads.

The package keeps the name `com.helio.spark` from before HEL-2309 removed Apache Spark from the backend. Nothing here
runs on Spark.

**Belongs here:** nothing new. Run execution lives in `services.pipelines` and `domain.engine`.
