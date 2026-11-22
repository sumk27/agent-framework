# S3 Claim Check Bucket Module for Payloads > 256KB

resource "aws_s3_bucket" "claim_check" {
  bucket        = var.bucket_name
  force_destroy = var.force_destroy

  tags = merge(var.tags, {
    Component = "S3ClaimCheckStore"
  })
}

resource "aws_s3_bucket_versioning" "claim_check" {
  bucket = aws_s3_bucket.claim_check.id
  versioning_configuration {
    status = var.versioning_enabled ? "Enabled" : "Suspended"
  }
}

resource "aws_s3_bucket_server_side_encryption_configuration" "claim_check" {
  bucket = aws_s3_bucket.claim_check.id

  rule {
    apply_server_side_encryption_by_default {
      sse_algorithm     = var.kms_key_arn != null ? "aws:kms" : "AES256"
      kms_master_key_id = var.kms_key_arn
    }
    bucket_key_enabled = true
  }
}

resource "aws_s3_bucket_public_access_block" "claim_check" {
  bucket = aws_s3_bucket.claim_check.id

  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

resource "aws_s3_bucket_lifecycle_configuration" "claim_check" {
  bucket = aws_s3_bucket.claim_check.id

  rule {
    id     = "expire-ephemeral-snapshots"
    status = "Enabled"

    filter {
      prefix = "snapshots/"
    }

    expiration {
      days = var.snapshot_expiration_days
    }
  }

  rule {
    id     = "transition-payloads-to-ia"
    status = "Enabled"

    filter {
      prefix = ""
    }

    transition {
      days          = 30
      storage_class = "STANDARD_IA"
    }

    expiration {
      days = var.payload_expiration_days
    }
  }
}
