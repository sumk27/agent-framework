variable "environment" {
  type        = string
  default     = "prod"
  description = "Environment name"
}

variable "dynamodb_table_arns" {
  type        = list(string)
  description = "List of DynamoDB table ARNs to grant read/write access"
}

variable "s3_claim_check_bucket_arn" {
  type        = string
  description = "ARN of the S3 claim-check storage bucket"
}

variable "kms_key_arn" {
  type        = string
  default     = null
  description = "Optional KMS key ARN for encryption/decryption"
}

variable "oidc_provider_arn" {
  type        = string
  default     = null
  description = "EKS OIDC Provider ARN for IRSA (null if deploying only on ECS)"
}

variable "oidc_provider_url" {
  type        = string
  default     = null
  description = "EKS OIDC Provider URL without https:// for IRSA"
}

variable "k8s_namespace" {
  type        = string
  default     = "agent-platform"
  description = "Kubernetes namespace for IRSA service account"
}

variable "k8s_service_account" {
  type        = string
  default     = "agent-control-plane"
  description = "Kubernetes service account name for IRSA"
}

variable "tags" {
  type        = map(string)
  default     = {}
  description = "Resource tags"
}
