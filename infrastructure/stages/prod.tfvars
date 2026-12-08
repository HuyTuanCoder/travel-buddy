env = "prod"

# Infra sizes (Highly Available, Production Grade)
db_tier         = "db-custom-2-4096" # 2 vCPU, 4GB RAM
db_ha           = true               # Cross-zone failover
db_disk_size    = 50
redis_memory_gb = 5
vm_machine_type = "e2-standard-4"

# Cloud Run scaling (Always ready for traffic)
app_min_instances   = 1
app_max_instances   = 10
agent_min_instances = 2
agent_max_instances = 10

# ⚠️ PASTE YOUR SECRETS HERE BEFORE DEPLOYING ⚠️
db_password         = "CHANGE_ME_TO_SOMETHING_DIFFERENT"
rabbitmq_password   = "CHANGE_ME"
jwt_secret          = "CHANGE_ME"
google_maps_api_key = "CHANGE_ME"
tavily_api_key      = "CHANGE_ME"
langfuse_public_key = "CHANGE_ME"
langfuse_secret_key = "CHANGE_ME"
