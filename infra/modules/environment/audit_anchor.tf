# External anchors for the audit trail (roadmap Phase 3).
#
# Every hour the API copies the head (entry id and seal) of each tenant's audit chain to
# this bucket. S3 Object Lock in COMPLIANCE mode makes each anchor immutable for the
# retention period: nobody can overwrite or delete it, the account root included. A chain
# that was rewritten or truncated in the database (even by someone holding the HMAC key)
# then no longer matches its latest anchor, and GET /api/v1/audit/verify reports it.

resource "aws_s3_bucket" "audit_anchors" {
  bucket              = "${local.name}-audit-anchors-${data.aws_caller_identity.current.account_id}"
  object_lock_enabled = true
  # Locked objects cannot be removed before their retention ends, so this stays false.
  force_destroy = false
}

resource "aws_s3_bucket_versioning" "audit_anchors" {
  bucket = aws_s3_bucket.audit_anchors.id
  versioning_configuration {
    status = "Enabled" # required by Object Lock
  }
}

resource "aws_s3_bucket_object_lock_configuration" "audit_anchors" {
  bucket = aws_s3_bucket.audit_anchors.id
  rule {
    default_retention {
      mode = "COMPLIANCE"
      days = var.audit_anchor_retention_days
    }
  }
  depends_on = [aws_s3_bucket_versioning.audit_anchors]
}

resource "aws_s3_bucket_public_access_block" "audit_anchors" {
  bucket                  = aws_s3_bucket.audit_anchors.id
  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

resource "aws_s3_bucket_ownership_controls" "audit_anchors" {
  bucket = aws_s3_bucket.audit_anchors.id
  rule {
    object_ownership = "BucketOwnerEnforced"
  }
}

resource "aws_s3_bucket_server_side_encryption_configuration" "audit_anchors" {
  bucket = aws_s3_bucket.audit_anchors.id
  rule {
    apply_server_side_encryption_by_default {
      sse_algorithm     = "aws:kms"
      kms_master_key_id = aws_kms_key.main.arn
    }
    bucket_key_enabled = true
  }
}

# Objects can only expire after their lock has ended.
resource "aws_s3_bucket_lifecycle_configuration" "audit_anchors" {
  bucket = aws_s3_bucket.audit_anchors.id
  rule {
    id     = "expire-after-retention"
    status = "Enabled"
    filter {}
    expiration {
      days = var.audit_anchor_retention_days + 1
    }
    noncurrent_version_expiration {
      noncurrent_days = var.audit_anchor_retention_days + 1
    }
  }
}

resource "aws_s3_bucket_policy" "audit_anchors" {
  bucket = aws_s3_bucket.audit_anchors.id
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Sid       = "TlsOnly"
        Effect    = "Deny"
        Principal = "*"
        Action    = "s3:*"
        Resource  = [aws_s3_bucket.audit_anchors.arn, "${aws_s3_bucket.audit_anchors.arn}/*"]
        Condition = { Bool = { "aws:SecureTransport" = "false" } }
      },
    ]
  })
  depends_on = [aws_s3_bucket_public_access_block.audit_anchors]
}

# The API may add anchors and read them back; it cannot delete them or change their lock.
resource "aws_iam_role_policy" "backend_audit_anchors" {
  name = "audit-anchors"
  role = aws_iam_role.task["backend"].id
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Sid      = "WriteAndReadAnchors"
        Effect   = "Allow"
        Action   = ["s3:PutObject", "s3:GetObject"]
        Resource = "${aws_s3_bucket.audit_anchors.arn}/anchors/*"
      },
      {
        Sid       = "ListAnchors"
        Effect    = "Allow"
        Action    = ["s3:ListBucket"]
        Resource  = aws_s3_bucket.audit_anchors.arn
        Condition = { StringLike = { "s3:prefix" = ["anchors/*"] } }
      },
      {
        Sid      = "AnchorEncryption"
        Effect   = "Allow"
        Action   = ["kms:GenerateDataKey", "kms:Decrypt"]
        Resource = aws_kms_key.main.arn
      },
    ]
  })
}
