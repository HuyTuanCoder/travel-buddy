# =============================================================================
# ROOT CONFIGURATION
# This single file defines your entire architecture.
# It behaves as Alpha or Prod depending on which .tfvars file you pass!
# =============================================================================

terraform {
  required_version = ">= 1.5.0"
  required_providers {
    google = {
      source  = "hashicorp/google"
      version = "~> 5.0"
    }
  }
}

provider "google" {
  project = var.project_id
  region  = var.region
}

locals {
  registry = "${var.region}-docker.pkg.dev/${var.project_id}/travel-buddy"
}

# =============================================================================
# STEP 1: Infrastructure (Cloud SQL, Redis, VM, Secrets)
# =============================================================================
module "infra" {
  source = "./modules/infra"

  env        = var.env
  project_id = var.project_id
  region     = var.region

  # Sized dynamically based on the .tfvars file
  db_tier         = var.db_tier
  db_ha           = var.db_ha
  db_disk_size    = var.db_disk_size
  db_password     = var.db_password
  redis_memory_gb = var.redis_memory_gb
  vm_machine_type = var.vm_machine_type

  rabbitmq_password = var.rabbitmq_password

  # External API keys from Secret Manager
  app_secrets = {
    jwt-secret         = var.jwt_secret
    google-maps-key    = var.google_maps_api_key
    tavily-key         = var.tavily_api_key
    langfuse-public    = var.langfuse_public_key
    langfuse-secret    = var.langfuse_secret_key
  }
}

# =============================================================================
# STEP 2: Application Services (Cloud Run)
# =============================================================================

module "api_gateway" {
  source = "./modules/app"

  env              = var.env
  name             = "api-gateway"
  image            = "${local.registry}/api-gateway:${var.image_tag}"
  port             = 8000
  allow_public     = true
  min_instances    = var.app_min_instances
  max_instances    = var.app_max_instances
  vpc_connector_id = module.infra.vpc_connector_id

  env_vars = {
    SERVER_PORT = "8000"
    JAVA_OPTS   = "-Xmx256m -Xms256m"
  }

  secret_env_vars = {
    JWT_SECRET = module.infra.secret_ids["jwt-secret"]
  }
}

module "auth_service" {
  source = "./modules/app"
  env              = var.env
  name             = "auth-service"
  image            = "${local.registry}/auth-service:${var.image_tag}"
  port             = 8002
  min_instances    = var.app_min_instances
  max_instances    = var.app_max_instances
  vpc_connector_id = module.infra.vpc_connector_id
  env_vars = {
    SPRING_DATASOURCE_URL      = "${module.infra.db_connection_url}?currentSchema=auth"
    SPRING_DATASOURCE_USERNAME = "travelbuddy_user"
    SERVER_PORT                = "8002"
    JAVA_OPTS                  = "-Xmx256m -Xms256m"
  }
  secret_env_vars = {
    SPRING_DATASOURCE_PASSWORD = module.infra.secret_ids["jwt-secret"]
    JWT_SECRET                 = module.infra.secret_ids["jwt-secret"]
  }
}

module "user_service" {
  source = "./modules/app"
  env              = var.env
  name             = "user-service"
  image            = "${local.registry}/user-service:${var.image_tag}"
  port             = 8001
  min_instances    = var.app_min_instances
  max_instances    = var.app_max_instances
  vpc_connector_id = module.infra.vpc_connector_id
  env_vars = {
    SPRING_DATASOURCE_URL      = "${module.infra.db_connection_url}?currentSchema=app_user"
    SPRING_DATASOURCE_USERNAME = "travelbuddy_user"
    SERVER_PORT                = "8001"
    JAVA_OPTS                  = "-Xmx256m -Xms256m"
  }
  secret_env_vars = {
    SPRING_DATASOURCE_PASSWORD = module.infra.secret_ids["jwt-secret"]
  }
}

module "expense_service" {
  source = "./modules/app"
  env              = var.env
  name             = "expense-service"
  image            = "${local.registry}/expense-service:${var.image_tag}"
  port             = 8003
  min_instances    = var.app_min_instances
  max_instances    = var.app_max_instances
  vpc_connector_id = module.infra.vpc_connector_id
  env_vars = {
    SPRING_DATASOURCE_URL      = "${module.infra.db_connection_url}?currentSchema=expense"
    SPRING_DATASOURCE_USERNAME = "travelbuddy_user"
    SERVER_PORT                = "8003"
    JAVA_OPTS                  = "-Xmx256m -Xms256m"
  }
  secret_env_vars = {
    SPRING_DATASOURCE_PASSWORD = module.infra.secret_ids["jwt-secret"]
  }
}

module "itinerary_service" {
  source = "./modules/app"
  env              = var.env
  name             = "itinerary-service"
  image            = "${local.registry}/itinerary-service:${var.image_tag}"
  port             = 8004
  min_instances    = var.app_min_instances
  max_instances    = var.app_max_instances
  vpc_connector_id = module.infra.vpc_connector_id
  env_vars = {
    SPRING_DATASOURCE_URL      = "${module.infra.db_connection_url}?currentSchema=itinerary"
    SPRING_DATASOURCE_USERNAME = "travelbuddy_user"
    SERVER_PORT                = "8004"
    GRPC_SERVER_PORT           = "9091"
    JAVA_OPTS                  = "-Xmx256m -Xms256m"
    GRPC_CLIENT_LOCATION_SERVICE_ADDRESS          = "PLACEHOLDER_WIRED_AFTER_APPLY"
    GRPC_CLIENT_LOCATION_SERVICE_NEGOTIATION_TYPE = "PLAINTEXT"
  }
  secret_env_vars = {
    SPRING_DATASOURCE_PASSWORD = module.infra.secret_ids["jwt-secret"]
  }
}

