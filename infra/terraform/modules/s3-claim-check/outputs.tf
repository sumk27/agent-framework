output "bucket_name" {
  value       = aws_s3_bucket.claim_check.id
  description = "Name of the claim-check S3 bucket"
}

output "bucket_arn" {
  value       = aws_s3_bucket.claim_check.arn
  description = "ARN of the claim-check S3 bucket"
}

output "bucket_domain_name" {
  value       = aws_s3_bucket.claim_check.bucket_domain_name
  description = "FQDN of the claim-check S3 bucket"
}
