# Services — Alerts — Delivery

Channels that take a newly fired alert outside the database: `AlertNotification`, the `AlertDeliveryChannel` trait and
`AlertDeliveryDispatcher`. The engine tells the dispatcher once per new firing and does not wait. No channel is registered
yet; email (HEL-532) and push (HEL-526) each add one to the list in `ApiRoutesPipelineWiring`.

Does NOT hold: the in-app inbox. Its entry is written in the event's own transaction (`infrastructure/persistence/alerts/`).
