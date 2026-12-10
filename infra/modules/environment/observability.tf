# Observability (roadmap Phase 2): traces, metrics, dashboard and SLO alarms.
#
# - The backend task runs an AWS Distro for OpenTelemetry (ADOT) collector sidecar.
#   Traces: the app sends OTLP to 127.0.0.1:4318, the collector forwards to AWS X-Ray.
#   Metrics: the collector scrapes /actuator/prometheus over loopback and writes a curated
#   set to CloudWatch (namespace PayOps360) as Embedded Metric Format logs.
# - SLOs (docs/SLO.md) are measured at the load balancer, where users feel them:
#   availability = share of requests without a 5xx; latency = p95 target response time.
#   Alarms use multi-window burn rates so a fast outage pages within minutes and a slow
#   leak still pages before the monthly error budget is gone.

locals {
  metrics_namespace = "PayOps360"
  slo = {
    availability_target = 0.999 # monthly; error budget 0.1 %
    latency_p95_seconds = 0.5
  }

  # Every name is checked against a live /actuator/prometheus scrape by the backend test
  # ObservabilityContractIT, which reads this list from this file.
  curated_metrics = [
    "payops_audit_events_total",
    "payops_audit_anchor_total",
    "payops_recon_jobs_total",
    "payops_ratelimit_fallback_total",
    "payops_live_connections",
    "hikaricp_connections_pending",
  ]

  otel_collector_config = yamlencode({
    extensions = { health_check = { endpoint = "127.0.0.1:13133" } }
    receivers = {
      otlp = { protocols = { http = { endpoint = "127.0.0.1:4318" } } }
      prometheus = {
        # Keep Prometheus names exactly as /actuator/prometheus exposes them (counters keep
        # "_total"); the filter, the EMF declarations and the alarms all use those names.
        trim_metric_suffixes = false
        config = {
          scrape_configs = [{
            job_name        = "payops360-backend"
            scrape_interval = "30s"
            metrics_path    = "/actuator/prometheus"
            static_configs  = [{ targets = ["127.0.0.1:8417"] }]
          }]
        }
      }
    }
    processors = {
      batch = {}
      # Only what the dashboard and alarms use: CloudWatch bills per metric. OTTL drops every
      # metric whose name is not listed. Request rates and latency come from the load
      # balancer (AWS/ApplicationELB), not from here.
      "filter/curated" = {
        error_mode = "ignore"
        metrics = {
          metric = ["not IsMatch(name, \"^(${join("|", local.curated_metrics)})$\")"]
        }
      }
    }
    exporters = {
      awsxray = {}
      awsemf = {
        namespace                        = local.metrics_namespace
        log_group_name                   = aws_cloudwatch_log_group.metrics.name
        dimension_rollup_option          = "NoDimensionRollup"
        resource_to_telemetry_conversion = { enabled = false }
        # Counters restart at zero with each task, so the first value seen is a real delta.
        # Without this, awsemf keeps it as a baseline and an alarm with threshold 0 misses it.
        retain_initial_value_of_delta_metric = true
        metric_declarations = [
          { dimensions = [["environment", "action", "outcome"]], metric_name_selectors = ["^payops_audit_events_total$"] },
          { dimensions = [["environment", "outcome"]], metric_name_selectors = ["^payops_recon_jobs_total$", "^payops_audit_anchor_total$"] },
          { dimensions = [["environment"]], metric_name_selectors = [
            "^payops_ratelimit_fallback_total$", "^payops_live_connections$", "^hikaricp_connections_pending$",
          ] },
        ]
      }
    }
    service = {
      extensions = ["health_check"]
      pipelines = {
        traces  = { receivers = ["otlp"], processors = ["batch"], exporters = ["awsxray"] }
        metrics = { receivers = ["prometheus"], processors = ["filter/curated", "batch"], exporters = ["awsemf"] }
      }
    }
  })

  otel_collector_container = {
    name                   = "otel-collector"
    image                  = var.otel_collector_image
    essential              = false # losing telemetry must never take the API down
    readonlyRootFilesystem = true
    user                   = "10001:10001"
    environment            = [{ name = "AOT_CONFIG_CONTENT", value = local.otel_collector_config }]
    logConfiguration = {
      logDriver = "awslogs"
      options = {
        awslogs-group         = aws_cloudwatch_log_group.app["backend"].name
        awslogs-region        = data.aws_region.current.region
        awslogs-stream-prefix = "otel"
      }
    }
  }

  # Environment the backend container needs for telemetry.
  observability_environment = [
    { name = "PAYOPS_ENVIRONMENT", value = var.environment },
    { name = "OTEL_EXPORT_ENABLED", value = "true" },
    { name = "OTEL_TRACES_SAMPLER_RATIO", value = local.is_prd ? "0.1" : "1.0" },
    { name = "LOG_FORMAT", value = "ecs" },
  ]
}

