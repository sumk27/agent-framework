# Production AWS ECS Multi-Cluster & Fargate Graviton Module

resource "aws_ecs_cluster" "main" {
  name = var.cluster_name

  setting {
    name  = "containerInsights"
    value = "enabled"
  }

  tags = var.tags
}

resource "aws_ecs_cluster_capacity_providers" "main" {
  cluster_name = aws_ecs_cluster.main.name

  capacity_providers = ["FARGATE", "FARGATE_SPOT"]

  default_capacity_provider_strategy {
    capacity_provider = "FARGATE"
    weight            = 1
    base              = 1
  }

  default_capacity_provider_strategy {
    capacity_provider = "FARGATE_SPOT"
    weight            = 3
  }
}

# =========================================================================
# CloudWatch Log Groups
# =========================================================================

resource "aws_cloudwatch_log_group" "control_plane" {
  name              = "/ecs/${var.cluster_name}/control-plane"
  retention_in_days = var.log_retention_days
  kms_key_id        = var.kms_key_arn
  tags              = var.tags
}

resource "aws_cloudwatch_log_group" "python_worker" {
  name              = "/ecs/${var.cluster_name}/python-worker"
  retention_in_days = var.log_retention_days
  kms_key_id        = var.kms_key_arn
  tags              = var.tags
}

resource "aws_cloudwatch_log_group" "web_ui" {
  name              = "/ecs/${var.cluster_name}/web-ui"
  retention_in_days = var.log_retention_days
  kms_key_id        = var.kms_key_arn
  tags              = var.tags
}

# =========================================================================
# Control-Plane Task Definition (Java 25 LTS + Spring Boot 4 on Graviton ARM64)
# =========================================================================

resource "aws_ecs_task_definition" "control_plane" {
  family                   = "${var.cluster_name}-control-plane"
  network_mode             = "awsvpc"
  requires_compatibilities = ["FARGATE"]
  cpu                      = var.control_plane_cpu
  memory                   = var.control_plane_memory
  execution_role_arn       = var.execution_role_arn
  task_role_arn            = var.task_role_arn

  runtime_platform {
    operating_system_family = "LINUX"
    cpu_architecture        = "ARM64" # Graviton3 / Graviton4 optimized
  }

  container_definitions = jsonencode([
    {
      name      = "control-plane"
      image     = var.control_plane_image
      essential = true
      portMappings = [
        {
          containerPort = 8080
          hostPort      = 8080
          protocol      = "tcp"
        }
      ]
      environment = concat([
        { name = "PORT", value = "8080" },
        { name = "SPRING_PROFILES_ACTIVE", value = "cluster" },
        { name = "NODE_ID", value = "${var.cluster_name}-control" },
        { name = "DYNAMODB_ENDPOINT", value = var.dynamodb_endpoint },
        { name = "REDIS_URI", value = var.redis_uri },
        { name = "KAFKA_BOOTSTRAP_SERVERS", value = var.kafka_bootstrap_servers },
        { name = "TEMPORAL_TARGET", value = var.temporal_target },
        { name = "QDRANT_URL", value = var.qdrant_url },
        { name = "WORKER_ENDPOINTS", value = var.worker_service_discovery_url },
        { name = "JAVA_TOOL_OPTIONS", value = "-XX:+UseZGC -XX:+EnableDynamicAgentLoading -Djava.security.egd=file:/dev/./urandom" }
      ], var.extra_control_plane_env)
      logConfiguration = {
        logDriver = "awslogs"
        options = {
          "awslogs-group"         = aws_cloudwatch_log_group.control_plane.name
          "awslogs-region"        = var.aws_region
          "awslogs-stream-prefix" = "control-plane"
        }
      }
      healthCheck = {
        command     = ["CMD-SHELL", "curl -f http://localhost:8080/actuator/health/liveness || exit 1"]
        interval    = 15
        timeout     = 5
        retries     = 3
        startPeriod = 20
      }
    }
  ])

  tags = var.tags
}

