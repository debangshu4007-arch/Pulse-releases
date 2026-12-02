Google Health API v4 response fixtures for GhApiTest / GhFetcherTest. Shapes follow the v4 discovery document
(https://health.googleapis.com/$discovery/rest?version=v4, rev 20261021: ListDataPointsResponse, DataPoint, Sleep, DailyRollUpDataPointsResponse,
RollUpDataPointsResponse, Exercise, Identity) and the example payloads in developers.google.com/health (endpoints, sleep, aggregate-data,
troubleshooting). Values are synthetic (Asia/Kolkata user, wake day 2026-10-27). Error bodies: ACCOUNT_NOT_LINKED is copied from the
troubleshooting guide; 401/403 use the standard google.rpc.Status + ErrorInfo shape.
