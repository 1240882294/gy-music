# 构建阶段固定跑在宿主架构（CI/本地都是 amd64），再按 TARGETARCH 交叉编译，
# 这样出 amd64 + arm64 双架构镜像时不需要 qemu 模拟，速度快一个数量级。
FROM --platform=$BUILDPLATFORM golang:1.23-alpine AS build
WORKDIR /src

RUN apk add --no-cache git ca-certificates

COPY go.mod go.sum ./
RUN --mount=type=cache,target=/go/pkg/mod go mod download

COPY . .

ARG VERSION=0.9.0
ARG BUILD_TIME=unknown
ARG TARGETARCH
RUN --mount=type=cache,target=/go/pkg/mod \
    --mount=type=cache,target=/root/.cache/go-build \
    CGO_ENABLED=0 GOOS=linux GOARCH=${TARGETARCH} go build -trimpath \
      -ldflags "-s -w -X main.version=${VERSION} -X main.buildTime=${BUILD_TIME}" \
      -o /out/core-api .

FROM alpine:3.20
RUN apk add --no-cache ca-certificates tzdata wget
WORKDIR /app
COPY --from=build /out/core-api /usr/local/bin/core-api
# 安装包随镜像分发：客户端从局域网服务器拉，比任何 GitHub 加速源都稳。
# 目录里没有包时服务端会自动退回外网清单，不影响启动。
COPY dist/ /app/dist/
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=3s --start-period=10s --retries=3 \
  CMD wget -qO- http://127.0.0.1:8080/healthz >/dev/null || exit 1
# M0 以 root 运行，避免 NAS 上挂载目录 UID 不一致导致扫不到文件。
# 生产建议改为 PUID/PGID 方案（见 README「权限」）。
ENTRYPOINT ["core-api"]