resource "aws_cloudwatch_log_group" "metrics" {
  name              = "/payops360/${var.environment}/metrics"
  retention_in_days = 30
  kms_key_id        = aws_kms_key.main.arn
}

# The collector writes traces to X-Ray and EMF logs to its own log group only.
resource "aws_iam_role_policy" "backend_telemetry" {
  name = "telemetry"
  role = aws_iam_role.task["backend"].id
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Sid      = "Traces"
        Effect   = "Allow"
        Action   = ["xray:PutTraceSegments", "xray:PutTelemetryRecords", "xray:GetSamplingRules", "xray:GetSamplingTargets"]
        Resource = "*"
      },
      {
        Sid      = "EmbeddedMetrics"
        Effect   = "Allow"
        Action   = ["logs:CreateLogStream", "logs:PutLogEvents", "logs:DescribeLogStreams"]
        Resource = "${aws_cloudwatch_log_group.metrics.arn}:*"
      },
    ]
  })
}

# ----------------------------------------------------------------------- SLO alarms

locals {
  lb_dimensions = { LoadBalancer = aws_lb.main.arn_suffix }
  # Burn-rate windows (Google SRE workbook): page on 2 % of the monthly budget in 1 hour
  # (14.4x) or 5 % in 6 hours (6x); both confirmed by a short window so they clear quickly.
  burn_windows = {
    fast = { long = 3600, short = 300, factor = 14.4 }
    slow = { long = 21600, short = 1800, factor = 6 }
  }
}

resource "aws_cloudwatch_metric_alarm" "availability_burn" {
  for_each            = local.burn_windows
  alarm_name          = "${local.name}-slo-availability-${each.key}-burn"
  alarm_description   = "Error budget of the ${local.slo.availability_target * 100}% availability SLO is burning ${each.value.factor}x too fast (docs/SLO.md)."
  comparison_operator = "GreaterThanThreshold"
  threshold           = 0
  evaluation_periods  = 1
  treat_missing_data  = "notBreaching"
  alarm_actions       = [aws_sns_topic.ops.arn]
  ok_actions          = [aws_sns_topic.ops.arn]

  # Fires when both the long and the short window exceed factor x budget.
  metric_query {
    id          = "breach"
    expression  = "IF(err_long > ${each.value.factor * (1 - local.slo.availability_target)} AND err_short > ${each.value.factor * (1 - local.slo.availability_target)}, 1, 0)"
    return_data = true
  }
  metric_query {
    id         = "err_long"
    expression = "FILL(e5_long, 0) / FILL(req_long, 1)"
  }
  metric_query {
    id         = "err_short"
    expression = "FILL(e5_short, 0) / FILL(req_short, 1)"
  }
  dynamic "metric_query" {
    for_each = {
      e5_long   = { metric = "HTTPCode_Target_5XX_Count", period = each.value.long }
      req_long  = { metric = "RequestCount", period = each.value.long }
      e5_short  = { metric = "HTTPCode_Target_5XX_Count", period = each.value.short }
      req_short = { metric = "RequestCount", period = each.value.short }
    }
    content {
      id = metric_query.key
      metric {
        namespace   = "AWS/ApplicationELB"
        metric_name = metric_query.value.metric
        dimensions  = local.lb_dimensions
        period      = metric_query.value.period
        stat        = "Sum"
      }
    }
  }
}