# =========================================================================
# Python AI Worker Task Definition (FastAPI + Tool Sandbox on Graviton ARM64)
# =========================================================================

resource "aws_ecs_task_definition" "python_worker" {
  family                   = "${var.cluster_name}-python-worker"
  network_mode             = "awsvpc"
  requires_compatibilities = ["FARGATE"]
  cpu                      = var.python_worker_cpu
  memory                   = var.python_worker_memory
  execution_role_arn       = var.execution_role_arn
  task_role_arn            = var.task_role_arn

  runtime_platform {
    operating_system_family = "LINUX"
    cpu_architecture        = "ARM64"
  }

  container_definitions = jsonencode([
    {
      name      = "python-worker"
      image     = var.python_worker_image
      essential = true
      portMappings = [
        {
          containerPort = 8000
          hostPort      = 8000
          protocol      = "tcp"
        }
      ]
      environment = [
        { name = "PORT", value = "8000" },
        { name = "ENVIRONMENT", value = var.environment }
      ]
      logConfiguration = {
        logDriver = "awslogs"
        options = {
          "awslogs-group"         = aws_cloudwatch_log_group.python_worker.name
          "awslogs-region"        = var.aws_region
          "awslogs-stream-prefix" = "python-worker"
        }
      }
      healthCheck = {
        command     = ["CMD-SHELL", "curl -f http://localhost:8000/health || exit 1"]
        interval    = 10
        timeout     = 3
        retries     = 3
        startPeriod = 5
      }
    }
  ])

  tags = var.tags
}

# =========================================================================
# Web UI Task Definition (React + Vite + Nginx on Graviton ARM64)
# =========================================================================

resource "aws_ecs_task_definition" "web_ui" {
  family                   = "${var.cluster_name}-web-ui"
  network_mode             = "awsvpc"
  requires_compatibilities = ["FARGATE"]
  cpu                      = 256
  memory                   = 512
  execution_role_arn       = var.execution_role_arn
  task_role_arn            = var.task_role_arn

  runtime_platform {
    operating_system_family = "LINUX"
    cpu_architecture        = "ARM64"
  }

  container_definitions = jsonencode([
    {
      name      = "web-ui"
      image     = var.web_ui_image
      essential = true
      portMappings = [
        {
          containerPort = 80
          hostPort      = 80
          protocol      = "tcp"
        }
      ]
      logConfiguration = {
        logDriver = "awslogs"
        options = {
          "awslogs-group"         = aws_cloudwatch_log_group.web_ui.name
          "awslogs-region"        = var.aws_region
          "awslogs-stream-prefix" = "web-ui"
        }
      }
      healthCheck = {
        command     = ["CMD-SHELL", "curl -f http://localhost:80/ || exit 1"]
        interval    = 15
        timeout     = 3
        retries     = 3
        startPeriod = 5
      }
    }
  ])

  tags = var.tags
}

# =========================================================================
# ECS Services & Auto-Scaling
# =========================================================================

resource "aws_ecs_service" "control_plane" {
  name            = "${var.cluster_name}-control-plane"
  cluster         = aws_ecs_cluster.main.id
  task_definition = aws_ecs_task_definition.control_plane.arn
  desired_count   = var.control_plane_desired_count

  capacity_provider_strategy {
    capacity_provider = "FARGATE"
    weight            = 100
    base              = 2
  }

  network_configuration {
    subnets          = var.private_subnet_ids
    security_groups  = [var.control_plane_security_group_id]
    assign_public_ip = false
  }

  load_balancer {
    target_group_arn = var.control_plane_target_group_arn
    container_name   = "control-plane"
    container_port   = 8080
  }

  deployment_controller {
    type = "ECS"
  }

  deployment_circuit_breaker {
    enable   = true
    rollback = true
  }

  lifecycle {
    ignore_changes = [desired_count]
  }

  tags = var.tags
}

