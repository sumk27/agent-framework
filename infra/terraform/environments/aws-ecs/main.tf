# Production AWS ECS Multi-Cluster Environment
terraform {
  required_version = ">= 1.5.0"
  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 5.50"
    }
  }
}

provider "aws" {
  region = var.aws_region

  default_tags {
    tags = {
      Environment = var.environment
      Project     = "enterprise-agent-platform"
      ManagedBy   = "Terraform"
    }
  }
}

# =========================================================================
# Networking: VPC, Subnets & VPC Gateway Endpoints
# =========================================================================

data "aws_availability_zones" "available" {
  state = "available"
}

resource "aws_vpc" "main" {
  cidr_block           = var.vpc_cidr
  enable_dns_hostnames = true
  enable_dns_support   = true

  tags = {
    Name = "${var.environment}-agent-platform-vpc"
  }
}

# Public Subnets (ALB)
resource "aws_subnet" "public" {
  count                   = 2
  vpc_id                  = aws_vpc.main.id
  cidr_block              = cidrsubnet(var.vpc_cidr, 4, count.index)
  availability_zone       = data.aws_availability_zones.available.names[count.index]
  map_public_ip_on_launch = true

  tags = {
    Name = "${var.environment}-public-subnet-${count.index + 1}"
    Type = "Public"
  }
}

# Private App Subnets (ECS Tasks)
resource "aws_subnet" "private" {
  count             = 2
  vpc_id            = aws_vpc.main.id
  cidr_block        = cidrsubnet(var.vpc_cidr, 4, count.index + 2)
  availability_zone = data.aws_availability_zones.available.names[count.index]

  tags = {
    Name = "${var.environment}-private-subnet-${count.index + 1}"
    Type = "PrivateApp"
  }
}

# Internet Gateway & NAT Gateway
resource "aws_internet_gateway" "gw" {
  vpc_id = aws_vpc.main.id
  tags = {
    Name = "${var.environment}-igw"
  }
}

resource "aws_eip" "nat" {
  domain = "vpc"
}

resource "aws_nat_gateway" "nat" {
  allocation_id = aws_eip.nat.id
  subnet_id     = aws_subnet.public[0].id

  tags = {
    Name = "${var.environment}-nat-gateway"
  }
}

# Route Tables
resource "aws_route_table" "public" {
  vpc_id = aws_vpc.main.id
  route {
    cidr_block = "0.0.0.0/0"
    gateway_id = aws_internet_gateway.gw.id
  }
}

resource "aws_route_table" "private" {
  vpc_id = aws_vpc.main.id
  route {
    cidr_block     = "0.0.0.0/0"
    nat_gateway_id = aws_nat_gateway.nat.id
  }
}

resource "aws_route_table_association" "public" {
  count          = 2
  subnet_id      = aws_subnet.public[count.index].id
  route_table_id = aws_route_table.public.id
}

resource "aws_route_table_association" "private" {
  count          = 2
  subnet_id      = aws_subnet.private[count.index].id
  route_table_id = aws_route_table.private.id
}

# VPC Gateway Endpoints for DynamoDB & S3 (Zero NAT Data Costs!)
resource "aws_vpc_endpoint" "dynamodb" {
  vpc_id            = aws_vpc.main.id
  service_name      = "com.amazonaws.${var.aws_region}.dynamodb"
  vpc_endpoint_type = "Gateway"
  route_table_ids   = [aws_route_table.private.id]

  tags = {
    Name = "${var.environment}-dynamodb-endpoint"
  }
}

resource "aws_vpc_endpoint" "s3" {
  vpc_id            = aws_vpc.main.id
  service_name      = "com.amazonaws.${var.aws_region}.s3"
  vpc_endpoint_type = "Gateway"
  route_table_ids   = [aws_route_table.private.id]

  tags = {
    Name = "${var.environment}-s3-endpoint"
  }
}

# =========================================================================
# Security Groups (Zero-Trust Microsegmentation)
# =========================================================================

resource "aws_security_group" "alb" {
  name        = "${var.environment}-alb-sg"
  description = "Public ingress from internet to ALB"
  vpc_id      = aws_vpc.main.id

  ingress {
    from_port   = 80
    to_port     = 80
    protocol    = "tcp"
    cidr_blocks = ["0.0.0.0/0"]
  }

  egress {
    from_port   = 0
    to_port     = 0
    protocol    = "-1"
    cidr_blocks = ["0.0.0.0/0"]
  }
}

