variable "bucket_name" {
  type        = string
  description = "Globally unique name for the S3 claim-check storage bucket"
}

variable "force_destroy" {
  type        = bool
  default     = false
  description = "Allow deletion of non-empty bucket (set true only for dev/testing)"
}

variable "versioning_enabled" {
  type        = bool
  default     = true
  description = "Enable object versioning"
}

variable "kms_key_arn" {
  type        = string
  default     = null
  description = "KMS Customer Managed Key ARN for encryption"
}

variable "snapshot_expiration_days" {
  type        = number
  default     = 7
  description = "Days before ephemeral agent run state snapshots expire"
}

variable "payload_expiration_days" {
  type        = number
  default     = 90
  description = "Days before historical tool payloads > 256KB expire"
}

variable "tags" {
  type        = map(string)
  default     = {}
  description = "Resource tags"
}