module "location_service" {
  source = "./modules/app"
  env              = var.env
  name             = "location-service"
  image            = "${local.registry}/location-service:${var.image_tag}"
  port             = 8005
  min_instances    = var.app_min_instances
  max_instances    = var.app_max_instances
  vpc_connector_id = module.infra.vpc_connector_id
  env_vars = {
    SPRING_DATASOURCE_URL      = "${module.infra.db_connection_url}?currentSchema=location"
    SPRING_DATASOURCE_USERNAME = "travelbuddy_user"
    SERVER_PORT                = "8005"
    GRPC_SERVER_PORT           = "9090"
    JAVA_OPTS                  = "-Xmx256m -Xms256m"
  }
  secret_env_vars = {
    SPRING_DATASOURCE_PASSWORD = module.infra.secret_ids["jwt-secret"]
    GOOGLE_MAPS_API_KEY        = module.infra.secret_ids["google-maps-key"]
  }
}

module "notification_service" {
  source = "./modules/app"
  env              = var.env
  name             = "notification-service"
  image            = "${local.registry}/notification-service:${var.image_tag}"
  port             = 8006
  min_instances    = var.app_min_instances
  max_instances    = var.app_max_instances
  vpc_connector_id = module.infra.vpc_connector_id
  env_vars = {
    SPRING_DATASOURCE_URL      = "${module.infra.db_connection_url}?currentSchema=notification"
    SPRING_DATASOURCE_USERNAME = "travelbuddy_user"
    SERVER_PORT                = "8006"
    JAVA_OPTS                  = "-Xmx256m -Xms256m"
  }
  secret_env_vars = {
    SPRING_DATASOURCE_PASSWORD = module.infra.secret_ids["jwt-secret"]
  }
}

module "ai_agent" {
  source = "./modules/app"
  env              = var.env
  name             = "ai-agent-fastapi"
  image            = "${local.registry}/ai-agent:${var.image_tag}"
  port             = 8007
  always_on        = true
  allow_public     = true
  memory           = "1Gi"
  min_instances    = var.agent_min_instances
  max_instances    = var.agent_max_instances
  vpc_connector_id = module.infra.vpc_connector_id

  env_vars = {
    DATABASE_URL      = module.infra.db_async_url
    REDIS_URL         = module.infra.redis_url
    RABBITMQ_URL      = module.infra.rabbitmq_url
    QDRANT_URL        = module.infra.qdrant_url
    GCP_PROJECT_ID    = var.project_id
    GCP_LOCATION      = var.region
    LANGFUSE_HOST     = module.infra.langfuse_url
    ITINERARY_GRPC_URL = "PLACEHOLDER"
    LOCATION_GRPC_URL  = "PLACEHOLDER"
  }
  secret_env_vars = {
    GOOGLE_MAPS_API_KEY = module.infra.secret_ids["google-maps-key"]
    TAVILY_API_KEY      = module.infra.secret_ids["tavily-key"]
    LANGFUSE_PUBLIC_KEY = module.infra.secret_ids["langfuse-public"]
    LANGFUSE_SECRET_KEY = module.infra.secret_ids["langfuse-secret"]
  }
}

module "celery_worker" {
  source = "./modules/app"
  env              = var.env
  name             = "celery-worker"
  image            = "${local.registry}/ai-agent:${var.image_tag}" 
  port             = 8007
  always_on        = true
  memory           = "1Gi"
  min_instances    = var.agent_min_instances
  max_instances    = var.agent_max_instances
  vpc_connector_id = module.infra.vpc_connector_id

  env_vars = {
    DATABASE_URL      = module.infra.db_async_url
    REDIS_URL         = module.infra.redis_url
    RABBITMQ_URL      = module.infra.rabbitmq_url
    QDRANT_URL        = module.infra.qdrant_url
    GCP_PROJECT_ID    = var.project_id
    GCP_LOCATION      = var.region
    LANGFUSE_HOST     = module.infra.langfuse_url
    IS_CELERY_WORKER  = "true"
  }
  secret_env_vars = {
    GOOGLE_MAPS_API_KEY = module.infra.secret_ids["google-maps-key"]
    TAVILY_API_KEY      = module.infra.secret_ids["tavily-key"]
    LANGFUSE_PUBLIC_KEY = module.infra.secret_ids["langfuse-public"]
    LANGFUSE_SECRET_KEY = module.infra.secret_ids["langfuse-secret"]
  }
}

module "frontend" {
  source = "./modules/app"
  env              = var.env
  name             = "frontend"
  image            = "${local.registry}/frontend:${var.image_tag}"
  port             = 80
  allow_public     = true
  memory           = "256Mi"
  min_instances    = var.app_min_instances
  max_instances    = var.app_max_instances
  vpc_connector_id = module.infra.vpc_connector_id

  env_vars = {
    VITE_API_URL = module.api_gateway.service_url
  }
}

# =============================================================================
# OUTPUTS
# =============================================================================
output "frontend_url" { value = module.frontend.service_url }
output "api_gateway_url" { value = module.api_gateway.service_url }
