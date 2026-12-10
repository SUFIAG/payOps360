variable "region" {
  description = "Home region. me-central-1 (UAE) keeps data in the GCC; switch to the Saudi region when your PDPL assessment requires in-kingdom hosting."
  type        = string
  default     = "me-central-1"
}

variable "github_repository" {
  description = "owner/name of the GitHub repository allowed to deploy, e.g. SUFIAG/payOps360"
  type        = string
}

variable "environments" {
  description = "GitHub environments that get a deploy role. Each role trusts only workflows running in that environment."
  type        = list(string)
  default     = ["staging", "production"]
}

variable "enable_guardduty" {
  description = "Turn on Amazon GuardDuty threat detection for this account and region. Set false if your organisation already manages GuardDuty centrally (one detector per account and region)."
  type        = bool
  default     = true
}
