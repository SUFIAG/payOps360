# AWS WAF in front of the public ALB: a second wall for the attack classes the application
# already refuses (SQL injection, XSS, bad inputs, known-bad IPs) plus per-IP flood limits
# at the edge. The application keeps its own rate limits, validation and size limits.
#
# Set waf_enforce = false for a first week in staging to run every rule in COUNT mode,
# review the sampled requests in the console, then switch it back on.

locals {
  waf_managed_rules = [
    # name, priority, rules overridden to COUNT (false positives on this app)
    ["AWSManagedRulesAmazonIpReputationList", 10, []],
    ["AWSManagedRulesKnownBadInputsRuleSet", 20, []],
    # Payout CSV, settlement files and SAML responses exceed the 8 KB body limit of this
    # group; the API enforces its own limits (11 MB multipart, 10 MB JSON). SAML responses
    # and SAML metadata are XML that trips the body XSS rule; the API answers JSON only and
    # the console never renders HTML from data, so that rule only counts.
    ["AWSManagedRulesCommonRuleSet", 30, ["SizeRestrictions_BODY", "CrossSiteScripting_BODY"]],
    ["AWSManagedRulesSQLiRuleSet", 40, []],
    ["AWSManagedRulesLinuxRuleSet", 50, []],
  ]
}

resource "aws_wafv2_web_acl" "main" {
  name  = local.name
  scope = "REGIONAL"

  default_action {
    allow {}
  }

  # Sign-in, sign-up, password reset and MFA: 100 requests per 5 minutes per IP.
  rule {
    name     = "auth-flood"
    priority = 1
    action {
      dynamic "block" {
        for_each = var.waf_enforce ? [1] : []
        content {}
      }
      dynamic "count" {
        for_each = var.waf_enforce ? [] : [1]
        content {}
      }
    }
    statement {
      rate_based_statement {
        limit              = 100
        aggregate_key_type = "IP"
        scope_down_statement {
          byte_match_statement {
            search_string         = "/api/v1/auth/"
            positional_constraint = "STARTS_WITH"
            field_to_match {
              uri_path {}
            }
            text_transformation {
              priority = 0
              type     = "LOWERCASE"
            }
          }
        }
      }
    }
    visibility_config {
      cloudwatch_metrics_enabled = true
      metric_name                = "${local.name}-auth-flood"
      sampled_requests_enabled   = true
    }
  }

  # Everything else: 3,000 requests per 5 minutes per IP (the console polls and streams).
  rule {
    name     = "ip-flood"
    priority = 2
    action {
      dynamic "block" {
        for_each = var.waf_enforce ? [1] : []
        content {}
      }
      dynamic "count" {
        for_each = var.waf_enforce ? [] : [1]
        content {}
      }
    }
    statement {
      rate_based_statement {
        limit              = 3000
        aggregate_key_type = "IP"
      }
    }
    visibility_config {
      cloudwatch_metrics_enabled = true
      metric_name                = "${local.name}-ip-flood"
      sampled_requests_enabled   = true
    }
  }

  dynamic "rule" {
    for_each = local.waf_managed_rules
    content {
      name     = rule.value[0]
      priority = rule.value[1]
      override_action {
        dynamic "none" {
          for_each = var.waf_enforce ? [1] : []
          content {}
        }
        dynamic "count" {
          for_each = var.waf_enforce ? [] : [1]
          content {}
        }
      }
      statement {
        managed_rule_group_statement {
          vendor_name = "AWS"
          name        = rule.value[0]
          dynamic "rule_action_override" {
            for_each = rule.value[2]
            content {
              name = rule_action_override.value
              action_to_use {
                count {}
              }
            }
          }
        }
      }
      visibility_config {
        cloudwatch_metrics_enabled = true
        metric_name                = "${local.name}-${rule.value[0]}"
        sampled_requests_enabled   = true
      }
    }
  }

  visibility_config {
    cloudwatch_metrics_enabled = true
    metric_name                = local.name
    sampled_requests_enabled   = true
  }
}

resource "aws_wafv2_web_acl_association" "alb" {
  resource_arn = aws_lb.main.arn
  web_acl_arn  = aws_wafv2_web_acl.main.arn
}

# WAF requires the "aws-waf-logs-" prefix. Tokens and cookies are redacted before logging.
resource "aws_cloudwatch_log_group" "waf" {
  name              = "aws-waf-logs-${local.name}"
  retention_in_days = var.log_retention_days
  kms_key_id        = aws_kms_key.main.arn
}

resource "aws_wafv2_web_acl_logging_configuration" "main" {
  resource_arn            = aws_wafv2_web_acl.main.arn
  log_destination_configs = [aws_cloudwatch_log_group.waf.arn]
  redacted_fields {
    single_header {
      name = "authorization"
    }
  }
  redacted_fields {
    single_header {
      name = "cookie"
    }
  }
}

# A burst of blocked requests is an attack in progress (or a bad rule): page on-call.
resource "aws_cloudwatch_metric_alarm" "waf_blocked" {
  alarm_name          = "${local.name}-waf-blocked-spike"
  alarm_description   = "WAF blocked more than 500 requests in 5 minutes. Check the WAF sampled requests; see RUNBOOK.md."
  namespace           = "AWS/WAFV2"
  metric_name         = "BlockedRequests"
  dimensions          = { WebACL = aws_wafv2_web_acl.main.name, Region = data.aws_region.current.region, Rule = "ALL" }
  statistic           = "Sum"
  period              = 300
  evaluation_periods  = 1
  threshold           = 500
  comparison_operator = "GreaterThanThreshold"
  treat_missing_data  = "notBreaching"
  alarm_actions       = [aws_sns_topic.ops.arn]
  ok_actions          = [aws_sns_topic.ops.arn]
}
