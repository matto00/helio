# Persistence — Sources

Data-source and image-upload persistence.

Holds: `DataSourceRepository`, `ImageUploadRepository`, `StoredObjectDeletionRepository`.

`DataSourceRepository` keeps its class, constructor and companion in `DataSourceRepository.scala` and mixes in self-typed, package-private traits (`DataSourceReadOps`, `DataSourceWriteOps`, `DataSourceWriteBackOps`, `DataSourceAppendOps`, `DataSourceRowOps`, `DataSourceSchemaOps`); they hold only defs, the vals stay in the class.

`StoredObjectDeletionRepository` is the privileged-pool access to the `stored_object_deletions` queue (V128, V132): the
dual claim (legacy `claimed_at` lease plus new-style `not_before`/`lease_until`), the batched `classify` guard
(authoritative vs derived holders of a key), `defer`, `recordFailure` and the app-side `enqueue`.

Does NOT hold: repositories for other domains (this directory's tables only),
or business logic/validation (that belongs in `services/sources/`). The ACL
triad (`findById`/`findByIdOwned`/`findByIdInternal`, CONTRIBUTING.md)
applies here same as every other persistence subdirectory.
