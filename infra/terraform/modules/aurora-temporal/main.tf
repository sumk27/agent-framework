# Amazon Aurora PostgreSQL Serverless v2 for Temporal Workflow State Persistence

resource "aws_db_subnet_group" "temporal" {
  name        = "${var.environment}-temporal-db-subnet-group"
  subnet_ids  = var.database_subnet_ids
  description = "Subnet group for Temporal Aurora PostgreSQL database"

  tags = var.tags
}

resource "aws_rds_cluster" "temporal" {
  cluster_identifier      = "${var.environment}-temporal-cluster"
  engine                  = "aurora-postgresql"
  engine_mode             = "provisioned"
  engine_version          = var.postgres_version
  database_name           = var.database_name
  master_username         = var.master_username
  master_password         = var.master_password
  db_subnet_group_name    = aws_db_subnet_group.temporal.name
  vpc_security_group_ids  = [var.db_security_group_id]
  storage_encrypted       = true
  kms_key_id              = var.kms_key_arn
  deletion_protection     = var.deletion_protection
  backup_retention_period = var.backup_retention_period
  preferred_backup_window = "02:00-03:00"

  serverlessv2_scaling_configuration {
    min_capacity = var.min_acu # e.g. 0.5 ACU (1 GB RAM)
    max_capacity = var.max_acu # e.g. 8.0 ACU (16 GB RAM)
  }

  tags = merge(var.tags, {
    Component = "TemporalWorkflowDatabase"
  })
}

resource "aws_rds_cluster_instance" "temporal_instances" {
  count               = var.cluster_instance_count
  identifier          = "${var.environment}-temporal-node-${count.index + 1}"
  cluster_identifier  = aws_rds_cluster.temporal.id
  instance_class      = "db.serverless"
  engine              = aws_rds_cluster.temporal.engine
  engine_version      = aws_rds_cluster.temporal.engine_version
  publicly_accessible = false

  tags = var.tags
}
