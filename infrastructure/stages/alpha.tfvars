env = "alpha"

# Infra sizes (Cheap!)
db_tier         = "db-f1-micro"
db_ha           = false
db_disk_size    = 10
redis_memory_gb = 1
vm_machine_type = "e2-standard-2"

# Cloud Run scaling (Scale to zero to save money)
app_min_instances   = 0
app_max_instances   = 2
agent_min_instances = 1 # Must be 1 for SSE
agent_max_instances = 3

# ⚠️ PASTE YOUR SECRETS HERE BEFORE DEPLOYING ⚠️
db_password         = "CHANGE_ME"
rabbitmq_password   = "CHANGE_ME"
jwt_secret          = "CHANGE_ME"
google_maps_api_key = "CHANGE_ME"
tavily_api_key      = "CHANGE_ME"
langfuse_public_key = "CHANGE_ME"
langfuse_secret_key = "CHANGE_ME"