resource "aws_cloudwatch_metric_alarm" "latency_p95" {
  alarm_name          = "${local.name}-slo-latency-p95"
  alarm_description   = "p95 response time above ${local.slo.latency_p95_seconds * 1000} ms for 15 minutes (docs/SLO.md)."
  namespace           = "AWS/ApplicationELB"
  metric_name         = "TargetResponseTime"
  dimensions          = local.lb_dimensions
  extended_statistic  = "p95"
  period              = 300
  evaluation_periods  = 3
  datapoints_to_alarm = 3
  threshold           = local.slo.latency_p95_seconds
  comparison_operator = "GreaterThanThreshold"
  treat_missing_data  = "notBreaching"
  alarm_actions       = [aws_sns_topic.ops.arn]
  ok_actions          = [aws_sns_topic.ops.arn]
}

# --------------------------------------------------------------- operational alarms

locals {
  app_alarms = {
    # Cross-tenant e-mail enumeration attempts (EmailAvailability): normal use stays near zero.
    email-enumeration = {
      description = "More than 20 EMAIL_UNAVAILABLE audit events in 1 hour: possible cross-tenant e-mail enumeration."
      metric      = "payops_audit_events_total"
      dimensions  = { environment = var.environment, action = "EMAIL_UNAVAILABLE", outcome = "FAILURE" }
      period      = 3600
      threshold   = 20
    }
    token-reuse = {
      description = "Refresh-token reuse detected (possible token theft)."
      metric      = "payops_audit_events_total"
      dimensions  = { environment = var.environment, action = "TOKEN_REUSE_DETECTED", outcome = "DENIED" }
      period      = 300
      threshold   = 0
    }
    recon-jobs-failed = {
      description = "A reconciliation job exhausted its retries; the batch needs an operator."
      metric      = "payops_recon_jobs_total"
      dimensions  = { environment = var.environment, outcome = "failed" }
      period      = 300
      threshold   = 0
    }
    audit-anchor-failed = {
      description = "Audit chains could not be anchored to the Object Lock bucket (S3 or KMS access)."
      metric      = "payops_audit_anchor_total"
      dimensions  = { environment = var.environment, outcome = "failed" }
      period      = 3600
      threshold   = 0
    }
    redis-fallback = {
      description = "Rate limiting fell back to per-instance budgets: Redis is unreachable."
      metric      = "payops_ratelimit_fallback_total"
      dimensions  = { environment = var.environment }
      period      = 300
      threshold   = 50
    }
  }
}

resource "aws_cloudwatch_metric_alarm" "app" {
  for_each            = local.app_alarms
  alarm_name          = "${local.name}-${each.key}"
  alarm_description   = each.value.description
  namespace           = local.metrics_namespace
  metric_name         = each.value.metric
  dimensions          = each.value.dimensions
  statistic           = "Sum"
  period              = each.value.period
  evaluation_periods  = 1
  threshold           = each.value.threshold
  comparison_operator = "GreaterThanThreshold"
  treat_missing_data  = "notBreaching"
  alarm_actions       = [aws_sns_topic.ops.arn]
}

# ------------------------------------------------------------------------- dashboard

