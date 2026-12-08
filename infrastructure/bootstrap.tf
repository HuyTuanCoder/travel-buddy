# =============================================================================
# BOOTSTRAP: One-time GCP project setup
# Run this ONCE manually: terraform init && terraform apply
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

variable "project_id" {
  description = "Your GCP Project ID"
  type        = string
  default     = "travel-buddy-498722" # CHANGE_ME if different
}

variable "region" {
  description = "GCP Region"
  type        = string
  default     = "us-central1"
}

provider "google" {
  project = var.project_id
  region  = var.region
}

# -----------------------------------------------------------------------------
# Enable all required GCP APIs
# -----------------------------------------------------------------------------
resource "google_project_service" "apis" {
  for_each = toset([
    "run.googleapis.com",              # Cloud Run
    "sqladmin.googleapis.com",         # Cloud SQL
    "redis.googleapis.com",            # Memorystore
    "compute.googleapis.com",          # GCE (for RabbitMQ/Qdrant VM)
    "artifactregistry.googleapis.com", # Docker image storage
    "secretmanager.googleapis.com",    # Secret Manager
    "vpcaccess.googleapis.com",        # VPC Connector (Cloud Run → private IPs)
    "servicenetworking.googleapis.com", # Private Service Connection (Cloud SQL)
    "cloudbuild.googleapis.com",       # Cloud Build (builds Dockerfiles remotely)
  ])

  service            = each.value
  disable_on_destroy = false
}

# -----------------------------------------------------------------------------
# GCS Bucket for Terraform Remote State
# This stores Terraform's state file so it's not just on your laptop.
# -----------------------------------------------------------------------------
resource "google_storage_bucket" "terraform_state" {
  name     = "${var.project_id}-terraform-state"
  location = var.region

  versioning {
    enabled = true # Keeps history of state files so you can rollback
  }

  lifecycle {
    prevent_destroy = true # Safety: never accidentally delete your state
  }
}

# -----------------------------------------------------------------------------
# Artifact Registry: Stores all your Docker images
# One repo for everything. Images are tagged like:
#   us-central1-docker.pkg.dev/travel-buddy-498722/travel-buddy/api-gateway:v1
# -----------------------------------------------------------------------------
resource "google_artifact_registry_repository" "docker" {
  location      = var.region
  repository_id = "travel-buddy"
  format        = "DOCKER"
  description   = "Docker images for all Travel Buddy services"

  depends_on = [google_project_service.apis]
}

output "state_bucket" {
  value = google_storage_bucket.terraform_state.name
}

output "registry_url" {
  value = "${var.region}-docker.pkg.dev/${var.project_id}/${google_artifact_registry_repository.docker.repository_id}"
}
