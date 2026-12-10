variable "environment" {
  description = "staging or production"
  type        = string
  validation {
    condition     = contains(["staging", "production"], var.environment)
    error_message = "environment must be staging or production"
  }
}

variable "vpc_cidr" {
  description = "A /16 for this environment, e.g. 10.40.0.0/16"
  type        = string
}

variable "az_count" {
  description = "Availability zones to spread subnets, tasks and the database across"
  type        = number
  default     = 2
}

variable "single_nat_gateway" {
  description = "One NAT gateway for all AZs (cheaper, not AZ-redundant). Use false in production."
  type        = bool
  default     = true
}

variable "domain_name" {
  description = "Public host name of the web console, e.g. app.payops360.io"
  type        = string
}

variable "certificate_arn" {
  description = "ACM certificate for domain_name, in this region"
  type        = string
}

variable "backend_image" {
  description = "Initial backend image (repository:tag). CI deploys later releases."
  type        = string
}

variable "frontend_image" {
  description = "Initial frontend image (repository:tag). Must be built with BACKEND_URL=http://backend:8417."
  type        = string
}

variable "backend" {
  description = "Backend task size and count"
  type        = object({ cpu = number, memory = number, desired_count = number })
  default     = { cpu = 1024, memory = 2048, desired_count = 2 }
}

variable "frontend" {
  description = "Frontend task size and count"
  type        = object({ cpu = number, memory = number, desired_count = number })
  default     = { cpu = 512, memory = 1024, desired_count = 2 }
}

variable "db" {
  description = "RDS PostgreSQL settings"
  type = object({
    instance_class        = string
    allocated_storage     = number
    max_allocated_storage = number
    multi_az              = bool
    backup_retention_days = number
    deletion_protection   = bool
  })
}

variable "otel_collector_image" {
  description = "AWS Distro for OpenTelemetry collector image (sidecar of the backend task); pin a version"
  type        = string
  default     = "public.ecr.aws/aws-observability/aws-otel-collector:v0.43.3"
}

variable "cache" {
  description = "ElastiCache Redis: node type and number of replicas (0 = single node, no failover)"
  type        = object({ node_type = string, replicas = number })
  default     = { node_type = "cache.t4g.small", replicas = 0 }
}

variable "db_password_version" {
  description = "Increase by one to generate and set a new database password (see docs/DEPLOYMENT.md, rotation)."
  type        = number
  default     = 1
}

variable "backup" {
  description = "AWS Backup plan: daily and monthly recovery points; optional copy to a second region"
  type = object({
    daily_retention_days   = number
    monthly_retention_days = number
    copy_to_dr_region      = bool
  })
}

variable "log_retention_days" {
  type    = number
  default = 90
}

variable "alarm_email" {
  description = "Receives backup-failure notifications. Empty to skip the subscription."
  type        = string
  default     = ""
}

variable "smtp_host" {
  description = "SMTP host for e-mail (e.g. email-smtp.<region>.amazonaws.com for SES). Empty: e-mails are logged without content."
  type        = string
  default     = ""
}

variable "audit_anchor_retention_days" {
  description = "Object Lock (compliance mode) retention of audit chain anchors. Anchors cannot be deleted before this ends."
  type        = number
  default     = 2557 # 7 years, as the monthly backups
}

variable "operator_organization_id" {
  description = "ID of the organisation that runs PayOps360 and may publish status-page incidents (Phase 5b). Empty: nobody can."
  type        = string
  default     = ""
}

variable "waf_enforce" {
  description = "Block requests that match a WAF rule. Set false to run every rule in COUNT mode while tuning (staging, first week)."
  type        = bool
  default     = true
}
