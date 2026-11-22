#!/usr/bin/env bash
set -euo pipefail

# Local AWS Initialization Script for DynamoDB Local & MinIO/S3
DYNAMODB_ENDPOINT="${DYNAMODB_ENDPOINT:-http://localhost:8000}"
AWS_REGION="${AWS_REGION:-us-east-1}"
AWS_ACCESS_KEY_ID="${AWS_ACCESS_KEY_ID:-localKey}"
AWS_SECRET_ACCESS_KEY="${AWS_SECRET_ACCESS_KEY:-localSecret}"

export AWS_ACCESS_KEY_ID
export AWS_SECRET_ACCESS_KEY
export AWS_DEFAULT_REGION="$AWS_REGION"

echo "==> Bootstrapping Local DynamoDB Tables at ${DYNAMODB_ENDPOINT}..."

# 1. agent_platform_specs table
aws --endpoint-url="$DYNAMODB_ENDPOINT" dynamodb create-table \
  --table-name agent_platform_specs \
  --attribute-definitions \
      AttributeName=PK,AttributeType=S \
      AttributeName=SK,AttributeType=S \
      AttributeName=GSI1PK,AttributeType=S \
      AttributeName=GSI1SK,AttributeType=S \
  --key-schema \
      AttributeName=PK,KeyType=HASH \
      AttributeName=SK,KeyType=RANGE \
  --global-secondary-indexes '[
      {
          "IndexName": "GSI1",
          "KeySchema": [
              {"AttributeName": "GSI1PK", "KeyType": "HASH"},
              {"AttributeName": "GSI1SK", "KeyType": "RANGE"}
          ],
          "Projection": {"ProjectionType": "ALL"}
      }
  ]' \
  --billing-mode PAY_PER_REQUEST || echo "Table agent_platform_specs already exists"

# 2. cluster_config table
aws --endpoint-url="$DYNAMODB_ENDPOINT" dynamodb create-table \
  --table-name cluster_config \
  --attribute-definitions \
      AttributeName=PK,AttributeType=S \
      AttributeName=SK,AttributeType=S \
  --key-schema \
      AttributeName=PK,KeyType=HASH \
      AttributeName=SK,KeyType=RANGE \
  --billing-mode PAY_PER_REQUEST || echo "Table cluster_config already exists"

# 3. agent_security_store table
aws --endpoint-url="$DYNAMODB_ENDPOINT" dynamodb create-table \
  --table-name agent_security_store \
  --attribute-definitions \
      AttributeName=PK,AttributeType=S \
      AttributeName=SK,AttributeType=S \
  --key-schema \
      AttributeName=PK,KeyType=HASH \
      AttributeName=SK,KeyType=RANGE \
  --billing-mode PAY_PER_REQUEST || echo "Table agent_security_store already exists"

echo "==> Local DynamoDB tables bootstrapped successfully!"
