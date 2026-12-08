# =============================================================================
# INFRA MODULE: VPC, Cloud SQL, Memorystore, GCE VM, Secrets
# This creates ALL the infrastructure that your app services connect to.
# =============================================================================

# -----------------------------------------------------------------------------
# VPC & Networking
# All services communicate over this private network.
# -----------------------------------------------------------------------------
resource "google_compute_network" "vpc" {
  name                    = "${var.env}-travel-buddy-vpc"
  auto_create_subnetworks = false
}

resource "google_compute_subnetwork" "main" {
  name          = "${var.env}-travel-buddy-subnet"
  ip_cidr_range = "10.0.0.0/24"
  region        = var.region
  network       = google_compute_network.vpc.id
}

# VPC Connector: Allows Cloud Run services to reach private IPs (Cloud SQL, Redis)
resource "google_vpc_access_connector" "connector" {
  name          = "${var.env}-vpc-connector"
  region        = var.region
  network       = google_compute_network.vpc.name
  ip_cidr_range = "10.8.0.0/28" # Small range reserved for the connector
}

# Cloud NAT: Gives private services outbound internet access (for Tavily, Vertex AI, Google Maps)
resource "google_compute_router" "router" {
  name    = "${var.env}-router"
  region  = var.region
  network = google_compute_network.vpc.id
}

resource "google_compute_router_nat" "nat" {
  name                               = "${var.env}-nat"
  router                             = google_compute_router.router.name
  region                             = var.region
  nat_ip_allocate_option             = "AUTO_ONLY"
  source_subnetwork_ip_ranges_to_nat = "ALL_SUBNETWORKS_ALL_IP_RANGES"
}

# Private Service Connection: Required for Cloud SQL private IP
resource "google_compute_global_address" "private_ip_range" {
  name          = "${var.env}-private-ip"
  purpose       = "VPC_PEERING"
  address_type  = "INTERNAL"
  prefix_length = 16
  network       = google_compute_network.vpc.id
}

resource "google_service_networking_connection" "private_vpc" {
  network                 = google_compute_network.vpc.id
  service                 = "servicenetworking.googleapis.com"
  reserved_peering_ranges = [google_compute_global_address.private_ip_range.name]
}

# -----------------------------------------------------------------------------
# Cloud SQL (PostgreSQL 16) — replaces your local postgres container
# -----------------------------------------------------------------------------
resource "google_sql_database_instance" "main" {
  name             = "${var.env}-travel-buddy-db"
  database_version = "POSTGRES_16"
  region           = var.region

  settings {
    tier              = var.db_tier # "db-f1-micro" for alpha, bigger for prod
    availability_type = var.db_ha ? "REGIONAL" : "ZONAL"
    disk_size         = var.db_disk_size
    disk_type         = "PD_SSD"

    ip_configuration {
      ipv4_enabled                                  = false # No public IP
      private_network                               = google_compute_network.vpc.id
      enable_private_path_for_google_cloud_services = true
    }

    backup_configuration {
      enabled    = true
      start_time = "03:00" # 3 AM UTC
    }
  }

  depends_on = [google_service_networking_connection.private_vpc]
}

resource "google_sql_database" "app" {
  name     = "travelbuddy_db"
  instance = google_sql_database_instance.main.name
}

resource "google_sql_user" "app" {
  name     = "travelbuddy_user"
  instance = google_sql_database_instance.main.name
  password = var.db_password
}

# -----------------------------------------------------------------------------
# Memorystore Redis — replaces your local redis container
# -----------------------------------------------------------------------------
resource "google_redis_instance" "main" {
  name               = "${var.env}-travel-buddy-redis"
  tier               = "BASIC"
  memory_size_gb     = var.redis_memory_gb
  region             = var.region
  authorized_network = google_compute_network.vpc.id
  redis_version      = "REDIS_7_0"
}

# -----------------------------------------------------------------------------
# GCE VM — runs RabbitMQ, Qdrant, Langfuse as Docker containers
# (These have no managed GCP equivalent, so we self-host on one VM)
# -----------------------------------------------------------------------------
resource "google_compute_instance" "infra_vm" {
  name         = "${var.env}-infra-vm"
  machine_type = var.vm_machine_type
  zone         = "${var.region}-a"

  boot_disk {
    initialize_params {
      image = "cos-cloud/cos-stable" # Container-Optimized OS
      size  = 30                      # GB
      type  = "pd-ssd"
    }
  }

  network_interface {
    subnetwork = google_compute_subnetwork.main.id
    # No external IP — access via IAP tunnel if needed
  }

  # Cloud-init: starts RabbitMQ, Qdrant, Langfuse on boot
  metadata = {
    "gce-container-declaration" = yamlencode({
      spec = {
        containers = [
          {
            name  = "rabbitmq"
            image = "rabbitmq:3-management-alpine"
            env   = [
              { name = "RABBITMQ_DEFAULT_USER", value = "enterprise_user" },
              { name = "RABBITMQ_DEFAULT_PASS", value = var.rabbitmq_password },
            ]
          },
          {
            name  = "qdrant"
            image = "qdrant/qdrant:latest"
          },
        ]
      }
    })
  }

  tags = ["infra-vm"]

  service_account {
    scopes = ["cloud-platform"]
  }
}

# Firewall: Only allow traffic from VPC connector to the VM
resource "google_compute_firewall" "allow_internal" {
  name    = "${var.env}-allow-internal"
  network = google_compute_network.vpc.name

  allow {
    protocol = "tcp"
    ports    = ["5672", "15672", "6333", "6334", "3000", "5433"]
  }

  source_ranges = ["10.0.0.0/24", "10.8.0.0/28"] # Subnet + VPC connector
  target_tags   = ["infra-vm"]
}

# -----------------------------------------------------------------------------
# Secret Manager — stores your external API keys
# Terraform reads .env.production and creates secrets automatically
# -----------------------------------------------------------------------------
resource "google_secret_manager_secret" "secrets" {
  for_each  = var.app_secrets
  secret_id = "${var.env}-${each.key}"

  replication {
    auto {}
  }
}

resource "google_secret_manager_secret_version" "secrets" {
  for_each    = var.app_secrets
  secret      = google_secret_manager_secret.secrets[each.key].id
  secret_data = each.value
}
