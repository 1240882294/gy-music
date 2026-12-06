SHELL := /bin/bash
COMPOSE := docker compose -f compose/docker-compose.yml --env-file compose/.env

.DEFAULT_GOAL := help

help: ## 显示帮助
	@grep -E '^[a-zA-Z_-]+:.*?## .*$$' $(MAKEFILE_LIST) | awk 'BEGIN {FS=":.*?## "}; {printf "  \033[36m%-14s\033[0m %s\n", $$1, $$2}'

init: ## 生成 compose/.env 与音乐目录
	@test -f compose/.env || cp compose/.env.example compose/.env
	@mkdir -p music
	@echo "已生成 compose/.env，请先修改密码再执行 make up"

build: ## 构建镜像
	$(COMPOSE) build

up: ## 启动
	$(COMPOSE) up -d

down: ## 停止
	$(COMPOSE) down

logs: ## 看日志
	$(COMPOSE) logs -f --tail=100

ps: ## 看状态
	$(COMPOSE) ps

restart: ## 重启
	$(COMPOSE) restart

clean: ## 停止并删除数据卷（危险）
	$(COMPOSE) down -v

push: ## 推送镜像到自有仓库（需先在 .env 设置 IMAGE_PREFIX）
	docker push $${IMAGE_PREFIX}/gy-music-server:$${TAG}
	docker push $${IMAGE_PREFIX}/gy-music-admin:$${TAG}

test-api: ## 本地冒烟测试
	curl -s localhost:$${API_PORT:-8080}/healthz | jq .

.PHONY: help init build up down logs ps restart clean push test-api