resource "aws_ecs_service" "python_worker" {
  name            = "${var.cluster_name}-python-worker"
  cluster         = aws_ecs_cluster.main.id
  task_definition = aws_ecs_task_definition.python_worker.arn
  desired_count   = var.python_worker_desired_count

  capacity_provider_strategy {
    capacity_provider = "FARGATE"
    weight            = 1
    base              = 1
  }

  capacity_provider_strategy {
    capacity_provider = "FARGATE_SPOT"
    weight            = 4 # 80% Spot fleet for maximum cost savings on compute
  }

  network_configuration {
    subnets          = var.private_subnet_ids
    security_groups  = [var.worker_security_group_id]
    assign_public_ip = false
  }

  service_registries {
    registry_arn = var.worker_service_registry_arn
  }

  deployment_circuit_breaker {
    enable   = true
    rollback = true
  }

  lifecycle {
    ignore_changes = [desired_count]
  }

  tags = var.tags
}

resource "aws_ecs_service" "web_ui" {
  name            = "${var.cluster_name}-web-ui"
  cluster         = aws_ecs_cluster.main.id
  task_definition = aws_ecs_task_definition.web_ui.arn
  desired_count   = 2

  capacity_provider_strategy {
    capacity_provider = "FARGATE"
    weight            = 1
    base              = 2
  }

  network_configuration {
    subnets          = var.private_subnet_ids
    security_groups  = [var.web_ui_security_group_id]
    assign_public_ip = false
  }

  load_balancer {
    target_group_arn = var.web_ui_target_group_arn
    container_name   = "web-ui"
    container_port   = 80
  }

  deployment_circuit_breaker {
    enable   = true
    rollback = true
  }

  tags = var.tags
}

# =========================================================================
# Application Auto-Scaling for Control-Plane & Python Workers
# =========================================================================

resource "aws_appautoscaling_target" "control_plane_scale_target" {
  max_capacity       = var.control_plane_max_count
  min_capacity       = var.control_plane_desired_count
  resource_id        = "service/${aws_ecs_cluster.main.name}/${aws_ecs_service.control_plane.name}"
  scalable_dimension = "ecs:service:DesiredCount"
  service_namespace  = "ecs"
}

resource "aws_appautoscaling_policy" "control_plane_cpu_policy" {
  name               = "control-plane-cpu-target-tracking"
  policy_type        = "TargetTrackingScaling"
  resource_id        = aws_appautoscaling_target.control_plane_scale_target.resource_id
  scalable_dimension = aws_appautoscaling_target.control_plane_scale_target.scalable_dimension
  service_namespace  = aws_appautoscaling_target.control_plane_scale_target.service_namespace

  target_tracking_scaling_policy_configuration {
    predefined_metric_specification {
      predefined_metric_type = "ECSServiceAverageCPUUtilization"
    }
    target_value       = 70.0
    scale_in_cooldown  = 300
    scale_out_cooldown = 60
  }
}

resource "aws_appautoscaling_target" "worker_scale_target" {
  max_capacity       = var.python_worker_max_count
  min_capacity       = var.python_worker_desired_count
  resource_id        = "service/${aws_ecs_cluster.main.name}/${aws_ecs_service.python_worker.name}"
  scalable_dimension = "ecs:service:DesiredCount"
  service_namespace  = "ecs"
}

resource "aws_appautoscaling_policy" "worker_cpu_policy" {
  name               = "worker-cpu-target-tracking"
  policy_type        = "TargetTrackingScaling"
  resource_id        = aws_appautoscaling_target.worker_scale_target.resource_id
  scalable_dimension = aws_appautoscaling_target.worker_scale_target.scalable_dimension
  service_namespace  = aws_appautoscaling_target.worker_scale_target.service_namespace

  target_tracking_scaling_policy_configuration {
    predefined_metric_specification {
      predefined_metric_type = "ECSServiceAverageCPUUtilization"
    }
    target_value       = 65.0
    scale_in_cooldown  = 180
    scale_out_cooldown = 30
  }
}