resource "aws_security_group" "control_plane" {
  name        = "${var.environment}-control-plane-sg"
  description = "Allows ingress from ALB only"
  vpc_id      = aws_vpc.main.id

  ingress {
    from_port       = 8080
    to_port         = 8080
    protocol        = "tcp"
    security_groups = [aws_security_group.alb.id]
  }

  egress {
    from_port   = 0
    to_port     = 0
    protocol    = "-1"
    cidr_blocks = ["0.0.0.0/0"]
  }
}

resource "aws_security_group" "python_worker" {
  name        = "${var.environment}-python-worker-sg"
  description = "Allows ingress strictly from control plane nodes"
  vpc_id      = aws_vpc.main.id

  ingress {
    from_port       = 8000
    to_port         = 8000
    protocol        = "tcp"
    security_groups = [aws_security_group.control_plane.id]
  }

  egress {
    from_port   = 0
    to_port     = 0
    protocol    = "-1"
    cidr_blocks = ["0.0.0.0/0"]
  }
}

resource "aws_security_group" "web_ui" {
  name        = "${var.environment}-web-ui-sg"
  description = "Allows ingress from ALB"
  vpc_id      = aws_vpc.main.id

  ingress {
    from_port       = 80
    to_port         = 80
    protocol        = "tcp"
    security_groups = [aws_security_group.alb.id]
  }

  egress {
    from_port   = 0
    to_port     = 0
    protocol    = "-1"
    cidr_blocks = ["0.0.0.0/0"]
  }
}

# =========================================================================
# Service Discovery (AWS Cloud Map Private DNS)
# =========================================================================

resource "aws_service_discovery_private_dns_namespace" "agent_dns" {
  name        = "agentplatform.local"
  description = "Private DNS namespace for agent execution worker fleet"
  vpc         = aws_vpc.main.id
}

resource "aws_service_discovery_service" "worker_discovery" {
  name = "worker"

  dns_config {
    namespace_id = aws_service_discovery_private_dns_namespace.agent_dns.id
    dns_records {
      ttl  = 10
      type = "A"
    }
    routing_policy = "MULTIVALUE"
  }

  health_check_custom_config {
    failure_threshold = 1
  }
}

# =========================================================================
# Subsystem Modules
# =========================================================================

module "dynamodb" {
  source = "../../modules/dynamodb-tables"

  specs_table_name          = "${var.environment}_agent_platform_specs"
  cluster_config_table_name = "${var.environment}_cluster_config"
  security_store_table_name = "${var.environment}_agent_security_store"
}

module "s3_claim_check" {
  source = "../../modules/s3-claim-check"

  bucket_name = "${var.environment}-agent-platform-claimcheck-${var.aws_region}"
}

module "iam" {
  source = "../../modules/iam-irsa"

  environment               = var.environment
  dynamodb_table_arns       = [
    module.dynamodb.specs_table_arn,
    module.dynamodb.cluster_config_table_arn,
    module.dynamodb.security_store_table_arn
  ]
  s3_claim_check_bucket_arn = module.s3_claim_check.bucket_arn
}

module "alb" {
  source = "../../modules/alb-ingress"

  alb_name              = "${var.environment}-agent-alb"
  vpc_id                = aws_vpc.main.id
  public_subnet_ids     = aws_subnet.public[*].id
  alb_security_group_id = aws_security_group.alb.id
}

module "ecs" {
  source = "../../modules/ecs-cluster"

  cluster_name                    = "${var.environment}-agent-platform"
  environment                     = var.environment
  aws_region                      = var.aws_region
  private_subnet_ids              = aws_subnet.private[*].id
  control_plane_security_group_id = aws_security_group.control_plane.id
  worker_security_group_id        = aws_security_group.python_worker.id
  web_ui_security_group_id        = aws_security_group.web_ui.id

  execution_role_arn              = module.iam.ecs_execution_role_arn
  task_role_arn                   = module.iam.task_role_arn

  control_plane_image             = var.control_plane_image
  python_worker_image             = var.python_worker_image
  web_ui_image                    = var.web_ui_image

  control_plane_target_group_arn  = module.alb.control_plane_target_group_arn
  web_ui_target_group_arn         = module.alb.web_ui_target_group_arn
  worker_service_registry_arn     = aws_service_discovery_service.worker_discovery.arn
  worker_service_discovery_url    = "http://worker.agentplatform.local:8000"

  redis_uri                       = var.redis_uri
  kafka_bootstrap_servers         = var.kafka_bootstrap_servers
  temporal_target                 = var.temporal_target
  qdrant_url                      = var.qdrant_url
}
