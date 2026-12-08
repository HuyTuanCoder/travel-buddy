#!/bin/bash
# =============================================================================
# DEPLOY SCRIPT: From your laptop to GCP (Alpha or Prod)
# Usage: ./deploy.sh [alpha|prod]
# =============================================================================

ENV=$1
if [ "$ENV" != "alpha" ] && [ "$ENV" != "prod" ]; then
    echo "Error: You must specify an environment (alpha or prod)."
    echo "Usage: ./deploy.sh [alpha|prod]"
    exit 1
fi

PROJECT="travel-buddy-498722"
REGION="us-central1"

echo "=== Step 1: Deploying Infrastructure ($ENV) ==="
cd infrastructure
# Use Terraform workspaces to separate state
terraform workspace select $ENV || terraform workspace new $ENV
terraform apply -var-file="stages/${ENV}.tfvars" -auto-approve
cd ..

echo "=== Step 2: Building & Deploying Application Services ($ENV) ==="
# Cloud Run automatically builds the Dockerfiles on Google's servers and pushes to Artifact Registry

echo "Deploying API Gateway..."
gcloud run deploy ${ENV}-api-gateway --source ./backend-services/api-gateway --region $REGION --project $PROJECT --quiet

echo "Deploying User Service..."
gcloud run deploy ${ENV}-user-service --source ./backend-services/user-service --region $REGION --project $PROJECT --quiet

echo "Deploying Auth Service..."
gcloud run deploy ${ENV}-auth-service --source ./backend-services/auth-service --region $REGION --project $PROJECT --quiet

echo "Deploying Expense Service..."
gcloud run deploy ${ENV}-expense-service --source ./backend-services/expense-service --region $REGION --project $PROJECT --quiet

echo "Deploying Itinerary Service..."
gcloud run deploy ${ENV}-itinerary-service --source ./backend-services/itinerary-service --region $REGION --project $PROJECT --quiet

echo "Deploying Location Service..."
gcloud run deploy ${ENV}-location-service --source ./backend-services/location-service --region $REGION --project $PROJECT --quiet

echo "Deploying Notification Service..."
gcloud run deploy ${ENV}-notification-service --source ./backend-services/notification-service --region $REGION --project $PROJECT --quiet

echo "Deploying AI Agent FastAPI..."
gcloud run deploy ${ENV}-ai-agent-fastapi --source ./ai-agent-fastapi --region $REGION --project $PROJECT --quiet

echo "Deploying Celery Worker..."
# Uses the same source directory but deploys to the celery-worker service
gcloud run deploy ${ENV}-celery-worker --source ./ai-agent-fastapi --region $REGION --project $PROJECT --quiet

echo "Deploying Frontend..."
gcloud run deploy ${ENV}-frontend --source ./frontend --region $REGION --project $PROJECT --quiet

echo "=== Deployment Complete! ==="
