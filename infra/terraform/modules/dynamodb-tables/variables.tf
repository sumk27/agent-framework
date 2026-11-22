variable "specs_table_name" {
  type        = string
  default     = "agent_platform_specs"
  description = "DynamoDB table name for versioned Agent Specifications"
}

variable "cluster_config_table_name" {
  type        = string
  default     = "cluster_config"
  description = "DynamoDB table name for cluster coordinator and CAS locks"
}

variable "security_store_table_name" {
  type        = string
  default     = "agent_security_store"
  description = "DynamoDB table name for credentials, RBAC policies, and TTL revocation"
}

variable "enable_point_in_time_recovery" {
  type        = bool
  default     = true
  description = "Enable DynamoDB Point-in-Time Recovery (PITR)"
}

variable "kms_key_arn" {
  type        = string
  default     = null
  description = "KMS Customer Managed Key ARN for server-side encryption (null for AWS owned key)"
}

variable "replica_regions" {
  type        = list(string)
  default     = []
  description = "List of secondary AWS regions for active-active DynamoDB Global Tables replication"
}

variable "tags" {
  type        = map(string)
  default     = {}
  description = "Common tags for DynamoDB resources"
}
