variable "region" {
  type    = string
  default = "me-central-1"
}

variable "dr_region" {
  description = "Backup copies go here (production). Pick a region your data-residency assessment allows."
  type        = string
  default     = "eu-central-1"
}

variable "domain_name" {
  type    = string
  default = "staging.payops360.example"
}

variable "certificate_arn" {
  description = "ACM certificate for domain_name in var.region"
  type        = string
}

variable "backend_image" {
  description = "<account>.dkr.ecr.<region>.amazonaws.com/payops360/backend:<git-sha>"
  type        = string
}

variable "frontend_image" {
  description = "<account>.dkr.ecr.<region>.amazonaws.com/payops360/frontend:<git-sha>"
  type        = string
}

variable "smtp_host" {
  type    = string
  default = ""
}

variable "alarm_email" {
  type    = string
  default = ""
}

variable "operator_organization_id" {
  description = "Organisation ID allowed to manage the public status page (Phase 5b)"
  type        = string
  default     = ""
}

variable "waf_enforce" {
  description = "Block requests that match a WAF rule. false = COUNT mode while tuning."
  type        = bool
  default     = true
}
