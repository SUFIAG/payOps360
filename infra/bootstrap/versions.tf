terraform {
  required_version = ">= 1.11"
  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 6.0"
    }
  }
  # First apply uses local state. Then uncomment, fill in the bucket created here, and run
  # `terraform init -migrate-state` so the bootstrap state lives in S3 too.
  # backend "s3" {
  #   bucket       = "payops360-tfstate-<account-id>"
  #   key          = "bootstrap/terraform.tfstate"
  #   region       = "me-central-1"
  #   encrypt      = true
  #   use_lockfile = true
  # }
}

provider "aws" {
  region = var.region
  default_tags {
    tags = { Project = "payops360", ManagedBy = "terraform", Stack = "bootstrap" }
  }
}
