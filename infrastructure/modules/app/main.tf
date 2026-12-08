# =============================================================================
# APP MODULE: Generic Cloud Run Service
# Called ONCE per microservice. Same module, different parameters.
# =============================================================================

resource "google_cloud_run_v2_service" "service" {
  name     = "${var.env}-${var.name}"
  location = var.region

  template {
    # Scaling configuration
    scaling {
      min_instance_count = var.min_instances
      max_instance_count = var.max_instances
    }

    # VPC connector for private IP access (Cloud SQL, Redis, etc.)
    vpc_access {
      connector = var.vpc_connector_id
      egress    = "PRIVATE_RANGES_ONLY"
    }

    containers {
      image = var.image
      
      ports {
        container_port = var.port
      }

      resources {
        limits = {
          cpu    = var.cpu
          memory = var.memory
        }
        # Always-on CPU for SSE streaming (AI Agent, Celery)
        cpu_idle = var.always_on ? false : true
      }

      # Environment variables (auto-wired by Terraform)
      dynamic "env" {
        for_each = var.env_vars
        content {
          name  = env.key
          value = env.value
        }
      }

      # Secrets from Secret Manager
      dynamic "env" {
        for_each = var.secret_env_vars
        content {
          name = env.key
          value_source {
            secret_key_ref {
              secret  = env.value
              version = "latest"
            }
          }
        }
      }
    }
  }

  # Ignore image changes because gcloud run deploy will update the image outside of Terraform
  lifecycle {
    ignore_changes = [
      template[0].containers[0].image,
      client,
      client_version
    ]
  }

  # Allow unauthenticated access (public-facing services like frontend/gateway)
  # For internal services, set var.allow_public = false
  depends_on = [var.depends]
}

# IAM: Make the service publicly accessible (if allowed)
resource "google_cloud_run_v2_service_iam_member" "public" {
  count    = var.allow_public ? 1 : 0
  name     = google_cloud_run_v2_service.service.name
  location = var.region
  role     = "roles/run.invoker"
  member   = "allUsers"
}
