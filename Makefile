.DEFAULT_GOAL := help
.PHONY: help up reset nuke down ps logs

PROFILE := $(if $(filter 1 true yes,$(all)),--profile '*',)
ALL_PROFILES := --profile '*'

help:  ## Show available commands
	@grep -E '^[a-z]+:.*##' $(MAKEFILE_LIST) | awk 'BEGIN {FS = ":.*## "}; {printf "  make %-8s %s\n", $$1, $$2}'
	@echo ""
	@echo "  Add all=1 to up/reset/nuke to include optional profiles (e.g. make up all=1)."

up:    ## Build and start, keeping volumes (e.g. make up s=analytics-service)
	docker compose $(if $(s),$(ALL_PROFILES),$(PROFILE)) up -d --build $(s)

reset: ## Wipe all volumes, rebuild, and start
	@read -r -p "Delete ALL volumes (Postgres, Analytics DB, Redis, RabbitMQ, Qdrant, Grafana)? [y/N] " ans; \
	case "$$ans" in [yY]*) ;; *) echo "Aborted."; exit 0 ;; esac
	docker compose $(ALL_PROFILES) down -v
	docker compose $(PROFILE) up -d --build

nuke:  ## Wipe all volumes + local images, rebuild --no-cache, and start
	@read -r -p "Delete ALL volumes AND local built images, then rebuild --no-cache? [y/N] " ans; \
	case "$$ans" in [yY]*) ;; *) echo "Aborted."; exit 0 ;; esac
	docker compose $(ALL_PROFILES) down -v --rmi local
	docker compose $(PROFILE) build --no-cache
	docker compose $(PROFILE) up -d

down:  ## Stop and remove containers (keep volumes)
	docker compose $(ALL_PROFILES) down

ps:    ## Show containers (core + analytics)
	docker compose $(ALL_PROFILES) ps

logs:  ## Tail logs (e.g. make logs s=ai-agent-celery)
	docker compose $(ALL_PROFILES) logs -f $(s)
