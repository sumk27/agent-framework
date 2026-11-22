# DynamoDB Multi-Table Infrastructure Module for Enterprise Agent Platform

resource "aws_dynamodb_table" "agent_specs" {
  name             = var.specs_table_name
  billing_mode     = "PAY_PER_REQUEST" # On-Demand auto-scaling
  hash_key         = "PK"
  range_key        = "SK"
  stream_enabled   = true
  stream_view_type = "NEW_AND_OLD_IMAGES"

  attribute {
    name = "PK"
    type = "S"
  }

  attribute {
    name = "SK"
    type = "S"
  }

  attribute {
    name = "GSI1PK"
    type = "S"
  }

  attribute {
    name = "GSI1SK"
    type = "S"
  }

  global_secondary_index {
    name            = "GSI1"
    hash_key        = "GSI1PK"
    range_key       = "GSI1SK"
    projection_type = "ALL"
  }

  point_in_time_recovery {
    enabled = var.enable_point_in_time_recovery
  }

  server_side_encryption {
    enabled     = true
    kms_key_arn = var.kms_key_arn
  }

  dynamic "replica" {
    for_each = var.replica_regions
    content {
      region_name            = replica.value
      kms_key_arn            = var.kms_key_arn
      point_in_time_recovery = var.enable_point_in_time_recovery
    }
  }

  tags = merge(var.tags, {
    Component = "AgentSpecRepository"
  })
}

resource "aws_dynamodb_table" "cluster_config" {
  name         = var.cluster_config_table_name
  billing_mode = "PAY_PER_REQUEST"
  hash_key     = "PK"
  range_key    = "SK"

  attribute {
    name = "PK"
    type = "S"
  }

  attribute {
    name = "SK"
    type = "S"
  }

  point_in_time_recovery {
    enabled = var.enable_point_in_time_recovery
  }

  server_side_encryption {
    enabled     = true
    kms_key_arn = var.kms_key_arn
  }

  tags = merge(var.tags, {
    Component = "ClusterConfigStore"
  })
}

resource "aws_dynamodb_table" "security_store" {
  name         = var.security_store_table_name
  billing_mode = "PAY_PER_REQUEST"
  hash_key     = "PK"
  range_key    = "SK"

  attribute {
    name = "PK"
    type = "S"
  }

  attribute {
    name = "SK"
    type = "S"
  }

  ttl {
    attribute_name = "ttl_epoch_seconds"
    enabled        = true
  }

  point_in_time_recovery {
    enabled = var.enable_point_in_time_recovery
  }

  server_side_encryption {
    enabled     = true
    kms_key_arn = var.kms_key_arn
  }

  dynamic "replica" {
    for_each = var.replica_regions
    content {
      region_name            = replica.value
      kms_key_arn            = var.kms_key_arn
      point_in_time_recovery = var.enable_point_in_time_recovery
    }
  }

  tags = merge(var.tags, {
    Component = "SecurityCredentialStore"
  })
}
