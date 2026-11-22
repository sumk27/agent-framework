# IAM Roles & Dual ECS Task / Kubernetes IRSA Policy Module

# 1. ECS Task Execution Role (Pulling images, writing logs, decrypting secrets)
resource "aws_iam_role" "ecs_execution_role" {
  name = "${var.environment}-agent-platform-ecs-execution-role"

  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Action = "sts:AssumeRole"
        Effect = "Allow"
        Principal = {
          Service = "ecs-tasks.amazonaws.com"
        }
      }
    ]
  })

  tags = var.tags
}

resource "aws_iam_role_policy_attachment" "ecs_execution_standard" {
  role       = aws_iam_role.ecs_execution_role.name
  policy_arn = "arn:aws:iam::aws:policy/service-role/AmazonECSTaskExecutionRolePolicy"
}

# 2. Dual Task Role / EKS IRSA Service Account Role
data "aws_iam_policy_document" "task_assume_policy" {
  statement {
    effect  = "Allow"
    actions = ["sts:AssumeRole"]
    principals {
      type        = "Service"
      identifiers = ["ecs-tasks.amazonaws.com"]
    }
  }

  dynamic "statement" {
    for_each = var.oidc_provider_arn != null ? [1] : []
    content {
      effect  = "Allow"
      actions = ["sts:AssumeRoleWithWebIdentity"]
      principals {
        type        = "Federated"
        identifiers = [var.oidc_provider_arn]
      }
      condition {
        test     = "StringEquals"
        variable = "${var.oidc_provider_url}:sub"
        values   = ["system:serviceaccount:${var.k8s_namespace}:${var.k8s_service_account}"]
      }
    }
  }
}

resource "aws_iam_role" "agent_task_role" {
  name               = "${var.environment}-agent-platform-task-role"
  assume_role_policy = data.aws_iam_policy_document.task_assume_policy.json
  tags               = var.tags
}

# 3. Least-Privilege Data Plane Access Policy (DynamoDB + S3 Claim-Check)
resource "aws_iam_policy" "data_plane_access" {
  name        = "${var.environment}-agent-platform-dataplane-policy"
  description = "Scoped DynamoDB, S3 Claim-Check, and KMS permissions for Agent Platform"

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = concat([
      {
        Sid    = "DynamoDBTableAccess"
        Effect = "Allow"
        Action = [
          "dynamodb:GetItem",
          "dynamodb:PutItem",
          "dynamodb:UpdateItem",
          "dynamodb:DeleteItem",
          "dynamodb:Query",
          "dynamodb:Scan",
          "dynamodb:BatchGetItem",
          "dynamodb:BatchWriteItem"
        ]
        Resource = concat(
          var.dynamodb_table_arns,
          [for arn in var.dynamodb_table_arns : "${arn}/index/*"]
        )
      },
      {
        Sid    = "S3ClaimCheckAccess"
        Effect = "Allow"
        Action = [
          "s3:GetObject",
          "s3:PutObject",
          "s3:DeleteObject",
          "s3:ListBucket"
        ]
        Resource = [
          var.s3_claim_check_bucket_arn,
          "${var.s3_claim_check_bucket_arn}/*"
        ]
      }
    ], var.kms_key_arn != null ? [
      {
        Sid    = "KMSDecryptionAccess"
        Effect = "Allow"
        Action = [
          "kms:Decrypt",
          "kms:GenerateDataKey"
        ]
        Resource = [var.kms_key_arn]
      }
    ] : [])
  })

  tags = var.tags
}

resource "aws_iam_role_policy_attachment" "task_role_data_plane" {
  role       = aws_iam_role.agent_task_role.name
  policy_arn = aws_iam_policy.data_plane_access.arn
}