resource "aws_cloudwatch_dashboard" "main" {
  dashboard_name = local.name
  dashboard_body = jsonencode({
    widgets = [
      {
        type       = "text"
        x          = 0
        y          = 0
        width      = 24
        height     = 2
        properties = { markdown = "## PayOps360 ${var.environment}\nSLOs: availability ${local.slo.availability_target * 100}% (monthly), p95 latency < ${local.slo.latency_p95_seconds * 1000} ms. See docs/SLO.md and docs/RUNBOOK.md." }
      },
      {
        type   = "metric"
        x      = 0
        y      = 2
        width  = 12
        height = 6
        properties = {
          title  = "Availability (non-5xx share)"
          region = data.aws_region.current.region
          view   = "timeSeries"
          period = 300
          yAxis  = { left = { min = 0.99, max = 1 } }
          metrics = [
            [{ expression = "1 - FILL(e5,0)/FILL(req,1)", label = "availability", id = "a" }],
            ["AWS/ApplicationELB", "HTTPCode_Target_5XX_Count", "LoadBalancer", aws_lb.main.arn_suffix, { id = "e5", stat = "Sum", visible = false }],
            ["AWS/ApplicationELB", "RequestCount", "LoadBalancer", aws_lb.main.arn_suffix, { id = "req", stat = "Sum", visible = false }],
          ]
          annotations = { horizontal = [{ value = local.slo.availability_target, label = "SLO" }] }
        }
      },
      {
        type   = "metric"
        x      = 12
        y      = 2
        width  = 12
        height = 6
        properties = {
          title  = "Response time"
          region = data.aws_region.current.region
          view   = "timeSeries"
          period = 300
          metrics = [
            ["AWS/ApplicationELB", "TargetResponseTime", "LoadBalancer", aws_lb.main.arn_suffix, { stat = "p50", label = "p50" }],
            ["...", { stat = "p95", label = "p95" }],
            ["...", { stat = "p99", label = "p99" }],
          ]
          annotations = { horizontal = [{ value = local.slo.latency_p95_seconds, label = "p95 SLO" }] }
        }
      },
      {
        type   = "metric"
        x      = 0
        y      = 8
        width  = 8
        height = 6
        properties = {
          title  = "Requests and errors"
          region = data.aws_region.current.region
          view   = "timeSeries"
          period = 300
          stat   = "Sum"
          metrics = [
            ["AWS/ApplicationELB", "RequestCount", "LoadBalancer", aws_lb.main.arn_suffix],
            [".", "HTTPCode_Target_5XX_Count", ".", "."],
            [".", "HTTPCode_Target_4XX_Count", ".", "."],
          ]
        }
      },
      {
        type   = "metric"
        x      = 8
        y      = 8
        width  = 8
        height = 6
        properties = {
          title  = "Backend tasks"
          region = data.aws_region.current.region
          view   = "timeSeries"
          period = 300
          metrics = [
            ["AWS/ECS", "CPUUtilization", "ClusterName", aws_ecs_cluster.main.name, "ServiceName", "backend"],
            [".", "MemoryUtilization", ".", ".", ".", "."],
          ]
        }
      },
      {
        type   = "metric"
        x      = 16
        y      = 8
        width  = 8
        height = 6
        properties = {
          title  = "Database"
          region = data.aws_region.current.region
          view   = "timeSeries"
          period = 300
          metrics = [
            ["AWS/RDS", "CPUUtilization", "DBInstanceIdentifier", aws_db_instance.main.identifier],
            [".", "DatabaseConnections", ".", "."],
            [local.metrics_namespace, "hikaricp_connections_pending", "environment", var.environment, { label = "pool waits" }],
          ]
        }
      },
      {
        type   = "metric"
        x      = 0
        y      = 14
        width  = 8
        height = 6
        properties = {
          title  = "Reconciliation jobs"
          region = data.aws_region.current.region
          view   = "timeSeries"
          period = 300
          stat   = "Sum"
          metrics = [
            [local.metrics_namespace, "payops_recon_jobs_total", "environment", var.environment, "outcome", "done"],
            ["...", "retried"],
            ["...", "failed"],
          ]
        }
      },
      {
        type   = "metric"
        x      = 8
        y      = 14
        width  = 8
        height = 6
        properties = {
          title  = "Security signals"
          region = data.aws_region.current.region
          view   = "timeSeries"
          period = 3600
          stat   = "Sum"
          metrics = [
            [local.metrics_namespace, "payops_audit_events_total", "environment", var.environment, "action", "LOGIN_FAILED", "outcome", "FAILURE"],
            ["...", "EMAIL_UNAVAILABLE", ".", "FAILURE"],
            ["...", "TOKEN_REUSE_DETECTED", ".", "DENIED"],
          ]
        }
      },
      {
        type   = "metric"
        x      = 16
        y      = 14
        width  = 8
        height = 6
        properties = {
          title  = "Live streams and Redis"
          region = data.aws_region.current.region
          view   = "timeSeries"
          period = 300
          metrics = [
            [local.metrics_namespace, "payops_live_connections", "environment", var.environment, { stat = "Maximum" }],
            [".", "payops_ratelimit_fallback_total", ".", ".", { stat = "Sum", yAxis = "right" }],
            ["AWS/ElastiCache", "EngineCPUUtilization", "ReplicationGroupId", aws_elasticache_replication_group.main.id, { yAxis = "right" }],
          ]
        }
      },
    ]
  })
}
